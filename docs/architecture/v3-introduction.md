# 처음 보는 사람을 위한 AI Gateway 아키텍처

> **한 줄 요약**: 이 Gateway는 **플러그인**을 꽂아 기능을 조립하고, **리액터**가 요청 한 건의 처음부터 끝까지를 제어합니다. 이 두 가지 덕분에 같은 Gateway 런타임 하나가 HTTP, LLM, MCP, A2A, TCP 같은 여러 프로토콜과 용도를 맡고, 네트워크 처리·로그·모니터링 같은 공통 기능을 그대로 다시 씁니다.

- 작성일: 2026-12-07
- 읽는 사람: 이 제품을 처음 접하는 임직원
- 그림의 점선은 **계획**(아직 만들지 않음)입니다. LLM Gateway는 동작을 확인했고, MCP·A2A Gateway는 계획입니다.
- 더 자세한 내용: [v1 개요](README.md), [v2 LLM Gateway 상세 설계](v2-llm-gateway.md)

---

## 0. 한눈에 보기

```mermaid
flowchart LR
    subgraph Clients["호출하는 쪽"]
        App["사내 앱·서비스"]
        Agent["AI 에이전트"]
    end

    subgraph GW["Gateway"]
        direction TB
        Plugins["리액터 · 엔트리포인트 · 엔드포인트 · 정책<br/>(용도별 플러그인)"]
        Runtime["Gateway 런타임<br/>네트워크 · 플러그인 로딩 · 로그 · 모니터링"]
        Plugins --- Runtime
    end

    subgraph Targets["뒤에 있는 대상"]
        Svc["HTTP·TCP 서비스"]
        LLM["LLM provider"]
        MCP["MCP 서버<br/>(계획)"]
        A2A["다른 에이전트<br/>(계획)"]
    end

    Def[("API 정의<br/>지금: 파일<br/>앞으로: control plane (계획)")]

    App --> GW
    Agent --> GW
    GW --> Svc
    GW --> LLM
    GW -.-> MCP
    GW -.-> A2A
    Def -->|어떤 API를 어떤 플러그인으로 열지| GW

    classDef planned stroke-dasharray: 5 5
    class MCP,A2A planned
```

- 클라이언트는 Gateway만 부르고, Gateway가 뒤의 대상에 전달합니다. 모든 요청이 Gateway를 지나므로 인증, 규칙, 사용량 기록을 한곳에서 합니다.
- Gateway는 **런타임**(모든 용도에 공통)과 **플러그인**(용도별)으로 이뤄집니다(1절). 요청 하나의 처리 흐름은 **리액터**가 정합니다(2절).
- Gateway가 무엇을 열지는 **API 정의**가 정합니다. API 정의가 어디서 오는지는 아래와 같습니다.

### API 정의는 어디서 오나

| | 지금 | 앞으로 (계획) |
|---|---|---|
| 누가 쓰나 | 운영자가 JSON 파일로 직접 씀 | control plane에서 등록 |
| Gateway에 들어오는 방법 | Gateway가 정해진 폴더(`apis/`)의 파일을 읽어 반영 | control plane이 Gateway에 배포 |
| 함께 들어오는 것 | API 정의(종류, 플러그인, 플랜, 정책), 구독, API 키 | 같음 |

- 어느 경우든 Gateway는 받은 정의를 **메모리에 들고** 요청을 처리합니다. 요청을 처리하는 동안 외부 저장소를 보지 않습니다.
- control plane은 Gateway와 분리된 별도 구성 요소로 만들 **계획**입니다. Gateway는 받은 정의대로 동작할 뿐 관리 기능을 갖지 않습니다.

---

## 1. 핵심 1: 플러그인으로 조립한다

### 1.1 작은 런타임 + 플러그인

- **Gateway 런타임**은 모든 용도에 공통인 일을 맡습니다. 네트워크 연결과 서버, 플러그인 로딩, API 정의 수신, 요청을 맞는 리액터에 넘기기, 로그와 모니터링입니다.
- **용도별 기능은 플러그인**이 맡습니다. 플러그인은 파일(zip) 하나 단위로 꽂고 뺍니다.

### 1.2 플러그인의 네 종류

