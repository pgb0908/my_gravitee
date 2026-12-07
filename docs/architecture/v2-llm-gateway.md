# LLM Gateway 상세 설계 (v2)

> **한 줄 요약**: LLM Gateway는 플러그인 세 개로 이루어집니다. **reactor `llm-proxy`**는 `LLM_PROXY` API의 실행기이고 요청 끝에 사용량을 기록합니다. **entrypoint `llm-proxy`**는 클라이언트 계약(허용 경로, 요청 필드 읽기)을 맡습니다. **endpoint `llm-openai`**는 provider 연결(키 주입, 응답 전달, 사용량 읽기)을 맡습니다. 셋은 클래스를 나눠 쓰지 않고 **실행 컨텍스트 속성**으로만 정보를 주고받습니다.

- 대상 독자: 이 Gateway를 구현하고 확장할 개발자, 아키텍트
- 범위: **지금 구현된 것**(커밋 `4b61ea1b5f` 기준). 다음 기능은 마지막 절에서 "어디가 바뀌는지"만 다룹니다.
- 구조 개요는 [v1 문서](README.md)에 있습니다. 이 문서는 그 3~4절을 한 단계 더 들어갑니다.
- 각 부품의 코드가 어느 모듈에 있는지는 [저장소 지도](repo-map.md)에 있습니다.

## 1. 모듈과 플러그인

| 플러그인 id | 타입 | 모듈 (`gravitee-apim-plugin/` 아래) | 주요 클래스 |
|---|---|---|---|
| `llm-proxy` | reactor | `gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy` | `LlmProxyApiReactorFactory`, `LlmProxyApiProcessorChainFactory`, `LlmUsageProcessor`, `LlmUsageLine` |
| `llm-proxy` | entrypoint-connector | `gravitee-apim-plugin-entrypoint/gravitee-apim-plugin-entrypoint-llm-proxy` | `LlmProxyEntrypointConnector(Factory)`, `AllowedOperations`, `ChatRequest`, `OpenAiError` |
| `llm-openai` | endpoint-connector | `gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai` | `LlmOpenAiEndpointConnector(Factory)`, `Usage`, `provider.ProviderClient`, `ProviderAddress`, `ProviderCall`, `ProviderAnswer` |

- 각 모듈은 `target/<artifactId>-<version>.zip` 하나를 만들고, Gateway의 `plugins/`에 넣어 배포합니다.
- Gateway 클래스는 `provided` 범위로만 씁니다. zip에는 Gateway jar가 들어가지 않습니다.
- reactor와 entrypoint가 같은 id `llm-proxy`를 쓰지만 플러그인 타입이 달라 충돌하지 않습니다.
- reactor 모듈은 다른 두 플러그인을 **테스트 범위로만** 의존합니다. 세 플러그인을 함께 띄우는 Gateway 테스트가 이 모듈에 있습니다.

```mermaid
flowchart TB
    subgraph GW["Gateway (lib/)"]
        H["gravitee-apim-gateway-handlers-api<br/>DefaultApiReactorFactory, DefaultApiReactor,<br/>ApiProcessorChainFactory"]
        API["gravitee-gateway-api<br/>HttpEntrypointSyncConnector,<br/>HttpEndpointSyncConnector, ContextAttributes"]
    end

    subgraph RZ["reactor zip"]
        RF["LlmProxyApiReactorFactory"] --> PCF["LlmProxyApiProcessorChainFactory"] --> UP["LlmUsageProcessor"] --> UL["LlmUsageLine"]
    end
    subgraph EZ["entrypoint zip"]
        EC["LlmProxyEntrypointConnector"] --> AO["AllowedOperations"]
        EC --> CR["ChatRequest"]
        EC --> OE["OpenAiError"]
    end
    subgraph NZ["endpoint zip"]
        NC["LlmOpenAiEndpointConnector"] --> PC["ProviderClient (Vert.x HttpClient)"]
        NC --> US["Usage"]
    end

    RF -. 상속 .-> H
    EC -. 상속 .-> API
    NC -. 상속 .-> API
```

