# LLM Gateway Phase 3.5 단계별 계획: 독립 LLM 리액터

Phase 3([llm-gw-phase3](../llm-gw-phase3/README.md))에서 만든 LLM Gateway를 **실제로 쓸 수 있는 LLM Gateway**로 키우는 계획입니다. 지금의 "LLM 리액터"는 기본 리액터(`DefaultApiReactor`)에 사용량 기록 단계 하나를 끼운 것입니다. 이번에는 **LLM 전용 리액터 클래스를 따로 두고**, 그 리액터가 아니면 만들기 어려운 세 기능을 붙입니다.

1. 진짜 스트리밍(SSE) 중계와 스트림 중 토큰 집계
2. 모델 기반 라우팅과 장애 시 다른 provider로 넘기기
3. 소비자별 토큰 사용 한도

Phase 3와 같은 방식으로, 단계마다 기능 하나를 붙이고 **자동 테스트와 curl로 검증한 뒤** 다음 단계로 넘어갑니다.

- 작성일: 2026-12-07
- 기준 브랜치: `chore/gateway-only`
- PLAN.md와의 관계: [PLAN.md](../../PLAN.md) Phase 5(LLM 기능 확장, 백로그)의 "스트리밍(SSE) 중계", "여러 provider와 모델 라우팅", "토큰 사용량 기반 제한", "provider 타임아웃, 재시도, 장애 시 다른 provider로 넘기기"를 앞당겨 하는 것입니다.

## 왜 리액터를 따로 두나

세 기능은 모두 **요청 하나의 앞과 뒤를 함께 봐야** 합니다. entrypoint, endpoint, 정책 중 어느 하나만으로는 그 자리를 갖지 못합니다.

| 기능 | 앞에서 할 일 | 뒤에서 할 일 | 기본 리액터로 어려운 이유 |
|---|---|---|---|
| 스트리밍 사용량 | 스트림 사용량 요청을 켬 | 스트림이 **끝난 뒤** 사용량 기록 | 지금 사용량 단계(after-handle)는 응답을 쓰기 시작하기 전에 돕니다. 스트림이 끝나는 시점은 그보다 늦습니다 |
| 라우팅과 넘기기 | 모델로 후보 provider 목록을 정함 | 실패하면 **클라이언트에 아무것도 보내기 전에만** 다음 후보로 다시 호출 | 기본 흐름은 endpoint를 한 번 부르고 끝납니다. Gateway의 failover는 재시도할 수 있지만 모델별 후보 목록을 모릅니다 |
| 토큰 한도 | 남은 한도를 확인하고 막음 | 실제 토큰 수를 차감 | 응답 단계 정책은 스트림이 끝나기 전에 돌아서 토큰 수를 아직 모릅니다 |

## 시작 전에 코드로 확인한 사실 (2026-12-07)

| 질문 | 답 | 근거 |
|---|---|---|
| 리액터가 지켜야 할 계약은 큰가 | **작음.** `api()`, `handle(ctx)`, `acceptors()`, 시작과 종료 | `ApiReactor`, `ReactorHandler`(`gravitee-apim-gateway-reactor`) |
| 기본 리액터를 상속하지 않은 선례가 있나 | **있음.** `TcpApiReactor`(238줄)는 `AbstractApiReactor`를 상속해 흐름을 직접 짬. `DefaultApiReactor`는 965줄 | `handlers-api`의 `v4` 패키지 |
| 플러그인이 `AbstractApiReactor`를 상속할 수 있나 | **없음.** 생성자와 추상 메서드(`noEntrypointFailure`, `onTimeout`, `stopNow`)가 package-private. 다른 패키지의 플러그인은 이 메서드를 구현할 수 없음 | `AbstractApiReactor.java` |
| 리액터에 넣을 부품을 조립해 주는 곳이 있나 | **있음.** `AbstractApiReactorFactory.create()`가 정책 관리자, endpoint 관리자, 리소스, flow 체인 팩토리를 만든 뒤 `buildApiReactor(...)`를 부름. 지금 LLM 팩토리가 이것을 재정의하고 있음 | `DefaultApiReactorFactory`, `LlmProxyApiReactorFactory` |
| 보안 체인, flow 체인을 리액터 밖에서 만들 수 있나 | **있음.** `HttpSecurityChain`은 public 클래스이고 생성자도 public. flow 체인은 `FlowChainFactory`(v4)의 public 메서드로 만듦 | `v4/security/HttpSecurityChain.java`, `v4/flow/FlowChainFactory.java` |
| Ollama가 스트림에서 토큰 수를 주나 | **줌. 단, 요청에 `"stream_options":{"include_usage":true}`가 있을 때만.** 마지막 `data:` 청크가 `"choices":[]`, `"usage":{...}`. 없으면 토큰 수가 오지 않음 | gateway-home의 Ollama(`qwen2.5:0.5b`)에 curl로 확인 |
| 지금 endpoint는 스트림을 흘려보내나 | **아님.** `ProviderClient`가 `response.body()`로 응답 전체를 읽은 뒤 `chunks(Flowable.just(...))`로 한 번에 넘김 | `ProviderClient`, `LlmOpenAiEndpointConnector.writeResponse` |
| Gateway의 failover를 그대로 쓸 수 있나 | **일부만 맞음.** EL 조건(`failureCondition`)으로 응답 상태를 보고 재시도하고, `forceNextEndpointOnFailure`로 endpoint를 바꿔 가며 부름. 하지만 후보 목록은 모델을 모름. `slowCallDuration`(기본 2초)이 호출 전체에 걸린 타임아웃이라 긴 생성을 끊을 수 있음 | `reactive/core/failover/FailoverInvoker` |
| endpoint를 이름으로 고르는 자리가 있나 | **있음.** 속성 `gravitee.attribute.request.endpoint`에 `<그룹 또는 endpoint 이름>:`을 넣으면 `HttpEndpointInvoker`가 그것을 고름 | `HttpEndpointInvoker.resolveConnector` |
| 토큰 한도를 이미 구현한 것이 있나 | **없음.** 이 저장소와 로컬 Maven 저장소에 토큰 기반 제한 정책이 없음 | `grep` |

