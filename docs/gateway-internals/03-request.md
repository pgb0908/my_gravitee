# Gateway 내부 구조 3/3: 요청 처리

> **한 줄 요약**: 요청이 오면 dispatcher가 **path로 acceptor(2편에서 등록)를 찾아 reactor를 고르고**, 요청마다 새 ctx를 만든다. reactor는 정해진 순서의 **체인**(보안 → 정책 → endpoint → 정책 → 응답)을 조립해 실행한다. endpoint 단계에서 **2편에서 미리 만든 connector**의 `connect(ctx)`가 불린다.

| 편 | 언제 | 끝나면 생기는 것 |
|---|---|---|
| 1. 부트스트랩 | Gateway 기동 때 1번 | 클래스로더, Spring 컨테이너, id → factory 표 |
| 2. config 배포 | API 배포 때마다 | API마다 reactor, endpoint마다 connector, 경로 등록 |
| **3. 요청 처리** | **요청마다** | **요청마다 ctx, `connector.connect(ctx)`** |

예제 요청:

```bash
curl -s localhost:8082/llm/v1/chat/completions -H 'Content-Type: application/json' -d '{"model":"…","messages":[…]}'
```

## 1. 요청 흐름

```mermaid
sequenceDiagram
    autonumber
    participant V as HttpProtocolVerticle<br/>(standalone)
    participant D as DefaultHttpRequest<br/>Dispatcher
    participant A as DefaultHttpAcceptor<br/>Resolver
    participant R as DefaultApiReactor<br/>(llm-api)
    participant E as http-proxy<br/>entrypoint connector
    participant I as HttpEndpointInvoker
    participant M as DefaultEndpointManager<br/>(llm-api 전용)
    participant C as LlmOpenAiEndpoint<br/>Connector

    V->>D: dispatch(request) → Completable 조립
    D->>A: resolve(host, "/llm/v1/chat/completions")
    A-->>D: acceptor(path "/llm/")
    D->>D: httpAcceptor.reactor() → reactor(llm-api)
    D->>D: new DefaultExecutionContext(req, resp)<br/>contextPath("/llm/") → pathInfo "/v1/chat/completions"
    D->>R: handle(ctx)
    R->>R: ctx에 API용 componentProvider 설정
    R->>R: 조직 flow → 보안 체인(plan) → 정책 flow(REQUEST)
    R->>E: resolve → handleRequest(ctx)
    R->>I: invoke(ctx)
    I->>M: next() → 첫 그룹의 endpoint
    M-->>I: connector
    I->>C: connect(ctx)
    C->>C: 허용 경로 확인 → body 읽기 → provider 호출 → 응답 쓰기 → usage 로그
    R->>R: 정책 flow(RESPONSE) → entrypoint handleResponse → response.end()
    V->>V: .subscribe() ← 여기서 비로소 위 체인이 실행됨
```

| 구간 | 누가 (어디) | 하는 일 |
|---|---|---|
| ① 받기 | `HttpProtocolVerticle.dispatchRequest` (standalone) | Vert.x 요청 핸들러. `dispatcher.dispatch(...)`가 돌려준 Completable을 **`subscribe()`** 한다 |
| ② 경로 찾기 | `DefaultHttpRequestDispatcher` → `DefaultHttpAcceptorResolver` (reactor 모듈) | host·path·server로 **acceptor를 찾고, acceptor에 묶인 reactor를 꺼낸다** (`httpAcceptor.reactor()`). acceptor가 없으면 **404** (not found 처리) |
| ③ ctx 만들기 | `DefaultHttpRequestDispatcher.createExecutionContext` | 요청마다 `DefaultExecutionContext`를 새로 만들고, 전역 componentProvider와 `contextPath(acceptor.path())`를 설정한다 |
| ④ 체인 실행 | `DefaultApiReactor.handle` → `handleRequest` (handlers-api) | API용 componentProvider로 바꾼 뒤 아래 2절의 체인을 조립한다 |
| ⑤ entrypoint | `AbstractApiReactor.handleEntrypointRequest` | listener의 entrypoint connector(`http-proxy`)를 고른다. 맞는 것이 없으면 **404** |
| ⑥ endpoint | `HttpEndpointInvoker.invoke` (gateway-core) | 이 API의 EndpointManager에서 connector를 골라 `connect(ctx)`. 없으면 **503 `NO_ENDPOINT_FOUND`** |
| ⑦ 응답 | `handleEntrypointResponse` → `ctx.response().end(ctx)` | entrypoint가 응답을 마무리하고 클라이언트에 쓴다 |

