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

import static org.assertj.core.api.Assertions.assertThat;

import io.gravitee.gateway.reactive.api.ApiType;
import io.gravitee.gateway.reactive.api.ConnectorMode;
import io.gravitee.gateway.reactive.api.ListenerType;
import io.gravitee.gateway.reactive.api.context.http.HttpExecutionContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class LlmProxyEntrypointConnectorTest {

    @Mock
    private HttpExecutionContext ctx;

    private final LlmProxyEntrypointConnector cut = new LlmProxyEntrypointConnector();

    @Test
    void should_be_identified_as_llm_proxy() {
        assertThat(cut.id()).isEqualTo("llm-proxy");
    }

    @Test
    void should_support_llm_proxy_apis_on_http_listeners_in_request_response_mode() {
        assertThat(cut.supportedApi()).isEqualTo(ApiType.LLM_PROXY);
        assertThat(cut.supportedListenerType()).isEqualTo(ListenerType.HTTP);
        assertThat(cut.supportedModes()).containsExactly(ConnectorMode.REQUEST_RESPONSE);
    }

    @Test
    void should_match_every_request_of_its_listener() {
        assertThat(cut.matches(ctx)).isTrue();
    }

    @Test
    void should_pass_the_request_and_the_response_through_unchanged() {
        cut.handleRequest(ctx).test().assertComplete();
        cut.handleResponse(ctx).test().assertComplete();
    }
}
