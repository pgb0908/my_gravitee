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

import io.gravitee.gateway.reactive.api.context.http.HttpPlainExecutionContext;
import io.gravitee.gateway.reactive.api.policy.http.HttpPolicy;
import io.gravitee.plugin.entrypoint.llm.proxy.LlmProxyEntrypointConnector;
import io.reactivex.rxjava3.core.Completable;

/**
 * Copies the request fields the llm-proxy entrypoint put on the context into response headers, so that a test can see
 * what later phases of the request read.
 */
public class RequestFieldsToHeadersPolicy implements HttpPolicy {

    static final String MODEL_HEADER = "X-Llm-Model";
    static final String STREAM_HEADER = "X-Llm-Stream";

    @Override
    public String id() {
        return "request-fields-to-headers";
    }

    @Override
    public Completable onResponse(HttpPlainExecutionContext ctx) {
        return Completable.fromRunnable(() -> {
            copy(ctx, LlmProxyEntrypointConnector.ATTR_MODEL, MODEL_HEADER);
            copy(ctx, LlmProxyEntrypointConnector.ATTR_STREAM, STREAM_HEADER);
        });
    }

    private static void copy(HttpPlainExecutionContext ctx, String attribute, String header) {
        Object value = ctx.getAttribute(attribute);
        if (value != null) {
            ctx.response().headers().set(header, String.valueOf(value));
        }
    }
}
