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

import static org.assertj.core.api.Assertions.assertThat;

import io.gravitee.common.http.HttpMethod;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AllowedOperationsTest {

    @ParameterizedTest
    @CsvSource({ "POST, /v1/chat/completions", "GET, /v1/models" })
    void should_allow_the_supported_openai_operations(String method, String path) {
        assertThat(AllowedOperations.isAllowed(HttpMethod.valueOf(method), path)).isTrue();
    }

    @ParameterizedTest
    @CsvSource(
        {
            "POST, /v1/files",
            "GET, /v1/chat/completions",
            "POST, /v1/models",
            "DELETE, /v1/models",
            "GET, /v1/models/",
            "GET, /V1/models",
            "POST, /v1/chat/completions/extra",
            "GET, /",
        }
    )
    void should_reject_any_other_method_or_path(String method, String path) {
        assertThat(AllowedOperations.isAllowed(HttpMethod.valueOf(method), path)).isFalse();
    }
}
