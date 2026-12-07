# 나만의 LLM Gateway 계획

## 최종 목표

Gravitee Gateway의 핵심만 가져와 **새 Gateway를 만듭니다.** 지금처럼 플러그인으로 기능을 확장할 수 있게 하면서, Gravitee의 단점은 보완합니다. 첫 활용처는 **LLM Gateway**입니다.

이 문서에서 말하는 Gravitee의 단점은 다음과 같습니다.

| 단점 | 이 계획에서 대응하는 곳 |
|---|---|
| 핵심 코드가 저장소 수십 개로 흩어져 있고, 최근 버전은 비공개 피드에만 배포됨. 공개 소스만으로 빌드하려면 21개 저장소를 직접 빌드해야 함 | Phase 6: 필요한 라이브러리를 새 저장소로 흡수 |
| 기동에 필요한 부품이 외부 플러그인 zip으로 나뉘어 있음 (zip이 하나 빠지면 기동 실패. 예: `NoClusterManagerException`) | Phase 6: 단일 노드 구현 내장 |
| Gateway 곳곳에 엔터프라이즈 라이선스 검사가 얽혀 있음 | Phase 6: license 제거 |
| V2(legacy)와 V4 실행 엔진이 함께 있어서 코드가 큼 | Phase 4: V2 제거 |
| API 정의를 DB 배포 이벤트 형식으로만 읽음 (파일로 쓰려면 이중으로 감싸야 함) | Phase 4: 파일 기반 로더 |

- 작성일: 2026-11-24 (같은 날 최종 목표 기준으로 재구성)
- 수정: 2026-11-30 (Phase 3에 통합 LLM Gateway 플러그인 추가, 이후 Phase 번호를 하나씩 미룸)
- 수정: 2026-12-03 (Phase 3에 사전 학습 추가: Policy·Flow, Plan·보안, Resource, EL·Secret)
- 수정: 2026-12-08 (Phase 3.5 완료)
- 기준 브랜치: `chore/gateway-only` (upstream `2b0ebc04e76` 기반)

## 로드맵

진행은 두 단계로 나뉩니다. **1단계는 이 저장소에서** 코드를 이해하고 LLM 플러그인을 만듭니다. **2단계는 새 저장소에서** Gateway를 재구성합니다.

```
1단계: 이 저장소 (upstream 구조 유지)              2단계: 새 저장소 (upstream 추적 중단)
┌──────────────────────────────────────────┐      ┌─────────────────────────────────────────┐
│ Phase 1  요청 경로 이해 (디버거)            │      │ Phase 6  gravitee-node 흡수와 축소       │
│ Phase 2  llm-openai endpoint 플러그인 MVP  │      │          (외부 라이브러리 흡수의 첫 대상)  │
│ Phase 3  통합 LLM Gateway 플러그인          │ ───▶ │ 이후     플러그인 API 독립, Spring 결정   │
│          (reactor + entrypoint + endpoint) │      │                                         │
│ Phase 3.5 독립 LLM 리액터와 LLM 기능        │      │                                         │
│ Phase 4  덜 중요한 기능 걷어내기            │      │                                         │
└──────────────────────────────────────────┘      └─────────────────────────────────────────┘
               Phase 5  LLM 기능 확장 (백로그. 두 단계와 병행할 수 있음)
```

| Phase | 어디서 | 목적 | 상태 |
|---|---|---|---|
| 1 | 이 저장소 | V4 요청 경로와 endpoint connector 계약 이해 | 진행 중 |
| 2 | 이 저장소 | `llm-openai` endpoint 플러그인 MVP. 이후 단계의 **회귀 테스트 안전망**도 함께 만듦 | 완료 (2026-11-30, [docs/plans/llm-gw](plans/llm-gw/README.md)) |
| 3 | 이 저장소 | `LLM_PROXY` 타입 API를 맡는 **reactor, entrypoint 플러그인**을 더해 endpoint와 함께 통합 LLM Gateway로 동작시킴 | 완료 (2026-12-07, [docs/plans/llm-gw-phase3](plans/llm-gw-phase3/README.md)) |
| 3.5 | 이 저장소 | `DefaultApiReactor`를 쓰지 않는 **독립 LLM 리액터**를 두고, 진짜 스트리밍, 모델 기반 라우팅과 넘기기, 소비자별 토큰 한도를 붙임 | 완료 (2026-12-08, [docs/plans/llm-gw-phase3.5](plans/llm-gw-phase3.5/README.md)) |
| 4 | 이 저장소 | 쓰지 않는 기능을 걷어내 재구성할 범위를 줄임 | 대기 |
| 5 | 어디서든 | LLM 기능 확장 (스트리밍, 라우팅 등) | 백로그 |
| 6 | 새 저장소 | gravitee-node를 내부 모듈로 흡수하고 축소 | 대기 (Phase 3 이후) |

## 확정한 결정

### 1단계 (이 저장소)

| 항목 | 결정 |
|---|---|
| MVP 기능 | OpenAI 호환 요청 중계 + **(a) provider 인증 주입**, **(b) OpenAI API 경로 고정**, **(d) 사용량(usage) 기록** |
| 연결 대상 | OpenAI 호환 API. 개발과 확인은 **로컬 Ollama**(`/v1`)로 함 |
| 재구성 수준 | **구조 유지, 기능만 걷어내기.** 패키지명과 모듈 구조를 유지해 그동안은 upstream 수정을 받을 수 있게 함 |
| 설정 관리 | **파일만** 사용 (`gravitee.yml`, `apis/*.json`). DB와 Management API 없음 |
| Phase 1 진행 | 직접 디버거로 따라가고, 막히는 부분은 질문 |

### 2단계 (새 Gateway)

| 항목 | 결정 |
|---|---|
| upstream | **재구성 시점부터 추적을 끊음.** 새 저장소로 독립하고, 필요한 upstream 수정만 직접 가져옴 |
| 플러그인 호환 | **초기에는 기존 Gravitee 플러그인 zip과 바이너리 호환을 유지하고, 자체 플러그인 API가 안정되면 끊음.** 호환 기간에는 `io.gravitee.node.api.*`, `gravitee-gateway-api` 같은 API의 패키지명과 시그니처를 바꾸지 않음 |
| 배포 형태 | **단일 노드 우선.** 수평 확장은 상태 없는 인스턴스 여러 개와 로드밸런서로 함. 노드 간 공유 상태가 필요해지면 Redis 같은 외부 저장소로 해결 |
| Spring | **나중에 결정.** 그때까지는 유지하되, 결정할 때 영향 범위가 좁도록 경계를 정리해 둠 |

## 배경 사실