세 zip 사이에는 화살표가 없습니다. 플러그인마다 클래스 로더가 따로라서 서로의 클래스를 쓸 수 없고, 정보는 4절의 속성으로만 오갑니다.

## 2. 플러그인이 선택되는 규칙

| 단계 | 규칙 | 코드 |
|---|---|---|
| reactor | API 배포 때 `canCreate(api)`가 참인 **모든** reactor 팩토리가 실행기를 만듦. `LlmProxyApiReactorFactory`는 V4이고 `type == LLM_PROXY`이며 HTTP listener가 있는 API만 받음. 기본 팩토리는 `PROXY`만 받으므로 겹치지 않음 | `LlmProxyApiReactorFactory.canCreate`, `ReactorFactoryManager` |
| entrypoint | API 정의의 listener에 적힌 `llm-proxy`. HTTP listener 하나에 entrypoint가 하나뿐이라 경쟁이 없음(`matches()`는 늘 참) | `LlmProxyEntrypointConnector` |
| endpoint | 요청마다 `EndpointCriteria(entrypoint.supportedApi(), supportedModes())`로 고름. endpoint의 `supportedApi()`가 `LLM_PROXY`여야 함. 그래서 `llm-openai`는 일반 `PROXY` API에 쓰일 수 없고, `http-proxy` endpoint는 `LLM_PROXY` API에 쓰일 수 없음 | `HttpEndpointInvoker.resolveConnector`, `DefaultEndpointManager.next` |

- reactor 플러그인이 없으면 `LLM_PROXY` API는 배포만 되고 실행기가 없어 404가 납니다. 같은 Gateway의 `PROXY` API는 영향을 받지 않습니다.
- 맞는 endpoint가 없으면 503 `NO_ENDPOINT_FOUND`입니다.

## 3. 요청 처리 순서

reactor는 기본 V4 실행기(`DefaultApiReactor`)의 순서를 그대로 쓰고, 끝에 processor 하나만 더합니다.

```mermaid
sequenceDiagram
    autonumber
    participant C as 클라이언트
    participant R as DefaultApiReactor<br/>(llm-proxy reactor가 만듦)
    participant S as 보안 체인<br/>(플랜)
    participant E as entrypoint llm-proxy
    participant F as 플랜·API flow<br/>(정책)
    participant N as endpoint llm-openai
    participant P as provider
    participant U as LlmUsageProcessor<br/>(after-handle)

    C->>R: POST /llm/v1/chat/completions
    R->>S: 플랜 결정
    S-->>R: 속성 plan, application (실패 시 401로 중단)
    R->>E: handleRequest
    E->>E: 경로·메서드 확인 (밖이면 404로 중단)
    E->>E: body 읽기 → llm.model, llm.stream
    R->>F: REQUEST 단계 정책
    R->>N: connect
    N->>P: Content-Type, Accept, provider 키만 붙여 전달
    P-->>N: 상태, Content-Type, body (끝까지 읽음)
    N->>N: 응답 그대로 씀, usage → llm.response.model, llm.usage.*
    Note over N: 연결 실패면 502로 중단
    R->>F: RESPONSE 단계 정책
    R->>R: 중단된 요청은 여기서 오류 응답을 만듦
    R->>U: after-handle 체인
    U->>U: 속성 + 응답 상태 → llm.usage 한 줄
    R-->>C: 응답
```

- **중단(`interruptWith`)된 요청**(401, 404, 502)은 그 뒤의 flow를 건너뛰지만 after-handle 체인은 돕니다. 그래서 실패한 요청도 사용량 줄이 남습니다.
- 요청 body는 entrypoint가 먼저 읽어도 endpoint가 다시 읽을 수 있습니다. Gateway가 버퍼링한 요청 body를 캐시하기 때문입니다(`BufferFlow`).

### reactor가 processor를 끼우는 방법