## 확정한 결정

| 항목 | 결정 |
|---|---|
| 재사용 범위 | **(a) 인증, 플랜, 정책 흐름을 독립 리액터 안에서 그대로 씀**(2026-12-07). 조직 flow, 보안 체인, 플랜 flow, API flow, 내부 flow, processor 체인(로깅, 지표)을 같은 순서로 돌림 |
| 리액터 클래스 | 새 클래스 `LlmApiReactor`. `DefaultApiReactor`를 상속하지 않음 |
| 팩토리 | `LlmProxyApiReactorFactory`는 지금처럼 `DefaultApiReactorFactory`를 상속해 부품 조립을 물려받고, `buildApiReactor(...)`에서 `LlmApiReactor`를 만듦 |
| entrypoint와 endpoint | 계속 씀. 클라이언트 계약은 entrypoint가, provider 연결은 endpoint가 맡는 Phase 3의 경계를 유지. 리액터는 둘을 조율함 |
| 노드 구성 | PLAN.md 결정대로 **단일 노드 우선.** 토큰 한도는 노드 메모리에 두고, 저장소는 인터페이스 뒤에 숨겨 나중에 Redis로 바꿀 수 있게 함 |
| 검증 방식 | Phase 3와 같음. tests-sdk + WireMock 자동 테스트 먼저, 그다음 gateway-home curl과 `smoke.sh` |
| 회귀 안전망 | Phase 3 리액터 모듈의 Gateway 테스트(`LlmProxyReactorGatewayTest` 등)를 **고치지 않고** 계속 통과시킴. 1단계의 완료 조건 |

## 단계

| 단계 | 붙이는 것 | 검증 포인트 | 상태 |
|---|---|---|---|
| 1 | [독립 리액터 `LlmApiReactor`](01-llm-reactor.md) | 기존 Gateway 테스트가 모두 그대로 통과함. 만들어지는 리액터가 `DefaultApiReactor`가 아님. 사용량 줄이 응답을 다 보낸 뒤 남음 | 완료 (2026-12-07) |
| 2 | [진짜 스트리밍과 스트림 사용량](02-streaming.md) | 첫 청크가 마지막 청크보다 먼저 클라이언트에 도착함. `stream=true` 요청도 사용량 줄에 토큰 수가 남음 | 완료 (2026-12-07) |
| 3 | [모델 기반 라우팅과 넘기기](03-routing.md) | 모델에 따라 다른 provider가 호출됨. 첫 후보가 5xx, 429, 연결 실패면 다음 후보가 응답함. 표에 없는 모델은 OpenAI 형식 404 | 완료 (2026-12-08) |
| 4 | [소비자별 토큰 한도](04-token-limits.md) | 한도를 넘은 소비자는 OpenAI 형식 429. 다른 소비자는 영향 없음. 기간이 지나면 다시 허용 | 완료 (2026-12-08) |
| 5 | [gateway-home 반영과 정리](05-wrap-up.md) | 스모크에 스트리밍, 라우팅, 한도 확인 추가. 설계 문서(v2)와 아키텍처 문서 갱신 | 완료 (2026-12-08, `final-arch.md` 제외) |

단계 문서(`01-llm-reactor.md` 등)는 각 단계를 시작할 때 씁니다. 형식은 Phase 3와 같고, 끝에 **결과**, **코드 변경 기록**, **시행착오**를 둡니다.

## 핵심 소스코드

