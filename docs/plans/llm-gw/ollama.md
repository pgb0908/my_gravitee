# Ollama 사용법

LLM Gateway 플러그인을 개발하고 확인할 때 쓰는 로컬 Ollama의 사용법입니다. 아래 출력은 모두 2026-11-30에 이 서버에서 실제로 실행한 결과입니다.

## 한눈에 보기

| 항목 | 값 |
|---|---|
| 버전 | 0.40.17 |
| 실행 파일 | `~/.local/ollama/bin/ollama` |
| 주소 | `http://127.0.0.1:11434` (이 서버 안에서만 접근 가능) |
| 모델 | `qwen2.5:0.5b` (494M 파라미터, Q4_K_M 양자화, 디스크 약 380MB) |
| 모델 저장 위치 | `~/.ollama/models` |
| 서버 로그 | `~/.local/ollama/serve.log` |
| 인증 | 없음. `Authorization` 헤더를 보내도 무시합니다 |

CLI 명령은 접속할 서버 주소를 `OLLAMA_HOST`로 받습니다. 매번 붙이기 번거로우면 셸에 등록해 두세요.

```bash
export OLLAMA_HOST=127.0.0.1:11434
alias ollama=~/.local/ollama/bin/ollama
```

아래 예시는 이 두 줄을 실행했다고 가정합니다.

## 서버 관리

```bash
# 띄우기 (재부팅 후에도 이렇게 다시 띄움)
cd ~ && nohup ollama serve > ~/.local/ollama/serve.log 2>&1 < /dev/null &

# 떠 있는지 확인
curl -s http://127.0.0.1:11434/api/version        # {"version":"0.40.17"}
pgrep -af '[o]llama serve'

# 로그 보기
tail -f ~/.local/ollama/serve.log

# 끄기
pkill -u "$USER" -f '[o]llama serve'
```

`OLLAMA_HOST`를 `127.0.0.1`로 두어야 외부에 열리지 않습니다. `0.0.0.0`으로 바꾸지 마세요. 인증이 없어서 같은 망의 누구나 쓸 수 있게 됩니다.

## 모델 관리

```bash
ollama pull qwen2.5:0.5b     # 받기
ollama list                  # 받은 모델 목록
ollama ps                    # 지금 메모리에 올라가 있는 모델
ollama rm qwen2.5:0.5b       # 지우기
```

- 모델은 첫 요청 때 메모리에 올라가고, 한동안 요청이 없으면 내려갑니다. 그래서 첫 요청만 조금 느립니다.
- GPU가 없어서 CPU로 돕니다. 0.5B 모델은 짧은 질문에 0.5~1.3초 걸렸습니다. 큰 모델(7B 이상)은 훨씬 느리고 메모리도 많이 씁니다.

## OpenAI 호환 API

Gateway 플러그인이 중계할 대상은 이 API입니다. 경로가 모두 `/v1/`로 시작합니다.

### 채팅: `POST /v1/chat/completions`

가장 기본적인 호출입니다.

```bash
curl -s http://127.0.0.1:11434/v1/chat/completions \
  -H 'Content-Type: application/json' \
  -d '{"model":"qwen2.5:0.5b","messages":[{"role":"user","content":"hi"}]}'
```

```json
{
  "id": "chatcmpl-531",
  "object": "chat.completion",
  "created": 1795999024,
  "model": "qwen2.5:0.5b",
  "system_fingerprint": "fp_ollama",
  "choices": [
    {
      "index": 0,
      "message": { "role": "assistant", "content": "Hello! How may I assist you today?" },
      "finish_reason": "stop"
    }
  ],
  "usage": {
    "prompt_tokens": 30,
    "prompt_tokens_details": { "cached_tokens": 0 },
    "completion_tokens": 10,
    "total_tokens": 40
  }
}
```

**요청 필드**

