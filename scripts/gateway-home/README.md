# gateway-home

DB도 Management API도 없이 Gateway 하나만 띄우는 실행 환경(`GRAVITEE_HOME`)을 만들고 실행합니다. API 정의는 `apis/` 폴더의 JSON 파일에서 읽습니다.

원래 이 폴더는 `gravitee-apim-distribution` 모듈이 조립합니다. 하지만 distribution은 Maven Central에 없는 플러그인 zip 수십 개를 요구하고, 이 브랜치에서는 모듈 자체를 지웠습니다. 그래서 필요한 파일만 모아 최소 구성으로 만듭니다.

## 사용법

```bash
scripts/gateway-home/gateway-home.sh build     # Gateway에 필요한 모듈만 mvn install (테스트 생략)
scripts/gateway-home/gateway-home.sh assemble  # 빌드 결과물로 gateway-home 만들기/갱신
scripts/gateway-home/gateway-home.sh run       # Gateway 실행 (포그라운드, Ctrl+C로 종료)
scripts/gateway-home/gateway-home.sh all       # build → assemble → run
```

처음에는 `all`을 실행하세요. 그다음부터는 코드를 고칠 때마다 다음 순서로 실행합니다.

```bash
scripts/gateway-home/gateway-home.sh build && scripts/gateway-home/gateway-home.sh assemble
scripts/gateway-home/gateway-home.sh run
```

실행되면 확인해 봅니다. 기본 API는 `/echo`를 `http://localhost:8081`로 프록시합니다.

```bash
python3 -m http.server 8081 --bind 127.0.0.1   # 다른 터미널에서 테스트 백엔드 실행
curl -i http://localhost:8082/echo/             # Gateway를 거쳐 백엔드 응답이 오면 성공
```

8082 포트를 이미 다른 프로그램이 쓰고 있으면 `<home>/config/gravitee.yml`의 `http.port`를 바꾸세요(예: 28082). 그 뒤 이 문서의 `curl` 예시와 스모크 테스트도 그 포트로 부릅니다(`GATEWAY_URL=http://localhost:28082`). 다른 프로그램이 8082에서 `404`를 돌려주면 Gateway의 오류처럼 보이니 주의하세요.

## LLM API (`/llm`)

`llm-api.json`은 `type: llm-proxy` API입니다. `/llm`으로 들어온 OpenAI 형식 요청을 `llm-proxy` reactor와 `llm-proxy` entrypoint가 받고, `llm-openai` endpoint 플러그인이 provider에 보냅니다. 기본 provider는 로컬 Ollama(`http://127.0.0.1:11434`)입니다. Ollama 설치와 호출 방법은 [docs/plans/llm-gw/ollama.md](../../docs/plans/llm-gw/ollama.md)를 보세요.

```bash
curl -s http://localhost:8082/llm/v1/chat/completions \
  -H 'Content-Type: application/json' \
  -d '{"model":"qwen2.5:0.5b","messages":[{"role":"user","content":"hi"}]}'
curl -s http://localhost:8082/llm/v1/models
```

