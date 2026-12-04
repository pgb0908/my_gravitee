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

import io.gravitee.common.event.EventManager;
import io.gravitee.definition.model.DefinitionVersion;
import io.gravitee.definition.model.v4.ApiType;
import io.gravitee.definition.model.v4.listener.ListenerType;
import io.gravitee.el.TemplateVariableProvider;
import io.gravitee.gateway.core.component.CompositeComponentProvider;
import io.gravitee.gateway.dictionary.DictionaryManager;
import io.gravitee.gateway.env.GatewayConfiguration;
import io.gravitee.gateway.env.RequestTimeoutConfiguration;
import io.gravitee.gateway.handlers.accesspoint.manager.AccessPointManager;
import io.gravitee.gateway.platform.organization.manager.OrganizationManager;
import io.gravitee.gateway.reactive.core.connection.ConnectionDrainManager;
import io.gravitee.gateway.reactive.core.context.DefaultDeploymentContext;
import io.gravitee.gateway.reactive.core.v4.endpoint.DefaultEndpointManager;
import io.gravitee.gateway.reactive.handlers.api.flow.FlowChainFactory;
import io.gravitee.gateway.reactive.handlers.api.flow.resolver.FlowResolverFactory;
import io.gravitee.gateway.reactive.handlers.api.v4.Api;
import io.gravitee.gateway.reactive.handlers.api.v4.DefaultApiReactor;
import io.gravitee.gateway.reactive.handlers.api.v4.DefaultApiReactorFactory;
import io.gravitee.gateway.reactive.handlers.api.v4.product.ApiProductRuntimeRegistry;
import io.gravitee.gateway.reactive.platform.organization.policy.OrganizationPolicyChainFactoryManager;
import io.gravitee.gateway.reactive.policy.PolicyFactoryManager;
import io.gravitee.gateway.reactive.policy.PolicyManager;
import io.gravitee.gateway.reactive.reactor.ApiReactor;
import io.gravitee.gateway.reactor.handler.HttpAcceptorFactory;
import io.gravitee.gateway.report.ReporterService;
import io.gravitee.gateway.report.guard.LogGuardService;
import io.gravitee.gateway.resource.ResourceLifecycleManager;
import io.gravitee.node.api.Node;
import io.gravitee.node.api.configuration.Configuration;
import io.gravitee.node.api.opentelemetry.InstrumenterTracerFactory;
import io.gravitee.node.opentelemetry.OpenTelemetryFactory;
import io.gravitee.node.opentelemetry.configuration.OpenTelemetryConfiguration;
import io.gravitee.plugin.apiservice.ApiServicePluginManager;
import io.gravitee.plugin.endpoint.EndpointConnectorPluginManager;
import io.gravitee.plugin.entrypoint.EntrypointConnectorPluginManager;
import java.util.List;
import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;

/**
 * Runs V4 APIs of type {@code LLM_PROXY} with the same execution steps as the default V4 proxy reactor
 * (security, plans, flows, policies, endpoint invocation), and logs one {@code llm.usage} line per request.
 */
public class LlmProxyApiReactorFactory extends DefaultApiReactorFactory {

    private final LlmProxyApiProcessorChainFactory llmProxyProcessorChainFactory;

    public LlmProxyApiReactorFactory(
        final ApplicationContext applicationContext,
        final Configuration configuration,
        final Node node,
        final PolicyFactoryManager policyFactoryManager,
        final EntrypointConnectorPluginManager entrypointConnectorPluginManager,
        final EndpointConnectorPluginManager endpointConnectorPluginManager,
        final ApiServicePluginManager apiServicePluginManager,
        final OrganizationPolicyChainFactoryManager organizationPolicyChainFactoryManager,
        final OrganizationManager organizationManager,
        final FlowResolverFactory flowResolverFactory,
        final RequestTimeoutConfiguration requestTimeoutConfiguration,
        final ReporterService reporterService,
        final AccessPointManager accessPointManager,
        final EventManager eventManager,
        final HttpAcceptorFactory httpAcceptorFactory,
        final OpenTelemetryConfiguration openTelemetryConfiguration,
        final OpenTelemetryFactory openTelemetryFactory,
        final List<InstrumenterTracerFactory> instrumenterTracerFactories,
        final GatewayConfiguration gatewayConfiguration,
        final DictionaryManager dictionaryManager,
        final LogGuardService logGuardService,
        final ConnectionDrainManager connectionDrainManager
    ) {
        super(
            applicationContext,
            configuration,
            node,
            policyFactoryManager,
            entrypointConnectorPluginManager,
            endpointConnectorPluginManager,
            apiServicePluginManager,
            organizationPolicyChainFactoryManager,
            organizationManager,
            flowResolverFactory,
            requestTimeoutConfiguration,
            reporterService,
            accessPointManager,
            eventManager,
            httpAcceptorFactory,
            openTelemetryConfiguration,
            openTelemetryFactory,
            instrumenterTracerFactories,
            gatewayConfiguration,
            dictionaryManager,
            logGuardService,
            connectionDrainManager
        );
        this.llmProxyProcessorChainFactory = new LlmProxyApiProcessorChainFactory(configuration, node, reporterService);
    }

    @Override
    public boolean canCreate(Api api) {
        // ReactorFactoryManager builds a reactor with every factory that accepts the API: never accept the default factory's PROXY APIs.
        return (
            api.getDefinitionVersion() == DefinitionVersion.V4 &&
            api.getDefinition().getType() == ApiType.LLM_PROXY &&
            api
                .getDefinition()
                .getListeners()
                .stream()
                .anyMatch(listener -> listener.getType() == ListenerType.HTTP)
        );
    }

    // The parent's processor chain factory is a final field it creates itself, so the only way to add the usage
    // processor is to build the reactor here. Mirrors DefaultApiReactorFactory#buildApiReactor: keep the two in step.
    @Override
    protected ApiReactor<Api> buildApiReactor(
        Api api,
        DefaultDeploymentContext deploymentContext,
        CompositeComponentProvider componentProvider,
        List<TemplateVariableProvider> ctxTemplateVariableProviders,
        PolicyManager policyManager,
        DefaultEndpointManager endpointManager,
        ResourceLifecycleManager resourceLifecycleManager,
        FlowChainFactory flowChainFactory,
        io.gravitee.gateway.reactive.handlers.api.v4.flow.FlowChainFactory v4FlowChainFactory,
        LogGuardService logGuardService,
        ConnectionDrainManager connectionDrainManager
    ) {
        return new DefaultApiReactor(
            api,
            deploymentContext,
            componentProvider,
            ctxTemplateVariableProviders,
            policyManager,
            entrypointConnectorPluginManager,
            apiServicePluginManager,
            endpointManager,
            resourceLifecycleManager,
            llmProxyProcessorChainFactory,
            flowChainFactory,
            v4FlowChainFactory,
            configuration,
            node,
            requestTimeoutConfiguration,
            reporterService,
            accessPointManager,
            eventManager,
            httpAcceptorFactory,
            createTracingContext(api, "API_V4"),
            logGuardService,
            apiProductRuntimeRegistry()
        );
    }

    private ApiProductRuntimeRegistry apiProductRuntimeRegistry() {
        try {
            return applicationContext.getBean(ApiProductRuntimeRegistry.class);
        } catch (BeansException e) {
            // API Products are optional: the reactor works without them.
            return null;
        }
    }
}
