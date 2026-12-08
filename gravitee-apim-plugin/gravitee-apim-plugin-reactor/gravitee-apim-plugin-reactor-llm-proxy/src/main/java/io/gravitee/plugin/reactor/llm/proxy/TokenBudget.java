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

import io.gravitee.plugin.reactor.llm.proxy.TokenLimits.TokenLimit;
import java.time.Clock;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tokens used by each application of each plan in the current window of its plan's limit, kept in this node's memory.
 * <p>
 * Windows are fixed and aligned on the clock (every minute, hour or day, UTC), and usage is only counted once a
 * response has been sent: requests let through at the same time while the limit is almost reached can go past it.
 */
final class TokenBudget {

    private record Consumer(String plan, String application) {}

    private record Usage(long window, long tokens) {}

    private final TokenLimits limits;
    private final Clock clock;
    private final Map<Consumer, Usage> usageByConsumer = new ConcurrentHashMap<>();

    TokenBudget(TokenLimits limits, Clock clock) {
        this.limits = limits;
        this.clock = clock;
    }

    boolean isExhausted(String plan, String application) {
        return limits
            .forPlan(plan)
            .map(limit -> {
                final Usage usage = usageByConsumer.get(new Consumer(plan, application));
                return usage != null && usage.window() == window(limit) && usage.tokens() >= limit.tokens();
            })
            .orElse(false);
    }

    /**
     * @return the tokens the consumer has used in the current window, or empty when its plan has no limit
     */
    OptionalLong consume(String plan, String application, long tokens) {
        return limits
            .forPlan(plan)
            .map(limit -> {
                final long window = window(limit);
                return OptionalLong.of(
                    usageByConsumer
                        .merge(new Consumer(plan, application), new Usage(window, tokens), (used, added) ->
                            used.window() == window ? new Usage(window, used.tokens() + tokens) : added
                        )
                        .tokens()
                );
            })
            .orElse(OptionalLong.empty());
    }

    private long window(TokenLimit limit) {
        return clock.millis() / limit.period().length().toMillis();
    }
}
