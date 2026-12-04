# Gateway 내부 구조 6: Plan · 보안 체인 · Subscription

> **한 줄 요약**: 보안 체인은 API의 플랜을 **순서대로 시도해 처음 통과한 플랜 하나**를 고르고, 그 플랜이 **plan, application, subscription을 컨텍스트 속성으로 남긴다**. 구독과 API 키는 **메모리 캐시**에서 찾고, local sync에서는 `apis/*.json`의 `subscriptions`, `apiKeys`가 그 출처다. `LLM_PROXY` API에서도 그대로 동작한다.

플랜, Application, 구독, API 키의 관계는 그림과 함께 [9편](09-application-plan.md)에 따로 정리했습니다.

## 1. 보안 체인의 자리

```
organization flow → [보안 체인] → entrypoint.handleRequest → 플랜 flow → API flow → endpoint
```

보안 체인이 먼저 돌기 때문에, 자격 증명이 없는 요청은 entrypoint의 경로 확인보다 먼저 **401**을 받습니다(아래 7절에서 확인).

## 2. 플랜 고르기

| 순서 | 내용 | 코드 |
|---|---|---|
| 1 | 플랜마다 보안 정책(`key-less`, `api-key`, `jwt` 등)으로 보안 플랜을 만듦 | `HttpSecurityPlanFactory`, `SecurityPolicyFactory` |
| 2 | 보안 정책의 `order()`로 정렬 | `AbstractSecurityChain` |
| 3 | 플랜마다 **토큰 추출 → selection rule(EL) → 구독 검증**. 처음 통과한 플랜을 실행 | `AbstractSecurityPlan` |
| 4 | 통과한 플랜이 없으면 **401** `GATEWAY_PLAN_UNRESOLVABLE` | `HttpSecurityChain`(v4) |
| 5 | 플랜 판별 중 예외면 **503** `GATEWAY_PLAN_RESOLUTION_FAILURE` | 같은 곳 |

- 플랜의 보안 타입도 **정책**입니다. v4 `Api.policies()`가 `security.type`을 정책 의존성에 넣습니다. 그래서 keyless 플랜만 써도 `policy-keyless` zip이 필요하고, API Key 플랜에는 `policy-apikey` zip이 필요합니다.
- 통과한 플랜은 다음 속성을 남깁니다. 플랜 flow, 로그, 사용량 기록이 이 값을 씁니다.

| 속성 (`ContextAttributes`) | 실제 키 | EL에서 |
|---|---|---|
| `ATTR_PLAN` | `gravitee.attribute.plan` | `{#context.attributes['plan']}` |
| `ATTR_APPLICATION` | `gravitee.attribute.application` | `{#context.attributes['application']}` |
| `ATTR_SUBSCRIPTION_ID` | `gravitee.attribute.user-id` | `{#context.attributes['user-id']}` |

EL에서 `gravitee.attribute.` 접두어를 빼고 쓸 수 있는 것은 `ContextAttributeMap.get()`이 접두어 없는 키로 못 찾으면 접두어를 붙여 다시 찾기 때문입니다(8편).

## 3. 구독과 API 키는 어디서 오나

| 단계 | 내용 | 코드 |
|---|---|---|
| sync | local sync가 `apis/*.json`의 `apiEvent`, `subscriptions`, `apiKeys`를 읽음 | `LocalSyncFileDefinition`, `LocalApiSynchronizer` |
| 구독 등록 | repository `Subscription` → 런타임 `Subscription`. API id는 `referenceId`가 있으면 그것, 없으면 `api` | `SubscriptionMapper` |
| 키 등록 | repository `ApiKey`의 `subscriptions`에 든 구독을 찾아 API, 플랜, 구독을 붙임. **구독 상태가 `ACCEPTED`이고 키가 `paused`, `revoked`가 아니어야 `active`** | `ApiKeyMapper` |
| 요청 때 | 메모리 캐시에서 찾음. 요청 처리 중 DB 조회 없음 | `SubscriptionCacheService`, `ApiKeyCacheService` |

## 4. 플랜은 어디서 검증하나

플랜을 만들 때의 검증은 관리 API의 일이라 이 Gateway에는 없습니다. local sync는 파일을 그대로 읽습니다. Gateway 안에서는 **배포 때**와 **요청 때** 두 번 확인합니다.

