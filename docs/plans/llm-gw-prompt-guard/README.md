# LLM 프롬프트 금지어 정책 `llm-prompt-guard`

운영자가 정한 금지어가 채팅 요청의 메시지에 있으면 **provider를 부르지 않고 OpenAI 형식 400으로 거절**하는 정책 플러그인입니다. 이 저장소의 첫 정책 플러그인이라, 정책 플러그인의 최소 구성을 보여 주는 예이기도 합니다.

- 작성일: 2026-12-08
- 모듈: `gravitee-apim-plugin/gravitee-apim-plugin-policy/gravitee-apim-plugin-policy-llm-prompt-guard`

## 시작 전에 확인한 것

| 질문 | 답 | 근거 |
|---|---|---|
| 정책 인스턴스는 어떻게 만들어지나 | `public`이고 `PolicyConfiguration` 인자 하나인 생성자가 있으면 그것으로, 없으면 인자 없는 생성자로 만듦 | `PolicyPluginFactoryImpl` |
| 설정 클래스는 어떻게 찾나 | `PolicyConfiguration`을 구현한 클래스를 **하나만** 찾음(정책 클래스의 패키지에서) | `PolicyConfigurationClassFinder`(gravitee-plugin-policy) |
| V4 정책의 계약 | `HttpPolicy`: `id()`만 추상, `onRequest`/`onResponse` 등은 default | `gravitee-gateway-api` |
| 정책에서 요청 body를 읽을 수 있나 | 있음. `LLM_PROXY` API는 entrypoint가 먼저 읽어 Gateway가 캐시한 body를 다시 읽음 | 3단계 확인 |
| 테스트에서 설정 있는 정책을 등록할 수 있나 | `PolicyBuilder.build(id, 정책 클래스, 설정 클래스)` | tests-sdk |

## 정한 것

| 항목 | 결정 | 이유 |
|---|---|---|
| 설정 | `blockedWords`: 문자열 목록. 비었거나 빈 문자열만 있으면 아무것도 막지 않음 | 가장 단순한 형태 |
| 검사 대상 | 요청 body의 `messages[].content`. 문자열이면 그대로, 배열이면 각 항목의 `text` | OpenAI 채팅 요청의 두 가지 content 형식. 역할(system, user, assistant)은 가리지 않음. 모두 클라이언트가 보내는 값 |
| 비교 방식 | 대소문자를 무시한 부분 문자열 | 한국어는 조사가 붙어("비밀번호를") 단어 경계로는 못 찾음. 영어에서는 "ass"가 "class"에 걸리는 식의 오탐이 있음을 받아들임 |
| body가 JSON 객체가 아니거나 `messages`가 없음 | 통과 | entrypoint와 같은 원칙. 형식 판단은 provider 몫 |
| 거절 응답 | 400, OpenAI 형식 `{"error":{"message":"The prompt contains content that is not allowed","type":"invalid_request_error","param":"messages","code":"prompt_blocked"}}`, 진단 키 `LLM_PROMPT_BLOCKED` | 어느 금지어에 걸렸는지 알려 주지 않음. 알려 주면 금지어 목록을 떠볼 수 있음 |
| 로그 | 프롬프트와 걸린 금지어를 남기지 않음 | 프롬프트는 로그에 남기지 않는다는 기존 원칙. 거절은 사용량 줄(`status=400`)에 남음 |
| 단계 | 요청 단계만(`onRequest`) | 응답 검사는 스트림을 모으게 되므로 이번에 하지 않음 |
| 모듈 위치 | 새 상위 모듈 `gravitee-apim-plugin-policy` | 다른 플러그인 종류와 같은 구조 |

## 먼저 쓸 테스트

| # | 테스트 | 종류 |
|---|---|---|
| 1 | 금지어 찾기: 문자열 content, 배열 content의 `text`, 대소문자 무시, 한국어 부분 문자열, 금지어 없음, 빈 목록과 빈 문자열, JSON이 아님, `messages` 없음 | 단위 (`BlockedWordsTest`) |
| 2 | 금지어가 든 채팅 요청은 OpenAI 형식 400이고 provider는 호출되지 않음. 사용량 줄에 `status=400` | Gateway (리액터 모듈 `LlmProxyPromptGuardGatewayTest`) |
| 3 | 금지어가 없는 요청은 그대로 provider까지 가서 200 | Gateway |

## 하지 않는 것

- 정규식, 단어 경계 옵션, PII 마스킹(바꿔서 보내기)
- 응답 검사
- 금지어를 EL이나 secret에서 읽기

## 결과 (2026-12-08)

- 정책 모듈 단위 테스트 9개(`BlockedWordsTest`)가 모두 통과. 클래스를 쓰기 전에는 컴파일 오류로 실패함.
- 리액터 모듈 테스트 75개가 모두 통과. 새 `LlmProxyPromptGuardGatewayTest` 3개를 포함하고, 기존 테스트는 고치지 않음.
  - 금지어가 든 요청: OpenAI 형식 400(`prompt_blocked`, `param: messages`). 본문에 금지어가 없고, provider는 호출되지 않음
  - 사용량 줄에 `status=400`이 남고 프롬프트는 남지 않음
  - 금지어가 없는 요청: provider까지 가서 200
- zip(`target/gravitee-apim-plugin-policy-llm-prompt-guard-<버전>.zip`)에 jar와 `schemas/schema-form.json`이 들어감. `lib/`는 비어 있어 만들어지지 않음.

## 코드 변경 기록

| 파일 | 변경 |
|---|---|
| `gravitee-apim-plugin/pom.xml` | 모듈 `gravitee-apim-plugin-policy` 추가 |
| `gravitee-apim-plugin-policy/pom.xml` (새 파일) | 정책 플러그인의 상위 모듈 |
| `BlockedWords` (새 파일) | 채팅 요청의 `messages[].content`에서 금지어를 찾음 |
| `LlmPromptGuardPolicyConfiguration` (새 파일) | `blockedWords` 설정 |
| `LlmPromptGuardPolicy` (새 파일) | `onRequest`에서 금지어가 있으면 400으로 중단 |
| `plugin.properties`, `schemas/schema-form.json`, `plugin-assembly.xml` (새 파일) | 플러그인 신분증, 설정 스키마, zip 구성 |
| 리액터 `pom.xml` | 정책 모듈을 `test` 범위로 추가 |
| `LlmProxyPromptGuardGatewayTest`, `apis/llm-api-with-prompt-guard.json` (리액터 테스트, 새 파일) | 정책을 flow에 넣은 LLM API로 Gateway 테스트 |

## 확인하지 않은 것

- gateway-home에서 실제 Ollama와 함께 동작하는지. `gateway-home.sh`의 플러그인 목록에 아직 넣지 않음
- Console에서 정책 설정 화면이 어떻게 보이는지
- 스트림 요청(`"stream": true`). 요청 body만 보므로 같게 동작할 것으로 보지만 테스트 없음
- 아주 큰 요청 body. body 전체를 메모리에 읽어 JSON으로 파싱함
