# 저장소 지도: 아키텍처의 각 부품은 어디에 있나

> **한 줄 요약**: 이 저장소(`chore/gateway-only` 브랜치)는 Gateway만 남긴 저장소입니다. 코드는 **실행 진입, 런타임, 플러그인 로더, 플러그인, API 정의**의 다섯 덩어리로 나뉩니다. LLM Gateway의 코드는 모두 `gravitee-apim-plugin/` 아래 플러그인 모듈 세 개에 있습니다.

- 작성일: 2026-12-07
- 읽는 사람: 이 저장소에서 코드를 처음 찾아보는 개발자
- 묶는 기준: 폴더 이름이 아니라 [v3 소개](v3-introduction.md)의 **아키텍처 역할**(런타임, 플러그인, 리액터)로 묶었습니다. 모듈 하나하나의 설명은 [MODULES.md](../../MODULES.md)에 있습니다.
- 경로는 모두 저장소 루트 기준입니다. 아래 표의 링크를 누르면 해당 폴더로 갑니다.

## 1. 지도

```mermaid
flowchart TB
    subgraph Boot["실행 진입 · gravitee-apim-gateway-standalone"]
        B["bootstrap<br/>main()"] --> C["container<br/>Spring + Vert.x 서버 조립"]
    end

    subgraph Def["API 정의"]
        Files[("gateway-home/apis/*.json")]
        Sync["services-sync (local)<br/>apis/ 폴더 감시 · 배포"]
        Model["definition-model / jackson<br/>API 정의 모델"]
        Files --> Sync
        Sync --> Model
    end

    subgraph Runtime["런타임 · gravitee-apim-gateway"]
        Disp["reactor<br/>경로로 API 찾기 · 리액터 선택"]
        Handlers["handlers-api<br/>기본 리액터 DefaultApiReactor,<br/>TcpApiReactor"]
        Core["core<br/>실행 컨텍스트 · processor · endpoint 호출"]
        Pol["flow · policy · security-*<br/>플로우 · 정책 · 플랜 인증"]
        Net["http · tcp<br/>Vert.x 요청·응답 어댑터"]
        Ops["reporting · opentelemetry<br/>지표 · 로그 · 트레이싱"]
        Handlers --> Pol
        Handlers --> Core
        Net --> Disp
        Handlers --> Ops
    end

    subgraph Loaders["플러그인 로더 · gravitee-apim-plugin/*-handler"]
        LR["reactor-handler"]
        LE["entrypoint-handler"]
        LN["endpoint-handler"]
    end

    subgraph Plugins["플러그인 · gravitee-apim-plugin"]
        direction LR
        subgraph LLM["LLM Gateway"]
            PR["reactor-llm-proxy"]
            PE["entrypoint-llm-proxy"]
            PN["endpoint-llm-openai"]
        end
        subgraph Base["일반 HTTP · TCP"]
            HE["entrypoint-http-proxy"]
            HN["endpoint-http-proxy"]
            TE["entrypoint-tcp-proxy"]
            TN["endpoint-tcp-proxy"]
        end
    end

    C --> Net
    Sync -->|배포| Disp
    Disp -->|"PROXY API를 맡김"| Handlers
    Disp -->|"LLM_PROXY API를 맡김"| PR
    Handlers -->|entrypoint 부름| PE
    Handlers --> HE
    Handlers --> TE
    Core -->|endpoint 호출| PN
    Core --> HN
    Core --> TN
    LR ==>|로드| PR
    LE ==>|로드| PE
    LE ==> HE
    LE ==> TE
    LN ==>|로드| PN
    LN ==> HN
    LN ==> TN
    PR -. 상속 .-> Handlers
```

- 화살표는 세 종류입니다.
  - 가는 실선: 요청을 넘기거나 부른다
  - 굵은 실선: 플러그인 zip을 로드한다
  - 점선: 클래스를 상속한다