```
[관리 API] 플랜 생성·수정 검증            ← 이 Gateway에는 없음
     │
[배포 때] 이 플랜을 Gateway에 올릴 수 있나
     ├ ① ApiDeployer(v4).filterPlans        상태, sharding tag
     ├ ② PolicyLoader                       보안 타입의 정책 플러그인이 있나
     └ ③ DefaultApiReactor.doStart          보안 플랜 객체를 만들 수 있나
          → createSecurityChain → HttpSecurityPlanFactory.forPlan
     │
[sync 때] 구독과 키 걸러내기                ACCEPTED 구독만 캐시에, 키는 active 여부 계산
     │
[요청 때] 이 요청이 어느 플랜으로 들어오나
     └ ④ HttpSecurityChain(v4) → AbstractSecurityChain.execute
          → 플랜마다 AbstractSecurityPlan.canExecute → 통과한 플랜 execute
```

### 배포 때

| 단계 | 코드 | 확인하는 것 | 실패하면 |
|---|---|---|---|
| ① | `reactive/handlers/api/v4/deployer/ApiDeployer.filterPlans` | `status`가 없으면 버림. `published`, `deprecated`만 남김(`AbstractApiDeployer.filterPlanStatus`). sharding tag가 이 노드와 맞는지(`filterShardingTag`) | 그 플랜만 **조용히 빠짐**(sharding은 debug 로그) |
| ② | `PolicyLoader` | 플랜의 `security.type`(예: `api-key`)이 정책 의존성으로 들어가므로, 그 정책 zip이 있는지 | **API 전체 배포 실패** → 경로 미등록 → 404 |
| ③ | `HttpSecurityPlanFactory.forPlan`(v4), `SecurityPolicyFactory.forPlan`(v4) | `push` 모드면 보안 플랜을 만들지 않음. `security.type`이 비었거나, 만든 정책이 보안 정책이 아니면 null | WARN `This plan will remain unreachable` → **그 플랜만 빠지고** API는 뜸 |

- ③에서 빠진 플랜은 들어올 길이 없어질 뿐, 다른 플랜으로 열리지 않습니다(fail-closed). 다만 남은 플랜 중에 keyless가 있으면 요청은 그쪽으로 처리됩니다.
- 플랜 모델의 `@NotBlank`, `@NotNull` 같은 어노테이션을 Gateway가 검사하는 코드는 찾지 못했습니다. 형식 검증은 관리 API의 몫으로 보입니다.

### sync 때

| 대상 | 조건 | 코드 |
|---|---|---|
| 구독 | `ACCEPTED`인 것만 캐시에 등록 | `SubscriptionCacheService.register` |
| API 키 | 구독이 `ACCEPTED`이고 키가 `paused`, `revoked`가 아니어야 `active` | `ApiKeyMapper` |

### 요청 때

`AbstractSecurityChain.execute`가 배포된 보안 플랜을 `order()` 순서로 시도합니다. 플랜마다 `AbstractSecurityPlan.canExecute`가 다음을 확인합니다.

| 순서 | 확인 | 코드 |
|---|---|---|
| 1 | 자격 증명 추출: 이 보안 타입의 토큰이 요청에 있나, 형식이 맞나 | `extractSecurityToken`(보안 정책별 구현) |
| 2 | selectionRule(EL)이 참인가 | `isApplicableWithValidSubscription` |
| 3 | 구독: (API, 토큰, 플랜)으로 캐시에서 찾고, 구독의 plan이 이 플랜이고 기간(`startingAt`~`endingAt`) 안인가. 통과하면 `application`, `user-id`를 남김. 보안 정책이 구독을 요구하지 않으면(keyless) 건너뜀 | `validateSubscription` → `SubscriptionService.getByApiAndSecurityToken` |
| 4 | 처음 통과한 플랜의 보안 정책을 실행하고 `plan` 속성을 남김 | `AbstractSecurityPlan.execute` |

- 통과한 플랜이 없으면 **401** `GATEWAY_PLAN_UNRESOLVABLE`, 판별 중 예외면 **503** `GATEWAY_PLAN_RESOLUTION_FAILURE`입니다(`AbstractSecurityChain`).
- selectionRule의 평가 오류는 삼키지 않으므로 503 쪽으로 갑니다(fail-closed). 오류를 삼키고 건너뛰는 flow 조건(5편, fail-open)과 반대입니다. 실제로 오류를 내 보지는 않았습니다.
- 401 본문은 기본적으로 `Unauthorized`뿐입니다. 플랜별로 왜 떨어졌는지(토큰 없음, 구독 없음, 만료 등)는 `SecurityChainDiagnostic`이 모읍니다. Gateway 설정 `api.security.verbose401`을 켜면 이 진단이 응답에 드러나는 것으로 보입니다. 설정을 읽는 코드만 봤고 켜 보지는 않았습니다.
- 보안 정책이 무엇을 더 검사하는지는 정책마다 다릅니다. 예를 들어 JWT 서명 검증이 3번 전인지 4번 정책 실행 때인지는 확인하지 않았습니다. API Key는 틀린 키가 401이 되는 것을 실습으로 확인했습니다(7절).

