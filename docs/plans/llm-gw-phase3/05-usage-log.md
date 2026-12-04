# 5단계: reactor의 LLM 전용 처리, 사용량 기록

[README](README.md)의 5단계입니다. 요청 한 건이 끝날 때 reactor가 `llm.usage` 한 줄을 남깁니다. 줄에는 API, 플랜, Application, 응답 상태, 모델, 토큰 수가 들어갑니다. 실패한 요청(401, 404, 502, provider 오류)도 한 줄을 남기고, 응답은 그대로 클라이언트에 갑니다.

## 시작 전에 코드로 확인한 것

| 질문 | 답 | 근거 |
|---|---|---|
| 요청이 어떻게 끝나든 도는 자리가 있나 | **있음.** after-handle processor 체인은 entrypoint 응답을 만든 뒤, `response.end()` 직전에 돎. 중단(`interruptWith`)된 요청도 `processThrowable`을 거쳐 이 자리에 옴 | `DefaultApiReactor.handleRequest()`의 `executeProcessorChain(ctx, afterHandleProcessors, RESPONSE)` |
| reactor 플러그인이 이 체인에 processor를 더할 수 있나 | **있음, 다만 우회해야 함.** `ApiProcessorChainFactory.afterHandleProcessors(Api)`는 `protected`이고 수정 가능한 목록을 돌려줌. 그런데 `DefaultApiReactorFactory`의 `apiProcessorChainFactory` 필드는 생성자에서 직접 만드는 `final` 필드라 바꿀 수 없음 | `ApiProcessorChainFactory`, `DefaultApiReactorFactory` 생성자 |
| 그러면 어디서 바꾸나 | 인자 11개짜리 `buildApiReactor(...)`를 재정의해 `new DefaultApiReactor(...)`를 직접 부르고, 처리 체인 팩토리만 내 것으로 넘김. 쓰는 필드(`applicationContext`, `entrypointConnectorPluginManager` 등)와 `createTracingContext`는 모두 `protected` | `DefaultApiReactorFactory.buildApiReactor` |
| 이 자리에서 응답 상태를 읽을 수 있나 | **있음.** entrypoint 응답 처리 뒤라 `ctx.response().status()`가 최종 상태 | Gateway 테스트로 확인(404, 500, 502) |

## 정한 것

| 항목 | 결정 | 이유 |
|---|---|---|
| 역할 나눔 | endpoint `llm-openai`는 응답 body에서 사용량을 읽어 **속성**으로 남기고 로그는 쓰지 않음. reactor가 요청 끝에 **한 번** 씀 | 사전 학습 때 정한 방향(PLAN.md). endpoint까지 가지 않은 요청(401, 404)도 한 줄을 남기려면 reactor가 써야 함 |
| 속성 이름 | `llm.response.model`(String), `llm.usage.prompt_tokens`, `llm.usage.completion_tokens`, `llm.usage.total_tokens`(Long). `LlmOpenAiEndpointConnector`의 `public static final` 상수 | 4단계의 `llm.model`, `llm.stream`과 같은 방식. 플러그인끼리는 클래스를 나눠 쓰지 않으므로 reactor는 이름을 상수로 따로 두고, 단위 테스트가 두 쪽 상수가 같은지 확인함 |
| 줄 형식 | `llm.usage api= plan= application= status= stream= requested_model= model= prompt_tokens= completion_tokens= total_tokens=`. 값이 없으면 `-` | 필드 순서가 늘 같고 공백으로 나뉘어 `grep`, `awk`로 바로 읽힘. smoke의 "usage is logged"는 `llm.usage`로 시작하는 줄만 세므로 그대로 통과 |
| 값 정리 | 공백과 제어 문자를 `_`로 바꿈 | 모델 이름은 클라이언트와 provider가 정함. 공백이나 줄바꿈이 있으면 필드나 줄 하나를 꾸며 넣을 수 있음. 로그를 쓰는 reactor가 경계 |
| 속성 타입이 다를 때 | 그 필드만 `-` | 정책이 속성을 덮어쓸 수 있음. 줄 전체를 잃지 않음 |
| 기록 실패 | WARN 한 줄만 남기고 요청은 그대로 끝냄 | 사용량 기록 때문에 클라이언트 응답이 바뀌면 안 됨 |
| subscription | **남기지 않음** | Gateway 테스트에서 keyless 플랜이 subscription id에 **클라이언트 IP**를 넣는 것을 봄(아래 시행착오). 개인정보를 로그에 남기지 않음. 소비자 구분은 플랜 + Application으로 충분 |
| 스트리밍 | `stream=true`면 토큰은 `-` | endpoint가 SSE body에서 usage를 읽지 않음. 스트림 끝의 usage는 Phase 5 |

