# 5단계: (b) 경로 허용 목록

## 목표

허용한 경로만 provider로 보냅니다. 나머지는 **provider를 호출하지 않고** OpenAI 오류 형식으로 거절합니다. provider 키로 클라이언트가 의도하지 않은 API(파일 업로드, fine-tuning 등)를 쓰지 못하게 막는 기능입니다.

## 허용 목록

PLAN.md 결정대로 코드 상수로 시작합니다.

| 메서드 | 경로 |
|---|---|
| `POST` | `/v1/chat/completions` |
| `GET` | `/v1/models` |

경로는 context path(`/llm`)를 뺀 뒤 비교합니다. 3단계에서 정한 경로 규칙과 같은 값을 씁니다.

## 거절 응답

- 상태: `404` (OpenAI는 없는 경로에 404를 줍니다)
- body: OpenAI 오류 형식
  ```json
  {"error": {"message": "Path not allowed: POST /v1/files", "type": "invalid_request_error", "code": "path_not_allowed"}}
  ```
- Gateway 내부에서는 `ctx.interruptWith(new ExecutionFailure(404).key("LLM_PATH_NOT_ALLOWED").message(...))`로 거절합니다. key와 message는 Console에 보이는 진단 정보라 운영자가 이유를 알 수 있게 씁니다(`.ai/guides/gateway-diagnostics.md` 참고).

## 먼저 쓸 테스트

| # | 테스트 |
|---|---|
| 1 | `POST /llm/v1/files`는 404와 OpenAI 형식 오류 body로 거절되고, provider는 호출되지 않는다 (PLAN.md 테스트 5) |
| 2 | 메서드가 다르면 거절된다. 예: `GET /llm/v1/chat/completions` |
| 3 | 허용된 두 경로는 이전처럼 통과한다 (3단계 테스트 1, 2가 계속 통과) |

provider가 호출되지 않았다는 것은 WireMock의 `verify(0, ...)`로 확인합니다.

## 구현 메모

- 검사는 provider 호출 **전에** 합니다. 거절할 때는 HTTP client를 쓰지 않습니다.
- 허용 목록 판단은 순수 로직이라 작은 클래스로 분리하고, 실제 인스턴스로 단위 테스트합니다(mock 없이).

## gateway-home 확인

```bash
curl -i http://localhost:28082/llm/v1/files -X POST -d '{}'   # 404 + OpenAI 오류 body
curl -i http://localhost:28082/llm/v1/models                   # 200
```

## 완료 기준

- [x] 이전 단계 테스트와 이 단계 테스트 1~3 통과
- [x] 위 curl 두 개가 기대대로 응답함

## 열린 질문

- `ExecutionFailure`로 거절할 때 응답 body를 OpenAI 형식 JSON으로 만들 수 있는지, 아니면 Gateway 기본 오류 형식으로 나가는지. 기본 형식으로 나간다면 connector가 응답을 직접 써서 끝내는 방식과 비교해 정합니다.
- 허용 목록을 설정(`configuration`)으로 뺄지. 우선 상수로 두고, 필요할 때 옮깁니다.
- 경로 끝의 `/`(예: `/v1/models/`)를 같은 경로로 볼지

## 결과

2026-11-30 완료.

**열린 질문의 답**

- **OpenAI 형식으로 거절할 수 있나**: 됩니다. `ExecutionFailureMessageHelper`는 `ExecutionFailure.contentType("application/json")`이면 `message`를 완성된 JSON 문자열로 보고 그대로 body에 씁니다. 단, 클라이언트 `Accept`에 `application/json`이나 `*/*`가 있을 때만 `Content-Type: application/json`이 붙습니다. `Accept`가 없으면 같은 내용이 `text/plain`으로 나갑니다(gateway-home에서 확인). curl과 OpenAI SDK는 둘 다 조건을 만족합니다.
- **허용 목록 위치**: 코드 상수(`AllowedOperations`)로 두었습니다.
- **경로 끝의 `/`**: 다른 경로로 보고 거절합니다. 대소문자도 구분합니다. 정확히 같은 경로만 허용해야 우회할 틈이 없습니다.

**거절 응답**

```
HTTP/1.1 404 Not Found
Content-Type: application/json

{"error":{"message":"Path not allowed: POST /v1/files","type":"invalid_request_error","param":null,"code":"path_not_allowed"}}
```

Gateway 내부 진단 key는 `LLM_PATH_NOT_ALLOWED`입니다.

**테스트** (37개 통과, 이번에 13개 추가)

| 테스트 | 내용 |
|---|---|
| `AllowedOperationsTest` | 허용 2가지(`POST /v1/chat/completions`, `GET /v1/models`) / 거절 8가지(다른 경로, 다른 메서드, 끝의 `/`, 대문자, 하위 경로, `/`) |
| `OpenAiErrorTest` | 따옴표·역슬래시가 든 경로를 넣어도 올바른 JSON이 되고, 필드가 끼어들지 않음 |
| Gateway | `POST /llm/v1/files` → 404 + OpenAI 형식 body, WireMock 호출 0건 / `GET /llm/v1/chat/completions` → 404, WireMock 호출 0건 |

**gateway-home**

