# Gateway 내부 구조 0편: 빌드와 실행 환경 조립

> **한 줄 요약**: 빌드는 **세 단계**다. ⓪ 공개 저장소에 없는 Gravitee 라이브러리를 소스에서 빌드해 `~/.m2`에 넣고(최초 1번), ① 이 저장소의 필요한 모듈만 `mvn install`해서 **jar와 플러그인 zip**을 만들고, ② 그 결과물과 외부 플러그인을 모아 **`gateway-home/`의 `lib/`(jar 254개)와 `plugins/`(zip 8개)**를 채운다. ③ 실행은 1편(부트스트랩)으로 이어진다.

| 편 | 언제 | 끝나면 생기는 것 |
|---|---|---|
| **0. 빌드** | 코드를 고칠 때마다 | `lib/*.jar`, `plugins/*.zip`, `config/`, `apis/` |
| 1. 부트스트랩 | Gateway 기동 때 1번 | 클래스로더, Spring 컨테이너, id → factory 표 |
| 2. config 배포 | API 배포 때마다 | API마다 reactor, endpoint마다 connector, 경로 등록 |
| 3. 요청 처리 | 요청마다 | 요청마다 ctx, `connector.connect(ctx)` |

## 1. 전체 흐름

```mermaid
flowchart LR
    subgraph S0["⓪ 최초 1번: upstream 준비"]
        GH["GitHub 공개 저장소<br/>gravitee-common, gravitee-node,<br/>gravitee-plugin, gravitee-gateway-api …<br/>(고정 커밋)"]
        MC["Maven Central<br/>Vert.x, Netty, Spring, RxJava …<br/>gravitee-parent, policy-keyless"]
    end

    M2[("~/.m2/repository<br/>로컬 Maven 저장소")]
    GH -- "clone → mvn install" --> M2
    MC -- "자동 다운로드" --> M2

    subgraph S1["① gateway-home.sh build"]
        SRC["이 저장소 소스<br/>(product reactor)"]
        MVN["mvn install -DskipTests<br/>-pl 대상 7개 -am<br/>→ 모듈 60개"]
        TGT["각 모듈 target/<br/>*.jar, 플러그인 *.zip"]
        SRC --> MVN --> TGT
    end
    M2 -- "의존성 해석" --> MVN
    MVN -- "install" --> M2

    subgraph S2["② gateway-home.sh assemble"]
        LIB["lib/<br/>bootstrap·container jar<br/>+ 런타임 의존성 252개"]
        PLG["plugins/<br/>zip 8개"]
        CFG["bin/ config/ apis/<br/>(template에서)"]
    end
    TGT -- "cp jar" --> LIB
    M2 -- "dependency:copy-dependencies" --> LIB
    TGT -- "cp zip 5개" --> PLG
    M2 -- "dependency:copy zip 3개" --> PLG

    RUN["③ gateway-home.sh run<br/>bin/gravitee → Bootstrap<br/>(1편으로)"]
    LIB --> RUN
    PLG --> RUN
    CFG --> RUN
```

| 단계 | 명령 | 입력 | 출력 | 빈도 |
|---|---|---|---|---|
| ⓪ upstream 준비 | `fresh-clone-build-prompt.md`의 스크립트 | GitHub 공개 저장소의 고정 커밋 | `~/.m2`의 Gravitee 라이브러리 | 최초 1번, 루트 pom 버전이 바뀔 때 |
| ① build | `scripts/gateway-home/gateway-home.sh build` | 이 저장소 소스 + `~/.m2` | 모듈별 `target/` + `~/.m2`(install) | 코드를 고칠 때마다 |
| ② assemble | `… assemble` | `target/`, `~/.m2`, `template/` | `gateway-home/` | build 뒤마다 |
| ③ run | `… run` | `gateway-home/` | 실행 중인 Gateway | — |

## 2. ⓪ 왜 upstream을 직접 빌드하나

루트 `pom.xml`은 Gravitee 라이브러리의 **개발 중 버전**을 고정해 두었다(`gravitee-gateway-api 7.2.0-alpha.3`, `gravitee-plugin 5.2.0-alpha.1`, `gravitee-node 9.17.0`, `gravitee-common 5.2.2` 등). 이 중 일부는 **Maven Central에 없고 Gravitee 비공개 피드에만** 있다. 그래서 GitHub 공개 저장소의 해당 커밋을 직접 빌드해 `~/.m2`에 설치한다. 대상 목록과 커밋은 저장소 루트의 `fresh-clone-build-prompt.md`에 있다.