| 동작 | 내용 |
|---|---|
| 허용 경로 | `llm-proxy` entrypoint가 `POST /v1/chat/completions`, `GET /v1/models`만 endpoint로 넘깁니다. 경로와 메서드가 정확히 같아야 합니다(끝의 `/`, 대소문자 차이도 거절) |
| 거절 | 그 밖의 요청은 entrypoint에서 끝나며, API 정책과 endpoint를 거치지 않고 `404`와 OpenAI 형식 오류로 답합니다. `{"error":{"message":"Path not allowed: POST /v1/files","type":"invalid_request_error","param":null,"code":"path_not_allowed"}}`. 클라이언트가 `Accept` 헤더를 보내지 않으면 같은 내용이 `text/plain`으로 갑니다 |
| 전달 헤더 | provider로는 클라이언트의 `Content-Type`, `Accept`만 보냅니다. 클라이언트의 `Authorization`은 보내지 않습니다 |
| 인증 | `apiKey`를 설정하면 `Authorization: Bearer <apiKey>`를 붙입니다 |
| 사용량 로그 | 요청 한 건이 끝날 때 `llm-proxy` reactor가 `logs/gravitee.log`에 INFO 한 줄을 남깁니다. 거절되거나 실패한 요청(401, 404, 502, provider 오류)도 남습니다. `llm.usage api=llm-api plan=keyless-plan application=1 status=200 stream=- requested_model=qwen2.5:0.5b model=qwen2.5:0.5b prompt_tokens=31 completion_tokens=10 total_tokens=41`. 값이 없으면 `-`입니다. 필드 설명은 reactor의 [README](../../gravitee-apim-plugin/gravitee-apim-plugin-reactor/gravitee-apim-plugin-reactor-llm-proxy/README.adoc)에 있습니다 |
| provider 연결 실패 | `502` (`The LLM provider could not be reached`) |
| 모델 라우팅 | endpoint 그룹의 `sharedConfiguration.models`에 그 그룹이 맡는 모델을 적으면, 채팅 요청은 `model`을 맡은 그룹으로 갑니다. 표에 없는 모델은 provider를 부르지 않고 `404`(`"code":"model_not_found"`), `model`이 없으면 `400`. `GET /v1/models`는 provider를 부르지 않고 표의 모델 목록으로 답합니다. 어느 그룹에도 `models`가 없으면 라우팅하지 않고 모든 요청이 기본 그룹으로 갑니다 |
| 넘기기 | 같은 모델을 여러 그룹이 맡으면 그룹 순서대로 부릅니다. 연결 실패, `5xx`, `429`면 클라이언트에 아무것도 보내기 전에 다음 그룹으로 넘깁니다(`handing over` warn 로그). 마지막 그룹도 실패하면 그 응답을 그대로 전달합니다. 응답하지 않고 매달린 provider는 넘기지 못합니다(provider 타임아웃 없음) |
| 토큰 한도 | `llm-proxy` entrypoint 설정의 `tokenLimits`로 플랜마다 기간(`MINUTE`, `HOUR`, `DAY`)당 토큰 수를 정합니다. 애플리케이션별로 세고, 다 쓴 애플리케이션의 요청은 provider를 부르지 않고 `429`(`"code":"rate_limit_exceeded"`). 쓴 양은 응답을 다 보낸 뒤 `total_tokens`로 더하고, Gateway 메모리에만 있어 재시작이나 재배포하면 0이 됩니다. 동시에 들어온 요청은 한도를 조금 넘을 수 있습니다 |
| 스트리밍 | `"stream": true`이면 provider의 이벤트가 오는 대로 전달됩니다. Gateway가 provider 요청에 `stream_options.include_usage`를 넣어 사용량 줄에 토큰 수를 남기고, 클라이언트가 직접 요청하지 않았으면 그 사용량 이벤트는 전달하지 않습니다. 응답 단계에서 body를 다루는 정책을 API에 넣으면 그 정책이 스트림을 끝까지 모읍니다 |

설정 항목은 다음과 같습니다.

| 위치 | 항목 | 설명 |
|---|---|---|
| endpoint `configuration` | `baseUrl` (필수) | provider 주소. `/v1`은 붙이지 않습니다. 예: `http://127.0.0.1:11434`, `https://api.openai.com` |
| endpoint group `sharedConfiguration` | `apiKey` (선택) | provider 키. endpoint에 `"inheritConfiguration": true`가 있어야 그룹 설정이 쓰입니다 |
| endpoint group `sharedConfiguration` | `models` (선택) | 이 그룹이 맡는 모델 이름 목록. 이름이 정확히 같아야 합니다. 그룹 이름과 endpoint 이름은 서로 다르게 지으세요(같으면 그 endpoint만 불림) |
| entrypoint `configuration` | `tokenLimits` (선택) | `[{"plan": "<플랜 id>", "tokens": 100000, "period": "MINUTE"}]`. 적지 않은 플랜은 제한 없음 |

```json
"endpointGroups": [{
  "name": "llm-group",
  "type": "llm-openai",
  "sharedConfiguration": { "apiKey": "sk-..." },
  "endpoints": [{
    "name": "provider",
    "type": "llm-openai",
    "inheritConfiguration": true,
    "configuration": { "baseUrl": "https://api.openai.com" }
  }]
}]
```

템플릿에는 같은 Ollama를 쓰는 LLM API가 셋 있습니다.

| 파일 | 경로 | 보여 주는 것 |
|---|---|---|
| `llm-api.json` | `/llm` | 라우팅 표(`qwen2.5:0.5b` → `ollama` 그룹) |
| `llm-failover-api.json` | `/llm-failover` | 넘기기. 첫 그룹 `offline`은 아무도 듣지 않는 포트라 모든 요청이 `ollama`로 넘어감 |
| `llm-limited-api.json` | `/llm-limited` | 토큰 한도. keyless 플랜에 1분 1토큰이라, 그 분의 첫 요청 뒤로는 `429` |

실제 `apiKey`는 지금 `apis/*.json`에 평문으로 들어갑니다. 키를 넣은 파일은 커밋하지 마세요. 템플릿 `llm-api.json`에는 키가 없습니다.

## 스모크 테스트

Gateway, echo 백엔드, Ollama가 떠 있는 상태에서 실행합니다. 확인마다 `PASS`/`FAIL` 한 줄을 출력하고, 하나라도 실패하면 exit 1로 끝납니다.

```bash
scripts/gateway-home/smoke.sh
GATEWAY_URL=http://localhost:28082 scripts/gateway-home/smoke.sh   # 포트를 바꿨을 때
```