- OpenAI 호환 "중계"만 할 거라면 기존 `http-proxy` endpoint로도 됩니다. 그래서 직접 만드는 플러그인은 단순 프록시가 못 하는 (a), (b), (d)를 맡습니다.
- Gravitee에는 `ApiType.LLM_PROXY`가 정의되어 있지만, 이를 처리하는 플러그인(`gravitee-entrypoint-llm-proxy` 등)은 공개 저장소에 없어서 엔터프라이즈 전용으로 보입니다. 직접 만들어야 하고, 참고할 공개 구현이 없습니다. Phase 3에서 만듭니다.
- 지금 `type: LLM_PROXY`인 API를 배포하면 맡을 reactor가 없습니다. local sync의 `ApiMapper`는 `LLM_PROXY`를 받아들이지만, 기본 V4 실행기 `DefaultApiReactorFactory.canCreate()`는 `PROXY` 타입만 받습니다.
- Gateway는 entrypoint, endpoint, policy, reactor를 모두 **플러그인 zip**으로 읽습니다. 공개 예제로 `endpoint-http-proxy`(main 코드 약 2,000줄)가 이 저장소에 있습니다.
- 모듈별 역할과 빌드에 필요한 모듈은 저장소 루트의 `MODULES.md`에 정리되어 있습니다.
- Gateway의 뼈대(객체 연결, 설정 주입, 기동 순서, 플러그인별 자식 컨텍스트)는 **Spring + gravitee-node**가 맡습니다. **Vert.x**는 네트워크 입출력을, **RxJava**는 요청 처리 파이프라인을 맡습니다. 요청을 처리하는 동안에는 Spring이 관여하지 않습니다.

## 구현 방식

두 단계로 만듭니다. Phase 2는 endpoint 하나로 기능을 검증하고, Phase 3은 그 위에 reactor와 entrypoint를 더해 LLM 전용 API 타입으로 묶습니다.

### Phase 2: endpoint connector 플러그인

```
client ──▶ [entrypoint: http-proxy] ──▶ plan / flow / policies ──▶ [endpoint: llm-openai] ──▶ Ollama (/v1)
              기존 그대로                   기존 그대로                  새로 만들 플러그인
```

- API는 기존 **V4 PROXY 타입**으로 정의하고, endpoint 타입만 새 플러그인(가칭 `llm-openai`)으로 지정합니다.
- entrypoint, 플랜(Keyless/API Key), flow와 정책, local sync는 그대로 씁니다. 새로 만드는 범위가 가장 작습니다.
- **policy만으로 구현**하는 방법은 쓰지 않습니다. provider 연결과 인증은 endpoint가 맡는 게 구조에 맞습니다.

### Phase 3: 통합 LLM Gateway (reactor + entrypoint + endpoint)

```
                  ┌─ [reactor: llm-proxy] ─ type: LLM_PROXY API를 맡는 실행기 ─────────────────────────┐
client ──▶        │ [entrypoint: llm-proxy] ──▶ plan / flow / policies ──▶ [endpoint: llm-openai] ──┼──▶ provider
                  └─ 새로 만듦          새로 만듦          기존 그대로             Phase 2 결과물 ─────────┘
```

- API 정의의 `type`을 `PROXY`에서 **`LLM_PROXY`**로 바꿉니다. 일반 프록시 API(`/echo`)와 LLM API가 서로 다른 실행기에서 돕니다.
- 세 플러그인은 **클라이언트 쪽 계약 / 실행 순서 / provider 쪽 연결**로 나눠 맡습니다(Phase 3 절의 역할 표).
- reactor는 처음부터 다시 만들지 않습니다. 기존 V4 실행기(`DefaultApiReactor`)의 단계 순서를 재사용하고, LLM에 필요한 부분만 덧붙입니다. 그래야 플랜, flow, 정책을 그대로 쓸 수 있습니다.
- 세 플러그인 모두 2단계에서 그대로 씁니다. 플러그인 호환을 유지하는 동안에는 새 Gateway에도 같은 zip을 꽂을 수 있습니다.

---

# 1단계: 이 저장소에서

## Phase 1: 코드 이해 (직접 디버거로 따라가기)

목표는 **V4 HTTP 요청 한 건이 Gateway를 통과하는 경로**와 **endpoint connector의 계약**을 이해하는 것입니다. 기동 과정(Spring 컨텍스트, verticle 배포, 플러그인 로딩)은 2단계 재구성의 기초가 되므로 함께 봅니다.

### 디버깅 환경

1. Gateway를 디버그 모드로 띄웁니다. `run`은 기존 `JAVA_OPTS`에 덧붙이므로 JDWP 옵션을 넘기면 됩니다.
   ```bash
   JAVA_OPTS="-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=*:5005" \
     scripts/gateway-home/gateway-home.sh run
   ```
   기동 과정을 볼 때는 `suspend=y`로 바꿉니다. 그러면 디버거가 붙을 때까지 JVM이 멈춰 기다립니다.
2. IntelliJ에서 **Run → Edit Configurations → + → Remote JVM Debug**를 고르고, 포트를 5005로 해서 Attach합니다.
3. 테스트 백엔드를 띄우고 요청을 보냅니다.
   ```bash
   python3 -m http.server 8081 --bind 127.0.0.1
   curl -i http://localhost:8082/echo/
   ```

참고할 점:
- 플러그인 클래스(`HttpProxyEndpointConnector` 등)는 `plugins/`의 zip에서 별도 classloader로 읽힙니다. 그래도 소스와 빌드가 일치하면 breakpoint가 걸립니다.
- `gravitee-gateway-api`, `gravitee-node` 같은 외부 라이브러리는 IntelliJ의 디컴파일 화면으로 보게 됩니다. 원본 소스로 보려면 엔진 빌드 때 받아 둔 upstream 소스를 "Attach Sources"로 연결하세요. Vert.x는 `~/.m2`에 sources jar가 있습니다.
- 요청 처리는 RxJava 체인입니다. `handle()` 안에서는 체인을 **조립**만 하고 **실행**은 나중에 일어납니다. 실제 동작은 각 컴포넌트의 `execute()`/`connect()` 안쪽에 breakpoint를 걸어 확인합니다.

### breakpoint 경로: 요청 처리

| 순서 | 클래스 | 위치 | 볼 것 |
|---|---|---|---|
| 1 | `HttpProtocolVerticle` | `gravitee-apim-gateway/gravitee-apim-gateway-standalone/gravitee-apim-gateway-standalone-container/.../reactive/standalone/vertx/` | Vert.x HTTP 서버가 요청을 받는 지점 |
| 2 | `DefaultHttpRequestDispatcher` | `gravitee-apim-gateway/gravitee-apim-gateway-reactor/.../reactive/reactor/` | context path(`/echo`)로 API를 찾는 과정 |
| 3 | `DefaultApiReactor` | `gravitee-apim-gateway/gravitee-apim-gateway-handlers/gravitee-apim-gateway-handlers-api/.../reactive/handlers/api/v4/` | `handle()`: 요청 처리 단계(phase) 전체의 순서 |
| 4 | `HttpSecurityChain` (v4) | 같은 모듈 `.../handlers/api/v4/security/` | 플랜 선택과 Keyless 정책 실행 |
| 5 | `FlowChain` (v4) | 같은 모듈 `.../handlers/api/v4/flow/` | flow와 policy가 실행되는 방식 |
| 6 | `HttpEndpointInvoker` | `gravitee-apim-gateway/gravitee-apim-gateway-core/.../reactive/core/v4/invoker/` | endpoint를 고르고 connector를 호출하는 지점 |
| 7 | `DefaultEndpointManager` | 같은 모듈 `.../core/v4/endpoint/` | API 정의의 endpoint를 connector 인스턴스로 만드는 과정 |
| 8 | `HttpProxyEndpointConnector`, `HttpConnector` | `gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-http-proxy/` | **새 플러그인이 구현할 계약**: `connect(ctx)`에서 요청을 읽고 응답을 채우는 방식 |

