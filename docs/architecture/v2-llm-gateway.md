# LLM Gateway 상세 설계 (v2)

> **한 줄 요약**: LLM Gateway는 플러그인 세 개로 이루어집니다. **reactor `llm-proxy`**는 `LLM_PROXY` API의 실행기입니다. 플랜과 정책을 기본 실행기와 같은 순서로 돌리고, 그 사이에서 토큰 한도 확인, 모델 라우팅과 넘기기, 응답을 다 보낸 뒤의 사용량 기록과 토큰 차감을 맡습니다. **entrypoint `llm-proxy`**는 클라이언트 계약(허용 경로, 요청 필드 읽기)을 맡습니다. **endpoint `llm-openai`**는 provider 연결(키 주입, 스트림 사용량 요청, 응답 전달, 사용량 읽기)을 맡습니다. 셋은 클래스를 나눠 쓰지 않고 **실행 컨텍스트 속성**으로만 정보를 주고받습니다.

- 대상 독자: 이 Gateway를 구현하고 확장할 개발자, 아키텍트
- 범위: **지금 구현된 것**(Phase 3.5 완료, 커밋 `8fec3cb7df` 기준). 단계별 결정과 시행착오는 [Phase 3.5 계획](../plans/llm-gw-phase3.5/README.md)에 있습니다. 다음 기능은 마지막 절에서 "어디가 바뀌는지"만 다룹니다.
- 구조 개요는 [v1 문서](README.md)에 있습니다. 이 문서는 그 3~4절을 한 단계 더 들어갑니다.
- 각 부품의 코드가 어느 모듈에 있는지는 [저장소 지도](repo-map.md)에 있습니다.

## 1. 모듈과 플러그인

| 플러그인 id | 타입 | 모듈 (`gravitee-apim-plugin/` 아래) | 주요 클래스 |
|---|---|---|---|
| `llm-proxy` | reactor | `gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy` | `LlmProxyApiReactorFactory`, `LlmApiReactor`, `TokenLimitInvoker`(`TokenLimits`, `TokenBudget`), `ModelRoutingInvoker`(`ModelRoutes`), `OpenAiBodies`, `LlmUsageProcessor`, `LlmUsageLine` |
| `llm-proxy` | entrypoint-connector | `gravitee-apim-plugin-entrypoint/gravitee-apim-plugin-entrypoint-llm-proxy` | `LlmProxyEntrypointConnector(Factory)`, `AllowedOperations`, `ChatRequest`, `OpenAiError` |
| `llm-openai` | endpoint-connector | `gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai` | `LlmOpenAiEndpointConnector(Factory)`, `ProviderRequestBody`, `SseUsageTap`, `Usage`, `provider.ProviderClient`, `ProviderAddress`, `ProviderCall`, `ProviderAnswer` |

- 각 모듈은 `target/<artifactId>-<version>.zip` 하나를 만들고, Gateway의 `plugins/`에 넣어 배포합니다.
- Gateway 클래스는 `provided` 범위로만 씁니다. zip에는 Gateway jar가 들어가지 않습니다.
- reactor와 entrypoint가 같은 id `llm-proxy`를 쓰지만 플러그인 타입이 달라 충돌하지 않습니다.
- reactor 모듈은 다른 두 플러그인을 **테스트 범위로만** 의존합니다. 세 플러그인을 함께 띄우는 Gateway 테스트가 이 모듈에 있습니다.

```mermaid
flowchart TB
    subgraph GW["Gateway (lib/)"]
        H["gravitee-apim-gateway-handlers-api<br/>DefaultApiReactorFactory, AbstractApiReactor"]
        API["gravitee-gateway-api<br/>HttpEntrypointSyncConnector,<br/>HttpEndpointSyncConnector, ContextAttributes"]
    end

    subgraph RZ["reactor zip"]
        RF["LlmProxyApiReactorFactory"] --> AR["LlmApiReactor"]
        AR --> TL["TokenLimitInvoker"] --> MR["ModelRoutingInvoker"]
        AR --> UP["LlmUsageProcessor"] --> UL["LlmUsageLine"]
    end
    subgraph EZ["entrypoint zip"]
        EC["LlmProxyEntrypointConnector"] --> AO["AllowedOperations"]
        EC --> CR["ChatRequest"]
        EC --> OE["OpenAiError"]
    end
    subgraph NZ["endpoint zip"]
        NC["LlmOpenAiEndpointConnector"] --> PC["ProviderClient (Vert.x HttpClient)"]
        NC --> US["Usage"]
        NC --> ST["SseUsageTap"]
    end

    RF -. 상속 .-> H
    AR -. 상속 .-> H
    EC -. 상속 .-> API
    NC -. 상속 .-> API
```

