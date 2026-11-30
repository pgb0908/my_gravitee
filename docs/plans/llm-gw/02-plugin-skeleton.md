# 2단계: llm-openai 플러그인 뼈대

## 목표

LLM 기능은 하나도 없이, **플러그인이 Gateway에 꽂혀서 config를 받고 요청을 처리하는 경로**만 확인합니다. `connect()`는 고정 응답만 돌려줍니다.

이 단계가 끝나면 "zip 로딩 → `plugin.properties` → factory → config 역직렬화 → connector → `connect()`"가 실제로 도는 것을 압니다. 이후 단계는 `connect()` 안만 바꾸면 됩니다.

## 만들 것

```
gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai/
├── pom.xml                       ← http-proxy pom을 본떠서. annotation processor와 assembly 포함
├── src/main/assembly/plugin-assembly.xml
├── src/main/resources/
│   ├── plugin.properties         ← id=llm-openai, type=endpoint-connector, class=...Factory
│   └── schemas/
│       ├── schema-form.json                      ← configuration 스키마 (baseUrl)
│       └── sharedConfiguration/schema-form.json  ← sharedConfiguration 스키마 (이 단계에서는 빈 object)
└── src/main/java/io/gravitee/plugin/endpoint/llm/openai/
    ├── LlmOpenAiEndpointConnectorFactory.java     ← HttpEndpointSyncConnectorFactory 구현
    ├── LlmOpenAiEndpointConnector.java            ← HttpEndpointSyncConnector 상속
    └── configuration/
        ├── LlmOpenAiEndpointConnectorConfiguration.java        ← baseUrl
        └── LlmOpenAiEndpointConnectorSharedConfiguration.java  ← 이 단계에서는 필드 없음
```

바꿀 곳은 다음과 같습니다.

- `gravitee-apim-plugin/gravitee-apim-plugin-endpoint/pom.xml`의 `<modules>`에 새 모듈을 추가합니다.
- `scripts/gateway-home/gateway-home.sh`의 `repo_plugins`에 새 모듈을 추가합니다.
- `scripts/gateway-home/template/apis/llm-api.json`을 추가합니다. 경로는 `/llm`, endpoint `type`은 `llm-openai`입니다.

## 먼저 쓸 테스트

| # | 테스트 | 종류 |
|---|---|---|
| 1 | `{"baseUrl":"http://localhost:11434"}`를 넣으면 connector가 만들어지고, 설정의 `baseUrl`이 그 값이다 | factory 단위 테스트 |
| 2 | 설정 JSON이 잘못되면 factory가 `null`을 돌려준다 (http-proxy factory와 같은 동작) | factory 단위 테스트 |
| 3 | `llm-openai` endpoint로 배포한 API에 요청하면 200과 고정 body가 돌아온다 | Gateway 테스트 (tests-sdk) |

Gateway 테스트는 `AbstractGatewayTest`를 상속하고, 새 플러그인을 이렇게 등록합니다. integration-tests의 `ClientAbortPropagationV4IntegrationTest`가 같은 방식을 씁니다.

```java
@Override
public void configureEndpoints(Map<String, EndpointConnectorPlugin<?, ?>> endpoints) {
    endpoints.putIfAbsent("llm-openai", EndpointBuilder.build("llm-openai", LlmOpenAiEndpointConnectorFactory.class));
}
```

API 정의는 `@DeployApi("/apis/llm-api.json")`로 테스트 리소스에서 읽습니다.

## 구현 메모

- factory 생성자는 `PluginConfigurationHelper`를 받습니다. 플러그인 매니저가 이 생성자를 찾아 리플렉션으로 호출합니다(`DefaultEndpointConnectorPluginManager`). Spring 빈이 아닙니다.
- 설정 클래스에 `@ConfigurationEvaluator(attributePrefix = "gravitee.attributes.endpoint.llmOpenai")`를 붙이면 컴파일할 때 `*ConfigurationEvaluator`가 생성됩니다. factory에서 `evalNow(deploymentContext)`로 EL과 secret을 치환합니다.
- `supportedModes()`는 `REQUEST_RESPONSE` 하나입니다.
- 고정 응답 예: 상태 200, `Content-Type: application/json`, body `{"object":"llm-openai.stub"}`.

## gateway-home 확인

```bash
scripts/gateway-home/gateway-home.sh build      # 새 모듈 포함
scripts/gateway-home/gateway-home.sh assemble   # plugins/에 llm-openai zip이 들어가는지 확인
scripts/gateway-home/gateway-home.sh run
curl -i http://localhost:28082/llm/v1/chat/completions -d '{}'
```

