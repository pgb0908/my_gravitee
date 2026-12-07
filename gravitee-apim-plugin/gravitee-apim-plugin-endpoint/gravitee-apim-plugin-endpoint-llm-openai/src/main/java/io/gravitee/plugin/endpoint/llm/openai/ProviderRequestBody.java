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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;

/**
 * The body to send to the provider for a client request. A streamed chat completion only reports its token usage when
 * asked to, in a last event of its own: the request is changed to ask for it whenever the client did not.
 *
 * @param usageAddedByGateway true when the client did not ask for the usage event, which must then not reach it
 */
record ProviderRequestBody(byte[] body, boolean usageAddedByGateway) {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Never throws: a body that is not a streamed chat completion is sent as the client wrote it. */
    static ProviderRequestBody prepare(byte[] body) {
        final JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (IOException e) {
            return unchanged(body);
        }
        if (!(root instanceof ObjectNode chat) || !chat.path("stream").isBoolean() || !chat.get("stream").booleanValue()) {
            return unchanged(body);
        }
        final JsonNode options = chat.get("stream_options");
        if (options != null && !(options instanceof ObjectNode)) {
            return unchanged(body);
        }
        if (options != null && options.path("include_usage").isBoolean() && options.get("include_usage").booleanValue()) {
            return unchanged(body);
        }
        final ObjectNode streamOptions = options == null ? chat.putObject("stream_options") : (ObjectNode) options;
        streamOptions.put("include_usage", true);
        try {
            return new ProviderRequestBody(JSON.writeValueAsBytes(chat), true);
        } catch (JsonProcessingException e) {
            return unchanged(body);
        }
    }

    private static ProviderRequestBody unchanged(byte[] body) {
        return new ProviderRequestBody(body, false);
    }
}
