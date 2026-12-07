# 다목적 AI Gateway 아키텍처

> **한 줄 요약**: 작은 Gateway 핵심 위에 **reactor, entrypoint, endpoint, 정책**을 플러그인으로 꽂아 조립합니다. API 타입마다 그 타입을 맡는 **reactor**가 있어서, reactor 플러그인을 더하면 같은 Gateway가 새 용도를 맡습니다. 첫 용도인 **LLM Gateway**는 동작을 확인했고, **MCP·A2A Gateway는 계획**입니다.

- 작성일: 2026-12-07
- 범위: 최종 목표의 구조. 클래스 수준의 설계는 다루지 않습니다.
- 그림의 점선은 **계획**(아직 구현하지 않음)입니다.
- 함께 볼 문서: [v2 LLM Gateway 상세 설계](v2-llm-gateway.md), [v3 소개](v3-introduction.md), [저장소 지도](repo-map.md)

## 1. 시스템 맥락

```mermaid
flowchart LR
    subgraph Clients["호출하는 쪽"]
        App["사내 앱·서비스"]
        Agent["AI 에이전트"]
    end

    subgraph Product["이 제품"]
        GW["Gateway<br/>(데이터 처리)"]
        CP["Control plane<br/>(배포·운영)"]
    end

    subgraph Targets["뒤에 있는 대상"]
        LLM["LLM provider<br/>OpenAI 호환 API, 사내 모델"]
        MCP["MCP 서버<br/>(도구·데이터)<br/>— 계획"]
        A2A["다른 에이전트<br/>(A2A)<br/>— 계획"]
    end

    App -->|OpenAI 호환 요청| GW
    Agent -->|LLM 요청, MCP·A2A 요청은 계획| GW
    GW --> LLM
    GW -.-> MCP
    GW -.-> A2A
    CP -->|API 정의·플랜·키 배포| GW

    classDef planned stroke-dasharray: 5 5
    class MCP,A2A planned
```

- **Gateway**는 요청을 받아 인증하고, 규칙을 적용하고, 뒤의 대상에 전달하고, 사용량을 기록합니다. 요청을 처리하는 동안 외부 저장소를 보지 않고 메모리에 받아 둔 정의만 씁니다.
- **Control plane**은 Gateway와 분리된 별도 구성 요소입니다. 어떤 API를 열지, 누가 어떤 조건으로 쓰는지(플랜, 키)를 정해 Gateway에 배포하고, 운영을 맡습니다. Gateway는 받은 정의대로 동작할 뿐 관리 기능을 갖지 않습니다.
- 클라이언트는 provider 키를 갖지 않습니다. Gateway가 발급한 키로 Gateway를 부르고, provider 키는 Gateway가 넣습니다.

## 2. 조립 구조: 핵심 + 플러그인

```mermaid
flowchart TB
    Def["API 정의<br/>type · 경로 · 플랜 · 정책 · endpoint"]

    subgraph Core["Gateway 핵심"]
        Server["HTTP 서버"]
        Loader["플러그인 로더"]
        Sync["정의 수신·배포"]
        Select["reactor 선택<br/>(API type으로)"]
    end

    subgraph Plugins["플러그인 (zip 단위로 꽂음)"]
        direction LR
        R["reactor<br/>API 타입별 실행기"]
        E["entrypoint<br/>클라이언트 쪽 계약"]
        N["endpoint<br/>대상 쪽 연결"]
        P["정책<br/>인증·제한·변환"]
    end

    Def --> Sync --> Select
    Loader --> Plugins
    Select -->|이 타입을 맡는 reactor| R
    R -->|요청 처리 순서 안에서 부름| E
    R --> P
    R --> N
    Server --> Select
```

