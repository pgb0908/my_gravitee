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

import io.gravitee.gateway.api.buffer.Buffer;
import io.gravitee.gateway.reactive.api.ConnectorMode;
import io.gravitee.gateway.reactive.api.connector.endpoint.sync.HttpEndpointSyncConnector;
import io.gravitee.gateway.reactive.api.context.http.HttpExecutionContext;
import io.gravitee.plugin.endpoint.llm.openai.configuration.LlmOpenAiEndpointConnectorConfiguration;
import io.reactivex.rxjava3.core.Completable;
import java.util.Set;

public class LlmOpenAiEndpointConnector extends HttpEndpointSyncConnector {

    static final Set<ConnectorMode> SUPPORTED_MODES = Set.of(ConnectorMode.REQUEST_RESPONSE);
    private static final String ENDPOINT_ID = "llm-openai";
    // Placeholder answer until the connector relays to the provider.
    private static final String STUB_BODY = "{\"object\":\"llm-openai.stub\"}";

    final LlmOpenAiEndpointConnectorConfiguration configuration;

    public LlmOpenAiEndpointConnector(LlmOpenAiEndpointConnectorConfiguration configuration) {
        if (configuration.getBaseUrl() == null || configuration.getBaseUrl().isBlank()) {
            throw new IllegalArgumentException("baseUrl cannot be null or empty");
        }
        this.configuration = configuration;
    }

    @Override
    public String id() {
        return ENDPOINT_ID;
    }

    @Override
    public Set<ConnectorMode> supportedModes() {
        return SUPPORTED_MODES;
    }

    @Override
    public Completable connect(HttpExecutionContext ctx) {
        return Completable.fromRunnable(() -> {
            ctx.response().status(200);
            ctx.response().headers().set("Content-Type", "application/json");
            ctx.response().body(Buffer.buffer(STUB_BODY));
        });
    }
}
