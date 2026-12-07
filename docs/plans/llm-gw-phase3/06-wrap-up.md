# 6단계: gateway-home 반영과 정리

[README](README.md)의 6단계입니다. 템플릿 변경과 세 zip 추가는 1~2단계에서 미리 했습니다. 이번 단계에서는 gateway-home의 스모크와 문서를 5단계 결과(사용량 기록을 reactor가 맡음)에 맞추고, 세 플러그인의 역할 경계를 정리했습니다.

## 시작 전에 확인한 것

| 질문 | 답 |
|---|---|
| gateway-home의 API 정의가 템플릿과 같은가 | `llm-api.json`은 같음. `echo-api.json`은 백엔드 포트만 다름(템플릿 8081, home 28081). home에서 직접 고친 값이라 그대로 둠 |
| gateway-home의 세 zip이 지금 빌드와 같은가 | 같음(`cmp`). 엔드포인트 zip에는 3단계에서 지운 클래스(`AllowedOperations`, `OpenAiError`)가 없음 |
| 코드에서 역할이 겹치는 곳이 있나 | 없음. 아래 역할 경계 표대로 나뉘어 있음 |
| 문서에 남은 예전 설명 | gateway-home README의 사용량 로그와 스트리밍 설명이 5단계 이전(엔드포인트가 로그를 씀) 형식이었음. PLAN.md의 역할 표가 엔드포인트를 "Phase 2 그대로"라고 적고 있었음 |

## 세 플러그인의 역할 경계

세 플러그인은 클래스를 나눠 쓰지 않습니다. 실행 컨텍스트 **속성 이름**으로만 이어지고, 이름이 같은지는 reactor의 단위 테스트(`LlmUsageProcessorTest`)가 확인합니다.

| | entrypoint `llm-proxy` | endpoint `llm-openai` | reactor `llm-proxy` |
|---|---|---|---|
| 한 줄 역할 | 클라이언트 쪽 OpenAI 계약 | provider 쪽 연결 | `LLM_PROXY` API의 실행과 요청 단위 기록 |
| 맡는 일 | 허용 작업(`POST /v1/chat/completions`, `GET /v1/models`) 확인. 그 밖은 OpenAI 형식 404. 요청 body의 `model`, `stream` 읽기 | 요청 중계. 전달 헤더 제한(`Content-Type`, `Accept`). provider 키 주입. 응답을 그대로 돌려줌. 연결 실패는 502. 응답의 모델과 토큰 수 읽기 | `LLM_PROXY` + HTTP listener API만 맡음. 기본 V4 단계(보안, 플랜, flow, 정책, endpoint 호출)는 그대로. 요청이 어떻게 끝나든 사용량 한 줄 기록 |
| 남기는 속성 | `llm.model`, `llm.stream` | `llm.response.model`, `llm.usage.prompt_tokens`, `llm.usage.completion_tokens`, `llm.usage.total_tokens` | 없음 |
| 읽는 것 | 요청 경로, 메서드, body | 요청(메서드, 경로, 두 헤더, body), provider 응답 | 위 속성 6개, API, 플랜, Application, 응답 상태 |
| 남기는 로그 | body가 JSON이 아닐 때 DEBUG | provider 연결 실패 WARN | `llm.usage` INFO 한 줄. 기록 실패는 WARN |
| 하지 않는 일 | provider를 모름. 응답을 바꾸지 않음 | 허용 경로를 판단하지 않음. 사용량 로그를 쓰지 않음. `llm.model`은 지금 읽지 않음 | 요청·응답 body를 읽지 않음. 응답을 바꾸지 않음 |
| 진단 키 | `LLM_PATH_NOT_ALLOWED` (404) | `LLM_PROVIDER_UNREACHABLE` (502) | 없음 |

경계를 이렇게 둔 이유:
- provider를 더할 때 클라이언트 계약을 provider마다 반복하지 않도록, 계약은 entrypoint에 하나만 둡니다(3단계).
- 응답 body의 형식은 provider마다 다르므로, 읽는 일은 endpoint가 합니다.
- 401·404처럼 endpoint까지 가지 않은 요청도 기록해야 하므로, 기록은 reactor가 합니다(5단계).

## 플러그인을 만드는 방법