- [x] `gateway-home/plugins/`에 `gravitee-apim-plugin-endpoint-llm-openai-*.zip`이 있음
- [x] 기동 로그에 `llm-openai` 플러그인이 로드된 기록이 있음
- [x] curl이 고정 body를 돌려줌
- [ ] (선택) 디버거로 factory의 `createConnector`에서 `configuration` 문자열을 확인함

`assemble`은 이미 있는 `apis/`를 덮어쓰지 않습니다. 기존 home에는 `llm-api.json`을 직접 복사하세요.

## 완료 기준

- [x] 테스트 1~3 통과
- [x] 위 gateway-home 확인 항목 통과
- [x] 기존 `/echo` API가 그대로 동작함

## 열린 질문

- Gateway 테스트를 **플러그인 모듈 안**에 둘지, `gravitee-apim-gateway-integration-tests`에 둘지. tests-sdk가 이미 http-proxy와 mock endpoint 플러그인에 의존하므로, 새 플러그인 모듈이 tests-sdk를 test scope로 쓰는 것은 순환이 아닙니다. 다만 Maven reactor 순서에서 문제가 나는지는 이 단계에서 확인합니다. 우선 플러그인 모듈 안을 기본안으로 합니다. integration-tests 모듈은 VS Code 가져오기에서 제외해 두었습니다.

## 결과

2026-11-30 완료.

**테스트** (`mvn -pl gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai test`, 10개 통과)

| 테스트 클래스 | 내용 |
|---|---|
| `LlmOpenAiEndpointConnectorFactoryTest` | PROXY API, REQUEST_RESPONSE 모드 지원 / `baseUrl`이 설정 객체로 들어감 / `null`, 빈 문자열, 공백, JSON 아님, 모르는 키, 빈 `baseUrl`, 공백 `baseUrl`이면 `null` (7가지) |
| `LlmOpenAiEndpointConnectorGatewayTest` | tests-sdk로 Gateway를 띄우고 `POST /llm/v1/chat/completions` → 200, `application/json`, 고정 body |

RED 단계에서 Gateway 테스트는 **503**으로 실패했습니다. factory가 `null`을 주면 Gateway가 그 endpoint를 건너뛰고, 보낼 곳이 없어서 503을 냅니다. 설정이 잘못된 API를 배포하면 운영에서도 이렇게 보입니다.

**gateway-home**

- `plugins/`에 `gravitee-apim-plugin-endpoint-llm-openai-4.14.0-SNAPSHOT.zip`이 들어감. zip 안에는 jar와 `schemas/schema-form.json`뿐입니다(의존성이 모두 `provided`).
- 기동 로그: `PluginRegistryImpl - > llm-openai [4.14.0-SNAPSHOT] has been loaded`
- 배포 로그: `Initializing service io.gravitee.plugin.endpoint.llm.openai.LlmOpenAiEndpointConnector`, `API id[llm-api] ... has been deployed`
- `curl -i http://localhost:28082/llm/v1/chat/completions -d '{}'` → `200`, `{"object":"llm-openai.stub"}`
- `/echo/`, `/llm-baseline/v1/models`도 그대로 200

**계획과 달라진 점**

- **sharedConfiguration 클래스와 스키마는 만들지 않았습니다.** 이 단계에서 쓸 필드가 없어서, `apiKey`가 생기는 4단계에서 만듭니다. factory는 `sharedConfiguration` 인자를 아직 무시합니다.
- **`hibernate-validator`(provided) 의존성이 필요했습니다.** `@ConfigurationEvaluator`로 생성되는 Evaluator가 이 라이브러리를 import합니다. http-proxy pom에 있던 이유가 이것입니다.
- 열린 질문의 답: Gateway 테스트를 **플러그인 모듈 안**에 두는 방식이 문제없이 동작했습니다. tests-sdk와 entrypoint http-proxy를 test scope로 추가했습니다.

빌드와 gateway-home 반영에서 겪은 문제는 아래 "시행착오"에 정리했습니다.

## 코드 변경 기록

커밋: `117767254b` feat: add the llm-openai endpoint plugin skeleton (13개 파일, +507줄)

`<모듈>` = `gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai`

**새 모듈**