| 종류 | 맡는 일 | LLM Gateway의 예 |
|---|---|---|
| **리액터 (reactor)** | API 종류 하나를 맡아 요청 처리의 처음부터 끝까지 순서를 제어 | `llm-proxy` 리액터: 처리 순서를 제어하고 끝에 사용량을 기록 |
| **엔트리포인트 (entrypoint)** | 클라이언트 쪽 계약. 받을 요청(경로, 메서드, 프로토콜)을 정하고 요청에서 정보를 읽음 | OpenAI 형식의 정해진 경로만 받고, 요청한 모델 이름을 읽음 |
| **엔드포인트 (endpoint)** | 뒤에 있는 대상과의 연결. 주소, 인증 정보, 응답 해석 | provider 주소로 전달하고 provider 키를 넣음, 응답에서 토큰 수를 읽음 |
| **정책 (policy)** | 요청과 응답에 거는 규칙 | API 키 확인, 헤더 변환, 요청 수 제한 |

여기에 **플랜**이 더해집니다. 플랜은 플러그인이 아니라 "이 API를 어떤 조건으로 쓰나"라는 설정입니다. 인증 방식 하나와 그 플랜 전용 정책으로 이뤄집니다.

### 1.3 플러그인을 바꾸면 다른 Gateway가 된다

어떤 플러그인을 쓸지는 **API 정의**라는 설정에 적습니다. 리액터, 엔트리포인트, 엔드포인트를 HTTP용에서 TCP용으로 바꾸면, 같은 Gateway 런타임이 HTTP Gateway가 아니라 TCP Gateway로 동작합니다.

```mermaid
flowchart TB
    subgraph H["HTTP용 플러그인을 고르면: HTTP Gateway"]
        direction LR
        hc(["HTTP 클라이언트"]) --> he
        subgraph hr["HTTP 리액터가 흐름을 제어"]
            direction LR
            he["엔트리포인트<br/>http-proxy"] --> hn["엔드포인트<br/>http-proxy"]
        end
        hn --> hs(["HTTP 서비스"])
    end

    subgraph T["TCP용 플러그인으로 바꾸면: TCP Gateway"]
        direction LR
        tc(["TCP 클라이언트"]) --> te
        subgraph tr["TCP 리액터가 흐름을 제어"]
            direction LR
            te["엔트리포인트<br/>tcp-proxy"] --> tn["엔드포인트<br/>tcp-proxy"]
        end
        tn --> ts(["TCP 서비스"])
    end

    RT["같은 Gateway 런타임<br/>네트워크 처리 · 플러그인 로딩 · 로그 · 모니터링"]

    H --- RT
    T --- RT
```

| 설정 항목 | HTTP API | TCP API |
|---|---|---|
| 받는 방식 | HTTP 경로(예: `/orders`) | TCP 연결(TCP 리스너) |
| 리액터 | HTTP 리액터 | TCP 리액터 |
| 엔트리포인트 | `http-proxy` | `tcp-proxy` |
| 엔드포인트 | `http-proxy` | `tcp-proxy` |
| Gateway 런타임 | 같음 | 같음 |

- 바꾸는 것은 리액터, 엔트리포인트, 엔드포인트 세 가지뿐입니다. 런타임은 그대로입니다.
- 두 API는 같은 Gateway에서 동시에 돌 수 있습니다.
- HTTP·TCP 리액터는 런타임에 기본으로 들어 있습니다. LLM 리액터는 같은 방식의 리액터를 zip 플러그인으로 더한 것입니다(3.1절).
- 경로 `/orders`는 설명을 위한 예시입니다.
- 정책과 플랜은 설정만 바꾸면 켜고 끌 수 있습니다. 코드를 고칠 필요가 없습니다.
- 플러그인은 서로 독립돼 있습니다. LLM 리액터 플러그인을 빼도 LLM API만 열리지 않고, 다른 일반 API는 계속 동작함을 확인했습니다.

---

## 2. 핵심 2: 리액터가 요청 흐름 전체를 제어한다

### 2.1 리액터란

API 정의에는 **종류(type)** 가 있습니다. 예를 들어 `PROXY`, `LLM_PROXY`, `MCP_PROXY`(계획), `A2A_PROXY`(계획)입니다. 종류마다 그 종류를 맡는 **리액터**가 있습니다.

Gateway 런타임은 요청이 오면 어느 API인지, 그 API의 종류가 무엇인지만 보고 **그 종류의 리액터에게 요청을 넘깁니다.** 그다음부터 요청이 끝날 때까지는 리액터가 순서를 정하고, 엔트리포인트·정책·엔드포인트를 차례로 부릅니다.

### 2.2 왜 플러그인만으로는 부족한가