세 zip 사이에는 화살표가 없습니다. 플러그인마다 클래스 로더가 따로라서 서로의 클래스를 쓸 수 없고, 정보는 4절의 속성으로만 오갑니다.

## 2. 플러그인이 선택되는 규칙

| 단계 | 규칙 | 코드 |
|---|---|---|
| reactor | API 배포 때 `canCreate(api)`가 참인 **모든** reactor 팩토리가 실행기를 만듦. `LlmProxyApiReactorFactory`는 V4이고 `type == LLM_PROXY`이며 HTTP listener가 있는 API만 받음. 기본 팩토리는 `PROXY`만 받으므로 겹치지 않음 | `LlmProxyApiReactorFactory.canCreate`, `ReactorFactoryManager` |
| entrypoint | API 정의의 listener에 적힌 `llm-proxy`. HTTP listener 하나에 entrypoint가 하나뿐이라 경쟁이 없음(`matches()`는 늘 참) | `LlmProxyEntrypointConnector` |
| endpoint | 요청마다 `EndpointCriteria(entrypoint.supportedApi(), supportedModes())`로 고름. endpoint의 `supportedApi()`가 `LLM_PROXY`여야 함. 그래서 `llm-openai`는 일반 `PROXY` API에 쓰일 수 없고, `http-proxy` endpoint는 `LLM_PROXY` API에 쓰일 수 없음 | `HttpEndpointInvoker.resolveConnector`, `DefaultEndpointManager.next` |

- reactor 플러그인이 없으면 `LLM_PROXY` API는 배포만 되고 실행기가 없어 404가 납니다. 같은 Gateway의 `PROXY` API는 영향을 받지 않습니다.
- 맞는 endpoint가 없으면 503 `NO_ENDPOINT_FOUND`입니다.

## 3. 요청 처리 순서

reactor `LlmApiReactor`는 기본 V4 실행기(`DefaultApiReactor`)의 단계를 **같은 순서로 옮겨 온 자기 클래스**입니다. 그래서 플랜, 정책, 처리 프로세서(로깅, 지표)가 `PROXY` API에서처럼 돕니다. 다른 점은 셋입니다. endpoint를 부르는 자리(invoker)를 감싸 토큰 한도와 모델 라우팅을 넣고, 사용량 줄과 토큰 차감을 **응답을 다 보낸 뒤**에 합니다. API Product 관련 단계는 뺐습니다.

```mermaid
sequenceDiagram
    autonumber
    participant C as 클라이언트
    participant R as LlmApiReactor
    participant S as 보안 체인<br/>(플랜)
    participant E as entrypoint llm-proxy
    participant F as 플랜·API flow<br/>(정책)
    participant L as TokenLimitInvoker
    participant M as ModelRoutingInvoker
    participant N as endpoint llm-openai
    participant P as provider

    C->>R: POST /llm/v1/chat/completions
    R->>S: 플랜 결정
    S-->>R: 속성 plan, application (실패 시 401로 중단)
    R->>E: handleRequest
    E->>E: 경로·메서드 확인 (밖이면 404로 중단)
    E->>E: body 읽기 → llm.model, llm.stream
    R->>F: REQUEST 단계 정책
    R->>L: invoke
    L->>L: 이 플랜·애플리케이션이 한도를 다 썼으면 429로 중단
    L->>M: invoke
    M->>M: llm.model → 후보 그룹 (표에 없으면 404, model 없으면 400)
    M->>N: 첫 그룹으로 connect
    N->>P: Content-Type, Accept, provider 키만 붙여 전달 (stream이면 include_usage 추가)
    P-->>N: 상태, Content-Type (응답 헤더까지)
    Note over N: 연결 실패면 502로 중단
    N-->>M: 응답 상태가 정해짐 (body는 아직 흐르지 않음)
    M->>M: 연결 실패·5xx·429이고 후보가 남았으면 버리고 다음 그룹으로
    R->>F: RESPONSE 단계 정책
    R->>R: 중단된 요청은 여기서 오류 응답을 만듦
    R-->>C: response.end: 응답 전송 (SSE는 이벤트가 오는 대로)
    N->>N: 지나가는 응답에서 usage → llm.response.model, llm.usage.*
    R->>R: llm.usage 한 줄, total_tokens만큼 한도 차감
```