| 파일 | 내용 |
|---|---|
| `<모듈>/pom.xml` | 부모는 `gravitee-apim-plugin-endpoint`. 의존성은 모두 `provided`(`gravitee-gateway-api`, `gravitee-common`, `gravitee-plugin-annotation-processors`, Jackson, `hibernate-validator`). 테스트용으로 `gravitee-apim-gateway-tests-sdk`, `gravitee-apim-plugin-entrypoint-http-proxy`. `maven-assembly-plugin`으로 zip 생성 |
| `<모듈>/src/main/assembly/plugin-assembly.xml` | zip 구성: 플러그인 jar + `schemas/`. http-proxy 것에서 `images/` 항목만 뺌 |
| `<모듈>/src/main/resources/plugin.properties` | `id=llm-openai`, `type=endpoint-connector`, `class=...LlmOpenAiEndpointConnectorFactory` |
| `<모듈>/src/main/resources/schemas/schema-form.json` | endpoint `configuration`의 스키마. `baseUrl`(필수, EL 지원) |
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/``configuration/LlmOpenAiEndpointConnectorConfiguration.java` | 설정 클래스. `baseUrl` 필드 하나. `@ConfigurationEvaluator`로 Evaluator 생성 |
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/``LlmOpenAiEndpointConnectorFactory.java` | `HttpEndpointSyncConnectorFactory` 구현. 설정 JSON을 읽고 Evaluator로 EL을 치환해 connector를 만듦. 설정이 잘못되면 ERROR 로그를 남기고 `null` |
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/``LlmOpenAiEndpointConnector.java` | `HttpEndpointSyncConnector` 상속. `id()` = `llm-openai`, `REQUEST_RESPONSE` 모드. 생성자에서 `baseUrl`이 비었으면 거절. `connect()`는 고정 응답(200, `{"object":"llm-openai.stub"}`) |
| `<모듈>/src/test/java/io/gravitee/plugin/endpoint/llm/openai/``LlmOpenAiEndpointConnectorFactoryTest.java` | factory 단위 테스트 9개 |
| `<모듈>/src/test/java/io/gravitee/plugin/endpoint/llm/openai/``LlmOpenAiEndpointConnectorGatewayTest.java` | tests-sdk로 Gateway를 띄워 `/llm` 요청이 고정 응답을 받는지 확인 |
| `<모듈>/src/test/resources/apis/llm-api.json` | 테스트용 API 정의(경로 `/llm`, endpoint `llm-openai`) |

**기존 파일 수정**

| 파일 | 변경 |
|---|---|
| `gravitee-apim-plugin/gravitee-apim-plugin-endpoint/pom.xml` | `<modules>`에 `gravitee-apim-plugin-endpoint-llm-openai` 한 줄 추가 |
| `scripts/gateway-home/gateway-home.sh` | `repo_plugins`에 새 모듈 한 줄 추가. `assemble` 때 zip을 `plugins/`에 넣음 |
| `scripts/gateway-home/template/apis/llm-api.json` | 새 템플릿. `echo-api.json`과 같은 `apiEvent` 감싸기 형식. 경로 `/llm`, endpoint `llm-openai`, `baseUrl` `http://127.0.0.1:11434` |

저장소 밖에서는 `gateway-home/plugins/`에 zip을 넣고(`assemble`), `gateway-home/apis/`에 `llm-api.json`을 복사했습니다.

## 시행착오

### 1. 본보기 선택: mock 대신 http-proxy

- **상황**: 같은 폴더의 `endpoint-mock` 플러그인이 파일 수가 적어서 뼈대의 본보기로 좋아 보였습니다.
- **원인**: mock의 factory는 `HttpEndpointAsyncConnectorFactory`(메시지 API용, QoS 지원)를 구현합니다. 우리가 만드는 것은 HTTP 요청-응답(PROXY) API용 `HttpEndpointSyncConnectorFactory`입니다.
- **해결**: 계약이 같은 `endpoint-http-proxy`를 본보기로 삼았습니다. 다만 http-proxy의 pom에서 공통 설정 스키마를 합치는 플러그인(`gravitee-plugin-common-configurations-maven-plugin`)처럼 지금 필요 없는 부분은 가져오지 않았습니다.

### 2. JAVA_HOME 경로가 없음

- **증상**: `mvn` 실행이 `The JAVA_HOME environment variable is not defined correctly`로 바로 실패했습니다.
- **원인**: `gateway-home.sh`가 기본값으로 찾는 SDKMAN 경로(`~/.sdkman/candidates/java/25.0.4-tem`)를 그대로 썼는데, 이 서버에는 그 경로가 없습니다.
- **해결**: 이 서버의 JDK 25는 `/usr/local/jdk-25`입니다. Maven을 돌릴 때 `export JAVA_HOME=/usr/local/jdk-25`를 씁니다.

### 3. 로컬 Maven 저장소가 `~/.m2/repository`가 아님

- **증상**: `gravitee-gateway-api` jar의 API 시그니처를 `javap`로 보려고 `~/.m2/repository`를 찾았는데 없었습니다.
- **원인**: `~/.m2/settings.xml`의 `localRepository`가 `/home/gyubong_park/java/opensource/gravitee/m2/repository`로 바뀌어 있습니다.
- **해결**: 실행 중인 home의 `gateway-home/lib/gravitee-gateway-api-7.2.0-alpha.3.jar`로 `javap`를 돌려 `HttpBaseResponse.status/headers`, `HttpPlainResponse.body(Buffer)`, `HttpEndpointSyncConnector`의 메서드를 확인했습니다.