## 만든 것과 바꾼 것

| 파일 | 내용 |
|---|---|
| `LlmOpenAiEndpointConnector` (endpoint) | `logUsage`를 `exposeUsage`로 바꿈. 로그 대신 속성 4개를 남김. 속성 이름 상수 4개 |
| endpoint `README.adoc` | "Usage log" 절을 "Usage attributes" 절로 바꿈 |
| `LlmUsageLine` (reactor, 새 파일) | 필드 10개 record와 `format()`. `-` 채우기, 공백과 제어 문자 정리 |
| `LlmUsageProcessor` (reactor, 새 파일) | after-handle `Processor`. 속성과 응답 상태를 읽어 INFO 한 줄. 실패하면 WARN 후 완료 |
| `LlmProxyApiProcessorChainFactory` (reactor, 새 파일) | `ApiProcessorChainFactory` 상속. `afterHandleProcessors`에 `LlmUsageProcessor`를 더함(로깅이 켜져 있으면 `LogResponseProcessor` 다음) |
| `LlmProxyApiReactorFactory` | 생성자에서 위 팩토리를 만들고, 인자 11개 `buildApiReactor`를 재정의해 그 팩토리로 `DefaultApiReactor`를 만듦. 부모 메서드를 옮겨 온 것이라 부모가 바뀌면 같이 맞춰야 한다고 주석으로 남김 |
| reactor `README.adoc` (새 파일) | 사용량 로그 형식과 필드 출처 |

## 테스트

| 모듈 | 테스트 | 수 |
|---|---|---|
| reactor | `LlmUsageLineTest`: 필드 순서, 없는 값과 빈 값은 `-`, 줄바꿈과 공백으로 필드를 꾸밀 수 없음 | 4 |
| reactor | `LlmUsageProcessorTest`: 속성과 상태로 한 줄, provider까지 안 간 요청은 `-`, 다른 타입 속성은 `-`, subscription id(IP)를 남기지 않음, 읽다가 예외가 나도 완료하고 WARN, 속성 이름이 entrypoint·endpoint 상수와 같음 | 6 |
| reactor | `LlmProxyApiGatewayTest`: 사용량을 endpoint 로거가 아니라 `LlmUsageProcessor` 로거에서 봄. chat 200(토큰 3/1/4), models 200과 provider 500(토큰 `-`), 허용 목록 밖 404, provider 연결 실패 502가 각각 한 줄 | 12 (고친 것 4) |

합계: entrypoint 36, `llm-openai` 35, reactor 32. 모두 통과.

## 결과 (2026-12-04)

- RED: 새 테스트 12개가 실패했습니다. `LlmUsageLineTest` 4개는 빈 `format()`, `LlmUsageProcessorTest` 4개는 아무것도 하지 않는 processor, Gateway 테스트 4개는 사용량 줄이 없어서 실패했습니다. 상수 비교 테스트는 상수를 먼저 만들어 처음부터 통과했습니다.
- GREEN: 위 합계대로 모두 통과했습니다.
- gateway-home: 바뀐 두 zip(endpoint, reactor)만 `plugins/`에 복사하고 띄웠습니다. `assemble`은 `plugins/*.zip`을 지워 사전 학습 때 넣은 `api-key`, `transform-headers` zip이 사라지므로 쓰지 않았습니다. smoke 5개가 모두 통과했고, 로그는 다음과 같았습니다(시각과 로거 이름은 줄임).

