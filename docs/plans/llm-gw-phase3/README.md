# LLM Gateway Phase 3 단계별 계획

[PLAN.md](../../PLAN.md)의 **Phase 3(통합 LLM Gateway: reactor + entrypoint + endpoint)**를 작은 단계로 나눈 실행 계획입니다. Phase 2([llm-gw](../llm-gw/README.md))와 같은 방식으로, 단계마다 플러그인 하나나 기능 하나를 붙이고 **자동 테스트와 curl로 검증한 뒤** 다음 단계로 넘어갑니다.

- 작성일: 2026-12-04
- 기준 브랜치: `chore/gateway-only`

## 시작 전에 코드로 확인한 사실 (2026-12-04)

PLAN.md Phase 3의 "열린 질문" 중 앞의 두 개는 코드로 답을 찾았습니다.

| 질문 | 답 | 근거 |
|---|---|---|
| reactor를 `DefaultApiReactorFactory` 상속으로 만들 수 있나 | **있음.** 상속하고 `canCreate()`만 바꾸면 됨 | `DefaultApiReactorFactory`는 필드와 `buildApiReactor`, `createTracingContext`가 `protected`임. `createTracingContext(api, apiType, module)`의 javadoc이 "LLM proxy reactor처럼 이 팩토리 위에 만든 하위 클래스"를 예로 듦. upstream의 LLM reactor도 같은 방식으로 보임 |
| 생성자 의존성 10여 개를 플러그인에서 받을 수 있나 | **받을 수 있음.** 플러그인 클래스가 자식 Spring 컨텍스트의 bean이 되고, 부모(Gateway) 컨텍스트의 bean으로 생성자 주입됨 | `DefaultReactorPluginManager.register()` → `PluginContextFactory.create()`. `AnnotationBasedPluginContextConfigurer`가 정책이 아닌 플러그인의 `clazz`를 `rootBeanDefinition`으로 등록함(javap). 주입할 bean은 `ApiHandlerConfiguration.defaultApiReactorFactory()`의 인자와 같음 |
| `LLM_PROXY` API가 배포까지 가나 | **감.** sync가 일반 v4 `Api`로 읽음 | local, distributed, repository의 `ApiMapper`가 모두 `LLM_PROXY`를 `PROXY`와 같은 분기로 처리함 |
| 지금 `LLM_PROXY` API를 맡는 실행기가 있나 | **없음.** 배포는 되지만 실행기가 만들어지지 않아 404 | `DefaultApiReactorFactory.canCreate()`는 `type == PROXY`만 받음. `ReactorFactoryManager.create()`는 `canCreate`가 참인 **모든** 팩토리로 실행기를 만들므로, LLM reactor는 `LLM_PROXY`만 받아야 함 |
| tests-sdk로 시험할 수 있나 | **있음** | `GatewayRunner.toReactableApi()`가 `NATIVE`, `EDGE` 외의 타입을 v4 `Api`로 읽음. `configureReactors()`로 넣은 플러그인은 실제와 같은 `ReactorPluginManager.register()`를 탐 |

새로 알게 된 제약도 두 가지 있습니다.

1. **entrypoint와 endpoint의 `supportedApi()`가 같아야 endpoint가 선택됩니다.** `HttpEndpointInvoker.resolveConnector()`가 `EndpointCriteria(entrypoint.supportedApi(), ...)`로 endpoint를 고르고, `EndpointCriteria`는 endpoint의 `supportedApi()`가 같은지 봅니다. gateway-api의 `HttpEntrypointSyncConnector`, `HttpEndpointSyncConnector`는 기본값이 `PROXY`입니다. 그래서 entrypoint `llm-proxy`가 `LLM_PROXY`를 돌려주면 **`llm-openai`도 `LLM_PROXY`로 바꿔야** 합니다. 바꾸지 않으면 `NO_ENDPOINT_FOUND`가 납니다. 2단계에서 둘을 함께 바꿉니다.
2. **플러그인 id `llm-proxy`는 upstream의 상용 entrypoint와 겹칩니다.** `ObservabilityEntrypoints.LLM_PROXY`가 `("llm-proxy", "gravitee-entrypoint-llm-proxy")`입니다. 이 Gateway에는 그 zip이 없으므로 지금은 충돌하지 않습니다. 같은 `plugins/` 폴더에 두 zip을 함께 두면 안 됩니다.