| 확인 | 기대 |
|---|---|
| `GET /echo/` | 200 |
| `GET /llm/v1/models` | 200, 라우팅 표의 모델(`"id":"qwen2.5:0.5b"`) |
| `POST /llm/v1/chat/completions` | 200, `"choices"` |
| 사용량 로그 | 위 요청 뒤 `logs/gravitee.log`에 `api=llm-api`, `status=200`, 숫자 토큰 수가 있는 `llm.usage` 줄이 새로 생김 |
| `POST /llm/v1/files` | 404, `"code":"path_not_allowed"` |
| 거절된 요청의 사용량 로그 | 위 요청 뒤 `status=404`, 토큰 수 `-`인 줄이 새로 생김. endpoint까지 가지 않은 요청도 reactor가 기록함을 확인 |
| 표에 없는 모델 | 404, `"code":"model_not_found"`, 사용량 줄에 `requested_model=no-such-model` |
| `"stream": true` 요청 | 200, `data: [DONE]`으로 끝나고 이벤트가 셋 이상. Gateway가 넣은 사용량 이벤트(`"choices":[]`)는 없음. 사용량 줄에 `stream=true`와 토큰 수 |
| `POST /llm-failover/v1/chat/completions` | 200. 첫 그룹이 연결되지 않으므로 넘기기가 되어야 성공 |
| `POST /llm-limited/v1/chat/completions` 두 번 | 두 번째가 429, `"code":"rate_limit_exceeded"`, 사용량 줄에 `status=429`. 두 요청이 분 경계에 걸치면 실패할 수 있음 |

| 변수 | 기본값 | 설명 |
|---|---|---|
| `GATEWAY_URL` | `http://localhost:8082` | Gateway 주소 |
| `GATEWAY_HOME` | 저장소 옆 `../gateway-home` | 사용량 로그를 읽을 home |
| `LLM_MODEL` | `qwen2.5:0.5b` | provider가 가진 모델 |

## 환경 변수

| 변수 | 기본값 | 설명 |
|---|---|---|
| `GATEWAY_HOME` | 저장소 옆 `../gateway-home` | 만들 폴더 위치 |
| `JAVA_HOME` | `~/.sdkman/candidates/java/25.0.4-tem` (있으면) | JDK 25 |
| `MVN` | PATH의 `mvn` | Maven 3.9 이상 |

## 사전 조건

- **JDK 25**, **Maven 3.9 이상**
- **`~/.m2`에 Gravitee upstream artifact가 설치되어 있어야 합니다.** `gravitee-common` 5.2.2, `gravitee-node` 9.17.0처럼 루트 pom이 요구하는 Gravitee 라이브러리 일부는 Maven Central에 없고 Gravitee의 비공개 피드에만 있습니다. 그래서 GitHub 공개 저장소의 고정 커밋을 직접 빌드해서 로컬에 설치해 두어야 합니다. 방법은 저장소 루트의 `fresh-clone-build-prompt.md`를 참고하세요. 루트 pom의 버전이 바뀌면 바뀐 라이브러리만 다시 빌드하면 됩니다.

## 각 명령이 하는 일

### `build`
standalone bootstrap과 container, 그리고 아래 플러그인 모듈과 그 의존 모듈(`-am`)만 `mvn install -DskipTests` 합니다. 라이선스와 prettier 검증은 그대로 실행됩니다.

### `assemble`
| 대상 | 처리 |
|---|---|
| `bin/gravitee` | 템플릿에서 매번 복사 (Gravitee 원본 실행 스크립트) |
| `config/gravitee.yml`, `config/logback.xml` | **없을 때만** 템플릿에서 복사. 직접 고친 설정은 유지됨 |
| `apis/` | **비어 있을 때만** 템플릿의 API 정의를 모두 복사. 직접 만든 API 정의는 유지됨. 이미 있는 home에 새 템플릿을 쓰려면 `template/apis/`에서 직접 복사 |
| `lib/` | 매번 비우고 다시 채움: bootstrap과 container jar, container의 런타임 의존성 |
| `plugins/` | 매번 비우고 다시 채움 (아래 표) |

