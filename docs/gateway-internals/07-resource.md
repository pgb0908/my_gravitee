# Gateway 내부 구조 7: Resource

> **한 줄 요약**: resource는 **API 하나에 딸린, 이름 붙은 공유 객체**다. 캐시 저장소, 인증 서버 연결처럼 "요청마다 새로 만들기엔 비싸고, 여러 정책이 같이 써야 하는 것"을 API 정의의 `resources`에 한 번 선언해 두면, API가 배포될 때 만들어지고 내려갈 때 정리된다. 정책은 설정에 적힌 **이름**으로 그것을 꺼내 쓴다.

- 근거: 이 저장소의 Gateway 코드, 로컬 Maven 저장소에 있는 resource·정책 플러그인 jar(`gravitee-resource-cache` 3.0.0, `gravitee-resource-oauth2-provider-generic` 6.1.0, `gravitee-policy-cache` 4.0.0, `gravitee-policy-oauth2` 5.3.1)의 스키마, README, 바이트코드.
- gateway-home에는 resource 플러그인이 없어서 **실제로 띄워 보지는 않았습니다**(9절).

## 1. 왜 resource가 따로 있나

OAuth2 토큰 검사를 예로 들어 봅니다. 토큰이 유효한지 확인하려면 인증 서버의 주소, client id·secret, 그리고 그 서버에 붙는 HTTP 클라이언트가 필요합니다.

| 이것을 어디에 두나 | 문제 |
|---|---|
| 정책 설정 안에 | 플랜이 셋이면 같은 주소와 secret을 세 번 적습니다. 정책 인스턴스마다 HTTP 클라이언트를 따로 만듭니다 |
| 요청 처리 중에 매번 만들기 | 요청마다 연결을 새로 맺어 느립니다 |
| **resource로** | API 정의에 **한 번** 적습니다. API가 시작될 때 **한 번** 만들어 연결을 유지하고, 정책들은 이름으로 같은 것을 씁니다 |

정리하면 resource는 **"API 단위로 하나 있는 Spring 빈"**에 가깝습니다. 생명주기가 API와 같고(배포 때 시작, 내릴 때 정지), 이름으로 찾아 씁니다.

### 정책, resource, endpoint 구분

| | 무엇 | 몇 개 | 언제 일하나 | 예 |
|---|---|---|---|---|
| **정책** | 요청·응답에 대해 **동작**함 | flow의 step마다 | 요청마다 | 캐시 정책, OAuth2 정책, prompt-guard |
| **resource** | 정책이 쓰는 **도구·상태** | API에 선언한 수만큼 | API가 떠 있는 동안 내내 | 캐시 저장소, 인증 서버 클라이언트 |
| **endpoint** | 요청을 보낼 **백엔드 연결** | endpoint 정의 수만큼 | invoker가 부를 때 | llm-openai, http-proxy |

resource는 혼자서는 아무 일도 하지 않습니다. **정책이 꺼내 써야** 의미가 있습니다.

## 2. 예시 1: 응답 캐시 (cache resource + cache 정책)

같은 GET 요청에 백엔드를 다시 부르지 않고 캐시에서 답하는 구성입니다.

### API 정의

```json
{
  "resources": [
    {
      "name": "my-cache",
      "type": "cache",
      "enabled": true,
      "configuration": {
        "timeToLiveSeconds": 600,
        "timeToIdleSeconds": 0,
        "maxEntriesLocalHeap": 1000
      }
    }
  ],
  "flows": [
    {
      "name": "cache GET",
      "selectors": [{ "type": "http", "path": "/", "pathOperator": "STARTS_WITH", "methods": ["GET"] }],
      "request": [
        {
          "name": "Cache",
          "policy": "cache",
          "enabled": true,
          "configuration": {
            "cacheName": "my-cache",
            "timeToLiveSeconds": 60,
            "methods": ["GET"],
            "allowRefreshAction": false
          }
        }
      ]
    }
  ]
}
```