Phase 3에서 세 플러그인을 만든 방식을 일반화했습니다. 아래 클래스 이름과 파일은 모두 이 저장소의 실제 코드입니다. 정책 플러그인은 이번에 만들지 않았으므로 다루지 않습니다(동작 방식은 [gateway-internals 05편](../../gateway-internals/05-policy-flow.md)).

### 1. 어떤 플러그인으로 만들지 고르는 기준

새 기능이 필요할 때 아래 질문을 위에서부터 차례로 묻습니다. 처음 "예"가 나온 곳이 그 기능의 자리입니다.

| 질문 | 예이면 | Phase 3의 예 |
|---|---|---|
| API마다 켜고 끄거나 조건을 달아야 하는 규칙인가 | **정책** | (이번에 만들지 않음) 요청 수 제한, 헤더 변환 |
| 클라이언트가 보는 계약(받을 경로·메서드·프로토콜, 요청 형식, 오류 형식)인가 | **엔트리포인트** | 허용 경로, OpenAI 형식 404, 요청의 `model`·`stream` 읽기 |
| 뒤의 대상과 주고받는 방법(주소, 인증, 응답 형식)인가 | **엔드포인트** | provider 키 주입, 응답의 토큰 수 읽기 |
| 위 어디에도 맞지 않고, 처리 흐름 자체(단계 추가, 실패한 요청까지 포함한 처리, 새 API 종류)를 바꿔야 하는가 | **리액터** | 요청이 어떻게 끝나든 사용량 한 줄 기록 |

판단할 때 주의할 점:
- **빠지면 안 되는 일은 정책에 두지 않습니다.** 정책은 API 정의에서 빠뜨릴 수 있고, 요청이 중간에 중단되면 응답 단계 정책은 돌지 않습니다. 그래서 클라이언트 계약은 엔트리포인트에, 사용량 기록은 리액터에 두었습니다.
- **provider나 프로토콜마다 달라지는 일은 엔드포인트나 엔트리포인트에 둡니다.** provider를 더할 때 그 부분만 새로 만들면 됩니다.
- **리액터는 마지막 선택입니다.** 리액터는 Gateway 내부 클래스(`gravitee-apim-gateway-handlers-api`)에 직접 기대므로, Gateway가 바뀌면 함께 고쳐야 합니다. 엔트리포인트와 엔드포인트는 플러그인용 공개 API(`gravitee-gateway-api`)를 중심으로 만들어집니다.

### 2. 모든 플러그인에 공통인 골격

**모듈 위치와 등록**
- 위치: `gravitee-apim-plugin/gravitee-apim-plugin-<종류>/gravitee-apim-plugin-<종류>-<이름>`. 예: `gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai`
- pom의 parent는 그 종류의 상위 모듈(`gravitee-apim-plugin-endpoint` 등)입니다. 상위 pom의 `<modules>`에 새 모듈을 더합니다.
- gateway-home에서 쓰려면 `scripts/gateway-home/gateway-home.sh`의 `repo_plugins`에도 더합니다.

**`src/main/resources/plugin.properties`**: Gateway가 zip을 열어 가장 먼저 읽는 파일입니다.

```properties
# API 정의에서 이 플러그인을 가리키는 이름
id=llm-openai
name=LLM OpenAI
version=${project.version}
description=${project.description}
# Gateway가 만들 클래스
class=io.gravitee.plugin.endpoint.llm.openai.LlmOpenAiEndpointConnectorFactory
# 플러그인 종류
type=endpoint-connector
```

properties 파일에서는 줄 끝에 붙인 `#`이 주석이 아니라 값의 일부가 됩니다. 주석은 줄 맨 앞에만 씁니다.

| 종류 | `type` | `class`가 구현할 것 |
|---|---|---|
| 리액터 | `reactor` | `ReactorFactory` (예: `DefaultApiReactorFactory` 상속) |
| 엔트리포인트 | `entrypoint-connector` | `HttpEntrypointSyncConnectorFactory` 등 엔트리포인트 팩토리 |
| 엔드포인트 | `endpoint-connector` | `HttpEndpointSyncConnectorFactory` 등 엔드포인트 팩토리 |

같은 `id`라도 `type`이 다르면 충돌하지 않습니다. 리액터와 엔트리포인트가 둘 다 `llm-proxy`인 것이 그 예입니다.