- **응답 body는 `response.end`가 구독할 때 흐릅니다.** endpoint는 응답 헤더를 받으면 끝나고, body는 `response.chunks(...)`에 연결만 해 둡니다. 그래서 넘기기는 클라이언트에 아무것도 보내기 전에만 일어나고, 2xx 응답(스트림 포함)은 넘기지 않습니다. `text/event-stream`이 아닌 응답은 endpoint가 끝까지 읽은 뒤 넘깁니다.
- **중단(`interruptWith`)된 요청**(400, 401, 404, 429, 502)도 응답을 보낸 뒤의 단계를 거치므로 사용량 줄이 남습니다. 응답 전송이 오류로 끝나도 남깁니다. 다만 응답 전송 중 스트림 오류는 Gateway의 응답 쓰기(`VertxHttpServerResponse.end`)가 로그만 남기고 정상 완료로 바꿉니다.
- 요청 타임아웃(`http.requestTimeout`)은 응답 단계 processor까지만 걸리고 응답 전송에는 걸리지 않습니다. 긴 스트림은 이 타임아웃으로 끊기지 않습니다.
- 요청 body는 entrypoint가 먼저 읽어도 endpoint가 다시 읽을 수 있고, 넘길 때 다음 provider에도 같은 body를 보냅니다. Gateway가 버퍼링한 요청 body를 캐시하기 때문입니다(`BufferFlow`).
- 응답 단계에서 body를 다루는 정책(`onChunks`, `onBody`)을 API에 넣으면 그 정책이 스트림을 끝까지 모읍니다. 그 API에서는 스트리밍이 되지 않습니다.

### reactor를 만드는 방법

```mermaid
flowchart LR
    A["LlmProxyApiReactorFactory<br/>(DefaultApiReactorFactory 상속)"] -->|"buildApiReactor(...) 재정의"| D["LlmApiReactor<br/>(AbstractApiReactor 상속)"]
    D -->|"생성자에서"| I["TokenLimitInvoker<br/>└ ModelRoutingInvoker (표가 있을 때)<br/>&nbsp;&nbsp;&nbsp;└ HttpEndpointInvoker"]
```

- 팩토리는 정책 관리자, endpoint 관리자, flow 체인 같은 부품 조립을 부모에서 물려받고, 인자 11개짜리 `buildApiReactor`만 재정의해 `LlmApiReactor`를 만듭니다.
- `LlmApiReactor`가 플러그인에서 `AbstractApiReactor`를 상속할 수 있도록 코어의 생성자와 추상 메서드 셋(`noEntrypointFailure`, `onTimeout`, `stopNow`)을 `protected`로 바꿨습니다. 접근 제한자만 바뀌었습니다.
- 단계를 옮겨 왔으므로 upstream이 `DefaultApiReactor`를 고쳐도 `LlmApiReactor`에는 들어오지 않습니다(10절).
- 라우팅 표가 있으면 API의 `failover` 설정은 쓰지 않습니다. 둘 다 있으면 시작할 때 WARN을 남깁니다.

## 4. 플러그인 사이의 데이터 계약: 컨텍스트 속성

| 속성 | 타입 | 쓰는 쪽 | 언제 없나 |
|---|---|---|---|
| `gravitee.attribute.api` | String | Gateway | 없지 않음 |
| `gravitee.attribute.plan` | String | 보안 체인 | 플랜 결정 전에 실패(401) |
| `gravitee.attribute.application` | String | 보안 체인 (keyless 플랜은 `1`) | 위와 같음 |
| `llm.model` | String | entrypoint | body가 JSON 객체가 아님, `model`이 문자열이 아님, body 없음(`GET /v1/models`), 경로 거절 |
| `llm.stream` | Boolean | entrypoint | 클라이언트가 `stream`을 보내지 않음(`false`로 채우지 않음) |
| `llm.response.model` | String | endpoint | 응답에 `usage`가 없음(provider 오류 등), 응답이 JSON도 SSE도 아님, provider까지 가지 않음. SSE는 사용량 이벤트가 지나갈 때 채움 |
| `llm.usage.prompt_tokens` | Long | endpoint | 위와 같음 |
| `llm.usage.completion_tokens` | Long | endpoint | 위와 같음 |
| `llm.usage.total_tokens` | Long | endpoint | 위와 같음 |