## 확정한 결정

| 항목 | 결정 |
|---|---|
| reactor 구현 | `DefaultApiReactorFactory`를 상속한 `LlmProxyApiReactorFactory`. `canCreate()`는 V4, `type == LLM_PROXY`, HTTP listener가 있는 API만 받음. 그 밖의 단계 순서(보안, 플랜, flow, 정책, endpoint 호출)는 그대로 씀 |
| 모듈 위치 | reactor: `gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy`. entrypoint: `gravitee-apim-plugin/gravitee-apim-plugin-entrypoint/gravitee-apim-plugin-entrypoint-llm-proxy`. 둘 다 in-repo |
| Gateway 의존성 | reactor 모듈은 `gravitee-apim-gateway-handlers-api`를 `provided`로 씀(Gateway lib에 이미 있음). zip에 Gateway jar를 넣지 않음 |
| 플러그인 id | PLAN.md대로 reactor, entrypoint 모두 `llm-proxy`. reactor와 entrypoint는 플러그인 타입이 달라 서로 충돌하지 않음 |
| 검증 방식 | Phase 2와 같음. tests-sdk + WireMock 자동 테스트 먼저, 그다음 gateway-home curl |
| Phase 2 테스트 | 지우지 않고 **설정만 바꿔** 계속 돌림. 1단계에서는 API 정의만 `LLM_PROXY`로, 2단계에서는 entrypoint도 `llm-proxy`로 바꾼 버전을 돌림 |

## 사전 학습과의 관계

PLAN.md의 "사전 학습"(Policy·Flow, Plan·보안, Resource, EL·Secret) 중 Policy·Flow와 Plan·보안은 2026-12-03에 코드로 확인해 PLAN.md에 적었습니다. **1~4단계는 사전 학습의 나머지에 기대지 않습니다.** 상속한 reactor가 그 기능을 바꾸지 않고 그대로 물려받기 때문입니다. 남은 사전 학습(05편 이후 문서, API Key 플랜 실습)은 **5단계 전까지** 마칩니다. 5단계의 소비자별 사용량 기록과 "먼저 쓸 테스트" 5번(플랜과 정책이 `LLM_PROXY`에서도 동작)이 그 결과를 씁니다.

2026-12-04에 남은 사전 학습을 마쳤습니다. 결과는 [gateway-internals 05~08편](../../gateway-internals/05-policy-flow.md)과 PLAN.md의 "사전 학습에서 새로 알게 된 것", "열린 질문에 대한 의견"에 있습니다.

## 단계

| 단계 | 붙이는 것 | 검증 포인트 | 상태 |
|---|---|---|---|
| 1 | [reactor `llm-proxy` 뼈대](01-reactor-skeleton.md) | `LLM_PROXY` API가 이 reactor로 배포되고, `http-proxy` entrypoint + `llm-openai` endpoint로 Phase 2 테스트가 통과함. 플러그인이 없으면 `LLM_PROXY` API는 404. `PROXY` API는 기존 실행기가 맡음 | 완료 (2026-12-04) |
| 2 | [entrypoint `llm-proxy` 뼈대](02-entrypoint-skeleton.md) | entrypoint를 `llm-proxy`로 바꿔도 Phase 2 테스트가 통과함. 두 플러그인의 `supportedApi()`를 `LLM_PROXY`로 맞춤 | 완료 (2026-12-04) |
| 3 | [클라이언트 계약을 entrypoint로 옮김](03-client-contract.md) | 허용 목록 밖 경로가 entrypoint에서 거절되고 endpoint는 호출되지 않음. endpoint의 허용 목록 코드는 지움 | 완료 (2026-12-04) |
| 4 | [요청 정보 전달](04-request-fields.md) | entrypoint가 읽은 `model`, `stream`을 endpoint와 reactor가 컨텍스트 속성으로 읽음. body가 JSON이 아니어도 요청은 통과 | 완료 (2026-12-04) |
| 5 | [reactor의 LLM 전용 처리: 사용량 기록](05-usage-log.md) | 요청 한 건의 API, 플랜, 애플리케이션, 모델, 토큰 수가 한 줄로 기록됨. 실패한 요청도 응답은 그대로 감 | 완료 (2026-12-04) |
| 6 | [gateway-home 반영과 정리](06-wrap-up.md) | 템플릿 변경과 세 zip 추가는 1~2단계에서 마침. `/llm`, `/echo` 스모크 통과. 세 플러그인의 역할 경계 정리 | 완료 (2026-12-07) |