- `resources[].name`(`my-cache`)이 정책 설정의 `cacheName`과 **같아야** 연결됩니다. 이름이 resource와 정책을 잇는 유일한 고리입니다.
- `resources[].type`(`cache`)은 resource **플러그인 id**입니다. 정책 id도 `cache`라서 헷갈리기 쉽지만, 플러그인 종류(`type=resource`, `type=policy`)가 달라 서로 다른 플러그인입니다.
- 설정을 두 곳에 나눠 둡니다. **resource 설정은 저장소 자체**(최대 항목 수, 기본 만료)이고, **정책 설정은 이 flow에서 캐시를 쓰는 방식**(어떤 메서드를 캐시할지, 이 항목의 TTL, 키)입니다.

### 배포 때

1. reactor가 시작하면서 `my-cache` resource를 만들고 `start()`합니다. 저장소가 이때 생깁니다.
2. 그다음 정책 관리자가 시작합니다. resource가 **먼저**입니다.

### 요청 때

1. `GET /...` 요청이 `cache GET` flow에 걸립니다.
2. 캐시 정책이 `ctx.getComponent(ResourceManager.class).getResource("my-cache", CacheResource.class)`로 저장소를 꺼냅니다. 못 찾으면 **500으로 요청을 끊습니다**(정책 바이트코드에서 확인).
3. 정책은 지금 invoker(`invoker` 내부 속성)를 `CacheInvoker`로 **감싸서 바꿔 끼웁니다**. 캐시에 있으면 endpoint를 부르지 않고 저장된 응답을 돌려주고, 없으면 원래 invoker로 백엔드를 부른 뒤 응답을 저장합니다.
4. 클라이언트는 `X-Gravitee-Cache: BY_PASS`(캐시 건너뛰기), `REFRESH`(강제 갱신)로 캐시를 조절할 수 있습니다. `REFRESH`는 아무 클라이언트나 백엔드를 다시 부르게 하므로, 공개 API에서는 `allowRefreshAction: false`로 끄는 것을 README가 권합니다.

### API를 내릴 때

reactor가 정지하면서 resource를 `stop()`합니다. 저장된 캐시도 함께 사라집니다.

## 3. 예시 2: OAuth2 토큰 검사 (resource 둘을 쓰는 정책 하나)

플랜의 보안 타입을 `oauth2`로 두고, 토큰 검사는 인증 서버 resource에 맡기며, 검사 결과는 캐시 resource에 담아 두는 구성입니다.

### API 정의

```json
{
  "resources": [
    {
      "name": "my-auth-server",
      "type": "oauth2",
      "configuration": {
        "authorizationServerUrl": "https://auth.example.com",
        "introspectionEndpoint": "/oauth/introspect",
        "introspectionEndpointMethod": "POST",
        "clientId": "gateway",
        "clientSecret": "{#secrets.get('/vault/secret/gateway', 'clientSecret')}"
      }
    },
    {
      "name": "token-cache",
      "type": "cache",
      "configuration": { "timeToLiveSeconds": 300, "timeToIdleSeconds": 0, "maxEntriesLocalHeap": 10000 }
    }
  ],
  "plans": [
    {
      "id": "oauth2-plan",
      "name": "OAuth2",
      "security": {
        "type": "oauth2",
        "configuration": {
          "oauthResource": "my-auth-server",
          "oauthCacheResource": "token-cache",
          "checkRequiredScopes": true,
          "requiredScopes": ["llm:chat"]
        }
      }
    }
  ]
}
```

- `oauthResource` → `my-auth-server`, `oauthCacheResource` → `token-cache`. **정책 하나가 resource 둘을 이름으로** 가리킵니다.
- `clientSecret`처럼 민감한 값은 resource 설정에 한 번만 둡니다. 플랜이 여러 개여도 secret은 여기 하나입니다. 평문 대신 secret 참조를 쓰는 방법은 8편(EL·secret)에 있습니다.
- `type: oauth2`인 resource는 `gravitee-resource-oauth2-provider-generic`(아무 OAuth2 서버나) 플러그인입니다. Gravitee Access Management, Auth0, Entra ID용 플러그인도 같은 `OAuth2Resource` 인터페이스를 구현하므로, **정책 설정을 바꾸지 않고 resource만 바꿔 끼울 수 있습니다.** 이것이 resource를 정책과 떼어 둔 또 하나의 이유입니다.

