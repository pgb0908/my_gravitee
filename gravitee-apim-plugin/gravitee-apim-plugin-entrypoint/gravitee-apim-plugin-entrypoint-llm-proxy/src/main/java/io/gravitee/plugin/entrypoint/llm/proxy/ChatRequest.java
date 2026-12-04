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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Optional;

/**
 * The fields of an OpenAI request body the gateway needs before the provider answers. A field of another JSON type is
 * read as absent rather than refused: validating the request is the provider's job.
 *
 * @param model the requested model, or {@code null}
 * @param stream the stream flag as sent by the client, or {@code null} when it did not send one
 */
record ChatRequest(String model, Boolean stream) {
    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * @return empty when the body is not a JSON object
     */
    static Optional<ChatRequest> parse(byte[] body) {
        final JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (IOException e) {
            // Not JSON: the caller reports it, the request goes on unchanged.
            return Optional.empty();
        }
        if (root == null || !root.isObject()) {
            return Optional.empty();
        }
        final JsonNode model = root.get("model");
        final JsonNode stream = root.get("stream");
        return Optional.of(
            new ChatRequest(
                model != null && model.isTextual() ? model.asText() : null,
                stream != null && stream.isBoolean() ? stream.booleanValue() : null
            )
        );
    }
}
