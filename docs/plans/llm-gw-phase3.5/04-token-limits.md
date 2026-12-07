# 4단계: 소비자별 토큰 한도

[Phase 3.5 계획](README.md)의 4단계입니다. 플랜마다 기간당 토큰 한도를 두고, **한도를 다 쓴 소비자의 요청은 provider를 부르지 않고 OpenAI 형식 429로 막습니다.** 쓴 토큰은 응답을 다 보낸 뒤(스트림 포함) 사용량의 `total_tokens`로 셉니다.

- 시작일: 2026-12-08

## 시작 전에 확인한 것

| 질문 | 답 | 근거 |
|---|---|---|
| entrypoint 설정에 필드를 더할 수 있나 | **스키마를 고쳐야 함.** `llm-proxy` entrypoint 스키마가 `"additionalProperties": false`이고 설정 클래스는 비어 있음 | `schema-form.json`, `LlmProxyEntrypointConnectorConfiguration` |
| 소비자를 구분하는 값이 있나 | **있음.** 보안 체인 뒤 컨텍스트에 플랜(`ATTR_PLAN`)과 애플리케이션(`ATTR_APPLICATION`)이 있음. 사용량 줄도 이 값을 씀 | `LlmUsageProcessor` |
| 응답을 다 보낸 뒤 토큰 수를 알 수 있나 | **있음.** 1단계에서 사용량 줄을 `response.end` 뒤로 옮겼고, 2단계에서 스트림도 토큰 수를 채움 | `LlmApiReactor.recordUsageOnceSent` |
| 테스트에서 소비자를 여럿 만들 수 있나 | **API Key 플랜은 무거움.** apikey 정책 플러그인과 키 저장소를 준비해야 함. 테스트 SDK의 기본 플랜은 keyless(`default_plan`, 애플리케이션 `1`) | `V4ApiDeploymentPreparer` |

## 정한 것

| 항목 | 결정 | 이유 |
|---|---|---|
| 한도 설정 위치 | `llm-proxy` entrypoint `configuration.tokenLimits`: `[{"plan": "<플랜 id>", "tokens": 100000, "period": "MINUTE"}]` | 계획의 추천. API 정의 모델을 바꾸지 않음. 플랜 id를 키로 하는 객체 대신 배열로 둠. Console 설정 화면이 배열을 다루기 쉬움 |
| 한도의 단위 | API + 플랜 + 애플리케이션. 한도는 플랜마다 정하고, 쓴 양은 애플리케이션마다 셈 | 계획대로. keyless 플랜은 애플리케이션이 `1`이라 모든 호출자가 한 한도를 나눠 씀 |
| 한도가 없는 플랜 | 제한하지 않음 | 한도는 운영자가 적은 플랜에만 |
| 기간 | 고정 창. `MINUTE`, `HOUR`, `DAY`. 창은 UTC 기준 시각으로 나눔(예: 매 분 0초) | 계획대로. 가장 단순 |
| 확인 시점 | endpoint를 부르기 직전. 쓴 양이 한도 이상이면 provider를 부르지 않고 429. `GET /v1/models`도 같음 | 3단계 라우팅과 같은 자리(invoker)에 둠. 모델 목록만 열어 둘 이유가 약함 |
| 429 본문 | OpenAI 형식 `{"error":{"type":"tokens","code":"rate_limit_exceeded",...}}`. 키는 `LLM_TOKEN_LIMIT_EXCEEDED` | OpenAI의 토큰 한도 오류와 같은 모양 |
| 차감 시점 | 응답 전송이 끝난 뒤, 사용량 줄을 남기는 자리에서 `total_tokens`만큼 | 스트림은 끝나야 토큰 수를 앎 |
| 사용량을 모를 때 | 차감하지 않음 | provider 오류 응답 등. 사용량 줄에는 지금처럼 `-` |
| 동시 요청 | 한도를 넘을 수 있음을 받아들임. 확인 시점에 미리 차감하지 않으므로 한도가 거의 찼을 때 동시에 들어온 요청은 모두 통과 | 계획의 추천. `max_tokens`만큼 미리 잡는 방식은 다음 개선 |
| 저장 | 노드 메모리. API를 다시 배포하면 쓴 양이 0이 됨 | 단일 노드 우선(계획). **계획의 "저장소 인터페이스"는 두지 않음.** 구현이 하나뿐인 인터페이스는 지금 쓸모가 없음. Redis를 붙일 때 그 자리에서 뽑음 |
| 잘못된 설정 | `tokenLimits` 항목에 `plan`이 없거나, `tokens`가 양의 정수가 아니거나, `period`가 셋 중 하나가 아니면 리액터를 만들 때 실패해 API가 배포되지 않음 | 3단계와 같음 |
| 응답 헤더 | 이번에는 주지 않음(`x-ratelimit-remaining-tokens`, `Retry-After`) | 범위를 줄임. 5단계나 다음에 |

