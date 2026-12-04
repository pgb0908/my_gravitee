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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.gravitee.common.event.EventManager;
import io.gravitee.definition.model.DefinitionVersion;
import io.gravitee.definition.model.v4.ApiType;
import io.gravitee.definition.model.v4.listener.Listener;
import io.gravitee.definition.model.v4.listener.http.HttpListener;
import io.gravitee.definition.model.v4.listener.subscription.SubscriptionListener;
import io.gravitee.gateway.dictionary.DictionaryManager;
import io.gravitee.gateway.env.GatewayConfiguration;
import io.gravitee.gateway.env.RequestTimeoutConfiguration;
import io.gravitee.gateway.handlers.accesspoint.manager.AccessPointManager;
import io.gravitee.gateway.platform.organization.manager.OrganizationManager;
import io.gravitee.gateway.reactive.core.connection.ConnectionDrainManager;
import io.gravitee.gateway.reactive.handlers.api.flow.resolver.FlowResolverFactory;
import io.gravitee.gateway.reactive.handlers.api.v4.Api;
import io.gravitee.gateway.reactive.platform.organization.policy.OrganizationPolicyChainFactoryManager;
import io.gravitee.gateway.reactive.policy.PolicyFactoryManager;
import io.gravitee.gateway.reactor.handler.HttpAcceptorFactory;
import io.gravitee.gateway.report.ReporterService;
import io.gravitee.gateway.report.guard.LogGuardService;
import io.gravitee.node.api.Node;
import io.gravitee.node.api.configuration.Configuration;
import io.gravitee.node.opentelemetry.OpenTelemetryFactory;
import io.gravitee.node.opentelemetry.configuration.OpenTelemetryConfiguration;
import io.gravitee.plugin.apiservice.ApiServicePluginManager;
import io.gravitee.plugin.endpoint.EndpointConnectorPluginManager;
import io.gravitee.plugin.entrypoint.EntrypointConnectorPluginManager;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

class LlmProxyApiReactorFactoryTest {

    // Collaborators are only stored by the constructor: canCreate() never calls them.
    private final LlmProxyApiReactorFactory factory = new LlmProxyApiReactorFactory(
        mock(ApplicationContext.class),
        configurationWithDefaults(),
        mock(Node.class),
        mock(PolicyFactoryManager.class),
        mock(EntrypointConnectorPluginManager.class),
        mock(EndpointConnectorPluginManager.class),
        mock(ApiServicePluginManager.class),
        mock(OrganizationPolicyChainFactoryManager.class),
        mock(OrganizationManager.class),
        mock(FlowResolverFactory.class),
        mock(RequestTimeoutConfiguration.class),
        mock(ReporterService.class),
        mock(AccessPointManager.class),
        mock(EventManager.class),
        new HttpAcceptorFactory(false),
        mock(OpenTelemetryConfiguration.class),
        mock(OpenTelemetryFactory.class),
        List.of(),
        mock(GatewayConfiguration.class),
        mock(DictionaryManager.class),
        mock(LogGuardService.class),
        mock(ConnectionDrainManager.class)
    );

    @Test
    void should_create_a_v4_llm_proxy_api_with_an_http_listener() {
        assertThat(factory.canCreate(v4Api(ApiType.LLM_PROXY, new HttpListener()))).isTrue();
    }

    @Test
    void should_not_create_a_v4_proxy_api() {
        assertThat(factory.canCreate(v4Api(ApiType.PROXY, new HttpListener()))).isFalse();
    }

    @Test
    void should_not_create_a_v4_message_api() {
        assertThat(factory.canCreate(v4Api(ApiType.MESSAGE, new HttpListener()))).isFalse();
    }

    @Test
    void should_not_create_an_llm_proxy_api_without_an_http_listener() {
        assertThat(factory.canCreate(v4Api(ApiType.LLM_PROXY, new SubscriptionListener()))).isFalse();
        assertThat(factory.canCreate(v4Api(ApiType.LLM_PROXY))).isFalse();
    }

    @Test
    void should_not_create_an_llm_proxy_api_not_declared_as_v4() {
        Api api = v4Api(ApiType.LLM_PROXY, new HttpListener());
        api.getDefinition().setDefinitionVersion(DefinitionVersion.V2);

        assertThat(factory.canCreate(api)).isFalse();
    }

    private static Configuration configurationWithDefaults() {
        Configuration configuration = mock(Configuration.class);
        when(configuration.getProperty(anyString(), any(), any())).thenAnswer(invocation -> invocation.getArgument(2));
        return configuration;
    }

    private static Api v4Api(ApiType type, Listener... listeners) {
        io.gravitee.definition.model.v4.Api definition = new io.gravitee.definition.model.v4.Api();
        definition.setDefinitionVersion(DefinitionVersion.V4);
        definition.setType(type);
        definition.setListeners(List.of(listeners));
        return new Api(definition);
    }
}
