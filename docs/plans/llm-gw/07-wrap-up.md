# 7단계: 마무리

## 목표

1~6단계 결과를 문서와 반복 가능한 스모크 테스트로 남겨서, PLAN.md Phase 2를 끝냅니다. 이 결과는 Phase 3(통합 LLM Gateway), Phase 4(기능 걷어내기), Phase 6(gravitee-node 흡수)에서 **동작이 유지되는지 확인하는 안전망**이 됩니다.

## 할 일

- [x] `scripts/gateway-home/README.md`에 LLM API 사용법을 추가합니다. Ollama 준비, `llm-api.json` 설정 항목(`baseUrl`, `apiKey`), curl 예를 씁니다.
- [x] 스모크 확인을 스크립트 하나로 묶습니다. `/echo`, `/llm/v1/models`, `/llm/v1/chat/completions`, 거절 경로를 차례로 호출하고 기대 상태 코드를 검사합니다. 위치는 `scripts/gateway-home/` 아래를 제안합니다.
- [x] 플러그인 `README.adoc`에 설정 항목, 허용 경로, 사용량 로그 형식을 정리합니다. http-proxy 플러그인에도 같은 파일이 있습니다.
- [x] [PLAN.md](../../PLAN.md)를 갱신합니다. Phase 2 상태, 완료 기준 체크, 진행 기록, 그리고 이번에 정한 사항(로그 형식, 경로 규칙, 헤더 규칙)을 적습니다.
- [x] 이 폴더 [README.md](README.md)의 단계 표를 모두 "완료"로 바꿉니다.

## 완료 기준 (PLAN.md Phase 2와 같음)

- [x] PLAN.md의 테스트 7개에 해당하는 테스트가 모두 통과함 (3~6단계에 나뉘어 있음)
- [x] `curl http://localhost:28082/llm/v1/chat/completions ...`로 Ollama의 응답을 받음
- [x] 로그에서 사용량 기록을 확인함
- [x] 허용 목록 밖의 경로가 거절되는 것을 확인함
- [x] 스모크 스크립트가 통과함

## 다음 후보

백로그(README의 "이번 계획에서 하지 않는 것") 중에서 고릅니다. 실제 LLM 클라이언트는 대부분 `"stream": true`를 쓰므로, **스트리밍 중계**가 가장 먼저 필요해질 가능성이 큽니다.

## 결과

2026-11-30 완료. PLAN.md Phase 2를 완료로 바꿨습니다.

**스모크 스크립트** (`scripts/gateway-home/smoke.sh`)

```
$ GATEWAY_URL=http://localhost:28082 scripts/gateway-home/smoke.sh
PASS echo API
PASS models are listed
PASS chat completion is relayed
PASS usage is logged
PASS path outside the allow list is refused
All checks passed against http://localhost:28082
```

| 상황 | 결과 |
|---|---|
| Gateway, echo 백엔드, Ollama가 모두 떠 있음 | 5개 PASS, exit 0 |
| 아무것도 듣지 않는 포트(`28099`) | 5개 FAIL(상태 `000`), exit 1 |
| `GATEWAY_HOME`이 없는 폴더 | 사용량 로그 확인만 FAIL(`no log file at ...`), exit 1 |

사용량 로그는 chat 요청 전후의 `llm.usage` 줄 수를 비교해 확인합니다. 로그 appender가 비동기라서 1초 기다린 뒤 셉니다.

**문서**

| 문서 | 내용 |
|---|---|
| `scripts/gateway-home/README.md` | LLM API 절(호출 예, 동작 표, 설정 항목, 키 주의), 스모크 테스트 절, 플러그인 표와 폴더 구성 갱신 |
| 플러그인 `README.adoc` | 설정 항목(`baseUrl`, `apiKey`), 허용 경로, 거절 응답, 전달 헤더, 사용량 로그 형식, 오류 표, 한계. 운영자용 문서라 영어로 씀(AGENTS.md) |
| `docs/PLAN.md` | Phase 2 상태 완료, 준비·gateway-home·완료 기준 체크, Phase 2 "결과" 절(정한 규칙 표), 미룬 일을 Phase 5 백로그에 추가, 진행 기록 |

**완료 기준 확인**

- 테스트: PLAN.md 테스트 1~7은 플러그인 모듈의 Gateway 테스트로 확인합니다(1·4: 3단계, 2·3: 4단계, 5: 5단계, 6·7: 6단계). 모듈 테스트 57개 통과(6단계 커밋 기준, 이번 단계는 Java 코드를 바꾸지 않음).
- curl, 사용량 로그, 거절: 스모크 스크립트의 5개 확인으로 대신합니다.

