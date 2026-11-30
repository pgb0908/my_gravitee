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

- [ ] 이전 단계 테스트와 이 단계 테스트 1~3 통과
- [ ] 위 curl 두 개가 기대대로 응답함

## 열린 질문

- `ExecutionFailure`로 거절할 때 응답 body를 OpenAI 형식 JSON으로 만들 수 있는지, 아니면 Gateway 기본 오류 형식으로 나가는지. 기본 형식으로 나간다면 connector가 응답을 직접 써서 끝내는 방식과 비교해 정합니다.
- 허용 목록을 설정(`configuration`)으로 뺄지. 우선 상수로 두고, 필요할 때 옮깁니다.
- 경로 끝의 `/`(예: `/v1/models/`)를 같은 경로로 볼지

## 결과

(단계를 마치면 적습니다.)
