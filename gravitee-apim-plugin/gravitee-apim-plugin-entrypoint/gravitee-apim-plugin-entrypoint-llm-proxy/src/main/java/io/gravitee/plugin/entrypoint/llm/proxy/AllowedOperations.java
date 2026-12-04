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
package io.gravitee.plugin.entrypoint.llm.proxy;

import io.gravitee.common.http.HttpMethod;
import java.util.Map;
import java.util.Set;

/**
 * The OpenAI operations the entrypoint lets through to the endpoint. Everything else is refused before reaching the provider.
 */
final class AllowedOperations {

    // Exact matches only: a trailing slash or a different case is another path and is refused.
    private static final Map<String, Set<HttpMethod>> METHODS_BY_PATH = Map.of(
        "/v1/chat/completions",
        Set.of(HttpMethod.POST),
        "/v1/models",
        Set.of(HttpMethod.GET)
    );

    private AllowedOperations() {}

    /**
     * @param path the path below the API context path, without the query string
     */
    static boolean isAllowed(HttpMethod method, String path) {
        return METHODS_BY_PATH.getOrDefault(path, Set.of()).contains(method);
    }
}
