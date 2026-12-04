# 3단계: 클라이언트 계약을 entrypoint로 옮김

[README](README.md)의 3단계입니다. Phase 2에서 endpoint `llm-openai`에 둔 **경로 허용 목록과 OpenAI 형식 오류**를 entrypoint `llm-proxy`로 옮깁니다. 이제 endpoint는 provider 쪽 일(중계, 인증 주입, 사용량)만 맡습니다.

## 시작 전에 코드로 확인한 것

`DefaultApiReactor.handleRequest()`의 요청 단계 순서는 다음과 같습니다.

```
organization flow → 보안 체인(플랜) → entrypoint.handleRequest() → API 플랜 flow, API flow → endpoint.connect()
```

그래서 허용 목록을 entrypoint로 옮기면 동작이 두 가지 바뀝니다.

| 항목 | 2단계까지 (endpoint) | 3단계부터 (entrypoint) |
|---|---|---|
| 자격 증명이 없는 요청 | 플랜이 먼저 거절함 | 같음 |
| 허용 목록 밖의 요청과 API 정책 | API flow의 정책(rate limit 등)이 **실행된 뒤** endpoint에서 거절 | 정책을 **실행하기 전에** 거절 |

거절된 요청이 rate limit 횟수를 쓰지 않게 되므로 이쪽이 맞다고 판단했습니다.

## 만든 것과 바꾼 것

| 파일 | 내용 |
|---|---|
| `AllowedOperations`, `OpenAiError`와 두 테스트 | `llm-openai`에서 entrypoint 모듈로 `git mv`. `io.vertx.core.http.HttpMethod` 대신 `io.gravitee.common.http.HttpMethod`를 씀. 요청의 메서드 타입이 이것이라 변환이 필요 없음 |
| `LlmProxyEntrypointConnector.handleRequest()` | 허용된 메서드와 경로면 통과. 아니면 `ctx.interruptWith()`로 404, 키 `LLM_PATH_NOT_ALLOWED`, `application/json`, OpenAI 형식 body. `pathInfo`가 비어 있으면 `/`로 봄(Phase 2와 같음) |
| entrypoint `pom.xml` | `jackson-databind`를 `provided`로 추가. Gateway lib에 이미 있어서 zip에는 들어가지 않음 |
| entrypoint `README.adoc` (새 파일) | 허용 경로, 오류 형식, 확인 시점(보안 뒤, API flow 전) |
| `LlmOpenAiEndpointConnector` | 허용 목록 확인, `PATH_NOT_ALLOWED_KEY`, `APPLICATION_JSON` 상수를 지움. 이제 들어온 요청을 그대로 중계함 |
| `llm-openai` `README.adoc` | 허용 목록 절과 오류 표의 404 행을 지우고, 허용 여부는 `llm-proxy` entrypoint가 정한다고 적음 |
| `scripts/gateway-home/README.md` | 허용 경로와 거절을 entrypoint가 맡는다고 고침 |

진단 키 `LLM_PATH_NOT_ALLOWED`와 오류 body는 바꾸지 않았습니다. 클라이언트와 Console 쪽에서 보이는 결과는 같습니다.

## 테스트

| 모듈 | 테스트 | 수 |
|---|---|---|
| entrypoint | `LlmProxyEntrypointConnectorTest`: 허용된 두 작업은 통과하고 `interruptWith`를 부르지 않음. `POST /v1/files`, `GET /v1/chat/completions`는 404 + 키 + `application/json` + OpenAI 오류. 경로가 없으면 `GET /`로 거절. 응답은 통과 | 9 (새로 쓴 것 6) |
| entrypoint | `AllowedOperationsTest`, `OpenAiErrorTest` (옮김) | 11 |
| entrypoint | `LlmProxyEntrypointConnectorFactoryTest` (2단계) | 6 |
| `llm-openai` | 남은 단위 테스트 | 35 (46에서 11개가 옮겨 감) |
| reactor | `LlmProxyApiGatewayTest`의 거절 테스트 2개(허용 목록 밖 경로, 다른 메서드)가 이제 entrypoint를 거쳐 통과. 나머지는 그대로 | 20 |

### 테스트로 덮지 못한 것

- "거절된 요청은 API 정책을 실행하지 않음"은 코드의 단계 순서로 확인했습니다. Gateway 테스트로 보이려면 정책 플러그인을 reactor 모듈의 테스트 의존성으로 더 넣어야 해서, 5단계에서 플랜과 정책을 확인할 때 함께 다룹니다.
- endpoint만 단독으로 "아무 경로나 중계함"을 보이는 테스트는 없습니다. endpoint는 `llm-proxy` entrypoint 뒤에서만 선택되므로(2단계), 실제로 도달하는 요청은 이미 허용 목록을 통과한 것입니다.

## 결과 (2026-12-04)

- RED: 새 entrypoint 테스트 5개가 실패했습니다. 거절 3개는 `handleRequest`가 그냥 완료돼서, 허용 2개는 요청을 읽지 않아 Mockito가 쓰지 않은 stub으로 실패시켰습니다. 옮긴 테스트 11개는 통과했습니다.
- GREEN: entrypoint 26, `llm-openai` 35, reactor 20. 모두 통과했습니다.
- gateway-home: `assemble` 후 `GATEWAY_URL=http://localhost:28082 scripts/gateway-home/smoke.sh` 5개가 모두 통과했습니다. 추가로 `GET /llm/v1/chat/completions`는 404와 OpenAI 오류, `Accept` 없는 `POST /llm/v1/files`는 404 `text/plain`이었습니다.

## 시행착오

| 막힌 것 | 원인과 해결 |
|---|---|
| Gateway를 내리는 명령이 다시 exit code 144로 끝남 | 1단계와 같은 원인. `pkill -f "<패턴>"`의 패턴 문자열이 그 명령을 돌리는 셸의 명령줄에도 들어 있어서 셸까지 종료됨. Gateway는 정상 종료(143)했고 포트가 닫힌 것을 확인함. 다음부터는 `pgrep`으로 Gateway의 pid만 골라 `kill <pid>`로 내림 |

## 코드 변경 기록

| 커밋 | 내용 |
|---|---|
| `5c4c9ecd00` | 허용 목록과 OpenAI 형식 오류를 entrypoint로 옮김, endpoint 정리, 두 플러그인 README와 entrypoint pom, gateway-home README |
| `7d80214f59` | 이 문서, Phase 3 README의 상태, 2단계 문서의 커밋 해시 |
