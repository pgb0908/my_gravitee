# Gateway 내부 구조 9: Application · Plan · 구독의 관계

> **한 줄 요약**: **플랜**은 API를 쓰는 조건(인증 방식과 규칙)이고, **Application**은 API를 호출하는 프로그램이다. 둘은 **구독**으로 이어지고, API 키는 Application이 아니라 **구독**에 붙는다. 그래서 요청의 키 하나로 "누가(Application), 어떤 조건으로(플랜)" 부르는지가 함께 정해진다.

[6편](06-plan-security.md)이 보안 체인의 동작을 다뤘다면, 이 편은 그 체인이 다루는 개념들의 관계를 그림으로 정리합니다.

## 1. 등장하는 것

| 개념 | 한 줄 설명 | 예 |
|---|---|---|
| **API** | Gateway가 노출하는 API 하나 | `llm-key-api` (`/llm-key`) |
| **플랜** | API를 쓰는 조건. 인증 방식(보안 정책 하나)과 플랜 전용 규칙(flow) | `free`, `pro` |
| **Application** | API를 호출하는 프로그램 하나. 사람이 아님 | 사내 챗봇, 배치 작업 |
| **구독** | "이 Application이 이 플랜을 쓴다"는 기록. 승인 상태와 기간이 있음 | `chatbot` → `free` |
| **API 키** | 요청에서 구독을 찾는 자격 증명 | `X-Gravitee-Api-Key: ...` |
| 사용자 | Application을 만들고 관리하는 사람. **Gateway는 모름** | 개발자 |

## 2. 관계도

```mermaid
erDiagram
    API ||--o{ PLAN : "가진다"
    PLAN ||--|| SECURITY_POLICY : "인증은 정책 하나로"
    PLAN ||--o{ FLOW : "플랜 전용 규칙"
    APPLICATION ||--o{ SUBSCRIPTION : "신청한다"
    PLAN ||--o{ SUBSCRIPTION : "받는다"
    SUBSCRIPTION }o--o{ API_KEY : "키가 가리키는 구독 (보통 1:1)"
    USER }o--o{ APPLICATION : "만들고 관리 (Gateway 밖)"

    PLAN {
        string id
        string security_type "key-less, api-key, jwt, oauth2, mtls"
        string status "staging, published, deprecated, closed"
        string selectionRule "EL, 선택"
    }
    SUBSCRIPTION {
        string id "요청에서 user-id 속성"
        string application
        string plan
        string status "PENDING, ACCEPTED, PAUSED, REJECTED, CLOSED"
        date startingAt
        date endingAt
    }
    API_KEY {
        string key
        string application
        list subscriptions
        bool paused
        bool revoked
    }
```

읽는 법:
- Application과 플랜은 **직접 이어지지 않습니다.** 둘 사이에 구독이 있습니다.
- Application 하나가 여러 플랜(여러 API의 플랜 포함)을 구독할 수 있고, 플랜 하나에 여러 Application이 구독할 수 있습니다.
- Application이 같은 API의 플랜 여럿을 구독할 수 있는지는 관리 API의 규칙이라 확인하지 않았습니다. Gateway에서는 요청 한 건에 플랜이 **하나만** 적용됩니다(4절).

## 3. 예: LLM API 하나, Application 둘, 플랜 둘

```mermaid
flowchart LR
    subgraph Apps["Application (호출하는 프로그램)"]
        A1["chatbot"]
        A2["batch-job"]
    end

    subgraph Subs["구독 + API 키"]
        S1["sub-1 · ACCEPTED<br/>key: k-chat"]
        S2["sub-2 · ACCEPTED<br/>key: k-batch"]
    end

    subgraph Api["API: llm-key-api (/llm-key)"]
        P1["플랜 free<br/>api-key<br/>flow: 요청 수 제한 작게"]
        P2["플랜 pro<br/>api-key<br/>flow: 제한 크게"]
        F["API flow<br/>(모든 플랜 공통)"]
    end

    A1 --> S1 --> P1
    A2 --> S2 --> P2
    P1 --> F
    P2 --> F
```

- `chatbot`이 `k-chat`으로 부르면 `free` 플랜의 flow와 API flow가 돕니다.
- `batch-job`이 `k-batch`로 부르면 `pro` 플랜의 flow와 API flow가 돕니다.
- 사용량 기록에 `application`과 `plan`이 함께 있으면 "chatbot이 free 등급으로 토큰을 얼마나 썼나"를 알 수 있습니다.

## 4. 요청 한 건에서 키가 플랜과 Application을 정하는 과정

```mermaid
sequenceDiagram
    autonumber
    participant C as chatbot
    participant SC as 보안 체인
    participant SP as 플랜 free<br/>(api-key 보안 정책)
    participant Cache as 구독·키 캐시<br/>(메모리)
    participant Ctx as 실행 컨텍스트
    participant Flow as 플랜 flow → API flow

    C->>SC: POST /llm-key/v1/chat/completions<br/>X-Gravitee-Api-Key: k-chat
    SC->>SP: 플랜을 order()대로 하나씩 시도
    SP->>SP: ① 헤더에서 키 추출
    SP->>SP: ② selectionRule(있으면) 평가
    SP->>Cache: ③ (API, 키, 플랜 free)로 구독 찾기
    Cache-->>SP: sub-1 (application=chatbot, plan=free, 기간 안)
    SP->>Ctx: application=chatbot, user-id=sub-1
    SC->>SP: 처음 통과한 플랜 실행
    SP->>Ctx: plan=free
    SC->>Flow: free의 flow, 그다음 API flow
    Note over SC: 어느 플랜도 통과 못 하면 401,<br/>판별 중 예외면 503
```

