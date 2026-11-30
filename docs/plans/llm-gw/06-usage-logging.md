# 6단계: (d) 사용량 로그

## 목표

provider 응답 JSON에서 `model`과 `usage`의 토큰 수를 읽어 **Gateway 로그에 한 줄**로 남깁니다. 사용량을 읽다가 실패해도 클라이언트 응답에는 영향이 없어야 합니다.

## 로그 형식 (제안)

```
llm.usage api=<API id> model=<model> prompt_tokens=<n> completion_tokens=<n> total_tokens=<n>
```

- `ctx.withLogger(log)`로 남겨서 요청 컨텍스트(API, 요청 id)가 같이 찍히게 합니다.
- 프롬프트나 응답 내용, 키는 남기지 않습니다. 숫자와 모델 이름만 남깁니다.

## 바꿀 것

- provider 응답 body를 클라이언트로 돌려주기 전에 한 번 읽어 JSON을 파싱합니다. 3단계에서 응답을 버퍼로 받기로 했으므로, 그 버퍼를 읽으면 됩니다.
- 사용량 추출은 순수 로직으로 분리합니다. 예: `UsageExtractor.extract(Buffer) → Optional<Usage>`.
- 기록은 작은 인터페이스(예: `UsageRecorder`) 뒤에 둡니다. 지금은 로그 구현 하나만 있고, 나중에 metrics나 리포터 구현을 추가할 자리가 됩니다.

## 먼저 쓸 테스트

| # | 테스트 | 종류 |
|---|---|---|
| 1 | `usage`와 `model`이 있는 응답에서 세 토큰 수와 모델을 뽑는다 | `UsageExtractor` 단위 테스트 |
| 2 | `usage`가 없거나, JSON이 아니거나, 필드 타입이 다르면 빈 값을 돌려주고 예외를 던지지 않는다 | `UsageExtractor` 단위 테스트 |
| 3 | 응답에 `usage`가 있으면 사용량이 기록된다 (PLAN.md 테스트 6) | Gateway 테스트 |
| 4 | provider가 `usage` 없는 응답이나 JSON이 아닌 오류 응답을 줘도 요청은 실패하지 않고 그대로 전달된다 (PLAN.md 테스트 7) | Gateway 테스트 |

Gateway 테스트 3에서 "기록됐다"를 확인하는 방법은 둘 중 하나를 고릅니다.

- 테스트에서 logback `ListAppender`를 붙여 로그 줄을 확인
- `UsageRecorder` 테스트 구현을 주입해 호출 여부를 확인. factory가 리플렉션으로 만들어지므로 주입 방법이 필요합니다.

## gateway-home 확인

```bash
curl -s http://localhost:28082/llm/v1/chat/completions \
  -H 'Content-Type: application/json' \
  -d '{"model":"qwen2.5:0.5b","messages":[{"role":"user","content":"hi"}]}'
grep 'llm.usage' ~/java/opensource/gravitee/gateway-home/logs/gravitee.log | tail -1
```

- [x] 로그 한 줄에 모델과 토큰 수가 있음
- [x] `/llm/v1/models` 요청은 사용량 로그를 남기지 않거나, 남기더라도 오류 없이 지나감

## 완료 기준

- [x] 이전 단계 테스트와 이 단계 테스트 1~4 통과
- [x] 위 gateway-home 확인 항목 통과

## 열린 질문

- 로그를 Gateway 기본 로그(`gravitee.log`)에 섞을지, `logback.xml`에서 별도 logger와 파일(`llm-usage.log`)로 뺄지. 별도 파일이면 나중에 수집하기 쉽습니다.
- 로그 수준(INFO 제안)
- 응답 body 크기 상한. 매우 큰 응답을 JSON으로 파싱하는 비용을 막을지

## 결과

2026-11-30 완료.

**로그 한 줄** (gateway-home, Ollama)

```
12:51:28.834 [vert.x-eventloop-thread-15] [] INFO  i.g.p.e.l.o.LlmOpenAiEndpointConnector - llm.usage api=llm-api model=qwen2.5:0.5b prompt_tokens=30 completion_tokens=10 total_tokens=40
```

**열린 질문의 답**

- **로그 위치**: 기존 `gravitee.log`에 섞습니다. logger는 connector 클래스(`io.gravitee.plugin.endpoint.llm.openai.LlmOpenAiEndpointConnector`)라서, 나중에 별도 파일로 빼려면 `logback.xml`에 이 logger와 appender만 추가하면 됩니다. `gateway-home`의 `logback.xml`이 `io.gravitee`를 INFO로 두어서 설정을 바꾸지 않아도 찍힙니다.
- **로그 수준**: INFO
- **body 크기 상한**: 두지 않았습니다. 3단계부터 응답 body를 어차피 전부 메모리에 받으므로 파싱이 추가 상한을 만들지 않습니다. 대신 `Content-Type`이 `application/json`일 때만 파싱합니다(스트리밍 `text/event-stream`은 읽지 않음). 상한은 provider 타임아웃과 함께 백로그로 둡니다.

