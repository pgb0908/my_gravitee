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

import io.gravitee.gateway.reactive.api.ApiType;
import io.gravitee.gateway.reactive.api.ConnectorMode;
import io.gravitee.gateway.reactive.api.connector.endpoint.sync.HttpEndpointSyncConnectorFactory;
import io.gravitee.gateway.reactive.api.context.DeploymentContext;
import io.gravitee.gateway.reactive.api.exception.PluginConfigurationException;
import io.gravitee.gateway.reactive.api.helper.PluginConfigurationHelper;
import io.gravitee.plugin.endpoint.llm.openai.configuration.LlmOpenAiEndpointConnectorConfiguration;
import io.gravitee.plugin.endpoint.llm.openai.configuration.LlmOpenAiEndpointConnectorConfigurationEvaluator;
import io.gravitee.plugin.endpoint.llm.openai.configuration.LlmOpenAiEndpointConnectorSharedConfiguration;
import io.gravitee.plugin.endpoint.llm.openai.configuration.LlmOpenAiEndpointConnectorSharedConfigurationEvaluator;
import java.util.Set;
import lombok.AllArgsConstructor;
import lombok.CustomLog;

@CustomLog
@AllArgsConstructor
public class LlmOpenAiEndpointConnectorFactory implements HttpEndpointSyncConnectorFactory<LlmOpenAiEndpointConnector> {

    private final PluginConfigurationHelper pluginConfigurationHelper;

    @Override
    public ApiType supportedApi() {
        return LlmOpenAiEndpointConnector.SUPPORTED_API;
    }

    @Override
    public Set<ConnectorMode> supportedModes() {
        return LlmOpenAiEndpointConnector.SUPPORTED_MODES;
    }

    @Override
    public LlmOpenAiEndpointConnector createConnector(
        final DeploymentContext deploymentContext,
        final String configuration,
        final String sharedConfiguration
    ) {
        try {
            LlmOpenAiEndpointConnectorConfigurationEvaluator evaluator = new LlmOpenAiEndpointConnectorConfigurationEvaluator(
                pluginConfigurationHelper.readConfiguration(LlmOpenAiEndpointConnectorConfiguration.class, configuration)
            );
            LlmOpenAiEndpointConnectorSharedConfigurationEvaluator sharedEvaluator =
                new LlmOpenAiEndpointConnectorSharedConfigurationEvaluator(
                    pluginConfigurationHelper.readConfiguration(LlmOpenAiEndpointConnectorSharedConfiguration.class, sharedConfiguration)
                );
            return new LlmOpenAiEndpointConnector(evaluator.evalNow(deploymentContext), sharedEvaluator.evalNow(deploymentContext));
        } catch (PluginConfigurationException | IllegalArgumentException e) {
            log.error("Unable to create the llm-openai endpoint connector because its configuration is invalid", e);
            return null;
        }
    }
}