단계 문서(`01-reactor-skeleton.md` 등)는 각 단계를 시작할 때 씁니다. 형식은 Phase 2와 같습니다. 끝에 **결과**, **코드 변경 기록**, **시행착오**를 둡니다.

## 1단계 미리 보기: reactor 뼈대

### 만들 것

| 파일 | 내용 |
|---|---|
| `pom.xml` | parent `gravitee-apim-plugin-reactor`. `gravitee-apim-gateway-handlers-api`(provided), 테스트용 tests-sdk, `entrypoint-http-proxy`, `endpoint-llm-openai` |
| `LlmProxyApiReactorFactory` | `DefaultApiReactorFactory` 상속. 생성자는 부모의 22개 인자 생성자를 그대로 받음. `canCreate()`만 재정의 |
| `plugin.properties` | `id=llm-proxy`, `type=reactor`, `class=...LlmProxyApiReactorFactory` |
| assembly | Phase 2와 같은 zip 구성 |

### 먼저 쓸 테스트

1. `canCreate()` 단위 테스트: `LLM_PROXY` + HTTP listener는 참, `PROXY`, `MESSAGE`, HTTP listener가 없는 `LLM_PROXY`, V2 API는 거짓.
2. Gateway 테스트(플러그인 등록): `LLM_PROXY` API로 `POST /v1/chat/completions`가 provider(WireMock)까지 가고 응답이 그대로 돌아옴. Phase 2 테스트 7개를 이 구성으로 돌림.
3. Gateway 테스트(플러그인 미등록): 같은 `LLM_PROXY` API는 404. 1번이 이 reactor 덕분에 통과한다는 것을 보여 줌.
4. 같은 Gateway에 `PROXY` API를 함께 배포하면 그 API는 그대로 동작함.

### 이 단계에서 정할 것

- 추적 모듈 이름. `createTracingContext(api, "API_V4", module)`로 바꿀 수 있지만 1단계에서는 기본값(`apim`)을 그대로 둡니다. OpenTelemetry를 붙일 때 다시 봅니다.
- `@Autowired(required = false) List<InstrumenterTracerFactory>`처럼 부모 설정에서 선택 주입하는 인자가 자식 컨텍스트에서도 비어 있는 목록으로 들어오는지. 2번 테스트가 Gateway를 띄우며 확인합니다.

## 남은 열린 질문

| 질문 | 언제 정하나 | 지금의 후보 |
|---|---|---|
| reactor의 LLM 전용 처리를 어디에 거나. `buildApiReactor()`는 `DefaultApiReactor`를 직접 만들고, 그 생성자는 인자가 20개가 넘음 | 5단계에서 정함 | `ApiProcessorChainFactory`를 상속해 after-handle processor를 하나 더하고, `buildApiReactor`를 재정의해 그 팩토리로 `DefaultApiReactor`를 만듦([5단계](05-usage-log.md)) |
| 사용량 기록 위치 | 5단계에서 정함 | endpoint가 응답 body에서 읽어 속성으로 넘기고, reactor가 요청이 끝날 때 한 번 로그로 기록. v4 `Metrics.additionalMetrics`로 옮기는 것은 Phase 5 |
| 클라이언트 계약을 entrypoint에 둘지 policy에 둘지 | 3단계 시작 전 | entrypoint(PLAN.md 결정). 정책은 API 정의에서 빠뜨릴 수 있지만 entrypoint는 `LLM_PROXY` API에서 늘 실행됨 |
| 스트리밍 응답(SSE) | Phase 5 | 이 Phase에서는 구조가 막지 않는지만 확인 |

## 이번 계획에서 하지 않는 것

- 새 provider endpoint 추가(Anthropic 등). Phase 5
- 진짜 스트리밍, 토큰 quota, 응답 캐시. Phase 5
- Console, Management API에서 `LLM_PROXY` API를 만드는 경로. 이 Gateway는 local sync(`apis/*.json`)만 씀