엔트리포인트, 엔드포인트, 정책은 처리 흐름의 **한 단계**를 맡는 부품입니다. 흐름에 어떤 단계가 있는지, 어떤 순서로 도는지, 실패하면 어디로 가는지는 플러그인이 바꿀 수 없습니다. 그런데 프로토콜이 다르면 흐름 자체가 달라야 합니다. 그래서 흐름을 정하는 부품인 **리액터**가 따로 있습니다.

이 저장소의 리액터 세 개가 그 차이를 보여 줍니다.

| | HTTP 리액터 | TCP 리액터 | LLM 리액터 |
|---|---|---|---|
| 처리 단위 | 요청과 응답 한 쌍 | 연결 하나와 그 위를 오가는 데이터 | 요청과 응답 한 쌍 |
| 흐름 | 인증 → 엔트리포인트 → 정책 → 엔드포인트 → 정책 → 응답 | 엔트리포인트 → 대상 연결 → 데이터 중계. 인증과 정책 단계가 없음 | HTTP 흐름 + 마무리 단계에서 사용량 기록 |
| 플러그인만으로 안 되는 이유 | (기준) | HTTP 경로와 헤더가 없어 HTTP용 인증·정책 단계를 그대로 돌릴 수 없음. 흐름을 바꿔야 함 | 401·404처럼 엔드포인트까지 가지 않은 요청도 기록하려면 흐름 끝에 단계를 더해야 함. 엔드포인트 플러그인은 그런 요청을 보지 못함 |

리액터가 정하는 것은 다음과 같습니다.

- **처리 단위**: 요청 한 건인지, 연결 하나인지
- **단계와 순서**: 어느 단계를 두고 어떤 순서로 플러그인을 부를지
- **실패 처리**: 중간에 실패하면 어디로 가서 어떻게 끝낼지
- **시간 제한**: 응답을 얼마나 기다릴지
- **시작과 종료**: API를 내릴 때 처리 중인 요청을 기다렸다가 멈출지

플러그인이 "무엇을 하는가"를 맡는다면, 리액터는 "언제, 어떤 순서로, 실패하면 어떻게"를 맡습니다. 요청 처리를 처음부터 끝까지 관장하는 부품입니다.

### 2.3 리액터가 정하는 순서: 물려받거나, 새로 정하거나

아래는 HTTP 계열 리액터(HTTP, LLM)가 함께 쓰는 처리 흐름입니다.

```mermaid
flowchart LR
    In(["요청 도착"]) --> S1["① 인증·플랜 결정<br/>(정책)"]
    S1 --> S2["② 받을 수 있는 요청인가<br/>(엔트리포인트)"]
    S2 --> S3["③ 요청 규칙<br/>(정책)"]
    S3 --> S4["④ 대상 호출<br/>(엔드포인트)"]
    S4 --> S5["⑤ 응답 규칙<br/>(정책)"]
    S5 --> S6["⑥ 마무리<br/>종류 전용 처리<br/>예: 사용량 기록"]
    S6 --> Out(["응답 전달"])

    classDef own fill:#eef,stroke:#447
    class S6 own
```

리액터는 이 흐름을 **물려받을 수도** 있고, 자기 흐름을 **새로 정할 수도** 있습니다.

1. **물려받는 경우 (LLM 리액터)**: ①~⑤를 HTTP 리액터와 그대로 함께 쓰고, ⑥에 그 종류만의 처리(사용량 기록)만 더합니다. ①~⑤가 같기 때문에 HTTP API에서 쓰던 플랜과 정책이 그대로 동작합니다. LLM API에서도 기존의 API 키 플랜과 정책이 그대로 동작함을 확인했습니다.
2. **새로 정하는 경우 (TCP 리액터)**: 요청·응답 한 쌍이 아니라 연결 하나를 다루므로 ①~⑤를 쓰지 않습니다. 엔트리포인트 → 대상 연결 → 데이터 중계라는 자기 흐름을 정합니다(2.2절).

새 프로토콜이 HTTP 위에서 요청과 응답을 주고받는다면 앞의 방식으로 공통 흐름과 플랜·정책을 다시 쓰고, 흐름 자체가 다르다면 뒤의 방식으로 리액터가 흐름을 새로 정합니다.

리액터는 요청이 어떻게 끝나든(인증 실패, 허용하지 않은 요청, 대상 연결 실패) 마무리 단계(⑥)를 거치게 합니다. LLM에서 실제로 어떻게 되는지는 4절에 있습니다.

### 2.4 짝이 맞는 부품끼리만 조립된다