Phase 3.5의 코드를 읽을 때 따라갈 길을 두 갈래로 모았습니다. **핸들러 등록**은 Gateway가 뜨고 API가 배포될 때 한 번 일어나고, **요청 처리**는 요청마다 일어납니다. 표는 위에서 아래로 실제로 불리는 순서입니다. 줄 번호는 2026-12-08 작업 트리 기준이라 코드가 바뀌면 어긋날 수 있습니다.

### 핸들러 등록: 플러그인 적재부터 리액터 생성까지

**① Gateway 기동: 리액터 플러그인을 적재해 팩토리를 등록함**

| 순서 | 소스 | 하는 일 |
|---|---|---|
| 1 | [plugin.properties](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/resources/plugin.properties) | `type=reactor`, `class=LlmProxyApiReactorFactory`. Gateway가 이 플러그인을 리액터 플러그인으로 알아봄 |
| 2 | [ReactorPluginHandler.register](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-handler/src/main/java/io/gravitee/apim/plugin/reactor/internal/ReactorPluginHandler.java#L58) | `type=reactor` 플러그인을 받아 플러그인 관리자에 넘김 |
| 3 | [DefaultReactorPluginManager.register](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-handler/src/main/java/io/gravitee/apim/plugin/reactor/internal/DefaultReactorPluginManager.java#L60) | 플러그인용 Spring 컨텍스트를 만들어 팩토리 빈을 꺼내고, [팩토리 관리자에 등록](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-handler/src/main/java/io/gravitee/apim/plugin/reactor/internal/DefaultReactorPluginManager.java#L74)함 |
| 4 | [ReactorFactoryManager.register](../../../gravitee-apim-gateway/gravitee-apim-gateway-reactor/src/main/java/io/gravitee/gateway/reactive/reactor/v4/reactor/ReactorFactoryManager.java#L42) | 기본 팩토리 목록에 LLM 팩토리를 더함 |

**② API 배포: 정의에 맞는 리액터를 만들고 시작함**

| 순서 | 소스 | 하는 일 |
|---|---|---|
| 1 | [ReactorEventListener.onEvent](../../../gravitee-apim-gateway/gravitee-apim-gateway-reactor/src/main/java/io/gravitee/gateway/reactor/handler/ReactorEventListener.java#L40) | 배포(`DEPLOY`) 이벤트를 받아 핸들러 레지스트리에 넘김 |
| 2 | [DefaultReactorHandlerRegistry.create](../../../gravitee-apim-gateway/gravitee-apim-gateway-reactor/src/main/java/io/gravitee/gateway/reactor/handler/impl/DefaultReactorHandlerRegistry.java#L46) → [prepare](../../../gravitee-apim-gateway/gravitee-apim-gateway-reactor/src/main/java/io/gravitee/gateway/reactor/handler/impl/DefaultReactorHandlerRegistry.java#L55) | 리액터를 만들어 시작하고 [등록](../../../gravitee-apim-gateway/gravitee-apim-gateway-reactor/src/main/java/io/gravitee/gateway/reactor/handler/impl/DefaultReactorHandlerRegistry.java#L73)함 |
| 3 | [ReactorFactoryManager.create](../../../gravitee-apim-gateway/gravitee-apim-gateway-reactor/src/main/java/io/gravitee/gateway/reactive/reactor/v4/reactor/ReactorFactoryManager.java#L47) | `canCreate`가 참인 **모든** 팩토리로 리액터를 만듦. 그래서 LLM 팩토리는 `LLM_PROXY`가 아닌 API를 절대 받으면 안 됨 |
| 4 | [LlmProxyApiReactorFactory.canCreate](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/LlmProxyApiReactorFactory.java#L114) | V4, `LLM_PROXY`, HTTP 리스너인 API만 받음 |
| 5 | [AbstractApiReactorFactory.create](../../../gravitee-apim-gateway/gravitee-apim-gateway-handlers/gravitee-apim-gateway-handlers-api/src/main/java/io/gravitee/gateway/reactive/handlers/api/v4/AbstractApiReactorFactory.java#L88) | 정책·endpoint·리소스 관리자와 flow 체인 팩토리를 조립한 뒤 `buildApiReactor`를 부름 |
| 6 | [LlmProxyApiReactorFactory.buildApiReactor](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/LlmProxyApiReactorFactory.java#L134) | 조립된 부품으로 `LlmApiReactor`를 만듦 |
| 7 | [LlmApiReactor 생성자](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/LlmApiReactor.java#L168) | invoker 체인 `TokenLimitInvoker → ModelRoutingInvoker → HttpEndpointInvoker`를 만듦. 한도는 [TokenLimits.of](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/TokenLimits.java#L70)가 entrypoint 설정에서 읽음 |
| 8 | [LlmApiReactor.endpointInvoker](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/LlmApiReactor.java#L243) | 라우팅 표([ModelRoutes.of](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/ModelRoutes.java#L45))가 있으면 모델 라우팅을 쓰고, 없으면 API failover나 기본 endpoint를 씀 |
| 9 | [LlmApiReactor.doStart](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/LlmApiReactor.java#L587) | 정책·리소스·endpoint 관리자와 보안 체인을 시작함 |
| 10 | [LlmApiReactor.acceptors](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/LlmApiReactor.java#L548) | 이 API가 받을 host·path를 내놓음. 레지스트리가 이것을 [등록](../../../gravitee-apim-gateway/gravitee-apim-gateway-reactor/src/main/java/io/gravitee/gateway/reactor/handler/impl/DefaultReactorHandlerRegistry.java#L200)해 요청 라우팅에 씀 |

### 요청 처리: 요청 하나가 지나가는 길

**① 리액터를 찾아 넘김**

| 순서 | 소스 | 하는 일 |
|---|---|---|
| 1 | [DefaultHttpRequestDispatcher.dispatch](../../../gravitee-apim-gateway/gravitee-apim-gateway-reactor/src/main/java/io/gravitee/gateway/reactive/reactor/DefaultHttpRequestDispatcher.java#L158) | 모든 HTTP 요청의 입구 |
| 2 | [httpAcceptorResolver.resolve](../../../gravitee-apim-gateway/gravitee-apim-gateway-reactor/src/main/java/io/gravitee/gateway/reactive/reactor/DefaultHttpRequestDispatcher.java#L215) | host·path로 acceptor를, 그래서 리액터를 찾음 |
| 3 | [apiReactor.handle 호출](../../../gravitee-apim-gateway/gravitee-apim-gateway-reactor/src/main/java/io/gravitee/gateway/reactive/reactor/DefaultHttpRequestDispatcher.java#L295) | 실행 맥락을 만들어 리액터에 넘김 |

**② `LlmApiReactor`의 요청 흐름**

| 순서 | 소스 | 하는 일 |
|---|---|---|
| 1 | [LlmApiReactor.handle](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/LlmApiReactor.java#L272) | 맥락 속성, 지표, invoker를 준비함 |
| 2 | [LlmApiReactor.handleRequest](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/LlmApiReactor.java#L317) | **흐름 전체가 한 메서드에 있음.** 조직 flow → 보안 체인 → entrypoint → 내부·플랜·API flow → endpoint 호출 → 응답 flow → 응답 전송 → 사용량 기록 |
| 3 | [AbstractApiReactor.handleEntrypointRequest](../../../gravitee-apim-gateway/gravitee-apim-gateway-handlers/gravitee-apim-gateway-handlers-api/src/main/java/io/gravitee/gateway/reactive/handlers/api/v4/AbstractApiReactor.java#L89) | entrypoint를 골라 요청 처리를 맡김([흐름에서 부르는 자리](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/LlmApiReactor.java#L324)) |
| 4 | [LlmProxyEntrypointConnector.handleRequest](../../../gravitee-apim-plugin/gravitee-apim-plugin-entrypoint/gravitee-apim-plugin-entrypoint-llm-proxy/src/main/java/io/gravitee/plugin/entrypoint/llm/proxy/LlmProxyEntrypointConnector.java#L81) | 허용된 OpenAI 경로만 통과시키고, [본문의 `model`·`stream`을 속성으로 남김](../../../gravitee-apim-plugin/gravitee-apim-plugin-entrypoint/gravitee-apim-plugin-entrypoint-llm-proxy/src/main/java/io/gravitee/plugin/entrypoint/llm/proxy/LlmProxyEntrypointConnector.java#L107) |
| 5 | [LlmApiReactor.invokeBackend0](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/LlmApiReactor.java#L436) | flow가 끝나면 invoker 체인을 부름([흐름에서 부르는 자리](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/LlmApiReactor.java#L331)) |

**③ invoker 체인: 한도 → 라우팅 → endpoint (4단계, 3단계)**

| 순서 | 소스 | 하는 일 |
|---|---|---|
| 1 | [TokenLimitInvoker.invoke](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/TokenLimitInvoker.java#L50) | [TokenBudget.isExhausted](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/TokenBudget.java#L45)로 확인해 한도를 다 쓴 소비자는 provider를 부르지 않고 429 |
| 2 | [ModelRoutingInvoker.invoke](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/ModelRoutingInvoker.java#L66) | `GET /v1/models`는 직접 답함. 모델이 없으면 400, 표에 없으면 404. 있으면 후보 그룹 목록으로 넘어감 |
| 3 | [ModelRoutingInvoker.invoke(그룹, 순번)](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/ModelRoutingInvoker.java#L86) | 그룹 이름을 지정해 endpoint를 부름. 5xx·429·연결 실패면 [실패한 응답을 버리고](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/ModelRoutingInvoker.java#L116) 다음 그룹으로 넘김 |
| 4 | [HttpEndpointInvoker.invoke](../../../gravitee-apim-gateway/gravitee-apim-gateway-core/src/main/java/io/gravitee/gateway/reactive/core/v4/invoker/HttpEndpointInvoker.java#L84) → [resolveConnector](../../../gravitee-apim-gateway/gravitee-apim-gateway-core/src/main/java/io/gravitee/gateway/reactive/core/v4/invoker/HttpEndpointInvoker.java#L108) | 지정된 그룹에서 [endpoint를 하나 골라](../../../gravitee-apim-gateway/gravitee-apim-gateway-core/src/main/java/io/gravitee/gateway/reactive/core/v4/invoker/HttpEndpointInvoker.java#L143) 커넥터를 부름 |

**④ provider 호출과 스트리밍 (2단계)**

| 순서 | 소스 | 하는 일 |
|---|---|---|
| 1 | [LlmOpenAiEndpointConnector.connect](../../../gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai/src/main/java/io/gravitee/plugin/endpoint/llm/openai/LlmOpenAiEndpointConnector.java#L98) | 요청 본문을 준비해 provider를 부름. 닿지 못하면 502 |
| 2 | [ProviderRequestBody.prepare](../../../gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai/src/main/java/io/gravitee/plugin/endpoint/llm/openai/ProviderRequestBody.java#L34) | `stream=true`면 `stream_options.include_usage`를 켬 |
| 3 | [ProviderClient.send](../../../gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai/src/main/java/io/gravitee/plugin/endpoint/llm/openai/provider/ProviderClient.java#L45) | Vert.x HTTP 클라이언트로 호출. [응답 본문은 청크 단위로 넘기고](../../../gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai/src/main/java/io/gravitee/plugin/endpoint/llm/openai/provider/ProviderClient.java#L79), 클라이언트가 끊으면 provider 요청을 리셋함 |
| 4 | [LlmOpenAiEndpointConnector.relay](../../../gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai/src/main/java/io/gravitee/plugin/endpoint/llm/openai/LlmOpenAiEndpointConnector.java#L139) | 이벤트 스트림은 이벤트마다 흘려보내고, 그 밖의 응답은 다 읽은 뒤 넘김 |
| 5 | [SseUsageTap.apply](../../../gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai/src/main/java/io/gravitee/plugin/endpoint/llm/openai/SseUsageTap.java#L52) → [relay](../../../gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai/src/main/java/io/gravitee/plugin/endpoint/llm/openai/SseUsageTap.java#L63) | 청크를 SSE 이벤트로 다시 묶어 사용량 이벤트를 찾고, Gateway가 켠 사용량 이벤트는 클라이언트에 보내지 않음 |
| 6 | [LlmOpenAiEndpointConnector.exposeUsage](../../../gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai/src/main/java/io/gravitee/plugin/endpoint/llm/openai/LlmOpenAiEndpointConnector.java#L212) | 응답 모델과 토큰 수를 맥락 속성(`llm.usage.*`)에 남김 |

**⑤ 응답을 다 보낸 뒤 (1단계, 4단계)**

| 순서 | 소스 | 하는 일 |
|---|---|---|
| 1 | [LlmApiReactor.recordUsageOnceSent](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/LlmApiReactor.java#L369) | 응답 전송이 끝난 뒤(실패해도) 사용량을 기록함. 스트림의 토큰 수는 이때에야 알 수 있음 |
| 2 | [LlmUsageProcessor.execute](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/LlmUsageProcessor.java#L46) | 요청마다 사용량 줄 하나를 남김 |
| 3 | [TokenLimitInvoker.recordUsedTokens](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/TokenLimitInvoker.java#L75) | [TokenBudget.consume](../../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/TokenBudget.java#L58)으로 `total_tokens`를 한도에서 차감함 |

**참고: 3.5 다음에 붙은 정책.** [LlmPromptGuardPolicy.onRequest](../../../gravitee-apim-plugin/gravitee-apim-plugin-policy/gravitee-apim-plugin-policy-llm-prompt-guard/src/main/java/io/gravitee/policy/llm/promptguard/LlmPromptGuardPolicy.java#L51)는 ②의 API flow 안에서 돌고, 금지어가 든 프롬프트를 endpoint 호출 전에 400으로 막습니다.

## 1단계: 독립 리액터 `LlmApiReactor`

기능을 더하지 않고 리액터만 바꿉니다. 동작은 지금과 같아야 하며, 기존 테스트가 그것을 확인합니다.

### 만들 것

| 파일 | 내용 |
|---|---|
| `LlmApiReactor` (reactor 모듈, 새 파일) | `ApiReactor<Api>` 구현. 요청 흐름은 아래 "흐름" 순서. 부품(보안 체인, flow 체인, processor 체인, invoker, 정책·리소스·endpoint 관리자)은 팩토리에서 받아 조합함 |
| `LlmProxyApiReactorFactory` | `buildApiReactor(...)`가 `LlmApiReactor`를 만듦. `DefaultApiReactor` 생성 코드는 지움 |
| `LlmProxyApiProcessorChainFactory` | 지움. 사용량 기록은 리액터가 응답을 다 보낸 뒤 직접 부름 |
| `LlmUsageProcessor` | processor가 아니라 리액터가 부르는 사용량 기록기로 바꿈(이름도 맞춰 바꿈) |

### 흐름 (기본 리액터와 같은 순서, LLM 자리를 표시)

```
조직 flow(요청) → 보안 체인 → entrypoint 요청 처리 → 내부 flow → 플랜 flow → API flow
 → [3단계: 라우팅] → [4단계: 한도 확인] → endpoint 호출 ⟲ [3단계: 넘기기]
 → API flow·플랜 flow·내부 flow(응답) → 조직 flow(응답) → entrypoint 응답 처리
 → 응답 전송 완료 → [사용량 기록] → [4단계: 토큰 차감]
```

### 이 단계에서 정할 것

- **`AbstractApiReactor`를 어떻게 다룰지.** 추천은 Gateway 코어에서 이 클래스의 생성자와 추상 메서드를 `protected`로 바꾸고 `LlmApiReactor`가 상속하는 것입니다. 요청 타임아웃, 종료 대기, entrypoint 호출을 다시 짜지 않아도 됩니다. 바꾸는 것은 접근 제한자 네 곳뿐이라, upstream 수정을 가져올 때 충돌이 작습니다. 다른 방법은 `ApiReactor`를 직접 구현하고 이 부분을 옮겨 오는 것입니다. 코어는 그대로지만 약 100줄을 복사해야 합니다.
- **기본 리액터에서 빼는 것.** API Product flow(`executeProductFlowChains`, `pinApiProductRuntime`)는 빼는 것을 추천합니다. `LLM_PROXY` API는 API Product에 넣지 않으며, 이 Gateway는 Management API 없이 local sync만 씁니다. 그 밖의 단계는 모두 유지합니다.

### 먼저 쓸 테스트

1. 단위 테스트: 팩토리가 `LLM_PROXY` API로 만든 리액터는 `LlmApiReactor`임.
2. 기존 Gateway 테스트 전부(`LlmProxyReactorGatewayTest`, `LlmProxyRequestFieldsGatewayTest`, `LlmProxyApiGatewayTest`, `LlmProxyApiWithoutReactorGatewayTest`)를 고치지 않고 통과. API Key 플랜과 header 변환 정책 테스트가 (a) 결정을 확인함.
3. 사용량 줄이 응답 전송이 끝난 뒤 남는지 확인하는 테스트(로그 캡처). 지금은 전송 전에 남으므로 이 테스트가 먼저 실패해야 함.
4. 요청 타임아웃(`http.requestTimeout`)이 걸리면 504가 나고 사용량 줄이 남음. Phase 3에서 확인하지 않은 경우이므로 여기서 메움.

## 2단계: 진짜 스트리밍과 스트림 사용량

### 바꾸는 곳

| 위치 | 내용 |
|---|---|
| endpoint `ProviderClient` | 응답 body를 끝까지 읽지 않고 청크 단위 `Flowable<Buffer>`로 넘김 |
| endpoint | `stream=true` 요청이면 provider로 보내는 body에 `stream_options.include_usage=true`를 넣음. provider마다 방법이 다르므로 endpoint가 맡음 |
| endpoint | 청크를 흘려보내면서 SSE `data:` 줄을 읽어, 사용량 청크가 지나가면 사용량 속성 4개를 채움. 청크를 모아 두지 않음 |
| reactor | 사용량 기록은 1단계에서 이미 응답 전송 뒤로 옮겼으므로 바꾸지 않음. 사용량 줄의 `stream=true`에 토큰 수가 채워짐 |

### 이 단계에서 정할 것

- **클라이언트가 사용량 청크를 요청하지 않았을 때.** 추천: Gateway가 켠 사용량 청크(`"choices":[]`)는 클라이언트에 보내지 않음. 요청하지 않은 클라이언트가 `choices[0]`을 읽다가 실패할 수 있습니다. 클라이언트가 직접 `include_usage`를 보냈다면 그대로 전달합니다.
- 청크 경계에서 `data:` 줄이 잘리는 경우의 처리. SSE 줄 단위로 다시 묶어서 읽습니다.
- provider가 스트림 도중 연결을 끊었을 때 클라이언트에 무엇을 보낼지. 이미 응답 헤더가 나갔으므로 상태 코드를 바꿀 수 없습니다. 연결을 끊고 사용량 줄에 오류로 남기는 것을 추천합니다.

### 먼저 쓸 테스트

1. 단위 테스트: SSE 사용량 읽기. 사용량 청크가 한 청크에 있을 때, 두 청크에 걸쳐 잘렸을 때, 없을 때, `[DONE]`만 있을 때.
2. Gateway 테스트: WireMock이 SSE를 청크 단위로 지연해 보낼 때(`withChunkedDribbleDelay`) 클라이언트가 청크를 여러 번에 나눠 받음. 시간에 기대는 테스트라 불안정할 수 있으므로, 받은 청크 수로 확인하는 방법을 먼저 시도합니다.
3. Gateway 테스트: `stream=true` 요청의 provider 요청 body에 `include_usage`가 들어가고, 사용량 줄에 토큰 수가 남음.
4. Gateway 테스트: 클라이언트가 `include_usage`를 보내지 않았으면 사용량 청크가 클라이언트 응답에 없음.
5. 회귀: `stream=false` 요청은 지금과 같은 응답과 사용량 줄.

## 3단계: 모델 기반 라우팅과 넘기기

### 동작

1. entrypoint가 남긴 `llm.model`로 **후보 endpoint 그룹 목록**을 정합니다.
2. 첫 후보 그룹을 `gravitee.attribute.request.endpoint`로 지정해 endpoint를 부릅니다.
3. 연결 실패, 5xx, 429이면 **클라이언트에 응답 헤더를 보내기 전에 한해** 다음 후보로 다시 부릅니다. 스트림이 시작된 뒤에는 넘기지 않습니다.
4. 후보를 모두 실패하면 OpenAI 형식 502로 답합니다.
5. 표에 없는 모델은 provider를 부르지 않고 OpenAI 형식 404(`model_not_found`)로 답합니다.

Gateway의 `FailoverInvoker`는 쓰지 않습니다. 후보가 모델마다 다르고, 호출 전체에 걸린 타임아웃이 긴 생성을 끊을 수 있기 때문입니다(위 "확인한 사실"). 대신 이 리액터 안에 후보 목록을 도는 짧은 반복을 둡니다.

### 이 단계에서 정할 것

- **라우팅 표를 어디에 둘지.** 추천: 각 endpoint 그룹의 `sharedConfiguration`에 그 그룹이 맡는 모델 목록(`models`)을 둡니다. 같은 모델을 여러 그룹이 가지면 API 정의의 그룹 순서가 넘기기 순서입니다. provider와 모델이 한곳에 모이고, API 정의 모델(`gravitee-apim-definition`)을 바꾸지 않습니다. 정의 모델을 바꾸면 Automation API와 CRD 쪽 넘김 절차(AGENTS.md)가 따라옵니다.
- **`GET /v1/models`.** 추천: provider를 부르지 않고 라우팅 표의 모델을 OpenAI 형식 목록으로 답합니다. 클라이언트가 이 Gateway에서 쓸 수 있는 모델만 보게 됩니다.
- **provider 타임아웃.** 연결 타임아웃과 첫 바이트까지의 타임아웃을 endpoint 설정에 둡니다. 생성 전체 시간은 제한하지 않습니다.
- 표에 없는 모델을 기본 그룹으로 보낼지. 추천은 거절입니다. 비용이 큰 provider로 모르는 모델이 흘러가는 것을 막습니다.

### 먼저 쓸 테스트

1. 단위 테스트: 라우팅 표. 모델 하나에 그룹 하나, 여러 그룹, 표에 없는 모델, `model` 없음.
2. Gateway 테스트: WireMock 두 개를 서로 다른 provider로 두고, 모델에 따라 다른 쪽이 호출됨.
3. Gateway 테스트: 첫 provider가 503, 429, 연결 거부일 때 두 번째가 응답하고, 클라이언트는 200을 받음. 사용량 줄에 실제로 응답한 provider가 남음.
4. Gateway 테스트: 모든 provider가 실패하면 OpenAI 형식 502.
5. Gateway 테스트: 표에 없는 모델은 404이고 provider는 호출되지 않음.
6. Gateway 테스트: 스트림 도중 실패하면 다음 provider를 부르지 않음.

## 4단계: 소비자별 토큰 한도

### 동작

1. 한도의 단위는 **API + 플랜 + 애플리케이션**입니다. keyless 플랜은 애플리케이션이 `1`이라 모든 호출자가 한 한도를 나눠 씁니다.
2. 라우팅 뒤, endpoint를 부르기 전에 남은 한도가 0 이하면 OpenAI 형식 429(`rate_limit_exceeded`)로 답하고 provider를 부르지 않습니다.
3. 응답 전송이 끝나면(스트림 포함) 사용량의 `total_tokens`를 차감합니다.
4. 기간은 고정 창(분, 시간, 일)으로 시작합니다.

### 이 단계에서 정할 것

- **한도 설정을 어디에 둘지.** 추천: `llm-proxy` entrypoint의 `configuration`에 플랜 id별 한도를 둡니다. 플랜은 API 정의 안에 있어 플랜 id로 가리킬 수 있고, 3단계와 같은 이유로 API 정의 모델을 바꾸지 않습니다. 다른 후보는 토큰 한도 **정책**을 따로 만들어 플랜 flow에 두는 것입니다. Gravitee다운 방식이지만, 응답 전송 뒤 차감 단계가 리액터에 있어야 해서 둘로 나뉩니다.
- **동시 요청으로 한도를 넘는 것.** 확인 시점에 차감하지 않으므로, 한도가 거의 찼을 때 동시에 들어온 요청은 모두 통과합니다. 추천은 이를 허용하고 문서에 적는 것입니다. `max_tokens`만큼 미리 예약하는 방식은 그다음 개선으로 둡니다.
- **사용량을 모를 때.** provider가 사용량을 주지 않으면 차감할 값이 없습니다. 2단계에서 스트림도 사용량을 받게 되므로 남는 경우는 provider 오류 응답 정도입니다. 차감하지 않고 사용량 줄에 `-`로 남깁니다.
- 응답 헤더. OpenAI처럼 `x-ratelimit-remaining-tokens`를 줄지.

### 먼저 쓸 테스트

1. 단위 테스트: 한도 저장소. 차감, 창이 바뀌면 초기화, 키별 분리. 시계는 주입해서 시간에 기대지 않음.
2. Gateway 테스트: 한도 100 토큰, WireMock이 매번 `total_tokens=60` 응답. 두 번째 요청까지는 200, 세 번째는 429이고 provider는 두 번만 호출됨.
3. Gateway 테스트: 다른 애플리케이션(API Key 플랜의 다른 키)은 같은 시점에 200.
4. Gateway 테스트: 스트림 요청의 토큰도 차감됨.
5. Gateway 테스트: 한도에 걸린 요청도 사용량 줄에 `status=429`로 남음.

## 5단계: gateway-home 반영과 정리

- `llm-api.json` 템플릿에 라우팅 표와 한도 예시를 넣음. 실제 provider 키는 넣지 않음.
- `smoke.sh`에 스트리밍(청크가 여럿), 표에 없는 모델(404), 한도 초과(429) 확인을 더함.
- 설계 문서 [v2-llm-gateway.md](../../architecture/v2-llm-gateway.md)의 흐름, 속성 계약, 제약 표를 갱신하고, 아키텍처 문서([final-arch.md](../../architecture/final-arch.md) 등)에서 "LLM 리액터가 흐름을 물려받음" 설명을 바꿈.
- gateway-home의 Gateway 포트가 28082인 것을 README 예시와 맞춤.

## 위험과 되돌리기

| 위험 | 대응 |
|---|---|
| 독립 리액터가 기본 리액터의 세부 동작(타임아웃, 오류 처리, 로깅, 종료)을 빠뜨림 | 1단계에서 기능을 더하지 않고 기존 테스트로 같은 동작을 확인한 뒤에 넘어감. 4번 테스트(타임아웃)를 새로 둠 |
| upstream이 `DefaultApiReactor`를 고쳐도 `LlmApiReactor`에는 들어오지 않음 | Phase 3의 `buildApiReactor` 복사와 같은 종류의 위험이 더 커짐. upstream 추적을 끊는 계획(PLAN.md 2단계)과 맞물리므로 받아들이고, 옮겨 온 단계 목록을 단계 문서에 남김 |
| 코어의 `AbstractApiReactor` 접근 제한자 변경 | 접근 제한자만 바꾸므로 기존 동작은 같음. 되돌리려면 그 커밋만 되돌리면 됨 |
| 되돌리기 | 단계마다 따로 커밋. 1단계를 되돌리면 Phase 3 상태로 돌아감 |

## 이번 계획에서 하지 않는 것

- 형식이 다른 provider(Anthropic 등)와 형식 변환. 3단계의 라우팅이 OpenAI 호환 provider 둘로 검증되면 다음에 함
- 오류 정규화 전체. 이번에는 이 계획이 새로 만드는 오류(404 모델 없음, 429 한도, 502 모든 후보 실패)만 OpenAI 형식으로 답함. 보안 체인의 401 등은 그대로
- 노드 사이에 한도 공유(Redis). 저장소 인터페이스만 둠
- 의미 캐시, 프롬프트 가드레일, 비용 계산, 지표 내보내기
- Console, Management API에서 `LLM_PROXY` API를 만드는 경로
- TCP와 HTTP 프록시 리액터 변경

## 확인하지 않은 것

- OpenAI 본 서비스의 스트림 사용량 청크 형식. Ollama로만 확인했고, OpenAI 문서상 같은 형식으로 알려져 있음
- Gateway의 응답 `chunks()`가 청크를 모으지 않고 바로 클라이언트에 쓰는지. 2단계 2번 테스트가 확인함
- `FailoverInvoker`의 endpoint 순환 목록이 API 전체인지 그룹 안인지. 이 계획은 쓰지 않으므로 확인하지 않음
- 응답 전송이 끝난 뒤의 자리(`ctx.response().end(ctx)` 다음)가 클라이언트가 연결을 끊은 경우에도 도는지. 1단계에서 확인함
