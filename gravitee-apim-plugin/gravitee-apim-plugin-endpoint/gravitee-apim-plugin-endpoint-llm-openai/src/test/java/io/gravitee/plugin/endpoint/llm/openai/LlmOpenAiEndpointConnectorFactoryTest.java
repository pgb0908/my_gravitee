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
package io.gravitee.plugin.endpoint.llm.openai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.gravitee.el.TemplateContext;
import io.gravitee.el.TemplateEngine;
import io.gravitee.gateway.reactive.api.ApiType;
import io.gravitee.gateway.reactive.api.ConnectorMode;
import io.gravitee.gateway.reactive.api.context.DeploymentContext;
import io.gravitee.gateway.reactive.api.helper.PluginConfigurationHelper;
import io.reactivex.rxjava3.core.Maybe;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class LlmOpenAiEndpointConnectorFactoryTest {

    @Mock
    private DeploymentContext deploymentContext;

    @Mock
    private TemplateEngine templateEngine;

    @Mock
    private TemplateContext templateContext;

    private LlmOpenAiEndpointConnectorFactory cut;

    @BeforeEach
    void setUp() {
        lenient().when(deploymentContext.getTemplateEngine()).thenReturn(templateEngine);
        lenient().when(templateEngine.getTemplateContext()).thenReturn(templateContext);
        lenient()
            .when(templateEngine.eval(anyString(), any()))
            .thenAnswer(invocation -> Maybe.just(invocation.getArgument(0)));
        cut = new LlmOpenAiEndpointConnectorFactory(new PluginConfigurationHelper(null, new ObjectMapper()));
    }

    @Test
    void should_support_llm_proxy_api_in_request_response_mode() {
        assertThat(cut.supportedApi()).isEqualTo(ApiType.LLM_PROXY);
        assertThat(cut.supportedModes()).containsExactly(ConnectorMode.REQUEST_RESPONSE);
    }

    // The Gateway selects an endpoint whose connector supports the API type of the entrypoint.
    @Test
    void should_create_a_connector_that_only_serves_llm_proxy_entrypoints() {
        LlmOpenAiEndpointConnector connector = cut.createConnector(deploymentContext, "{\"baseUrl\":\"http://127.0.0.1:11434\"}", null);

        assertThat(connector.supportedApi()).isEqualTo(ApiType.LLM_PROXY);
    }

    @Test
    void should_create_connector_with_base_url_from_configuration() {
        LlmOpenAiEndpointConnector connector = cut.createConnector(deploymentContext, "{\"baseUrl\":\"http://127.0.0.1:11434\"}", null);

        assertThat(connector).isNotNull();
        assertThat(connector.id()).isEqualTo("llm-openai");
        assertThat(connector.configuration.getBaseUrl()).isEqualTo("http://127.0.0.1:11434");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(
        strings = {
            "",
            "  ",
            "not-json",
            "{\"unknown\":\"value\"}",
            "{\"baseUrl\":\"\"}",
            "{\"baseUrl\":\"  \"}",
            "{\"baseUrl\":\"not a url\"}",
            "{\"baseUrl\":\"ftp://127.0.0.1\"}",
        }
    )
    void should_not_create_connector_when_configuration_is_invalid(String configuration) {
        assertThat(cut.createConnector(deploymentContext, configuration, null)).isNull();
    }

    @Test
    void should_create_connector_with_api_key_from_shared_configuration() {
        LlmOpenAiEndpointConnector connector = cut.createConnector(
            deploymentContext,
            "{\"baseUrl\":\"http://127.0.0.1:11434\"}",
            "{\"apiKey\":\"sk-test\"}"
        );

        assertThat(connector).isNotNull();
        assertThat(connector.sharedConfiguration.getApiKey()).isEqualTo("sk-test");
    }

    @Test
    void should_create_connector_without_api_key_when_shared_configuration_is_absent() {
        LlmOpenAiEndpointConnector connector = cut.createConnector(deploymentContext, "{\"baseUrl\":\"http://127.0.0.1:11434\"}", null);

        assertThat(connector).isNotNull();
        assertThat(connector.sharedConfiguration.getApiKey()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = { "not-json", "{\"unknown\":\"value\"}" })
    void should_not_create_connector_when_shared_configuration_is_invalid(String sharedConfiguration) {
        assertThat(cut.createConnector(deploymentContext, "{\"baseUrl\":\"http://127.0.0.1:11434\"}", sharedConfiguration)).isNull();
    }
}
