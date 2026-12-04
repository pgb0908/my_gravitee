# 2단계: entrypoint `llm-proxy` 뼈대

[README](README.md)의 2단계입니다. `LLM_PROXY` API의 클라이언트 쪽 입구인 entrypoint 플러그인을 만듭니다. 이 단계의 entrypoint는 `http-proxy`처럼 요청과 응답을 그대로 통과시킵니다. 경로 허용 목록은 3단계에서 옮깁니다.

## 시작 전에 정한 것

README의 제약 1(entrypoint와 endpoint의 `supportedApi()`가 같아야 endpoint가 선택됨) 때문에 두 가지를 함께 정했습니다.

| 항목 | 결정 | 이유 |
|---|---|---|
| `llm-openai`의 API 타입 | `PROXY` → **`LLM_PROXY`** | entrypoint가 `LLM_PROXY`이므로 맞춰야 함. 부수 효과로 `llm-openai`는 **`llm-proxy` entrypoint 뒤에서만** 선택됨. 3단계에서 허용 목록을 entrypoint로 옮긴 뒤에도 `http-proxy` entrypoint로 우회할 수 없음 |
| Gateway 테스트 위치 | 세 플러그인을 함께 쓰는 Gateway 테스트는 **reactor 모듈 한 곳**에 둠. entrypoint와 endpoint 모듈에는 단위 테스트만 둠 | `LLM_PROXY` API를 돌리려면 세 플러그인이 모두 필요함. `llm-openai`와 reactor가 서로를 테스트 의존성으로 가지면 Maven 순환이 생김 |

## 만든 것과 바꾼 것

| 파일 | 내용 |
|---|---|
| `gravitee-apim-plugin-entrypoint-llm-proxy` (새 모듈) | `LlmProxyEntrypointConnector`, `LlmProxyEntrypointConnectorFactory`, 빈 설정 클래스와 `schema-form.json`. `plugin.properties`는 `id=llm-proxy`, `type=entrypoint-connector` |
| `LlmProxyEntrypointConnector` | `supportedApi() = LLM_PROXY`, HTTP listener, `REQUEST_RESPONSE`. `matches()`는 항상 참, `handleRequest`와 `handleResponse`는 바로 완료 |
| `LlmOpenAiEndpointConnector`, `...Factory` | `supportedApi() = LLM_PROXY` 추가 |
| `LlmOpenAiEndpointConnectorGatewayTest` → reactor 모듈 `LlmProxyApiGatewayTest` | `git mv`로 옮김. API 정의 3개도 함께 옮기고 `type: llm-proxy`, entrypoint `llm-proxy`로 바꿈. 테스트 12개의 내용은 그대로 |
| reactor 모듈 `LlmProxyReactorGatewayTest` | 1단계의 대표 테스트 5개는 위 테스트와 겹쳐서 지움. 남은 것: `PROXY` API(`http-proxy` entrypoint + `http-proxy` endpoint) 공존, `llm-openai`를 `http-proxy` entrypoint 뒤에 두면 provider에 닿지 않음 |
| `llm-openai` `pom.xml` | 쓰지 않게 된 테스트 의존성 `entrypoint-http-proxy` 삭제 |
| reactor `pom.xml` | 테스트 의존성 `entrypoint-llm-proxy`, `endpoint-http-proxy` 추가 |
| `scripts/gateway-home/` | `repo_plugins`에 entrypoint 모듈 추가. 템플릿 `llm-api.json`을 `type: llm-proxy` + `llm-proxy` entrypoint로 바꿈(6단계에서 할 일을 당김). README의 플러그인 표 갱신 |
| `llm-openai` `README.adoc` | 호환 entrypoint 설명을 `llm-proxy`로 바꿈 |

템플릿을 이번에 바꾼 이유: `llm-openai`가 `LLM_PROXY`가 되면 예전 `/llm` 구성(`PROXY` + `http-proxy`)은 503이 됩니다. 6단계까지 기다리면 그동안 gateway-home의 `/llm`이 동작하지 않습니다.

## 테스트

