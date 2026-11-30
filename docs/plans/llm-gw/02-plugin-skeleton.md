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

**알게 된 것**

- 빌드 검사: 새 모듈도 license 헤더 검사와 prettier 검사를 거칩니다. 파일을 만든 뒤 `mvn -pl <모듈> license:format prettier:write`를 먼저 돌리세요.
- JDK: 이 서버의 JDK 25는 `/usr/local/jdk-25`입니다. `gateway-home.sh`가 기본으로 찾는 SDKMAN 경로는 없고, PATH의 java를 씁니다.
- `assemble`은 `lib/`과 `plugins/`를 다시 만들기 때문에, 게이트웨이를 내린 뒤에 돌려야 합니다. `apis/`는 덮어쓰지 않아서 `llm-api.json`은 직접 복사했습니다.