### ②의 안쪽: acceptor는 "경로 → reactor" 짝

dispatcher가 찾는 것은 **acceptor**다. acceptor는 배포 때 reactor가 **자기 자신(`this`)을 넣어 만든** 라우팅 표의 한 줄이라, acceptor를 찾으면 reactor는 따라온다.

```mermaid
flowchart LR
    subgraph Deploy["2편 ⑥ 배포 때: 표에 줄 넣기"]
        direction TB
        R1["DefaultApiReactor (llm-api)<br/>listener paths: /llm"]
        R1 -- "acceptors()<br/>path마다 httpAcceptorFactory.create(…, path, this, …)" --> A1
        A1["HttpAcceptor<br/>path = /llm/<br/>reactor = this"]
        A1 -- "register" --> REG
    end

    REG[("DefaultReactorHandlerRegistry<br/>acceptor 목록 (라우팅 표)<br/>/llm/ → llm-api reactor<br/>/echo/ → echo-api reactor")]

    subgraph Request["3편 ② 요청 때: 표에서 줄 찾기"]
        direction TB
        Q["요청 GET /llm/v1/chat/completions"]
        Q --> D["DefaultHttpRequestDispatcher"]
        D -- "resolve(host, path, serverId)" --> RES["DefaultHttpAcceptorResolver<br/>acceptor마다 accept() 검사<br/>처음 맞는 것 반환"]
        RES --> HIT{"acceptor?"}
        HIT -- "null" --> NF["404 not found"]
        HIT -- "/llm/ 일치" --> GET["httpAcceptor.reactor()"]
        GET --> R2["DefaultApiReactor (llm-api)<br/>.handle(ctx)"]
    end

    REG -. "getAcceptors(HttpAcceptor)" .-> RES
```

reactor를 바로 찾지 않고 acceptor를 거치는 이유는 **reactor 하나가 acceptor를 여러 개** 가질 수 있기 때문이다. listener의 path가 여러 개이거나 가상 호스트별 path가 있으면, 라우팅 표의 한 줄은 "API"가 아니라 "(host, path, server) 조합"이어야 한다.

| 구분 | acceptor | reactor |
|---|---|---|
| 정체 | 라우팅 표의 한 줄: (host, path, server) → reactor | API 하나를 실행하는 객체 |
| 개수 | listener의 path마다 | API마다 1개 |
| 만드는 곳 | `DefaultApiReactor.acceptors()` (배포 때) | `DefaultApiReactorFactory.create()` (배포 때) |
| 요청 때 쓰는 곳 | `DefaultHttpAcceptorResolver.resolve` | `reactor.handle(ctx)` |
| ctx에 남는 것 | `contextPath` = acceptor의 path (`/llm/`) | 이후 체인 전체 |

## 2. reactor 체인 (④의 안쪽)

`DefaultApiReactor.handleRequest`가 조립하는 순서. 굵은 것이 llm-api에서 실제로 의미 있는 단계다.

```
REQUEST   before-handle processors
          organization flow (REQUEST)
          보안 체인 (plan: llm-api는 key-less)          ← plan이 안 맞으면 401
          before-api-execution processors
          ▶ entrypoint handleRequest (http-proxy)
          internal flow → product flow → plan flow → API flow (REQUEST)
          ▶ invokeBackend → HttpEndpointInvoker.invoke → connector.connect(ctx)
RESPONSE  product flow → plan flow → API flow → internal flow (RESPONSE)
          after-api-execution processors
          (오류면 processThrowable, 타임아웃이면 504)
          organization flow (RESPONSE)                  ← 오류·타임아웃이어도 항상 실행
          ▶ entrypoint handleResponse
          after-handle processors
          ▶ response.end()
```

정책(flow)은 endpoint **앞뒤**에서 같은 ctx를 보고 요청과 응답을 바꾼다. connector는 그 사이의 한 칸일 뿐이다.

## 3. ⑥ 안쪽: connector 고르기와 `connect`

**고르기**: `HttpEndpointInvoker.resolveConnector` → `endpointManager.next(criteria)`

- 기본은 **첫 번째 endpointGroup**의 endpoint다(llm-api는 `llm-group` → `provider` 하나). 그 그룹에 쓸 수 있는 것이 없어도 다른 그룹으로 넘어가지 않는다.
- 정책이 `ATTR_REQUEST_ENDPOINT`(`"그룹또는endpoint이름:/경로"`)를 넣으면 그쪽으로 고른다. 이것이 3단계 계획(reactor·entrypoint로 모델별 라우팅)의 연결 지점이다.