### breakpoint 경로: 기동 (`suspend=y`)

| 순서 | 위치 | 볼 것 |
|---|---|---|
| 1 | gravitee-node `SpringBasedContainer` | boot 컨텍스트와 main 컨텍스트 생성, 라이프사이클 컴포넌트 시작 |
| 2 | `GatewayNode.components()` | 컴포넌트 기동 순서 |
| 3 | `VertxEmbeddedContainer.startHttpInstances()` | `"spring:..."` 이름으로 verticle을 배포 |
| 4 | Vert.x `VerticleManager.resolveFactories` → gravitee-node `SpringVerticleFactory.createVerticle` | prefix로 factory를 찾고, Spring prototype 빈으로 verticle 인스턴스를 만듦 |
| 5 | `EndpointConnectorPluginHandler` | `gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-handler/`. zip 안의 `plugin.properties`가 factory 클래스로 이어지는 과정 |
| 6 | gravitee-plugin `AnnotationBasedPluginContextConfigurer` | service, repository 플러그인이 Spring 자식 컨텍스트로 로드되는 과정 |

### Phase 1에서 답을 찾을 질문

- endpoint connector가 구현해야 하는 interface와 메서드는 무엇인가? (`HttpProxyEndpointConnector`와 `...Factory` 기준)
- API 정의의 endpoint `configuration` JSON이 어떻게 설정 클래스로 바뀌는가? `schema-form.json`의 역할은 무엇인가?
- connector 안에서 요청 헤더, 경로, body를 읽고 바꾸는 API는 무엇인가? 응답 body를 **가로채서 읽는** 방법은 무엇인가? ((d) 사용량 기록에 필요)
- 요청을 거절할 때 쓰는 방법은 무엇인가? (`ctx.interruptWith(...)` 등, (b)에 필요)
- 사용량을 남길 곳은 어디인가? 로그, metrics 추가 필드(`additionalMetrics` 등), 리포터 중에서 정합니다.
- endpoint connector 플러그인은 Spring 컨텍스트 없이 factory로 직접 만들어지는가? (Phase 6의 Spring 결정에 영향)
- (Phase 4 대비) `handlers-shared-policy-group`, `handlers-guardian`, `handlers-cluster`, `dictionary`는 각각 무슨 기능인가?

### 완료 기준

- [ ] 요청 처리 경로를 디버거로 한 번 끝까지 따라감
- [ ] 기동 경로를 디버거로 한 번 끝까지 따라감
- [ ] 위 질문의 답을 `gravitee-apim-gateway/STRUCTURE.md`(또는 별도 문서)에 정리함
- [ ] 새 endpoint 플러그인의 뼈대(클래스 구성, `plugin.properties`, 설정 클래스, 어셈블리)를 설명할 수 있음

---

## Phase 2: LLM endpoint 플러그인 MVP

### 준비

- [x] Ollama를 설치하고 작은 모델 하나를 받습니다(예: `ollama pull qwen2.5:0.5b`).
- [x] `curl http://localhost:11434/v1/chat/completions`가 응답하는지 확인합니다.

### 모듈

- 위치: `gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai` (in-repo)
- 구성: `endpoint-http-proxy`와 같습니다. connector, factory, configuration, `plugin.properties`, `schema-form.json`, assembly
- `plugin.properties`: `id=llm-openai`, `type=endpoint-connector`

### 기능 (MVP)

| 기능 | 내용 | 설정 예 |
|---|---|---|
| 중계 | 요청을 provider base URL + 경로로 보내고, 응답의 상태와 body를 그대로 돌려줌 | `baseUrl: http://localhost:11434` |
| (a) 인증 주입 | 클라이언트가 보낸 `Authorization`을 지우고 `Bearer <provider key>`를 붙임. 키는 설정이나 환경 변수에서 읽음 | `apiKey: ${OPENAI_API_KEY}` |
| (b) 경로 고정 | 허용한 경로만 보냄 (`POST /v1/chat/completions`, `GET /v1/models`). 나머지는 OpenAI 오류 형식(`{"error": {...}}`)으로 거절 | 허용 목록은 코드 상수로 시작 |
| (d) 사용량 기록 | 응답 JSON의 `usage.prompt_tokens`, `completion_tokens`, `total_tokens`와 `model`을 기록 | Gateway 로그(`gravitee.log`)에 INFO 한 줄 |

Ollama는 `Authorization` 헤더를 확인하지 않습니다. 그래서 (a)는 Ollama로는 검증되지 않고, WireMock 테스트로 검증합니다.

### 먼저 쓸 테스트 (TDD)

`gravitee-apim-gateway-tests-sdk`(`AbstractGatewayTest`)로 Gateway를 띄우고, WireMock을 가짜 OpenAI 서버로 씁니다. 이 테스트들은 Phase 3에서 플러그인을 나눌 때와 Phase 4, Phase 6에서 코드를 걷어낼 때 **동작이 유지되는지 확인하는 안전망**이 됩니다.

1. `POST /v1/chat/completions`의 body가 provider로 그대로 가고, provider 응답의 상태와 body가 그대로 돌아온다.
2. provider로 가는 요청에 `Authorization: Bearer <설정한 키>`가 붙는다.
3. 클라이언트가 보낸 `Authorization`은 provider로 전달되지 않는다.
4. `GET /v1/models`는 허용된다.
5. 허용 목록 밖의 경로(예: `POST /v1/files`)는 provider를 호출하지 않고, OpenAI 형식의 오류로 거절된다.
6. 응답에 `usage`가 있으면 토큰 수와 모델이 기록된다.
7. 응답에 `usage`가 없거나 JSON이 아니어도(오류 응답 등) 요청은 실패하지 않고 그대로 전달된다.

### gateway-home 반영

- [x] `scripts/gateway-home/gateway-home.sh`의 `repo_plugins`에 새 모듈을 추가함
- [x] `scripts/gateway-home/template/apis/`에 LLM API 예제(`llm-api.json`, 경로 `/llm`)를 추가함
- [x] `scripts/gateway-home/README.md`를 갱신함
- [x] 스모크 테스트 스크립트 `scripts/gateway-home/smoke.sh`를 추가함 (Phase 4, 6에서 매번 돌릴 curl 확인)

### 완료 기준

