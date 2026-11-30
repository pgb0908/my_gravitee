# 4단계: (a) provider 인증 주입

## 목표

클라이언트가 보낸 `Authorization`은 provider로 보내지 않고, **설정한 provider 키를 `Authorization: Bearer <key>`로 붙입니다.** 클라이언트가 provider 키를 몰라도 Gateway를 통해 쓸 수 있게 하는 기능입니다.

## 바꿀 것

- `LlmOpenAiEndpointConnectorSharedConfiguration`에 `apiKey` 필드를 추가하고 `@Secret`을 붙입니다. 키는 endpoint마다가 아니라 provider 단위 설정이라 shared 쪽에 둡니다.
- `sharedConfiguration/schema-form.json`에 `apiKey`를 추가합니다.
- provider 호출 부분에서 클라이언트 `Authorization`을 빼고, `apiKey`가 있으면 `Bearer` 헤더를 붙입니다.
- `apiKey`가 비어 있으면 아무 인증 헤더도 붙이지 않습니다. Ollama 같은 로컬 provider용입니다.

API 정의 예는 다음과 같습니다.

```json
"endpointGroups": [{
  "name": "llm-group",
  "type": "llm-openai",
  "sharedConfiguration": { "apiKey": "sk-test" },
  "endpoints": [{
    "name": "ollama",
    "type": "llm-openai",
    "inheritConfiguration": true,
    "configuration": { "baseUrl": "http://127.0.0.1:11434" }
  }]
}]
```

## 먼저 쓸 테스트

| # | 테스트 |
|---|---|
| 1 | provider로 가는 요청에 `Authorization: Bearer <설정한 키>`가 붙는다 (PLAN.md 테스트 2) |
| 2 | 클라이언트가 보낸 `Authorization`은 provider로 전달되지 않는다 (PLAN.md 테스트 3) |
| 3 | `apiKey`가 비어 있으면 provider로 가는 요청에 `Authorization`이 없다 |

모두 WireMock의 요청 검증(`verify(postRequestedFor(...).withHeader(...))`)으로 확인합니다.

## 구현 메모

- **키를 로그, 예외 메시지, 응답에 남기지 않습니다.** 설정 객체를 통째로 로그에 찍는 코드도 만들지 않습니다.
- `inheritConfiguration: true`여야 그룹의 `sharedConfiguration`이 쓰입니다. `false`면 endpoint의 `sharedConfigurationOverride`가 쓰입니다(`DefaultEndpointManager` 282~283줄).

## gateway-home 확인

Ollama는 `Authorization`을 확인하지 않아서 이 기능을 Ollama로는 검증할 수 없습니다. 자동 테스트가 주 검증입니다. curl로는 키를 설정해도 Ollama 호출이 그대로 되는지만 확인합니다.

- [x] `apiKey`를 넣은 `llm-api.json`으로 `/llm/v1/chat/completions`가 계속 동작함

## 완료 기준

- [x] 이전 단계 테스트와 이 단계 테스트 1~3 통과
- [x] 위 gateway-home 확인 항목 통과

## 열린 질문

- 키를 파일에 평문으로 두지 않는 방법. PLAN.md는 "설정이나 환경 변수"라고 했습니다. Gravitee secret provider나 EL로 환경 변수를 읽을 수 있는지(`@Secret` 필드의 EL 치환) 이 단계에서 확인하고, 안 되면 백로그로 넘깁니다.
- **보안 민감 변경**입니다(인증 헤더와 secret 처리). 커밋과 PR 설명에 그렇게 표시합니다.

## 결과

2026-11-30 완료.

**바뀐 것**

- `LlmOpenAiEndpointConnectorSharedConfiguration`(새 클래스): `@Secret apiKey` 하나. factory가 `sharedConfiguration` 문자열을 이 클래스로 읽고, 생성된 Evaluator로 EL과 secret을 치환합니다.
- connector: `apiKey`가 있으면 provider 요청에 `Authorization: Bearer <apiKey>`를 붙입니다. 없거나 공백이면 붙이지 않습니다.
- `ProviderCall.toString()`: 메서드와 경로만 출력합니다. record의 기본 `toString()`은 모든 필드를 출력해서, 누군가 이 객체를 로그에 찍으면 헤더의 키와 body의 프롬프트가 남기 때문입니다.
- `schemas/sharedConfiguration/schema-form.json`(새 파일): `apiKey` 항목

