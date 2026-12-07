# 5단계: gateway-home 반영과 정리

[Phase 3.5 계획](README.md)의 5단계입니다. 1~4단계의 기능을 gateway-home에서 실제 Ollama로 확인하고, 문서를 지금 동작에 맞춥니다.

- 시작일: 2026-12-08

## 정한 것

| 항목 | 결정 | 이유 |
|---|---|---|
| 템플릿 | `llm-api.json`에 라우팅 표(`qwen2.5:0.5b` → `ollama` 그룹)를 넣고, 넘기기용 `llm-failover-api.json`(`/llm-failover`)과 한도용 `llm-limited-api.json`(`/llm-limited`)을 따로 둠 | 기본 API가 늘 실패하는 그룹을 거치거나 한도에 걸리면 평소 실험이 불편함. 기능마다 API를 나누면 스모크에서 하나씩 확인할 수 있음 |
| 넘기기 확인 | 첫 그룹 `offline`을 아무도 듣지 않는 `127.0.0.1:1`로 둠 | Ollama 모델이 하나뿐이라 두 번째 provider가 없음. 연결 실패 넘기기는 실제로 확인할 수 있음 |
| 한도 확인 | keyless 플랜에 1분 1토큰. 두 번 부르고 두 번째가 429인지 봄 | 첫 요청은 같은 분에 이미 썼으면 429일 수 있어 보지 않음. 스모크를 다시 돌려도 통과함 |
| 템플릿 만들기 | 배포 이벤트 JSON(이중 문자열)을 손으로 쓰지 않고 스크립트로 만듦. 스크립트는 저장소에 넣지 않음 | 이스케이프 실수를 막음 |
| `final-arch.md` | 이번에 고치지 않음 | 작업 중에 커밋되지 않은 다른 변경이 있었음 |

## 결과 (2026-12-08)

- gateway-home(포트 28082, Ollama `qwen2.5:0.5b`)을 다시 조립해 재시작하고, 새 템플릿 셋을 `apis/`에 복사함. 세 API 모두 배포됨.
- `GATEWAY_URL=http://localhost:28082 scripts/gateway-home/smoke.sh` 14개 모두 통과. 곧바로 다시 돌려도 14개 통과.
- 로그 확인: `The LLM provider group 'offline' failed, handing over to 'ollama'`(WARN), `llm.usage api=llm-limited-api ... status=429 ... total_tokens=-`.

## 문서 변경 기록

| 파일 | 변경 |
|---|---|
| `scripts/gateway-home/template/apis/llm-api.json` | 라우팅 표 추가, 그룹 이름 `ollama` |
| `scripts/gateway-home/template/apis/llm-failover-api.json`, `llm-limited-api.json` | 새 파일 |
| `scripts/gateway-home/smoke.sh` | 모델 목록(표), 표에 없는 모델 404, 스트리밍(이벤트 여럿, 사용량 이벤트 숨김, `stream=true` 토큰 수), 넘기기, 한도 429 확인 추가. 6개 → 14개 |
| `scripts/gateway-home/README.md` | 라우팅, 넘기기, 토큰 한도 설명과 설정 표, 새 템플릿, 스모크 항목, 8082가 이미 쓰일 때의 포트 안내 |
| `docs/architecture/v2-llm-gateway.md` | 구성, 처리 순서(`LlmApiReactor`), 속성, 오류, 설정, 사용량, 보안, 테스트 수, 제약 표를 지금 동작으로. 11절을 "형식이 다른 provider"로 바꿈 |
| 리액터 `README.adoc` | 라우팅, 토큰 한도 절 추가. 사용량 줄 시점과 스트림 토큰 수 |

## 확인하지 않은 것

- 서로 다른 두 provider 사이의 넘기기(5xx, 429). Gateway 테스트로만 확인함
- 템플릿을 새 home에 처음 복사하는 경로(`apis/`가 빈 경우). 이미 있는 home에 직접 복사함
- 한도 스모크가 분 경계에 걸치는 경우. 드물게 실패할 수 있음
- `final-arch.md`의 "LLM 리액터가 흐름을 물려받음" 설명(11, 339~400, 457, 465행 부근)은 아직 예전 설명