리액터는 **자기와 같은 종류를 선언한** 엔트리포인트와 엔드포인트만 부릅니다. LLM용 엔드포인트가 일반 API에 잘못 쓰이거나, 그 반대가 일어나지 않습니다. 짝이 맞는 부품이 없으면 요청을 처리하지 않고 오류를 냅니다.

---

## 3. 이 구조로 얻는 것

### 3.1 프로토콜과 용도를 플러그인으로 넓힌다

리액터와 그 짝 플러그인을 더하면, 같은 Gateway가 일반 HTTP 말고도 특정 프로토콜이나 다른 네트워크 계층을 맡습니다.

```mermaid
flowchart LR
    Req(["요청·연결"]) --> Core["Gateway 런타임<br/>API를 찾고 종류를 봄"]

    Core -->|PROXY, HTTP| RH["HTTP 리액터"]
    Core -->|PROXY, TCP 리스너| RT["TCP 리액터"]
    Core -->|LLM_PROXY| RL
    Core -.->|MCP_PROXY, 계획| RM
    Core -.->|A2A_PROXY, 계획| RA

    subgraph L["LLM Gateway (동작 확인)"]
        RL["리액터 llm-proxy"] --> EL["엔트리포인트 llm-proxy"] --> NL["엔드포인트 llm-openai"]
    end

    subgraph M["MCP Gateway (계획)"]
        RM["리액터 mcp"] --> EM["엔트리포인트 mcp"] --> NM["엔드포인트 mcp"]
    end

    subgraph A["A2A Gateway (계획)"]
        RA["리액터 a2a"] --> EA["엔트리포인트 a2a"] --> NA["엔드포인트 a2a"]
    end

    RH --> B1["일반 HTTP 서비스"]
    RT --> B2["TCP 서비스"]
    NL --> P1["LLM provider"]
    NM -.-> P2["MCP 서버"]
    NA -.-> P3["다른 에이전트"]

    classDef planned stroke-dasharray: 5 5
    class RM,EM,NM,RA,EA,NA,P2,P3 planned
```

| 용도 | 상태 | 어떻게 붙나 |
|---|---|---|
| 일반 HTTP 프록시 | 있음 | 기본 HTTP 리액터 |
| TCP 프록시 | 있음 | TCP 리스너를 가진 API를 맡는 TCP 리액터. HTTP가 아닌 연결도 같은 Gateway가 받음 |
| LLM Gateway | 동작 확인 | `llm-proxy` 리액터, 엔트리포인트, `llm-openai` 엔드포인트 플러그인 |
| MCP Gateway | 계획 | MCP 리액터와 짝 플러그인. 종류 이름(`MCP_PROXY`)만 정해져 있음 |
| A2A Gateway | 계획 | A2A 리액터와 짝 플러그인. 종류 이름(`A2A_PROXY`)만 정해져 있음 |

- **새로 만드는 것**: 그 용도의 리액터, 엔트리포인트, 엔드포인트.
- **바뀌지 않는 것**: Gateway 런타임, 다른 용도의 플러그인. HTTP 계열 용도에서는 플랜과 정책도 그대로 씁니다(2.3절).
- MCP와 A2A 그림의 플러그인 이름은 예시입니다.

### 3.2 런타임의 공통 기능을 다시 쓴다

새 용도는 Gateway 런타임 위에 올라가므로, 다음 기능을 새로 만들지 않고 그대로 씁니다. 인증·플랜과 정책은 HTTP 계열 공통 흐름(2.3절)에 속하므로, 그 흐름을 물려받는 용도에서만 그대로 씁니다.

| 공통 기능 | 내용 | LLM Gateway에서 |
|---|---|---|
| 네트워크 처리 | HTTP·TCP 서버, 연결 관리, 요청을 맞는 API에 연결 | 런타임이 받아 LLM 리액터에 넘김 |
| 인증과 플랜 (HTTP 계열) | API 키 등 인증 방식, 플랜별 규칙, 구독 확인. TCP에는 해당 없음 | 기존 API 키 플랜이 그대로 동작함을 확인 |
| 정책 (HTTP 계열) | 헤더 변환, 요청 수 제한 등 기존 정책 플러그인. TCP에는 해당 없음 | 기존 헤더 변환 정책이 그대로 동작함을 확인 |
| 로그 | 실행 맥락(API, 요청)이 붙은 로그, API별 요청·응답 로깅 | 사용량 기록이 런타임의 로그 방식으로 남음 |
| 모니터링 | 요청 메트릭 보고, 추적(tracing) | LLM 리액터가 기본 리액터의 처리 틀을 그대로 써서 함께 들어옴 |
| 운영 기능 | 플러그인 로딩, API 정의 수신과 배포, 장애 시 오류 응답 | 다른 API와 같은 방식으로 배포됨 |