- [x] 위 테스트 7개가 통과함 (플러그인 모듈 테스트 57개 중 Gateway 테스트로 확인)
- [x] `curl http://localhost:8082/llm/v1/chat/completions -d '{"model": "...", "messages": [...]}'`로 Ollama의 응답을 받음
- [x] 로그에서 사용량 기록을 확인함
- [x] 허용 목록 밖의 경로가 거절되는 것을 확인함

### 결과 (2026-11-30)

단계별 기록은 [docs/plans/llm-gw](plans/llm-gw/README.md)에 있습니다. 플러그인 설정과 동작은 플러그인의 `README.adoc`에, gateway-home에서 쓰는 법은 `scripts/gateway-home/README.md`에 정리했습니다. 이번에 정한 규칙은 다음과 같습니다.

| 항목 | 정한 것 |
|---|---|
| 경로 | context path(`/llm`)를 뺀 경로에 query를 붙여 `baseUrl` 뒤에 이어 붙임. `baseUrl`에는 `/v1`을 넣지 않음 |
| 허용 목록 | `POST /v1/chat/completions`, `GET /v1/models`. 경로와 메서드가 정확히 같을 때만 허용(끝의 `/`, 대소문자 차이는 거절). 코드 상수 |
| 거절 응답 | `404`, OpenAI 형식 `{"error":{"message","type":"invalid_request_error","param":null,"code":"path_not_allowed"}}`, 진단 key `LLM_PATH_NOT_ALLOWED`. provider는 호출하지 않음 |
| 헤더 | provider로는 `Content-Type`, `Accept`만 보냄. 클라이언트 `Authorization`은 보내지 않고, `apiKey`가 있으면 `Authorization: Bearer <apiKey>`를 붙임 |
| 응답 | provider의 상태, `Content-Type`, body를 그대로 돌려줌. provider 연결 실패는 `502`(`LLM_PROVIDER_UNREACHABLE`) |
| 사용량 로그 | `llm.usage api=<API id> model=<model> prompt_tokens=<n> completion_tokens=<n> total_tokens=<n>`. JSON 응답에서만 읽고, 읽기 실패는 응답에 영향 없음. 모델 이름의 제어 문자는 `_`로 바꿈 |
| 미룬 것 | 진짜 스트리밍, provider 타임아웃, secret provider로 키 읽기, MDC로 요청 정보 남기기 (Phase 5 백로그) |

---

## Phase 3: 통합 LLM Gateway (reactor + entrypoint + endpoint)

Phase 2의 endpoint 플러그인에 **reactor와 entrypoint 플러그인을 더해**, `type: LLM_PROXY`인 API를 LLM Gateway 전용 경로로 처리합니다. Phase 2처럼 플러그인을 하나씩 붙이고, 붙일 때마다 자동 테스트와 curl로 검증합니다. 단계별 상세 계획은 [docs/plans/llm-gw-phase3](plans/llm-gw-phase3/README.md)에 있습니다.

### 왜 플러그인을 나누나

Phase 2에서는 endpoint 하나가 클라이언트 쪽 일(경로 허용 목록, OpenAI 형식 오류)과 provider 쪽 일(연결, 인증, 사용량)을 모두 맡습니다. provider가 늘어나면 클라이언트 쪽 일을 provider마다 반복하게 됩니다. 그래서 다음처럼 나눕니다.

| 플러그인 | `plugin.properties` | 맡는 일 |
|---|---|---|
| reactor `llm-proxy` | `type=reactor` | `ReactorFactory.canCreate()`로 **`type: LLM_PROXY`인 V4 API만** 맡음. 기존 V4 실행기의 단계 순서(보안, 플랜, flow, 정책, endpoint 호출)를 재사용하고, LLM 전용 처리(요청 한 건의 모델과 사용량을 한 곳에서 기록)를 덧붙임 |
| entrypoint `llm-proxy` | `type=entrypoint-connector`, HTTP listener | **클라이언트 쪽 OpenAI 계약.** 경로 허용 목록과 OpenAI 형식 오류(Phase 2에서 endpoint에 둔 것을 옮김), 요청 body의 `model`과 `stream`을 읽어 실행 컨텍스트 속성에 남김 |
| endpoint `llm-openai` | `type=endpoint-connector`, `LLM_PROXY` 전용 | **provider 쪽 연결.** 중계, 인증 주입, 응답의 모델과 `usage`를 속성으로 넘김(로그는 reactor가 씀) |

### 확인한 사실

- reactor 플러그인은 `ReactorFactory`(`support`, `canCreate`, `create`)를 구현하고, `ReactorFactoryManager.register()`로 등록됩니다. endpoint와 달리 **Spring 자식 컨텍스트**로 로드됩니다(`DefaultReactorPluginManager`). Phase 6의 Spring 결정에 영향을 줍니다.
- `DefaultApiReactorFactory`는 `AbstractApiReactorFactory`를 상속하고, `canCreate()`에서 `PROXY` 타입만 받습니다. LLM reactor는 이 구조를 재사용할 수 있는지부터 확인합니다.
- entrypoint 플러그인의 공개 예제는 `gravitee-apim-plugin-entrypoint-http-proxy`(main 코드 약 160줄)입니다. `matches(ctx)`, `handleRequest(ctx)`, `handleResponse(ctx)`를 구현합니다.
- tests-sdk는 `configureReactors(...)`로 테스트에서 reactor 플러그인을 등록할 수 있습니다(`GatewayRunner.registerReactors`).

### 사전 학습: reactor 체인 안쪽의 기능

reactor를 상속해 재사용하면 아래 기능이 `LLM_PROXY` API에도 그대로 따라옵니다. 지금 gateway-home에는 정책이 `policy-keyless` 하나뿐이고 resource 플러그인은 없습니다. 그래서 이 기능들은 아직 실제로 동작하는 것을 본 적이 없습니다. 진행 순서 1단계 전에 네 주제를 코드로 확인하고, 그 결과를 `docs/gateway-internals/` 05편 이후로 정리합니다. 정리한 내용은 아래 "먼저 쓸 테스트" 5번과 열린 질문(사용량 기록 위치, 계약을 entrypoint에 둘지 policy에 둘지)의 근거로 씁니다.