**의존성 범위**
- Gateway에 이미 있는 라이브러리(`gravitee-gateway-api`, `gravitee-common`, Jackson 등)는 `provided`로 둡니다. zip에 들어가지 않고 Gateway의 것을 씁니다.
- 테스트용 tests-sdk와 다른 플러그인 모듈은 `test`로 둡니다.
- 플러그인에만 필요한 라이브러리만 기본 범위로 두며, zip의 `lib/`에 들어갑니다.

**zip 구성** (`src/main/assembly/plugin-assembly.xml`, 세 모듈이 거의 같음)

```
gravitee-apim-plugin-endpoint-llm-openai-<버전>.zip
├── gravitee-apim-plugin-endpoint-llm-openai-<버전>.jar   클래스와 plugin.properties
├── lib/                                                    플러그인 전용 의존성 (지금은 없음)
└── schemas/                                                설정 화면용 JSON Schema (엔트리포인트·엔드포인트만)
```

**로딩과 플러그인 사이의 연결**
- Gateway는 `plugins/` 폴더의 zip을 플러그인마다 **별도 classloader**로 읽습니다. 그래서 한 플러그인이 다른 플러그인의 클래스를 쓸 수 없습니다.
- 플러그인끼리 값을 넘길 때는 실행 컨텍스트 **속성**(`ctx.setAttribute`, `ctx.getAttribute`)을 씁니다. 속성 이름은 각 플러그인에 상수로 따로 두고, 이름이 같은지는 테스트로 확인합니다(`LlmUsageProcessorTest`).

**테스트**
- 순수 로직(`Usage`, `ChatRequest`, `LlmUsageLine` 등)은 단위 테스트로 확인합니다.
- Gateway를 띄워 보는 테스트는 tests-sdk로 씁니다. `@GatewayTest`, `@DeployApi("/apis/llm-api.json")`를 붙이고, `AbstractGatewayTest`를 상속해 쓸 플러그인을 등록합니다. provider는 WireMock으로 대신합니다.

```java
@Override
public void configureEntrypoints(Map<String, EntrypointConnectorPlugin<?, ?>> entrypoints) {
    entrypoints.putIfAbsent("llm-proxy", EntrypointBuilder.build("llm-proxy", LlmProxyEntrypointConnectorFactory.class));
}

@Override
public void configureEndpoints(Map<String, EndpointConnectorPlugin<?, ?>> endpoints) {
    endpoints.putIfAbsent("llm-openai", EndpointBuilder.build("llm-openai", LlmOpenAiEndpointConnectorFactory.class));
}

@Override
public void configureReactors(Set<ReactorPlugin<? extends ReactorFactory<?>>> reactors) {
    reactors.add(LlmProxyReactorPlugin.INSTANCE); // 테스트용 ReactorPlugin 구현. plugin.properties와 같은 id, class를 돌려줌
}
```

### 3. 엔트리포인트 만들기 (`llm-proxy`)

**만드는 클래스**

| 클래스 | 상속·구현 | 하는 일 |
|---|---|---|
| `LlmProxyEntrypointConnectorFactory` | `HttpEntrypointSyncConnectorFactory` | Gateway가 API를 배포할 때 `createConnector(deploymentContext, configuration)`로 커넥터를 만듦. 설정이 잘못되면 로그를 남기고 `null`을 돌려줌 |
| `LlmProxyEntrypointConnector` | `HttpEntrypointSyncConnector` | 요청 한 건마다 불림 |
| `LlmProxyEntrypointConnectorConfiguration` | 설정 클래스 | API 정의의 `entrypoints[].configuration`을 읽음. 지금은 항목이 없음 |

Gateway는 팩토리를 `PluginConfigurationHelper`를 받는 생성자로 만들고, 그런 생성자가 없으면 인자 없는 생성자로 만듭니다(`DefaultEntrypointConnectorPluginManager`).

**커넥터에서 구현하는 메서드와 기준**