그래서 새 용도를 만드는 일은 **그 용도에만 있는 부분**에 집중됩니다. LLM Gateway에서는 OpenAI 형식의 경로 허용, provider 키 주입, 토큰 사용량 읽기와 기록이 그 부분이었습니다.

### 3.3 새 프로토콜이 와도 Gateway를 새로 만들지 않는다

다른 회사의 사례를 보면 리액터가 왜 중요한지 알 수 있습니다.

**agentgateway 사례**
- Solo.io는 Envoy 기반 API Gateway(Gloo, kgateway)를 만들어 온 회사입니다.
- MCP와 A2A를 지원할 때, Envoy를 이 프로토콜에 맞게 구조부터 고치는 것은 투자할 가치가 없다고 판단했습니다. 기존 Gateway들은 요청과 응답 한 쌍을 주고받는 API 트래픽에 맞춰 설계됐는데, MCP는 상태가 있는 세션과 스트리밍 JSON-RPC를 다뤄야 하기 때문입니다.
- 그래서 Rust로 새 데이터 플레인(실제로 요청을 처리하는 프록시)인 **agentgateway**를 만들었고, 이후 Linux Foundation에 기증했습니다.
- 다만 Solo.io 스스로 "완전히 처음부터 만든 것은 아니다"라고 밝혔습니다. Envoy도 필터, Wasm 모듈, 외부 처리로 충분히 넓힐 수 있다는 반론(Google Cloud)도 있습니다.

**이 Gateway에서는**

흐름을 바꾸는 단위가 리액터이므로, 새 프로토콜은 그 프로토콜의 리액터와 짝 플러그인을 더해 붙입니다. 네트워크 처리, 플러그인 로딩, 로그·모니터링은 런타임의 것을 그대로 쓰고, HTTP 위의 프로토콜이면 플랜과 정책도 그대로 씁니다(3.2절).

| | Envoy 기반에서 agentgateway로 간 경우 | 이 Gateway |
|---|---|---|
| 새 프로토콜에 맞춰 바꾸는 범위 | 데이터 플레인(프록시) 자체 | 리액터와 그 짝 플러그인 |

- TCP 리액터와 LLM 리액터가 이미 이 방식으로 들어와 있습니다.
- MCP·A2A는 **계획**입니다. 상태가 있는 세션처럼 MCP에만 있는 요구를 리액터로 충분히 담을 수 있는지는 구현하면서 확인할 일입니다.