## 5. local sync 파일 예 (실습에 쓴 것)

`apiEvent`의 definition 안 플랜:

```json
"plans": [
  { "id": "apikey-plan", "name": "API Key", "mode": "standard", "status": "published",
    "security": { "type": "api-key", "configuration": {} }, "flows": [] }
]
```

`apiEvent`와 같은 수준의 구독과 키:

```json
"subscriptions": [
  { "id": "sub-demo", "api": "llm-key-api", "plan": "apikey-plan", "application": "app-demo",
    "applicationName": "demo-app", "status": "ACCEPTED", "type": "STANDARD" }
],
"apiKeys": [
  { "id": "key-demo", "key": "local-demo-key", "application": "app-demo",
    "subscriptions": ["sub-demo"], "revoked": false, "paused": false }
]
```

키 값은 로컬 실습용 문자열입니다. 실제 키를 이 파일에 쓰면 평문으로 남습니다.

## 6. 실습 구성 (2026-12-04)

- gateway-home `plugins/`에 Maven Central의 `gravitee-policy-apikey-6.0.2.zip`, `gravitee-policy-transformheaders-5.2.1.zip`을 넣음(sha1 확인).
- `apis/llm-key-api.json`: `llm-api`를 복사해 경로를 `/llm-key`로 바꾸고, 위 플랜·구독·키와 응답 flow 하나를 넣음. flow는 `transform-headers`로 `X-Plan`, `X-Application`, `X-Subscription`, `X-Llm-Model`, `X-Llm-Stream` 헤더에 EL 값을 넣음.
- `apikey` zip에는 플랫폼별 `netty-tcnative` jar가 함께 들어 있어 6MB입니다.

## 7. 결과

| 요청 | 결과 |
|---|---|
| `POST /llm-key/v1/chat/completions`, 키 없음 | **401** `{"message":"Unauthorized","http_status_code":401}` |
| 같은 요청, `X-Gravitee-Api-Key: wrong` | **401** |
| 같은 요청, `X-Gravitee-Api-Key: local-demo-key` | **200**. `X-Plan: apikey-plan`, `X-Application: app-demo`, `X-Subscription: sub-demo`, `X-Gravitee-Client-Identifier: sub-demo`, `X-Llm-Model: qwen2.5:0.5b`, `X-Llm-Stream: false` |
| `POST /llm-key/v1/files`, 키 없음 | **401**. 보안 체인이 entrypoint보다 먼저 |
| `POST /llm-key/v1/files`, 올바른 키 | **404** `path_not_allowed`. API flow의 헤더는 붙지 않음 |

사용량 로그도 남았습니다: `llm.usage api=llm-key-api model=qwen2.5:0.5b prompt_tokens=30 completion_tokens=10 total_tokens=40`. 아직 플랜과 애플리케이션은 이 줄에 없습니다(5단계에서 추가).

## 8. LLM Gateway에 주는 뜻

- **소비자별 사용량 기록은 가능하다.** 보안 체인이 남긴 `plan`, `application`, `user-id`가 endpoint 응답 뒤에도 컨텍스트에 있다. 5단계에서 reactor가 이 값과 `llm.model`, 토큰 수를 한 줄로 남기면 된다.
- keyless 플랜은 자격 증명을 받지 않으므로 소비자를 구분할 근거가 없다. 소비자별로 기록하거나 제한하려면 API Key 같은 플랜이 필요하다. keyless일 때 `application`에 무엇이 들어가는지는 아직 확인하지 않았다.
- 클라이언트의 `X-Gravitee-Api-Key`는 provider로 가지 않는다. `llm-openai`는 `Content-Type`, `Accept`만 보낸다.

---

근거: 이 저장소의 `HttpSecurityChain`(v4), `AbstractSecurityChain`, `AbstractSecurityPlan`, `HttpSecurityPlanFactory`(v4), `SecurityPolicyFactory`(v4), `ApiDeployer`(v4), `AbstractApiDeployer`, `SubscriptionCacheService`, `ContextAttributes`(gravitee-gateway-api 7.2.0-alpha.3, javap), `ContextAttributeMap`, `LocalSyncFileDefinition`, `LocalApiSynchronizer`, `SubscriptionMapper`, `ApiKeyMapper`. 결과는 gateway-home 2026-12-04 실행분.
