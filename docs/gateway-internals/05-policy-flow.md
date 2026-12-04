# Gateway 내부 구조 5: Policy · Flow

> **한 줄 요약**: flow는 **경로·메서드·EL 조건**으로 고르고, 고른 flow의 step마다 **정책 체인**을 만들어 캐시한다. API가 쓰는 정책 플러그인이 없으면 **배포가 실패**(fail-closed)하지만, 정책이나 flow의 **EL 조건이 오류를 내면 그 정책을 건너뛰고 계속 간다**(fail-open).

3편의 체인에서 "정책 flow(REQUEST/RESPONSE)"라고만 적은 부분의 안쪽입니다. `LLM_PROXY` API도 `DefaultApiReactor`를 그대로 쓰므로 이 편의 내용이 모두 적용됩니다.

## 1. 요청 한 건에서 flow가 실행되는 자리

```
organization flow → 보안 체인(6편) → entrypoint.handleRequest → API 플랜 flow → API flow → endpoint
                                                                  ↑ REQUEST에서 고른 flow를 RESPONSE에서 다시 씀
```

| 체인 | 무엇의 flow | 만드는 곳 |
|---|---|---|
| organization | 환경 전체 공통 flow | `organizationFlowChain` |
| API 플랜 | 보안 체인이 고른 **플랜**의 flow | `FlowChainFactory`(v4) `createPlanFlow` |
| API | API 정의의 `flows` | `FlowChainFactory`(v4) `createApiFlow` |
| internal | 사용자가 정의하지 않는 내부 flow | `forInternalFlow` |

## 2. flow 고르기

`FlowResolverFactory`(v4)가 flow마다 필터를 차례로 적용합니다.

| 필터 | 보는 것 | 코드 |
|---|---|---|
| HTTP selector | 메서드 목록(비어 있으면 모두), 경로 패턴. `EQUALS`면 전체 일치, `START_WITH`면 앞부분 일치. 경로는 `pathInfo`(context path를 뺀 경로) | `HttpSelectorConditionFilter` |
| condition selector | EL 조건이 `true`인지 | `ConditionSelectorConditionFilter` |
| best-match | `flowExecution.mode = BEST_MATCH`면 경로가 가장 구체적인 flow **하나만** 고름. 이때만 조건을 고르는 단계에서 평가 | `BestMatchFlowSelector` |

- 기본 모드(`DEFAULT`)에서는 맞는 flow를 **모두** 순서대로 실행합니다. 조건은 flow 실행 직전에 평가해서, 앞 flow가 바꾼 것을 볼 수 있습니다(`deferredConditionFilter`).
- REQUEST에서 고른 flow 목록은 `flow.<chainId>` 내부 속성에 저장해 두고 RESPONSE에서 다시 씁니다. 응답 단계에서 조건을 다시 평가하지 않습니다.

## 3. 정책 체인

| 단계 | 내용 | 코드 |
|---|---|---|
| 체인 만들기 | flow와 단계(REQUEST/RESPONSE)마다 step 목록으로 체인을 하나 만듦 | `HttpPolicyChainFactory`(v4) |
| 캐시 | 체인을 최대 15개, 1시간 동안 쓰지 않으면 비움. 정책 인스턴스는 요청마다 새로 만들지 않음 | `AbstractPolicyChainFactory`(v4, 위 클래스의 부모) |
| 정책 인스턴스 | 플러그인 클래스를 설정 객체로 생성 | `HttpPolicyFactory` |
| 조건부 step | step에 `condition`이 있으면 `HttpConditionalPolicy`로 감쌈 | `HttpPolicyFactory` |
| 플러그인 로딩 | 배포 때 API가 쓰는 정책 플러그인을 모두 로드. 없으면 `IllegalStateException` | `PolicyLoader`, `AbstractPolicyManager` |

## 4. 실패할 때: 닫히는 곳과 열리는 곳