| 필드 | 필수 | 뜻 |
|---|---|---|
| `model` | 예 | 모델 이름. `ollama list`에 있는 이름이어야 함 |
| `messages` | 예 | 대화 목록. 각 항목은 `role`과 `content` |
| `messages[].role` | 예 | `system`(지시), `user`(사용자), `assistant`(이전 응답) |
| `temperature` | 아니요 | 0이면 거의 같은 답, 높을수록 다양한 답 |
| `max_tokens` | 아니요 | 생성할 최대 토큰 수. 넘으면 `finish_reason`이 `length` |
| `stream` | 아니요 | `true`면 한 번에 주지 않고 조각(SSE)으로 나눠 보냄 |
| `stream_options.include_usage` | 아니요 | 스트리밍에서 마지막에 `usage`를 보내달라는 옵션 |

**응답 필드**

| 필드 | 뜻 |
|---|---|
| `choices[0].message.content` | 생성된 답 |
| `choices[0].finish_reason` | `stop`(자연스럽게 끝남), `length`(`max_tokens`에서 잘림) |
| `usage.prompt_tokens` | 입력 토큰 수. 대화 템플릿 때문에 "hi" 한 단어도 30토큰 정도 됨 |
| `usage.completion_tokens` | 생성 토큰 수 |
| `usage.total_tokens` | 합계 |
| `usage.prompt_tokens_details.cached_tokens` | 이전 요청에서 재사용한 입력 토큰 수. Ollama가 덧붙이는 중첩 필드 |

system 메시지와 옵션을 함께 쓴 예입니다.

```bash
curl -s http://127.0.0.1:11434/v1/chat/completions \
  -H 'Content-Type: application/json' \
  -d '{
    "model": "qwen2.5:0.5b",
    "messages": [
      {"role": "system", "content": "Answer in one word."},
      {"role": "user", "content": "Capital of France?"}
    ],
    "temperature": 0,
    "max_tokens": 5
  }'
```

```json
{"id":"chatcmpl-706","object":"chat.completion","created":1795999116,"model":"qwen2.5:0.5b","system_fingerprint":"fp_ollama",
 "choices":[{"index":0,"message":{"role":"assistant","content":"Paris"},"finish_reason":"stop"}],
 "usage":{"prompt_tokens":22,"prompt_tokens_details":{"cached_tokens":3},"completion_tokens":2,"total_tokens":24}}
```

여러 번 주고받는 대화는 이전 질문과 답을 `messages`에 차례로 넣어서 보냅니다. 서버는 대화를 기억하지 않습니다.

```json
"messages": [
  {"role": "user", "content": "My name is Kim."},
  {"role": "assistant", "content": "Nice to meet you, Kim."},
  {"role": "user", "content": "What is my name?"}
]
```

### 스트리밍: `"stream": true`

`curl -N`을 붙이면 조각이 오는 대로 화면에 찍힙니다.

```bash
curl -s -N http://127.0.0.1:11434/v1/chat/completions \
  -H 'Content-Type: application/json' \
  -d '{"model":"qwen2.5:0.5b","messages":[{"role":"user","content":"Say hi"}],"stream":true,"max_tokens":4}'
```

응답은 `Content-Type: text/event-stream`이고, `data: <JSON>` 줄이 빈 줄로 구분되어 이어지다가 `data: [DONE]`으로 끝납니다. 아래는 각 줄을 줄인 것입니다.

```
data: {"id":"chatcmpl-582","object":"chat.completion.chunk",...,"choices":[{"index":0,"delta":{"role":"assistant","content":"Hello"},"finish_reason":null}]}

data: {...,"choices":[{"index":0,"delta":{"content":"!"},"finish_reason":null}]}

data: {...,"choices":[{"index":0,"delta":{"content":" How"},"finish_reason":null}]}

data: {...,"choices":[{"index":0,"delta":{"content":" can"},"finish_reason":null}]}

data: {...,"choices":[{"index":0,"delta":{},"finish_reason":"length"}]}

data: [DONE]
```

