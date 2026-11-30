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

## 코드 변경 기록

**저장소 코드는 바꾸지 않았습니다.** 저장소 밖에서 바꾼 것만 있습니다.

| 위치 | 변경 | 내용 |
|---|---|---|
| `~/.local/ollama/` | 추가 | Ollama v0.40.17 실행 파일(`bin/ollama`)과 라이브러리(`lib/`) |
| `~/.local/ollama-download/v0.40.17/` | 추가 | 받은 원본 압축 파일과 `sha256sum.txt` |
| `~/.ollama/models/` | 추가 | `qwen2.5:0.5b` 모델 |
| `gateway-home/apis/llm-baseline-api.json` | 추가 | 기존 http-proxy endpoint로 Ollama를 중계하는 비교용 API. `echo-api.json`을 복사해 id(`llm-baseline`), 경로(`/llm-baseline`), target(`http://127.0.0.1:11434`)만 바꿈. 템플릿에는 넣지 않음 |

## 시행착오

### 1. 최신 버전을 바로 쓰지 않음

- **상황**: 설치 시점(2026-11-30)의 최신 안정판은 v0.40.19였고, 나온 지 나흘밖에 안 됐습니다.
- **판단**: 갓 나온 릴리스는 문제가 발견되기 전일 수 있고, 공급망 공격 위험도 상대적으로 큽니다. 그래서 나온 지 2주가 넘은 v0.40.17을 골랐습니다.
- **확인 방법**: GitHub API로 릴리스 목록과 날짜를 봤습니다.
  ```bash
  curl -s 'https://api.github.com/repos/ollama/ollama/releases?per_page=15'
  ```

### 2. 공식 설치 스크립트 대신 압축 파일

- **상황**: 공식 `install.sh`는 sudo로 `/usr/local`에 설치하고 systemd 서비스를 등록합니다. 이 서버는 여러 사람이 같이 쓰고, root 권한을 쓰지 않는 것이 맞습니다.
- **해결**: 릴리스의 `ollama-linux-amd64.tar.zst`를 받아 `~/.local/ollama`에 풀었습니다. `.tar.zst`를 풀려면 `zstd`가 필요한데, 이 서버에는 `~/tool/cpp11/bin/zstd`에 있었습니다.

### 3. 체크섬 검증 스크립트가 실패함 (다운로드는 정상)

- **증상**: 다운로드와 검증을 한 번에 돌린 명령이 `sha256sum: expected.txt: no properly formatted SHA256 checksum lines found`로 실패했습니다.
- **원인**: 릴리스의 `sha256sum.txt`는 파일 이름 앞에 `./`가 붙은 형식(`<hash>  ./ollama-linux-amd64.tar.zst`)입니다. 제 grep 패턴은 `*` 접두사나 접두사 없는 형식만 찾아서, 해당 줄을 하나도 뽑지 못했습니다.
- **해결**: 실제 형식에 맞춰 줄을 뽑아 검증했습니다.
  ```bash
  grep '  ./ollama-linux-amd64.tar.zst$' sha256sum.txt | sha256sum -c -     # ./ollama-linux-amd64.tar.zst: OK
  ```
- **교훈**: 체크섬 파일 형식은 프로젝트마다 다릅니다. 패턴을 짜기 전에 파일을 먼저 열어 보세요.

### 4. 큰 파일은 `/home`에

- **상황**: 압축 파일이 약 1.5GB입니다. 이 서버의 `/tmp`는 다른 사용자와 같이 쓰는 2GB 파티션이고, 2026-11-27에 VS Code Java 언어 서버의 임시 파일로 가득 차서 디버거가 멈춘 적이 있습니다.
- **해결**: 다운로드, 설치, 모델을 모두 `/home` 아래(`~/.local/ollama-download`, `~/.local/ollama`, `~/.ollama/models`)에 두었습니다.

### 5. 기준선 확인 때 게이트웨이가 꺼져 있었음

- **증상**: `/llm-baseline`을 호출하려는데 28082 포트가 열려 있지 않았습니다. 이전 세션의 게이트웨이가 이미 내려가 있었습니다.
- **해결**: `scripts/gateway-home/gateway-home.sh run`으로 다시 띄우고, 로그에서 `API id[llm-baseline] ... has been deployed`를 확인한 뒤 호출했습니다.
- **교훈**: curl을 보내기 전에 `ss -tln | grep 28082`로 게이트웨이가 떠 있는지부터 확인하세요.