```mermaid
flowchart LR
    A["LlmProxyApiReactorFactory<br/>(DefaultApiReactorFactory 상속)"] -->|"생성자에서 만듦"| B["LlmProxyApiProcessorChainFactory<br/>(ApiProcessorChainFactory 상속)"]
    A -->|"buildApiReactor(...) 재정의:<br/>new DefaultApiReactor(..., B, ...)"| D["DefaultApiReactor"]
    B -->|"afterHandleProcessors(api)<br/>= 부모 목록 + LlmUsageProcessor"| D
```

- 부모 팩토리의 processor 체인 팩토리는 생성자에서 직접 만드는 `final` 필드라 바꿀 수 없습니다. 그래서 인자 11개짜리 `buildApiReactor`를 재정의해 `DefaultApiReactor`를 직접 만듭니다.
- 이 메서드는 부모 본문을 옮겨 온 것입니다. upstream이 부모 메서드나 `DefaultApiReactor` 생성자를 바꾸면 함께 맞춰야 합니다. 인자 수 변화는 컴파일이 잡지만, 부모가 새로 하는 일은 잡지 못합니다.
- API 로깅(`analytics.logging`)이 켜져 있으면 `LogResponseProcessor` 다음에 `LlmUsageProcessor`가 돕니다.

## 4. 플러그인 사이의 데이터 계약: 컨텍스트 속성

| 속성 | 타입 | 쓰는 쪽 | 언제 없나 |
|---|---|---|---|
| `gravitee.attribute.api` | String | Gateway | 없지 않음 |
| `gravitee.attribute.plan` | String | 보안 체인 | 플랜 결정 전에 실패(401) |
| `gravitee.attribute.application` | String | 보안 체인 (keyless 플랜은 `1`) | 위와 같음 |
| `llm.model` | String | entrypoint | body가 JSON 객체가 아님, `model`이 문자열이 아님, body 없음(`GET /v1/models`), 경로 거절 |
| `llm.stream` | Boolean | entrypoint | 클라이언트가 `stream`을 보내지 않음(`false`로 채우지 않음) |
| `llm.response.model` | String | endpoint | 응답이 `application/json`이 아님, `usage`가 없음, SSE 응답, provider까지 가지 않음 |
| `llm.usage.prompt_tokens` | Long | endpoint | 위와 같음 |
| `llm.usage.completion_tokens` | Long | endpoint | 위와 같음 |
| `llm.usage.total_tokens` | Long | endpoint | 위와 같음 |

- **이름은 문자열 계약**입니다. entrypoint와 endpoint는 `public static final` 상수로 공개하고, reactor는 같은 문자열을 자기 상수로 둡니다. `LlmUsageProcessorTest`가 세 쪽 상수가 같은지 확인합니다.
- reactor는 속성 타입이 다르면(정책이 덮어쓴 경우) 그 필드를 없는 값으로 봅니다.
- 정책과 EL에서도 읽을 수 있습니다: `{#context.attributes['llm.model']}`, `{#context.attributes['plan']}`. `gravitee.attribute.` 접두어는 생략해도 됩니다.
- `LLM_PROXY` API에서는 EL의 `{#request.content}`, `{#request.jsonContent}`를 쓸 수 없습니다. Gateway가 이 변수를 `PROXY` 타입에만 넣습니다. body 기반 조건은 위 속성으로 씁니다.

## 5. 클라이언트 계약

### 허용 작업

| 메서드 | 경로 (API context path 아래) |
|---|---|
| `POST` | `/v1/chat/completions` |
| `GET` | `/v1/models` |

- 정확히 일치할 때만 허용합니다. 끝의 `/`나 대소문자가 다르면 다른 경로입니다. 쿼리 문자열은 비교에서 빼고 provider에는 그대로 전달합니다.
- 목록은 `AllowedOperations`의 코드에 있습니다. 설정으로 바꾸지 않습니다.

### 헤더

