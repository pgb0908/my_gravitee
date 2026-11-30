# 3단계: provider로 요청 중계

## 목표

`connect()`의 고정 응답을 **실제 provider 호출**로 바꿉니다. 요청의 메서드, 경로, body를 `baseUrl` 뒤로 보내고, provider 응답의 상태, `Content-Type`, body를 클라이언트에게 그대로 돌려줍니다. 인증, 경로 제한, 사용량은 아직 하지 않습니다.

## 바꿀 것

- `LlmOpenAiEndpointConnector.connect(ctx)`: Vert.x HTTP client로 provider를 호출합니다.
- provider 호출 부분은 connector와 분리된 작은 클래스(예: `ProviderClient`)로 둡니다. 4~6단계에서 헤더 교체, 사전 거절, 응답 읽기가 여기에 붙습니다.

## 경로 규칙

- `baseUrl`에는 `/v1`을 넣지 않습니다. 예: `http://127.0.0.1:11434`
- 클라이언트 경로에서 Gateway context path(`/llm`)를 뺀 나머지를 그대로 붙입니다.
  `/llm/v1/chat/completions` → `http://127.0.0.1:11434/v1/chat/completions`
- query string도 그대로 붙입니다.

## 먼저 쓸 테스트 (WireMock = 가짜 provider)

| # | 테스트 |
|---|---|
| 1 | `POST /llm/v1/chat/completions`의 body가 provider로 그대로 가고, provider의 상태와 body가 그대로 돌아온다 (PLAN.md 테스트 1) |
| 2 | `GET /llm/v1/models`가 provider로 가고 응답이 그대로 돌아온다 (PLAN.md 테스트 4) |
| 3 | provider가 4xx/5xx를 돌려주면 그 상태와 body가 그대로 돌아온다 |
| 4 | provider에 연결할 수 없으면 Gateway가 502로 응답한다 |

WireMock의 포트는 테스트마다 바뀌므로, 테스트용 API 정의의 `baseUrl`을 테스트 시작 시 바꿔 넣어야 합니다. http-proxy 쪽 테스트나 tests-sdk의 기존 방식(`configureApi` 재정의 등)을 확인해 그대로 따릅니다.

## 구현 메모

- Vert.x 인스턴스는 `ctx.getComponent(Vertx.class)`로 얻습니다(http-proxy의 `HttpClientFactory` 54줄).
- HTTP client는 요청마다 만들지 말고 connector 단위로 한 번 만들어 재사용합니다. connector의 `doStop()`에서 닫습니다.
- 요청 body는 `ctx.request().body()`, 응답은 `ctx.response().status(...)`, `headers()`, `body(...)`로 다룹니다. 정확한 API는 http-proxy의 `HttpConnector`를 따라 읽으면서 확정합니다.
- 이벤트 루프를 막는 호출(동기 I/O, `blockingGet()`)을 쓰지 않습니다.
- `"stream": true` 요청은 아직 지원하지 않습니다. 이 단계에서는 provider 응답을 버퍼로 받아 한 번에 돌려줍니다. 그래서 스트리밍 요청은 생성이 끝날 때까지 기다린 뒤 한꺼번에 받게 됩니다. 스트리밍은 백로그입니다.

## gateway-home 확인 (Ollama)

`llm-api.json`의 endpoint `configuration`을 `{"baseUrl": "http://127.0.0.1:11434"}`로 둡니다.

```bash
curl -s http://localhost:28082/llm/v1/chat/completions \
  -H 'Content-Type: application/json' \
  -d '{"model":"qwen2.5:0.5b","messages":[{"role":"user","content":"hi"}]}'
curl -s http://localhost:28082/llm/v1/models
```

- [x] 1단계의 `/llm-baseline` 응답과 같은 형식이 돌아옴
- [x] Ollama를 끄고 요청하면 502가 돌아옴

## 완료 기준

- [x] 2단계 테스트와 이 단계 테스트 1~4 통과
- [x] 위 gateway-home 확인 항목 통과

## 열린 질문

- 클라이언트 요청 헤더 중 어떤 것을 provider로 넘길지. 우선 `Content-Type`과 `Accept`만 넘기고 나머지는 버리는 허용 목록 방식을 제안합니다. `Authorization`은 4단계에서 다룹니다.
- provider 응답 헤더 중 어떤 것을 돌려줄지. 우선 `Content-Type`만 제안합니다.
- provider 타임아웃을 이 단계에서 설정으로 둘지, 백로그로 둘지

## 결과

2026-11-30 완료.

