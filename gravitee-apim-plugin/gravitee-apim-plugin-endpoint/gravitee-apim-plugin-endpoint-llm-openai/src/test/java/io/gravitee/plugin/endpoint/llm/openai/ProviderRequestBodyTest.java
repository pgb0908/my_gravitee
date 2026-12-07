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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ProviderRequestBodyTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void should_ask_for_the_usage_of_a_streamed_chat_that_does_not() throws IOException {
        ProviderRequestBody requestBody = ProviderRequestBody.prepare(bytes("{\"model\":\"m\",\"stream\":true,\"messages\":[]}"));

        assertThat(requestBody.usageAddedByGateway()).isTrue();
        JsonNode sent = JSON.readTree(requestBody.body());
        assertThat(sent.path("stream_options").path("include_usage").asBoolean()).isTrue();
        assertThat(sent.path("model").asText()).isEqualTo("m");
        assertThat(sent.path("stream").asBoolean()).isTrue();
        assertThat(sent.path("messages").isArray()).isTrue();
    }

    @Test
    void should_keep_the_other_stream_options_of_the_client() throws IOException {
        ProviderRequestBody requestBody = ProviderRequestBody.prepare(bytes("{\"stream\":true,\"stream_options\":{\"other\":1}}"));

        JsonNode options = JSON.readTree(requestBody.body()).path("stream_options");
        assertThat(options.path("include_usage").asBoolean()).isTrue();
        assertThat(options.path("other").asInt()).isEqualTo(1);
    }

    @Test
    void should_ask_for_the_usage_the_client_turned_off_and_hide_it_from_the_client() throws IOException {
        ProviderRequestBody requestBody = ProviderRequestBody.prepare(
            bytes("{\"stream\":true,\"stream_options\":{\"include_usage\":false}}")
        );

        assertThat(requestBody.usageAddedByGateway()).isTrue();
        assertThat(JSON.readTree(requestBody.body()).path("stream_options").path("include_usage").asBoolean()).isTrue();
    }

    @Test
    void should_send_unchanged_a_streamed_chat_that_already_asks_for_the_usage() {
        byte[] body = bytes("{\"stream\":true,\"stream_options\":{\"include_usage\":true}}");

        ProviderRequestBody requestBody = ProviderRequestBody.prepare(body);

        assertThat(requestBody.usageAddedByGateway()).isFalse();
        assertThat(requestBody.body()).isEqualTo(body);
    }

    @ParameterizedTest
    @ValueSource(
        strings = {
            "{\"model\":\"m\",\"messages\":[]}",
            "{\"stream\":false}",
            "{\"stream\":\"true\"}",
            "{\"stream\":true,\"stream_options\":\"none\"}",
            "[{\"stream\":true}]",
            "not json",
            "{\"stream\":true,",
            "",
        }
    )
    void should_send_unchanged_a_body_that_is_not_a_streamed_chat(String body) {
        ProviderRequestBody requestBody = ProviderRequestBody.prepare(bytes(body));

        assertThat(requestBody.usageAddedByGateway()).isFalse();
        assertThat(requestBody.body()).isEqualTo(bytes(body));
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