| 부품 | 맡는 것 | 바꾸면 어디가 바뀌나 |
|---|---|---|
| **Gateway 핵심** | HTTP 서버, 플러그인 로딩, API 정의 수신, 요청을 맞는 reactor에 넘기기 | 모든 용도에 공통. 용도를 더해도 바뀌지 않음 |
| **reactor** | API 타입 하나의 **실행기**. 요청 처리 순서를 정하고, 그 타입에만 필요한 처리를 더함 | 새 용도 = 새 reactor |
| **entrypoint** | 클라이언트가 보는 계약. 허용하는 경로·메서드, 요청에서 읽을 정보 | 클라이언트 API가 바뀔 때 |
| **endpoint** | 뒤의 대상과의 연결. 주소, 인증 정보 주입, 응답 해석 | 대상(provider)을 더하거나 바꿀 때 |
| **정책** | 요청·응답에 거는 규칙. 인증(API 키 등), 헤더 변환, 요청 수 제한 | API 정의에서 켜고 끔. 코드 변경 없음 |
| **플랜** | API를 쓰는 조건. 인증 방식 하나와 그 플랜 전용 정책 | API 정의에서 정함 |

**조립의 단위는 API 정의 하나입니다.** 정의에 `type`(어느 reactor), entrypoint, endpoint, 플랜, 정책을 적으면 Gateway가 그 조합으로 API를 엽니다. 같은 Gateway 안에서 서로 다른 조합의 API가 함께 돕니다.

## 3. reactor: 용도를 정하는 부품

### reactor가 하는 일

reactor는 **API 타입 하나를 맡는 실행기**입니다. Gateway 핵심은 API 정의의 `type`을 보고, 그 타입을 받겠다고 한 reactor에게 API를 맡깁니다. 요청이 오면 reactor가 정한 순서대로 처리합니다.

```mermaid
flowchart LR
    In(["요청"]) --> S1["인증·플랜 결정<br/>(정책)"]
    S1 --> S2["클라이언트 계약<br/>(entrypoint)"]
    S2 --> S3["요청 규칙<br/>(정책)"]
    S3 --> S4["대상 호출<br/>(endpoint)"]
    S4 --> S5["응답 규칙<br/>(정책)"]
    S5 --> S6["타입 전용 처리<br/>예: 사용량 기록"]
    S6 --> Out(["응답"])

    classDef own fill:#eef,stroke:#447
    class S6 own
```

- 순서의 틀(인증 → 규칙 → 호출 → 규칙)은 모든 reactor가 함께 씁니다. 그래서 플랜과 정책은 어느 용도에서나 그대로 동작합니다. LLM API에서도 API 키 플랜과 기존 정책이 바뀌지 않고 동작함을 확인했습니다.
- reactor는 이 틀에 **그 타입에만 필요한 처리**를 더합니다. LLM reactor는 요청이 끝날 때 API, 플랜, Application, 모델, 토큰 수를 한 줄로 기록합니다. 실패한 요청(키 없음, 허용하지 않은 경로, provider 연결 실패)도 기록하고, 응답은 그대로 클라이언트에 갑니다.
- reactor가 entrypoint와 endpoint를 고를 때 **같은 API 타입을 선언한 것끼리만** 짝지어집니다. LLM용 endpoint는 일반 프록시 API에 쓰일 수 없고, 그 반대도 마찬가지입니다.

### 한 Gateway, 여러 reactor

```mermaid
flowchart LR
    Req(["요청"]) --> Core["Gateway 핵심<br/>경로로 API 찾기"]

    Core -->|type: LLM_PROXY| RL
    Core -.->|type: MCP_PROXY, 계획| RM
    Core -.->|type: A2A_PROXY, 계획| RA

    subgraph L["LLM Gateway (구현됨)"]
        RL["reactor llm-proxy<br/>사용량 기록"] --> EL["entrypoint llm-proxy<br/>OpenAI 호환 경로만 허용"] --> NL["endpoint llm-openai<br/>provider 키 주입"]
    end

    subgraph M["MCP Gateway (계획)"]
        RM["reactor mcp-proxy"] --> EM["entrypoint mcp"] --> NM["endpoint mcp"]
    end

    subgraph A["A2A Gateway (계획)"]
        RA["reactor a2a-proxy"] --> EA["entrypoint a2a"] --> NA["endpoint a2a"]
    end

    NL --> P1["LLM provider"]
    NM -.-> P2["MCP 서버 (계획)"]
    NA -.-> P3["다른 에이전트 (계획)"]

    classDef planned stroke-dasharray: 5 5
    class RM,EM,NM,RA,EA,NA,P2,P3 planned
```