### 4. 라이선스 헤더 검사에서 빌드 실패

- **증상**: 첫 테스트 실행이 컴파일도 하기 전에 `license-maven-plugin ... Some files do not have the expected license header`로 실패했습니다.
- **원인**: 루트 pom이 모든 모듈의 파일에 Apache 라이선스 헤더가 있는지 검사합니다. 새로 만든 파일 일부에 헤더가 없었습니다.
- **해결**: 저장소 도구로 헤더와 포맷을 맞췄습니다. 새 파일을 만들 때마다 먼저 이 명령을 돌립니다.
  ```bash
  mvn -pl <모듈> license:format prettier:write
  ```

### 5. 생성된 Evaluator가 컴파일되지 않음

- **증상**: `target/generated-sources/annotations/.../LlmOpenAiEndpointConnectorConfigurationEvaluator.java`에서 `package org.hibernate.validator does not exist`
- **원인**: 설정 클래스에 붙인 `@ConfigurationEvaluator`로 annotation processor가 Evaluator를 생성하는데, 이 코드가 `hibernate-validator`를 import합니다. 우리 pom에는 그 의존성이 없었습니다.
- **해결**: http-proxy처럼 `hibernate-validator`를 `provided`로 추가했습니다. http-proxy pom에 이 의존성이 왜 있는지 처음에는 몰랐는데, 이 오류로 이유를 알게 됐습니다.

### 6. Gateway 테스트에 entrypoint도 등록해야 함

- **상황**: 처음에는 테스트에 우리 endpoint만 등록하면 될 줄 알았습니다.
- **원인**: API 정의의 listener가 `"entrypoints": [{"type": "http-proxy"}]`를 씁니다. tests-sdk의 Gateway는 테스트가 등록한 플러그인만 알기 때문에, entrypoint 플러그인도 등록해야 요청을 받을 수 있습니다.
- **해결**: integration-tests의 기존 테스트처럼 `configureEntrypoints`에서 `HttpProxyEntrypointConnectorFactory`를 등록하고, pom에 `gravitee-apim-plugin-entrypoint-http-proxy`를 test scope로 추가했습니다.

### 7. RED에서 본 503의 의미

- **관찰**: factory가 `null`만 돌려주는 상태에서 Gateway 테스트는 200이 아니라 **503**으로 실패했습니다.
- **해석**: `DefaultEndpointManager`는 factory가 `null`을 주면 `Endpoint connector ... cannot be started. Skipped.`를 남기고 그 endpoint를 빼 버립니다. 요청을 보낼 endpoint가 하나도 없으니 503입니다.
- **교훈**: 운영에서 플러그인 설정이 잘못된 API를 배포해도 이렇게 보입니다. 503이 나면 기동 로그에서 `cannot be started`나 factory의 오류 로그를 먼저 찾으세요.

### 8. 저장소 규칙에 맞춘 수정

- 테스트 본문에 `java.util.concurrent.TimeUnit.SECONDS`처럼 정규화된 이름을 썼다가 import로 바꿨습니다. 저장소 규칙(AGENTS.md)이 본문에서 정규화된 이름을 금지합니다.
- http-proxy의 기존 테스트는 `shouldCreateConnector...`처럼 camelCase지만, 저장소 규칙은 `should_..._when_...` snake_case입니다. 새 코드는 규칙을 따랐습니다.

### 9. gateway-home 반영 순서

- **주의 1**: `assemble`은 `lib/`과 `plugins/`를 지우고 다시 만듭니다. 게이트웨이가 떠 있는 동안 돌리면 실행 중인 jar가 사라지므로, 먼저 게이트웨이를 내립니다.
- **주의 2**: `assemble`은 이미 있는 `apis/`를 덮어쓰지 않습니다. 기존 home에는 `llm-api.json`을 템플릿에서 직접 복사해야 합니다.
- **나중에 안 것**: 플러그인 코드만 바뀌었을 때는 `assemble` 전체가 필요 없습니다. 모듈만 `install`하고 zip을 `plugins/`에 덮어쓴 뒤 게이트웨이를 다시 띄우면 됩니다(3단계에서 이렇게 함).

### 10. curl 응답에 body가 없어 보임

- **증상**: `curl -i`의 출력에 헤더만 보이고 body가 없는 것처럼 보였습니다.
- **원인**: body(`{"object":"llm-openai.stub"}`)는 왔지만 끝에 줄바꿈이 없습니다. 그래서 body가 다음 프롬프트와 같은 줄에 붙어 나오고, 복사할 때 빠지기 쉽습니다. `od -c`로 보면 헤더 끝 빈 줄 뒤에 28바이트가 있습니다.
- **해결**: curl 명령 끝에 `; echo`를 붙이거나 `-w '\n'`을 씁니다.
