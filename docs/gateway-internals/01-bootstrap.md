# Gateway 내부 구조 1/3: 부트스트랩 (플러그인 로딩)

> **한 줄 요약**: Gateway가 켜질 때 `plugins/*.zip`을 읽어 **"플러그인 id → factory" 표**를 만든다. connector는 아직 없다. connector는 2편(config 배포)에서 이 factory로 만든다.

| 편 | 언제 | 끝나면 생기는 것 |
|---|---|---|
| **1. 부트스트랩** | Gateway 기동 때 1번 | 클래스로더, Spring 컨테이너, **id → factory 표** |
| 2. config 배포 | API 배포 때마다 | API마다 reactor, endpoint마다 connector |
| 3. 요청 처리 | 요청마다 | 요청마다 ctx, `connector.connect(ctx)` |

## 1. 기동 순서

```
bin/gravitee
 └ Bootstrap            lib/ext, lib/ 로 클래스로더를 만들고 GatewayContainer를 그 로더로 올림
    └ GatewayContainer  Spring 컨텍스트 기동
       └ GatewayNode.components() 순서대로 start()
           … ReactorEventListener
           PluginEventListener → PluginRegistry      ← 플러그인 로딩 (이 문서)
           NodeClusterService, NodeCacheService, ServiceManager …
           VertxEmbeddedContainer                    ← HTTP 포트 오픈 (거의 마지막)
```

**포트는 플러그인이 다 올라온 뒤에야 열린다.** 실제 순서는 로그의 `Starting component:` 줄로 확인할 수 있다.

## 2. 알아 둘 바탕 두 가지

**플러그인 zip**: 기동 때 `plugins/.work/<이름>/`에 풀린다.

```
…-llm-openai.jar   클래스 + plugin.properties (id=llm-openai, type=endpoint-connector, class=…Factory)
schemas/           Console 설정 화면용 (실행에는 안 씀)
lib/               플러그인 전용 의존성 (provided 의존성은 안 들어감)
```

**클래스로더**: 플러그인마다 전용 로더가 있고, **모두 Gateway 런타임 로더(`lib/*.jar`)를 부모로** 둔다. 클래스를 찾을 때 부모에게 먼저 묻기 때문에, `gateway-api`, Vert.x 같은 계약은 Gateway의 것을 같이 쓴다. 그래서 플러그인 pom은 이것들을 `provided`로 둔다. 형제 플러그인끼리는 서로의 클래스를 보지 못한다.

## 3. 로딩 흐름 (endpoint 플러그인 기준)

```mermaid
sequenceDiagram
    autonumber
    participant R as PluginRegistryImpl<br/>(plugin-core)
    participant L as PluginEventListener<br/>(plugin-core)
    participant H as EndpointConnector<br/>PluginHandler
    participant M as DefaultEndpointConnector<br/>PluginManager
    participant C as …ClassLoaderFactory

    R->>R: plugins/*.zip 찾기 → .work/에 풀기 → plugin.properties 읽기
    R-)L: 플러그인마다 DEPLOYED, 마지막에 ENDED
    L->>L: 모아 두었다가 ENDED에 정렬
    L->>H: canHandle(type == endpoint-connector) → handle(plugin)
    H->>H: enabled 확인 → 임시 로더 → loadClass → 라이선스 확인
    H->>M: create(래퍼) → register(plugin)
    M->>C: getOrCreateClassLoader(plugin)
    C-->>M: 플러그인 전용 로더 (부모 = 런타임 로더)
    M->>M: loadClass → 리플렉션으로 factory 생성
    M->>M: factories.put(id, factory)
    H->>H: 임시 로더 close()
```

