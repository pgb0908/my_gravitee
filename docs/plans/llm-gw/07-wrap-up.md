# 7단계: 마무리

## 목표

1~6단계 결과를 문서와 반복 가능한 스모크 테스트로 남겨서, PLAN.md Phase 2를 끝냅니다. 이 결과는 Phase 3(기능 걷어내기)와 Phase 5(gravitee-node 흡수)에서 **동작이 유지되는지 확인하는 안전망**이 됩니다.

## 할 일

- [ ] `scripts/gateway-home/README.md`에 LLM API 사용법을 추가합니다. Ollama 준비, `llm-api.json` 설정 항목(`baseUrl`, `apiKey`), curl 예를 씁니다.
- [ ] 스모크 확인을 스크립트 하나로 묶습니다. `/echo`, `/llm/v1/models`, `/llm/v1/chat/completions`, 거절 경로를 차례로 호출하고 기대 상태 코드를 검사합니다. 위치는 `scripts/gateway-home/` 아래를 제안합니다.
- [ ] 플러그인 `README.adoc`에 설정 항목, 허용 경로, 사용량 로그 형식을 정리합니다. http-proxy 플러그인에도 같은 파일이 있습니다.
- [ ] [PLAN.md](../../PLAN.md)를 갱신합니다. Phase 2 상태, 완료 기준 체크, 진행 기록, 그리고 이번에 정한 사항(로그 형식, 경로 규칙, 헤더 규칙)을 적습니다.
- [ ] 이 폴더 [README.md](README.md)의 단계 표를 모두 "완료"로 바꿉니다.

## 완료 기준 (PLAN.md Phase 2와 같음)

- [ ] PLAN.md의 테스트 7개에 해당하는 테스트가 모두 통과함 (3~6단계에 나뉘어 있음)
- [ ] `curl http://localhost:28082/llm/v1/chat/completions ...`로 Ollama의 응답을 받음
- [ ] 로그에서 사용량 기록을 확인함
- [ ] 허용 목록 밖의 경로가 거절되는 것을 확인함
- [ ] 스모크 스크립트가 통과함

## 다음 후보

백로그(README의 "이번 계획에서 하지 않는 것") 중에서 고릅니다. 실제 LLM 클라이언트는 대부분 `"stream": true`를 쓰므로, **스트리밍 중계**가 가장 먼저 필요해질 가능성이 큽니다.

## 결과

(단계를 마치면 적습니다.)
