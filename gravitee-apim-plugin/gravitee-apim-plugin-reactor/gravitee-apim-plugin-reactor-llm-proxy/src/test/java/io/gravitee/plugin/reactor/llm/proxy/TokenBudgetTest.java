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

import static org.assertj.core.api.Assertions.assertThat;

import io.gravitee.plugin.reactor.llm.proxy.TokenLimits.Period;
import io.gravitee.plugin.reactor.llm.proxy.TokenLimits.TokenLimit;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TokenBudgetTest {

    private static final Instant START_OF_A_MINUTE = Instant.parse("2026-12-08T10:15:00Z");

    private final MovableClock clock = new MovableClock(START_OF_A_MINUTE);
    private final TokenBudget budget = new TokenBudget(TokenLimits.byPlan(Map.of("gold", new TokenLimit(100, Period.MINUTE))), clock);

    @Test
    void should_let_a_consumer_through_while_under_its_limit() {
        budget.consume("gold", "app-1", 99);

        assertThat(budget.isExhausted("gold", "app-1")).isFalse();
    }

    @Test
    void should_stop_a_consumer_once_it_has_used_its_limit() {
        budget.consume("gold", "app-1", 60);
        budget.consume("gold", "app-1", 60);

        assertThat(budget.isExhausted("gold", "app-1")).isTrue();
    }

    @Test
    void should_start_again_from_zero_in_the_next_window() {
        budget.consume("gold", "app-1", 100);
        clock.advance(Duration.ofSeconds(59));
        assertThat(budget.isExhausted("gold", "app-1")).isTrue();

        clock.advance(Duration.ofSeconds(1));

        assertThat(budget.isExhausted("gold", "app-1")).isFalse();
    }

    @Test
    void should_count_each_application_apart() {
        budget.consume("gold", "app-1", 100);

        assertThat(budget.isExhausted("gold", "app-1")).isTrue();
        assertThat(budget.isExhausted("gold", "app-2")).isFalse();
    }

    @Test
    void should_tell_the_tokens_used_in_the_current_window() {
        assertThat(budget.consume("gold", "app-1", 30)).hasValue(30);
        assertThat(budget.consume("gold", "app-1", 50)).hasValue(80);

        clock.advance(Duration.ofMinutes(1));

        assertThat(budget.consume("gold", "app-1", 10)).hasValue(10);
    }

    @Test
    void should_tell_nothing_used_for_a_plan_without_limit() {
        assertThat(budget.consume("free", "app-1", 30)).isEmpty();
    }

    @Test
    void should_never_stop_a_plan_without_limit() {
        budget.consume("free", "app-1", 1_000_000);

        assertThat(budget.isExhausted("free", "app-1")).isFalse();
        assertThat(budget.isExhausted(null, null)).isFalse();
    }

    private static final class MovableClock extends Clock {

        private Instant now;

        private MovableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
