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

import static org.assertj.core.api.Assertions.assertThat;

import io.vertx.core.http.HttpMethod;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProviderCallTest {

    @Test
    void should_keep_the_provider_key_and_the_prompt_out_of_its_text_form() {
        ProviderCall call = new ProviderCall(
            HttpMethod.POST,
            "/v1/chat/completions",
            Map.of("Authorization", "Bearer sk-secret"),
            "{\"messages\":[{\"content\":\"my private prompt\"}]}".getBytes(StandardCharsets.UTF_8)
        );

        assertThat(call.toString()).contains("POST", "/v1/chat/completions").doesNotContain("sk-secret", "my private prompt");
    }
}
