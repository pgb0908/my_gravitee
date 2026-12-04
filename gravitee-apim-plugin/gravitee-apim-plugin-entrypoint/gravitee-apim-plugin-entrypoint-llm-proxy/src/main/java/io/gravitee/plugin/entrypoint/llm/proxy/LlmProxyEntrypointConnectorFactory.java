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

import io.gravitee.gateway.reactive.api.ApiType;
import io.gravitee.gateway.reactive.api.ConnectorMode;
import io.gravitee.gateway.reactive.api.ListenerType;
import io.gravitee.gateway.reactive.api.connector.entrypoint.sync.HttpEntrypointSyncConnectorFactory;
import io.gravitee.gateway.reactive.api.context.DeploymentContext;
import io.gravitee.gateway.reactive.api.exception.PluginConfigurationException;
import io.gravitee.gateway.reactive.api.helper.PluginConfigurationHelper;
import io.gravitee.plugin.entrypoint.llm.proxy.configuration.LlmProxyEntrypointConnectorConfiguration;
import java.util.Set;
import lombok.CustomLog;

@CustomLog
public class LlmProxyEntrypointConnectorFactory implements HttpEntrypointSyncConnectorFactory {

    private final PluginConfigurationHelper pluginConfigurationHelper;

    public LlmProxyEntrypointConnectorFactory(PluginConfigurationHelper pluginConfigurationHelper) {
        this.pluginConfigurationHelper = pluginConfigurationHelper;
    }

    @Override
    public ApiType supportedApi() {
        return LlmProxyEntrypointConnector.SUPPORTED_API;
    }

    @Override
    public ListenerType supportedListenerType() {
        return LlmProxyEntrypointConnector.SUPPORTED_LISTENER_TYPE;
    }

    @Override
    public Set<ConnectorMode> supportedModes() {
        return LlmProxyEntrypointConnector.SUPPORTED_MODES;
    }

    @Override
    public LlmProxyEntrypointConnector createConnector(final DeploymentContext deploymentContext, final String configuration) {
        try {
            // Read only to reject an invalid configuration: the entrypoint has no setting yet.
            pluginConfigurationHelper.readConfiguration(LlmProxyEntrypointConnectorConfiguration.class, configuration);
            return new LlmProxyEntrypointConnector();
        } catch (PluginConfigurationException e) {
            log.error("Unable to create the llm-proxy entrypoint connector: its configuration is invalid", e);
            return null;
        }
    }
}