| 메서드 | 정하는 것 | `llm-proxy`의 값 |
|---|---|---|
| `id()` | `plugin.properties`의 `id`와 같은 값 | `"llm-proxy"` |
| `supportedApi()` | 어느 API 종류에 쓰이나. **짝이 될 엔드포인트와 같아야** 엔드포인트가 선택됨 | `ApiType.LLM_PROXY` |
| `supportedListenerType()` | 어떤 listener에 붙나 | `ListenerType.HTTP` |
| `supportedModes()` | 요청·응답 방식 | `REQUEST_RESPONSE` |
| `matches(ctx)`, `matchCriteriaCount()` | listener에 엔트리포인트가 여럿일 때 어느 것이 요청을 받을지 | 늘 `true`. 하나뿐이라 경쟁하지 않음 |
| `handleRequest(ctx)` | 요청을 받을지 판단하고, 뒤 단계가 쓸 정보를 속성으로 남김. 거절은 `ctx.interruptWith(new ExecutionFailure(상태).key(진단 키)...)` | 허용 경로가 아니면 404 + `LLM_PATH_NOT_ALLOWED`. 맞으면 body에서 `llm.model`, `llm.stream`을 남김 |
| `handleResponse(ctx)` | 응답을 클라이언트 형식에 맞게 바꿈 | 바꾸지 않음 |

**설정 화면**: `src/main/resources/schemas/schema-form.json`. 항목이 없어도 빈 스키마를 둡니다.

**API 정의에서 쓰는 곳**

```json
"listeners": [{ "type": "http", "paths": [{ "path": "/llm" }], "entrypoints": [{ "type": "llm-proxy" }] }]
```

### 4. 엔드포인트 만들기 (`llm-openai`)

**만드는 클래스**

| 클래스 | 상속·구현 | 하는 일 |
|---|---|---|
| `LlmOpenAiEndpointConnectorFactory` | `HttpEndpointSyncConnectorFactory<LlmOpenAiEndpointConnector>` | 배포 때 `createConnector(deploymentContext, configuration, sharedConfiguration)`로 커넥터를 만듦. 설정을 읽고 EL·secret을 평가함 |
| `LlmOpenAiEndpointConnector` | `HttpEndpointSyncConnector` | 요청 한 건마다 `connect(ctx)`가 불림 |
| `LlmOpenAiEndpointConnectorConfiguration` | `EndpointConnectorConfiguration` | endpoint 하나의 설정(`baseUrl`) |
| `LlmOpenAiEndpointConnectorSharedConfiguration` | `EndpointConnectorSharedConfiguration` | endpoint 그룹이 함께 쓰는 설정(`apiKey`) |

팩토리는 엔트리포인트와 같은 방식으로 만들어집니다(`DefaultEndpointConnectorPluginManager`).

**설정 클래스와 배포 시점 평가**
- 설정 클래스에 `@ConfigurationEvaluator(attributePrefix = "gravitee.attributes.endpoint.llmOpenai")`를 붙입니다. 그러면 annotation processor(`gravitee-plugin-annotation-processors`, `provided`)가 컴파일 때 `...ConfigurationEvaluator` 클래스를 만들어 줍니다.
- 팩토리는 `evaluator.evalNow(deploymentContext)`로 설정 값의 EL과 secret을 **배포 때 한 번** 평가합니다. 요청마다 다시 평가하지 않습니다.
- 키처럼 비밀인 값에는 `@Secret`을 붙입니다(`apiKey`).
- 설정이 잘못되면(`baseUrl` 없음 등) 팩토리가 로그를 남기고 `null`을 돌려주며, 그 API로 오는 요청은 503이 됩니다.

**커넥터에서 구현하는 메서드와 기준**

| 메서드 | 정하는 것 | `llm-openai`의 값 |
|---|---|---|
| `id()` | `plugin.properties`의 `id`와 같은 값 | `"llm-openai"` |
| `supportedApi()` | 어느 API 종류에 쓰이나. 엔트리포인트와 같아야 선택됨. 다르면 `NO_ENDPOINT_FOUND`(503) | `ApiType.LLM_PROXY` |
| `supportedModes()` | 요청·응답 방식 | `REQUEST_RESPONSE` |
| `connect(ctx)` | 대상 호출, 응답 쓰기(`ctx.response()`), 응답에서 읽은 값을 속성으로 남기기. 실패는 `ctx.interruptWith(...)` | provider에 보내고 응답을 그대로 돌려줌. 토큰 수를 `llm.usage.*`로 남김. 연결 실패는 502 + `LLM_PROVIDER_UNREACHABLE` |
| `doStop()` | API를 내릴 때 자원 정리 | HTTP 클라이언트 닫기 |

**설정 화면**: endpoint 설정은 `schemas/schema-form.json`, 그룹 설정은 `schemas/sharedConfiguration/schema-form.json`.

**API 정의에서 쓰는 곳**

