# 플러그인을 만드는 규칙

이 Gateway에 reactor, entrypoint, endpoint, 정책 플러그인을 더할 때 지켜야 하는 규칙입니다. 공식 문서가 다루는 것은 정책 플러그인뿐이라, 나머지는 **Gateway 코드에서 확인한 것**입니다. 각 규칙에 출처를 적었습니다.

- 작성일: 2026-12-08
- 기준: APIM 4.14 (`4.14.0-SNAPSHOT`)
- 이 저장소의 예: `llm-proxy` reactor, `llm-proxy` entrypoint, `llm-openai` endpoint, `llm-prompt-guard` 정책 (모두 `gravitee-apim-plugin/` 아래)
- 함께 볼 문서: [v2 LLM Gateway 상세 설계](v2-llm-gateway.md), [저장소 지도](repo-map.md)

## 1. 모든 플러그인에 공통

### 1.1 배포 단위: zip

플러그인은 zip 하나입니다. Gateway가 시작할 때 `plugins/` 디렉터리의 zip을 읽습니다.

```
gravitee-<종류>-<이름>-<버전>.zip
├── <모듈>-<버전>.jar      ← 클래스와 plugin.properties
├── lib/                   ← Gateway에 없는 의존성만
└── schemas/
    └── schema-form.json   ← 설정 스키마 (Console 설정 화면)
```

- zip은 `maven-assembly-plugin`과 `src/main/assembly/plugin-assembly.xml`로 만듭니다. 이 저장소의 네 플러그인은 같은 assembly 파일을 씁니다.
- Gateway에 이미 있는 라이브러리(`gravitee-gateway-api`, `gravitee-policy-api`, Jackson, RxJava, Vert.x)는 `provided`로 둬서 `lib/`에 넣지 않습니다. 넣으면 같은 클래스가 두 클래스 로더에 생깁니다.
- 출처: 공식 문서(정책), 이 저장소의 zip 네 개

### 1.2 `plugin.properties`: 플러그인의 신분증

jar 안 `src/main/resources/plugin.properties`에 둡니다. `${project.version}`, `${project.description}`을 쓰려면 resources 필터링을 켭니다.

| 키 | 필수 | 뜻 |
|---|---|---|
| `id` | 예 | 플러그인 id. API 정의가 이 값으로 플러그인을 가리킴(`"type": "llm-proxy"`, `"policy": "llm-prompt-guard"`). **나중에 바꾸기 어려움**(공식 문서 경고) |
| `name` | 예 | 표시 이름 |
| `version` | 예 | 버전 |
| `description` | 아니오 | 설명 |
| `class` | 예 | Gateway가 만들 클래스. 종류마다 다름(2장) |
| `type` | 예 | 플러그인 종류. `reactor`, `entrypoint-connector`, `endpoint-connector`, `policy` |

- id는 **같은 종류 안에서** 겹치지 않으면 됩니다. 이 저장소의 reactor와 entrypoint는 둘 다 `llm-proxy`이고 함께 동작합니다. 같은 종류에서 겹쳤을 때 어떻게 되는지는 확인하지 않았습니다.
- 출처: 공식 문서(정책), 각 플러그인 핸들러

### 1.3 클래스 로더

- 플러그인마다 클래스 로더가 따로 있습니다. **다른 플러그인의 클래스를 쓸 수 없습니다.** 예: OpenAI 형식 오류 본문을 만드는 클래스가 reactor(`OpenAiBodies`), entrypoint(`OpenAiError`), 정책(`LlmPromptGuardPolicy`)에 따로 있습니다.
- 플러그인끼리는 **실행 컨텍스트의 속성**(`ctx.setAttribute`, `ctx.setInternalAttribute`)으로만 값을 주고받습니다. 속성 이름이 둘 사이의 계약입니다.

### 1.4 설정과 스키마

- 설정은 API 정의의 `configuration`(JSON)으로 옵니다. 플러그인이 설정 클래스로 읽습니다.
- `schemas/schema-form.json`은 Console의 설정 화면을 그립니다. 관리 API가 이 스키마로 설정을 검증하는지는 확인하지 않았습니다. 공식 문서는 빌드 때 스키마를 자동으로 만드는 방법도 소개하지만, 이 저장소는 직접 씁니다.
- 잘못된 설정은 **배포할 때** 실패시킵니다. 엉뚱한 provider로 보내거나 아무것도 막지 않는 것보다 API가 배포되지 않는 편이 낫습니다.
- 설정에 비밀(provider 키 등)이 있으면 오류 메시지와 로그에 설정 내용을 넣지 않습니다.

### 1.5 로그 (공식 문서)

- 실행 컨텍스트가 있으면 `log.info()`를 직접 부르지 말고 `ctx.withLogger(log)`를 씁니다. API id, 애플리케이션 id 같은 값이 로그에 붙습니다.
- 로거는 SLF4J `LoggerFactory` 대신 `NodeLoggerFactory`로 만듭니다. 이 저장소에서는 Lombok `@CustomLog`가 그렇게 합니다.
- 공식 빌드는 `gravitee-archrules-maven-plugin`으로 위 두 규칙을 `verify` 단계에서 검사합니다. 이 저장소의 빌드에 붙어 있는지는 확인하지 않았습니다.
- 프롬프트, 응답 본문, 키는 로그에 남기지 않습니다(이 저장소의 원칙).