**구조**

provider 호출은 connector와 분리된 `provider` 패키지에 두었습니다. 4~6단계는 이 경계에 붙습니다.

| 클래스 | 역할 |
|---|---|
| `LlmOpenAiEndpointConnector` | 요청에서 `ProviderCall`을 만들고, 답을 응답에 쓰고, 실패를 502로 바꿈 |
| `provider.ProviderAddress` | `baseUrl`을 host, port, ssl, 기본 경로로 한 번만 파싱. http/https가 아니거나 URL이 아니면 거절 |
| `provider.ProviderCall` / `ProviderAnswer` | provider로 보낼 요청과 받은 응답(body 전체) |
| `provider.ProviderClient` | Vert.x HTTP client 하나로 provider를 호출. client는 첫 요청 때 만들고 connector가 멈출 때 닫음 |

**열린 질문의 답**

- provider로 넘기는 요청 헤더: `Content-Type`, `Accept`만. 나머지(예: `X-Client-Secret`)는 버립니다. 테스트로 고정했습니다.
- 클라이언트로 돌려주는 응답 헤더: `Content-Type`만
- 타임아웃: 설정을 만들지 않았습니다. 백로그로 넘깁니다. 지금은 Gateway의 요청 타임아웃에만 의존합니다.
- provider 연결 실패: `ExecutionFailure(502)`, key `LLM_PROVIDER_UNREACHABLE`, message `The LLM provider could not be reached`. 클라이언트 응답에는 provider 주소를 넣지 않고, Gateway 로그(WARN)에만 남깁니다.

**테스트** (17개 통과)

| 테스트 | 내용 |
|---|---|
| factory | 2단계 9개 + 잘못된 `baseUrl` 형식 2개 (`not a url`, `ftp://...`) |
| Gateway | chat 요청 body 전달과 응답 상태·body 그대로 / `/v1/models?limit=1` 쿼리 전달 / provider 404 오류 그대로 / `Content-Type`·`Accept` 외 헤더 미전달 / `text/event-stream` 응답 전체 전달 / provider 연결 불가 시 502 |

**gateway-home (Ollama)**

- `/llm/v1/chat/completions`: `/llm-baseline`과 같은 형식의 응답(`"content":"Paris"`, `usage` 포함)
- `/llm/v1/models`: 200, 모델 목록
- 없는 모델: Ollama의 404 JSON 오류가 그대로 옴
- 없는 경로(`POST /llm/v1/files`): Ollama의 `404 page not found` 텍스트가 그대로 옴. 5단계에서 Gateway가 먼저 막게 됩니다.
- Ollama를 끈 상태: `502`, `{"message":"The LLM provider could not be reached","http_status_code":502}`, Gateway 로그에 `WARN ... Unable to reach the LLM provider at http://127.0.0.1:11434`
- Ollama를 다시 켜면 바로 200으로 돌아옴
- `"stream": true`: 200, `text/event-stream`, 이벤트 전체와 `[DONE]`이 옴. 다만 **생성이 끝난 뒤 한꺼번에** 옵니다(버퍼링). 진짜 스트리밍은 백로그입니다.

스트리밍 응답 body가 비어서 오던 버그를 포함해, 구현 중에 겪은 문제는 아래 "시행착오"에 정리했습니다.

## 코드 변경 기록

커밋: `6b75ecaea3` feat: relay llm-openai requests to the provider (8개 파일, +452줄 −20줄)

`<모듈>` = `gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai`