- 라우팅(`reactor` 모듈)은 API를 배포할 때 API 종류에 맞는 리액터를 고릅니다. `PROXY` API는 기본 리액터(`handlers-api`)가, `LLM_PROXY` API는 LLM 리액터 플러그인이 맡습니다. LLM 리액터는 기본 리액터를 상속하므로, 요청 처리는 기본 리액터의 코드로 돕니다.
- entrypoint는 리액터의 처리 순서 안에서 불리고, endpoint는 `core`의 invoker(`HttpEndpointInvoker`, `TcpEndpointInvoker`)가 부릅니다. 선이 많아 라벨은 묶음마다 첫 선에만 적었습니다.
- **정책 플러그인 구현체는 이 저장소에 없습니다.** `api-key`, `transform-headers` 같은 정책은 외부 zip을 받아 `plugins/`에 넣습니다. 이 저장소에는 정책을 실행하는 런타임 쪽(`gravitee-apim-gateway-policy`)만 있습니다.
- 플러그인이 구현하는 공개 인터페이스(`gravitee-gateway-api`)와 플러그인 시스템 공통 코드(`gravitee-plugin`)도 이 저장소 밖의 라이브러리입니다([MODULES.md 4절](../../MODULES.md)).

## 2. 무엇을 찾을 때 어디를 보나

### 런타임

| 찾는 것 | 위치 | 먼저 볼 클래스 |
|---|---|---|
| Gateway 시작 | [gravitee-apim-gateway-standalone](../../gravitee-apim-gateway/gravitee-apim-gateway-standalone) | `Bootstrap`, `GatewayNode`, `HttpProtocolVerticle` |
| 요청이 어느 API로 가나 | [gravitee-apim-gateway-reactor](../../gravitee-apim-gateway/gravitee-apim-gateway-reactor) | `DefaultHttpRequestDispatcher`, `ReactorFactoryManager` |
| 기본 리액터의 처리 순서 | [gravitee-apim-gateway-handlers-api](../../gravitee-apim-gateway/gravitee-apim-gateway-handlers/gravitee-apim-gateway-handlers-api) | `DefaultApiReactor`, `DefaultApiReactorFactory`, `ApiProcessorChainFactory`(v4), `TcpApiReactor` |
| endpoint 선택과 호출 | [gravitee-apim-gateway-core](../../gravitee-apim-gateway/gravitee-apim-gateway-core) | `HttpEndpointInvoker` |
| 플랜 인증 | [gravitee-apim-gateway-security](../../gravitee-apim-gateway/gravitee-apim-gateway-security) | `AuthenticationHandlerSelector` |
| 정책 실행 | [gravitee-apim-gateway-policy](../../gravitee-apim-gateway/gravitee-apim-gateway-policy) | `PolicyManager`(reactive) |
| 지표와 로그 전송 | [gravitee-apim-gateway-reporting](../../gravitee-apim-gateway/gravitee-apim-gateway-reporting) | `ReporterService` |

### API 정의

| 찾는 것 | 위치 | 먼저 볼 클래스 |
|---|---|---|
| `apis/` 폴더를 읽어 배포 | [gravitee-apim-gateway-services-sync](../../gravitee-apim-gateway/gravitee-apim-gateway-services/gravitee-apim-gateway-services-sync) (`process/local`) | `LocalSyncManager`, `LocalApiSynchronizer` |
| API 정의의 필드 | [gravitee-apim-definition-model](../../gravitee-apim-definition/gravitee-apim-definition-model) | `io.gravitee.definition.model.v4.Api`, `ApiType` |

### 플러그인 로더와 플러그인