| 방향 | 전달하는 것 |
|---|---|
| 클라이언트 → provider | `Content-Type`, `Accept`만. 클라이언트의 `Authorization`은 보내지 않고, 설정된 provider 키가 있으면 `Authorization: Bearer <키>`를 붙임 |
| provider → 클라이언트 | 상태 코드, `Content-Type`, body |

### 오류

| 상황 | 상태 | 진단 키 | body | 어디서 |
|---|---|---|---|---|
| 키 없음, 틀린 키 | 401 | (플랜 보안 정책) | Gateway 기본 형식 | 보안 체인 |
| 허용하지 않은 경로·메서드 | 404 | `LLM_PATH_NOT_ALLOWED` | OpenAI 형식 `{"error":{"message","type":"invalid_request_error","param":null,"code":"path_not_allowed"}}` | entrypoint |
| 맞는 endpoint 없음 | 503 | `NO_ENDPOINT_FOUND` | Gateway 기본 형식 | Gateway |
| provider 연결 실패 | 502 | `LLM_PROVIDER_UNREACHABLE` | Gateway 기본 형식 | endpoint |
| provider가 오류를 돌려줌 | provider 그대로 | 없음 | provider 그대로 | endpoint |

- OpenAI 형식 오류는 404 하나뿐입니다. 401, 502, 503은 OpenAI SDK가 기대하는 형식이 아닙니다(8절).
- 404 메시지에는 클라이언트가 보낸 경로가 들어갑니다. Jackson으로 만들어 이스케이프합니다.

## 6. 설정

API 정의 하나가 조립 단위입니다. 필요한 부분만 보이면 다음과 같습니다. gateway-home 템플릿 `llm-api.json`의 안쪽 정의에, 테스트 API `llm-api-with-key.json`의 키 설정을 더한 것입니다.

```json
{
  "id": "llm-api",
  "definitionVersion": "4.0.0",
  "type": "llm-proxy",
  "listeners": [
    { "type": "http", "paths": [{ "path": "/llm" }], "entrypoints": [{ "type": "llm-proxy" }] }
  ],
  "endpointGroups": [
    {
      "name": "llm-group",
      "type": "llm-openai",
      "sharedConfiguration": { "apiKey": "<provider 키 또는 secret 참조>" },
      "endpoints": [
        { "name": "provider", "type": "llm-openai", "inheritConfiguration": true, "configuration": { "baseUrl": "http://127.0.0.1:11434" } }
      ]
    }
  ],
  "plans": [{ "id": "keyless-plan", "status": "published", "security": { "type": "key-less" } }]
}
```

| 플러그인 | 설정 | 필수 | 평가 시점 | 비고 |
|---|---|---|---|---|
| entrypoint | 없음 | | | 잘못된 JSON이면 connector를 만들지 않음 |
| endpoint `configuration.baseUrl` | String | 예 | **배포 때 한 번** | `http`/`https`, host 필수. 경로가 있으면 앞에 붙임(`http://h/proxy` + `/v1/models` → `/proxy/v1/models`). 끝의 `/`는 뗌 |
| endpoint `sharedConfiguration.apiKey` | String, `@Secret` | 아니오 | **배포 때 한 번** | endpoint 그룹에 두고, endpoint가 `inheritConfiguration: true`로 물려받음. 비었으면 `Authorization`을 보내지 않음(로컬 Ollama) |

- 두 값은 EL과 secret 참조를 쓸 수 있지만 **배포 때** 평가합니다. 요청마다 다른 값을 쓸 수 없습니다. secret 값이 바뀌면 Gateway가 API를 다시 배포합니다.
- `baseUrl`이 잘못되면 connector를 만들지 않고 ERROR 로그를 남깁니다. Gateway는 그 endpoint를 건너뛰고, 요청은 503이 됩니다(Phase 2에서 관찰).
- reactor에는 설정이 없습니다.

## 7. 사용량 기록

요청마다 INFO 한 줄, 로거 `io.gravitee.plugin.reactor.llm.proxy.LlmUsageProcessor`:

```
llm.usage api=llm-key-api plan=apikey-plan application=app-demo status=200 stream=- requested_model=qwen2.5:0.5b model=qwen2.5:0.5b prompt_tokens=31 completion_tokens=10 total_tokens=41
```

| 필드 | 출처 |
|---|---|
| `api`, `plan`, `application` | Gateway 속성 |
| `status` | `ctx.response().status()`, 클라이언트에 보내는 최종 상태 |
| `stream`, `requested_model` | entrypoint 속성 |
| `model`, `*_tokens` | endpoint 속성 |

- 필드 순서는 고정이고, 없는 값은 `-`입니다.
- 값 안의 공백과 제어 문자는 `_`로 바꿉니다. 모델 이름은 클라이언트와 provider가 정하는 값이라, 그대로 쓰면 필드나 줄을 꾸며 넣을 수 있습니다.
- 줄을 만들다 예외가 나면 WARN만 남기고 요청은 그대로 끝납니다.

## 8. 보안 경계

| 보호하는 것 | 방법 | 코드 |
|---|---|---|
| provider 키 | endpoint 설정에만 있음. 클라이언트에게 가지 않고 로그에 남지 않음. `ProviderCall.toString()`은 헤더와 body를 빼고 씀 | `LlmOpenAiEndpointConnector.providerCall`, `ProviderCall` |
| provider를 클라이언트 자격으로 쓰는 것 | 클라이언트 `Authorization`을 전달하지 않음 | `FORWARDED_REQUEST_HEADERS` |
| provider의 다른 API | 허용 목록 밖은 provider 호출 전에 404 | `AllowedOperations` |
| 프롬프트·응답 내용 | 로그에 남기지 않음. 사용량 줄에는 모델과 숫자만 | `LlmUsageLine` |
| 로그 위조 | 공백·제어 문자 치환 | `LlmUsageLine`, `Usage` |
| 클라이언트 IP | 사용량 줄에 subscription id를 넣지 않음. keyless 플랜은 subscription id에 클라이언트 IP를 넣음 | `LlmUsageLine` |
| 소비자 인증 | 플랜의 보안 정책(API 키 등). reactor가 바꾸지 않고 그대로 씀 | 보안 체인 |

## 9. 테스트 구조

| 층 | 무엇을 | 도구 | 수 |
|---|---|---|---|
| 단위 (entrypoint) | 허용 목록, body 필드 읽기, 오류 body, connector 동작 | JUnit 5, AssertJ, Mockito | 36 |
| 단위 (endpoint) | 주소 해석, usage 읽기, 설정 읽기 | 같음 | 35 |
| 단위 (reactor) | `canCreate`, 사용량 줄 형식, processor | 같음 | 15 |
| Gateway 테스트 (reactor 모듈) | 세 플러그인을 띄운 실제 Gateway로 요청: 중계, 계약 거절, 키 주입, 헤더, SSE, 오류 전달, 502, 사용량 줄, 속성 전달, reactor 없을 때 404, `PROXY` API와 함께 동작 | tests-sdk, WireMock | 17 |
| 실행 확인 | gateway-home + 로컬 Ollama. `scripts/gateway-home/smoke.sh` 5개, API 키 플랜 수동 확인 | curl | |

- Gateway 테스트는 tests-sdk가 플랜 없는 API에 keyless 플랜을 붙인다는 점을 전제로 합니다(`plan=default_plan application=1`).
- 플러그인 하나만 바꾸더라도 reactor 모듈의 Gateway 테스트를 돌려야 세 플러그인의 계약을 확인할 수 있습니다. 바꾼 플러그인을 먼저 `install`해야 reactor 모듈이 새 jar를 씁니다.

## 10. 지금의 제약