| 구간 | 누가 (어디) | 하는 일 |
|---|---|---|
| ① 찾기 | `PluginRegistryImpl` (gravitee-plugin-core, 외부 jar) | zip을 풀고 플러그인 목록을 만든 뒤, 플러그인마다 `DEPLOYED`, 끝에 `ENDED` 이벤트 발행 |
| ② 나눠 주기 | `PluginEventListener` (gravitee-plugin-core) | `ENDED`를 받으면 정렬해서 `canHandle()`이 맞는 핸들러의 `handle()` 호출 |
| ③ 검사·포장 | `EndpointConnectorPluginHandler` (endpoint-handler 모듈) | `<type>.<id>.enabled` 확인 → 임시 로더로 factory 클래스 확인 → 라이선스 feature 확인 → 래퍼 생성 → 매니저에 등록 요청 |
| ④ factory 생성 | `DefaultEndpointConnectorPluginManager` (endpoint-handler 모듈) | 전용 로더로 클래스를 불러, `(PluginConfigurationHelper)` 생성자 또는 기본 생성자로 생성 → `factories`에 넣음 |

①②는 모든 플러그인에 공통이고, ③④는 플러그인 타입(entrypoint, endpoint, api service)마다 거의 같은 모양으로 한 벌씩 있다. cluster·cache 같은 boot 플러그인은 같은 과정을 `BOOT_DEPLOYED`/`BOOT_ENDED`로 먼저 거친다.

## 4. 짚을 포인트

- **클래스로더는 두 번 만들어진다.** ③의 임시 로더는 확인용이라 등록 뒤 닫는다. ④의 전용 로더는 factory와 connector가 실제로 쓰므로 Gateway가 끝날 때까지 남는다.
- **factory는 Spring 빈이 아니다.** 리플렉션으로 만들고, 생성자로 받을 수 있는 것은 `PluginConfigurationHelper` 하나뿐이다. 필요한 Gateway 부품(Vert.x 등)은 요청 때 `ctx.getComponent()`로 꺼낸다. (reactor, repository 플러그인은 다르다: Spring 자식 컨텍스트로 로드된다.)
- **로드했다고 다 켜지지는 않는다.**

  | 경우 | 결과 |
  |---|---|
  | `<type>.<id>.enabled=false` | 건너뜀 (`Plugin disabled: …`) |
  | 라이선스 feature 없음 | `notDeployedPluginFactories`에만 들어감 (`detected but not activated`) |
  | factory 생성 중 예외 | 오류 로그만 남기고 등록 안 함 |

- **zip을 바꾸면 재시작해야 한다.** 플러그인은 기동 때 한 번만 읽는다.

## 5. 로그로 확인

기본(INFO) 로그에 찍히는 줄입니다.

```
PluginRegistryImpl  - Loading plugins from …/gateway-home/plugins
PluginRegistryImpl  - List of available endpoint-connector:
PluginRegistryImpl  - 	> llm-openai [4.14.0-SNAPSHOT] has been loaded
GatewayNode         - 	Starting component: PluginEventListener
GatewayNode         - 	Starting component: PluginRegistry
PluginEventListener - All plugins have been loaded. Installing...
GatewayNode         - 	Starting component: VertxEmbeddedContainer
```

```bash
grep -E "Loading plugins|has been loaded|All plugins have been loaded|Starting component" \
  ~/java/opensource/gravitee/gateway-home/logs/gravitee.log
```

핸들러 단계의 `Install plugin: …`, `Plugin '…' installed.`는 DEBUG 수준이라, 보려면 `logback.xml`에 `<logger name="io.gravitee.plugin" level="DEBUG"/>`를 추가해야 한다.

## 6. 다음 편으로

2편(config 배포)은 이 표에서 시작한다. API를 배포하면 `DefaultEndpointManager`가 endpoint의 `type`으로 `getFactoryById("llm-openai")`를 불러 factory를 찾고, `factory.createConnector(설정)`으로 connector를 만든다.

---

근거: 이 저장소의 `Bootstrap`, `GatewayNode`, `EndpointConnectorPluginHandler`, `DefaultEndpointConnectorPluginManager`와, gravitee-plugin-core 5.2.0-alpha.1 jar의 `PluginRegistryImpl`, `PluginEventListener`, `AbstractPluginHandler`, `PluginClassLoaderFactoryImpl`(javap). 로그는 gateway-home 2026-12-01 기동분.
