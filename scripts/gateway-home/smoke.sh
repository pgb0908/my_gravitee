#!/usr/bin/env bash
#
# Copyright © 2015 The Gravitee team (http://gravitee.io)
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.
#

# Smoke checks against a running gateway home: the echo API and the llm-openai API.
# Prints one PASS/FAIL line per check and exits non-zero when any check fails.
#
# Usage: smoke.sh
#
# Environment:
#   GATEWAY_URL   gateway base URL (default: http://localhost:8082, the template's port)
#   GATEWAY_HOME  gateway home whose logs/gravitee.log holds the usage lines (default: <repo>/../gateway-home)
#   LLM_MODEL     model the provider serves (default: qwen2.5:0.5b)
#
# Needs the echo backend behind /echo and the provider behind /llm (a local Ollama) to be up.

set -uo pipefail

script_dir=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$script_dir/../.." && pwd)
gateway=${GATEWAY_URL:-http://localhost:8082}
home=${GATEWAY_HOME:-"$(dirname "$repo")/gateway-home"}
model=${LLM_MODEL:-qwen2.5:0.5b}
log="$home/logs/gravitee.log"

failures=0
body_file=$(mktemp)
trap 'rm -f "$body_file"' EXIT

# check <name> <expected status> <expected body fragment or ""> <curl args...>
check() {
    local name=$1 expected_status=$2 expected_fragment=$3 status
    shift 3
    status=$(curl -s -m 120 -o "$body_file" -w '%{http_code}' "$@")
    if [[ "$status" != "$expected_status" ]]; then
        echo "FAIL $name: status $status, expected $expected_status"
        failures=$((failures + 1))
    elif [[ -n "$expected_fragment" ]] && ! grep -qF -- "$expected_fragment" "$body_file"; then
        echo "FAIL $name: body does not contain $expected_fragment"
        failures=$((failures + 1))
    else
        echo "PASS $name"
    fi
}

usage_lines() {
    if [[ -f "$log" ]]; then
        # grep -c prints 0 itself when nothing matches, but exits 1.
        grep -c 'llm.usage' "$log" || true
    else
        echo 0
    fi
}

check "echo API" 200 "" "$gateway/echo/"
check "models are listed" 200 '"object":"list"' "$gateway/llm/v1/models"

usage_before=$(usage_lines)
check "chat completion is relayed" 200 '"choices"' "$gateway/llm/v1/chat/completions" \
    -H 'Content-Type: application/json' \
    -d "{\"model\":\"$model\",\"messages\":[{\"role\":\"user\",\"content\":\"Say hi\"}]}"
# The log appender is asynchronous: give it a moment before counting.
sleep 1
if [[ ! -f "$log" ]]; then
    echo "FAIL usage is logged: no log file at $log (set GATEWAY_HOME)"
    failures=$((failures + 1))
elif (( $(usage_lines) > usage_before )); then
    echo "PASS usage is logged"
else
    echo "FAIL usage is logged: no new llm.usage line in $log"
    failures=$((failures + 1))
fi

check "path outside the allow list is refused" 404 '"code":"path_not_allowed"' "$gateway/llm/v1/files" \
    -X POST -H 'Content-Type: application/json' -H 'Accept: application/json' -d '{}'

if (( failures > 0 )); then
    echo "$failures check(s) failed against $gateway"
    exit 1
fi
echo "All checks passed against $gateway"