## 3. ① build: 무엇이 빌드되나

`gateway-home.sh build`는 **대상 7개**를 지정하고 `-am`(also-make, 의존 모듈도 함께)으로 빌드한다.

```bash
mvn install -DskipTests -pl <대상 7개> -am
```

| 대상 모듈 | 결과물 | 쓰이는 곳 |
|---|---|---|
| `gateway-standalone-bootstrap` | jar | `lib/`: `main()`이 있는 진입점 |
| `gateway-standalone-container` | jar | `lib/`: Spring 컨테이너. **이 모듈의 런타임 의존성 전체가 `lib/`가 된다** |
| `repository-noop` | zip | `plugins/`: DB 없이 실행 |
| `entrypoint-http-proxy` | zip | `plugins/` |
| `endpoint-http-proxy` | zip | `plugins/` |
| `endpoint-llm-openai` | zip | `plugins/`: 우리 플러그인 |
| `gateway-services-sync` | zip | `plugins/`: local sync가 들어 있음 |

`-am` 때문에 실제로는 **60개 모듈**이 의존 순서대로 빌드된다(`mvn -pl … -am validate`의 Reactor Build Order로 확인).

### 내부 모듈 지도 (의존 방향: 아래 → 위)

```mermaid
flowchart BT
    subgraph L0["기반"]
        P["gravitee-apim-parent (pom)<br/>컴파일러·lombok·assembly 설정"]
        DEF["definition-model / -jackson<br/>API 정의 모델"]
        COM["apim-common"]
    end

    subgraph L1["플러그인 핸들러 (매니저·핸들러)"]
        EPH["entrypoint-handler"]
        ENH["endpoint-handler"]
        ASH["apiservice-handler"]
        RPH["reactor-handler"]
    end

    subgraph L2["Gateway 엔진"]
        CORE["gateway-core<br/>(EndpointManager, Invoker)"]
        RCT["gateway-reactor<br/>(Dispatcher, Registry)"]
        POL["policy / flow / resource"]
        SEC["security-core / apikey / keyless / jwt / oauth2"]
        HAPI["handlers-api<br/>(DefaultApiReactor(Factory),<br/>ApiManagerImpl)"]
        ETC["connector, env, http, tcp,<br/>opentelemetry, reporting, platform …"]
    end

    subgraph L3["조립 · 실행"]
        CONT["standalone-container<br/>→ lib/"]
        BOOT["standalone-bootstrap<br/>→ lib/"]
    end

    subgraph L4["플러그인 (zip → plugins/)"]
        SYNC["services-sync"]
        NOOP["repository-noop"]
        HP["entrypoint-http-proxy<br/>endpoint-http-proxy"]
        LLM["endpoint-llm-openai"]
    end

    TSDK["gateway-tests-sdk<br/>(테스트용, 플러그인의 test 의존성)"]

    L0 --> L1 --> L2 --> L3
    L2 --> L4
    L2 --> TSDK
    TSDK -. "test scope" .-> L4
```

| 묶음 | 대표 모듈 (60개 중) | 역할 |
|---|---|---|
| 기반 | `apim`, `apim-parent`, `definition-*`, `apim-common` | 공통 빌드 설정, API 정의 모델 |
| 플러그인 핸들러 | `plugin-entrypoint-handler`, `plugin-endpoint-handler`, `plugin-apiservice-handler`, `plugin-reactor-handler` | 1편의 ③④(핸들러, 매니저). `lib/`에 들어감 |
| Gateway 엔진 | `gateway-core`, `gateway-reactor`, `gateway-handlers-*`, `gateway-policy`, `gateway-flow`, `gateway-security-*` 등 | 2·3편의 주인공. `lib/`에 들어감 |
| 조립·실행 | `gateway-standalone-container`, `gateway-standalone-bootstrap` | `lib/`의 뿌리 |
| 플러그인 | `services-sync`, `repository-noop`, `*-http-proxy`, `endpoint-llm-openai` | zip으로 `plugins/` |
| 테스트 지원 | `gateway-tests-sdk`, `plugin-endpoint-mock` | 플러그인 테스트용. `-am`이 test 의존성까지 따라가서 함께 빌드됨 |
| 덤 | `gamma-definition-model`, `reporter-common`, `repository-api` | 엔진이 의존해서 끌려옴 |

### 모듈 하나가 거치는 단계 (플러그인 기준)

