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

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ChatRequestTest {

    @Test
    void should_read_the_model_and_the_stream_flag() {
        assertThat(parse("{\"model\":\"gpt-4o\",\"stream\":true,\"messages\":[]}")).contains(new ChatRequest("gpt-4o", true));
    }

    @Test
    void should_leave_the_stream_flag_unset_when_the_client_did_not_send_it() {
        assertThat(parse("{\"model\":\"gpt-4o\",\"messages\":[]}")).contains(new ChatRequest("gpt-4o", null));
    }

    @Test
    void should_ignore_fields_of_another_json_type() {
        assertThat(parse("{\"model\":42,\"stream\":\"yes\"}")).contains(new ChatRequest(null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = { "not json", "[1,2]", "\"model\"", "{\"model\":", "" })
    void should_read_nothing_from_a_body_that_is_not_a_json_object(String body) {
        assertThat(parse(body)).isEmpty();
    }

    private static Optional<ChatRequest> parse(String body) {
        return ChatRequest.parse(body.getBytes(StandardCharsets.UTF_8));
    }
}