| 요청 | 결과 |
|---|---|
| `POST /llm/v1/files` | 404, `application/json`, OpenAI 형식 오류 |
| `GET /llm/v1/chat/completions` | 404, OpenAI 형식 오류 |
| `POST /llm/v1/files` (`Accept` 헤더 없음) | 404, 같은 내용이 `text/plain`으로 옴 |
| `GET /llm/v1/models/` (끝에 `/`) | 404 |
| `GET /llm/v1/models`, `POST /llm/v1/chat/completions` | 200 (Ollama 응답) |
| `/echo/` | 200 |

3단계까지는 `POST /llm/v1/files`가 Ollama로 가서 Ollama의 `404 page not found`(일반 텍스트)를 받았습니다. 이제 Gateway가 먼저 막습니다.

## 코드 변경 기록

커밋: `61a1f7584d` feat: refuse llm-openai paths outside the OpenAI allow list (6개 파일)

`<모듈>` = `gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai`

| 파일 | 변경 | 내용 |
|---|---|---|
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/AllowedOperations.java` | 추가 | 허용 목록(경로 → 허용 메서드). `isAllowed(method, path)`는 정확히 일치할 때만 `true` |
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/OpenAiError.java` | 추가 | OpenAI 형식 오류 body 생성. `pathNotAllowed(method, path)`. Jackson으로 만들어 클라이언트 경로를 안전하게 이스케이프 |
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/LlmOpenAiEndpointConnector.java` | 수정 | `connect()` 맨 앞에서 허용 목록을 검사하고, 아니면 `interruptWith(404, LLM_PATH_NOT_ALLOWED, application/json, OpenAI 오류)`. 경로만 꺼내는 `path()`를 분리하고 `pathAndQuery()`가 그것을 씀 |
| `<모듈>/src/test/java/io/gravitee/plugin/endpoint/llm/openai/AllowedOperationsTest.java` | 추가 | 허용 2가지, 거절 8가지 |
| `<모듈>/src/test/java/io/gravitee/plugin/endpoint/llm/openai/OpenAiErrorTest.java` | 추가 | JSON 특수 문자가 든 경로의 이스케이프 |
| `<모듈>/src/test/java/io/gravitee/plugin/endpoint/llm/openai/LlmOpenAiEndpointConnectorGatewayTest.java` | 수정 | 거절 테스트 2개 추가 |

설정 클래스, 스키마, `plugin.properties`, factory, `provider` 패키지, 템플릿은 바꾸지 않았습니다. 저장소 밖에서는 `gateway-home/plugins/`의 zip만 바꿨습니다.

## 시행착오

### 1. 거절을 체인 안에 넣으면 502로 둔갑함 (구현 전에 발견)

- **상황**: 3단계의 `connect()`는 체인 끝의 `onErrorResumeNext`가 **모든 오류**를 `LLM_PROVIDER_UNREACHABLE` 502로 바꿉니다. `ctx.interruptWith(...)`도 내부적으로는 오류(interruption)를 내보내는 `Completable`입니다.
- **위험**: 허용 목록 검사를 체인 안(예: `bodyOrEmpty()` 다음)에 넣으면, 404 거절이 그 오류 처리기에 잡혀 "provider에 연결할 수 없음" 502로 바뀝니다.
- **해결**: 구현 전에 이 구조를 확인하고, 검사를 체인 **밖 맨 앞**에 두었습니다. 이유는 코드 주석에 남겼습니다. Gateway 테스트가 404를 확인하므로, 나중에 누가 검사를 체인 안으로 옮기면 테스트가 실패합니다.

### 2. OpenAI 형식 body를 만들 수 있는지 Gateway 코드로 확인

- **상황**: 3단계의 502는 Gateway 기본 형식(`{"message":...,"http_status_code":502}`)이었습니다. 계획은 OpenAI 형식(`{"error":{...}}`)이 목표였습니다.
- **확인**: `http_status_code`를 검색해 `ExecutionFailureMessageHelper`를 찾았습니다. `contentType`이 `application/json`이면 `message`를 그대로 쓰는 분기가 있었습니다. `ExecutionFailure`의 메서드 목록은 `javap`로 확인했습니다(`contentType(String)` 존재).
- **덤**: 같은 코드에서 `Accept` 헤더가 없으면 `text/plain`으로 바뀐다는 것도 알게 됐고, gateway-home에서 실제로 확인했습니다.

### 3. JSON 비교 라이브러리가 의존성에 없음

- **상황**: 오류 body를 비교하려고 다른 모듈에서 쓰는 `json-unit`(`assertThatJson`)을 쓰려 했습니다.
- **원인**: 루트 pom이 버전만 정해 두었을 뿐, 이 모듈의 의존성에는 없습니다.
- **해결**: 새 의존성을 추가하지 않고, 이미 있는 Jackson으로 두 JSON을 `JsonNode`로 읽어 비교했습니다. 필드 순서와 공백에 영향받지 않습니다.

### 4. 클라이언트 입력을 JSON에 넣을 때의 이스케이프

- **상황**: 오류 메시지에 클라이언트가 보낸 경로가 들어갑니다(`Path not allowed: POST /v1/files`). 문자열 이어 붙이기로 JSON을 만들면, 경로에 `"`가 들어 있을 때 JSON이 깨지거나 필드가 끼어들 수 있습니다.
- **해결**: `OpenAiError`가 Jackson `ObjectNode`로 body를 만듭니다. 따옴표와 역슬래시가 든 경로로 테스트(`OpenAiErrorTest`)를 추가해 확인했습니다.
