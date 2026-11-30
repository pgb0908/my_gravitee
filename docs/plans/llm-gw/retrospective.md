# Phase 2 회고: llm-openai endpoint 플러그인

- 작성일: 2026-11-30
- 범위: [1~7단계](README.md) (PLAN.md Phase 2)
- 결과물: `llm-openai` endpoint 플러그인(중계, 인증 주입, 경로 허용 목록, 사용량 로그), 테스트 57개, 스모크 스크립트

단계별로 무엇을 바꿨고 무엇이 막혔는지는 각 단계 문서의 "코드 변경 기록"과 "시행착오"에 있습니다. 이 문서는 단계를 넘어서 **알게 된 것**을 주제별로 모읍니다.

## 1. 플러그인은 어떻게 Gateway에 들어오나

- 플러그인은 zip 하나입니다. Gateway는 기동할 때 zip을 `plugins/.work/<이름>/`에 풀고, `plugin.properties`의 `type`과 `class`를 보고 factory를 찾습니다.
- 플러그인은 기동할 때만 읽습니다. zip을 바꾸면 Gateway를 재시작해야 합니다. 반면 `apis/*.json`은 저장하면 바로 재배포됩니다.

### 1-1. 플러그인 종류별 생성 방식

endpoint factory를 만드는 코드는 `DefaultEndpointConnectorPluginManager.register()` 하나입니다.

1. 플러그인 전용 클래스로더로 `plugin.properties`의 `class`를 로드합니다.
2. 생성자 `(PluginConfigurationHelper)`가 있으면 그것으로, 없으면 기본 생성자로 `newInstance`합니다.
3. 만든 factory를 `Map<id, factory>`에 넣습니다.

플러그인에 `@Autowired`, `@Component` 같은 Spring 어노테이션을 붙여도 아무도 읽지 않습니다. factory가 받을 수 있는 것은 `PluginConfigurationHelper` 하나뿐입니다.

| 플러그인 종류 | 만드는 방식 | 확인한 위치 |
|---|---|---|
| endpoint connector | 리플렉션 (`PluginConfigurationHelper` 생성자 또는 기본 생성자) | `DefaultEndpointConnectorPluginManager` |
| entrypoint connector | endpoint와 같음 (코드가 거의 같음) | `DefaultEntrypointConnectorPluginManager` |
| API service | 같음 | `DefaultApiServicePluginManager` |
| policy | 리플렉션. 생성자에 정책 설정 객체를 넣음 | `PolicyPluginFactoryImpl` |
| reactor | **Spring 자식 컨텍스트**를 만들고 그 안에서 factory를 꺼내 등록 | `DefaultReactorPluginManager` (`pluginContextFactory.create(plugin)`) |
| repository, gateway service(sync 등), node cluster·cache | Spring 자식 컨텍스트 | gravitee-plugin-core `AnnotationBasedPluginContextConfigurer` |

**요청을 처리하는 부품**(entrypoint, endpoint, API service, policy)은 Spring 없이 가볍게 만들고, **Gateway 구조를 바꾸거나 오래 사는 부품**(reactor, repository, services)은 Spring에 맡깁니다.

**"Spring 없이"의 뜻**

- connector는 필요한 Gateway 부품을 생성자로 받지 못하고, 실행 중에 `ctx.getComponent(Vertx.class)`처럼 찾아 씁니다. 의존성 주입이 아니라 필요할 때 찾는 방식(service locator)입니다. http-proxy도 `Vertx`, `Configuration`을 이렇게 꺼냅니다.
- **플러그인이 Spring을 모른다는 뜻이지, Gateway에 Spring이 없다는 뜻이 아닙니다.** `ctx.getComponent()`는 먼저 API별 `CustomComponentProvider`(그 API의 `EndpointManager`, `Api` 정의 등)를 보고, 없으면 `SpringComponentProvider`가 메인 컨텍스트에서 `applicationContext.getBean(clazz)`로 꺼냅니다.

| 결과 | 이번에 겪은 것 |
|---|---|
| 테스트용 가짜 부품을 주입할 통로가 없음 | 6단계에서 `UsageRecorder` 주입 대신 logback `ListAppender`로 로그를 확인함 |
| 플러그인을 `new`로 바로 만들 수 있음 | factory 테스트는 Spring 없이 factory를 직접 만듦 |
| 플러그인 의존성이 가벼움 | pom에 Spring이 없음 |
| Phase 6에서 Spring을 걷어내도 영향이 작음 | `ComponentProvider` 뒤의 구현만 바꾸면 됨 |