| 찾는 것 | 위치 | 먼저 볼 클래스 |
|---|---|---|
| reactor 플러그인 로딩 | [gravitee-apim-plugin-reactor-handler](../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-handler) | `ReactorPluginHandler`, `DefaultReactorPluginManager` |
| entrypoint 플러그인 로딩 | [gravitee-apim-plugin-entrypoint-handler](../../gravitee-apim-plugin/gravitee-apim-plugin-entrypoint/gravitee-apim-plugin-entrypoint-handler) | `EntrypointConnectorPluginHandler`, `DefaultEntrypointConnectorPluginManager` |
| endpoint 플러그인 로딩 | [gravitee-apim-plugin-endpoint-handler](../../gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-handler) | `DefaultEndpointConnectorPluginManager` |
| LLM reactor | [gravitee-apim-plugin-reactor-llm-proxy](../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy) | `LlmProxyApiReactorFactory`, `LlmUsageProcessor` |
| LLM entrypoint | [gravitee-apim-plugin-entrypoint-llm-proxy](../../gravitee-apim-plugin/gravitee-apim-plugin-entrypoint/gravitee-apim-plugin-entrypoint-llm-proxy) | `LlmProxyEntrypointConnector`, `AllowedOperations` |
| LLM endpoint | [gravitee-apim-plugin-endpoint-llm-openai](../../gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai) | `LlmOpenAiEndpointConnector`, `ProviderClient` |
| 일반 HTTP 플러그인 (LLM endpoint의 참고 구현) | [entrypoint-http-proxy](../../gravitee-apim-plugin/gravitee-apim-plugin-entrypoint/gravitee-apim-plugin-entrypoint-http-proxy), [endpoint-http-proxy](../../gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-http-proxy) | `HttpProxyEntrypointConnector`, `HttpProxyEndpointConnector` |
| TCP 플러그인 (빌드에서 제외) | [entrypoint-tcp-proxy](../../gravitee-apim-plugin/gravitee-apim-plugin-entrypoint/gravitee-apim-plugin-entrypoint-tcp-proxy), [endpoint-tcp-proxy](../../gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-tcp-proxy) | `TcpProxyEndpointConnector` |

새 플러그인도 같은 규칙으로 둡니다. 예를 들어 reactor는 `gravitee-apim-plugin-reactor/` 아래, endpoint는 `gravitee-apim-plugin-endpoint/` 아래에 모듈을 만들고, 상위 `pom.xml`의 `<modules>`에 등록합니다. 만드는 방법은 [Phase 3 정리 문서](../plans/llm-gw-phase3/06-wrap-up.md)의 "플러그인을 만드는 방법"에 있습니다.

### 테스트, 실행, 문서

| 찾는 것 | 위치 |
|---|---|
| Gateway를 띄워 하는 테스트의 틀 | [gravitee-apim-gateway-tests-sdk](../../gravitee-apim-gateway/gravitee-apim-gateway-tests-sdk) (`AbstractGatewayTest`, `@GatewayTest`) |
| LLM 플러그인 셋을 함께 띄우는 테스트 | reactor 모듈의 `src/test` (`LlmProxyApiGatewayTest`) |
| 로컬 실행 폴더 만들기와 smoke | [scripts/gateway-home](../../scripts/gateway-home) (`gateway-home.sh`, `smoke.sh`) |
| 아키텍처 | [docs/architecture](.) (이 폴더) |
| Gateway 내부 동작 학습 기록 | [docs/gateway-internals](../gateway-internals) |
| 단계별 작업 기록 | [docs/plans](../plans), [docs/PLAN.md](../PLAN.md) |

## 3. GitDiagram 그림과의 차이

