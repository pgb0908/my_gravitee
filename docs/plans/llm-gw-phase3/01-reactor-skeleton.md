# 1단계: reactor `llm-proxy` 뼈대

[README](README.md)의 1단계입니다. `type: LLM_PROXY`인 V4 API를 맡는 reactor 플러그인을 만듭니다. 실행 단계는 기존 V4 실행기와 같습니다. 이 단계에서는 LLM 전용 처리를 넣지 않습니다.

## 만든 것

| 파일 | 내용 |
|---|---|
| `gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/pom.xml` | parent `gravitee-apim-plugin-reactor`. `gravitee-apim-gateway-handlers-api`는 `provided`(groupId `io.gravitee.apim.gateway.handlers`) |
| `LlmProxyApiReactorFactory` | `DefaultApiReactorFactory` 상속. 부모의 22개 인자 생성자를 그대로 넘기고, `canCreate()`만 재정의 |
| `plugin.properties` | `id=llm-proxy`, `type=reactor`, `class=io.gravitee.plugin.reactor.llm.proxy.LlmProxyApiReactorFactory` |
| `src/main/assembly/plugin-assembly.xml` | jar만 담음. reactor는 설정 화면이 없어 `schemas/`가 없음 |
| `scripts/gateway-home/gateway-home.sh` | `repo_plugins`에 reactor 모듈 추가. `PROXY` API에는 영향이 없어 6단계를 기다리지 않음 |

`canCreate()`는 V4이고, `type == LLM_PROXY`이고, HTTP listener가 하나 이상 있을 때만 참입니다. `ReactorFactoryManager`는 받아들이는 팩토리마다 실행기를 만들기 때문에, `PROXY`를 받으면 기존 실행기와 겹칩니다.

## 테스트

| 테스트 | 확인하는 것 |
|---|---|
| `LlmProxyApiReactorFactoryTest` (5개) | `LLM_PROXY` + HTTP listener만 받음. `PROXY`, `MESSAGE`, listener 없음 또는 subscription listener, V2 선언은 거절 |
| `LlmProxyReactorGatewayTest` (6개) | reactor를 `configureReactors()`로 등록한 Gateway에서 `LLM_PROXY` API(`/llm`)가 chat 중계, models 중계(query 유지), 클라이언트 `Authorization` 미전달, 허용 목록 밖 경로 거절, 사용량 로그(`api=llm-proxy-api`)를 그대로 함. 같은 Gateway의 `PROXY` API(`/proxy`)도 계속 동작함 |
| `LlmProxyApiWithoutReactorGatewayTest` (1개) | reactor 없이는 같은 `LLM_PROXY` API가 404이고 provider가 호출되지 않음. 위 테스트가 이 reactor 덕분에 통과한다는 근거 |

계획에서는 "Phase 2 테스트 7개를 이 구성으로 돌림"이라고 적었습니다. 실제로는 Phase 2 Gateway 테스트 12개 중 endpoint 기능마다 하나씩 대표 5개를 골랐습니다(중계, query, 인증 헤더, 허용 목록, 사용량). 12개 전부를 복사하면 같은 테스트가 두 모듈에 생깁니다. 나머지는 `llm-openai` 모듈에서 계속 돕니다.

## 결과 (2026-12-04)

- RED: 구현 전 `LLM_PROXY` 요청 5개가 404로 실패했고, `PROXY` 공존 테스트와 "reactor 없으면 404" 테스트는 통과했습니다.
- GREEN: `canCreate()` 구현 후 모듈 테스트 12개가 모두 통과했습니다(`mvn -o -pl <module> verify`).
- zip: `gravitee-apim-plugin-reactor-llm-proxy-4.14.0-SNAPSHOT.zip`에는 플러그인 jar(5.6KB) 하나만 들어 있습니다. Gateway jar는 들어가지 않습니다.
- gateway-home: `assemble` 후 임시 `LLM_PROXY` API(`/llm-proxy`)를 두고 실행했습니다.
  - 기동 로그: `List of available reactor: > llm-proxy [4.14.0-SNAPSHOT] has been loaded`
  - `POST /llm-proxy/v1/chat/completions` → Ollama 응답 200, 로그 `llm.usage api=llm-proxy-api model=qwen2.5:0.5b prompt_tokens=34 completion_tokens=3 total_tokens=37`
  - `POST /llm-proxy/v1/files` → 404 `path_not_allowed`
  - `/llm/v1/models`(기존 `PROXY`) 200, `/echo` 200
  - 확인 후 임시 API 파일은 지웠습니다. 템플릿 변경은 6단계에서 합니다.