**Phase 3에 주는 의미**: entrypoint `llm-proxy`는 지금 endpoint와 같은 방식으로 만들면 됩니다. reactor `llm-proxy`는 Spring 자식 컨텍스트에서 만들어지므로, `DefaultApiReactorFactory`가 요구하는 10여 개 의존성을 Spring 주입으로 받을 수 있을 가능성이 큽니다.

### 1-2. 클래스로더 구조

플러그인마다 전용 클래스로더가 있고, 모두 **Gateway 런타임 로더를 부모로** 둡니다. 런타임 로더 위에는 bootstrap 층이 있고, 정책·리소스만은 공유 로더 하나로 묶입니다. 클래스를 고르면 탐색 경로가 표시되는 그림은 [Gravitee 클래스로더 구조](https://claude.ai/artifact/EjAgXx7AHNjtMTSPFnvgdZ)에 있습니다(비공개 페이지).

```
JVM 내장 로더 (java.*)
 └ 앱 로더 ─ bin/gravitee의 -cp: bootstrap jar 하나뿐
    └ ext 로더 ─ lib/ext/*.jar (없으면 비어 있음)
       └ Gateway 런타임 로더 ─ lib/*.jar 약 250개 (Spring, Vert.x, RxJava, Jackson, gateway-api, node, 코어)
          ├ entrypoint·http-proxy 로더
          ├ endpoint·http-proxy 로더
          ├ endpoint·llm-openai 로더          ← 우리 플러그인
          ├ services-sync / repository / node 플러그인 로더 (+ Spring 자식 컨텍스트)
          └ 공유 로더 DefaultClassLoader (빈 1개)
               ├ policy·keyless 로더
               └ resource 로더들
```

| 로더 | 만드는 곳 | 부모 | 읽는 것 |
|---|---|---|---|
| 앱 로더 | JVM (`bin/gravitee`의 `-cp`) | JVM 내장 | bootstrap jar |
| ext 로더 | `Bootstrap.createExtensionClassLoader()` | 앱 로더 | `lib/ext/` |
| Gateway 런타임 로더 | `Bootstrap.createGraviteeClassLoader()`. 스레드 컨텍스트 로더로도 지정 | ext 로더 | `lib/*.jar` |
| 플러그인 로더 (entrypoint·endpoint·API service) | `PluginClassLoaderFactoryImpl` (gravitee-plugin-core) | factory 자신의 로더 = 런타임 로더 | `plugins/.work/<zip>/`의 jar와 `lib/` |
| 플러그인 로더 + Spring (reactor·repository·services) | 같은 factory + `PluginContextFactoryImpl` | 런타임 로더 | 같음 |
| 공유 로더 `DefaultClassLoader` | `ApiHandlerConfiguration.classLoader()` 빈 | 런타임 로더 | 없음. policy·resource 로더에 위임 |
| policy·resource 로더 | `PolicyLoader`, `ResourceLoader` | 공유 로더 | 정책·리소스 zip |

- 플러그인 로더는 `URLClassLoader.newInstance(plugin.dependencies(), parent)`로 만듭니다. `PluginClassLoaderFactory.getOrCreateClassLoader(plugin)`의 기본 구현이 부모로 `getClass().getClassLoader()`(factory를 올린 로더 = 런타임 로더)를 넘깁니다. gravitee-plugin-core jar를 `javap`로 열어 확인했습니다.
- `URLClassLoader`는 **부모 우선**입니다. 클래스를 찾을 때 먼저 부모에게 묻고, 부모에 없을 때만 자기 jar를 봅니다.
- 공유 로더는 반대로 **자기 delegate(policy·resource 로더)를 먼저** 뒤지고, 없으면 부모로 갑니다. delegate의 부모가 다시 공유 로더라서, 무한히 도는 것을 스레드별 `skipSelfForClasses`로 막습니다.

**탐색 예**

| 찾는 클래스 | 경로 | 결과 |
|---|---|---|
| llm-openai가 Vert.x `Buffer` | llm-openai 로더 → 런타임 로더 | `lib/`의 vertx-core에서 찾음. Gateway와 같은 `Class` 객체 |
| llm-openai가 자기 `Usage` | llm-openai 로더 → 런타임 로더(없음) → llm-openai 로더 | 플러그인 jar에서 찾음 |
| llm-openai가 http-proxy의 `HttpConnector` | llm-openai 로더 → 런타임 로더(없음) → llm-openai 로더(없음) | 형제 로더에는 묻지 않음 → `ClassNotFoundException` |
| 정책이 리소스 클래스 | policy 로더 → 공유 로더 → resource 로더 | 리소스 jar에서 찾음 |

### 1-3. 설계 철학: 계약은 부모에, 구현은 각자

모두 **"Gateway 본체를 다시 빌드하지 않고 zip 하나로 기능을 붙인다"**는 목표에서 나옵니다.

1. **계약은 부모가 한 벌만 가집니다.** `HttpEndpointSyncConnector`, RxJava, Vert.x는 런타임 로더에만 있습니다. 플러그인이 같은 클래스를 따로 올리면 이름이 같아도 다른 `Class`가 되어 Gateway가 캐스팅할 때 깨집니다. 그래서 플러그인 pom은 이것들을 `provided`로 둡니다. 부모 우선이라 zip에 넣어도 쓰이지 않고 크기만 커집니다. 3단계에서 `io.vertx.rxjava3...Buffer`가 없었던 것도 Gateway가 가진 Vert.x 5에 맞춰야 했기 때문입니다.
2. **구현은 플러그인끼리 격리합니다.** 형제 로더는 서로를 보지 않고, 각 zip은 자기 `lib/`에 전용 의존성을 담습니다(예: services-sync zip의 `lib/`). 대가는, 부모 우선이라 Gateway가 이미 가진 라이브러리는 플러그인이 다른 버전을 넣어도 Gateway 버전이 쓰인다는 점입니다. 격리는 "새로 추가하는 것"에만 통합니다.
3. **협력해야 하는 것만 묶습니다.** 정책은 리소스(OAuth2 서버, 캐시 등)의 클래스를 직접 써야 하므로, policy·resource 로더만 공유 로더 아래에 모읍니다.
4. **요청 부품은 가볍게, 구조 부품은 Spring으로.** 1-1의 생성 방식 차이가 로더 구조와 맞물립니다.
5. **시작점은 최소, 나머지는 폴더 규칙.** 앱 classpath에는 bootstrap jar 하나만 둡니다. bootstrap이 `lib/`와 `lib/ext/`를 직접 읽어 로더를 만들고 컨테이너 클래스를 그 로더로 올립니다. jar를 폴더에 넣는 것만으로 구성이 바뀌고, 실행 스크립트는 그대로입니다.

**이 저장소에 주는 의미**: Phase 6에서 gravitee-node나 gateway-api를 흡수해도, 기존 플러그인 zip은 런타임 로더에 같은 이름과 시그니처의 클래스가 있어야 동작합니다. PLAN.md가 호환 기간에 패키지명과 시그니처를 바꾸지 않기로 한 이유가 이 구조입니다.

**확인하지 않은 것**: tests-sdk로 테스트할 때의 로더 구성(테스트 classpath에서 플러그인을 어떻게 올리는지)은 보지 않았습니다.

## 2. 설정은 어떻게 connector에 도착하나

`apiKey` 하나가 JSON 파일에서 connector 필드까지 가는 경로입니다. **요청 때가 아니라 API를 배포할 때 한 번** 일어납니다.

```
apis/llm-api.json  (apiEvent → payload 문자열 → definition 문자열)
   │ ① local sync가 파일을 읽어 V4 Api 정의로 역직렬화
   ▼
AbstractEndpointGroup.sharedConfiguration   ← JSON 객체가 "문자열"로 저장됨
   │ ② API 배포: DefaultApiReactor.doStart() → endpointManager.start()
   ▼
DefaultEndpointManager.doStart() → createAndStartEndpoint(group, endpoint)
   │ ③ getSharedConfiguration(): inheritConfiguration에 따라 문자열 하나를 고름
   │ ④ endpointConnectorPluginManager.getFactoryById("llm-openai")
   ▼
LlmOpenAiEndpointConnectorFactory.createConnector(deploymentContext, configuration, sharedConfiguration)
   │ ⑤ PluginConfigurationHelper.readConfiguration(): 문자열 → SharedConfiguration 객체
   │ ⑥ 생성된 Evaluator.evalNow(deploymentContext): 복사본을 만들어 EL/secret 치환
   ▼
new LlmOpenAiEndpointConnector(config, sharedConfig)  →  this.sharedConfiguration
   │ ⑦ 요청마다: connect(ctx) → sharedConfiguration.getApiKey() → Bearer 헤더
```

| 단계 | 일어나는 일 | 코드 위치 |
|---|---|---|
| ① | 파일의 `"sharedConfiguration": {"apiKey": "sk-test"}`(JSON 객체)를 정의 모델은 **문자열** `{"apiKey":"sk-test"}`로 보관합니다(`JsonNode`를 받는 setter가 `toString()`). 플러그인마다 설정 모양이 달라서, 코어는 내용을 모르는 문자열로만 다룹니다 | `AbstractEndpointGroup` 62~72줄 (definition-model) |
| ② | **API 배포 시점**에 reactor가 시작하면서 endpoint manager를 시작합니다 | `DefaultApiReactor` 762줄 |
| ③ | `inheritConfiguration`이 `true`면 **그룹의** `sharedConfiguration`, 아니면 **endpoint의** `sharedConfigurationOverride`를 고릅니다 | `DefaultEndpointManager` 283줄 |
| ④ | endpoint `type`으로 factory를 찾습니다. factory는 기동 때 zip의 `plugin.properties`를 보고 리플렉션으로 만들어 둔 것입니다 | `DefaultEndpointManager` 240줄 |
| ⑤ | 문자열을 설정 클래스로 읽습니다. `null`이면 빈 객체가 나옵니다. 잘못된 JSON이나 모르는 키면 예외가 나고, factory가 `null`을 돌려주며, manager는 그 endpoint를 건너뜁니다 | `LlmOpenAiEndpointConnectorFactory` 54줄 |
| ⑥ | `@ConfigurationEvaluator`로 생성된 클래스가 설정을 **복사**하고(Jackson으로 썼다가 다시 읽음), `apiKey`의 EL과 secret을 치환한 새 객체를 돌려줍니다. `@Secret` 필드라서 secret 접근 권한(`GENERIC`)으로 평가됩니다 | `target/generated-sources/.../LlmOpenAiEndpointConnectorSharedConfigurationEvaluator.java` |
| ⑦ | connector는 이 객체를 필드로 들고 있습니다. 요청마다 다시 읽거나 평가하지 않습니다 | `LlmOpenAiEndpointConnectorFactory` 56줄 |

**`inheritConfiguration: false`이면**

③에서 endpoint의 `sharedConfigurationOverride`를 고릅니다. 키를 그룹에만 넣었다면 이 값은 `null`입니다. ⑤에서 빈 객체가 만들어져 `apiKey`가 `null`이 되고, provider 요청에 `Authorization`이 붙지 않습니다. **오류 없이 조용히 키 없이 동작한다**는 점이 함정입니다.

**이 흐름에서 얻은 것**

- 설정 오류는 요청이 아니라 **배포 때** 드러납니다. 로그에 `Endpoint connector ... cannot be started. Skipped.`가 남고, 요청은 그 endpoint 없이 처리됩니다.
- EL과 secret은 배포 때 **한 번만** 평가됩니다. 키를 바꾸려면 API를 재배포해야 합니다.
- 코어는 설정 내용을 모르고 문자열로만 넘깁니다. 해석은 플러그인 factory가 맡습니다. 그래서 플러그인을 추가해도 코어를 고치지 않습니다.

## 3. RxJava 실행 모델의 함정

- `connect()`는 일을 **조립**해서 `Completable`로 돌려줄 뿐이고, **실행**은 나중에 일어납니다. breakpoint는 조립하는 줄이 아니라 람다 안쪽에 걸어야 실제 동작이 보입니다.
- `ctx.interruptWith()`도 오류를 내보내는 `Completable`입니다. 3단계 체인의 `onErrorResumeNext`는 모든 오류를 502로 바꾸므로, 5단계의 허용 목록 검사를 체인 안에 두면 404 거절이 502로 둔갑합니다. 그래서 검사를 체인 밖 맨 앞에 두었습니다. **검사를 어디에 두느냐가 동작을 바꿉니다.**
- 같은 이유로, 사용량 읽기(`Usage.from`)는 예외를 던지지 않게 만들었습니다. 체인 안에서 예외가 나면 이미 받은 정상 응답이 502로 바뀝니다.

## 4. 응답을 쓰는 법

- Gateway는 `Content-Length`가 없고 `Content-Type`이 `text/event-stream`(또는 gRPC, octet-stream)인 응답을 스트리밍으로 봅니다. 이때 `response.body(buffer)`는 **조용히 무시**되어 클라이언트가 빈 body를 받습니다. `response.chunks(Flowable)`는 두 경우 모두 동작합니다(3단계).
- Gateway가 만드는 오류 응답은 `ExecutionFailureMessageHelper`가 씁니다. `ExecutionFailure.contentType("application/json")`이면 `message`를 JSON 그대로 씁니다. 단, 클라이언트 `Accept`에 `application/json`이나 `*/*`가 있을 때만 그렇고, 아니면 같은 내용이 `text/plain`으로 나갑니다(5단계).

## 5. 보안을 구조로 지키기

- provider로 보낼 헤더를 **허용 목록**(`Content-Type`, `Accept`)으로 정했더니, 4단계의 "클라이언트 `Authorization` 차단"은 구현하기 전부터 이미 되고 있었습니다. 막을 것을 나열하는 방식보다 보낼 것을 나열하는 방식이 안전합니다.
- 비밀값과 입력이 새는 길을 하나씩 막았습니다.

| 길 | 대응 |
|---|---|
| record 기본 `toString()` | `ProviderCall.toString()`을 메서드와 경로만 출력하게 바꿈 (키와 프롬프트 제외) |
| 오류 메시지에 들어가는 클라이언트 경로 | 문자열 이어 붙이기 대신 Jackson으로 JSON 생성 (이스케이프) |
| 로그에 들어가는 모델 이름 | 제어 문자를 `_`로 바꿈 (줄바꿈으로 가짜 로그 줄 만들기 방지) |
| 설정 파일의 키 | 아직 평문. 템플릿에는 넣지 않고, 키를 넣은 파일은 커밋하지 않음 (백로그) |

## 6. 테스트

- `gravitee-apim-gateway-tests-sdk`로 실제 Gateway를 띄우고, WireMock을 가짜 provider로 썼습니다. SDK는 endpoint의 `target` 필드만 바꿔 주므로, `configureApi()`에서 `updateEndpoints`로 `baseUrl`을 WireMock 포트로 바꿨습니다.
- `@GatewayTest`는 `PER_CLASS`라서 **테스트 인스턴스 하나를 클래스 전체가 씁니다.** 필드에 만든 `ListAppender`에 앞선 테스트의 로그가 쌓였습니다(6단계). 테스트마다 새로 만들어야 합니다.
- **의미 있는 RED**를 확인했습니다. 컴파일 오류도 실패이긴 하지만 "동작이 없다"를 확인한 것은 아닙니다. 그래서 배선을 먼저 하고, 원하는 이유로 실패하는지 본 뒤 구현했습니다(4단계).
- 처음부터 통과한 테스트(클라이언트 `Authorization` 미전달)도 지우지 않았습니다. 나중에 누가 헤더 허용 목록을 넓히면 실패해서 알려 줍니다.

## 7. 환경과 도구

- **`/tmp`는 2GB 공유 파티션입니다.** VS Code Java 언어 서버(jdtls)의 임시 폴더가 이곳을 채워서, 임시 폴더를 `/home/gyubong_park/.cache/jdtls-tmp`로 옮겼습니다.
- **디버거**: `DefaultApiReactor`의 긴 메서드 체인 근처나 주석 줄에 breakpoint를 걸면, java-debug가 위치를 계산하다 멈춰 다른 breakpoint까지 동작하지 않았습니다. 실제 코드가 있는 줄에만 겁니다.
- **새 모듈은 언어 서버에 자동으로 등록되지 않습니다.** Maven 빌드는 `target/`만 만듭니다. jdtls는 자기 프로젝트 목록을 따로 가지고 있어서, 새 모듈을 추가한 뒤에는 Ctrl+클릭이 동작하지 않았습니다(로그: `... does not resolve to a ICompilationUnit`).
  - `Java: Clean Java Language Server Workspace`로 다시 가져와야 했습니다.
  - 첫 번째 clean은 가져오는 도중 서버가 다시 뜨면서 끊겼습니다. 64개 프로젝트 중 Java 설정이 붙은 것이 1개뿐이었는데도, 상태 표시줄은 **Java: Ready**였습니다.
  - **"Java: Ready"는 가져오기가 제대로 끝났다는 뜻이 아닙니다.** 확인하려면 jdtls 작업 공간의 `.projects/*/.project`에 `javanature`가 붙은 수를 셉니다. 정상일 때는 47/64입니다(pom만 있는 부모 모듈 17개는 원래 없음).
  - 두 번째 clean은 끝날 때까지 기다려서 정상이 됐습니다.
- **외부 jar의 실제 동작은 `javap`로 확인하는 것이 빠릅니다.** `PluginConfigurationHelper`의 `null` 처리, `ExecutionFailure.contentType()` 존재 여부를 이렇게 확인했습니다.
- **prettier가 코드 모양을 바꿉니다.** 포맷을 돌린 뒤에는 예전에 쓴 문자열 모양을 가정하고 치환하면 안 됩니다(6단계).
- **Maven 로컬 저장소**는 `/home/gyubong_park/java/opensource/gravitee/m2/repository`, JDK는 `/usr/local/jdk-25`입니다.

## 8. 진행 방식에서 잘 된 것과 아쉬운 것

**잘 된 것**

- 단계마다 기능 하나만 붙이고 자동 테스트와 curl로 두 번 검증했습니다. 문제가 생기면 어느 단계인지 바로 좁혀졌습니다(예: 3단계의 빈 스트리밍 body는 curl에서만 드러났고, 바로 회귀 테스트로 옮김).
- 계획과 다르게 한 것을 이유와 함께 적었습니다. `UsageRecorder` 인터페이스를 만들지 않은 이유, API id를 MDC 대신 메시지에 넣은 이유가 그 예입니다. 다음 Phase에서 판단 근거가 됩니다.
- 단계 문서마다 결과, 코드 변경 기록, 시행착오를 같은 순서로 남겼습니다.

**아쉬운 것**

- 개발 환경(디버거, 언어 서버) 문제에 시간이 많이 들었습니다. 증상이 "코드가 이상하다"처럼 보여서, 도구 로그(jdtls `.log`, 프로세스 목록)를 늦게 봤습니다. 도구가 이상하면 도구 로그부터 봅니다.
- MDC로 요청 정보를 로그에 남기는 설정은 찾다가 멈췄습니다. 백로그(PLAN.md Phase 5)에 있습니다.
- 키를 secret provider로 읽는 것은 확인하지 못했습니다. 플러그인 README에도 "지원하지만 아직 시도하지 않음"으로 적었습니다.

## 9. 스스로 확인할 질문

1번의 답은 위 2절에 있습니다. 회고 중에 함께 정리한 "factory는 어떻게 만들어지나", "클래스로더는 어떻게 나뉘나"는 1-1~1-3절에 있습니다. 나머지는 코드를 보면서 답해 보세요. 답은 각 단계 문서의 "결과"와 "시행착오"에 있습니다.

1. ~~`apis/llm-api.json`의 `apiKey`는 어떤 경로를 거쳐 connector의 필드가 되나요? `inheritConfiguration`이 `false`면 무엇이 달라지나요?~~ (2절)
2. 지금 API 정의의 `type`을 `LLM_PROXY`로 바꾸면 어떤 일이 생기나요? 그 이유는 코드의 어디에 있나요?
3. 경로 허용 목록 검사를 `bodyOrEmpty().flatMap(...)` 안으로 옮기면, `POST /llm/v1/files`는 어떤 상태 코드를 받나요? 왜 그런가요?
4. provider가 `text/event-stream`으로 답했는데 `response.body(...)`로 쓰면 클라이언트는 무엇을 받나요? 왜 그런가요?
5. 같은 404 거절이 어떤 클라이언트에게는 `application/json`으로, 어떤 클라이언트에게는 `text/plain`으로 가는 조건은 무엇인가요?
6. 클라이언트가 보낸 `Authorization`이 provider로 가지 않는 이유는 무엇인가요? 이를 지키는 테스트는 무엇이고, 누가 어떤 수정을 하면 그 테스트가 실패하나요?
7. 사용량을 읽다가 예외가 나면 응답이 왜 502로 바뀔 수 있나요? `Usage.from`은 이를 어떻게 막나요?
8. 6단계 Gateway 테스트에서 사용량 로그가 1줄이 아니라 5줄로 잡혔던 원인은 무엇이고, 어떻게 고쳤나요?

## 다음

PLAN.md **Phase 3(통합 LLM Gateway)**: `LLM_PROXY` 타입을 맡는 reactor와 entrypoint 플러그인을 더합니다. 첫 확인은 reactor를 `DefaultApiReactorFactory` 상속으로 만들 수 있는지입니다. 단계 계획은 `docs/plans/`에 새로 씁니다.
