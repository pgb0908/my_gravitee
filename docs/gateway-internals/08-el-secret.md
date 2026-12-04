# Gateway 내부 구조 8: EL · Secret

> **한 줄 요약**: EL(`{#...}`)은 **배포 때 한 번**(플러그인 설정의 `evalNow`) 또는 **요청 때마다**(정책 설정, 조건) 평가된다. 요청 때 EL이 볼 수 있는 변수는 API 타입에 따라 다르며, **`LLM_PROXY` API에서는 `{#request.content}` 같은 body 변수가 없다**. Secret은 배포 때 API 정의에서 참조를 찾아 값을 채우고, 값이 바뀌면 API를 다시 배포한다.

## 1. 두 가지 평가 시점

| 시점 | 어디 | 예 |
|---|---|---|
| **배포 때 한 번** | connector 플러그인의 `*ConfigurationEvaluator.evalNow(deploymentContext)` | `llm-openai`의 `baseUrl`, `apiKey`. 그래서 `llm-openai` README에 "EL과 secret은 요청 때가 아니라 배포 때 평가"라고 적음 |
| **요청 때마다** | 정책 설정의 EL 값, flow와 step의 `condition` | `transform-headers`의 `{#context.attributes['plan']}` |

배포 때 평가한 값은 요청 정보를 볼 수 없습니다. 요청마다 달라야 하는 값은 정책이나 컨텍스트 속성으로 다룹니다.

## 2. 요청 때 EL이 보는 변수

reactor 팩토리가 API마다 변수 제공자 목록을 만듭니다(`DefaultApiReactorFactory.ctxTemplateVariableProviders`).

```java
final List<TemplateVariableProvider> requestTemplateVariableProviders = commonTemplateVariableProviders(api);
if (api.getDefinition().getType() == ApiType.PROXY) {
    requestTemplateVariableProviders.add(new ContentTemplateVariableProvider());
}
```

| 변수 | `PROXY` | `LLM_PROXY` | 비고 |
|---|---|---|---|
| `request`, `response`(헤더, 경로 등), `context.attributes` | 있음 | 있음 | 실행 컨텍스트가 제공 |
| `api`, 환경의 dictionary 등 | 있음 | 있음 | `AbstractApiReactorFactory.commonTemplateVariableProviders`(`ApiTemplateVariableProvider` + 환경 제공자). endpoint 정보는 `endpointManager`가 더함 |
| `request.content`, `request.jsonContent`, `request.xmlContent`(와 response 쪽) | 있음 | **없음** | `ContentTemplateVariableProvider` |

`ctxTemplateVariableProviders`는 `private`이라서 `LlmProxyApiReactorFactory`가 상속으로 바꿀 수 없습니다.

**영향**: `LLM_PROXY` API에서는 `{#request.jsonContent.model}` 같은 식으로 body를 읽을 수 없습니다. 이 식이 오류를 내는지 빈 값이 되는지는 확인하지 않았습니다. 오류라면 5편대로 그 step이나 flow는 **건너뛰어지고**, 빈 값이라면 조건이 거짓이 됩니다. 어느 쪽이든 원하는 동작이 아닙니다. 대신 entrypoint가 남긴 `llm.model`, `llm.stream` 속성을 씁니다(4단계).

## 3. 속성 이름의 접두어

`ctx.setAttribute(name, value)`는 이름을 그대로 저장합니다. Gateway가 남기는 속성은 `gravitee.attribute.` 접두어가 붙어 있습니다(`gravitee.attribute.plan` 등). EL에서는 둘 다 접두어 없이 읽습니다.

```java
// ContextAttributeMap.get
Object value = super.get(key);                 // 1) 이름 그대로
if (enableGraviteePrefix) {
    value = super.get(ATTR_PREFIX + key);      // 2) gravitee.attribute. + 이름
}
```

## 4. gateway-home에서 확인한 것 (2026-12-04)

`LLM_PROXY` API `/llm-key`의 응답 flow에 `transform-headers`를 두고 EL로 헤더를 붙였습니다(6편 6절).

| 헤더 | EL | 값 |
|---|---|---|
| `X-Plan` | `{#context.attributes['plan']}` | `apikey-plan` |
| `X-Application` | `{#context.attributes['application']}` | `app-demo` |
| `X-Subscription` | `{#context.attributes['user-id']}` | `sub-demo` |
| `X-Llm-Model` | `{#context.attributes['llm.model']}` | `qwen2.5:0.5b` |
| `X-Llm-Stream` | `{#context.attributes['llm.stream']}` | `false` |

Gateway 속성(접두어 있음)과 entrypoint 속성(접두어 없음)을 모두 EL로 읽을 수 있음을 확인했습니다.

## 5. Secret

| 단계 | 내용 | 코드 |
|---|---|---|
| 참조 찾기 | 배포 때 v4 API 정의의 listener, resource, API·플랜 flow, endpoint group, endpoint 설정에서 secret 참조를 찾음. API 타입은 가리지 않음(`LLM_PROXY` 포함) | `ApiV4DefinitionSecretRefsFinder` |
| 값 가져오기 | secret provider 플러그인(gravitee-node secrets)이 값을 줌 | `gravitee-node-secrets` |
| 값 변경 | `SecretDiscoveryEvent`(`VALUE_CHANGED`)를 받으면 그 API를 `ReactorEvent.UPDATE`로 다시 배포 | `ApiManagerImpl.onSecretDiscoveryValueChanged` |

gateway-home에는 secret provider 플러그인이 없어 실제로 확인하지 않았습니다. provider 키를 평문 설정에서 빼는 일(Phase 5)에서 확인합니다.

## 6. LLM Gateway에 주는 뜻

- body 기반 조건이나 라우팅이 필요하면 EL의 `request.content`가 아니라 **entrypoint가 남긴 속성**을 쓴다. 필요한 필드가 늘면 entrypoint의 `ChatRequest`에 더한다.
- provider 키는 지금 API 정의에 평문으로 있다. secret 참조로 바꾸면 값이 바뀔 때 API가 다시 배포되므로, endpoint가 키를 배포 때 한 번 읽는 지금 구조와 맞다.

---

근거: 이 저장소의 `DefaultApiReactorFactory`(`ctxTemplateVariableProviders`), `ContentTemplateVariableProvider`, `ContextAttributeMap`, `AbstractExecutionContext.setAttribute`, `AbstractApiReactorFactory`, `ExpressionLanguageConditionFilter`, `LlmOpenAiEndpointConnectorFactory`, `ApiV4DefinitionSecretRefsFinder`, `ApiManagerImpl`. 결과는 gateway-home 2026-12-04 실행분.