## 코드 변경 기록

커밋: `07bf5c6826` feat: add a smoke check script for the gateway home (2개 파일: `smoke.sh`, gateway-home `README.md`). 나머지 문서는 이 기록과 같은 docs 커밋

| 파일 | 변경 | 내용 |
|---|---|---|
| `scripts/gateway-home/smoke.sh` | 추가 | 스모크 테스트 5개. `GATEWAY_URL`, `GATEWAY_HOME`, `LLM_MODEL` 환경 변수. 실패가 있으면 exit 1 |
| `scripts/gateway-home/README.md` | 수정 | LLM API 절, 스모크 테스트 절 추가. 플러그인 표에 `endpoint-llm-openai`, `apis/` 복사 설명, zip 개수(7 → 8), 파일 구성 갱신 |
| `gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai/README.adoc` | 추가 | 플러그인 설정과 동작 설명 |
| `docs/PLAN.md` | 수정 | Phase 2 완료 처리와 결과 절, Phase 5 백로그 추가 |

Java 코드, 테스트, 템플릿 API 정의는 바꾸지 않았습니다.

## 시행착오

### 1. 템플릿 포트와 이 서버의 포트가 다름

- **상황**: 스모크 스크립트의 기본 주소를 정하려고 보니, 템플릿 `gravitee.yml`은 `8082`(echo 백엔드 `8081`)인데 이 서버의 gateway-home은 `28082`/`28081`이었습니다.
- **원인**: `assemble`은 `config/gravitee.yml`이 이미 있으면 덮어쓰지 않습니다. 이 서버에는 포트를 직접 바꾼 설정이 남아 있었습니다.
- **해결**: 기본값은 템플릿과 같은 `8082`로 두고, `GATEWAY_URL`로 바꿀 수 있게 했습니다. 이 서버에서는 `GATEWAY_URL=http://localhost:28082`로 실행합니다.

### 2. `grep -c`가 0줄일 때 exit 1을 냄

- **현상**: 처음 쓴 `[[ -f "$log" ]] && grep -c ... || echo 0`은 일치하는 줄이 없으면 `0`을 두 번 출력할 수 있었습니다.
- **원인**: `grep -c`는 일치가 없을 때 `0`을 출력하면서 exit 1을 냅니다. 그러면 `|| echo 0`도 실행됩니다.
- **해결**: `if`로 파일 유무를 나누고, `grep -c ... || true`로 exit 코드만 무시합니다. 이유를 주석으로 남겼습니다.

### 3. 임시 파일 위치

- **상황**: 응답 body를 담을 임시 파일을 처음에는 스크립트 폴더(저장소 안)에 만들었습니다. 스크립트가 중간에 죽으면 저장소에 파일이 남습니다.
- **해결**: 기본 `mktemp`로 시스템 임시 폴더에 만들고, `trap`으로 지웁니다. 응답 body 하나라서 `/tmp`의 용량 제한(2GB 공유)과는 관계없습니다.

### 4. 검증하지 않은 secret 문법을 문서에 쓸 뻔함

- **상황**: `README.adoc` 예제에 `apiKey`를 secret 표현식(`{#secrets.get(...)}`)으로 넣었다가 뺐습니다.
- **이유**: 4단계에서 secret provider로 키를 읽는 것은 확인하지 않고 백로그로 넘겼습니다. 동작을 확인하지 않은 문법을 운영자 문서에 쓰면 그대로 따라 하다 막힙니다.
- **해결**: 예제는 평문 값으로 두고, secret은 "지원하지만 아직 시도하지 않음"으로 적었습니다.

### 5. 계획 도중 Phase 번호가 바뀜

- **상황**: 7단계 직전에 PLAN.md에 새 Phase 3(통합 LLM Gateway)을 넣으면서, 기존 Phase 3~5가 4~6으로 밀렸습니다. 이 문서의 목표 문단은 예전 번호(Phase 3 기능 걷어내기, Phase 5 gravitee-node)를 쓰고 있었습니다.
- **해결**: 목표 문단의 번호를 새 번호로 고쳤습니다. 1~6단계 문서에는 PLAN.md Phase 번호를 쓴 곳이 없었고, 이 폴더 README의 백로그 문장(Phase 4 → 5)은 PLAN.md 수정 커밋에서 함께 고쳤습니다.
