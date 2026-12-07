# 3단계: 모델 기반 라우팅과 넘기기

[Phase 3.5 계획](README.md)의 3단계입니다. 요청의 `model`을 보고 **그 모델을 맡은 endpoint 그룹**으로 보냅니다. 첫 그룹이 실패하면 **클라이언트에 아무것도 보내기 전에 한해** 같은 모델을 맡은 다음 그룹으로 다시 보냅니다.

- 시작일: 2026-12-08

## 시작 전에 확인한 것

| 질문 | 답 | 근거 |
|---|---|---|
| endpoint 그룹을 이름으로 고를 수 있나 | **있음.** 내부 속성 `failover.endpointName`에 이름을 넣으면 `HttpEndpointInvoker`가 그 이름으로 endpoint를 고르고 속성을 지움. 이름은 endpoint 이름을 먼저, 없으면 그룹 이름으로 찾음. 요청 경로는 건드리지 않음 | `HttpEndpointInvoker.resolveConnector`, `DefaultEndpointManager.next` |
| 같은 요청으로 endpoint를 두 번 불러도 되나 | **됨.** Gateway의 `FailoverInvoker`가 같은 방식으로 다시 부름. 다시 부르기 전에 실행 실패 속성(`ATTR_INTERNAL_EXECUTION_FAILURE`)과 응답 헤더를 지움 | `FailoverInvoker.invoke`, `restoreContextState` |
| endpoint의 연결 실패는 어떻게 오나 | `ctx.interruptWith(502)`로 끝남. 오류는 `InterruptionFailureException`이고 상태 코드를 담고 있음 | `LlmOpenAiEndpointConnector.connect` |
| provider의 오류 응답은 어떻게 오나 | 상태와 body를 그대로 응답에 넣고 정상 완료함. JSON 응답은 끝까지 읽은 뒤 넣음 | `LlmOpenAiEndpointConnector.relay` |
| 요청 body를 다시 읽을 수 있나 | **있음.** entrypoint가 `bodyOrEmpty()`로 읽어 Gateway가 캐시함. endpoint가 다시 읽어도 같은 body | 2단계 확인 |
| provider 타임아웃이 있나 | **없음.** `HttpClientOptions` 기본값(연결 타임아웃 60초, 응답 대기 제한 없음) | `ProviderClient` |

## 정한 것

| 항목 | 결정 | 이유 |
|---|---|---|
| 라우팅 표 | 각 endpoint 그룹의 `sharedConfiguration.models`(문자열 배열). 같은 모델을 여러 그룹이 가지면 API 정의의 그룹 순서가 넘기기 순서 | 계획의 추천. API 정의 모델을 바꾸지 않음 |
| 표가 없을 때 | 어느 그룹에도 `models`가 없으면 Phase 3 동작 그대로(기본 endpoint 선택, API의 `failover` 설정) | 기존 API와 기존 테스트를 바꾸지 않음 |
| 표가 잘못됐을 때 | `models`가 문자열 배열이 아니면 리액터를 만들 때 실패해 API가 배포되지 않음 | 잘못된 설정으로 엉뚱한 provider에 보내지 않음 |
| 표에 없는 모델 | provider를 부르지 않고 OpenAI 형식 404(`model_not_found`) | 계획의 추천. 모르는 모델이 비싼 provider로 가지 않게 함 |
| `model`이 없는 채팅 요청 | OpenAI 형식 400(`invalid_request_error`, `param: model`) | 고를 그룹이 없음. OpenAI도 `model`을 필수로 받음 |
| `GET /v1/models` | provider를 부르지 않고 표의 모델을 OpenAI 형식 목록으로 답함. 순서는 그룹 순서에서 처음 나온 순서 | 계획의 추천. 클라이언트가 이 Gateway에서 쓸 수 있는 모델만 봄 |
| 넘기는 조건 | endpoint가 5xx로 중단(연결 실패 등), 또는 provider 응답이 5xx나 429 | 다른 provider라면 성공할 수 있는 실패. 400, 401, 404 같은 요청 문제는 다음 provider에서도 같으므로 넘기지 않음 |
| 마지막 후보도 실패 | 그 실패를 그대로 전달(provider 응답이면 상태와 body 그대로, 연결 실패면 지금처럼 502) | 계획은 "OpenAI 형식 502"였으나 바꿈. 후보가 하나일 때 provider의 429와 그 안내를 502로 바꾸면 클라이언트가 다시 시도할 근거를 잃음. 기존 "provider 오류를 그대로 전달" 동작과도 맞음 |
| 실패한 응답 | 다음 후보를 부르기 전에 그 응답 body를 끝까지 읽어 버리고, 응답 헤더를 지움 | provider 연결을 붙잡아 두지 않고, 실패한 응답의 헤더가 성공한 응답에 섞이지 않음 |
| 스트림 | 응답 상태가 2xx면 넘기지 않음. 스트림이 시작된 뒤의 실패도 넘기지 않음 | 2xx 응답은 그대로 클라이언트에 감. 이미 보낸 내용을 되돌릴 수 없음 |
| API의 `failover` 설정 | 표가 있으면 쓰지 않음. 둘 다 있으면 리액터 시작 때 warn으로 한 번 남김 | 두 재시도가 겹치면 호출 수를 예측할 수 없음 |
| 사용량 줄 | 바꾸지 않음. 어느 provider가 답했는지는 넣지 않음 | 줄 형식을 바꾸면 기존 테스트와 읽는 쪽을 함께 고쳐야 함. 5단계에서 다시 봄 |
| OpenAI 형식 오류 본문 | 리액터 모듈에 따로 둠 | entrypoint의 `OpenAiError`는 다른 플러그인(다른 클래스 로더)이라 쓸 수 없음 |

