# Gateway 내부 구조 2/3: config 배포

> **한 줄 요약**: API 정의 하나를 배포하면 **그 API 전용 reactor**가 하나 생긴다. reactor가 시작하면서 1편의 factory 표로 **connector를 미리 만들고**, 시작이 끝나면 **경로(acceptor)를 등록**한다. 이때부터 요청이 들어온다.

| 편 | 언제 | 끝나면 생기는 것 |
|---|---|---|
| 1. 부트스트랩 | Gateway 기동 때 1번 | 클래스로더, Spring 컨테이너, id → factory 표 |
| **2. config 배포** | API 배포 때마다 | **API마다 reactor, endpoint마다 connector, 경로 등록** |
| 3. 요청 처리 | 요청마다 | 요청마다 ctx, `connector.connect(ctx)` |

## 1. 배포는 어디서 오나

운영에서는 Console이 DB에 배포 이벤트를 쓰고, Gateway의 sync가 주기적으로 읽어 온다. 우리 gateway-home은 DB 없이 **local sync**를 쓴다. `apis/*.json` 파일 하나가 API 하나다.

```
apis/llm-api.json
{ "apiEvent": { ..., "payload": "<API 정의 JSON 문자열>" },   ← definitionVersion 4.0.0, listeners, endpointGroups, plans
  "subscriptions": [...], "apiKeys": [...] }                 ← 선택
```

기동 때에도 같은 경로를 탄다. 배포는 `VertxEmbeddedContainer`(포트 오픈)보다 **먼저** 끝난다. 그래서 포트가 열리는 순간에는 이미 경로가 등록돼 있다.

## 2. 배포 흐름

```mermaid
sequenceDiagram
    autonumber
    participant S as LocalApiSynchronizer<br/>(services-sync)
    participant A as ApiManagerImpl
    participant E as ReactorEventListener
    participant G as DefaultReactorHandler<br/>Registry
    participant F as DefaultApiReactorFactory
    participant R as DefaultApiReactor
    participant M as DefaultEndpointManager
    participant P as LlmOpenAi…Factory<br/>(1편의 표)

    S->>S: apis/*.json 읽기 → ReactableApi(v4 Api)로 변환
    S->>A: register(api)
    A->>A: enabled? plan 있음? (없으면 배포 안 함)
    A-)E: ReactorEvent.DEPLOY
    E->>G: create(api)
    G->>F: create(api)
    F-->>G: reactor (API 전용 EndpointManager 등을 조립)
    G->>R: start()
    R->>R: resource → policy 시작
    R->>M: endpointManager.start()
    M->>P: getFactoryById("llm-openai") → createConnector(ctx, config, shared)
    P-->>M: connector (설정 평가 완료)
    M->>M: connector.start() → 그룹에 등록
    R->>R: api service 시작
    G->>G: register: reactor.acceptors() 등록 (/llm/)
    A->>A: "API … has been deployed" (INFO)
```

| 구간 | 누가 (어디) | 하는 일 |
|---|---|---|
| ① 읽기 | `LocalSyncManager` → `LocalApiSynchronizer` (services-sync) | `apis/`의 `.json`을 읽어 `ApiMapper`로 변환. `definitionVersion`이 4면 v4 `Api` |
| ② 알리기 | `ApiManagerImpl.register` (handlers-api) | 켜져 있고 plan이 있으면 `ReactorEvent.DEPLOY` 발행 (이미 있으면 `UPDATE`) |
| ③ 만들기 | `ReactorEventListener` → `DefaultReactorHandlerRegistry.create` → `DefaultApiReactorFactory` | API 하나에 reactor 하나 조립. 이 안에서 **API 전용** `DefaultEndpointManager`, entrypoint resolver, policy manager를 만든다 |
| ④ 시작 | `DefaultApiReactor.doStart` | resource → policy → **`endpointManager.start()`** → api service 순서 |
| ⑤ connector | `DefaultEndpointManager.createAndStartEndpoint` (gateway-core) | endpoint의 `type`으로 factory를 찾고 `createConnector` → `connector.start()` → 그룹에 넣음 |
| ⑥ 경로 등록 | `DefaultReactorHandlerRegistry.register` | `reactor.acceptors()`(listener의 path, 예: `/llm/`)를 등록. **start가 성공한 reactor만** 등록된다 |

## 3. ⑤ 안쪽: 설정이 connector가 되기까지