- **이름은 문자열 계약**입니다. entrypoint와 endpoint는 `public static final` 상수로 공개하고, reactor는 같은 문자열을 자기 상수로 둡니다. `LlmUsageProcessorTest`가 세 쪽 상수가 같은지 확인합니다.
- reactor는 속성 타입이 다르면(정책이 덮어쓴 경우) 그 필드를 없는 값으로 봅니다.
- 정책과 EL에서도 읽을 수 있습니다: `{#context.attributes['llm.model']}`, `{#context.attributes['plan']}`. `gravitee.attribute.` 접두어는 생략해도 됩니다.
- `LLM_PROXY` API에서는 EL의 `{#request.content}`, `{#request.jsonContent}`를 쓸 수 없습니다. Gateway가 이 변수를 `PROXY` 타입에만 넣습니다. body 기반 조건은 위 속성으로 씁니다.

## 5. 클라이언트 계약

### 허용 작업

| 메서드 | 경로 (API context path 아래) |
|---|---|
| `POST` | `/v1/chat/completions` |
| `GET` | `/v1/models` |

- 정확히 일치할 때만 허용합니다. 끝의 `/`나 대소문자가 다르면 다른 경로입니다. 쿼리 문자열은 비교에서 빼고 provider에는 그대로 전달합니다.
- 목록은 `AllowedOperations`의 코드에 있습니다. 설정으로 바꾸지 않습니다.

### 헤더

| 방향 | 전달하는 것 |
|---|---|
| 클라이언트 → provider | `Content-Type`, `Accept`만. 클라이언트의 `Authorization`은 보내지 않고, 설정된 provider 키가 있으면 `Authorization: Bearer <키>`를 붙임 |
| provider → 클라이언트 | 상태 코드, `Content-Type`, body |

### 오류

| 상황 | 상태 | 진단 키 | body | 어디서 |
|---|---|---|---|---|
| 키 없음, 틀린 키 | 401 | (플랜 보안 정책) | Gateway 기본 형식 | 보안 체인 |
| 허용하지 않은 경로·메서드 | 404 | `LLM_PATH_NOT_ALLOWED` | OpenAI 형식 `{"error":{"message","type":"invalid_request_error","param":null,"code":"path_not_allowed"}}` | entrypoint |
| 토큰 한도를 다 씀 | 429 | `LLM_TOKEN_LIMIT_EXCEEDED` | OpenAI 형식 `{"error":{...,"type":"tokens","code":"rate_limit_exceeded"}}` | reactor (`TokenLimitInvoker`) |
| `model`이 없는 채팅 요청 (라우팅 표가 있을 때) | 400 | `LLM_MODEL_MISSING` | OpenAI 형식, `"param":"model"` | reactor (`ModelRoutingInvoker`) |
| 표에 없는 모델 (라우팅 표가 있을 때) | 404 | `LLM_MODEL_NOT_FOUND` | OpenAI 형식, `"code":"model_not_found"` | reactor (`ModelRoutingInvoker`) |
| 맞는 endpoint 없음 | 503 | `NO_ENDPOINT_FOUND` | Gateway 기본 형식 | Gateway |
| provider 연결 실패 | 502 | `LLM_PROVIDER_UNREACHABLE` | Gateway 기본 형식 | endpoint |
| provider가 오류를 돌려줌 | provider 그대로 | 없음 | provider 그대로 | endpoint |

- 연결 실패, 5xx, 429는 같은 모델을 맡은 다음 그룹이 있으면 넘기고, 클라이언트는 다음 그룹의 응답을 받습니다. 마지막 그룹의 실패는 위 표대로 그대로 갑니다.
- OpenAI 형식 오류는 entrypoint와 reactor가 직접 만드는 것(400, 404, 429)뿐입니다. 401, 502, 503은 OpenAI SDK가 기대하는 형식이 아닙니다(10절).
- 404 메시지에는 클라이언트가 보낸 경로나 모델 이름이 들어갑니다. Jackson으로 만들어 이스케이프합니다.

## 6. 설정

API 정의 하나가 조립 단위입니다. 필요한 부분만 보이면 다음과 같습니다. gateway-home 템플릿(`llm-api.json`, `llm-limited-api.json`)과 테스트 API를 합친 예시입니다.

