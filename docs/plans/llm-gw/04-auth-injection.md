# 4단계: (a) provider 인증 주입

## 목표

클라이언트가 보낸 `Authorization`은 provider로 보내지 않고, **설정한 provider 키를 `Authorization: Bearer <key>`로 붙입니다.** 클라이언트가 provider 키를 몰라도 Gateway를 통해 쓸 수 있게 하는 기능입니다.

## 바꿀 것

- `LlmOpenAiEndpointConnectorSharedConfiguration`에 `apiKey` 필드를 추가하고 `@Secret`을 붙입니다. 키는 endpoint마다가 아니라 provider 단위 설정이라 shared 쪽에 둡니다.
- `sharedConfiguration/schema-form.json`에 `apiKey`를 추가합니다.
- provider 호출 부분에서 클라이언트 `Authorization`을 빼고, `apiKey`가 있으면 `Bearer` 헤더를 붙입니다.
- `apiKey`가 비어 있으면 아무 인증 헤더도 붙이지 않습니다. Ollama 같은 로컬 provider용입니다.

API 정의 예는 다음과 같습니다.

```json
"endpointGroups": [{
  "name": "llm-group",
  "type": "llm-openai",
  "sharedConfiguration": { "apiKey": "sk-test" },
  "endpoints": [{
    "name": "ollama",
    "type": "llm-openai",
    "inheritConfiguration": true,
    "configuration": { "baseUrl": "http://127.0.0.1:11434" }
  }]
}]
```

## 먼저 쓸 테스트

| # | 테스트 |
|---|---|
| 1 | provider로 가는 요청에 `Authorization: Bearer <설정한 키>`가 붙는다 (PLAN.md 테스트 2) |
| 2 | 클라이언트가 보낸 `Authorization`은 provider로 전달되지 않는다 (PLAN.md 테스트 3) |
| 3 | `apiKey`가 비어 있으면 provider로 가는 요청에 `Authorization`이 없다 |

모두 WireMock의 요청 검증(`verify(postRequestedFor(...).withHeader(...))`)으로 확인합니다.

## 구현 메모

- **키를 로그, 예외 메시지, 응답에 남기지 않습니다.** 설정 객체를 통째로 로그에 찍는 코드도 만들지 않습니다.
- `inheritConfiguration: true`여야 그룹의 `sharedConfiguration`이 쓰입니다. `false`면 endpoint의 `sharedConfigurationOverride`가 쓰입니다(`DefaultEndpointManager` 282~283줄).

## gateway-home 확인

Ollama는 `Authorization`을 확인하지 않아서 이 기능을 Ollama로는 검증할 수 없습니다. 자동 테스트가 주 검증입니다. curl로는 키를 설정해도 Ollama 호출이 그대로 되는지만 확인합니다.

- [ ] `apiKey`를 넣은 `llm-api.json`으로 `/llm/v1/chat/completions`가 계속 동작함

## 완료 기준

- [ ] 이전 단계 테스트와 이 단계 테스트 1~3 통과
- [ ] 위 gateway-home 확인 항목 통과

## 열린 질문

- 키를 파일에 평문으로 두지 않는 방법. PLAN.md는 "설정이나 환경 변수"라고 했습니다. Gravitee secret provider나 EL로 환경 변수를 읽을 수 있는지(`@Secret` 필드의 EL 치환) 이 단계에서 확인하고, 안 되면 백로그로 넘깁니다.
- **보안 민감 변경**입니다(인증 헤더와 secret 처리). 커밋과 PR 설명에 그렇게 표시합니다.

## 결과

(단계를 마치면 적습니다.)