[GitDiagram](https://gitdiagram.com/gravitee-io/gravitee-api-management)의 그림은 upstream 저장소 **전체**를 그립니다. 그래서 Console, Portal, Management API가 들어 있고, Gateway는 폴더 두 개(`gravitee-apim-gateway`, `gravitee-apim-plugin`)로만 나옵니다. 이 브랜치에는 Console, Portal, Management API가 없습니다. 이 문서는 그 두 폴더 안을 아키텍처 역할별로 나눠 그렸습니다.

## 4. 한 단계 위로: 저장소 지도에서 아키텍처로

1절의 지도는 **지금 코드에 무엇이 있는지**를 그린 것입니다. 모듈을 역할로 묶어 한 단계 올리면 아키텍처가 됩니다. 이 절은 그것을 두 그림으로 나눠 그립니다.

| 그림 | 답하는 질문 |
|---|---|
| 4.1 관심사별 | Gateway가 **무엇을** 맡나. 누구의 요청을 받아 어디로 보내고, 무엇을 지키고, 설정은 어디서 오고, 무엇을 남기나 |
| 4.2 구조 계층 | 그것이 **어떻게** 조립되나. 리액터가 흐름을 쥐고 플러그인을 부르는 구조 |

그리는 방식은 [agentgateway의 GitDiagram 그림](https://gitdiagram.com/agentgateway/agentgateway)을 참고했습니다. 관심사별로 묶고, 외부 대상을 노드로 그리고, 선마다 동사 라벨을 붙였습니다.

표시 규칙은 두 그림에 같게 적용합니다.
- 점선 상자: **계획**(아직 만들지 않음)
- 회색 상자: 코드는 있지만 gateway-home 설정에서 **꺼져 있음**
- 점선 화살표: 계획된 연결이거나 상속·구현 관계(라벨로 구분)

### 4.1 관심사별: Gateway가 맡는 것

```mermaid
flowchart LR
    subgraph Callers["호출하는 쪽"]
        App["사내 앱·서비스"]
        Agent["AI 에이전트"]
    end

    subgraph Config["설정과 정의"]
        CP["control plane<br/>API 정의 · 플랜 · 키 관리"]
        Yml["gravitee.yml<br/>런타임 설정"]
    end

    subgraph GW["Gateway"]
        subgraph Runtime["런타임"]
            Net["네트워크<br/>HTTP·TCP 서버"]
            Sync["정의 수신"]
            Route["라우팅<br/>API 찾기 · 리액터 선택"]
        end

        subgraph Common["런타임 공통 기능"]
            Eng["실행 엔진<br/>실행 컨텍스트 · endpoint 호출"]
            subgraph Sec["보안·정책"]
                Plan["플랜 인증<br/>keyless · API Key"]
                Pol["정책 실행<br/>외부 정책 zip"]
                EL["EL 조건"]
            end
            subgraph Obs["관측성"]
                Usage["사용량 로그<br/>llm.usage 한 줄"]
                Rep["지표 · 리포터"]
                Trace["트레이싱"]
            end
        end

        subgraph Uses["용도 (용도마다 리액터 묶음)"]
            LLM["LLM<br/>리액터 · entrypoint · endpoint"]
            HTTP["HTTP 프록시 (계획)"]
            TCP["TCP 프록시 (계획)"]
            MCPu["MCP (계획)"]
            A2Au["A2A (계획)"]
        end
    end

    subgraph Targets["뒤에 있는 대상"]
        Prov["LLM provider"]
        HSvc["HTTP 서비스 (계획)"]
        TSvc["TCP 서비스 (계획)"]
        MCPs["MCP 서버 (계획)"]
        Ags["다른 에이전트 (계획)"]
    end

    App -->|요청| Net
    Agent -->|요청| Net
    CP -->|정의 배포| Sync
    Yml -->|기동 때 읽음| Runtime
    Net --> Route
    Sync --> Route
    Route -->|API 종류에 맞는 리액터에 맡김| Uses
    Common -->|"리액터가 가져다 씀"| Uses
    LLM --> Prov
    HTTP -.-> HSvc
    TCP -.-> TSvc
    MCPu -.-> MCPs
    A2Au -.-> Ags

    classDef planned stroke-dasharray: 5 5
    classDef off fill:#eee,color:#777
    class HTTP,TCP,MCPu,A2Au,HSvc,TSvc,MCPs,Ags planned
    class Rep,Trace off
```

- **용도**는 용도마다 리액터, entrypoint, endpoint의 한 묶음입니다. 지금 제공하는 용도는 LLM이고, HTTP 프록시, TCP 프록시, MCP, A2A는 계획입니다. HTTP·TCP 프록시의 리액터와 플러그인은 upstream에서 온 코드가 런타임에 있습니다(4.2, 1절).
- **런타임 공통 기능**은 리액터가 가져다 씁니다. 보안·정책은 HTTP 계열 리액터만 적용하고, TCP 리액터는 플랜과 정책을 거치지 않습니다. 확인한 플랜 인증은 keyless와 API Key입니다. JWT·OAuth2 모듈도 있지만 확인하지 않았고, Phase 4의 제거 후보입니다(아래 "걷어낼 후보").
- **관측성**: 지금 실제로 남는 것은 LLM 리액터의 사용량 로그뿐입니다. 지표, 리포터, 트레이싱은 코드는 있지만 gateway-home 설정(`services.metrics`, `services.tracing`, `reporters`)에서 모두 꺼져 있습니다.
- **설정과 정의**: control plane이 API 정의, 플랜, 키를 Gateway에 배포합니다. Gateway는 받은 정의를 메모리에 들고 요청을 처리합니다. 런타임 자체의 설정은 `gravitee.yml`에서 기동 때 읽습니다.

### 4.2 구조 계층: 어떻게 조립되나

```mermaid
flowchart LR
    Route["라우팅<br/>API 찾기"] -->|배포 때 고른 리액터에 요청을 넘김| R

    subgraph R["리액터 (요청 흐름 제어)"]
        RB["기본 HTTP·TCP 리액터<br/>런타임 내장"]
        RL["LLM 리액터<br/>플러그인"]
        RP["MCP·A2A 리액터<br/>(계획)"]
    end

    R -->|순서대로 부름| E["entrypoint<br/>플러그인"]
    R -->|순서대로 부름| P["정책<br/>플러그인 (저장소 밖)"]
    R -->|순서대로 부름| N["endpoint<br/>플러그인"]
    R -->|씀| C["런타임 공통<br/>실행 엔진 · 플랜 인증 · 관측성"]

    L["플러그인 로더"] -->|plugins/의 zip을 로드| RL
    L -->|로드| E
    L -->|로드| P
    L -->|로드| N

    RL -. 내부 클래스 상속 .-> RB
    E -. 공개 API 구현 .-> API["플러그인 공개 API<br/>gravitee-gateway-api 등<br/>(저장소 밖)"]
    N -. 공개 API 구현 .-> API
    P -. 공개 API 구현 .-> API

    classDef planned stroke-dasharray: 5 5
    class RP planned
```

- 라우팅은 API를 배포할 때 API 종류(`type`)에 맞는 리액터를 고릅니다. 요청이 오면 그 리액터에 넘깁니다.
- 리액터가 entrypoint, 정책, endpoint를 정해진 순서로 부릅니다. 실행 엔진, 플랜 인증, 관측성은 리액터가 가져다 쓰는 런타임 공통 기능입니다. 순서는 [v2 3절](v2-llm-gateway.md)에 있습니다. TCP 리액터는 정책을 부르지 않습니다.
- entrypoint, endpoint, 정책은 **공개 API**를 구현합니다. LLM 리액터만 런타임 **내부 클래스**(`DefaultApiReactorFactory`)를 상속합니다. 그래서 upstream 변경에 가장 민감한 곳이 리액터입니다.
- 정책 로더와 공개 API는 이 저장소 밖의 라이브러리에 있습니다.

### 상자마다 들어가는 모듈

| 상자 | 모듈 |
|---|---|
| 네트워크 | `http`, `tcp`. 서버는 `standalone-container`의 `HttpProtocolVerticle`이 엶 |
| 라우팅 | `gravitee-apim-gateway-reactor` |
| 실행 엔진 | `core`, `handlers-common` |
| 기본 HTTP·TCP 리액터 | `handlers-api`(`DefaultApiReactor`, `TcpApiReactor`) |
| 용도별 플러그인 | `plugin-reactor-llm-proxy`, `plugin-entrypoint-*`, `plugin-endpoint-*` |
| 보안·정책 | `security-*`, `flow`, `policy`, `platform`, `resource`. 정책 구현체와 EL 엔진은 저장소 밖 |
| 관측성 | 사용량 로그는 `plugin-reactor-llm-proxy`(`LlmUsageProcessor`). 지표·리포터는 `reporting`, 트레이싱은 `opentelemetry` |
| 설정과 정의 | `env`(`gravitee.yml`), `services-sync`(local), `definition-model`, `definition-jackson`, `repository-api`, `repository-noop` |
| 플러그인 로더 | `plugin-reactor-handler`, `plugin-entrypoint-handler`, `plugin-endpoint-handler`. 정책 로더는 저장소 밖 |
| 그 밖 | `standalone-bootstrap`, `standalone-container`(시작과 조립), `generic-event`(내부 이벤트) |

### 설계한 아키텍처와 나란히 놓기

코드에서 올라간 그림(지금 있는 것)과 [v1](README.md)·[v3](v3-introduction.md)(되려는 모습)를 겹치면 세 부분으로 나뉩니다.

**겹치는 곳: 코드로 확인된 설계**

| 설계 | 코드 |
|---|---|
| 작은 런타임 + 용도별 플러그인 | 4.1의 "런타임"과 "용도" 묶음 |
| 리액터가 흐름을 제어하고, 리액터를 더해 새 용도를 맡김 | 4.2. `plugin-reactor-handler`가 `plugin-reactor-llm-proxy`를 로드 |
| 공통 기능을 다시 씀 | LLM 리액터가 `handlers-api`의 기본 흐름(`DefaultApiReactor`)을 그대로 씀. API Key 플랜과 정책이 LLM API에서 동작함을 확인함 |

**설계에만 있는 곳: 그림에 나오지 않음**

| 설계 | 그림에 나오지 않는 이유 |
|---|---|
| 플러그인끼리 컨텍스트 속성으로만 정보를 넘김 | 클래스 로더 분리와 속성 계약은 실행 규칙입니다([v2 4절](v2-llm-gateway.md)) |
| 같은 API 종류를 선언한 플러그인끼리만 짝지어짐 | `supportedApi()` 비교도 실행 규칙입니다([v2 2절](v2-llm-gateway.md)) |
| control plane이 정의를 배포 | 4.1은 정의를 control plane에서 받는 것으로 그립니다. 코드에는 아직 control plane이 없고, 지금은 `services-sync`의 local 모드가 `apis/` 폴더 파일을 읽습니다 |
| MCP·A2A, HTTP·TCP 프록시 용도 | 계획입니다. 그림에는 점선으로만 있습니다 |

**코드에만 있는 곳: 걷어낼 후보**

upstream에서 남았거나 LLM Gateway에 쓰지 않는 모듈입니다. 위 추상화 그림에는 넣지 않았습니다. 지금 계획은 [PLAN.md](../PLAN.md) Phase 4와 [MODULES.md 5절](../../MODULES.md)에 있습니다.

| 모듈 | 하는 일 | 지금 계획 |
|---|---|---|
| `tcp`, `entrypoint-tcp-proxy`, `endpoint-tcp-proxy` | TCP 지원 | Phase 4 순서 1, 제거 후보 |
| `security-jwt`, `security-oauth2` | JWT, OAuth2 플랜 | Phase 4 순서 2, 제거 후보 (keyless와 apikey만 남김) |
| `handlers-shared-policy-group`, `handlers-guardian`, `handlers-cluster`, `dictionary` | 공유 정책 묶음, 요청 판정·차단, Kafka 클러스터 정의, 환경별 key-value | Phase 4 순서 3, 역할을 확인한 뒤 결정 |
| `handlers-api` 안의 V2 레거시 코드 | V2 API 실행 | Phase 4 순서 4, 제거 후보 (2단계로 미룰 수 있음) |
| `connector`, `plugin-apiservice-handler`, `gamma-definition-model` | V2 커넥터 레지스트리, API service 로더(구현체는 이미 제거), Gamma 모델 | MODULES.md 5절의 제거 후보. Phase 4 순서에는 없음 |

TCP는 [v3](v3-introduction.md)에서 "리액터가 흐름을 정한다"는 예로 쓰고, 이 문서의 추상화 그림과 표에도 들어 있습니다. Phase 4에서 TCP를 지우면 이 문서들도 함께 고쳐야 합니다.