```
apis/llm-api.json 의 endpoint configuration / sharedConfiguration (JSON 문자열)
→ DefaultEndpointManager.createAndStartEndpoint()
→ LlmOpenAiEndpointConnectorFactory.createConnector(deploymentContext, configuration, sharedConfiguration)
→ PluginConfigurationHelper.readConfiguration(...)       JSON → 설정 POJO
   + 생성된 *ConfigurationEvaluator.evalNow(ctx)          EL·secret을 배포 시점에 평가
→ new LlmOpenAiEndpointConnector(설정, 공유 설정)
```

- **shared 설정은 합치지 않고 고른다.** endpoint의 `inheritConfiguration`이 true면 그룹의 `sharedConfiguration`, false면 endpoint의 `sharedConfigurationOverride`를 쓴다.
- factory는 설정이 잘못되면 예외 대신 `null`을 돌려준다. 그러면 매니저가 `WARN … cannot be started. Skipped.`를 남기고 그 endpoint만 건너뛴다.

## 4. 짚을 포인트

- **reactor는 API마다 하나, connector는 배포 때 미리 만든다.** 요청 때는 이미 만들어진 connector를 고르기만 한다(3편).
- **"이 API는 llm-openai로 간다"는 정보는 reactor 안에 있다.** listener에는 endpoint 정보가 없다. reactor가 자기 API 정의의 `endpointGroups`로 전용 EndpointManager를 만들기 때문에, `/llm/`로 들어온 요청은 그 매니저의 connector만 볼 수 있다.
- **실패해도 다른 API에 영향이 없다.** 다만 실패 지점에 따라 증상이 다르다.

  | 실패 지점 | 결과 |
  |---|---|
  | plan 없음 / `enabled=false` | 배포 안 됨 → 경로 없음 → **404** |
  | reactor start 예외 | ERROR 로그, 경로 등록 안 함 → **404** |
  | factory 없음 (`type` 오타, 플러그인 미설치) | WARN `no factory of type […] found. Skipped.` → reactor는 뜸 → **503** `NO_ENDPOINT_FOUND` |
  | connector 생성 실패 (설정 오류) | WARN `cannot be started. Skipped.` → reactor는 뜸 → **503** |

- **재배포(UPDATE)는 새 경로를 먼저 등록하고 옛 경로를 지운다.** 그래서 바꾸는 동안에도 404가 나지 않는다. 새 reactor가 start에 실패하면 옛 것을 그대로 둔다.
- **local sync는 조금 다르다.** 5초마다 파일 변경을 감시하고, 수정되면 `unregister` 후 다시 `deployApi`한다(UPDATE 경로가 아님). 그런데 수정 처리 코드가 기존 정의를 v2 `Api` 타입으로 캐스팅한다. 그래서 **v4 API 파일은 수정해도 반영되지 않을 수 있다**(코드상 추정, 미검증). 우리 환경에서는 JSON을 고친 뒤 Gateway를 재시작하는 것이 확실하다.

## 5. 로그로 확인

기본(INFO) 로그에 찍히는 줄입니다(gateway-home 기동분).

```
[llm-api] AbstractApiReactorFactory - Creating Reactor Handler for api llm-api                ← ③
[llm-api] AbstractService           - Initializing service …LlmOpenAiEndpointConnector       ← ⑤ connector.start()
[llm-api] ApiManagerImpl            - API id[llm-api] name[llm-api] … has been deployed      ← ⑥ 이후
          VertxEmbeddedContainer    - Starting Vertx container and deploy Gateway HTTP Verticles  ← 포트 오픈
```

```bash
grep -E "Creating Reactor Handler|Initializing service .*Connector|has been deployed|Skipped|Vertx container" \
  ~/java/opensource/gravitee/gateway-home/logs/gravitee.log
```

`[llm-api]`처럼 대괄호 안에 API id가 찍힌다. connector 줄이 빠져 있고 `Skipped`가 보이면 ⑤에서 실패한 것이다.

## 6. 다음 편으로

3편(요청 처리)은 ⑥에서 등록한 acceptor에서 시작한다. 요청이 오면 dispatcher가 path로 acceptor를 찾아 reactor를 고르고, reactor가 자기 EndpointManager에서 connector를 골라 `connect(ctx)`를 호출한다.

---

근거: 이 저장소의 `LocalSyncManager`, `LocalApiSynchronizer`, `ApiMapper`(local), `ApiManagerImpl`, `ReactorEventListener`, `DefaultReactorHandlerRegistry`, `DefaultApiReactorFactory`, `DefaultApiReactor`, `DefaultEndpointManager`, `LlmOpenAiEndpointConnectorFactory`. 로그는 gateway-home 2026-12-01 기동분.
