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

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.gravitee.plugin.reactor.llm.proxy.GatewayAnswer.send;
import static org.assertj.core.api.Assertions.assertThat;

import io.gravitee.apim.gateway.tests.sdk.AbstractGatewayTest;
import io.gravitee.apim.gateway.tests.sdk.annotations.DeployApi;
import io.gravitee.apim.gateway.tests.sdk.annotations.GatewayTest;
import io.gravitee.apim.gateway.tests.sdk.connector.EndpointBuilder;
import io.gravitee.apim.gateway.tests.sdk.connector.EntrypointBuilder;
import io.gravitee.apim.plugin.reactor.ReactorPlugin;
import io.gravitee.definition.model.v4.Api;
import io.gravitee.gateway.reactive.reactor.v4.reactor.ReactorFactory;
import io.gravitee.gateway.reactor.ReactableApi;
import io.gravitee.plugin.endpoint.EndpointConnectorPlugin;
import io.gravitee.plugin.endpoint.http.proxy.HttpProxyEndpointConnectorFactory;
import io.gravitee.plugin.endpoint.llm.openai.LlmOpenAiEndpointConnectorFactory;
import io.gravitee.plugin.entrypoint.EntrypointConnectorPlugin;
import io.gravitee.plugin.entrypoint.http.proxy.HttpProxyEntrypointConnectorFactory;
import io.gravitee.plugin.entrypoint.llm.proxy.LlmProxyEntrypointConnectorFactory;
import io.vertx.core.http.HttpMethod;
import io.vertx.rxjava3.core.http.HttpClient;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** How LLM_PROXY APIs share the Gateway with the other APIs and connectors. */
@GatewayTest
@DeployApi({ "/apis/llm-api.json", "/apis/proxy-api.json", "/apis/llm-api-behind-http-proxy.json" })
class LlmProxyReactorGatewayTest extends AbstractGatewayTest {

    @Override
    public void configureReactors(Set<ReactorPlugin<? extends ReactorFactory<?>>> reactors) {
        reactors.add(LlmProxyReactorPlugin.INSTANCE);
    }

    @Override
    public void configureEntrypoints(Map<String, EntrypointConnectorPlugin<?, ?>> entrypoints) {
        entrypoints.putIfAbsent("llm-proxy", EntrypointBuilder.build("llm-proxy", LlmProxyEntrypointConnectorFactory.class));
        entrypoints.putIfAbsent("http-proxy", EntrypointBuilder.build("http-proxy", HttpProxyEntrypointConnectorFactory.class));
    }

    @Override
    public void configureEndpoints(Map<String, EndpointConnectorPlugin<?, ?>> endpoints) {
        endpoints.putIfAbsent("llm-openai", EndpointBuilder.build("llm-openai", LlmOpenAiEndpointConnectorFactory.class));
        endpoints.putIfAbsent("http-proxy", EndpointBuilder.build("http-proxy", HttpProxyEndpointConnectorFactory.class));
    }

    @Override
    public void configureApi(ReactableApi<?> api, Class<?> definitionClass) {
        if (!isV4Api(definitionClass)) {
            return;
        }
        if ("proxy-api".equals(api.getId())) {
            updateEndpoints((Api) api.getDefinition(), endpoint ->
                endpoint.setConfiguration("{\"target\":\"http://localhost:" + wiremock.port() + "/backend\"}")
            );
        } else {
            updateEndpoints((Api) api.getDefinition(), endpoint ->
                endpoint.setConfiguration("{\"baseUrl\":\"http://localhost:" + wiremock.port() + "\"}")
            );
        }
    }

    @Test
    void should_keep_serving_a_proxy_api_next_to_an_llm_proxy_api(HttpClient httpClient) {
        wiremock.stubFor(get("/backend/ping").willReturn(ok("pong")));

        GatewayAnswer answer = send(httpClient, HttpMethod.GET, "/proxy/ping", null);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body()).isEqualTo("pong");
        wiremock.verify(getRequestedFor(urlEqualTo("/backend/ping")));
    }

    @Test
    void should_not_reach_the_llm_provider_through_an_entrypoint_that_is_not_llm_proxy(HttpClient httpClient) {
        GatewayAnswer answer = send(httpClient, HttpMethod.POST, "/llm-behind-http-proxy/v1/chat/completions", "{}");

        // HttpEndpointInvoker finds no endpoint of the entrypoint's API type (PROXY) and answers NO_ENDPOINT_FOUND.
        assertThat(answer.status()).isEqualTo(503);
        assertThat(wiremock.getAllServeEvents()).isEmpty();
    }
}