| 파일 | 변경 | 내용 |
|---|---|---|
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/``LlmOpenAiEndpointConnector.java` | 수정 | 고정 응답을 지우고 중계로 바꿈. `connect()`: 요청 body 읽기 → `ProviderClient.send()` → `writeResponse()`로 상태·`Content-Type`·body 쓰기 → 실패하면 `interruptWith(502, LLM_PROVIDER_UNREACHABLE)`. 넘기는 요청 헤더 허용 목록(`Content-Type`, `Accept`), 경로·쿼리 조합(`pathAndQuery`), 멈출 때 HTTP client 닫기(`doStop`) 추가. body는 `chunks(...)`로 씀 |
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/``provider/ProviderAddress.java` | 추가 | `baseUrl`을 host, port, ssl, 기본 경로로 파싱. http/https가 아니거나 URL이 아니거나 host가 없으면 `IllegalArgumentException` |
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/``provider/ProviderCall.java` | 추가 | provider로 보낼 요청(메서드, 경로+쿼리, 헤더, body) record |
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/``provider/ProviderAnswer.java` | 추가 | provider에서 받은 응답(상태, `Content-Type`, body 전체) record |
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/``provider/ProviderClient.java` | 추가 | Vert.x HTTP client로 provider 호출. client는 첫 호출 때 `synchronized`로 한 번만 만들고 `close()`로 닫음. 응답 body를 전부 읽어 `ProviderAnswer`로 돌려줌 |
| `<모듈>/src/test/java/io/gravitee/plugin/endpoint/llm/openai/``LlmOpenAiEndpointConnectorFactoryTest.java` | 수정 | 잘못된 `baseUrl` 형식 2가지(`not a url`, `ftp://...`) 추가 |
| `<모듈>/src/test/java/io/gravitee/plugin/endpoint/llm/openai/``LlmOpenAiEndpointConnectorGatewayTest.java` | 수정 | 고정 응답 테스트를 중계 테스트 6개로 바꿈. `configureApi`에서 `baseUrl`을 WireMock 포트로 바꾸고, 응답을 한 체인에서 모으는 도우미(`exchange`, `GatewayAnswer`) 추가 |
| `<모듈>/src/test/resources/apis/llm-api-unreachable.json` | 추가 | 연결 불가 테스트용 API(경로 `/llm-unreachable`) |

`factory`, 설정 클래스, `plugin.properties`, 스키마, `gateway-home.sh`, 템플릿은 바꾸지 않았습니다. 저장소 밖에서는 `gateway-home/plugins/`의 zip만 새 것으로 바꿨습니다.

## 시행착오

### 1. tests-sdk가 `baseUrl`을 WireMock 포트로 바꿔 주지 않음

- **상황**: tests-sdk는 API를 배포하기 전에 endpoint 설정의 포트를 WireMock 포트로 바꿔 줍니다. 그런데 `AbstractGatewayTest.updateEndpointsPort`를 보니 **`target`이라는 필드만** 바꿉니다. 우리 플러그인의 필드 이름은 `baseUrl`입니다.
- **해결**: 테스트에서 `configureApi(ReactableApi<?>, Class<?>)`를 재정의해, 배포 직전에 endpoint 설정을 `{"baseUrl":"http://localhost:<WireMock 포트>"}`로 바꿨습니다. WebSocket·gRPC용 테스트 기반 클래스가 같은 훅을 쓰는 것을 보고 따라 했습니다.
- **연결 불가 테스트**: provider가 없는 상황을 만들려면 아무도 듣지 않는 포트가 필요합니다. 고정 포트(예: 1)는 환경에 따라 열려 있을 수 있어서, `new ServerSocket(0)`으로 빈 포트를 받은 뒤 바로 닫아 그 포트를 씁니다. 이 테스트만 별도 API(`llm-api-unreachable.json`, 경로 `/llm-unreachable`)를 메서드 단위 `@DeployApi`로 배포합니다.

### 2. 응답 body는 같은 체인 안에서 읽음 (예방)

- **상황**: 처음 쓴 테스트 도우미는 응답 객체를 `blockingGet()`으로 받은 뒤 `response.body()`를 따로 읽었습니다.
- **위험**: Vert.x의 응답은 스트림입니다. 응답을 받은 시점과 body를 구독하는 시점 사이에 body가 이미 다 지나가 버리면, 나중에 읽을 때 비어 있거나 끝나지 않을 수 있습니다.
- **해결**: 실제로 실패를 보기 전에, 상태·`Content-Type`·body를 한 체인(`flatMap(response -> response.body().map(...))`) 안에서 모으도록 바꿨습니다. `ProviderClient`도 같은 방식으로 provider 응답을 읽습니다.

### 3. Vert.x 5에는 rx 전용 `Buffer`가 없음

- **증상**: `package io.vertx.rxjava3.core.buffer does not exist`
- **원인**: Vert.x 4까지는 rx API용 `io.vertx.rxjava3.core.buffer.Buffer` 래퍼가 있었지만, 이 저장소가 쓰는 Vert.x 5.0.12에서는 없어졌습니다. rx API도 `io.vertx.core.buffer.Buffer`를 그대로 받습니다.
- **해결**: import를 `io.vertx.core.buffer.Buffer`로 바꿨습니다.
- **참고**: Vert.x 의존성은 pom에 따로 넣지 않아도 됩니다. `gravitee-gateway-api`(provided)가 `vertx-core`와 `vertx-rx-java3`를 함께 가져옵니다(`mvn dependency:tree -Dincludes=io.vertx`로 확인).

