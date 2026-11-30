# LLM Gateway 플러그인 단계별 계획

[PLAN.md](../../PLAN.md)의 **Phase 2(llm-openai endpoint 플러그인 MVP)**를 작은 단계로 나눈 실행 계획입니다. 한 번에 다 만들지 않고, 단계마다 기능 하나를 붙이고 **자동 테스트와 curl로 검증한 뒤** 다음 단계로 넘어갑니다.

- 작성일: 2026-11-30
- 기준 브랜치: `chore/gateway-only`

## 확정한 결정

| 항목 | 결정 |
|---|---|
| 플러그인 구성 | **endpoint 플러그인 하나**(`llm-openai`)가 중계, 인증 주입, 경로 허용 목록, 사용량 기록을 모두 맡음. 기능은 단계마다 하나씩 붙임 |
| 확인용 LLM | 이 서버에 **로컬 Ollama**를 설치해서 씀 (OpenAI 호환 `/v1`) |
| 검증 방식 | 단계마다 **자동 테스트 먼저**(tests-sdk로 Gateway를 띄우고 WireMock을 가짜 provider로 사용), 그다음 **gateway-home에서 curl**로 한 번 더 확인 |
| 사용량 기록 | 우선 **Gateway 로그**에 남김. metrics나 리포터 연동은 백로그 |
| 설정 관리 | `apis/*.json`의 endpoint `configuration`/`sharedConfiguration`만 씀 (PLAN.md 결정과 같음) |

## 단계

| 단계 | 문서 | 붙이는 것 | 검증 포인트 | 상태 |
|---|---|---|---|---|
| 1 | [01-ollama-baseline.md](01-ollama-baseline.md) | Ollama 설치, 기존 `http-proxy`로 Ollama 중계 | Gateway → Ollama 경로가 플러그인 없이도 도는지 | 완료 (2026-11-30) |
| 2 | [02-plugin-skeleton.md](02-plugin-skeleton.md) | `llm-openai` 모듈 뼈대. 고정 응답만 돌려줌 | zip 로딩 → config 주입 → `connect()` 호출 | 완료 (2026-11-30) |
| 3 | [03-relay.md](03-relay.md) | provider로 요청 중계 | 요청 body와 응답 상태·body가 그대로 오가는지 | 완료 (2026-11-30) |
| 4 | [04-auth-injection.md](04-auth-injection.md) | (a) provider 인증 주입 | 클라이언트 `Authorization`이 지워지고 provider 키가 붙는지 | 완료 (2026-11-30) |
| 5 | [05-path-allowlist.md](05-path-allowlist.md) | (b) 경로 허용 목록 | 허용 밖 경로가 provider 호출 없이 거절되는지 | 완료 (2026-11-30) |
| 6 | [06-usage-logging.md](06-usage-logging.md) | (d) 사용량 로그 | 토큰 수와 모델이 로그에 남고, 실패해도 응답은 그대로인지 | 완료 (2026-11-30) |
| 7 | [07-wrap-up.md](07-wrap-up.md) | 문서, 스모크 테스트 정리 | PLAN.md Phase 2 완료 기준 | 완료 (2026-11-30) |

단계를 끝낼 때마다 이 표의 상태를 바꿉니다.

전체를 마친 뒤의 회고(알게 된 것, 설정 흐름, 확인 질문)는 [retrospective.md](retrospective.md)에 있습니다.

각 단계 문서의 끝에는 같은 순서로 세 섹션이 있습니다. **결과**(무엇을 확인했나), **코드 변경 기록**(어떤 파일을 왜 바꿨나, 커밋 해시), **시행착오**(무엇이 막혔고 어떻게 풀었나).

## 단계마다 지킬 순서

1. **계획 확인**: 그 단계 문서의 "열린 질문"을 먼저 정리합니다. 답이 바뀌면 문서를 고치고 시작합니다.
2. **RED**: "먼저 쓸 테스트"를 작성하고 실패하는 것을 확인합니다.
3. **GREEN**: 테스트가 통과하는 최소 구현을 합니다.
4. **REFACTOR**: 테스트를 유지한 채 정리합니다.
5. **gateway-home 확인**: `build` → `assemble` → `run` 후 문서의 curl을 실행합니다.
6. **기록과 커밋**: 이 README의 상태와 단계 문서의 "결과" 칸을 채우고, Conventional Commits로 커밋합니다.

이전 단계의 테스트는 계속 통과해야 합니다. 깨지면 다음 단계로 넘어가지 않습니다.

## 공통 정보

| 항목 | 값 |
|---|---|
| 플러그인 모듈 | `gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai` |
| 플러그인 id | `llm-openai` (`plugin.properties`의 `id`, API 정의의 endpoint `type`) |
| 본뜰 예제 | 같은 폴더의 `gravitee-apim-plugin-endpoint-http-proxy` |
| Gateway 포트 | `28082` (`gateway-home/config/gravitee.yml`. PLAN.md 본문의 8082는 예전 값) |
| 테스트용 echo 백엔드 | `28081` (`echo-api.json`의 target) |
| Ollama | `127.0.0.1:11434`. 띄우기, 호출, 응답 형식은 [ollama.md](ollama.md) |
| LLM API 경로 | `/llm` (Gateway context path) |

config가 플러그인에 전달되는 경로는 다음과 같습니다.

```
apis/llm-api.json의 endpoint configuration / sharedConfiguration (JSON)
  → DefaultEndpointManager.createAndStartEndpoint()      (gateway-core)
  → LlmOpenAiEndpointConnectorFactory.createConnector(deploymentContext, configuration, sharedConfiguration)
  → PluginConfigurationHelper.readConfiguration(...)  +  생성된 *ConfigurationEvaluator.evalNow(...)
  → new LlmOpenAiEndpointConnector(설정 객체)  →  요청마다 connect(ctx)
```

## 환경 주의 사항

- 이 서버의 `/tmp`는 **다른 사용자와 같이 쓰는 2GB 파티션**입니다. 큰 파일(Ollama 바이너리, 모델)은 `/home` 아래에 받으세요. VS Code Java 언어 서버의 임시 폴더도 `.vscode/settings.json`에서 `/home/gyubong_park/.cache/jdtls-tmp`로 옮겨 두었습니다.
- VS Code 디버거는 `DefaultApiReactor.java`의 긴 메서드 체인 근처나 주석 줄에 breakpoint를 걸면 멈춰 버릴 수 있습니다. 실제 코드가 있는 줄에만 거세요.
- 디버그 세션은 `.vscode/launch.json`의 **"Gateway: boot + attach"**로 시작합니다. 기존 게이트웨이를 먼저 정리하고 띄웁니다.

## 이번 계획에서 하지 않는 것 (백로그)

PLAN.md Phase 5로 넘깁니다. 필요해지면 이 폴더에 단계 문서를 추가합니다.

- 진짜 스트리밍(`"stream": true`, SSE) 중계와 스트림 중 사용량 집계. 3단계 이후 스트리밍 요청은 동작하지만, 생성이 끝난 뒤 한꺼번에 전달됨
- provider 타임아웃 설정(3단계에서 미룸), 재시도, 장애 시 다른 provider로 넘기기
- 사용량을 metrics 필드나 리포터로 내보내기, 토큰 기반 제한
- 여러 provider와 모델 라우팅, 형식 변환이 필요한 provider(Anthropic 등)
- provider 오류 형식 정규화
- provider 키를 평문 대신 환경 변수나 secret provider에서 읽기 (4단계에서 미룸)
