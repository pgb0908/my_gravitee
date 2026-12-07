# 1단계: 독립 리액터 `LlmApiReactor`

[Phase 3.5 계획](README.md)의 1단계입니다. 기능은 더하지 않고, `LLM_PROXY` API를 실행하는 객체를 `DefaultApiReactor`에서 새 클래스 `LlmApiReactor`로 바꿉니다. 하나만 달라집니다. **사용량 줄을 응답을 다 보낸 뒤에 남깁니다.** 2단계(스트리밍)에서 토큰 수가 스트림이 끝나야 정해지기 때문입니다.

- 시작일: 2026-12-07

## 시작 전에 확인한 것

| 질문 | 답 | 근거 |
|---|---|---|
| 기본 리액터가 쓰는 도우미를 플러그인에서 쓸 수 있나 | **있음.** `HookHelper`, `InterruptionHelper`, `UnexpectedErrorReporter`, `PolicyActionExecutor`, `LoggingHook`, `TracingHook`, `InvokerTracingHook`, `AccessPointHttpAcceptor`, `AnalyticsContext`, `LoggingContext`, `CompletableReactorChain`, `InvokerAdapter`, `ComponentScope`, `HttpEndpointInvoker`, `FailoverInvoker`, `ProcessorChain`, `FlowChain`이 모두 public. 정책 동작 큐(`drainOn...Actions`)도 public | 각 클래스 선언 |
| `AbstractApiReactor`를 상속할 수 있나 | **코어를 고쳐야 함.** 생성자와 `noEntrypointFailure`, `onTimeout`, `stopNow`가 package-private | `AbstractApiReactor.java` |
| 응답 청크를 바꾸는 정책을 테스트에서 쓸 수 있나 | **있음.** `HttpPlainResponse.onChunks(FlowableTransformer)` | `gravitee-gateway-api` 7.2.0-alpha.3 (javap) |
| 테스트에서 요청 타임아웃을 줄 수 있나 | **있음.** `configureGateway`에서 `http.requestTimeout` | `HttpRequestTimeoutV4EmulationIntegrationTest` |

## 정한 것

| 항목 | 결정 | 이유 |
|---|---|---|
| `AbstractApiReactor` | 코어에서 생성자와 추상 메서드 세 개를 `protected`로 바꾸고 `LlmApiReactor`가 상속함 | 요청 타임아웃, 종료 대기, entrypoint 호출을 다시 짜지 않음. 접근 제한자만 바뀌어 기존 동작은 같음 |
| API Product | 뺌. 보안 체인에는 `apiProductRuntimeRegistry`로 `null`을 넘김 | `LLM_PROXY` API는 API Product에 넣지 않고, 이 Gateway는 local sync만 씀. `null`은 기본 리액터에서도 "API Product를 쓰지 않음"의 뜻 |
| failover | API 정의의 `failover`는 지금처럼 그대로 따름 | 1단계는 동작을 바꾸지 않음. 3단계에서 라우팅과 함께 다시 봄 |
| 사용량 기록 | `LlmUsageProcessor`를 그대로 두고, 리액터가 `ctx.response().end(ctx)` 다음에 직접 부름. after-handle processor 체인에는 넣지 않음 | 계획 문서는 이름을 바꾸자고 했지만, 바꾸면 이 클래스의 로거를 쓰는 기존 테스트를 고쳐야 함. "기존 테스트를 고치지 않음"을 우선함 |
| `LlmProxyApiProcessorChainFactory` | 지움. 리액터는 기본 `ApiProcessorChainFactory`를 씀 | 사용량 processor를 끼우려고만 있던 클래스 |

## 먼저 쓸 테스트

