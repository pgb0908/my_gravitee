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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.gravitee.definition.model.v4.listener.Listener;
import io.gravitee.definition.model.v4.listener.entrypoint.Entrypoint;
import io.gravitee.definition.model.v4.listener.http.HttpListener;
import io.gravitee.plugin.reactor.llm.proxy.TokenLimits.Period;
import io.gravitee.plugin.reactor.llm.proxy.TokenLimits.TokenLimit;
import java.util.List;
import org.junit.jupiter.api.Test;

class TokenLimitsTest {

    @Test
    void should_read_the_limit_of_each_plan() {
        TokenLimits limits = TokenLimits.of(
            listeners(
                "{\"tokenLimits\":[{\"plan\":\"gold\",\"tokens\":1000,\"period\":\"HOUR\"},{\"plan\":\"free\",\"tokens\":10,\"period\":\"DAY\"}]}"
            )
        );

        assertThat(limits.forPlan("gold")).contains(new TokenLimit(1000, Period.HOUR));
        assertThat(limits.forPlan("free")).contains(new TokenLimit(10, Period.DAY));
    }

    @Test
    void should_have_no_limit_for_a_plan_it_does_not_list() {
        TokenLimits limits = TokenLimits.of(listeners("{\"tokenLimits\":[{\"plan\":\"gold\",\"tokens\":1000,\"period\":\"MINUTE\"}]}"));

        assertThat(limits.forPlan("silver")).isEmpty();
        assertThat(limits.forPlan(null)).isEmpty();
    }

    @Test
    void should_be_empty_without_token_limits() {
        assertThat(TokenLimits.of(listeners("{}")).isEmpty()).isTrue();
        assertThat(TokenLimits.of(listeners(null)).isEmpty()).isTrue();
        assertThat(TokenLimits.of(null).isEmpty()).isTrue();
    }

    @Test
    void should_ignore_entrypoints_other_than_llm_proxy() {
        Entrypoint other = entrypoint("http-proxy", "{\"tokenLimits\":[{\"plan\":\"gold\",\"tokens\":1,\"period\":\"MINUTE\"}]}");
        HttpListener listener = new HttpListener();
        listener.setEntrypoints(List.of(other));

        assertThat(TokenLimits.of(List.of(listener)).isEmpty()).isTrue();
    }

    @Test
    void should_refuse_a_limit_without_plan() {
        List<Listener> listeners = listeners("{\"tokenLimits\":[{\"tokens\":1,\"period\":\"MINUTE\"}]}");

        assertThatThrownBy(() -> TokenLimits.of(listeners))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("plan");
    }

    @Test
    void should_refuse_a_limit_that_is_not_a_positive_number_of_tokens() {
        List<Listener> zero = listeners("{\"tokenLimits\":[{\"plan\":\"gold\",\"tokens\":0,\"period\":\"MINUTE\"}]}");
        List<Listener> text = listeners("{\"tokenLimits\":[{\"plan\":\"gold\",\"tokens\":\"many\",\"period\":\"MINUTE\"}]}");

        assertThatThrownBy(() -> TokenLimits.of(zero))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("'gold'");
        assertThatThrownBy(() -> TokenLimits.of(text))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("'gold'");
    }

    @Test
    void should_refuse_an_unknown_period() {
        List<Listener> listeners = listeners("{\"tokenLimits\":[{\"plan\":\"gold\",\"tokens\":1,\"period\":\"WEEK\"}]}");

        assertThatThrownBy(() -> TokenLimits.of(listeners))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("'gold'");
    }

    @Test
    void should_refuse_token_limits_that_are_not_a_list() {
        List<Listener> listeners = listeners("{\"tokenLimits\":{\"plan\":\"gold\"}}");

        assertThatThrownBy(() -> TokenLimits.of(listeners)).isInstanceOf(IllegalArgumentException.class);
    }

    private static List<Listener> listeners(String llmProxyConfiguration) {
        HttpListener listener = new HttpListener();
        listener.setEntrypoints(List.of(entrypoint("llm-proxy", llmProxyConfiguration)));
        return List.of(listener);
    }

    private static Entrypoint entrypoint(String type, String configuration) {
        Entrypoint entrypoint = new Entrypoint();
        entrypoint.setType(type);
        entrypoint.setConfiguration(configuration);
        return entrypoint;
    }
}