| 주제 | 확인할 것 | 시작점 (V4 reactive) | Phase 3와의 관계 |
|---|---|---|---|
| **Policy · Flow** | flow 선택(경로, 메서드, EL 조건, best-match), 정책 체인 생성과 캐시, 정책 플러그인 로딩, 조건부 정책 | `FlowChain`, `FlowChainFactory`, `FlowResolverFactory`, `HttpPolicyChainFactory`(v4), `AbstractPolicyManager`, `PolicyLoader`, `HttpPolicyFactory` | rate limit이나 토큰 quota 같은 LLM 기능을 정책으로 둘지, entrypoint나 reactor에 둘지 판단하는 근거 |
| **Plan · 보안 체인 · Subscription** | 플랜 순서, 토큰 추출, selection rule, 구독 검증, 401/503 분기, 호출자 속성(plan, application, subscription) | `HttpSecurityChain`(v4), `AbstractSecurityChain`, `AbstractSecurityPlan`, `HttpSecurityPlanFactory`, `SecurityPolicyFactory`, `SubscriptionCacheService`, `ApiKeyCacheService` | 사용량을 **소비자별로** 기록하고 제한하려면 호출자 식별이 먼저 있어야 함. 테스트 5번(Keyless, API Key) |
| **Resource** | resource 플러그인 로딩과 생명주기(reactor `doStart`의 첫 단계), 정책이 이름으로 resource를 가져오는 방법 | `gravitee-apim-gateway-resource`, `ResourceManager` | 응답 캐시, 외부 인증 서버를 붙일 때 필요 |
| **EL · Secret** | `TemplateEngine`과 `TemplateVariableProvider`, 배포 시점 평가(`evalNow`)와 요청 시점 평가의 차이, secret 참조 | `ctx.getTemplateEngine()`, `*ConfigurationEvaluator`, `ContentTemplateVariableProvider`, gravitee-node secrets | `LLM_PROXY`에서 빠지는 `{#request.content}` 처리(위험 요소), provider 키를 평문 설정에서 빼기(Phase 5) |

먼저 확인한 사실은 다음과 같습니다(2026-12-03, 코드로 확인).
- **flow는 REQUEST 단계에서 고른 것을 RESPONSE 단계에서 다시 씁니다.** `FlowChain`이 고른 flow를 `flow.<chainId>` 내부 속성에 저장해 둡니다. 그래서 응답 단계에서는 조건을 다시 평가하지 않습니다.
- **정책 체인은 flow와 단계(phase)마다 한 번 만들어 캐시합니다.** 캐시는 최대 15개이고, 1시간 동안 쓰지 않으면 비웁니다. 정책 인스턴스는 요청마다 새로 만들지 않습니다.
- **API가 쓰는 정책의 플러그인이 없으면 배포가 실패합니다.**
  1. `PolicyLoader.load`가 `IllegalStateException`을 던집니다.
  2. reactor가 시작에 실패합니다.
  3. 경로가 등록되지 않아 요청은 **404**를 받습니다.
  - 정책 단계를 건너뛰고 통과시키는 방식(fail-open)이 아닙니다.
- **플랜의 보안 타입도 정책입니다.** v4 `Api.policies()`가 플랜의 `security.type`(예: `key-less`)을 정책 의존성으로 추가합니다. 그래서 keyless 플랜만 써도 `policy-keyless` zip이 반드시 필요합니다.
- **보안 체인은 플랜을 순서대로 하나씩 시도합니다.**
  1. 플랜을 보안 정책의 `order()`로 정렬합니다.
  2. 각 플랜은 토큰 추출 → selection rule(EL) → 구독 검증을 거칩니다. 처음 통과한 플랜을 실행합니다.
  3. 통과한 플랜이 없으면 **401** `GATEWAY_PLAN_UNRESOLVABLE`입니다.
  4. 플랜 판별 중 예외가 나면 **503** `GATEWAY_PLAN_RESOLUTION_FAILURE`입니다.
  - 통과한 플랜은 `ATTR_PLAN`, `ATTR_APPLICATION`, `ATTR_SUBSCRIPTION_ID`를 남깁니다. plan flow와 사용량 기록은 이 값을 씁니다.
- **구독과 API 키는 메모리 캐시에서 찾습니다.** `SubscriptionCacheService`와 `ApiKeyCacheService`가 이 캐시입니다. 캐시는 sync의 `SubscriptionDeployer`와 `ApiKeyDeployer`가 채웁니다. local sync에서는 `apis/*.json`의 `subscriptions`와 `apiKeys`가 출처입니다. 요청을 처리하는 동안 DB를 조회하지 않습니다.

완료 기준
- [x] 네 주제를 `docs/gateway-internals/` 05편 이후로 정리함(코드 근거 포함): [05 Policy·Flow](gateway-internals/05-policy-flow.md), [06 Plan·보안](gateway-internals/06-plan-security.md), [07 Resource](gateway-internals/07-resource.md), [08 EL·Secret](gateway-internals/08-el-secret.md)
- [x] gateway-home에서 API Key 플랜과 정책 하나(Maven Central zip)를 붙여 실제 동작을 확인함. `/echo` 대신 `LLM_PROXY` API(`/llm-key`)로 확인해 "먼저 쓸 테스트" 5번도 함께 봄(2026-12-04)
- [x] 열린 질문 중 "사용량 기록 위치"와 "계약 위치"에 대한 의견을 적음(아래)

사전 학습에서 새로 알게 된 것(2026-12-04)
- **EL 조건 오류는 fail-open입니다.** flow 조건이 오류를 내면 그 flow를, step 조건이 오류를 내면 그 정책을 건너뛰고 계속합니다. 보안 정책에 조건을 붙이면 조건식 오류가 우회가 됩니다(05편).
- **`LLM_PROXY` API에서는 `{#request.content}`, `{#request.jsonContent}`가 없습니다.** `DefaultApiReactorFactory`가 `type == PROXY`일 때만 body 변수 제공자를 넣고, 그 메서드는 `private`입니다. body 값은 entrypoint가 남긴 `llm.model`, `llm.stream` 속성으로 씁니다(08편).
- **정책 zip의 API 타입 선언(`llm_proxy=REQUEST,RESPONSE` 등)은 Gateway가 보지 않습니다.** `llm_proxy`를 선언하지 않은 `api-key` 정책도 `LLM_PROXY` API에서 동작했습니다(05편).
- **API Key 플랜이 `LLM_PROXY` API에서 동작합니다.** 키 없음과 틀린 키는 401, 올바른 키는 200이고 `plan`, `application`, `user-id` 속성이 응답 flow까지 남습니다. 보안 체인이 entrypoint보다 먼저라서, 허용 목록 밖 경로도 키가 없으면 404가 아니라 401입니다(06편).
- **upstream에도 사용량 정책이 있습니다.** 로컬 Maven 저장소의 `gravitee-policy-ai-prompt-token-tracking` 2.0.0은 RESPONSE 단계에서 응답 body를 읽어 `long_llm-proxy_tokens-sent`, `long_llm-proxy_tokens-received`, `keyword_llm-proxy_model` 등을 analytics metrics에 넣습니다(zip을 javap로 확인).

열린 질문에 대한 의견
- **사용량 기록 위치**: endpoint가 응답에서 읽은 토큰 수와 모델을 속성으로 넘기고, **reactor가 요청이 끝날 때 한 줄로 기록**하는 쪽을 권합니다.
  - 정책으로 두면 API 정의에서 빠뜨릴 수 있고, 요청이 중단되면 응답 단계 정책이 건너뛰어집니다(06편 7절의 404에 API flow 헤더가 없었던 것과 같음). 실패한 요청도 기록하려면 reactor가 맞습니다.
  - 응답 body의 형식은 provider마다 다르므로 읽는 일은 endpoint에 둡니다.
  - 기록에 넣을 값: API, `plan`, `application`, `user-id`(보안 체인), `llm.model`(요청), 응답의 모델과 토큰 수(endpoint), 상태 코드.
  - upstream 정책처럼 analytics metrics에 넣는 것은 리포터를 붙일 때(Phase 5) 정합니다.
