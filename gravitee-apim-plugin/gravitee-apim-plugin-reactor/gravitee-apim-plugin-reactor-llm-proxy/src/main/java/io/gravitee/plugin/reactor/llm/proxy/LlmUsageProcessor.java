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

import io.gravitee.gateway.reactive.api.context.ContextAttributes;
import io.gravitee.gateway.reactive.core.context.HttpExecutionContextInternal;
import io.gravitee.gateway.reactive.core.processor.Processor;
import io.reactivex.rxjava3.core.Completable;
import lombok.CustomLog;

/**
 * Logs one {@code llm.usage} line per request once the response has been sent, whichever way the request ended.
 * It never fails the request: the client gets its response even when the line cannot be written.
 */
@CustomLog
class LlmUsageProcessor implements Processor {

    // Plugins load in separate class loaders, so the attribute names written by the llm-proxy entrypoint
    // and the llm-openai endpoint are repeated here; LlmUsageProcessorTest checks they still match.
    static final String ATTR_REQUESTED_MODEL = "llm.model";
    static final String ATTR_STREAM = "llm.stream";
    static final String ATTR_RESPONSE_MODEL = "llm.response.model";
    static final String ATTR_PROMPT_TOKENS = "llm.usage.prompt_tokens";
    static final String ATTR_COMPLETION_TOKENS = "llm.usage.completion_tokens";
    static final String ATTR_TOTAL_TOKENS = "llm.usage.total_tokens";

    @Override
    public String getId() {
        return "processor-llm-usage";
    }

    @Override
    public Completable execute(HttpExecutionContextInternal ctx) {
        return Completable.fromRunnable(() -> ctx.withLogger(log).info("{}", usageLine(ctx).format())).onErrorComplete(error -> {
            ctx.withLogger(log).warn("Unable to log the LLM usage of the request", error);
            return true;
        });
    }

    private static LlmUsageLine usageLine(HttpExecutionContextInternal ctx) {
        return new LlmUsageLine(
            attribute(ctx, ContextAttributes.ATTR_API, String.class),
            attribute(ctx, ContextAttributes.ATTR_PLAN, String.class),
            attribute(ctx, ContextAttributes.ATTR_APPLICATION, String.class),
            ctx.response().status(),
            attribute(ctx, ATTR_STREAM, Boolean.class),
            attribute(ctx, ATTR_REQUESTED_MODEL, String.class),
            attribute(ctx, ATTR_RESPONSE_MODEL, String.class),
            attribute(ctx, ATTR_PROMPT_TOKENS, Long.class),
            attribute(ctx, ATTR_COMPLETION_TOKENS, Long.class),
            attribute(ctx, ATTR_TOTAL_TOKENS, Long.class)
        );
    }

    // Any policy can overwrite an attribute: a value of another type is reported as missing rather than failing the line.
    private static <T> T attribute(HttpExecutionContextInternal ctx, String name, Class<T> type) {
        final Object value = ctx.getAttribute(name);
        return type.isInstance(value) ? type.cast(value) : null;
    }
}