```mermaid
flowchart LR
    V["validate<br/>prettier:check<br/>license:check"] --> C["compile<br/>javac + annotation processor<br/>(lombok, gravitee-plugin-annotation-processors)"]
    C --> G["생성 코드<br/>target/generated-sources/<br/>*ConfigurationEvaluator.java"]
    G --> T["test<br/>(-DskipTests로 실행은 생략,<br/>컴파일은 함)"]
    T --> PK["package<br/>maven-jar-plugin → .jar<br/>maven-assembly-plugin → .zip"]
    PK --> I["install<br/>~/.m2에 jar·zip 복사"]
```

- **validate에서 실패할 수 있다.** prettier 형식이나 라이선스 헤더가 맞지 않으면 컴파일 전에 멈춘다(`gravitee-parent`가 거는 검사).
- **`*ConfigurationEvaluator`는 소스에 없다.** 설정 클래스의 어노테이션을 보고 annotation processor가 컴파일 중에 만든다. 2편 ⑤의 `evalNow`가 이 생성 코드다.
- **zip 구조**는 `src/main/assembly/plugin-assembly.xml`이 정한다: 루트에 플러그인 jar, `schemas/`, `lib/`(compile 범위 의존성만). `gateway-api`나 Vert.x 같은 `provided` 의존성은 zip에 들어가지 않고 `lib/`의 것을 함께 쓴다(1편 클래스로더).

## 4. ② assemble: `gateway-home/`은 어디서 오나

```mermaid
flowchart LR
    subgraph From["출처"]
        TPL["scripts/gateway-home/template/"]
        T1["container·bootstrap<br/>target/*.jar"]
        T2["플러그인 5개<br/>target/*.zip"]
        M["~/.m2"]
    end
    subgraph Home["gateway-home/"]
        BIN["bin/gravitee"]
        CONF["config/gravitee.yml<br/>config/logback.xml"]
        APIS["apis/*.json"]
        LIB["lib/ (jar 254개)"]
        PLUG["plugins/ (zip 8개)"]
    end
    TPL -- "매번 덮어씀" --> BIN
    TPL -- "없을 때만" --> CONF
    TPL -- "비어 있을 때만" --> APIS
    T1 -- "매번 비우고 채움" --> LIB
    M -- "container의 runtime 의존성" --> LIB
    T2 -- "매번 비우고 채움" --> PLUG
    M -- "node cluster·cache 9.17.0<br/>policy-keyless 5.0.0" --> PLUG
```

| 폴더 | 출처 | 갱신 규칙 |
|---|---|---|
| `bin/gravitee` | template (원본 배포본 스크립트) | 매번 복사 |
| `config/` | template | **없을 때만** 복사 → 직접 고친 설정이 유지됨 |
| `apis/` | template (`echo-api.json`, `llm-api.json`) | **비어 있을 때만** 복사 |
| `lib/` | container·bootstrap jar + `dependency:copy-dependencies -DincludeScope=runtime` | 매번 비우고 채움 |
| `plugins/` | 이 저장소 zip 5개 + `~/.m2`의 zip 3개 | 매번 비우고 채움 |

### `plugins/` zip 8개

| zip | 출처 | 없으면 |
|---|---|---|
| `entrypoint-http-proxy`, `endpoint-http-proxy` | 이 저장소 | V4 HTTP API가 동작하지 않음 |
| `endpoint-llm-openai` | 이 저장소 | `/llm`이 503 (2편: factory 없음) |
| `repository-noop` | 이 저장소 | `type: none` 저장소를 못 찾아 기동 실패 |
| `gateway-services-sync` | 이 저장소 | local sync가 없어 API가 배포되지 않음 |
| `node-cluster-plugin-standalone`, `node-cache-plugin-standalone` | `~/.m2` (gravitee-node 9.17.0, ⓪에서 빌드) | `NoClusterManagerException`으로 기동 실패 |
| `policy-keyless` 5.0.0 | Maven Central | Keyless 플랜 API가 배포되지 않음 |

## 5. 외부 모듈 정리

