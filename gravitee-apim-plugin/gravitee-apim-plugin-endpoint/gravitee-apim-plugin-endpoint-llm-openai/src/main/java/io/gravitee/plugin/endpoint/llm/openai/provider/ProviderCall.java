/*
 * Copyright © 2015 The Gravitee team (http://gravitee.io)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.gravitee.plugin.endpoint.llm.openai.provider;

import io.vertx.core.http.HttpMethod;
import java.util.Map;

/**
 * One request to send to the provider.
 *
 * @param pathAndQuery the client path below the API context path, with its query string, starting with "/"
 */
public record ProviderCall(HttpMethod method, String pathAndQuery, Map<String, String> headers, byte[] body) {
    // Headers carry the provider key and the body carries the prompt: neither may end up in a log line.
    @Override
    public String toString() {
        return "ProviderCall[method=" + method + ", pathAndQuery=" + pathAndQuery + "]";
    }
}