```json
"endpointGroups": [{
  "name": "llm-group", "type": "llm-openai",
  "sharedConfiguration": { "apiKey": "..." },
  "endpoints": [{ "name": "provider", "type": "llm-openai", "inheritConfiguration": true,
                  "configuration": { "baseUrl": "http://127.0.0.1:11434" } }]
}]
```

### 5. 리액터 만들기 (`llm-proxy`)

리액터는 앞의 둘과 만들어지는 방식부터 다릅니다.

**로딩 방식의 차이**
- 엔트리포인트와 엔드포인트의 팩토리는 Gateway가 생성자로 직접 만듭니다.
- 리액터는 플러그인마다 **Spring 자식 컨텍스트**가 만들어지고, `plugin.properties`의 `class`가 그 안의 bean이 됩니다(`DefaultReactorPluginManager.register`). 그래서 생성자 인자로 Gateway의 bean(플러그인 매니저, 정책 매니저, 리포터 등)을 **주입받을 수 있습니다**.
- 만들어진 리액터 팩토리는 Gateway에 등록되고, API가 배포될 때마다 `canCreate(api)`가 불립니다.

**만드는 클래스**

| 클래스 | 상속·구현 | 하는 일 |
|---|---|---|
| `LlmProxyApiReactorFactory` | `DefaultApiReactorFactory` | 어떤 API를 맡을지(`canCreate`), 그 API의 실행기를 어떻게 만들지(`buildApiReactor`) |
| `LlmProxyApiProcessorChainFactory` | `ApiProcessorChainFactory` | 기본 처리 단계 목록에 사용량 단계를 더함 |
| `LlmUsageProcessor` | `Processor` | 응답이 끝날 때 한 줄을 기록하는 단계 |

**기준 1: `canCreate(api)`는 다른 리액터와 겹치면 안 됩니다**
- Gateway는 `canCreate`가 참인 **모든** 리액터 팩토리로 실행기를 만듭니다(`ReactorFactoryManager.create`). 기본 HTTP 리액터는 `PROXY`만 받으므로, LLM 리액터는 `LLM_PROXY`만 받아야 합니다.
- `llm-proxy`의 조건: V4 API, `type == LLM_PROXY`, HTTP listener가 하나 이상.

**기준 2: 흐름을 물려받을지, 새로 정할지**
- **물려받기 (이번 방식)**: `DefaultApiReactorFactory`를 상속하면 기본 V4 흐름(보안, 플랜, flow, 정책, 엔드포인트 호출)을 그대로 씁니다. 생성자는 부모의 인자를 그대로 받아 `super(...)`로 넘깁니다.
- **단계를 더할 때**: `ApiProcessorChainFactory`를 상속해 `afterHandleProcessors(api)` 등에 processor를 더합니다. 다만 부모 팩토리의 processor 팩토리 필드는 바꿀 수 없어서, `buildApiReactor(...)`를 재정의해 `new DefaultApiReactor(...)`를 직접 부르고 내 processor 팩토리를 넘겼습니다. 부모 메서드의 본문을 옮겨 온 것이므로, upstream이 이 메서드를 바꾸면 함께 고쳐야 합니다.
- **새로 정하기**: TCP 리액터처럼 흐름이 다르면 기본 리액터를 상속하지 않고 흐름을 직접 짜야 합니다. 이번에 플러그인으로 해 보지는 않았습니다.

**의존성**: `gravitee-apim-gateway-handlers-api`를 `provided`로 둡니다. Gateway 내부 모듈이라 zip에 넣지 않습니다.

**`plugin.properties`**: `type=reactor`, `class=io.gravitee.plugin.reactor.llm.proxy.LlmProxyApiReactorFactory`. 설정 화면(schemas)이 없습니다.

**API 정의에서 쓰는 곳**: 리액터는 이름으로 고르지 않습니다. API 정의의 `type`(`"llm-proxy"`, 즉 `LLM_PROXY`)을 보고 `canCreate`가 고릅니다.

### 6. 새 플러그인 체크리스트