| # | 테스트 | 바꾸기 전 결과 |
|---|---|---|
| 1 | provider가 SSE로 답하고, 응답 청크가 끝날 때 토큰 수를 채우는 테스트 정책(`TokensOnResponseEndPolicy`)을 두면 사용량 줄에 그 토큰 수가 남음 (`LlmProxyUsageAfterResponseGatewayTest`) | 실패. 사용량 줄이 `total_tokens=-` |
| 2 | 요청 타임아웃(`http.requestTimeout`)이 걸리면 504이고 사용량 줄이 `status=504`로 남음 (같은 클래스) | 통과. Phase 3에서 확인하지 않은 경우를 메우는 안전망 |
| 3 | 기존 Gateway 테스트 전부를 고치지 않고 통과 | 통과 유지 |

계획에 있던 "팩토리가 만든 리액터가 `LlmApiReactor`인지" 단위 테스트는 쓰지 않았습니다. 클래스 이름은 구현이고, 동작이 바뀐 것은 1번이 보여 줍니다.

## 결과 (2026-12-07)

- 리액터 모듈 테스트 34개(새 테스트 2개 포함)가 모두 통과. 기존 테스트 파일은 고치지 않음.
- `gravitee-apim-gateway-handlers-api`의 리액터 테스트(`*ApiReactor*Test`) 127개 통과. 접근 제한자 변경이 기존 동작을 바꾸지 않음.
- gateway-home: 다시 빌드·조립해 재시작한 뒤 `GATEWAY_URL=http://localhost:28082 scripts/gateway-home/smoke.sh`의 6개가 모두 통과. 플러그인 zip에 `LlmApiReactor`가 들어 있고 Gateway 로그에 이 리액터가 찍힘.

## 코드 변경 기록

| 파일 | 변경 |
|---|---|
| `AbstractApiReactor` (코어) | 생성자와 `noEntrypointFailure`, `onTimeout`, `stopNow`를 `protected`로 |
| `DefaultApiReactor`, `TcpApiReactor` (코어) | 위 세 메서드의 재정의를 `protected`로. 부모보다 좁힐 수 없어서 |
| `LlmApiReactor` (새 파일) | 기본 리액터의 단계를 같은 순서로 옮김. API Product 관련 단계는 뺌. 사용량 기록은 `ctx.response().end(ctx)` 뒤. 응답 전송이 실패해도 기록 |
| `LlmProxyApiReactorFactory` | `buildApiReactor`가 `LlmApiReactor`를 만듦. 부모의 기본 `apiProcessorChainFactory`를 그대로 넘김. API Product 레지스트리 조회는 지움 |
| `LlmProxyApiProcessorChainFactory` | 지움 |
| `LlmUsageProcessor` | 설명만 "응답을 보낸 뒤"로 |

## 시행착오

- 처음 쓴 테스트 정책은 `response.onChunks(...)`로 청크 끝을 잡았는데, 고치기 전에도 통과했습니다. `onChunks`는 정책이 실행되는 그 자리에서 청크를 끝까지 읽는 API입니다(`BufferFlow.onChunks`가 `chunks.ignoreElements()`를 돌려주고, 정책 체인이 그것을 구독함). 그래서 토큰 수가 응답 단계에서 이미 채워졌습니다. 청크를 구독하지 않고 `response.chunks(response.chunks().doOnComplete(...))`로 감싸기만 하도록 바꾸자 기대대로 실패했습니다.
- **2단계에 주는 영향**: 응답 단계에서 `onChunks`나 `onBody`를 쓰는 정책이 API에 있으면, 그 정책이 스트림을 끝까지 모읍니다. 그런 API에서는 진짜 스트리밍이 되지 않습니다. 2단계 문서에 제약으로 적어야 합니다.

## 확인하지 않은 것

- 클라이언트가 응답 도중 연결을 끊었을 때 사용량 줄이 남는지. 응답 전송이 오류로 끝나면 남기도록 짰지만, 요청 처리 자체가 취소(dispose)되는 경우에는 남지 않을 수 있음. 자동 테스트가 없음
- 추적(OpenTelemetry)과 API 로깅(`analytics.logging`)을 켠 경우. 기본 리액터에서 옮겨 왔지만 이 모듈 테스트는 둘 다 끈 상태로만 돎
