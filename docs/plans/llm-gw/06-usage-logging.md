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

- [ ] 로그 한 줄에 모델과 토큰 수가 있음
- [ ] `/llm/v1/models` 요청은 사용량 로그를 남기지 않거나, 남기더라도 오류 없이 지나감

## 완료 기준

- [ ] 이전 단계 테스트와 이 단계 테스트 1~4 통과
- [ ] 위 gateway-home 확인 항목 통과

## 열린 질문

- 로그를 Gateway 기본 로그(`gravitee.log`)에 섞을지, `logback.xml`에서 별도 logger와 파일(`llm-usage.log`)로 뺄지. 별도 파일이면 나중에 수집하기 쉽습니다.
- 로그 수준(INFO 제안)
- 응답 body 크기 상한. 매우 큰 응답을 JSON으로 파싱하는 비용을 막을지

## 결과

(단계를 마치면 적습니다.)
