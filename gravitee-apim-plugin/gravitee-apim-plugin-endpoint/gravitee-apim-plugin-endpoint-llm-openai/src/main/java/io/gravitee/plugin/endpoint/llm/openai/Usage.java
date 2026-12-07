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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Optional;

/**
 * Token usage reported by the provider in a chat completion response or in the usage event of a streamed one.
 */
record Usage(String model, long promptTokens, long completionTokens, long totalTokens) {
    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * @return empty unless the body is JSON with a textual model and the three integer token counts; never throws, so
     *     that reading usage cannot fail the response it is read from
     */
    static Optional<Usage> from(String contentType, byte[] body) {
        if (contentType == null || !contentType.startsWith("application/json")) {
            return Optional.empty();
        }
        final JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (IOException e) {
            return Optional.empty();
        }
        return from(root);
    }

    /**
     * @return empty unless the node is an object with a textual model and the three integer token counts, as a chat
     *     completion or a streamed usage event carries them
     */
    static Optional<Usage> from(JsonNode root) {
        if (root == null) {
            return Optional.empty();
        }
        final JsonNode model = root.path("model");
        final JsonNode usage = root.path("usage");
        final JsonNode prompt = usage.path("prompt_tokens");
        final JsonNode completion = usage.path("completion_tokens");
        final JsonNode total = usage.path("total_tokens");
        if (
            !model.isTextual() ||
            !prompt.canConvertToExactIntegral() ||
            !completion.canConvertToExactIntegral() ||
            !total.canConvertToExactIntegral()
        ) {
            return Optional.empty();
        }
        return Optional.of(new Usage(withoutControlCharacters(model.asText()), prompt.asLong(), completion.asLong(), total.asLong()));
    }

    // The model name comes from the provider, which may echo the client's request: a line break in it would forge log lines.
    private static String withoutControlCharacters(String value) {
        return value.replaceAll("\\p{Cntrl}", "_");
    }
}
