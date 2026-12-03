# 다음 단계: LLM 전용 reactor · entrypoint 플러그인

> **제안**: 지금 endpoint 플러그인 하나(`llm-openai`)가 맡고 있는 LLM Gateway 기능을 **reactor · entrypoint · endpoint 세 플러그인**으로 나눈다. 이번 범위는 **뼈대 두 개가 실제로 로드되고 요청을 처리하는 것**까지다.

## 1. 왜 바꾸나 (문제)

지금은 endpoint 하나가 성격이 다른 두 가지 일을 함께 한다.

| 하는 일 | 성격 | 지금 위치 |
|---|---|---|
| 경로 허용 목록, OpenAI 형식 오류 | **클라이언트 쪽 계약** (모든 provider 공통) | endpoint `llm-openai` |
| 연결, 인증 주입, `usage` 읽기 | **provider 쪽 연결** (provider마다 다름) | endpoint `llm-openai` |

provider(Anthropic, Azure 등)를 늘리면 클라이언트 쪽 계약을 endpoint마다 다시 구현해야 한다. 또 `type: PROXY` API에 얹혀 있기 때문에, Gateway 입장에서는 LLM API와 일반 API를 구분할 방법이 없다.

## 2. As-Is → To-Be

```mermaid
flowchart LR
    subgraph AsIs["As-Is"]
        direction LR
        A1["API type: PROXY"] --> A2["DefaultApiReactor<br/>(일반 V4)"] --> A3["entrypoint<br/>http-proxy"] --> A4["endpoint llm-openai<br/>계약 + 연결 + 사용량"]
    end
    subgraph ToBe["To-Be"]
        direction LR
        B1["API type: LLM_PROXY"] --> B2["reactor llm-proxy<br/>LLM API 전용 실행기"] --> B3["entrypoint llm-proxy<br/>클라이언트 계약"] --> B4["endpoint llm-openai<br/>provider 연결"]
    end
```

| 플러그인 | 책임 | 바뀌는 이유가 되는 것 |
|---|---|---|
| reactor `llm-proxy` | `LLM_PROXY` API만 맡아 실행. 요청 단위 기록 | Gateway 실행 방식 |
| entrypoint `llm-proxy` | OpenAI 호환 계약: 허용 경로, 오류 형식, `model`/`stream` 읽기 | 클라이언트 API 규격 |
| endpoint `llm-openai` | provider 연결, 인증, 응답 `usage` | provider |

책임마다 "바뀌는 이유"가 하나씩이 되도록 나눴다(단일 책임).

## 3. 1~3편과의 연결: 각 플러그인이 어디에 꽂히나

| 편 | reactor `llm-proxy` | entrypoint `llm-proxy` |
|---|---|---|
| 1. 부트스트랩 | `type=reactor` → **Spring 자식 컨텍스트**로 로드 (endpoint는 리플렉션). 생성자 의존성을 부모 컨텍스트에서 주입받음 | `type=entrypoint-connector` → endpoint와 같은 방식 (리플렉션, factory 표) |
| 2. config 배포 | `ReactorFactory.canCreate(api)`가 `LLM_PROXY`일 때 true → 이 factory가 reactor 생성 | reactor가 시작될 때 listener의 entrypoint `type`으로 connector 생성 |
| 3. 요청 처리 | 체인 전체를 소유 (기존 V4 체인 재사용) | 체인의 `handleRequest` / `handleResponse` 칸 |

**세 편에서 본 확장 지점 세 곳에 하나씩 꽂는 구조**다. 새 메커니즘을 만들지 않는다.

## 4. 설계 결정과 근거

| 결정 | 선택 | 검토한 대안 | 근거 |
|---|---|---|---|
| API 구분 | 기존 `ApiType.LLM_PROXY` 사용 | 새 타입 추가, `PROXY` + 속성 | 정의 모델과 local sync `ApiMapper`가 이미 이 타입을 v4 `Api`로 받음 |
| reactor 구현 | `DefaultApiReactorFactory` **상속**, `canCreate`만 변경 | `AbstractApiReactorFactory`부터 직접 구성 | 공식 message reactor 플러그인이 같은 방식(호환용 생성자가 코드에 남아 있음). 보안·플랜·flow·정책 체인을 그대로 재사용 |
| 계약 위치 | entrypoint | policy 플러그인 | policy는 운영자가 flow에 붙였다 뗐다 하는 선택 기능이라, 반드시 지켜야 할 계약을 두기에 맞지 않음 |
| 진행 순서 | reactor → entrypoint, 한 번에 하나씩 교체 | 동시에 교체 | entrypoint resolver가 API 타입을 거르지 않음 → `LLM_PROXY` + `http-proxy`로 reactor만 먼저 검증 가능 |

## 5. 실행 계획

| 단계 | 산출물 | 완료 기준 (먼저 쓰는 테스트) |
|---|---|---|
| 1 | reactor `llm-proxy` 모듈 | `LLM_PROXY` + `http-proxy` + `llm-openai` API로 chat 200 (reactor 없으면 404). `PROXY` API는 맡지 않음 |
| 2 | entrypoint `llm-proxy` 모듈 (뼈대) | entrypoint를 `llm-proxy`로 바꿔도 Phase 2 시나리오 통과 |
| 3 | gateway-home 반영 | 세 zip 배치, `llm-api.json` 변경, `smoke.sh`로 `/llm`, `/echo` 확인 |

각 단계는 테스트 먼저(RED → GREEN), 단계마다 커밋하고 `docs/plans/`에 결과와 시행착오를 기록한다(Phase 2와 같은 방식).

**이번 범위 밖** (다음 단계)
- 허용 목록·OpenAI 오류를 endpoint에서 entrypoint로 **옮기기**
- `model`, `stream`을 컨텍스트 속성으로 전달
- reactor에서 요청 단위 사용량 기록
- 스트리밍(SSE)

## 6. 위험과 대응

| 위험 | 영향 | 대응 |
|---|---|---|
| Spring 자식 컨텍스트가 생성자 의존성 20여 개를 모두 주입하지 못함 | 1단계 지연 | 1단계 첫 테스트로 바로 드러남. 막히면 필요한 빈만 받는 생성자로 축소 검토 |
| `LLM_PROXY`에서 `PROXY` 전용 처리가 빠짐 (예: EL `{#request.content}` 미지원) | 일부 정책 동작 차이 | 지금 쓰는 정책엔 영향 없음. 목록으로 기록해 두고 필요할 때 override |
| 계약 코드가 한동안 endpoint에 남음 | 책임 분리가 덜 된 상태 | 범위를 명시해 다음 단계에서 옮김. 두 곳에 중복으로 두지 않음 |

## 7. 팀에 묻고 싶은 것

1. 클라이언트 계약을 **entrypoint**에 두는 결정에 이견이 있는지 (대안: policy, reactor).
2. provider를 늘릴 때 **endpoint를 provider마다 하나씩** 만들지, 하나의 endpoint가 provider를 설정으로 고를지.
3. 요청 단위 기록(사용량)을 reactor에 둘지, 기존 reporter·analytics 경로를 쓸지.

---

근거: `ApiType`(definition), local `ApiMapper`, `DefaultApiReactorFactory`(`canCreate`, 호환용 생성자, `ctxTemplateVariableProviders`), `DefaultReactorPluginManager`, `DefaultEntrypointConnectorResolver`, `HttpProxyEntrypointConnector`, tests-sdk `GatewayRunner.registerReactors`.
