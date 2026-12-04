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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.gravitee.common.http.HttpMethod;

/**
 * Error bodies in the OpenAI format, so that OpenAI clients can read the gateway's own refusals.
 */
final class OpenAiError {

    private static final ObjectMapper JSON = new ObjectMapper();

    private OpenAiError() {}

    static String pathNotAllowed(HttpMethod method, String path) {
        return body("Path not allowed: " + method.name() + " " + path, "invalid_request_error", "path_not_allowed");
    }

    // Built with Jackson rather than by concatenation: the message echoes the client's path, which must be escaped.
    private static String body(String message, String type, String code) {
        final ObjectNode error = JSON.createObjectNode().put("message", message).put("type", type).putNull("param").put("code", code);
        try {
            return JSON.writeValueAsString(JSON.createObjectNode().set("error", error));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to write an OpenAI error body", e);
        }
    }
}