- MCP와 A2A는 **계획**입니다. API 타입 이름(`MCP_PROXY`, `A2A_PROXY`)만 정해져 있고, 플러그인은 아직 없습니다. 플러그인 이름은 예시입니다.
- **새 용도를 더하는 방법**: 그 타입을 맡는 reactor 하나와, 짝이 되는 entrypoint·endpoint를 플러그인으로 만듭니다. Gateway 핵심과 다른 용도의 플러그인은 바꾸지 않습니다.
- 플랜, 정책, 키 관리, 사용량 기록의 틀은 새 용도에서도 그대로 씁니다. 용도마다 다시 만들지 않습니다.
- 플러그인은 서로 독립된 단위로 로드됩니다. 한 용도의 플러그인을 빼거나 바꿔도 다른 용도는 영향을 받지 않습니다. LLM reactor 플러그인을 빼면 LLM API만 열리지 않고, 일반 API는 계속 동작함을 확인했습니다.

## 4. 요청 한 건의 흐름: LLM Gateway

동작을 확인한 경로입니다. 클라이언트는 OpenAI SDK를 그대로 쓰고 주소만 Gateway로 바꿉니다.

```mermaid
sequenceDiagram
    autonumber
    participant C as 클라이언트 앱
    participant R as reactor llm-proxy
    participant K as API 키 플랜
    participant E as entrypoint llm-proxy
    participant N as endpoint llm-openai
    participant P as LLM provider

    C->>R: POST /v1/chat/completions<br/>Gateway 발급 키
    R->>K: 키 확인
    K-->>R: 플랜·Application 결정 (없으면 401)
    R->>E: 계약 확인
    E-->>R: 허용된 경로, 요청 모델 읽음 (아니면 404)
    R->>N: 호출
    N->>P: provider 키를 넣어 전달
    P-->>N: 응답 + 토큰 사용량
    N-->>R: 응답 그대로, 사용량 전달
    R->>R: 사용량 한 줄 기록<br/>(API, 플랜, Application, 모델, 토큰)
    R-->>C: provider 응답 그대로
```

| 단계 | 확인한 결과 |
|---|---|
| 키 없음 | 401. provider는 호출되지 않고, 기록은 남음 |
| 허용하지 않은 경로(예: 파일 업로드) | 404, OpenAI 형식의 오류 body. provider는 호출되지 않음 |
| provider 오류(예: 500) | 상태와 body를 그대로 전달 |
| provider 연결 실패 | 502 |
| 스트리밍 응답 | 그대로 전달. 스트림의 토큰 사용량 기록은 다음 확장 대상 |

## 5. 이 구조로 얻는 것

| 질문 | 답 |
|---|---|
| 새 AI 용도(MCP, A2A: 계획)를 붙이려면 | reactor·entrypoint·endpoint 플러그인을 더함. 핵심과 기존 용도는 그대로 |
| 새 LLM provider를 붙이려면 | endpoint 플러그인 하나. reactor와 entrypoint, 클라이언트는 그대로 |
| 소비자별 제한이나 규칙을 바꾸려면 | 플랜과 정책을 API 정의에서 바꿈. 코드 변경 없음 |
| provider 키는 어디에 있나 | Gateway의 endpoint 설정에만. 클라이언트에게 가지 않음 |
| 누가 얼마나 썼나 | 요청마다 API, 플랜, Application, 모델, 토큰 수 한 줄 |
| 관리와 운영은 | 별도 control plane이 정의를 배포함. Gateway는 요청 처리에만 집중 |