참고 자료
- [Solo.io: Why do we need a new gateway for AI agents](https://www.solo.io/blog/why-do-we-need-a-new-gateway-for-ai-agents)
- [Solo.io: Why traditional gateways failed AI workloads](https://www.solo.io/blog/why-traditional-gateways-failed-ai-workloads-and-how-kgateways-rust-powered-agentgateway-fixes-it)
- [agentgateway: Designing agentgateway, a unified gateway](https://agentgateway.dev/blog/2026-06-04-designing-agentgateway-unified-gateway/)
- [The New Stack: How agentgateway solves agentic AI's connectivity challenges](https://thenewstack.io/how-agentgateway-solves-agentic-ais-connectivity-challenges/?p=22802321)
- [Linux Foundation: agentgateway 프로젝트 합류 발표](https://linuxfoundation.org/press/linux-foundation-welcomes-agentgateway-project-to-accelerate-ai-agent-adoption-while-maintaining-security-observability-and-governance)
- [Google Cloud: The case for Envoy networking in the agentic AI era](https://cloud.google.com/blog/products/networking/the-case-for-envoy-networking-in-the-agentic-ai-era)

---

## 4. 요청 한 건 따라가기

사내 챗봇이 LLM Gateway에 질문을 보내는 경우입니다.

```mermaid
sequenceDiagram
    autonumber
    participant C as 사내 챗봇
    participant G as Gateway 런타임
    participant R as 리액터 llm-proxy
    participant E as 엔트리포인트
    participant N as 엔드포인트
    participant P as LLM provider

    C->>G: 질문 + Gateway 발급 키
    G->>R: LLM_PROXY 종류이니 리액터에게 넘김
    R->>R: ① 키와 플랜 확인
    R->>E: ② 받을 수 있는 요청인가?
    E-->>R: 허용된 경로. 요청 모델은 qwen2.5
    R->>N: ④ 호출
    N->>P: provider 키를 넣어 전달
    P-->>N: 응답 + 토큰 사용량
    N-->>R: 응답, 토큰 수
    R->>R: ⑥ 사용량 한 줄 기록
    R-->>C: provider의 응답 그대로
```

남는 기록의 예(실제 실행에서 나온 줄):

```
llm.usage api=llm-key-api plan=apikey-plan application=app-demo status=200 stream=- requested_model=qwen2.5:0.5b model=qwen2.5:0.5b prompt_tokens=31 completion_tokens=10 total_tokens=41
```

`app-demo` 서비스가 `apikey-plan` 플랜으로 `qwen2.5` 모델을 불러 토큰 41개를 썼다는 뜻입니다.

### 요청이 실패하면

리액터는 요청이 어떻게 끝나든 마무리 단계(2.3절 그림의 ⑥)를 거치게 합니다. 괄호 안의 번호는 2.3절 그림에서 실패한 단계입니다.

| 상황 | 클라이언트가 받는 응답 | 사용량 기록 |
|---|---|---|
| 정상 | provider의 응답 그대로 | 모델, 토큰 수까지 남음 |
| 키가 없음 (① 실패) | 401 | 남음. provider는 호출되지 않음 |
| 허용하지 않은 경로, 예: 파일 업로드 (② 실패) | 404 | 남음. provider는 호출되지 않음 |
| provider 연결 실패 (④ 실패) | 502 | 남음 |
| provider가 오류를 냄 | provider의 오류 그대로 | 남음 |

그래서 실패한 요청까지 포함해 누가 얼마나 시도했는지를 빠짐없이 알 수 있습니다. 기록이 실패하더라도 클라이언트의 응답은 바뀌지 않습니다.

---

## 5. 용어 정리

| 용어 | 뜻 |
|---|---|
| API 정의 | API 하나를 어떤 종류, 플러그인, 플랜으로 열지 적은 설정. 지금은 파일, 앞으로는 control plane(계획)에서 옴 |
| Control plane | API 정의, 플랜, 키를 관리해 Gateway에 배포하는 별도 구성 요소(계획) |
| 종류 (type) | API의 용도. 어느 리액터가 맡을지 정함. `PROXY`, `LLM_PROXY` 등 |
| Gateway 런타임 | 네트워크 처리, 플러그인 로딩, 정의 수신, 로그·모니터링 등 모든 용도에 공통인 부분 |
| 플러그인 | 런타임에 꽂는 기능 부품. 리액터, 엔트리포인트, 엔드포인트, 정책 |
| 리액터 | 한 종류의 API를 맡아 요청의 처음부터 끝까지 순서를 제어 |
| 엔트리포인트 | 클라이언트 쪽 계약. 받을 요청을 정하고 요청에서 정보를 읽음 |
| 엔드포인트 | 뒤의 대상과의 연결. 주소, 인증 정보, 응답 해석 |
| 정책 | 요청과 응답에 거는 규칙 |
| 플랜 | API를 쓰는 조건. 인증 방식과 그 플랜 전용 규칙 |
| Application | API를 부르는 프로그램 하나(사람이 아님). 예: 사내 챗봇 |
| LLM provider | 언어 모델을 제공하는 서버. OpenAI 호환 API, 사내 모델 등 |

## 6. 자주 묻는 질문

| 질문 | 답 |
|---|---|
| 새 LLM provider를 붙이려면? | OpenAI 호환이면 엔드포인트 설정만 바꿉니다. 형식이 다르면 엔드포인트 플러그인을 더합니다. 리액터, 엔트리포인트, 클라이언트는 그대로입니다 |
| 새 프로토콜을 붙이려면? | 그 프로토콜의 리액터, 엔트리포인트, 엔드포인트 플러그인을 더합니다. 런타임과 기존 용도는 그대로입니다. HTTP 위의 프로토콜이면 플랜과 정책도 다시 씁니다 |
| 서비스별로 사용 한도를 다르게 하려면? | 플랜과 정책을 설정에서 바꿉니다. 코드 변경은 없습니다 |
| provider 키는 어디에 있나? | Gateway의 엔드포인트 설정에만 있습니다. 클라이언트에게 가지 않고, 로그에도 남지 않습니다 |
| MCP나 A2A도 되나? | 계획입니다. 같은 방식으로 리액터와 짝 플러그인을 더해 만들 예정입니다 |
