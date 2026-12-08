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

import io.gravitee.gateway.reactive.api.ExecutionFailure;
import io.gravitee.gateway.reactive.api.context.ContextAttributes;
import io.gravitee.gateway.reactive.api.context.http.HttpExecutionContext;
import io.gravitee.gateway.reactive.api.invoker.HttpInvoker;
import io.reactivex.rxjava3.core.Completable;
import lombok.CustomLog;

/**
 * Refuses, before any provider is called, a request whose application has used the token limit of its plan, and
 * counts the tokens of each answer once it has been sent.
 */
@CustomLog
class TokenLimitInvoker implements HttpInvoker {

    static final String TOKEN_LIMIT_EXCEEDED_KEY = "LLM_TOKEN_LIMIT_EXCEEDED";
    private static final String APPLICATION_JSON = "application/json";
    private static final int TOO_MANY_REQUESTS = 429;

    private final HttpInvoker delegate;
    private final TokenBudget budget;

    TokenLimitInvoker(HttpInvoker delegate, TokenBudget budget) {
        this.delegate = delegate;
        this.budget = budget;
    }

    @Override
    public String getId() {
        return "llm-token-limit-invoker";
    }

    @Override
    public Completable invoke(HttpExecutionContext ctx) {
        return Completable.defer(() -> {
            final String plan = attribute(ctx, ContextAttributes.ATTR_PLAN);
            final String application = attribute(ctx, ContextAttributes.ATTR_APPLICATION);
            if (budget.isExhausted(plan, application)) {
                ctx
                    .withLogger(log)
                    .debug(
                        "Token limit reached for plan '{}' and application '{}', answering 429 without calling the provider",
                        plan,
                        application
                    );
                return ctx.interruptWith(
                    new ExecutionFailure(TOO_MANY_REQUESTS)
                        .key(TOKEN_LIMIT_EXCEEDED_KEY)
                        .contentType(APPLICATION_JSON)
                        .message(OpenAiBodies.tokenLimitReached())
                );
            }
            ctx.withLogger(log).debug("Token limit check passed for plan '{}' and application '{}'", plan, application);
            return delegate.invoke(ctx);
        });
    }

    /** An answer without usage, such as a provider error, uses no tokens. */
    Completable recordUsedTokens(HttpExecutionContext ctx) {
        return Completable.fromRunnable(() -> {
            if (!(ctx.getAttribute(LlmUsageProcessor.ATTR_TOTAL_TOKENS) instanceof Long tokens)) {
                ctx.withLogger(log).debug("The answer reports no token usage, nothing is counted against the token limit");
                return;
            }
            final String plan = attribute(ctx, ContextAttributes.ATTR_PLAN);
            final String application = attribute(ctx, ContextAttributes.ATTR_APPLICATION);
            budget
                .consume(plan, application, tokens)
                .ifPresentOrElse(
                    used ->
                        ctx
                            .withLogger(log)
                            .debug(
                                "Counted {} tokens for plan '{}' and application '{}': {} used in the current window",
                                tokens,
                                plan,
                                application,
                                used
                            ),
                    () -> ctx.withLogger(log).debug("Plan '{}' has no token limit, {} tokens are not counted", plan, tokens)
                );
        });
    }

    private static String attribute(HttpExecutionContext ctx, String name) {
        return ctx.getAttribute(name) instanceof String value ? value : null;
    }
}
