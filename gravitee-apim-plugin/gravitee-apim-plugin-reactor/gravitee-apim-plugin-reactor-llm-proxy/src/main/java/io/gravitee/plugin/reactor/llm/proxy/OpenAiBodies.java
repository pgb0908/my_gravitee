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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;

/**
 * Bodies in the OpenAI format for what the reactor answers itself, so that OpenAI clients can read them.
 * <p>
 * The llm-proxy entrypoint has its own: plugins load in separate class loaders and cannot share this class.
 */
final class OpenAiBodies {

    private static final ObjectMapper JSON = new ObjectMapper();

    private OpenAiBodies() {}

    static String modelNotFound(String model) {
        return error("The model '" + model + "' is not served by this API", "model_not_found");
    }

    static String modelMissing() {
        return error("A chat completion request must name its model", null);
    }

    static String tokenLimitReached() {
        final ObjectNode error = JSON.createObjectNode()
            .put("message", "This application has used the token limit of its plan for the current period")
            .put("type", "tokens")
            .putNull("param")
            .put("code", "rate_limit_exceeded");
        return write(JSON.createObjectNode().set("error", error));
    }

    static String modelList(List<String> models) {
        final ArrayNode data = JSON.createArrayNode();
        models.forEach(model -> data.addObject().put("id", model).put("object", "model").put("created", 0).put("owned_by", "gravitee"));
        final ObjectNode list = JSON.createObjectNode().put("object", "list");
        list.set("data", data);
        return write(list);
    }

    // Built with Jackson rather than by concatenation: the message echoes the client's model, which must be escaped.
    private static String error(String message, String code) {
        final ObjectNode error = JSON.createObjectNode()
            .put("message", message)
            .put("type", "invalid_request_error")
            .put("param", "model")
            .put("code", code);
        return write(JSON.createObjectNode().set("error", error));
    }

    private static String write(JsonNode body) {
        try {
            return JSON.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to write an OpenAI body", e);
        }
    }
}