```json
{
  "id": "llm-api",
  "definitionVersion": "4.0.0",
  "type": "llm-proxy",
  "listeners": [
    {
      "type": "http",
      "paths": [{ "path": "/llm" }],
      "entrypoints": [{
        "type": "llm-proxy",
        "configuration": { "tokenLimits": [{ "plan": "keyless-plan", "tokens": 100000, "period": "MINUTE" }] }
      }]
    }
  ],
  "endpointGroups": [
    {
      "name": "openai",
      "type": "llm-openai",
      "sharedConfiguration": { "apiKey": "<provider 키 또는 secret 참조>", "models": ["gpt-4o-mini"] },
      "endpoints": [
        { "name": "openai-provider", "type": "llm-openai", "inheritConfiguration": true, "configuration": { "baseUrl": "https://api.openai.com" } }
      ]
    },
    {
      "name": "ollama",
      "type": "llm-openai",
      "sharedConfiguration": { "models": ["qwen2.5:0.5b"] },
      "endpoints": [
        { "name": "ollama-provider", "type": "llm-openai", "inheritConfiguration": true, "configuration": { "baseUrl": "http://127.0.0.1:11434" } }
      ]
    }
  ],
  "plans": [{ "id": "keyless-plan", "status": "published", "security": { "type": "key-less" } }]
}
```

| 플러그인 | 설정 | 필수 | 평가 시점 | 비고 |
|---|---|---|---|---|
| entrypoint `configuration.tokenLimits` | `[{plan, tokens, period}]` | 아니오 | **배포 때 한 번** (reactor가 읽음) | 플랜 id마다 기간(`MINUTE`, `HOUR`, `DAY`)당 토큰 수. 적지 않은 플랜은 제한 없음. 항목이 잘못되면 reactor를 만들지 않아 API가 배포되지 않음 |
| endpoint `configuration.baseUrl` | String | 예 | **배포 때 한 번** | `http`/`https`, host 필수. 경로가 있으면 앞에 붙임(`http://h/proxy` + `/v1/models` → `/proxy/v1/models`). 끝의 `/`는 뗌 |
| endpoint `sharedConfiguration.apiKey` | String, `@Secret` | 아니오 | **배포 때 한 번** | endpoint 그룹에 두고, endpoint가 `inheritConfiguration: true`로 물려받음. 비었으면 `Authorization`을 보내지 않음(로컬 Ollama) |
| endpoint 그룹 `sharedConfiguration.models` | String 배열 | 아니오 | **배포 때 한 번** (reactor가 읽음) | 그 그룹이 맡는 모델. 어느 그룹에든 있으면 라우팅 표가 생기고, 같은 모델을 맡은 그룹들은 정의 순서가 넘기기 순서. 문자열 배열이 아니면 API가 배포되지 않음 |

- 두 값은 EL과 secret 참조를 쓸 수 있지만 **배포 때** 평가합니다. 요청마다 다른 값을 쓸 수 없습니다. secret 값이 바뀌면 Gateway가 API를 다시 배포합니다.
- `baseUrl`이 잘못되면 connector를 만들지 않고 ERROR 로그를 남깁니다. Gateway는 그 endpoint를 건너뛰고, 요청은 503이 됩니다(Phase 2에서 관찰).
- reactor는 자기 설정이 없고, 위 두 값을 API 정의에서 읽습니다. API 정의 모델을 바꾸지 않으려고 고른 자리입니다.
- 라우팅 표가 있으면 그룹 이름과 endpoint 이름을 서로 다르게 지어야 합니다. Gateway는 이름으로 endpoint를 먼저 찾습니다.

## 7. 사용량 기록

요청마다 응답을 다 보낸 뒤 INFO 한 줄, 로거 `io.gravitee.plugin.reactor.llm.proxy.LlmUsageProcessor`. 같은 자리에서 `total_tokens`만큼 토큰 한도를 차감합니다.

```
llm.usage api=llm-key-api plan=apikey-plan application=app-demo status=200 stream=- requested_model=qwen2.5:0.5b model=qwen2.5:0.5b prompt_tokens=31 completion_tokens=10 total_tokens=41
```

| 필드 | 출처 |
|---|---|
| `api`, `plan`, `application` | Gateway 속성 |
| `status` | `ctx.response().status()`, 클라이언트에 보내는 최종 상태 |
| `stream`, `requested_model` | entrypoint 속성 |
| `model`, `*_tokens` | endpoint 속성 |