**테스트** (24개 통과)

| 테스트 | 내용 |
|---|---|
| factory | shared 설정의 `apiKey`가 connector에 들어감 / shared 설정이 없으면 `apiKey`가 `null` / shared 설정이 JSON이 아니거나 모르는 키가 있으면 connector를 만들지 않음 |
| Gateway | 키를 설정한 API(`/llm-keyed`)에서 클라이언트가 `Authorization: Bearer client-token`을 보내도 provider는 `Bearer sk-test`를 받음 / 키가 없는 API(`/llm`)에서는 provider 요청에 `Authorization`이 없음 |
| `ProviderCallTest` | `toString()`에 키와 프롬프트가 들어가지 않음 |

**gateway-home**

- 실행 중인 home의 `llm-api.json`에 임시로 `sharedConfiguration: {"apiKey": "sk-local-check"}`와 `inheritConfiguration: true`를 넣고 호출했습니다. Ollama 응답이 200으로 그대로 왔고, Gateway 로그에 키 문자열이 한 번도 나오지 않았습니다(`grep -c sk-local-check` → 0).
- 확인 뒤 `llm-api.json`을 원래대로(키 없음, 템플릿과 같음) 돌려놓았습니다.

**열린 질문의 답**

- 키를 평문 대신 환경 변수나 secret 저장소에서 읽는 방법은 **확인하지 않고 백로그로 넘겼습니다.** `@Secret` 필드라서 Gravitee의 secret EL(`{#secrets...}`)은 동작할 것으로 보이지만, 그러려면 secret provider 플러그인이 gateway-home에 있어야 합니다. 지금은 `apis/*.json`에 평문으로 넣어야 하므로, 실제 키를 쓸 때는 그 파일을 커밋하지 마세요.

## 코드 변경 기록

커밋: `82e03e2ac6` feat: inject the provider API key into llm-openai requests (9개 파일)

`<모듈>` = `gravitee-apim-plugin/gravitee-apim-plugin-endpoint/gravitee-apim-plugin-endpoint-llm-openai`