1. 1절 기준으로 종류를 정한다.
2. 모듈을 만들고 상위 pom의 `<modules>`에 더한다.
3. `plugin.properties`에 `id`, `class`, `type`을 쓴다.
4. 커넥터 또는 리액터 팩토리를 만든다. `supportedApi()`는 짝 플러그인과 맞추고, 리액터의 `canCreate`는 다른 리액터와 겹치지 않게 한다.
5. 설정 클래스와 `schemas/`를 만든다(엔트리포인트·엔드포인트). 비밀 값에는 `@Secret`을 붙인다.
6. 다른 플러그인에 넘길 값은 속성으로 남기고, 이름을 상수로 두고 테스트로 맞춘다.
7. 단위 테스트와 tests-sdk Gateway 테스트를 먼저 쓴다.
8. `gateway-home.sh`의 `repo_plugins`에 더하고, `build`·`assemble` 뒤 스모크로 확인한다.

## 바꾼 것

| 파일 | 내용 |
|---|---|
| `scripts/gateway-home/smoke.sh` | 사용량 확인을 "줄 수가 늘었나"에서 **줄 내용 확인**으로 바꿈. chat 뒤에는 `api=llm-api`, `status=200`, 숫자 토큰 수가 있는 줄. 허용 목록 밖 요청 뒤에는 `status=404`, 토큰 수 `-`인 줄. 확인이 5개에서 6개로 늘어남 |
| `scripts/gateway-home/README.md` | 사용량 로그를 reactor가 쓰는 새 형식으로. 스트리밍도 한 줄이 남는다고 고침. 스모크 표와 플러그인 표의 역할 설명 갱신 |
| `docs/PLAN.md` | Phase 3 역할 표의 endpoint 행, 진행 순서 6번, 완료 기준 체크 |
| [README](README.md) | 6단계 완료 |

## 결과 (2026-12-07)

- 자동 테스트: entrypoint 36, `llm-openai` 35, reactor 32. 모두 통과.
- gateway-home: `GATEWAY_URL=http://localhost:28082 scripts/gateway-home/smoke.sh`의 6개가 모두 통과했습니다. 새로 남은 줄(시각과 로거 이름은 줄임):

```
llm.usage api=llm-api plan=keyless-plan application=1 status=200 stream=- requested_model=qwen2.5:0.5b model=qwen2.5:0.5b prompt_tokens=31 completion_tokens=10 total_tokens=41
llm.usage api=llm-api plan=keyless-plan application=1 status=404 stream=- requested_model=- model=- prompt_tokens=- completion_tokens=- total_tokens=-
```

- 새 확인이 실제로 실패할 수 있는지도 봤습니다. 빈 로그 파일을 가리키게 하면 두 사용량 확인이 FAIL로 끝나고 exit 1이었습니다. 5단계 이전 형식의 줄(`llm.usage api=llm-api model=... total_tokens=40`)은 새 패턴에 맞지 않았습니다.
- Gateway는 `pgrep`으로 찾은 `java` pid만 `kill`해서 내렸습니다(143).

## 확인하지 않은 것

- **"먼저 쓸 테스트" 5번(플랜과 정책이 `LLM_PROXY`에서 동작)은 자동 테스트가 없습니다.** API Key 플랜과 헤더 변환 정책은 gateway-home에서 손으로 확인했습니다(사전 학습 2026-12-04, 5단계). reactor의 Gateway 테스트는 keyless 플랜만 씁니다.
- gateway-home에만 있는 실험 파일은 손대지 않았습니다. `apis/llm-key-api.json`, `apis/llm-baseline-api.json`, `plugins/`의 `policy-apikey`, `policy-transformheaders` zip, `plugins/old/`가 그것입니다. `assemble`을 돌리면 `plugins/*.zip`을 지우므로 두 정책 zip이 사라지고, `/llm-key` API는 배포에 실패합니다(정책 플러그인이 없으면 배포 실패, PLAN.md 사전 학습).
- 템플릿 포트(8082)로 새로 만든 home에서는 돌려 보지 않았습니다. 지금 home은 28082를 씁니다.

## 시행착오

| 막힌 것 | 원인과 해결 |
|---|---|
| surefire 보고서를 더하니 `llm-openai` 테스트가 58개로 나옴 | `target/surefire-reports`에 3단계에서 지운 테스트(`AllowedOperationsTest`, `OpenAiErrorTest`)와 reactor 모듈로 옮긴 Gateway 테스트의 옛 보고서가 남아 있었음. 오늘 실행한 보고서만 더하면 35개 |

## 코드 변경 기록

| 커밋 | 내용 |
|---|---|
| (이 문서와 함께) | smoke 사용량 확인 강화, gateway-home README, Phase 3 문서 정리 |