### 요청 때

1. 보안 체인(6편)이 `oauth2-plan`을 시도합니다. OAuth2 정책이 요청의 `Authorization: Bearer ...` 토큰을 꺼냅니다.
2. `token-cache`에 이 토큰의 검사 결과가 있으면 인증 서버를 부르지 않습니다.
3. 없으면 `my-auth-server` resource의 `introspect(token, ...)`로 인증 서버에 묻고, 결과를 `token-cache`에 넣습니다.
4. 토큰이 유효하고 scope `llm:chat`이 있으면 플랜이 통과합니다.
5. `oauthResource` 이름의 resource가 없으면 **401 `OAUTH2_MISSING_SERVER`**입니다(정책 README).

## 4. 생명주기: 코드로 따라가기

| 순서 | 일 | 코드 |
|---|---|---|
| 1 | API마다 resource 관리자(`DefaultResourceManager`)를 만들어 **컨텍스트 컴포넌트 `ResourceManager`로 등록** | [AbstractReactorFactory](../../gravitee-apim-gateway/gravitee-apim-gateway-handlers/gravitee-apim-gateway-handlers-common/src/main/java/io/gravitee/gateway/reactive/handlers/common/AbstractReactorFactory.java#L88) (handlers-common), [만드는 곳](../../gravitee-apim-gateway/gravitee-apim-gateway-handlers/gravitee-apim-gateway-handlers-common/src/main/java/io/gravitee/gateway/reactive/handlers/common/AbstractReactorFactory.java#L134) |
| 2 | reactor `doStart()`의 **첫 단계**에서 resource 관리자를 시작. 정책 관리자보다 먼저 | [DefaultApiReactor](../../gravitee-apim-gateway/gravitee-apim-gateway-handlers/gravitee-apim-gateway-handlers-api/src/main/java/io/gravitee/gateway/reactive/handlers/api/v4/DefaultApiReactor.java#L743), [LlmApiReactor](../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/LlmApiReactor.java#L591) |
| 3 | API 정의의 `resources` 중 `enabled`인 것을 하나씩 읽음 | [DefaultResourceManager.initialize](../../gravitee-apim-gateway/gravitee-apim-gateway-resource/src/main/java/io/gravitee/gateway/resource/internal/v4/DefaultResourceManager.java#L60) |
| 4 | `type`으로 resource 플러그인을 찾고, 플러그인 전용 클래스로더로 클래스를 읽어, 설정 객체를 넣어 인스턴스를 만듦 | [ResourceLoader.load](../../gravitee-apim-gateway/gravitee-apim-gateway-resource/src/main/java/io/gravitee/gateway/resource/internal/ResourceLoader.java#L65) |
| 5 | 이름 → 인스턴스 표에 넣고 각각 `start()` | [LegacyResourceManagerImpl.doStart](../../gravitee-apim-gateway/gravitee-apim-gateway-resource/src/main/java/io/gravitee/gateway/resource/internal/legacy/LegacyResourceManagerImpl.java#L70) |
| 6 | 요청 때 정책이 `ctx.getComponent(ResourceManager.class).getResource(이름, 타입)`으로 꺼냄. 이름이 없으면 `null`, 이름은 있는데 타입이 다르면(캐시 정책이 OAuth2 resource를 가리킴 등) `IllegalArgumentException` | [LegacyResourceManagerImpl.getResource](../../gravitee-apim-gateway/gravitee-apim-gateway-resource/src/main/java/io/gravitee/gateway/resource/internal/legacy/LegacyResourceManagerImpl.java#L190) |
| 7 | API를 내릴 때 reactor `doStop()`에서 각 resource를 `stop()`하고 클래스로더를 닫음 | [DefaultApiReactor](../../gravitee-apim-gateway/gravitee-apim-gateway-handlers/gravitee-apim-gateway-handlers-api/src/main/java/io/gravitee/gateway/reactive/handlers/api/v4/DefaultApiReactor.java#L940), [LlmApiReactor](../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/LlmApiReactor.java#L670) |

- reactor 자신도 `resource(name, type)`으로 같은 resource를 내줍니다([DefaultApiReactor](../../gravitee-apim-gateway/gravitee-apim-gateway-handlers/gravitee-apim-gateway-handlers-api/src/main/java/io/gravitee/gateway/reactive/handlers/api/v4/DefaultApiReactor.java#L381), [LlmApiReactor](../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/src/main/java/io/gravitee/plugin/reactor/llm/proxy/LlmApiReactor.java#L267)).
- resource는 **API마다 따로**입니다. API 두 개가 같은 이름 `my-cache`를 선언해도 서로 다른 인스턴스입니다.

### resource 플러그인이 갖추는 것

| 부분 | 내용 | 예 (cache) |
|---|---|---|
| `plugin.properties` | `type=resource`, `id`, 구현 `class` | `id=cache`, `class=io.gravitee.resource.cache.NodeCacheResource` |
| 설정 스키마 | API 정의의 `configuration`에 들어갈 필드 | `timeToLiveSeconds`, `timeToIdleSeconds`, `maxEntriesLocalHeap` |
| 구현 클래스 | 종류별 추상 클래스를 상속. 모두 `AbstractConfigurableResource`의 자식이라 `start()`/`stop()`과 `configuration()`을 가짐 | `CacheResource.getCache(ctx)` → `get`/`put`/`evict` |
| 정책이 아는 것 | **종류별 인터페이스만** 앎. 구현은 모름 | 캐시 정책은 `CacheResource`, OAuth2 정책은 `OAuth2Resource`만 앎 |

## 5. 실패할 때

| 상황 | 결과 | 코드 |
|---|---|---|
| `type`에 맞는 resource 플러그인이 설치되지 않음 | `IllegalStateException` → **reactor 시작 실패, API 배포 실패**. 정책 플러그인이 없을 때와 같음(5편) | [ResourceLoader.load](../../gravitee-apim-gateway/gravitee-apim-gateway-resource/src/main/java/io/gravitee/gateway/resource/internal/ResourceLoader.java#L68) |
| 인스턴스 생성 실패(설정 JSON이 스키마와 안 맞음 등) | `Unable to create resource` ERROR 로그 후 `null` → **그 resource 없이 API가 배포됨** | [ResourceLoader.load](../../gravitee-apim-gateway/gravitee-apim-gateway-resource/src/main/java/io/gravitee/gateway/resource/internal/ResourceLoader.java#L101) |
| `start()` 실패(인증 서버에 못 붙음 등) | `Unable to start resource` ERROR 로그 → **계속 진행**. 표에는 남아 있어 정책이 꺼낼 수는 있음 | [LegacyResourceManagerImpl.doStart](../../gravitee-apim-gateway/gravitee-apim-gateway-resource/src/main/java/io/gravitee/gateway/resource/internal/legacy/LegacyResourceManagerImpl.java#L83) |

뒤의 두 경우 **API는 떠 있지만 그 resource를 쓰는 요청은 실패**합니다. 얼마나 실패하는지는 정책이 정합니다.

| 정책 | resource를 못 찾으면 |
|---|---|
| cache | 500으로 요청을 끊음 |
| oauth2 | 401 `OAUTH2_MISSING_SERVER` |

그래서 배포가 성공했다고 resource가 정상이라는 뜻은 아닙니다. 배포 직후 Gateway 로그에서 `Unable to create resource`, `Unable to start resource`를 확인해야 합니다.

## 6. 흔한 실수

| 실수 | 증상 |
|---|---|
| 정책 설정의 이름(`cacheName`, `oauthResource`)과 `resources[].name`이 다름 | 배포는 성공, 요청은 500·401. 이름은 대소문자까지 같아야 함 |
| resource에 `"enabled": false` | `initialize()`가 건너뛰므로 위와 같음 |
| 정책이 다른 종류의 resource 이름을 가리킴(`cacheName`에 OAuth2 resource 이름) | 요청 때 `getResource`가 `IllegalArgumentException`을 던짐 |
| resource 플러그인 zip을 `plugins/`에 넣지 않음 | 배포 실패. 정책 zip만 넣고 resource zip을 빠뜨리기 쉬움(캐시는 `gravitee-policy-cache`와 `gravitee-resource-cache` **둘 다** 필요) |
| resource 설정에 secret을 평문으로 둠 | API 정의를 볼 수 있는 사람이면 누구나 secret을 봄. secret 참조(8편)를 씀 |

## 7. LLM Gateway에 주는 뜻

| 기능 | resource로 둘 만한가 |
|---|---|
| **응답 캐시** | **그렇다.** 2절 구성 그대로입니다. 같은 프롬프트에 provider를 다시 부르지 않아 비용이 줄어듭니다. 다만 캐시 키에 모델과 프롬프트 본문이 들어가야 하고(정책의 `key`는 EL), 스트리밍 응답은 캐시하기 어렵습니다. 의미 캐시(비슷한 프롬프트)는 별도 resource가 필요합니다 |
| **클라이언트 인증(OAuth2·JWT)** | **그렇다.** 3절 구성입니다. API Key 대신 사내 인증 서버 토큰으로 LLM API를 쓰게 할 때 |
| **provider 연결(HTTP 클라이언트)** | **아니다.** 지금처럼 endpoint가 가집니다. endpoint는 endpoint 정의 수만큼 만들어지고, 라우팅과 넘기기(Phase 3.5)가 endpoint 그룹 단위로 동작합니다 |
| **토큰 한도 카운터** | **지금은 아니다.** Phase 3.5에서 리액터 안의 `TokenBudget`(노드 메모리)으로 만들었습니다. 노드 여러 대가 한도를 나눠 써야 하면 공유 저장소가 필요한데, 그때 resource로 둘지 rate limit 저장소(`gravitee-gateway-services-ratelimit`)를 쓸지 정합니다 |

## 8. 이 저장소에서 확인한 것

- Gateway 쪽 생명주기, 실패 처리, 조회 방식: 4절, 5절에 링크한 코드.
- resource와 정책의 설정 필드: 각 플러그인 zip의 `schemas/schema-form.json`.
- 캐시 정책이 resource를 찾고 invoker를 `CacheInvoker`로 바꿔 끼움, resource가 없으면 500: `CachePolicy` 바이트코드(`javap`).
- OAuth2 정책이 `OAuth2Resource`와 `CacheResource`를 이름으로 찾음: `Oauth2Policy` 바이트코드. 오류 키 `OAUTH2_MISSING_SERVER`: 정책 README.

## 9. 확인하지 않은 것

- **실제로 띄워 보기.** gateway-home에는 resource 플러그인이 없어, 2절과 3절 구성을 Gateway에 올려 보지 않았습니다. 응답 캐시나 외부 인증을 붙이는 단계(Phase 5)에서 확인합니다.
- **캐시 정책 README와 Gateway 동작의 차이.** README는 "캐시 resource가 없거나 잘못 설정되면 API가 배포되지 않는다"고 합니다. 그런데 Gateway 코드상 **플러그인이 없을 때만** 배포가 실패하고, 설정이 잘못돼 생성에 실패하면 resource 없이 배포됩니다(5절). 정책 쪽에 배포를 막는 별도 검사가 있는지는 확인하지 않았습니다.
- cache resource가 노드 사이에 캐시를 나누는지. README는 Hazelcast 기반이라고 하지만, 구현 클래스 이름은 `NodeCacheResource`입니다. 단일 노드인 지금은 상관없습니다.