- **클라이언트 계약 위치**: **entrypoint 유지**. 정책은 빠뜨리거나 조건을 붙일 수 있고 조건 오류는 fail-open이지만, entrypoint는 `LLM_PROXY` API에서 늘 실행됩니다. 보안 체인 다음에 실행되므로 인증 전의 요청에 경로 정보를 흘리지도 않습니다.

### 진행 순서

| 순서 | 붙이는 것 | 검증 포인트 |
|---|---|---|
| 1 | reactor `llm-proxy` 뼈대 | `type: LLM_PROXY` API가 배포되고, `http-proxy` entrypoint + `llm-openai` endpoint 조합으로 Phase 2 테스트가 그대로 통과함. `PROXY` 타입 API(`/echo`)는 기존 실행기가 계속 맡음 |
| 2 | entrypoint `llm-proxy` 뼈대 | entrypoint를 `llm-proxy`로 바꿔도 Phase 2 테스트가 통과함 |
| 3 | 클라이언트 계약을 entrypoint로 옮김 | 허용 목록 밖 경로가 entrypoint에서 거절되고 endpoint는 호출되지 않음. endpoint의 허용 목록 코드는 지움(두 곳에 두지 않음) |
| 4 | 요청 정보 전달 | entrypoint가 읽은 `model`, `stream`을 endpoint와 reactor가 컨텍스트 속성으로 읽을 수 있음 |
| 5 | reactor의 LLM 전용 처리 | 요청 한 건의 API, 모델, 토큰 수가 한 줄로 기록됨. 실패한 요청도 응답은 그대로 감 |
| 6 | gateway-home 반영 | 템플릿 `llm-api.json`을 `LLM_PROXY` 타입과 `llm-proxy` entrypoint로 바꾸고, 세 zip을 `repo_plugins`에 넣음. `/llm`, `/echo` curl 스모크 통과. 스모크가 사용량 줄의 내용(성공과 거절)까지 확인함 |

### 먼저 쓸 테스트

1. `type: LLM_PROXY` API는 LLM reactor가 맡고, `type: PROXY` API는 기존 실행기가 맡는다.
2. Phase 2 테스트 7개가 `LLM_PROXY` + `llm-proxy` entrypoint 구성에서도 통과한다.
3. 허용 목록 밖 경로는 entrypoint에서 OpenAI 형식 오류로 거절되고, provider는 호출되지 않는다.
4. 요청 body의 `model`이 실행 컨텍스트 속성으로 남는다. body가 JSON이 아니면 요청은 거절되지 않고 속성만 비어 있다.
5. 플랜(Keyless, API Key)과 flow 정책이 `LLM_PROXY` API에서도 동작한다.

### 완료 기준

- [x] 위 테스트와 Phase 2 테스트가 모두 통과함. 5번(플랜과 정책)은 자동 테스트가 없고 gateway-home에서 손으로 확인함(2026-12-07)
- [x] gateway-home에서 `LLM_PROXY` 타입 `/llm` API로 Ollama 응답을 받음(2026-12-07)
- [x] `/echo`(일반 `PROXY` API)가 그대로 동작함(2026-12-07)
- [x] 세 플러그인의 역할 경계를 `docs/plans/`의 Phase 3 문서에 정리함([6단계](plans/llm-gw-phase3/06-wrap-up.md))

### 열린 질문

- reactor를 `DefaultApiReactorFactory` 상속으로 만들 수 있는지, 아니면 `AbstractApiReactorFactory`부터 구성해야 하는지. 생성자 의존성(`EntrypointConnectorPluginManager`, `EndpointConnectorPluginManager` 등 10여 개)을 Spring 자식 컨텍스트에서 받아야 합니다.
- `LLM_PROXY` 타입에서 API 정의 검증(listener, entrypoint 타입 조합)이 어떻게 되는지. local sync가 받아들이는 것은 확인했지만 실행기 쪽 검증은 확인하지 않았습니다.
- 사용량 기록을 endpoint(Phase 2 위치)에 둘지 reactor로 옮길지. 응답 body를 읽는 쪽은 endpoint라서, endpoint가 속성으로 넘기고 reactor가 기록하는 방식이 후보입니다.
- 스트리밍(Phase 5)을 다룰 때 entrypoint가 SSE 응답을 어떻게 내보낼지. 이 Phase에서는 정하지 않고, 구조가 막지 않는지만 확인합니다.

---

## Phase 3.5: 독립 LLM 리액터와 LLM 기능

Phase 3의 LLM 리액터는 `DefaultApiReactor`에 사용량 기록 단계 하나를 끼운 것입니다. 이 Phase에서는 LLM 전용 리액터 클래스(`LlmApiReactor`)를 따로 두고, 요청의 앞과 뒤를 함께 봐야 해서 리액터가 맡아야 하는 기능을 붙입니다. 단계별 계획은 [docs/plans/llm-gw-phase3.5](plans/llm-gw-phase3.5/README.md)에 있습니다.

| 단계 | 내용 |
|---|---|
| 1 | 독립 리액터 `LlmApiReactor`. 기능은 더하지 않고, Phase 3 Gateway 테스트가 고치지 않은 채 통과해야 함 |
| 2 | 진짜 스트리밍(SSE)과 스트림 응답의 토큰 집계 |
| 3 | 모델 기반 라우팅과 장애 시 다른 provider로 넘기기 |
| 4 | 소비자별 토큰 한도 |
| 5 | gateway-home 반영과 문서 정리 |

상태: **완료 (2026-12-08).** 다섯 단계 모두 자동 테스트(리액터 모듈 72개, endpoint 55개, entrypoint 36개)와 gateway-home 스모크 14개로 확인했습니다. 단계마다 결정, 결과, 확인하지 않은 것은 단계 문서에 있습니다.

### 확정한 결정

| 항목 | 결정 |
|---|---|
| 재사용 범위 | 인증, 플랜, 정책 흐름(조직 flow, 보안 체인, 플랜 flow, API flow)을 독립 리액터 안에서 그대로 씀(2026-12-07) |
| 플러그인 경계 | entrypoint(클라이언트 계약)와 endpoint(provider 연결)는 계속 씀. 리액터는 둘을 조율함 |
| 토큰 한도 저장 | 단일 노드 메모리. 저장소 인터페이스는 두지 않음(구현이 하나뿐). Redis를 붙일 때 그 자리에서 뽑음(4단계에서 바꿈) |

### 단계에서 정한 것