| 플러그인 | 출처 | 왜 필요한가 |
|---|---|---|
| `entrypoint-http-proxy`, `endpoint-http-proxy` | 이 저장소 빌드 | V4 HTTP 프록시 |
| `reactor-llm-proxy` | 이 저장소 빌드 | `type: llm-proxy` API를 실행하고, 요청마다 사용량 한 줄을 기록함. 없으면 `/llm`은 404 |
| `entrypoint-llm-proxy` | 이 저장소 빌드 | `/llm` API의 클라이언트 쪽 입구. 허용 경로 확인과 OpenAI 형식 오류 |
| `endpoint-llm-openai` | 이 저장소 빌드 | `/llm` API의 provider 연결 (OpenAI 호환). provider 키를 넣고, 응답의 모델과 토큰 수를 reactor에 넘김. `llm-proxy` entrypoint 뒤에서만 선택됨 |
| `repository-noop` | 이 저장소 빌드 | DB 없이 실행 (`type: none`) |
| `gateway-services-sync` | 이 저장소 빌드 | local sync가 이 플러그인 안에 있음 |
| `node-cluster-plugin-standalone`, `node-cache-plugin-standalone` | `~/.m2` (루트 pom의 `gravitee-node.version`) | 없으면 `NoClusterManagerException`으로 기동 실패 |
| `policy-keyless` 5.0.0 | Maven Central | Keyless 플랜이 정책 플러그인으로 구현되어 있음 |

jar나 zip이 없으면 `build`를 먼저 하라는 메시지를 내고 멈춥니다. IntelliJ에서 Maven `clean`이나 `compile`만 실행하면 `target/`에 jar와 zip이 없는 상태가 되니 주의하세요.

### `run`
`bin/gravitee`를 실행합니다. 이때 `-Dgravitee.gateway.log.dir=<home>/logs`를 넣어 로그를 `logs/gravitee.log`에 남깁니다. 원래 배포본에서는 패키징이 이 값을 넣어 주는데, 없으면 logback이 `gravitee.gateway.log.dir_IS_UNDEFINED` 폴더를 만듭니다.

## 만들어지는 폴더

```
gateway-home/
├── bin/gravitee          실행 스크립트
├── config/
│   ├── gravitee.yml      포트 8082, 저장소 type: none, local sync 켜기, 리포터·heartbeat·metrics 끄기
│   └── logback.xml
├── lib/                  classpath (jar 약 250개)
├── plugins/              플러그인 zip 8개
├── apis/                 local sync가 읽는 API 정의
└── logs/                 gravitee.log
```

## API 정의 파일 형식

local sync는 API 정의를 그대로 읽지 않습니다. Management API가 DB에 남기는 **배포 이벤트** 모양으로 감싼 파일을 읽습니다.

```json
{
  "apiEvent": {
    "id": "evt-echo-api",
    "type": "PUBLISH_API",
    "payload": "<repository Api 모델 JSON을 문자열로>",
    "properties": { "api_id": "echo-api", "deployment_number": "1" }
  }
}
```

- `payload`는 `io.gravitee.repository.management.model.Api`를 **JSON 문자열로** 넣은 것입니다. 그 안의 `definition`도 V4 API 정의(`io.gravitee.definition.model.v4.Api`)를 다시 **문자열로** 넣습니다. 즉 이중으로 감싸여 있습니다.
- `payload`의 `definitionVersion`은 `"V4"`가 아니라 **`"4.0.0"`** 으로 써야 합니다. 다르게 쓰면 V2로 해석되어 배포에 실패합니다.
- `lifecycleState`가 `"STARTED"`여야 요청을 받습니다.
- 플랜의 보안 타입(`key-less`, `api-key`, `jwt` 등)마다 해당 **정책 플러그인 zip**이 `plugins/`에 있어야 합니다.
- 파일을 추가하거나 고치거나 지우면 **재시작 없이** 바로 배포, 재배포, 해제됩니다.

파일 하나를 직접 만드는 대신 `template/apis/echo-api.json`을 복사해서 고치는 게 편합니다.

## 주의할 점

- local sync는 코드 주석에 *"INTERNAL USE ONLY ... not production ready"* 라고 적혀 있는 테스트용 모드입니다. 분석과 로컬 실험용으로만 쓰세요.
- 실행 로그의 Kubernetes 설정 ERROR(k8s 환경이 아니라서), EL whitelist WARN, health probe 바인딩 ERROR는 기동과 프록시 동작에 영향이 없습니다.
- 플러그인은 기동할 때만 읽습니다. `plugins/`를 바꾸면 Gateway를 재시작해야 합니다.

## 파일 구성

```
scripts/gateway-home/
├── gateway-home.sh
├── smoke.sh                    실행 중인 Gateway에 대한 스모크 테스트
├── README.md
└── template/
    ├── bin/gravitee            master의 gravitee-apim-distribution-standalone-gateway에서 복사 (수정 없음)
    ├── config/logback.xml      위와 같음 (라이선스 헤더만 이 저장소 형식으로 바꿈)
    ├── config/gravitee.yml     최소 구성용으로 새로 작성
    └── apis/
        ├── echo-api.json       테스트용 V4 프록시 API (`/echo`)
        ├── llm-api.json        LLM API (`/llm`, Ollama, 키 없음, 라우팅 표)
        ├── llm-failover-api.json   넘기기 예시 (`/llm-failover`)
        └── llm-limited-api.json    토큰 한도 예시 (`/llm-limited`)
```
