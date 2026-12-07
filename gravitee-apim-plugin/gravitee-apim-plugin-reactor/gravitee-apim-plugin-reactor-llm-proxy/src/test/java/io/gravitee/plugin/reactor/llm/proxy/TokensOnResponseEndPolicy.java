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
import io.reactivex.rxjava3.core.Completable;

/**
 * Puts a token count on the context only once the last response chunk has been sent, as a streamed provider answer
 * does: its usage arrives with the end of the stream.
 */
public class TokensOnResponseEndPolicy implements HttpPolicy {

    static final long TOTAL_TOKENS = 7L;

    @Override
    public String id() {
        return "tokens-on-response-end";
    }

    // Wraps the chunks without subscribing to them: onChunks() would read them here, in the response phase.
    @Override
    public Completable onResponse(HttpPlainExecutionContext ctx) {
        return Completable.fromRunnable(() ->
            ctx
                .response()
                .chunks(
                    ctx
                        .response()
                        .chunks()
                        .doOnComplete(() -> ctx.setAttribute(LlmUsageProcessor.ATTR_TOTAL_TOKENS, TOTAL_TOKENS))
                )
        );
    }
}