| 분류 | 대표 | 버전 (루트 pom) | 출처 | 어디에 쓰이나 |
|---|---|---|---|---|
| **빌드 설정** | `gravitee-parent` | 25.1.2 | Maven Central | 루트 pom의 parent: prettier, license 검사 |
| | `gravitee-bom` | 9.0.11 | ⓪ 소스 빌드 | 서드파티 버전 정렬 |
| **Gravitee 계약 (API)** | `gravitee-gateway-api` | 7.2.0-alpha.3 | ⓪ | `HttpExecutionContext`, connector 인터페이스. 플러그인은 `provided` |
| | `gravitee-policy-api`, `gravitee-reporter-api`, `gravitee-resource-*-api` | 2.0.0, 3.4.0 … | ⓪ 또는 Central | 정책·리포터·리소스 계약 |
| **Gravitee 런타임 기반** | `gravitee-node-*` (container, vertx, management, license …) | 9.17.0 | ⓪ | Node 생명주기, Vert.x 서버, cluster·cache |
| | `gravitee-plugin-core`, `-api`, `-annotation-processors` | 5.2.0-alpha.1 | ⓪ | 1편의 `PluginRegistryImpl`, `AbstractPluginHandler`, 설정 Evaluator 생성 |
| | `gravitee-common`, `gravitee-expression-language` | 5.2.2, 5.0.1 | ⓪ | 공통 유틸, EL(`evalNow`) |
| **서드파티** | Vert.x | 5.0.12 | Central | HTTP 서버·클라이언트 (`vertx-core`, `vertx-rx-java3`) |
| | Netty | 4.2.x | Central | Vert.x 아래 네트워크 계층 |
| | RxJava | 3.1.12 | Central | `Completable`, `Flowable` (3편 체인) |
| | Spring Framework | 6.2.19 | Central | 컨테이너, 플러그인 자식 컨텍스트 |
| | Jackson | 2.21.x | Central | API 정의, 설정 JSON 파싱 |
| | Logback / SLF4J | 1.5.x | Central | 로그 |
| | OpenTelemetry, Micrometer, Prometheus | — | Central | 트레이싱, 메트릭 |
| **외부 플러그인 zip** | node cluster·cache standalone | 9.17.0 | ⓪ | `plugins/` |
| | `gravitee-policy-keyless` | 5.0.0 | Central | `plugins/` |

`lib/`의 jar 254개 중 Gravitee 것(`gravitee-*`)은 약 80개이고, 나머지는 서드파티다. 서드파티는 Vert.x(17), OpenTelemetry(16), Netty(15) 계열이 가장 많다.

**내부와 외부를 가르는 기준은 소스가 이 저장소에 있느냐다.** 이름이 `gravitee-`로 시작해도 `gravitee-node`, `gravitee-common`, `gravitee-gateway-api`, `gravitee-plugin-*`는 별도 GitHub 저장소에 있는 외부 모듈이다. 이 저장소의 모듈은 64개(기본 프로필)이고, 그중 7개 대상에 필요한 60개만 빌드된다. 빠지는 4개는 `bom`, Gateway Integration Tests, TCP proxy endpoint·entrypoint다.

## 6. 플러그인 의존성과 `provided` scope

플러그인 pom의 의존성은 대부분 `provided`다. 뜻은 **"컴파일할 때는 쓰지만 zip에는 넣지 않는다. 실행 때는 Gateway가 이미 갖고 있다"**이다.

### Maven scope 정리

| scope | 컴파일 | 테스트 | zip `lib/`에 포함 | 실행 때 누가 주나 |
|---|---|---|---|---|
| `compile` (기본값) | O | O | **O** | 플러그인이 직접 가져감 |
| **`provided`** | O | O | **X** | **Gateway(`gateway-home/lib/`)** |
| `runtime` | X | O | O | 플러그인이 직접 가져감 |
| `test` | X | O | X | 필요 없음 |

### llm-openai의 실제 설정

| 의존성 | scope | 이유 |
|---|---|---|
| `gravitee-gateway-api`, `gravitee-common` | provided | Gateway와 주고받는 타입(구현할 factory·connector 인터페이스). `lib/`에 있음 |
| `jackson-databind`, `jackson-annotations`, `hibernate-validator` | provided | `lib/`에 있음 |
| `gravitee-plugin-annotation-processors` | provided | 컴파일 때 `*ConfigurationEvaluator`만 생성 |
| `gravitee-apim-gateway-tests-sdk`, `…-entrypoint-http-proxy` | test | 테스트에서만 씀 |

compile 의존성이 하나도 없어서 zip에는 `lib/`가 없다.

```
gravitee-apim-plugin-endpoint-llm-openai-4.14.0-SNAPSHOT.zip
├── gravitee-apim-plugin-endpoint-llm-openai-4.14.0-SNAPSHOT.jar   (47KB, 우리 코드만)
└── schemas/schema-form.json, schemas/sharedConfiguration/schema-form.json
```

### 왜 반드시 `provided`인가: 클래스로더

JVM은 클래스를 **이름 + 로드한 클래스로더**로 구분한다. 이름이 같아도 로더가 다르면 다른 클래스다.

