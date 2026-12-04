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

import com.fasterxml.jackson.databind.ObjectMapper;
import io.gravitee.gateway.reactive.api.ApiType;
import io.gravitee.gateway.reactive.api.ConnectorMode;
import io.gravitee.gateway.reactive.api.ListenerType;
import io.gravitee.gateway.reactive.api.context.DeploymentContext;
import io.gravitee.gateway.reactive.api.helper.PluginConfigurationHelper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class LlmProxyEntrypointConnectorFactoryTest {

    @Mock
    private DeploymentContext deploymentContext;

    private LlmProxyEntrypointConnectorFactory cut;

    @BeforeEach
    void setUp() {
        cut = new LlmProxyEntrypointConnectorFactory(new PluginConfigurationHelper(null, new ObjectMapper()));
    }

    @Test
    void should_support_llm_proxy_apis_on_http_listeners_in_request_response_mode() {
        assertThat(cut.supportedApi()).isEqualTo(ApiType.LLM_PROXY);
        assertThat(cut.supportedListenerType()).isEqualTo(ListenerType.HTTP);
        assertThat(cut.supportedModes()).containsExactly(ConnectorMode.REQUEST_RESPONSE);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "{}" })
    void should_create_a_connector_without_configuration(String configuration) {
        LlmProxyEntrypointConnector connector = cut.createConnector(deploymentContext, configuration);

        assertThat(connector).isNotNull();
        assertThat(connector.id()).isEqualTo("llm-proxy");
    }

    @ParameterizedTest
    @ValueSource(strings = { "wrong", "", "  " })
    void should_not_create_a_connector_with_an_invalid_configuration(String configuration) {
        assertThat(cut.createConnector(deploymentContext, configuration)).isNull();
    }
}