- `AbstractApiReactor` 상속: 코어의 생성자와 추상 메서드 셋을 `protected`로 바꾸고 `LlmApiReactor`가 상속함(1단계)
- 라우팅 표: endpoint 그룹의 `sharedConfiguration.models`. 표에 없는 모델은 404. 모든 후보가 실패하면 502가 아니라 마지막 응답을 그대로 전달(3단계)
- 토큰 한도 설정: `llm-proxy` entrypoint 설정의 `tokenLimits`. 플랜별 한도, 애플리케이션별로 셈(4단계)

### 남은 것

- provider 타임아웃(연결, 첫 바이트). 3단계에서 미룸. 응답하지 않고 매달린 provider는 넘기지 못함
- 토큰 한도의 노드 사이 공유, `x-ratelimit-*` 응답 헤더
- 사용량 줄에 답한 provider 남기기
- `final-arch.md`의 "LLM 리액터가 흐름을 물려받음" 설명

---

## Phase 4: 덜 중요한 기능 걷어내기

새 Gateway로 가져갈 범위를 줄이는 단계입니다. 여기서 지운 것은 2단계에서 옮길 필요가 없습니다. 모듈별 분류는 `MODULES.md` 5절을 참고하세요.

규칙은 다음과 같습니다.
- 한 번에 하나씩 지웁니다.
- 지울 때마다 `mvn clean install`(테스트 포함), `gravitee-apim-gateway-integration-tests`, Phase 2와 Phase 3 테스트, 그리고 `/echo`와 `/llm`에 대한 curl 스모크 테스트를 돌립니다.
- 모두 통과하면 커밋을 하나 만듭니다.
- 이 단계에서는 패키지명을 바꾸지 않습니다. 패키지명은 2단계에서 다룹니다.

| 순서 | 후보 | 규모 (main Java 줄 수) | 위험도 | 비고 |
|---|---|---|---|---|
| 1 | TCP 지원 (`gateway-tcp`, tcp-proxy entrypoint/endpoint) | 약 240 + 플러그인 | 낮음 | LLM은 HTTP만 씀 |
| 2 | 보안 oauth2와 jwt | 약 400 | 낮음 | keyless와 apikey만 남김 |
| 3 | shared-policy-group, guardian, cluster handler, dictionary | 약 4,100 | 중간 | Phase 1에서 역할을 확인한 뒤 결정 |
| 4 | V2(legacy) 실행 엔진 | 비반응형 패키지 약 53,000 (V4와 공용 코드 포함) | 높음 | 효과가 가장 크지만 공용 코드와 섞여 있음. 테스트를 안전망으로 두고 단계적으로 진행. 2단계로 미뤄도 됨 |
| 5 | 파일 기반 API 로더 단순화 | — | 중간 | `apiEvent` 이중 감싸기 대신 V4 정의 JSON을 바로 읽는 로더를 만듦. `repository-api`(약 29,000줄) 의존을 줄이는 출발점. local sync가 테스트용 모드라서 운영 수준이 필요하면 사실상 필수 |

---

## Phase 5: LLM 기능 확장 (백로그)

Phase 2 이후 필요에 따라 진행합니다. 1단계와 2단계 어느 쪽에서 해도 됩니다.

- 스트리밍(SSE) 중계 (Phase 3.5로 앞당김)
- 형식 변환이 필요한 provider (Anthropic 등)
- 여러 provider와 모델 라우팅 (Phase 3.5로 앞당김)
- 토큰 사용량 기반 제한 ((d)의 기록이 기반이 됨) (Phase 3.5로 앞당김. 노드 사이 공유는 남음)
- provider 오류 정규화 ((e))
- 관리용 API, DB
- provider 타임아웃, 재시도, 장애 시 다른 provider로 넘기기 (Phase 2에서 미룸) (넘기기는 Phase 3.5에서 함. 타임아웃과 같은 provider 재시도는 남음)
- provider 키를 secret provider나 환경 변수에서 읽기 (Phase 2에서 미룸)
- 사용량을 metrics 필드나 리포터로 내보내기, MDC로 요청 id 같은 요청 정보를 로그에 남기기 (Phase 2에서 미룸)

---

# 2단계: 새 Gateway

## Phase 6: gravitee-node 흡수와 축소

### 왜 gravitee-node부터인가

gravitee-node는 Gravitee 제품들이 공통으로 쓰는 서버 런타임 프레임워크입니다(18개 모듈, 약 35,500줄). Gateway의 기동, 설정, Vert.x 생성, 플러그인 로딩, 클러스터와 캐시가 모두 여기에 있습니다. 지금은 외부 라이브러리라서 세 가지 문제가 있습니다.
- 빌드하려면 직접 빌드해서 `~/.m2`에 넣어야 합니다.
- 기동 흐름을 따라가다 보면 코드가 저장소 밖으로 끊깁니다.
- 기동에 필요한 부품(cluster, cache)이 플러그인 zip으로 나뉘어 있습니다.

Gateway에서 `io.gravitee.node.*`를 import하는 `src/main` 파일은 135개입니다. 많이 쓰는 영역은 다음과 같습니다(import 수 기준).
- `api.*` 일반 인터페이스
- `api.license` 66회
- `api.opentelemetry` 55회
- `api.configuration` 54회
- `vertx.client`/`vertx.server` 73회

### 시작 시점

Phase 3이 끝난 뒤 시작합니다. 그때쯤이면 요청 경로와 기동 경로를 이해한 상태이고, Phase 2와 Phase 3 테스트, integration-tests가 안전망으로 있습니다.

### 원칙

- **호환 기간에는 안쪽 구현만 줄이고, 패키지와 인터페이스는 그대로 둡니다.** 외부 정책 zip은 이런 API를 보통 `provided`로 선언하므로, Gateway classpath에 같은 이름의 클래스가 있기만 하면 동작합니다.
- **Gateway 코드와 node 구현 사이에 경계를 둡니다.** Gateway가 `SpringBasedContainer` 같은 구현 클래스를 직접 참조하지 않게 정리합니다. 그래야 Spring 결정을 내릴 때 영향 범위가 `container` 하나로 좁아집니다.

### 모듈별 처리

| 등급 | node 모듈 | 처리 |
|---|---|---|
| 핵심 | `container`(기동과 라이프사이클), `vertx`(서버와 클라이언트 생성), `plugins`, `api`(configuration, server), `certificates`(TLS), `logging` | 가져와서 다듬음 |
| 단순화 | `cache`, `cluster` | 단일 노드 구현만 런타임에 내장. 인터페이스(`ClusterManager`, `CacheManager`)는 호환을 위해 남김 |
| 선택 | `opentelemetry`(약 5,100줄), `monitoring`/`management`(약 5,600줄), `secrets` | 처음엔 빼거나 간단한 health/metrics endpoint로 대체 |
| 제거 | `license`, `kubernetes`, `notifier`, `jetty`, `reporter` | 불필요 |