## 시행착오

| 막힌 것 | 원인과 해결 |
|---|---|
| `Non-parseable POM ...: in comment after two dashes` | 다른 pom에서 라이선스 머리말을 줄 범위로 복사하다가 닫는 `-->`를 빠뜨림. 주석을 닫아 해결 |
| 오프라인 빌드(`mvn -o`)에서 Gateway 모듈 jar를 찾지 못함 | 이 모듈이 쓰는 Gateway 모듈의 `4.14.0-SNAPSHOT`이 로컬 저장소(`~/.m2`)에 설치된 적이 없었음. `mvn -o -pl <module> -am -DskipTests -Dskip.validation install`로 상위 모듈을 먼저 설치함(몇 분 걸림. 로그는 `~/.cache/`에 둠). 이 설치 중에 아래 groupId 오류가 드러남 |
| `gravitee-apim-gateway-handlers-api:jar:4.14.0-SNAPSHOT`을 찾지 못함 | groupId가 `io.gravitee.apim.gateway`가 아니라 `io.gravitee.apim.gateway.handlers`임. pom 수정 |
| 단위 테스트에서 생성자가 NPE | 부모 생성자가 만드는 `ApiProcessorChainFactory`가 `Configuration.getProperty(key, Boolean.class, default)`를 읽음. mock이 null을 돌려줘서 깨짐. mock이 기본값(세 번째 인자)을 돌려주게 함 |
| gateway-home에서 임시 API가 배포되지 않음: `Cannot deserialize ... ApiType from String "LLM_PROXY"` | sync 이벤트 payload의 `type`은 enum 이름이 아니라 **라벨**(`llm-proxy`)로 읽힘(`ApiType.fromLabel`). 기존 `"PROXY"`는 라벨 `proxy`와 대소문자만 달라 통과했던 것으로 보임. 6단계 템플릿에서는 payload와 definition 모두 `llm-proxy`로 씀 |
| API 파일을 고친 뒤 Gateway가 내려가 있었고, 명령이 exit code 144로 끝남 | 같은 명령에 넣은 `pkill -f` 패턴이 Gateway와 함께 그 명령을 돌리던 셸까지 맞춰서 종료함. 144는 셸이 신호로 죽었다는 뜻이고 코드 문제는 아님. `pgrep`으로 Gateway가 내려간 것을 확인하고 다시 띄움. 프로세스 종료는 다른 명령과 섞지 않고 따로 돌림 |

## 확인한 것 (README "이 단계에서 정할 것")

- `List<InstrumenterTracerFactory>`처럼 부모 설정에서 `required = false`로 받는 인자도 자식 컨텍스트의 생성자 주입에서 문제없이 들어왔습니다. 테스트 Gateway와 gateway-home 모두 기동에 성공했습니다.
- 추적 모듈 이름은 기본값(`apim`) 그대로 두었습니다.

## 코드 변경 기록

| 커밋 | 내용 |
|---|---|
| `563e8783d3` | reactor 모듈, 상위 pom의 모듈 목록, `gateway-home.sh`의 `repo_plugins` |
| `c914612774` | Phase 3 계획 README, 이 문서, PLAN.md 사전 학습 절 |

2단계에서 이 단계의 대표 Gateway 테스트 5개는 옮겨 온 Phase 2 테스트와 겹쳐서 지웠습니다([02-entrypoint-skeleton.md](02-entrypoint-skeleton.md)).