| 모듈 | 테스트 | 수 |
|---|---|---|
| entrypoint | `LlmProxyEntrypointConnectorFactoryTest`: API 타입, listener, mode, 설정 없음과 `{}` 허용, 잘못된 설정은 `null` | 6 |
| entrypoint | `LlmProxyEntrypointConnectorTest`: id, API 타입, listener, mode, 항상 match, 통과 | 4 |
| `llm-openai` | `LlmOpenAiEndpointConnectorFactoryTest`: 팩토리와 만들어진 connector가 모두 `LLM_PROXY` | 16 (전체 단위 테스트 46) |
| reactor | `LlmProxyApiGatewayTest`: Phase 2 Gateway 테스트 12개를 reactor + `llm-proxy` entrypoint + `llm-openai`로 실행 | 12 |
| reactor | `LlmProxyReactorGatewayTest`: `PROXY` 공존, `http-proxy` entrypoint 뒤의 `llm-openai`는 **503 `NO_ENDPOINT_FOUND`**이고 provider는 호출되지 않음 | 2 |
| reactor | `LlmProxyApiReactorFactoryTest`, `LlmProxyApiWithoutReactorGatewayTest` (1단계) | 6 |

## 결과 (2026-12-04)

- RED: `supportedApi` 단위 테스트 4개와 "http-proxy entrypoint 뒤의 `llm-openai`는 provider에 닿지 않음" 테스트가 실패했습니다. 옮긴 12개는 그때도 통과했습니다(그 시점에는 양쪽이 모두 기본값 `PROXY`라서 맞았음).
- GREEN: 네 클래스에 `supportedApi() = LLM_PROXY`를 넣은 뒤 세 모듈의 테스트 76개가 모두 통과했습니다(entrypoint 10, `llm-openai` 46, reactor 20).
- zip: entrypoint zip에는 jar와 `schemas/schema-form.json`만 들어 있습니다.
- gateway-home: `assemble` 후 `GATEWAY_URL=http://localhost:28082 scripts/gateway-home/smoke.sh`의 5개 확인이 모두 통과했습니다(echo, models, chat, 사용량 로그, 허용 목록 거절). 로그 `llm.usage api=llm-api model=qwen2.5:0.5b prompt_tokens=31 completion_tokens=10 total_tokens=41`. `/llm-baseline`(Ollama 직접 중계)도 200.
- gateway-home의 `apis/llm-api.json`은 `assemble`이 덮어쓰지 않습니다. 그래서 바뀐 템플릿을 손으로 복사했습니다.

## 시행착오

| 막힌 것 | 원인과 해결 |
|---|---|
| Gateway 테스트를 어느 모듈에 둘지 막힘 | `LLM_PROXY` API를 돌리려면 reactor, entrypoint, `llm-openai`가 모두 필요함. `llm-openai`에 두려면 reactor를 테스트 의존성으로 넣어야 하는데, reactor는 이미 `llm-openai`를 테스트 의존성으로 가짐. Maven은 test scope에서도 모듈 순환을 허용하지 않음. 그래서 Gateway 테스트를 reactor 모듈로 모으고 `git mv`로 옮김 |
| RED에서 옮긴 Gateway 테스트 12개가 실패하지 않음 | 그 시점에는 entrypoint와 `llm-openai`가 모두 기본값 `PROXY`여서 타입이 맞았음. 구현이 빠진 것을 잡는 RED는 `supportedApi` 단위 테스트 4개와 "http-proxy entrypoint 뒤의 `llm-openai`" 테스트가 맡음 |
| "http-proxy entrypoint 뒤의 `llm-openai`" 테스트에서 404를 기대했는데 503이 옴 | 예상이 틀렸음. `HttpEndpointInvoker.invoke()`는 맞는 endpoint가 없으면 `503` `NO_ENDPOINT_FOUND`로 중단함. 코드에 근거해 503으로 고정 |
| 스모크가 모두 404로 실패 | `smoke.sh`의 기본 주소는 템플릿 포트 8082. 이 환경의 Gateway는 28082. `GATEWAY_URL`을 넘겨 해결. 코드 문제 아님 |
| `assemble` 후에도 gateway-home의 `/llm`이 예전 구성으로 남음 | `assemble`은 `apis/`에 이미 있는 파일을 덮어쓰지 않음. 바뀐 템플릿 `llm-api.json`을 손으로 복사함 |
| Gateway를 내린 뒤 exit code 143 | 종료 신호(SIGTERM)를 보낸 결과임(128 + 15). 로그상 정상 종료였음 |

## 코드 변경 기록

| 커밋 | 내용 |
|---|---|
| `afab1c1545` | entrypoint 모듈, `llm-openai`의 `supportedApi`와 pom·README, reactor 모듈로 옮긴 Gateway 테스트, gateway-home 스크립트·템플릿·README |
| `e842a3c78b` | 이 문서, Phase 3 README의 상태, 1단계 문서의 커밋 해시와 시행착오 |
