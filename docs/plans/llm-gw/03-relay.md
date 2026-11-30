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

- [ ] 1단계의 `/llm-baseline` 응답과 같은 형식이 돌아옴
- [ ] Ollama를 끄고 요청하면 502가 돌아옴

## 완료 기준

- [ ] 2단계 테스트와 이 단계 테스트 1~4 통과
- [ ] 위 gateway-home 확인 항목 통과

## 열린 질문

- 클라이언트 요청 헤더 중 어떤 것을 provider로 넘길지. 우선 `Content-Type`과 `Accept`만 넘기고 나머지는 버리는 허용 목록 방식을 제안합니다. `Authorization`은 4단계에서 다룹니다.
- provider 응답 헤더 중 어떤 것을 돌려줄지. 우선 `Content-Type`만 제안합니다.
- provider 타임아웃을 이 단계에서 설정으로 둘지, 백로그로 둘지

## 결과

(단계를 마치면 적습니다.)
