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
import io.gravitee.definition.model.v4.listener.Listener;
import io.gravitee.definition.model.v4.listener.entrypoint.Entrypoint;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The token limit of each plan, read from the {@code tokenLimits} list of the llm-proxy entrypoint configuration.
 * A plan it does not list is not limited.
 */
final class TokenLimits {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String LLM_PROXY_ENTRYPOINT = "llm-proxy";
    private static final String TOKEN_LIMITS = "tokenLimits";

    enum Period {
        MINUTE(Duration.ofMinutes(1)),
        HOUR(Duration.ofHours(1)),
        DAY(Duration.ofDays(1));

        private final Duration length;

        Period(Duration length) {
            this.length = length;
        }

        Duration length() {
            return length;
        }
    }

    record TokenLimit(long tokens, Period period) {}

    private final Map<String, TokenLimit> limitsByPlan;

    private TokenLimits(Map<String, TokenLimit> limitsByPlan) {
        this.limitsByPlan = Map.copyOf(limitsByPlan);
    }

    static TokenLimits byPlan(Map<String, TokenLimit> limitsByPlan) {
        return new TokenLimits(limitsByPlan);
    }

    /**
     * @throws IllegalArgumentException when a limit names no plan, a number of tokens that is not positive, or an unknown period
     */
    static TokenLimits of(List<Listener> listeners) {
        final Map<String, TokenLimit> limitsByPlan = new HashMap<>();
        if (listeners != null) {
            listeners
                .stream()
                .filter(listener -> listener.getEntrypoints() != null)
                .flatMap(listener -> listener.getEntrypoints().stream())
                .filter(entrypoint -> LLM_PROXY_ENTRYPOINT.equals(entrypoint.getType()))
                .forEach(entrypoint -> readLimits(entrypoint, limitsByPlan));
        }
        return new TokenLimits(limitsByPlan);
    }

    boolean isEmpty() {
        return limitsByPlan.isEmpty();
    }

    Optional<TokenLimit> forPlan(String plan) {
        return plan == null ? Optional.empty() : Optional.ofNullable(limitsByPlan.get(plan));
    }

    @Override
    public String toString() {
        return limitsByPlan.toString();
    }

    private static void readLimits(Entrypoint entrypoint, Map<String, TokenLimit> limitsByPlan) {
        if (entrypoint.getConfiguration() == null) {
            return;
        }
        final JsonNode limits = configuration(entrypoint).get(TOKEN_LIMITS);
        if (limits == null || limits.isNull()) {
            return;
        }
        if (!limits.isArray()) {
            throw new IllegalArgumentException("The llm-proxy entrypoint 'tokenLimits' must be a list of plan limits");
        }
        for (JsonNode limit : limits) {
            final JsonNode plan = limit.get("plan");
            if (plan == null || !plan.isTextual() || plan.asText().isBlank()) {
                throw new IllegalArgumentException("Every llm-proxy entrypoint token limit must name its plan");
            }
            limitsByPlan.put(plan.asText(), tokenLimit(plan.asText(), limit));
        }
    }

    private static TokenLimit tokenLimit(String plan, JsonNode limit) {
        final JsonNode tokens = limit.get("tokens");
        if (tokens == null || !tokens.canConvertToLong() || !tokens.isIntegralNumber() || tokens.asLong() <= 0) {
            throw invalid(plan, "'tokens' must be a positive whole number");
        }
        final JsonNode period = limit.get("period");
        try {
            return new TokenLimit(tokens.asLong(), Period.valueOf(period == null ? "" : period.asText()));
        } catch (IllegalArgumentException e) {
            throw invalid(plan, "'period' must be one of MINUTE, HOUR or DAY");
        }
    }

    private static JsonNode configuration(Entrypoint entrypoint) {
        try {
            return JSON.readTree(entrypoint.getConfiguration());
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("The llm-proxy entrypoint configuration is not valid JSON", e);
        }
    }

    private static IllegalArgumentException invalid(String plan, String reason) {
        return new IllegalArgumentException("The token limit of plan '" + plan + "' is invalid: " + reason);
    }
}
