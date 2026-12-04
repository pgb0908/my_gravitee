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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.gravitee.common.http.HttpMethod;
import org.junit.jupiter.api.Test;

class OpenAiErrorTest {

    @Test
    void should_keep_a_path_with_json_special_characters_inside_the_message() throws JsonProcessingException {
        String path = "/v1/\"},\"injected\":{\"x\":\"\\";

        JsonNode body = new ObjectMapper().readTree(OpenAiError.pathNotAllowed(HttpMethod.POST, path));

        assertThat(body.get("error").get("message").asText()).isEqualTo("Path not allowed: POST " + path);
        assertThat(body.has("injected")).isFalse();
        assertThat(body.get("error").get("code").asText()).isEqualTo("path_not_allowed");
    }
}