| 상황 | 결과 | 근거 |
|---|---|---|
| API가 쓰는 정책 플러그인이 없음 | reactor 시작 실패 → 경로 미등록 → **404**. 정책을 건너뛰지 않음 | `PolicyLoader.load` |
| flow의 condition EL이 오류 | 그 **flow를 건너뜀** | `ConditionSelectorConditionFilter`의 `onErrorResumeWith(Maybe.empty())` |
| step의 condition EL이 오류(`ExpressionEvaluationException`) | WARN 로그와 `EXPRESSION_EVALUATION_ERROR` 경고를 남기고 **그 정책을 건너뛰고 계속** | `ExpressionLanguageConditionFilter`의 `onErrorComplete` |
| 그 밖의 예외 | 요청을 중단 | 같은 곳 |

**주의**: 보안에 쓰는 정책(IP 필터, 크기 제한 등)에 조건을 붙이면, 조건식 오류가 곧 그 정책의 우회가 됩니다. 보안 정책에는 조건을 붙이지 않거나, 조건식이 실패할 수 없게 씁니다.

## 5. 정책의 API 타입 선언은 Gateway가 보지 않음

정책 zip의 `plugin.properties`에는 API 타입별 단계 선언이 있습니다.

```properties
# gravitee-policy-transformheaders 5.2.1
http_proxy=REQUEST,RESPONSE
llm_proxy=REQUEST,RESPONSE
```

```properties
# gravitee-policy-apikey 6.0.2
proxy=REQUEST
message=REQUEST
```

이 저장소의 Java 코드에는 `llm_proxy` 같은 키를 읽는 곳이 없습니다. 관리 화면이 정책 목록을 거르는 용도로 보입니다. 실제로 `llm_proxy`를 선언하지 않은 `api-key` 정책도 `LLM_PROXY` API의 플랜 보안으로 동작했습니다(6편).

## 6. gateway-home에서 확인한 것 (2026-12-04)

`LLM_PROXY` API `/llm-key`의 API flow에 `transform-headers`(Maven Central 5.2.1)를 응답 단계로 두고 EL로 헤더를 붙였습니다. 설정과 결과는 [6편](06-plan-security.md)과 [8편](08-el-secret.md)에 있습니다.

- 정책 zip을 `plugins/`에 넣자 `transform-headers [5.2.1] has been loaded`가 찍혔고, API flow가 `LLM_PROXY` API에서도 실행됐습니다.
- entrypoint가 허용 목록 밖이라고 중단한 요청(`POST /v1/files`)에는 이 정책이 붙이는 헤더가 없었습니다. 중단된 요청은 API flow의 응답 단계도 건너뜁니다.

## 7. LLM Gateway에 주는 뜻

| 질문 | 답 |
|---|---|
| rate limit, quota 같은 기능을 정책으로 둘 수 있나 | 있음. `LLM_PROXY`에서도 API flow와 플랜 flow가 그대로 돈다. 다만 **토큰 수**는 응답을 받아야 알 수 있어서, 요청 단계의 정책만으로는 토큰 quota를 막을 수 없다(응답 단계에서 차감, 다음 요청에서 거절하는 구조가 필요) |
| 클라이언트 계약을 정책으로 두면 안 되나 | 정책은 API 정의에서 빠뜨리거나 조건을 붙일 수 있다(4절). entrypoint는 `LLM_PROXY` API에서 늘 실행된다. 계약은 entrypoint에 두는 것이 맞다(3단계 결정 유지) |

---

근거: 이 저장소의 `FlowChainFactory`(v4), `FlowResolverFactory`(v4), `HttpSelectorConditionFilter`, `ConditionSelectorConditionFilter`, `BestMatchFlowSelector`, `HttpPolicyChainFactory`(v4), `AbstractPolicyChainFactory`(v4), `HttpPolicyFactory`, `HttpConditionalPolicy`, `ExpressionLanguageConditionFilter`, `PolicyLoader`. 정책 zip은 Maven Central의 `gravitee-policy-transformheaders` 5.2.1, `gravitee-policy-apikey` 6.0.2(sha1 확인).
