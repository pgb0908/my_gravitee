# 4단계: 요청 정보 전달

[README](README.md)의 4단계입니다. entrypoint `llm-proxy`가 요청 body에서 `model`과 `stream`을 읽어 실행 컨텍스트 속성으로 남깁니다. 5단계에서 reactor가 사용량을 기록할 때 이 값을 씁니다.

## 시작 전에 코드로 확인한 것

| 질문 | 답 | 근거 |
|---|---|---|
| entrypoint가 body를 읽으면 endpoint는 빈 body를 받나 | **아님.** 처음 읽을 때 body를 모아 캐시하고, 다음 읽기는 캐시에서 줌 | `BufferFlow.body()`가 `chunksToCache()`로 캐시하고 `chunksFromCache()`로 다시 줌. 요청 쪽 `AbstractRequest.isStreaming()`은 `false`라서 캐시 경로를 탐 |
| 속성이 endpoint 뒤에도 남나 | **남음.** 요청 한 건이 같은 실행 컨텍스트를 씀 | Gateway 테스트로 확인(아래) |
| Gateway 테스트에서 속성을 어떻게 보나 | tests-sdk의 `configurePolicies()`에 테스트용 v4 정책(`HttpPolicy`)을 넣고 flow에서 부름 | `gravitee-apim-gateway-integration-tests`의 `FlowTracePolicy`, `InterruptPolicy`와 같은 방식 |

## 정한 것

| 항목 | 결정 | 이유 |
|---|---|---|
| 속성 이름 | `llm.model`(문자열), `llm.stream`(boolean). `LlmProxyEntrypointConnector.ATTR_MODEL`, `ATTR_STREAM` 상수 | 플러그인끼리는 클래스 로더가 달라 런타임에 클래스를 나눠 쓰지 않음. 이름은 README에 적은 계약으로 둠 |
| `stream`이 없을 때 | 속성을 두지 않음(`false`로 채우지 않음) | 클라이언트가 보낸 것만 남김. OpenAI 기본값이 `false`라는 것은 쓰는 쪽이 앎 |
| body가 JSON 객체가 아닐 때 | 거절하지 않음. 속성을 두지 않고 debug 로그만 남김 | 요청 검증은 provider의 일. Gateway가 계약을 더 좁히지 않음 |
| 필드 타입이 다를 때(`"model": 42`) | 그 속성만 두지 않음 | 위와 같음 |
| endpoint | **바꾸지 않음** | 지금 endpoint에는 이 값이 필요한 곳이 없음. 스트리밍(Phase 5)을 다룰 때 `llm.stream`을 쓸 수 있음. 계획의 "endpoint와 reactor가 읽음"은 "같은 컨텍스트에서 읽을 수 있음"으로 확인함 |

## 만든 것과 바꾼 것

| 파일 | 내용 |
|---|---|
| `ChatRequest` (entrypoint, 새 파일) | body 바이트에서 `model`(문자열)과 `stream`(boolean)을 읽는 record. JSON 객체가 아니면 빈 `Optional` |
| `LlmProxyEntrypointConnector.handleRequest()` | 허용된 작업이면 `bodyOrEmpty()`를 읽고 속성을 남긴 뒤 통과. 빈 body(`GET /v1/models`)는 건너뜀 |
| entrypoint `README.adoc` | "Request attributes" 절 |
| reactor 모듈 테스트 | `RequestFieldsToHeadersPolicy`(속성을 응답 헤더로 옮기는 테스트 정책), `llm-api-with-request-fields.json`(이 정책을 응답 flow에 둔 API, `/llm-fields`), `LlmProxyRequestFieldsGatewayTest` |

## 테스트

| 모듈 | 테스트 | 수 |
|---|---|---|
| entrypoint | `ChatRequestTest`: 두 필드 읽기, `stream` 없음, 다른 타입 무시, JSON 객체가 아닌 body 5가지(`not json`, 배열, 문자열, 잘린 JSON, 빈 값) | 8 |
| entrypoint | `LlmProxyEntrypointConnectorTest`: JSON body면 두 속성을 남김, JSON이 아니면 속성 없이 통과하고 거절하지 않음. 기존 허용 테스트는 빈 body를 주도록 고침 | 11 (새로 2) |
| reactor | `LlmProxyRequestFieldsGatewayTest`: 응답 단계의 정책이 `llm.model=m`, `llm.stream=false`를 읽음. provider는 보낸 body를 그대로 받음. JSON이 아닌 body는 그대로 provider에 가고 속성은 없음 | 2 |

합계: entrypoint 36, `llm-openai` 35, reactor 22. 모두 통과.

## 결과 (2026-12-04)

- RED
  - entrypoint: `ChatRequest` 읽기 테스트 3개와 connector 테스트 4개가 실패했습니다. 4개 중 하나는 속성을 남기지 않아서, 나머지 3개는 body를 읽지 않아 stub이 쓰이지 않아서 실패했습니다.
  - reactor: 속성 테스트는 `X-Llm-Model` 헤더가 없어서 실패했습니다. JSON이 아닌 body 테스트는 구현 전에도 통과했습니다(속성을 남기는 코드가 없으므로).
- GREEN: 위 합계대로 모두 통과했습니다.
- gateway-home: `assemble` 후 스모크 5개가 모두 통과했습니다.
  - `"stream": true` 요청은 200, `text/event-stream`, 5.7KB로 돌아왔습니다. body를 먼저 읽어도 스트리밍 요청이 깨지지 않습니다.
  - `text/plain` `not json` 요청은 Gateway가 거절하지 않고 Ollama까지 갔습니다. 400은 Ollama가 돌려준 JSON 파싱 오류입니다.

## 시행착오

| 막힌 것 | 원인과 해결 |
|---|---|
| reactor Gateway 테스트가 컴파일되지 않음(`actual and formal argument lists differ`) | 테스트 안에 만든 `post(httpClient, ...)` 도우미가 static import한 WireMock `post(url)`을 가림. 도우미 이름을 `sendChat`으로 바꿈 |
| entrypoint README에 EL 예(`{#context.attributes['llm.model']}`)를 적었다가 지움 | 테스트는 정책에서 `ctx.getAttribute()`로 읽은 것만 확인함. EL로 읽는 것은 확인하지 않아 문서에서 뺌 |
| Gateway 종료 | 3단계 교훈대로 `pgrep`으로 찾은 pid 중 `java` 프로세스만 `kill`함. 144 없이 종료(143)했고 포트가 닫힌 것을 확인함 |

## 코드 변경 기록

| 커밋 | 내용 |
|---|---|
| `2a4dbef865` | feat: requested model과 stream을 컨텍스트 속성으로 남김 |
| `f4f51dacf5` | docs: 4단계 기록 |
