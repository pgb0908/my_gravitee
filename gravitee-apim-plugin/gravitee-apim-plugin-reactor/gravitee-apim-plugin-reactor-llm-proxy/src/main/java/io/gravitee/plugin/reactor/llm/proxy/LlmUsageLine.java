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

import java.util.StringJoiner;
import java.util.regex.Pattern;

/**
 * One {@code llm.usage} log line: space-separated {@code key=value} fields, {@code -} for a missing value.
 * There is no subscription field: a keyless plan sets the subscription id to the client address.
 */
record LlmUsageLine(
    String api,
    String plan,
    String application,
    Integer status,
    Boolean stream,
    String requestedModel,
    String model,
    Long promptTokens,
    Long completionTokens,
    Long totalTokens
) {
    private static final String PREFIX = "llm.usage";
    private static final String MISSING = "-";
    // Values come from clients and providers: a space or a line break would let them forge a field or a whole line.
    private static final Pattern UNSAFE = Pattern.compile("[\\p{Cntrl}\\s]");

    String format() {
        return new StringJoiner(" ")
            .add(PREFIX)
            .add(field("api", api))
            .add(field("plan", plan))
            .add(field("application", application))
            .add(field("status", status))
            .add(field("stream", stream))
            .add(field("requested_model", requestedModel))
            .add(field("model", model))
            .add(field("prompt_tokens", promptTokens))
            .add(field("completion_tokens", completionTokens))
            .add(field("total_tokens", totalTokens))
            .toString();
    }

    private static String field(String key, Object value) {
        final String text = value == null ? "" : UNSAFE.matcher(value.toString()).replaceAll("_");
        return key + "=" + (text.isEmpty() ? MISSING : text);
    }
}