| 파일 | 변경 | 내용 |
|---|---|---|
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/``configuration/LlmOpenAiEndpointConnectorSharedConfiguration.java` | 추가 | shared 설정 클래스. `@Secret apiKey` 하나. `@ConfigurationEvaluator`로 Evaluator 생성 |
| `<모듈>/src/main/resources/schemas/sharedConfiguration/schema-form.json` | 추가 | `sharedConfiguration`의 스키마. `apiKey`(선택, EL 지원) |
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/``LlmOpenAiEndpointConnectorFactory.java` | 수정 | `sharedConfiguration` 문자열을 shared 설정 클래스로 읽고 Evaluator로 치환해 connector에 넘김 |
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/``LlmOpenAiEndpointConnector.java` | 수정 | 생성자가 shared 설정을 받음. `providerCall()`이 `apiKey`가 있으면 `Authorization: Bearer <apiKey>`를 붙임. 클라이언트 `Authorization`을 넘기지 않는 이유를 주석으로 남김 |
| `<모듈>/src/main/java/io/gravitee/plugin/endpoint/llm/openai/``provider/ProviderCall.java` | 수정 | `toString()` 재정의. 메서드와 경로만 출력하고 헤더(키)와 body(프롬프트)는 뺌 |
| `<모듈>/src/test/java/io/gravitee/plugin/endpoint/llm/openai/``LlmOpenAiEndpointConnectorFactoryTest.java` | 수정 | shared 설정 테스트 3개 추가(키가 들어감 / 없으면 `null` / 잘못되면 connector를 만들지 않음, 2가지 입력) |
| `<모듈>/src/test/java/io/gravitee/plugin/endpoint/llm/openai/``LlmOpenAiEndpointConnectorGatewayTest.java` | 수정 | 키 주입 테스트, 키 없을 때 `Authorization` 미전달 테스트 추가 |
| `<모듈>/src/test/java/io/gravitee/plugin/endpoint/llm/openai/``provider/ProviderCallTest.java` | 추가 | `toString()`에 키와 프롬프트가 없는지 확인 |
| `<모듈>/src/test/resources/apis/llm-api-with-key.json` | 추가 | 키를 설정한 테스트용 API(경로 `/llm-keyed`, 그룹 `sharedConfiguration.apiKey` = `sk-test`, `inheritConfiguration: true`) |

템플릿 `llm-api.json`은 바꾸지 않았습니다(키 없음). 저장소 밖에서는 `gateway-home/plugins/`의 zip을 바꿨고, `gateway-home/apis/llm-api.json`에 임시로 키를 넣었다가 원래대로 되돌렸습니다.

## 시행착오

### 1. "클라이언트 Authorization 미전달" 테스트는 처음부터 통과함

- **관찰**: 구현 전 RED 단계에서 새 테스트 중 키 주입 테스트만 실패했고, "키가 없으면 `Authorization`이 가지 않는다" 테스트는 이미 통과했습니다.
- **이유**: 3단계에서 provider로 넘기는 헤더를 `Content-Type`, `Accept` 허용 목록으로 정했기 때문에, 클라이언트의 `Authorization`은 이미 버려지고 있었습니다. 허용 목록 방식이 이 요구 사항을 먼저 만족시킨 셈입니다.
- **교훈**: 이 테스트는 지금은 "이미 되는 것"을 확인하지만, 나중에 누군가 허용 목록에 `Authorization`을 넣으면 실패해서 알려 줍니다. 그래서 지우지 않고 남겼습니다. 이 의도는 `providerCall` 위의 주석에도 적었습니다.

### 2. 의미 있는 RED를 보려고 배선을 먼저 함

- **상황**: 테스트가 `connector.sharedConfiguration`을 쓰니, 그대로 돌리면 컴파일 오류가 납니다. 컴파일 오류도 실패이긴 하지만 "키가 안 붙는다"는 동작을 확인한 것은 아닙니다.
- **해결**: 설정 클래스, factory에서 읽기, connector 필드까지만 먼저 만들고 헤더는 붙이지 않은 상태로 돌렸습니다. 그래서 WireMock의 `No requests exactly matched ... Authorization` 실패를 확인한 뒤 구현했습니다.

### 3. sharedConfiguration이 없을 때의 동작 확인

- **걱정**: 2단계의 `llm-api.json`처럼 `sharedConfiguration`이 없는 API에서는 factory가 `null`을 받습니다. 이것을 읽다가 실패해서 connector가 안 만들어지면 기존 API가 모두 깨집니다.
- **확인**: `PluginConfigurationHelper.readConfiguration`을 `javap -c`로 보니, 입력이 `null`이면 기본 생성자로 빈 객체를 만들어 돌려줍니다. 잘못된 JSON일 때만 `PluginConfigurationException`을 던집니다. 이 동작을 factory 테스트 두 개로 고정했습니다.

### 4. 비밀값이 새는 경로 점검

키를 다루는 코드라서 키가 밖으로 나갈 수 있는 길을 하나씩 확인했습니다.

| 경로 | 확인 결과 |
|---|---|
| 클라이언트 응답 | 키를 응답에 쓰는 코드 없음. 502 메시지에도 provider 정보 없음 |
| Gateway 로그 | connector의 WARN 로그는 `baseUrl`만 남김. gateway-home에서 실제로 키가 로그에 없음을 확인 |
| 객체 출력 | `ProviderCall`의 record 기본 `toString()`이 키를 담을 수 있어서 가림. 설정 클래스는 Lombok `@Getter`/`@Setter`만 써서 `toString()`이 없음 |
| 설정 파일 | `apis/*.json`에 평문으로 들어감. 템플릿에는 키를 넣지 않음 |