**connect** (`LlmOpenAiEndpointConnector.connect`)

```
pathInfo("/v1/chat/completions") + method → 허용 목록 확인      실패 시 404 path_not_allowed
→ request.bodyOrEmpty()
→ providerClient.send(ctx.getComponent(Vertx.class), 호출)      설정의 apiKey만 보냄 (클라이언트 Authorization은 전달 안 함)
→ doOnSuccess: 응답 쓰기 (response.chunks(...)) + usage 로그
→ onErrorResumeNext: 502 provider_unreachable
```

- `ctx.getComponent(Vertx.class)`는 API용 provider에 없으므로 전역(Spring) provider에서 꺼낸다(③④에서 설정한 두 provider).
- 응답은 `body()`가 아니라 `chunks()`로 써야 entrypoint가 클라이언트에 흘려보낸다.

## 4. 짚을 포인트

- **조립과 실행은 따로다.** `dispatch()`와 `connect()`는 Completable을 **만들기만** 한다. 실제 실행은 ①의 `subscribe()` 때다. 그래서 디버거에서 `connect()`에 멈춰도 provider 호출은 아직 일어나지 않은 상태다(람다 안에 따로 브레이크포인트가 필요하다).
- **ctx는 요청마다 새로, connector는 공유한다.** connector는 2편에서 API당 하나 만들어 모든 요청이 함께 쓴다. 그래서 connector에 요청별 상태를 필드로 두면 안 된다. 요청별 값은 ctx 속성에 둔다.
- **path는 둘로 나뉜다.** `contextPath`=`/llm/`(acceptor), `pathInfo`=`/v1/chat/completions`(connector가 쓰는 부분).
- **오류는 `interruptWith(ExecutionFailure)`로 끊는다.** 예외를 던지지 않고, 체인이 RESPONSE 쪽 오류 처리로 건너뛴다. 응답 본문의 형식은 `contentType`과 클라이언트의 `Accept`에 따라 달라진다.
- **상태 코드로 어디서 끊겼는지 알 수 있다.**

  | 코드 | 끊긴 곳 |
  |---|---|
  | 404 (일반 not found) | ② acceptor 없음: path 오타, API 미배포 |
  | 404 `No entrypoint matches the incoming request` | ⑤ entrypoint 불일치 |
  | 401 `GATEWAY_PLAN_UNRESOLVABLE` | 보안 체인: 요청에 맞는 plan 없음 |
  | 503 `NO_ENDPOINT_FOUND` | ⑥ 쓸 수 있는 connector 없음 (2편의 `Skipped`) |
  | 404 `path_not_allowed` | connector: 허용하지 않은 OpenAI 경로 |
  | 502 `provider_unreachable` | connector: provider 호출 실패 |
  | 504 | 요청 타임아웃 |

## 5. 로그로 확인

기본(INFO) 로그에는 요청마다 남는 줄이 거의 없다. 우리 connector가 남기는 usage 줄이 성공의 증거다.

```
[vert.x-eventloop-thread-22] INFO  LlmOpenAiEndpointConnector - llm.usage api=llm-api model=qwen2.5:0.5b prompt_tokens=30 completion_tokens=10 total_tokens=40
```

```bash
grep -E "llm.usage|Unable to reach the LLM provider" ~/java/opensource/gravitee/gateway-home/logs/gravitee.log
scripts/gateway-home/smoke.sh      # echo, models, chat, usage 로그, 404 path_not_allowed를 한 번에 확인
```

dispatcher의 `Dispatching request on host … and path …`, `Request routed to API reactor on path [/llm/]`는 DEBUG이다. 보려면 `<logger name="io.gravitee.gateway.reactive.reactor" level="DEBUG"/>`를 추가한다.

## 6. 세 편 정리

```
1편  plugins/*.zip ──▶ id → factory 표
2편  apis/*.json  ──▶ reactor(API당) + connector(endpoint당) + acceptor(/llm/)
3편  HTTP 요청    ──▶ acceptor로 reactor 찾기 → ctx 생성 → 체인 → connector.connect(ctx)
```

---

근거: 이 저장소의 `HttpProtocolVerticle`, `DefaultHttpRequestDispatcher`, `DefaultHttpAcceptorResolver`, `DefaultApiReactor`, `AbstractApiReactor`, `HttpEndpointInvoker`, `LlmOpenAiEndpointConnector`, gateway-home의 `apis/llm-api.json`. 로그는 gateway-home 2026-12-01 기동분.