- 필드 순서는 고정이고, 없는 값은 `-`입니다.
- 값 안의 공백과 제어 문자는 `_`로 바꿉니다. 모델 이름은 클라이언트와 provider가 정하는 값이라, 그대로 쓰면 필드나 줄을 꾸며 넣을 수 있습니다.
- 줄을 만들다 예외가 나면 WARN만 남기고 요청은 그대로 끝납니다.
- `stream=true` 요청도 토큰 수가 남습니다. endpoint가 provider 요청에 `stream_options.include_usage=true`를 넣고, 마지막 사용량 이벤트에서 읽습니다. 클라이언트가 직접 요청하지 않았으면 그 이벤트는 클라이언트에 보내지 않습니다.
- 넘기기가 일어나면 `ModelRoutingInvoker`가 WARN 한 줄(`The LLM provider group '<그룹>' failed, handing over to '<다음 그룹>'`)을 남깁니다. 사용량 줄에는 어느 그룹이 답했는지 없습니다.

## 8. 보안 경계

| 보호하는 것 | 방법 | 코드 |
|---|---|---|
| provider 키 | endpoint 설정에만 있음. 클라이언트에게 가지 않고 로그에 남지 않음. `ProviderCall.toString()`은 헤더와 body를 빼고 씀 | `LlmOpenAiEndpointConnector.providerCall`, `ProviderCall` |
| provider를 클라이언트 자격으로 쓰는 것 | 클라이언트 `Authorization`을 전달하지 않음 | `FORWARDED_REQUEST_HEADERS` |
| provider의 다른 API | 허용 목록 밖은 provider 호출 전에 404 | `AllowedOperations` |
| 프롬프트·응답 내용 | 로그에 남기지 않음. 사용량 줄에는 모델과 숫자만 | `LlmUsageLine` |
| 로그 위조 | 공백·제어 문자 치환 | `LlmUsageLine`, `Usage` |
| 클라이언트 IP | 사용량 줄에 subscription id를 넣지 않음. keyless 플랜은 subscription id에 클라이언트 IP를 넣음 | `LlmUsageLine` |
| 소비자 인증 | 플랜의 보안 정책(API 키 등). reactor가 바꾸지 않고 그대로 씀 | 보안 체인 |
| provider 비용 | 표에 없는 모델과 한도를 다 쓴 소비자는 provider 호출 전에 거절. 클라이언트가 끊으면 provider 요청을 reset | `ModelRoutingInvoker`, `TokenLimitInvoker`, `ProviderClient` |
| 설정 오류 메시지의 키 | 라우팅 표를 읽다 실패해도 메시지에 그룹 설정 내용을 넣지 않음(같은 설정에 provider 키가 있음) | `ModelRoutes` |

## 9. 테스트 구조

| 층 | 무엇을 | 도구 | 수 |
|---|---|---|---|
| 단위 (entrypoint) | 허용 목록, body 필드 읽기, 오류 body, connector 동작 | JUnit 5, AssertJ, Mockito | 36 |
| 단위 (endpoint) | 주소 해석, usage 읽기, 설정 읽기, 스트림 요청 body(`include_usage`), SSE 이벤트 읽기 | 같음 | 55 |
| 단위 (reactor) | `canCreate`, 사용량 줄 형식, processor, 라우팅 표, 토큰 한도 설정과 예산(시계 주입) | 같음 | 37 |
| Gateway 테스트 (reactor 모듈) | 세 플러그인을 띄운 실제 Gateway로 요청: 중계, 계약 거절, 키 주입, 헤더, 오류 전달, 502, 사용량 줄(응답 뒤, 타임아웃), 속성 전달, reactor 없을 때 404, `PROXY` API와 함께 동작, 스트리밍(첫 이벤트 선도착, 사용량 이벤트), 라우팅과 넘기기, 토큰 한도 | tests-sdk, WireMock, Vert.x 테스트 서버 | 35 |
| 실행 확인 | gateway-home + 로컬 Ollama. `scripts/gateway-home/smoke.sh` 14개, API 키 플랜 수동 확인(Phase 3) | curl | |

- Gateway 테스트는 tests-sdk가 플랜 없는 API에 keyless 플랜을 붙인다는 점을 전제로 합니다(`plan=default_plan application=1`). 토큰 한도 테스트는 애플리케이션을 요청 헤더로 정하는 테스트 정책(`ApplicationFromHeaderPolicy`)으로 소비자를 나눕니다.
- 플러그인 하나만 바꾸더라도 reactor 모듈의 Gateway 테스트를 돌려야 세 플러그인의 계약을 확인할 수 있습니다. 바꾼 플러그인을 먼저 `install`해야 reactor 모듈이 새 jar를 씁니다.