**이번 단계에서 하지 않는 것**: provider 타임아웃(연결, 첫 바이트). 계획에서는 이 단계에서 정하기로 했지만 미룹니다. 그래서 **응답하지 않고 매달린 provider는 넘기지 못합니다.** 요청 body 크기 한도도 하지 않습니다.

## 먼저 쓸 테스트

| # | 테스트 | 종류 |
|---|---|---|
| 1 | 라우팅 표: 모델 하나에 그룹 하나, 여러 그룹(정의 순서), 표에 없는 모델, `models`가 없는 그룹, 전체가 비었을 때, 목록 순서(중복 없이 처음 나온 순서), `models`가 배열이 아니거나 문자열이 아닌 원소가 있으면 실패 | 단위 (`ModelRoutesTest`) |
| 2 | 모델에 따라 그 모델을 맡은 provider만 호출됨 | Gateway (`LlmProxyRoutingGatewayTest`) |
| 3 | 첫 provider가 503, 429면 다음 provider가 답하고 클라이언트는 200과 그 body를 받음 | Gateway |
| 4 | 첫 provider에 연결할 수 없으면 다음 provider가 답함 | Gateway |
| 5 | 첫 provider가 400이면 넘기지 않고 400을 그대로 전달 | Gateway |
| 6 | 모든 후보가 실패하면 마지막 후보의 응답을 그대로 전달 | Gateway |
| 7 | 표에 없는 모델은 OpenAI 형식 404이고 provider는 호출되지 않음. `model`이 없으면 400 | Gateway |
| 8 | `GET /v1/models`는 표의 모델 목록이고 provider는 호출되지 않음 | Gateway |
| 9 | 회귀: 표가 없는 API(기존 테스트 전부)는 지금과 같음 | Gateway |

계획에 있던 "스트림 도중 실패하면 다음 provider를 부르지 않음"은 2xx 응답을 넘기지 않는다는 것과 같은 규칙이라 5번과 2번이 함께 보여 줍니다.

## 결과 (2026-12-08)

- 리액터 모듈 테스트 55개(새 `ModelRoutesTest` 9개, `LlmProxyRoutingGatewayTest` 9개 포함)가 모두 통과. 기존 테스트는 고치지 않음.
- 새 Gateway 테스트 9개는 바꾸기 전에 모두 실패함(라우팅이 없어 첫 그룹인 연결 불가 provider로만 가서 502).
- endpoint 모듈은 설정 스키마만 바뀌었고 기존 테스트가 모두 통과.
- gateway-home에서는 확인하지 않음. 5단계에서 스모크와 함께 확인.

## 코드 변경 기록

| 파일 | 변경 |
|---|---|
| `ModelRoutes` (리액터, 새 파일) | 그룹의 `sharedConfiguration.models`로 모델별 그룹 목록을 만듦. 잘못된 `models`는 거부. 오류 메시지에 설정 내용을 넣지 않음(provider 키가 함께 있음) |
| `ModelRoutingInvoker` (리액터, 새 파일) | 모델의 그룹을 차례로 부르고, 5xx 중단, 5xx, 429면 실패한 응답을 버리고 다음 그룹으로. `GET /v1/models`는 표로 답함. 표에 없는 모델 404, `model` 없음 400 |
| `OpenAiBodies` (리액터, 새 파일) | 리액터가 직접 답하는 OpenAI 형식 본문(오류, 모델 목록) |
| `LlmApiReactor` | 표가 있으면 `ModelRoutingInvoker`를 씀. API `failover`가 함께 있으면 warn |
| 리액터 `pom.xml` | `jackson-databind`를 `provided`로 추가(entrypoint, endpoint와 같은 방식) |
| endpoint `sharedConfiguration/schema-form.json` | `models`(문자열 배열) 추가 |

## 확인하지 않은 것

- 응답하지 않고 매달린 provider. 타임아웃이 없어 넘기지 못함(위 "하지 않는 것")
- 한 그룹 안에 endpoint가 여럿일 때. 그룹 안에서는 Gateway의 부하 분산이 하나를 고르고, 그 endpoint가 실패하면 같은 그룹의 다른 endpoint가 아니라 다음 그룹으로 넘어감
- endpoint 이름과 그룹 이름이 같을 때. Gateway는 이름으로 endpoint를 먼저 찾으므로 그 endpoint만 불림
- 실패한 응답이 스트림(`text/event-stream`이고 5xx)일 때 끝까지 읽어 버리는 동작. 자동 테스트 없음
- 넘긴 횟수와 실제로 답한 provider는 warn 로그에만 남고, 사용량 줄과 지표에는 없음