- 조각에는 `message` 대신 `delta`가 있고, 새로 생성된 부분만 담깁니다.
- **기본적으로 스트리밍에는 `usage`가 없습니다.** `"stream_options":{"include_usage":true}`를 보내면 `[DONE]` 직전에 `choices`가 빈 조각 하나가 더 오고, 거기에 `usage`가 담깁니다. Ollama는 여기에 `timings`(처리 속도 정보)도 덧붙입니다.

```
data: {...,"choices":[],"usage":{"prompt_tokens":31,"prompt_tokens_details":{"cached_tokens":30},"completion_tokens":3,"total_tokens":34},"timings":{"prompt_n":31,"prompt_ms":13,...,"predicted_per_second":96.77}}

data: [DONE]
```

### 모델 목록: `GET /v1/models`

```bash
curl -s http://127.0.0.1:11434/v1/models
```

```json
{"object":"list","data":[{"id":"qwen2.5:0.5b","object":"model","created":1795999019,"owned_by":"library"}]}
```

## 오류 응답

| 상황 | 상태 | body |
|---|---|---|
| 없는 모델 | 404 | `{"error":{"message":"model 'nope' not found","type":"not_found_error","param":null,"code":null}}` |
| 잘못된 JSON | 400 | `{"error":{"message":"invalid character 'b' looking for beginning of object key string","type":"invalid_request_error","param":null,"code":null}}` |
| 없는 경로 (예: `POST /v1/files`) | 404 | `404 page not found` (**JSON이 아닌 일반 텍스트**) |

## Gateway를 거쳐 호출하기

Gateway(포트 28082)에 배포한 API의 context path를 앞에 붙이면 됩니다. 나머지 경로와 body는 같습니다.

| API | 경로 | endpoint |
|---|---|---|
| `llm-baseline` (1단계) | `/llm-baseline` | 기존 `http-proxy`, target `http://127.0.0.1:11434` |
| `llm` (2단계부터) | `/llm` | 새 `llm-openai` 플러그인 |

```bash
curl -s http://localhost:28082/llm-baseline/v1/chat/completions \
  -H 'Content-Type: application/json' \
  -d '{"model":"qwen2.5:0.5b","messages":[{"role":"user","content":"hi"}]}'

curl -s http://localhost:28082/llm-baseline/v1/models
```

스트리밍도 `http-proxy`를 거쳐 그대로 옵니다. 응답 헤더는 `Content-Type: text/event-stream`, `transfer-encoding: chunked`였습니다.

## 네이티브 API (참고)

Ollama에는 `/v1/` 말고 자체 API(`/api/...`)도 있습니다. 플러그인은 OpenAI 호환 API만 다루지만, 상태 확인에는 편합니다.

| 호출 | 용도 |
|---|---|
| `GET /api/version` | 서버 버전 |
| `GET /api/tags` | 받은 모델 목록과 상세 정보(크기, 양자화 등). `ollama list`와 같음 |
| `GET /api/ps` | 메모리에 올라가 있는 모델. `ollama ps`와 같음 |

## 플러그인 개발에 주는 시사점

| 사실 | 영향을 받는 단계 |
|---|---|
| 없는 경로의 404는 JSON이 아닌 일반 텍스트 | 5단계: Gateway가 먼저 OpenAI 형식으로 거절하므로 클라이언트가 이 응답을 볼 일이 없어짐. 6단계: JSON이 아닌 응답이 와도 사용량 파싱이 실패하면 안 됨 |
| 오류 응답은 `{"error": {...}}` 형식이고 `usage`가 없음 | 6단계: `usage`가 없는 응답도 그대로 전달 |
| `usage`에 `prompt_tokens_details` 같은 중첩 필드와, 스트리밍의 `timings` 같은 Ollama 전용 필드가 있음 | 6단계: 알려진 필드만 읽고 나머지는 무시 |
| 스트리밍의 `usage`는 `stream_options.include_usage`를 보낸 경우에만 마지막 조각에 옴 | 백로그(스트리밍 사용량 집계) |
| `Authorization`을 확인하지 않음 | 4단계: 인증 주입은 Ollama로 검증할 수 없고 WireMock 테스트로 검증 |