```
llm.usage api=llm-api plan=keyless-plan application=1 status=200 stream=- requested_model=- model=- prompt_tokens=- completion_tokens=- total_tokens=-
llm.usage api=llm-api plan=keyless-plan application=1 status=200 stream=- requested_model=qwen2.5:0.5b model=qwen2.5:0.5b prompt_tokens=31 completion_tokens=10 total_tokens=41
llm.usage api=llm-api plan=keyless-plan application=1 status=404 stream=- requested_model=- model=- prompt_tokens=- completion_tokens=- total_tokens=-
llm.usage api=llm-key-api plan=apikey-plan application=app-demo status=200 stream=- requested_model=qwen2.5:0.5b model=qwen2.5:0.5b prompt_tokens=31 completion_tokens=10 total_tokens=41
llm.usage api=llm-key-api plan=- application=- status=401 stream=- requested_model=- model=- prompt_tokens=- completion_tokens=- total_tokens=-
llm.usage api=llm-api plan=keyless-plan application=1 status=200 stream=true requested_model=qwen2.5:0.5b model=- prompt_tokens=- completion_tokens=- total_tokens=-
```

  - 줄 순서대로: models 목록, chat, 허용 목록 밖 `POST /v1/files`(body `{}`라 `requested_model=-`), API Key 플랜 `/llm-key`, 키 없는 `/llm-key`, `"stream": true` chat.
  - API Key 플랜에서는 `plan=apikey-plan application=app-demo`가 남았습니다. 키 없는 요청은 보안 체인에서 401이 나서 플랜과 Application이 정해지지 않았습니다.
  - 401 요청도 entrypoint를 거치지 않았는데 한 줄이 남았습니다. 보안 체인 실패도 after-handle 체인까지 옵니다.

## 확인하지 않은 것

- 응답 시간이 지나 `timeout`으로 끝난 요청의 줄. 코드상 같은 자리를 지나지만 실행해 보지 않았습니다.
- 클라이언트가 응답 중에 연결을 끊은 경우. 체인이 dispose되면 after-handle 체인이 돌지 않을 수 있습니다.
- API에 로깅(`analytics.logging`)이 켜진 경우 `LogResponseProcessor`와 함께 도는 순서. 코드상 그 뒤에 붙습니다.

## 시행착오

| 막힌 것 | 원인과 해결 |
|---|---|
| Gateway 테스트의 기대값(`plan=- application=-`)이 틀림 | tests-sdk는 플랜이 없는 API에 keyless `default_plan`을 붙이고, 테스트용 `KeylessPolicy`가 `application=1`, subscription id에 `request().remoteAddress()`를 넣음. 기대값을 관찰한 값으로 고치고, IP가 로그에 남지 않도록 subscription 필드를 뺌 |
| `LlmUsageProcessorTest`가 완료되지 않고 오류 | `ctx.withLogger(log)`가 로그 줄에 노드 정보를 붙이려고 `getComponent(Node.class)`를 부르는데, 테스트의 `DefaultExecutionContext`에는 component provider가 없어 NPE. `CustomComponentProvider`에 mock `Node`를 넣어 해결. 같은 방식이 `FailoverInvokerTest`에 있음 |
| smoke가 모두 404 | `GATEWAY_URL` 기본값(8082)으로 돌렸는데 지금 gateway-home은 28082에서 들음. 8082에는 다른 프로세스가 404를 돌려줌. `GATEWAY_URL=http://localhost:28082`로 다시 돌려 통과 |
| `buildApiReactor` 재정의 | 부모 본문을 옮겨 왔으므로 upstream이 `DefaultApiReactor` 생성자나 이 메서드를 바꾸면 함께 고쳐야 함. 컴파일이 인자 수 변화는 잡지만, 부모가 새로 하는 일은 잡지 못함 |
| Gateway 종료 | `pgrep`으로 찾은 pid 중 `java`만 `kill`. 143으로 종료 |

## 코드 변경 기록

| 커밋 | 내용 |
|---|---|
| `b7a4043e9f` | feat: llm-proxy reactor가 요청마다 사용량 한 줄을 기록 |
| (이 문서와 함께) | docs: 5단계 기록 |