| 제약 | 영향 | 근거 |
|---|---|---|
| provider 응답을 **끝까지 읽은 뒤** 전달 | SSE 스트리밍도 마지막 토큰까지 기다렸다가 한 번에 감. 첫 토큰 지연이 응답 전체 시간과 같음 | `ProviderClient`가 `response.body()`로 읽음 |
| 스트리밍 응답의 사용량 없음 | `stream=true` 요청은 토큰이 `-` | `Usage.from`이 `application/json`만 읽음 |
| provider 타임아웃·재시도 없음 | Vert.x `HttpClientOptions` 기본값. 느린 provider를 끊지 않음 | `ProviderClient` |
| API 하나에 provider 하나 | 모델로 provider를 고르지 않음. endpoint를 여러 개 두면 Gateway의 기본 분배(그룹의 `next()`)를 따름 | `DefaultEndpointManager` |
| OpenAI 형식이 아닌 오류 | 401, 502, 503은 Gateway 기본 형식 | 5절 |
| 허용 작업이 코드에 고정 | 작업을 더하려면 entrypoint를 다시 빌드 | `AllowedOperations` |
| 사용량은 로그로만 | 집계하려면 로그를 수집해야 함 | `LlmUsageProcessor` |
| `buildApiReactor`를 부모에서 옮겨 옴 | upstream 변경을 따라가야 함 | 3절 |
| 플러그인 id `llm-proxy`가 upstream 상용 entrypoint와 같음 | 두 zip을 같은 `plugins/`에 두면 안 됨 | `ObservabilityEntrypoints.LLM_PROXY` |
| 확인하지 않은 경우 | timeout으로 끝난 요청과 클라이언트가 연결을 끊은 요청의 사용량 줄 | 5단계 문서 |

## 11. 확장 자리: 여러 provider·모델 라우팅

여기는 설계가 아니라 **어디가 바뀌는지**의 지도입니다. 코드로 확인하지 않았습니다.

```mermaid
flowchart LR
    E["entrypoint<br/>llm.model 남김"] --> X{"라우팅<br/>(새로 둘 자리)"}
    X -->|"gravitee.attribute.request.endpoint<br/>= 'openai-group:'"| G1["endpoint 그룹 openai-group<br/>llm-openai"]
    X -->|"= 'anthropic-group:'"| G2["endpoint 그룹 anthropic-group<br/>새 endpoint 플러그인"]
    X -->|"= 'local-group:'"| G3["endpoint 그룹 local-group<br/>llm-openai (Ollama)"]

    classDef planned stroke-dasharray: 5 5
    class X,G2 planned
```

| 바뀌는 곳 | 내용 |
|---|---|
| 고르는 장치 | Gateway에는 이미 **이름으로 endpoint나 그룹을 고르는 자리**가 있습니다. 속성 `gravitee.attribute.request.endpoint`에 `<이름>:<경로>`를 넣으면 `HttpEndpointInvoker`가 그 이름의 endpoint나 그룹을 고릅니다(EL 평가 후). 같은 API 타입이라는 조건은 그대로 적용됩니다. 라우팅은 `llm.model`을 보고 이 속성을 채우는 일입니다 |
| 라우팅을 둘 곳 | 후보 셋. **entrypoint**(늘 실행, 모델 표를 설정으로 가짐), **정책**(API 정의에서 켜고 끔, 조건부로 빠질 수 있음), **reactor processor**(요청 단계에 하나 더) |
| API 정의 | provider마다 endpoint 그룹 하나. 모델 → 그룹 이름의 표 |
| 형식이 다른 provider | `LLM_PROXY`를 선언한 **새 endpoint 플러그인**이 OpenAI 형식 ↔ provider 형식을 변환. 사용량 속성 4개를 같은 이름으로 남기면 reactor와 사용량 줄은 바뀌지 않음 |
| `/v1/models` | 여러 provider의 목록을 합칠지 정해야 함. 지금은 provider 하나의 응답을 그대로 전달 |
| 바뀌지 않는 곳 | reactor의 처리 순서와 사용량 기록, 플랜과 정책, 클라이언트 계약 |

정할 것: 라우팅을 어디에 둘지, 표에 없는 모델을 거절할지 기본 그룹으로 보낼지, 장애 시 다른 그룹으로 넘길지(Gateway의 failover와의 관계).