**계획과 달라진 것**

- **`UsageRecorder` 인터페이스를 만들지 않았습니다.** 구현이 로그 하나뿐이라 지금은 쓸모없는 추상화입니다(AGENTS.md "speculative abstraction 금지"). metrics나 리포터가 필요해질 때 `logUsage()`를 그 자리로 바꾸면 됩니다.
- **`UsageExtractor` 대신 `Usage` record의 `Usage.from(contentType, body)`** 로 만들었습니다. 추출 결과와 추출 규칙이 한 곳에 있습니다.
- **API id**: 계획대로 `api=<API id>`를 넣었습니다. 처음에는 로그 패턴의 `[%X{api}]`(MDC)에 찍힐 것으로 봤지만 gateway-home에서 비어 있었습니다(아래 시행착오 3). 그래서 실행 컨텍스트의 `gravitee.attribute.api` 속성을 메시지에 직접 넣었습니다.

**`usage`를 읽는 규칙** (`Usage.from`)

- `Content-Type`이 `application/json`으로 시작할 때만 읽습니다(`; charset=...` 허용).
- 최상위 `model`이 문자열이고, `usage.prompt_tokens`, `completion_tokens`, `total_tokens`가 모두 정수일 때만 값이 있습니다. 하나라도 없거나 타입이 다르면 빈 값입니다. `prompt_tokens_details` 같은 중첩 필드는 무시합니다.
- 예외를 던지지 않습니다. 사용량을 읽다가 실패해도 응답은 이미 그대로 나갑니다.
- `model`의 제어 문자(줄바꿈 등)는 `_`로 바꿉니다. Ollama처럼 클라이언트가 보낸 모델 이름을 그대로 돌려주는 provider에서, 모델 이름에 줄바꿈을 넣어 가짜 로그 줄을 만드는 것을 막습니다.
- 로그에는 API id, 모델, 숫자만 남습니다. 프롬프트, 응답 내용, 키는 남지 않습니다.

**테스트** (57개 통과, 이번에 20개 추가)

| 테스트 | 내용 |
|---|---|
| `UsageTest` | 모델과 세 토큰 수 추출 / `charset`이 붙은 `Content-Type` / 빈 값 12가지(`usage` 없음, `model` 없음, 토큰 하나 없음, 문자열·소수 토큰, 숫자 `model`, `usage`가 문자열, 배열, JSON 아님, 잘린 JSON, 빈 body) / JSON이 아닌 `Content-Type` 3가지(`null`, `text/event-stream`, `text/plain`) / `model`의 줄바꿈 치환 |
| Gateway | chat 응답 → 로그 한 줄 `llm.usage api=llm-api model=m prompt_tokens=3 completion_tokens=1 total_tokens=4`, 응답 body는 그대로 / `usage` 없는 `/v1/models` 200 응답과 JSON이 아닌 body의 500 응답 → 둘 다 그대로 전달되고 사용량 로그 없음 |

**gateway-home**

| 요청 | 결과 |
|---|---|
| `POST /llm/v1/chat/completions` | 200, 사용량 로그 한 줄 (위) |
| `GET /llm/v1/models` | 200, 로그 없음 |
| `POST /llm/v1/chat/completions` (`"stream": true`) | 200, 로그 없음 (`text/event-stream`이라 읽지 않음) |
| 없는 모델(`"model":"nope"`) | 404 (Ollama 응답 그대로), 로그 없음 |

네 요청 뒤 늘어난 `llm.usage` 줄은 1개였습니다.

## 코드 변경 기록

커밋: `918705cbc4` feat: log the token usage of llm-openai responses (4개 파일)

`<모듈>` = `gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai`

| 파일 | 변경 | 내용 |
|---|---|---|
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/Usage.java` | 추가 | `record Usage(model, promptTokens, completionTokens, totalTokens)`. `from(contentType, body)`가 JSON 응답에서 사용량을 읽어 `Optional`로 돌려줌. 예외 없음, `model`의 제어 문자 치환 |
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/LlmOpenAiEndpointConnector.java` | 수정 | `doOnSuccess`에서 응답을 쓴 뒤 `logUsage()` 호출. `ctx.withLogger(log).info("llm.usage api=... model=... ...")` |
| `<모듈>/src/test/java/io/gravitee/plugin/endpoint/llm/openai/UsageTest.java` | 추가 | 추출 규칙 단위 테스트 18개 |
| `<모듈>/src/test/java/io/gravitee/plugin/endpoint/llm/openai/LlmOpenAiEndpointConnectorGatewayTest.java` | 수정 | connector logger에 logback `ListAppender`를 붙이는 `@BeforeEach`/`@AfterEach`, 사용량 로그 테스트 2개 |

