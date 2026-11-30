# 1단계: Ollama 설치와 기준선 확인

## 목표

플러그인을 만들기 전에 **두 가지를 따로따로** 확인합니다.

1. Ollama가 이 서버에서 OpenAI 호환 API로 응답한다.
2. 기존 `http-proxy` endpoint만으로 Gateway → Ollama 중계가 된다.

이후 단계에서 문제가 생기면 "Ollama 문제인지, Gateway 문제인지, 내 플러그인 문제인지"를 이 기준선으로 가릅니다.

## 할 일

### Ollama 설치 (root 없이)

- [ ] Ollama 공식 GitHub 릴리스에서 Linux amd64 압축 파일을 **`/home` 아래**(예: `~/.local/ollama`)에 받아 풉니다. `/tmp`는 2GB 공유 파티션이라 쓰지 않습니다. 설치 스크립트(`install.sh`)는 sudo가 필요하므로 쓰지 않습니다.
- [ ] 로컬에서만 받도록 띄웁니다.
  ```bash
  OLLAMA_HOST=127.0.0.1:11434 ~/.local/ollama/bin/ollama serve
  ```
- [ ] 작은 모델을 받습니다. GPU가 없으면 CPU로 돌기 때문에 작은 모델이 좋습니다. 모델은 기본적으로 `~/.ollama/models`에 저장됩니다.
  ```bash
  ~/.local/ollama/bin/ollama pull qwen2.5:0.5b
  ```
- [ ] 직접 호출해서 응답과 `usage` 필드를 확인합니다. 6단계에서 이 형식을 씁니다.
  ```bash
  curl -s http://127.0.0.1:11434/v1/chat/completions \
    -H 'Content-Type: application/json' \
    -d '{"model":"qwen2.5:0.5b","messages":[{"role":"user","content":"hi"}]}'
  curl -s http://127.0.0.1:11434/v1/models
  ```

### 기존 http-proxy로 기준선 만들기

- [ ] `gateway-home/apis/echo-api.json`을 복사해 `llm-baseline-api.json`을 만듭니다. 바꿀 곳은 다음과 같습니다.
  - API id와 name: `llm-baseline`
  - listener path: `/llm-baseline`
  - endpoint `configuration.target`: `http://127.0.0.1:11434`
- [ ] Gateway를 띄우고 curl로 확인합니다.
  ```bash
  curl -s http://localhost:28082/llm-baseline/v1/chat/completions \
    -H 'Content-Type: application/json' \
    -d '{"model":"qwen2.5:0.5b","messages":[{"role":"user","content":"hi"}]}'
  ```
- [ ] (선택) 디버거로 `HttpProxyEndpointConnectorFactory.createConnector`에 breakpoint를 걸고, `configuration` 인자에 `{"target":"http://127.0.0.1:11434"}` 문자열이 들어오는 것을 봅니다. 2단계에서 만들 factory가 받을 값이 이것입니다.

이 단계는 Java 코드를 바꾸지 않아서 자동 테스트가 없습니다.

## 완료 기준

- [x] Ollama 직접 호출이 `choices`와 `usage`가 담긴 JSON을 돌려줌
- [x] `/llm-baseline/v1/chat/completions`가 같은 형식의 응답을 돌려줌
- [x] `/llm-baseline/v1/models`가 모델 목록을 돌려줌

## 열린 질문

- Ollama를 계속 띄워 둘 방법: 터미널에 띄워 두기, `nohup`, 사용자 systemd 서비스(`systemctl --user`) 중 무엇으로 할지
- `llm-baseline-api.json`을 `scripts/gateway-home/template/apis/`에도 넣을지. 넣으면 새로 assemble한 home에도 생기지만, Ollama가 없는 환경에서는 그 API만 실패합니다.

## 결과

2026-11-30 완료. Ollama를 띄우고 호출하는 자세한 방법은 [ollama.md](ollama.md)에 정리했습니다.

**설치**

- Ollama **v0.40.17**(2026-11-10 릴리스)을 썼습니다. 최신판(v0.40.19)은 나온 지 며칠밖에 안 돼서, 2주 넘게 지난 버전을 골랐습니다.
- 받은 파일: `ollama-linux-amd64.tar.zst`(약 1.5GB). 릴리스의 `sha256sum.txt`로 검증했고, 받은 원본은 `~/.local/ollama-download/v0.40.17/`에 있습니다.
- 설치 위치: `~/.local/ollama` (`bin/ollama`, `lib/`)
- 모델: `qwen2.5:0.5b` (약 380MB, `~/.ollama/models`). GPU가 없어 CPU로 돌고, 짧은 질문 하나에 0.5~1.3초 걸립니다.

**띄우는 방법 (열린 질문의 임시 답)**

우선 `nohup`으로 띄웠습니다. 서버를 재부팅하면 다시 띄워야 합니다.

```bash
cd ~ && OLLAMA_HOST=127.0.0.1:11434 nohup ~/.local/ollama/bin/ollama serve > ~/.local/ollama/serve.log 2>&1 < /dev/null &
curl -s http://127.0.0.1:11434/api/version     # {"version":"0.40.17"}
pkill -u "$USER" -f '[o]llama serve'           # 끌 때
```

**확인한 응답**

직접 호출과 Gateway(`/llm-baseline`)를 거친 호출 모두 200이었고, 형식도 같았습니다.

```json
{"id":"chatcmpl-22","object":"chat.completion","created":1795999038,"model":"qwen2.5:0.5b",
 "system_fingerprint":"fp_ollama",
 "choices":[{"index":0,"message":{"role":"assistant","content":"Hello! How can I assist you today?"},"finish_reason":"stop"}],
 "usage":{"prompt_tokens":30,"prompt_tokens_details":{"cached_tokens":29},"completion_tokens":10,"total_tokens":40}}
```

`/v1/models`는 `{"object":"list","data":[{"id":"qwen2.5:0.5b",...}]}`를 돌려줍니다. 기존 `/echo`도 그대로 200입니다.

**발견한 점**

- `usage`에는 세 토큰 수 외에 `prompt_tokens_details.cached_tokens`도 있습니다. 6단계 사용량 파싱에서 이 중첩 필드를 무시해도 되게 만들어야 합니다.
- `llm-baseline-api.json`은 지금 실행 중인 home(`gateway-home/apis/`)에만 두었고, 템플릿에는 넣지 않았습니다. Ollama가 없는 환경에서 assemble하면 이 API만 실패하기 때문입니다.
- http-proxy의 기본 타임아웃 안에서 응답이 왔습니다. 더 큰 모델이나 긴 응답에서는 타임아웃을 다시 봐야 합니다(3단계 열린 질문).
