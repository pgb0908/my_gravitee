# Gateway 내부 구조 7: Resource

> **한 줄 요약**: resource는 API 정의의 `resources`에 이름을 붙여 선언하는 **API 단위 공유 객체**(캐시, OAuth2 서버 연결 등)다. reactor가 시작할 때 **정책보다 먼저** 만들고 시작하며, 정책은 요청 때 `ResourceManager`에서 **이름으로** 꺼낸다. 플러그인이 없으면 배포가 실패하지만, 만들기나 시작에 실패하면 로그만 남고 API는 배포된다.

## 1. 언제 만들어지나

`DefaultApiReactor.doStart()`의 첫 단계입니다.

```java
// Start resources before
resourceLifecycleManager.start();
policyManager.start();
// Create httpSecurityChain once policy manager has been started.
httpSecurityChain = createSecurityChain();
```

정책이 시작할 때 resource를 찾을 수 있도록 resource가 먼저입니다. API를 내릴 때는 `doStop()`에서 함께 멈춥니다.

## 2. 만들기

| 단계 | 내용 | 코드 |
|---|---|---|
| 선언 읽기 | API 정의의 `resources` 중 `enabled`인 것 | `DefaultResourceManager.initialize()` (v4) |
| 플러그인 찾기 | `type`으로 resource 플러그인을 찾음. **없으면 `IllegalStateException`** | `ResourceLoader.load` |
| 인스턴스 | 플러그인 전용 클래스로더로 클래스를 읽고, 설정 객체와 `DeploymentContext`를 넣어 생성 | 같은 곳 |
| 시작 | 이름 → 인스턴스 표에 넣고 `start()` | `LegacyResourceManagerImpl.doStart()` |

## 3. 실패할 때

| 상황 | 결과 |
|---|---|
| resource 플러그인이 없음 | 예외 → reactor 시작 실패. 정책 플러그인이 없을 때와 같음(5편) |
| 인스턴스 생성 실패(설정 오류 등) | `Unable to create resource` ERROR 로그, `null`을 돌려줌 → **그 resource 없이 API가 배포됨** |
| `start()` 실패 | `Unable to start resource` ERROR 로그 → **계속 진행** |

뒤의 두 경우, 그 resource를 쓰는 정책은 요청 때 resource를 찾지 못합니다. 그때 어떻게 하는지는 정책마다 다릅니다.

## 4. 정책이 resource를 쓰는 방법

- `AbstractReactorFactory`가 API마다 `ResourceManager`를 컨텍스트 컴포넌트로 등록합니다.
- 정책은 `ctx.getComponent(ResourceManager.class).getResource(name, type)`처럼 **설정에 적힌 이름**으로 꺼냅니다.
- reactor도 `resource(name, type)`으로 같은 것을 내줍니다(`DefaultApiReactor`).

## 5. 확인하지 않은 것

gateway-home에는 resource 플러그인이 없어 실제로 띄워 보지 않았습니다. 응답 캐시나 외부 인증 서버를 붙이는 단계(Phase 5)에서 확인합니다.

## 6. LLM Gateway에 주는 뜻

| 기능 | resource로 둘 만한가 |
|---|---|
| 응답 캐시 | 그렇다. 캐시 resource + 캐시 정책 조합이 Gravitee의 기본 방식 |
| provider 연결(HTTP 클라이언트) | 아니다. 지금처럼 endpoint가 가진다. endpoint는 API의 endpoint 수만큼 만들어지고 생명주기도 따로 있다 |
| 토큰 quota 카운터 | 정책 + rate limit 저장소 조합이 Gravitee의 기본 방식이다(`gravitee-policy-quota`, `gravitee-gateway-services-ratelimit`). 확인은 Phase 5에서 |

---

근거: 이 저장소의 `DefaultApiReactor`(`doStart`, `doStop`, `resource`), `DefaultResourceManager`(v4), `LegacyResourceManagerImpl`, `ResourceLoader`, `AbstractReactorFactory`.