```mermaid
flowchart TB
    subgraph GW["Gateway 클래스로더 (lib/)"]
        I1["HttpEndpointSyncConnectorFactory<br/>(gateway-api)"]
    end
    subgraph OK["provided: 플러그인 클래스로더"]
        F1["LlmOpenAi...Factory"] -- "인터페이스는 부모에게서" --> I1
    end
    subgraph NG["compile로 넣었다면: 플러그인 클래스로더"]
        F2["LlmOpenAi...Factory"] --> I2["HttpEndpointSyncConnectorFactory<br/>(플러그인 lib/의 사본)"]
    end
```

- **provided**: 플러그인 factory는 Gateway가 가진 **같은 인터페이스**를 구현한다. Gateway가 그 타입으로 다룰 수 있다.
- **compile로 사본을 넣으면**: 이름만 같은 다른 인터페이스가 되어 `ClassCastException`("X cannot be cast to X")이나 `LinkageError`가 난다. 버전이 다르면 `NoSuchMethodError`가 난다.

원칙은 **Gateway와 플러그인이 주고받는 타입은 한 벌만 있어야 하고, 그 한 벌은 Gateway가 가진다**는 것이다. `provided`는 이 원칙을 빌드 설정으로 표현한 것이다.

반대로 **Gateway에 없고 이 플러그인만 쓰는 라이브러리**(예: provider 전용 SDK)는 `compile`로 둔다. 그러면 zip `lib/`에 담겨 이 플러그인의 클래스로더만 쓴다. 다른 플러그인과 버전이 달라도 부딪히지 않는다.

### 플러그인을 만들 때 판단 기준

| 이 의존성이… | scope |
|---|---|
| Gateway와 주고받는 타입 (gateway-api, common) | **provided** |
| `gateway-home/lib/`에 이미 있음 (Jackson, Vert.x, RxJava, Spring …) | **provided** |
| 컴파일 때만 필요 (annotation processor, lombok) | **provided** |
| 이 플러그인만 쓰는 라이브러리 | compile |
| 테스트 전용 | test |

`ls ~/java/opensource/gravitee/gateway-home/lib`로 Gateway가 가진 jar를 확인할 수 있다.

## 7. 짚을 포인트

- **이 브랜치에는 distribution 모듈이 없다.** 원래 `gravitee-apim-distribution`(별도 reactor)이 배포본을 조립하지만, Central에 없는 플러그인 zip 수십 개를 요구해서 지웠다. 그 대신 `gateway-home.sh assemble`이 최소 구성으로 조립한다.
- **`install`까지 해야 한다.** assemble은 `target/`의 jar·zip과 `~/.m2`를 함께 읽는다. IDE에서 `compile`만 하면 `target/`에 jar·zip이 없어 assemble이 멈춘다.
- **코드를 고치면 build → assemble → 재시작.** 플러그인 zip과 `lib/`는 기동 때 한 번만 읽는다(1편). 반면 `apis/*.json`은 local sync가 감시한다(2편, v4 수정 반영은 확인 필요).
- **중단된 빌드 뒤에는 `clean`.** `-T` 병렬 빌드가 중간에 끊기면 오래된 `target/classes`로 컴파일되어, Lombok 문제처럼 보이는 "cannot find symbol"이 날 수 있다.
- **`provided`가 클래스로더 설계와 짝이다.** 플러그인이 `gateway-api`를 `provided`로 두는 것은 빌드 최적화이기도 하지만, 실행 때 부모 로더(`lib/`)의 같은 클래스를 쓰기 위한 것이다(6절, 1편).

## 8. 자주 쓰는 명령

```bash
scripts/gateway-home/gateway-home.sh all                         # 처음: build → assemble → run
scripts/gateway-home/gateway-home.sh build && \
  scripts/gateway-home/gateway-home.sh assemble                   # 코드 수정 후
mvn -pl gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai test   # 플러그인 테스트만
mvn -B -ntp -o -pl <대상> -am validate                             # 무엇이 함께 빌드되는지 (Reactor Build Order)
```

---

근거: 루트 `pom.xml`(parent, 버전 프로퍼티, 프로파일), `gravitee-apim-parent/pom.xml`(assembly·annotation processor 설정), `endpoint-llm-openai`의 `pom.xml`·`plugin-assembly.xml`, `scripts/gateway-home/gateway-home.sh`·`README.md`, `fresh-clone-build-prompt.md`, `mvn -o -pl … -am validate`의 Reactor Build Order(60개), 2026-12-03 기준 `gateway-home/lib`(254개)·`plugins/`(8개) 목록.