## 먼저 쓸 테스트

| # | 테스트 | 종류 |
|---|---|---|
| 1 | 한도 설정 읽기: 플랜별 한도, 한도가 없는 플랜, `tokenLimits`가 없음, `llm-proxy`가 아닌 entrypoint는 무시, 잘못된 항목(`plan` 없음, `tokens` 0 이하, 모르는 `period`)은 실패 | 단위 (`TokenLimitsTest`) |
| 2 | 토큰 예산: 한도 미만이면 통과, 차감 후 한도 이상이면 막힘, 창이 바뀌면 다시 0, 애플리케이션별 분리, 한도 없는 플랜은 늘 통과. 시계는 주입 | 단위 (`TokenBudgetTest`) |
| 3 | 한도 100, provider가 매번 `total_tokens=60`: 두 번째까지 200, 세 번째는 OpenAI 형식 429이고 provider는 두 번만 호출됨 | Gateway (`LlmProxyTokenLimitGatewayTest`) |
| 4 | 다른 애플리케이션은 같은 시점에 200 | Gateway |
| 5 | 스트림 요청의 토큰도 차감됨 | Gateway |
| 6 | 한도에 걸린 요청도 사용량 줄에 `status=429`로 남음 | Gateway |

Gateway 테스트에서는 애플리케이션을 요청 헤더로 정하는 테스트 정책(`ApplicationFromHeaderPolicy`)을 둡니다. API Key 플랜을 쓰지 않고도 애플리케이션별 분리를 확인할 수 있고, 테스트마다 다른 애플리케이션을 써서 한 Gateway 안에서 서로 영향을 주지 않습니다. 한도 기간은 `DAY`로 둬서 테스트 도중 창이 바뀌지 않게 합니다(UTC 자정에 걸리면 실패할 수 있음).

## 결과 (2026-12-08)

- 리액터 모듈 테스트 72개(새 `TokenLimitsTest` 8개, `TokenBudgetTest` 5개, `LlmProxyTokenLimitGatewayTest` 4개 포함)가 모두 통과. 기존 테스트는 고치지 않음.
- 새 Gateway 테스트 4개는 바꾸기 전에 모두 실패함(한도가 없어 세 번째 요청도 200). 이때 entrypoint가 `tokenLimits` 설정을 받아들이는 것과, 테스트 정책의 애플리케이션이 사용량 줄에 들어가는 것도 확인됨.
- entrypoint 모듈 테스트 36개 통과(스키마만 바뀜).
- gateway-home에서는 확인하지 않음. 5단계에서 스모크와 함께 확인.

## 코드 변경 기록

| 파일 | 변경 |
|---|---|
| `TokenLimits` (리액터, 새 파일) | `llm-proxy` entrypoint 설정의 `tokenLimits`를 플랜별 한도로 읽음. 잘못된 항목은 거부 |
| `TokenBudget` (리액터, 새 파일) | 플랜 + 애플리케이션별로 현재 창에서 쓴 토큰을 노드 메모리에 셈. 시계는 주입 |
| `TokenLimitInvoker` (리액터, 새 파일) | endpoint를 부르기 전에 다 쓴 소비자를 429로 막음. 응답을 보낸 뒤 `total_tokens`를 차감하는 메서드를 가짐 |
| `OpenAiBodies` | 토큰 한도 429 본문 추가 |
| `LlmApiReactor` | invoker를 `TokenLimitInvoker`로 감쌈(안쪽은 3단계의 라우팅 또는 기본 invoker). 사용량 줄을 남기는 자리에서 토큰도 차감 |
| entrypoint `schema-form.json` | `tokenLimits` 추가 |

순서는 **한도 확인 → 모델 라우팅 → endpoint**입니다. 계획은 "라우팅 뒤에 확인"이었지만, 한도는 모델과 상관없이 소비자에 걸리므로 라우팅보다 먼저 막아도 결과가 같고, 막힌 요청이 라우팅 표를 볼 일도 없습니다.

## 확인하지 않은 것

- 실제 API Key 플랜과 여러 키. 애플리케이션 값은 테스트 정책이 넣음. 보안 체인이 넣는 값을 그대로 쓰므로 같은 동작일 것으로 보지만 확인하지 않음
- 동시 요청으로 한도를 넘는 정도. 자동 테스트 없음
- 창이 바뀌는 순간의 Gateway 동작. 단위 테스트(`TokenBudgetTest`)로만 확인
- 넘기기(3단계)로 provider를 두 번 부른 요청. 실패한 provider의 응답에는 사용량이 없어서 성공한 응답의 토큰만 셀 것으로 보지만 테스트 없음
- 쓴 양을 담은 메모리는 소비자마다 한 항목이고 지우지 않음. 애플리케이션 수만큼 늘어남
