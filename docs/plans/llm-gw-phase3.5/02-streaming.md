# 2단계: 진짜 스트리밍과 스트림 사용량

[Phase 3.5 계획](README.md)의 2단계입니다. provider가 SSE(`text/event-stream`)로 답하면, 지금처럼 끝까지 읽은 뒤 한꺼번에 보내지 않고 **이벤트가 오는 대로 클라이언트에 보냅니다.** 스트림 응답에서도 토큰 수를 사용량 줄에 남깁니다.

- 시작일: 2026-12-07

## 시작 전에 확인한 것

| 질문 | 답 | 근거 |
|---|---|---|
| Gateway가 응답 청크를 흘려보내나 | **흘려보냄.** 응답이 스트림(`text/event-stream`, gRPC, octet-stream이고 `Content-Length` 없음)이면 Gateway는 청크를 모으지 않음 | `RequestUtils.hasStreamingContentType`, `BufferFlow` |
| 스트림을 흘려보내는 선례가 있나 | **있음.** `http-proxy` endpoint가 응답 헤더를 받은 시점에 `endpointResponse.toFlowable()`을 `response.chunks(...)`에 넘김. 클라이언트가 끊으면 `doOnCancel`에서 provider 요청을 reset | `HttpConnector.getEndpointResponseChunks` |
| 요청 타임아웃이 긴 스트림을 끊나 | **끊지 않음.** 요청 타임아웃은 응답 단계 processor까지만 걸리고, 응답 전송(`response.end`)에는 걸리지 않음 | `LlmApiReactor.handleRequest` |
| Ollama가 스트림에서 토큰 수를 주나 | `stream_options.include_usage=true`일 때만, 마지막 이벤트(`"choices":[]`)로 줌 | 계획 문서 |
| 응답 단계 정책이 스트림을 모으는 경우 | `onChunks`, `onBody`를 쓰는 응답 정책이 있으면 그 정책이 스트림을 끝까지 읽음 | [1단계 시행착오](01-llm-reactor.md#시행착오) |

## 정한 것

| 항목 | 결정 | 이유 |
|---|---|---|
| 흘려보내는 응답 | provider 응답의 `Content-Type`이 `text/event-stream`일 때만 | 일반 JSON 응답은 지금처럼 끝까지 읽어 사용량 속성을 응답 단계 전에 채움. 응답 정책이 그 속성을 읽는 동작을 바꾸지 않음 |
| 사용량 요청 | 요청 body가 JSON 객체이고 `"stream": true`이면 provider로 보내는 body에 `stream_options.include_usage=true`를 넣음 | provider마다 방법이 다르므로 endpoint가 맡음. 그 밖의 요청 body는 바이트 그대로 보냄 |
| 사용량 이벤트 전달 | 클라이언트가 직접 `include_usage: true`를 보냈으면 전달. Gateway가 넣었으면 그 이벤트(`"choices":[]`이고 `usage`가 있음)를 클라이언트에 보내지 않음 | 요청하지 않은 클라이언트가 `choices[0]`을 읽다가 실패할 수 있음 |
| 이벤트 경계 | 빈 줄(`\n\n` 또는 `\r\n\r\n`)로 이벤트를 나누고, 이벤트 단위로 내보냄. 청크 끝의 미완성 이벤트는 다음 청크와 이어 붙임 | 이벤트가 청크 둘에 걸쳐도 읽을 수 있어야 함. 내보내는 바이트는 빼는 이벤트를 빼면 provider 응답과 같음 |
| 사용량 속성 | 사용량 이벤트가 지나갈 때 지금과 같은 속성 4개(`llm.response.model`, `llm.usage.*`)를 채움 | 리액터와 사용량 줄은 바꾸지 않음. 1단계에서 사용량 줄을 응답 전송 뒤로 옮겼으므로 값이 들어감 |
| 스트림 도중 provider 오류 | 오류를 그대로 흘려 클라이언트 연결을 끊음. endpoint가 warn으로 한 번 남김 | 응답 헤더가 이미 나가서 상태 코드를 바꿀 수 없음. 끝난 것처럼 정상 종료하면 클라이언트가 잘린 응답을 완성된 것으로 봄 |
| 클라이언트가 끊었을 때 | provider 요청을 reset | `http-proxy`와 같음. provider가 계속 생성하며 비용을 쓰지 않게 함 |

## 먼저 쓸 테스트

| # | 테스트 | 종류 |
|---|---|---|
| 1 | 스트림 요청 body: `stream: true`이고 옵션이 없으면 `include_usage`를 넣음. 이미 `true`면 바이트 그대로. `stream`이 없거나 `false`, JSON이 아님, 빈 body는 바이트 그대로. `include_usage: false`는 `true`로 바꾸고 Gateway가 넣은 것으로 봄. 다른 필드는 유지 | 단위 (`ProviderRequestBodyTest`) |
| 2 | SSE 이벤트 읽기: 사용량 이벤트가 한 청크에 있을 때, 두 청크에 걸칠 때, 없을 때, `[DONE]`만 있을 때, CRLF일 때. Gateway가 넣은 사용량 이벤트는 빼고, 아니면 유지. 내보낸 바이트를 이으면 (뺀 이벤트를 빼고) 입력과 같음 | 단위 (`SseUsageTapTest`) |
| 3 | 첫 이벤트가 provider 응답이 끝나기 전에 클라이언트에 도착함. 테스트용 provider가 첫 이벤트를 보낸 뒤, 클라이언트가 그것을 받았다는 신호를 받아야 나머지를 보냄. Gateway가 모으면 첫 이벤트가 오지 않아 실패 | Gateway (`LlmProxyStreamingGatewayTest`) |
| 4 | `stream: true` 요청: provider가 받은 body에 `include_usage: true`, 클라이언트 응답에 사용량 이벤트가 없음, 사용량 줄에 `stream=true`와 토큰 수 | Gateway |
| 5 | 클라이언트가 `include_usage: true`를 보내면 사용량 이벤트가 그대로 옴 | Gateway |
| 6 | 회귀: `stream`이 없는 요청과 JSON 응답은 지금과 같은 응답과 사용량 줄(기존 테스트) | Gateway |

시간에 기대는 확인(첫 청크까지 걸린 시간)은 쓰지 않습니다. 3번은 신호를 주고받는 방식이라 결정적입니다.

## 결과 (2026-12-07)

- endpoint 모듈 테스트 55개(새 `ProviderRequestBodyTest` 12개, `SseUsageTapTest` 8개 포함), 리액터 모듈 테스트 37개(새 `LlmProxyStreamingGatewayTest` 3개 포함), entrypoint 모듈 테스트 36개가 모두 통과. 기존 테스트는 고치지 않음.
- 새 Gateway 테스트 3개는 바꾸기 전에 모두 실패함(첫 이벤트가 오지 않아 10초 타임아웃).
- gateway-home(Ollama `qwen2.5:0.5b`): `stream: true` 요청의 청크가 약 0.6초 간격으로 하나씩 도착함. 응답에 사용량 이벤트가 없음. 사용량 줄: `llm.usage api=llm-api plan=keyless-plan application=1 status=200 stream=true requested_model=qwen2.5:0.5b model=qwen2.5:0.5b prompt_tokens=30 completion_tokens=10 total_tokens=40`. 스모크 6개 통과.

## 코드 변경 기록

| 파일 | 변경 |
|---|---|
| `ProviderRequestBody` (endpoint, 새 파일) | 스트림 요청 body에 `stream_options.include_usage=true`를 넣고, Gateway가 넣었는지 기억함. 그 밖의 body는 바이트 그대로 |
| `SseUsageTap` (endpoint, 새 파일) | SSE를 이벤트 단위로 내보내며 사용량 이벤트를 읽음. Gateway가 넣은 사용량 이벤트는 뺌 |
| `Usage` | JSON 노드에서 읽는 `from(JsonNode)`를 나눔. 스트림 이벤트와 일반 응답이 같은 규칙을 씀 |
| `ProviderClient`, `ProviderAnswer` | 응답 헤더를 받는 즉시 돌려주고, body는 `Flowable<byte[]>`로 흘림. 구독이 취소되면 provider 요청을 reset |
| `LlmOpenAiEndpointConnector` | `text/event-stream` 응답은 이벤트 단위로 흘리고, 그 밖의 응답은 지금처럼 끝까지 읽은 뒤 전달 |
| gateway-home README | 스트리밍 설명을 새 동작으로 |

## 확인하지 않은 것

- 스트림 도중 provider가 끊었을 때 클라이언트 연결이 끊기는지, 클라이언트가 끊었을 때 provider 요청이 reset되는지. 코드는 `http-proxy`와 같은 방식이지만 자동 테스트가 없음
- `data:` 줄이 여러 개인 이벤트. 줄을 이어 붙여 읽지만, OpenAI 형식 provider는 이벤트마다 한 줄만 씀
- OpenAI 본 서비스. Ollama로만 확인함
- 설계 문서 [v2-llm-gateway.md](../../architecture/v2-llm-gateway.md)의 제약 표(스트리밍 관련 두 줄)는 아직 예전 설명임. 5단계에서 고침
