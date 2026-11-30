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
package io.gravitee.plugin.endpoint.llm.openai;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class UsageTest {

    private static final String CHAT_RESPONSE =
        "{\"id\":\"chatcmpl-1\",\"model\":\"qwen2.5:0.5b\",\"choices\":[]," +
        "\"usage\":{\"prompt_tokens\":30,\"completion_tokens\":10,\"total_tokens\":40," +
        "\"prompt_tokens_details\":{\"cached_tokens\":0}}}";

    @Test
    void should_read_the_model_and_the_three_token_counts() {
        assertThat(Usage.from("application/json", bytes(CHAT_RESPONSE))).contains(new Usage("qwen2.5:0.5b", 30, 10, 40));
    }

    @Test
    void should_read_a_json_response_whose_content_type_has_parameters() {
        assertThat(Usage.from("application/json; charset=utf-8", bytes(CHAT_RESPONSE))).isPresent();
    }

    @ParameterizedTest
    @ValueSource(
        strings = {
            "{\"object\":\"list\",\"data\":[]}",
            "{\"model\":\"m\"}",
            "{\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}",
            "{\"model\":\"m\",\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1}}",
            "{\"model\":\"m\",\"usage\":{\"prompt_tokens\":\"1\",\"completion_tokens\":1,\"total_tokens\":2}}",
            "{\"model\":\"m\",\"usage\":{\"prompt_tokens\":1.5,\"completion_tokens\":1,\"total_tokens\":2}}",
            "{\"model\":7,\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}",
            "{\"model\":\"m\",\"usage\":\"none\"}",
            "[1,2]",
            "not json",
            "{\"model\":\"m\",",
            "",
        }
    )
    void should_find_no_usage_in_a_body_without_complete_usage(String body) {
        assertThat(Usage.from("application/json", bytes(body))).isEmpty();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "text/event-stream", "text/plain" })
    void should_not_read_a_body_that_is_not_json(String contentType) {
        assertThat(Usage.from(contentType, bytes(CHAT_RESPONSE))).isEmpty();
    }

    @Test
    void should_replace_control_characters_in_the_model_so_that_it_cannot_forge_log_lines() {
        String body = "{\"model\":\"m\\nllm.usage model=fake\",\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";

        assertThat(Usage.from("application/json", bytes(body))).map(Usage::model).contains("m_llm.usage model=fake");
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