`pom.xml`, 설정 클래스, 스키마, factory, `provider` 패키지, 템플릿은 바꾸지 않았습니다. logback은 이미 provided 의존성으로 들어와 있어서 테스트에 새 의존성이 필요 없었습니다. 저장소 밖에서는 `gateway-home/plugins/`의 zip만 바꿨습니다.

## 시행착오

### 1. 로그 확인 방법: `ListAppender`를 고른 이유

- **선택지**: 계획은 logback `ListAppender`와 `UsageRecorder` 주입 중에서 고르기로 했습니다.
- **확인**: `DefaultExecutionContext.withLogger(delegate)`는 받은 logger에 위임하는 래퍼를 돌려줍니다. 그래서 logger 이름이 connector 클래스 그대로이고, 그 logback logger에 appender를 붙이면 로그 줄을 잡을 수 있습니다. 주입 방식은 factory가 리플렉션으로 만들어져서 테스트 전용 통로를 따로 만들어야 했습니다.
- **추가로 한 것**: tests-sdk의 `logback-test.xml`은 `io.gravitee`를 debug로 두지만, 테스트가 그 설정에 기대지 않도록 `@BeforeEach`에서 logger 수준을 INFO로 맞추고 `@AfterEach`에서 되돌립니다.

### 2. 앞선 테스트의 로그가 쌓임

- **현상**: 구현 뒤 Gateway 테스트 2개가 실패했습니다. 사용량 로그를 1줄 기대했는데 5줄이 있었고, "로그 없음" 테스트에도 3줄이 있었습니다. 모두 같은 내용(`model=m ... total_tokens=4`)이었습니다.
- **원인**: `@GatewayTest`가 `@TestInstance(PER_CLASS)`라서 테스트 인스턴스 하나를 클래스 전체가 씁니다. `ListAppender`를 필드 초기화로 만들었더니, 앞서 돈 다른 테스트(같은 `CHAT_RESPONSE`를 쓰는 중계 테스트들)의 로그가 계속 쌓였습니다.
- **해결**: `@BeforeEach`에서 appender를 새로 만듭니다. 이유를 테스트 코드 주석에 남겼습니다.
- **교훈**: 구현이 맞는데 테스트가 틀린 경우였습니다. 실패 메시지의 줄 수가 테스트 순서에 따라 달라진다는 점이 단서였습니다.

### 3. MDC의 `api` 칸이 비어 있음

- **현상**: gateway-home 로그 패턴은 `[%X{api}]`로 MDC의 `api`를 찍는데, 사용량 로그 줄에서 이 칸이 `[]`로 비어 있었습니다. `ctx.withLogger`가 API 정보를 자동으로 붙여 줄 것으로 기대했습니다.
- **조사**: `gravitee-node-logging`에 `MdcLoggingConfiguration`(포함할 키 목록 `include`)이 있어, node 설정으로 MDC를 켜야 하는 것으로 보입니다. gateway-home `gravitee.yml`과 저장소의 설정 파일에는 관련 항목이 없었습니다. 설정 키를 찾는 데 시간이 더 들 것 같아 중단했습니다.
- **해결**: 실행 컨텍스트 속성 `ContextAttributes.ATTR_API`(`gravitee.attribute.api`)를 읽어 메시지에 `api=`로 직접 넣었습니다. Gateway 테스트의 기대값에 `api=llm-api`를 먼저 넣어 실패를 확인한 뒤 구현했습니다.
- **남은 일**: MDC 설정 방법은 확인하지 못했습니다. 켜면 요청 id 같은 다른 정보도 같이 찍힐 수 있으니, 필요해지면 다시 봅니다.

### 4. prettier가 바꾼 코드에 문자열 치환이 맞지 않음

- **현상**: API id를 넣으려고 스크립트로 문자열을 치환했는데, 대상 줄을 찾지 못했습니다.
- **원인**: 앞서 `prettier:write`가 `logUsage()`의 들여쓰기와 줄바꿈을 바꿔, 처음에 쓴 모양과 달라져 있었습니다.
- **해결**: 현재 파일을 읽고 정확한 문자열로 다시 고쳤습니다. 포맷터를 돌린 뒤에는 이전에 쓴 코드 모양을 가정하지 않습니다.