## 2. 종류별 규칙

### 2.1 한눈에

| 종류 | `type` | `class`가 가리키는 것 | Gateway가 만드는 방법 | 무엇으로 선택되나 |
|---|---|---|---|---|
| reactor | `reactor` | `ReactorFactory` 구현 | 플러그인 전용 Spring 컨텍스트의 bean. 생성자 인자는 Gateway bean으로 주입 | `canCreate(api)`가 `true`인 팩토리 |
| entrypoint | `entrypoint-connector` | `EntrypointConnectorFactory` 구현 | `PluginConfigurationHelper` 인자 하나인 생성자, 없으면 인자 없는 생성자 | listener의 `entrypoints[].type` = id. API 타입, listener 타입, 모드가 맞아야 함 |
| endpoint | `endpoint-connector` | `EndpointConnectorFactory` 구현 | entrypoint와 같음 | endpoint 그룹의 `type` = id. `supportedApi`, `supportedModes`가 맞아야 함 |
| 정책 | `policy` | 정책 클래스 자체 | `PolicyConfiguration` 인자 하나인 public 생성자, 없으면 인자 없는 생성자 | flow의 `policy` = id |

출처: `DefaultReactorPluginManager`, `DefaultEntrypointConnectorPluginManager`, `DefaultEndpointConnectorPluginManager`, `PolicyPluginFactoryImpl`

### 2.2 reactor

API 하나를 맡아 요청 처리 전체를 조립합니다(entrypoint → 정책 → endpoint → 응답).

- 팩토리는 Spring bean으로 만들어지므로, 생성자에 Gateway의 bean(`PolicyFactoryManager`, `EndpointConnectorPluginManager` 등)을 받을 수 있습니다. `LlmProxyApiReactorFactory`는 기본 V4 팩토리(`DefaultApiReactorFactory`)를 상속합니다.
- **`canCreate`는 맡을 API만 받아야 합니다.** `ReactorFactoryManager`는 받아 주는 팩토리마다 reactor를 만듭니다. 기본 팩토리가 맡는 API(예: `PROXY`)를 함께 받으면 한 API에 reactor가 둘 생깁니다. `llm-proxy`는 V4이고 타입이 `LLM_PROXY`이며 HTTP listener가 있는 API만 받습니다.
- 맡을 API 타입은 API 정의 모델(`ApiType`)에 있어야 합니다. 새 타입이 필요하면 정의 모델을 바꿔야 하고, 관리 API와 Automation API/CRD에도 영향이 갑니다.
- reactor는 공식 문서에 없습니다. 공식 배포에 없는 확장 지점이라 Gateway 버전을 올릴 때 깨질 수 있습니다.

### 2.3 entrypoint

클라이언트 쪽 프로토콜을 맡습니다. 요청을 받아 들이고, 응답을 클라이언트 형식으로 내보냅니다.

- 팩토리는 `supportedApi()`, `supportedListenerType()`, `supportedModes()`를 답하고, `createConnector(deploymentContext, configuration)`에서 커넥터를 만듭니다.
- 설정이 잘못되면 `createConnector`가 오류를 로그로 남기고 `null`을 돌려줍니다. 그러면 API가 배포되지 않습니다.
- 커넥터의 `matches`, `handleRequest`, `handleResponse`가 요청마다 불립니다.
- 공식 문서에는 로그 규칙 외에 아무것도 없습니다.

### 2.4 endpoint

뒤쪽 대상(여기서는 LLM provider)을 부릅니다.

- 팩토리는 `supportedApi()`, `supportedModes()`를 답하고, `createConnector(deploymentContext, configuration, sharedConfiguration)`에서 커넥터를 만듭니다.
- 설정이 두 개입니다. `configuration`은 endpoint마다, `sharedConfiguration`은 그룹 전체에 쓰입니다. 스키마도 둘이라 `schemas/schema-form.json`과 `schemas/sharedConfiguration/schema-form.json`을 둡니다.
- 설정이 잘못됐을 때는 entrypoint와 같이 `null`을 돌려줍니다.
- 공식 문서에는 로그 규칙 외에 아무것도 없습니다.

### 2.5 정책

flow 안에서 요청이나 응답을 보고 바꾸거나 막습니다.