### 4. HTTP client 지연 생성의 경쟁 처리

- **상황**: Vert.x 인스턴스는 요청의 실행 컨텍스트(`ctx.getComponent(Vertx.class)`)에서만 얻을 수 있어서, HTTP client를 첫 요청 때 만듭니다. 처음에는 `AtomicReference.compareAndSet`으로, 동시에 두 개가 만들어지면 진 쪽을 닫는 방식으로 썼습니다.
- **문제**: 진 쪽 client를 닫는 코드가 `close().subscribe()`로 오류를 그냥 버렸습니다. 저장소 규칙(빈 오류 처리 금지)에 어긋나고, 코드도 필요 이상으로 복잡했습니다.
- **해결**: client 생성은 가벼운 작업이라 `synchronized` 메서드로 단순하게 바꿨습니다.

### 5. 스트리밍 응답의 body가 비어서 옴 (테스트는 통과했는데 실제로는 실패)

이번 단계의 가장 큰 문제였습니다.

- **증상**: 자동 테스트는 모두 통과한 상태에서 gateway-home으로 `"stream": true` 요청을 보냈더니, 응답이 `200`, `Content-Type: text/event-stream`, **`content-length: 0`**으로 비어서 왔습니다. 같은 요청을 `/llm-baseline`(http-proxy)으로 보내면 정상이었습니다.
- **재현**: Ollama 없이 같은 상황을 만드는 Gateway 테스트를 추가했습니다. WireMock이 `Content-Type: text/event-stream`으로 응답하게 했더니 body가 빈 문자열로 와서 실패했습니다. 이것으로 Ollama가 아니라 Gateway와 플러그인 사이의 문제라는 것을 확인했습니다.
- **원인 추적**: Gateway 코드에서 `text/event-stream`과 `isStreaming`을 검색했습니다.
  - `RequestUtils.hasStreamingContentType()`: 응답에 `Content-Length`가 없고 `Content-Type`이 `text/event-stream`, gRPC, `application/octet-stream`이면 **스트리밍 응답**으로 분류합니다.
  - `BufferFlow.body(Buffer)`: 스트리밍 응답이면 **아무것도 하지 않고 조용히 무시**합니다. 오류도 로그도 없습니다.
  - 우리 connector는 `Content-Type: text/event-stream` 헤더를 먼저 쓰고 `response.body(...)`로 내용을 넣었습니다. 그래서 body가 버려졌습니다.
- **해결**: `response.body(...)` 대신 `response.chunks(Flowable.just(...))`로 씁니다. `chunks`는 스트리밍 여부와 상관없이 동작하고, http-proxy도 이 방식을 씁니다.
- **검증**: 추가한 테스트가 수정 전에는 실패하고 수정 후에는 통과했습니다. gateway-home에서도 이벤트 전체와 `[DONE]`이 오는 것을 확인했습니다.
- **교훈**:
  - WireMock 테스트는 `application/json` 응답만 다루고 있었습니다. **자동 테스트가 통과해도 실제 provider로 확인하는 단계(curl)가 필요한 이유**가 이것입니다.
  - 6단계에서 응답 body를 가로채 읽을 때도 같은 함정이 있습니다. 스트리밍 응답에서는 `response.body()`/`onBody()`가 비어 있으므로, 사용량은 provider에서 받은 원본(`ProviderAnswer`)에서 읽어야 합니다.

### 6. Ollama를 끄려다 제 셸을 끔

- **증상**: 502 확인을 위해 Ollama를 끄려고 `kill $(pgrep -u "$USER" -f '[o]llama serve')`를 실행했더니, 명령이 `Exit code 144`로 끝났고 Ollama는 계속 떠 있었습니다.
- **원인**: 같은 명령 줄의 뒷부분에 Ollama를 다시 띄우는 `ollama serve` 문자열이 들어 있었습니다. `pgrep -f`는 프로세스의 전체 명령 줄을 검사하므로 **지금 실행 중인 제 셸**도 찾아냈고, `kill`이 그 셸을 종료했습니다. `[o]llama` 트릭은 pgrep 자신을 빼 주지만, 같은 문자열을 담은 다른 셸까지 빼 주지는 못합니다.
- **해결**: `ps`로 Ollama 프로세스 번호(3383257)를 확인하고 그 번호만 `kill`했습니다.
- **교훈**: 프로세스를 끌 때는 pgrep 결과를 먼저 눈으로 확인하거나 pid를 직접 지정하세요. 끄는 명령과 다시 띄우는 명령은 한 줄에 같이 쓰지 마세요.