## 10. 지금의 제약

| 제약 | 영향 | 근거 |
|---|---|---|
| provider 타임아웃 없음 | Vert.x `HttpClientOptions` 기본값(연결 60초, 응답 대기 제한 없음). 응답하지 않고 매달린 provider는 넘기지 못함 | `ProviderClient` |
| 넘기기는 그룹 사이에서만 | 한 그룹 안에 endpoint가 여럿이면 Gateway 부하 분산이 하나를 고르고, 그것이 실패하면 같은 그룹의 다른 endpoint가 아니라 다음 그룹으로 감 | `ModelRoutingInvoker` |
| 모델 이름을 바꿔 보내지 않음 | 넘겨받은 그룹의 provider에도 같은 모델 이름이 있어야 함. 별칭이나 비용 기반 선택 없음 | `ModelRoutes` |
| 토큰 한도는 노드 메모리 | 노드마다 따로 셈. 재시작이나 재배포하면 0. 동시에 들어온 요청은 한도를 넘을 수 있음. 응답 헤더(`x-ratelimit-*`, `Retry-After`) 없음 | `TokenBudget` |
| 응답 단계 body 정책은 스트림을 모음 | `onChunks`, `onBody`를 쓰는 정책이 있으면 스트리밍이 되지 않음 | 3절 |
| OpenAI 형식이 아닌 오류 | 401, 502, 503은 Gateway 기본 형식 | 5절 |
| 허용 작업이 코드에 고정 | 작업을 더하려면 entrypoint를 다시 빌드 | `AllowedOperations` |
| 사용량은 로그로만 | 집계하려면 로그를 수집해야 함. 어느 provider가 답했는지는 WARN 로그(넘기기)에만 | `LlmUsageProcessor` |
| 기본 실행기의 단계를 옮겨 옴 | upstream이 `DefaultApiReactor`를 고쳐도 `LlmApiReactor`에 들어오지 않음. 코어 `AbstractApiReactor`의 접근 제한자를 바꿈 | 3절 |
| 플러그인 id `llm-proxy`가 upstream 상용 entrypoint와 같음 | 두 zip을 같은 `plugins/`에 두면 안 됨 | `ObservabilityEntrypoints.LLM_PROXY` |
| 확인하지 않은 경우 | 클라이언트가 응답 도중 끊은 요청의 사용량 줄과 provider reset, 스트림 도중 provider가 끊겼을 때 클라이언트가 받는 것, 추적과 API 로깅을 켠 경우, 실제 API Key 플랜에서의 토큰 한도 | [Phase 3.5 단계 문서](../plans/llm-gw-phase3.5/README.md) |

## 11. 확장 자리: 형식이 다른 provider

여기는 설계가 아니라 **어디가 바뀌는지**의 지도입니다. 코드로 확인하지 않았습니다. 모델 라우팅(예전 이 절의 주제)은 3절과 6절대로 구현되었습니다.

```mermaid
flowchart LR
    M["ModelRoutingInvoker<br/>llm.model → 그룹"] --> G1["그룹 openai<br/>llm-openai"]
    M --> G2["그룹 anthropic<br/>새 endpoint 플러그인"]
    M --> G3["그룹 ollama<br/>llm-openai"]

    classDef planned stroke-dasharray: 5 5
    class G2 planned
```

| 바뀌는 곳 | 내용 |
|---|---|
| 새 endpoint 플러그인 | `LLM_PROXY`를 선언하고 OpenAI 형식 ↔ provider 형식을 변환. 스트림 이벤트 형식도 바꿔야 함. 사용량 속성 4개를 같은 이름으로 남기면 reactor, 사용량 줄, 토큰 한도는 바뀌지 않음 |
| API 정의 | 그 provider의 그룹에 `models`를 적음 |
| 바뀌지 않는 곳 | reactor의 처리 순서, 라우팅과 넘기기, 토큰 한도, 사용량 기록, 플랜과 정책, 클라이언트 계약 |

정할 것: 다른 형식의 클라이언트(Anthropic `/v1/messages`)도 받을지. 받는다면 entrypoint를 따로 두고 내부 형식을 정해야 합니다.
