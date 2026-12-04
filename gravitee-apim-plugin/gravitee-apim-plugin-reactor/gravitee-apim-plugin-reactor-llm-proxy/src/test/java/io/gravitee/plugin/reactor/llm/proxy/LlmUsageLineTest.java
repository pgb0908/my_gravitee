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
package io.gravitee.plugin.reactor.llm.proxy;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LlmUsageLineTest {

    @Test
    void should_format_every_field_in_a_fixed_order() {
        LlmUsageLine line = new LlmUsageLine("llm-api", "free", "chatbot", 200, false, "gpt-4o", "gpt-4o-2024", 3L, 1L, 4L);

        assertThat(line.format()).isEqualTo(
            "llm.usage api=llm-api plan=free application=chatbot status=200 stream=false " +
                "requested_model=gpt-4o model=gpt-4o-2024 prompt_tokens=3 completion_tokens=1 total_tokens=4"
        );
    }

    @Test
    void should_write_a_dash_for_every_missing_value() {
        LlmUsageLine line = new LlmUsageLine(null, null, null, null, null, null, null, null, null, null);

        assertThat(line.format()).isEqualTo(
            "llm.usage api=- plan=- application=- status=- stream=- " +
                "requested_model=- model=- prompt_tokens=- completion_tokens=- total_tokens=-"
        );
    }

    @Test
    void should_write_a_dash_for_an_empty_value() {
        LlmUsageLine line = new LlmUsageLine("llm-api", "", null, 404, null, "", null, null, null, null);

        assertThat(line.format()).contains("plan=- ").contains("requested_model=- ");
    }

    @Test
    void should_replace_control_characters_and_spaces_so_a_value_cannot_forge_a_field_or_a_line() {
        LlmUsageLine line = new LlmUsageLine("llm-api", null, null, 200, null, "m\n llm.usage api=x", "a b", null, null, null);

        assertThat(line.format()).contains("requested_model=m__llm.usage_api=x ").contains("model=a_b ").doesNotContain("\n");
    }
}