- **설정 클래스**는 `io.gravitee.policy.api.PolicyConfiguration`을 구현하고, **정책 클래스와 같은 패키지에 하나만** 둡니다. Gateway가 그 패키지에서 찾습니다(`PolicyConfigurationClassFinder`). Jackson으로 읽으므로 setter나 Jackson이 쓸 수 있는 필드가 있어야 합니다.
- **정책 클래스**는 설정 하나를 받는 public 생성자를 둡니다. 설정이 없으면 인자 없는 생성자를 둡니다.
- V4 방식은 `HttpPolicy`를 구현합니다. 추상 메서드는 `id()`뿐이고, `onRequest`, `onResponse`, `onMessageRequest`, `onMessageResponse`는 필요한 것만 다시 정의합니다. 반환은 `Completable`입니다.
- 공식 문서의 예제는 옛 방식입니다. `@OnRequest`, `@OnResponse`를 붙이고 `PolicyChain`을 받아서 **반드시** `doNext()`나 `failWith()`를 불러야 합니다. Gateway는 `HttpPolicy`가 아닌 정책을 어댑터로 감싸 실행합니다(`HttpPolicyFactory`). 새 정책은 V4 방식으로 씁니다.
- 요청을 막을 때는 `ctx.interruptWith(new ExecutionFailure(<상태>).key(<진단 키>).message(...))`를 돌려줍니다. 진단 키와 메시지는 Console에 보이므로 운영자가 원인을 알 수 있게 씁니다.
- `plugin.properties`에 정책만의 키가 있습니다(공식 문서).

| 키 | 뜻 |
|---|---|
| `category` | Console에서 묶이는 분류. 기본 `others` |
| `icon` | zip 최상위의 그림 파일 이름(svg 권장) |
| `proxy` | 프록시 API에서 쓸 수 있는 단계. `REQUEST`, `RESPONSE` |
| `message` | 메시지 API에서 쓸 수 있는 단계. `REQUEST`, `RESPONSE`, `MESSAGE_REQUEST`, `MESSAGE_RESPONSE` |

- 공식 문서는 정책 프로젝트를 Maven archetype(`io.gravitee.maven.archetypes:gravitee-policy-maven-archetype`)으로 만들기를 권합니다. 이 저장소는 다른 플러그인과 같은 구조로 직접 만들었습니다.

## 3. 테스트

`gravitee-apim-gateway-tests-sdk`로 실제 Gateway를 띄워 플러그인을 시험합니다.

| 등록할 것 | `AbstractGatewayTest`에서 다시 정의할 메서드 | 만드는 방법 |
|---|---|---|
| reactor | `configureReactors` | 플러그인 객체(`LlmProxyReactorPlugin.INSTANCE`) |
| entrypoint | `configureEntrypoints` | `EntrypointBuilder.build(id, 팩토리 클래스)` |
| endpoint | `configureEndpoints` | `EndpointBuilder.build(id, 팩토리 클래스)` |
| 정책 | `configurePolicies` | `PolicyBuilder.build(id, 정책 클래스)`, 설정이 있으면 `PolicyBuilder.build(id, 정책 클래스, 설정 클래스)` |

- API는 `@DeployApi("/apis/<파일>.json")`으로 배포하고, provider는 WireMock으로 둡니다(`configureApi`에서 endpoint 주소를 WireMock 포트로 바꿈).
- 다른 플러그인 모듈의 클래스를 쓰려면 그 모듈을 `test` 범위 의존성으로 더합니다. 예: reactor 모듈이 entrypoint, endpoint, 정책 모듈에 의존.

## 4. 이 저장소에서 새 플러그인을 더하는 순서

1. 종류의 상위 모듈(`gravitee-apim-plugin/gravitee-apim-plugin-<종류>/`) 아래에 모듈을 만들고, 상위 `pom.xml`의 `<modules>`에 넣습니다.
2. `pom.xml`: Gateway에 있는 의존성은 `provided`, resources 필터링, `maven-assembly-plugin`
3. `src/main/assembly/plugin-assembly.xml`: 다른 플러그인 것을 복사
4. `src/main/resources/plugin.properties`, `schemas/schema-form.json`
5. 단위 테스트, 그다음 Gateway 테스트
6. `mvn -o -q prettier:write -pl <모듈>`, `mvn -o install -pl <모듈> -am`
7. 로컬 Gateway(`scripts/gateway-home`)에서 쓰려면 zip을 `plugins/`에 넣습니다. 관리 API와 함께 시험할 때는 관리 API의 `plugins/`에도 넣습니다(저장소 `AGENTS.md`의 규칙).

## 5. 확인하지 않은 것

- 같은 종류에서 id가 겹칠 때의 동작
- 플러그인을 넣거나 뺀 뒤 Gateway를 다시 시작해야 하는지(이 저장소에서는 늘 다시 시작함)
- 관리 API와 Console에서 이 저장소의 플러그인이 어떻게 보이는지
- archrules 로그 검사가 이 저장소 빌드에서 도는지

## 출처

- 공식 문서 (4.14)
  - [Custom Policies](https://documentation.gravitee.io/apim/guides/developer-contributions/custom-policies)
  - [Policy Maven archetype](https://documentation.gravitee.io/apim/create-and-configure-apis/apply-policies/policy-reference/maven-archetype)
  - [Context-Aware Logging](https://documentation.gravitee.io/apim/plugins/customization/context-aware-logging)
- 코드
  - `DefaultReactorPluginManager`, `ReactorPluginHandler` (reactor)
  - `DefaultEntrypointConnectorPluginManager`, `DefaultEndpointConnectorPluginManager` (connector)
  - `PolicyPluginFactoryImpl`, `PolicyConfigurationClassFinder`, `HttpPolicyFactory` (정책)