남는 속성(6편 2절): `plan`, `application`, `user-id`(구독 id). 키는 Application에 붙은 것이 아니므로, 키 하나로 플랜까지 정해집니다.

## 5. 무엇이 있어야 요청이 통과하나

| 대상 | 통과 조건 | 어디서 확인 |
|---|---|---|
| 플랜 | `published` 또는 `deprecated`. `staging`, `closed`는 배포되지 않음. sharding tag가 있으면 이 노드의 태그와 맞아야 함 | 배포 때 `AbstractApiDeployer` |
| 구독 | `ACCEPTED`만 캐시에 들어감 | sync 때 `SubscriptionCacheService.register` |
| 구독 기간 | 요청 시각이 `startingAt`~`endingAt` 안 | 요청 때 `AbstractSecurityPlan` |
| API 키 | 구독이 `ACCEPTED`이고, 키가 `paused`, `revoked`가 아님 | sync 때 `ApiKeyMapper` |

```mermaid
stateDiagram-v2
    direction LR
    [*] --> PENDING: Application이 신청
    PENDING --> ACCEPTED: 승인 (이때부터 Gateway 캐시에 들어감)
    PENDING --> REJECTED: 거절
    ACCEPTED --> PAUSED: 일시 중지
    PAUSED --> ACCEPTED: 재개
    ACCEPTED --> CLOSED: 종료
    PAUSED --> CLOSED: 종료
```

상태 이름은 repository 모델(`Subscription.Status`)에서 확인했습니다. 상태 사이의 이동은 관리 API가 하는 일이라 이 저장소의 Gateway 코드로는 확인하지 않았습니다. 그림의 화살표는 이름에서 짐작한 일반적인 흐름입니다. Gateway가 보는 것은 "`ACCEPTED`인가" 하나입니다.

## 6. 어디에 저장되나

```mermaid
flowchart LR
    subgraph Mgmt["관리 쪽 (이 Gateway에는 없음)"]
        DB[("DB<br/>API, 플랜, Application,<br/>구독, 키, 사용자")]
    end
    subgraph Local["이 Gateway: local sync"]
        File["apis/*.json<br/>apiEvent(플랜 포함)<br/>subscriptions<br/>apiKeys"]
    end
    subgraph GW["Gateway 메모리"]
        R["reactor<br/>(API·플랜)"]
        SC["SubscriptionCacheService"]
        KC["ApiKeyCacheService"]
    end

    DB -. "repository sync (지금은 안 씀)" .-> GW
    File --> R
    File --> SC
    File --> KC
```

- Gateway는 요청을 처리하는 동안 DB를 보지 않습니다. 모두 메모리 캐시에서 찾습니다.
- Application 자체(이름 말고 멤버, 설명 등)는 Gateway에 오지 않습니다. 구독과 키에 적힌 `application` id와 `applicationName`만 옵니다.
- local sync 파일의 형식은 6편 5절에 있습니다.

## 7. Kong에 빗대면

| Gravitee | Kong | 다른 점 |
|---|---|---|
| Application | Consumer | |
| API 키 | Credential(key-auth) | Kong은 Consumer에, Gravitee는 **구독**에 붙음 |
| 플랜의 `security.type` | Service에 건 인증 플러그인 | |
| 플랜 + 플랜 flow | Consumer Group + 그룹별 플러그인 설정 | Kong 쪽은 버전과 에디션에 따라 다름 |
| 구독 | ACL | Gravitee 구독은 승인 상태와 기간이 있음 |

## 8. 설계할 때 주의할 것

- **keyless 플랜을 함께 두면 키 없는 요청이 그쪽으로 갑니다.** 플랜은 "처음 통과한 하나"이므로, 키를 빠뜨린 요청도 401이 아니라 keyless 플랜으로 처리됩니다. 소비자를 구분해야 하는 API에는 keyless 플랜을 두지 않습니다.
- **keyless 플랜은 구독을 확인하지 않습니다.** 그래서 구독 확인 단계에서는 `application`, `user-id`가 남지 않습니다. 대신 keyless 정책이 채웁니다. gateway-home의 keyless 플랜 요청은 `application=1`로 기록됐습니다([Phase 3 5단계](../plans/llm-gw-phase3/05-usage-log.md)). tests-sdk의 `KeylessPolicy`는 `user-id`에 클라이언트 IP를 넣습니다. 실제 keyless 정책의 `user-id` 값은 확인하지 않았습니다.
- **소비자별 제한은 플랜 flow에 둡니다.** API flow는 모든 플랜에 공통입니다.
- **로컬 파일의 키는 평문입니다.** `apis/*.json`에 실제 키를 쓰면 그대로 남습니다. 실습에서는 `local-demo-key` 같은 의미 없는 값을 썼습니다.

---

근거: 이 저장소의 `AbstractPlan`, `Plan`, `PlanStatus`, `PlanMode`(gravitee-apim-definition v4), `AbstractApiDeployer`(`filterPlanStatus`, `filterShardingTag`), `AbstractSecurityPlan`(`canExecute`, `validateSubscription`), `SubscriptionCacheService.register`, `ApiKeyMapper`, `SubscriptionMapper`, repository 모델 `Subscription.Status`, `ApiKey`. 요청 결과는 gateway-home 2026-12-04 실행분(6편 7절).