참고로 `cluster`의 실체는 다음과 같습니다.
- `ClusterManager`가 제공하는 것: 멤버십, primary 노드 판별, 노드 간 Topic과 Queue
- 구현: `standalone`(자기 자신 하나가 항상 primary, Topic과 Queue는 Vert.x 로컬 event bus)과 `hazelcast` 두 가지
- APIM Gateway에서의 사용처: services-sync의 distributed sync에서 `isPrimaryNode()`로만 씁니다. 현재 구성에서는 사실상 기동할 때 존재 확인에만 쓰입니다.
- 주의: `gravitee-apim-gateway-handlers-cluster`의 `ClusterManager`는 Kafka 클러스터 정의를 다루는 별개의 클래스입니다.

### 단계

**A. 흡수**
- [ ] 새 저장소를 만들고, 1단계 결과물(Gateway 모듈, `llm-proxy` reactor와 entrypoint, `llm-openai` endpoint 플러그인, gateway-home 스크립트, 테스트)을 옮김
- [ ] gravitee-node의 핵심 모듈과 단순화 대상 모듈을 **패키지명 그대로** 내부 모듈로 가져옴
- [ ] `cluster`와 `cache`의 standalone 구현을 내장하고, cluster 플러그인 탐색과 `NoClusterManagerException`을 제거함
- [ ] gateway-home에서 node cluster/cache 플러그인 zip을 뺌
- [ ] 빌드에 `~/.m2`의 gravitee-node가 더 이상 필요 없음을 확인함

**B. 축소 (호환 유지)**
- [ ] `LicenseManager`를 "항상 허용" 구현으로 바꿈 → Gateway 곳곳의 엔터프라이즈 기능 검사를 제거함. 인터페이스는 C까지 남김
- [ ] `kubernetes`, `notifier`, `jetty`, `reporter`(node 수준)를 삭제함
- [ ] `management`와 `monitoring`을 간단한 health/metrics endpoint 하나로 교체함
- [ ] `opentelemetry`를 빼거나 선택 기능으로 분리함
- [ ] cluster의 hazelcast 구현, services-sync의 distributed sync를 삭제함
- [ ] Gateway 코드가 node 구현 클래스(특히 Spring 컨테이너)를 직접 참조하지 않게 경계를 정리함

**C. 호환 끊기 (자체 플러그인 API가 안정된 뒤)**
- [ ] 패키지명을 새 Gateway 이름으로 바꿈
- [ ] `api` 인터페이스 중 쓰지 않는 것과 license 인터페이스를 삭제함
- [ ] Spring을 유지할지 결정함 (유지 / 제거하고 직접 연결)
- [ ] 계속 필요한 외부 정책을 직접 포팅함

### 함께 다룰 외부 라이브러리

플러그인 호환의 실질적인 경계는 node보다 **`gravitee-gateway-api`**(정책과 커넥터가 구현하는 인터페이스)입니다. 아래 라이브러리도 같은 A → B → C 순서로 흡수 여부를 정합니다.

| 라이브러리 | 역할 |
|---|---|
| `gravitee-gateway-api` | 플러그인 공개 API (`EndpointConnector`, `Policy`, `HttpExecutionContext` 등) |
| `gravitee-plugin` | 플러그인 zip 탐색, classloader, 자식 컨텍스트 |
| `gravitee-common`, `gravitee-expression-language` | 공통 유틸, EL |

### 완료 기준

- [ ] 빌드가 공개 Maven Central만으로 됨 (직접 빌드해서 `~/.m2`에 넣는 Gravitee 라이브러리가 없음)
- [ ] 외부 cluster/cache 플러그인 zip 없이 기동함
- [ ] Phase 2와 Phase 3 테스트, integration-tests, `/echo`와 `/llm` 스모크 테스트가 통과함
- [ ] 호환 기간에는 Maven Central의 기존 정책 zip(예: `policy-keyless`)이 그대로 동작함

---

## 위험 요소

| 위험 | 내용 | 대응 |
|---|---|---|
| 플러그인 API가 alpha 버전 | `gravitee-gateway-api 7.2.0-alpha.3`에 의존. 1단계에서 upstream을 따라가면 interface가 바뀔 수 있음 | 2단계에서 흡수하면 버전이 고정됨 |
| local sync는 테스트용 모드 | 코드 주석에 "INTERNAL USE ONLY ... not production ready" | Phase 4의 5번 (파일 기반 로더) |
| upstream 버전 상승 (1단계) | 루트 pom의 Gravitee 라이브러리 버전이 바뀌면 `~/.m2`에 그 버전을 다시 빌드해 넣어야 함 (`fresh-clone-build-prompt.md`) | 1단계에서는 upstream을 꼭 필요할 때만 merge |
| V2 제거와 upstream merge | V2를 깊게 지울수록 merge 충돌이 늘어남 | 1단계에서 부담되면 2단계로 미룸 (upstream 추적을 끊은 뒤에는 이 비용이 없음) |
| upstream 추적 중단 후 보안 패치 | Vert.x, Netty, Jackson 같은 서드파티 의존성과 흡수한 Gravitee 코드의 수정을 직접 챙겨야 함 | 새 저장소에 처음부터 의존성 자동 업데이트 도구(Renovate 등)를 붙임 |
| 플러그인 바이너리 호환 | 호환 기간에 흡수한 API의 시그니처를 실수로 바꾸면 기존 정책 zip이 런타임에 깨짐 (`NoSuchMethodError` 등) | Maven Central 정책 zip을 실제로 로드하는 스모크 테스트를 유지 |

## 진행 기록

| 날짜 | 내용 |
|---|---|
| 2026-11-24 | 저장소를 Gateway와 그 의존 모듈만 남기고 정리 (`0f6e379c754`) |
| 2026-11-24 | gateway-home 스크립트 추가 (`2b5d6161444`) |
| 2026-11-24 | 계획 수립: MVP 기능 (a)(b)(d), 대상은 로컬 Ollama (`43c8fa39031`) |
| 2026-11-24 | 모듈 구성 문서 `MODULES.md` 추가 (`b844903ddcf`) |
| 2026-11-24 | 최종 목표(새 Gateway)를 기준으로 계획 재구성. 2단계 결정(upstream 중단, 플러그인 호환 유지 후 단절, 단일 노드, Spring은 추후 결정)과 Phase 5 추가 (지금의 Phase 6) |
| 2026-11-30 | Phase 2 완료 ([docs/plans/llm-gw](plans/llm-gw/README.md)). `llm-openai` endpoint 플러그인(중계, 인증 주입, 경로 허용 목록, 사용량 로그)과 스모크 스크립트. 새 Phase 3(reactor + entrypoint + endpoint 통합 LLM Gateway) 추가, 기존 Phase 3~5를 Phase 4~6으로 미룸 |
| 2026-12-07 | Phase 3.5 계획 ([docs/plans/llm-gw-phase3.5](plans/llm-gw-phase3.5/README.md)). 독립 LLM 리액터와 스트리밍, 모델 라우팅과 넘기기, 토큰 한도를 Phase 5에서 앞당김 |
| 2026-12-08 | Phase 3.5 완료. `LlmApiReactor`, SSE 스트리밍과 스트림 사용량, 모델 라우팅과 넘기기, 소비자별 토큰 한도, gateway-home 스모크 14개 |
