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

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import io.gravitee.apim.gateway.tests.sdk.AbstractGatewayTest;
import io.gravitee.apim.gateway.tests.sdk.annotations.DeployApi;
import io.gravitee.apim.gateway.tests.sdk.annotations.GatewayTest;
import io.gravitee.apim.gateway.tests.sdk.connector.EndpointBuilder;
import io.gravitee.apim.gateway.tests.sdk.connector.EntrypointBuilder;
import io.gravitee.apim.gateway.tests.sdk.policy.PolicyBuilder;
import io.gravitee.apim.plugin.reactor.ReactorPlugin;
import io.gravitee.definition.model.v4.Api;
import io.gravitee.gateway.reactive.reactor.v4.reactor.ReactorFactory;
import io.gravitee.gateway.reactor.ReactableApi;
import io.gravitee.plugin.endpoint.EndpointConnectorPlugin;
import io.gravitee.plugin.endpoint.llm.openai.LlmOpenAiEndpointConnectorFactory;
import io.gravitee.plugin.entrypoint.EntrypointConnectorPlugin;
import io.gravitee.plugin.entrypoint.llm.proxy.LlmProxyEntrypointConnectorFactory;
import io.gravitee.plugin.policy.PolicyPlugin;
import io.vertx.core.http.HttpMethod;
import io.vertx.rxjava3.core.http.HttpClient;
import io.vertx.rxjava3.core.http.HttpClientResponse;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * The model and stream flag the llm-proxy entrypoint reads from the request body are still on the context once the
 * endpoint answered, and reading them does not change what the provider receives.
 */
@GatewayTest
@DeployApi("/apis/llm-api-with-request-fields.json")
class LlmProxyRequestFieldsGatewayTest extends AbstractGatewayTest {

    @Override
    public void configureReactors(Set<ReactorPlugin<? extends ReactorFactory<?>>> reactors) {
        reactors.add(LlmProxyReactorPlugin.INSTANCE);
    }

    @Override
    public void configureEntrypoints(Map<String, EntrypointConnectorPlugin<?, ?>> entrypoints) {
        entrypoints.putIfAbsent("llm-proxy", EntrypointBuilder.build("llm-proxy", LlmProxyEntrypointConnectorFactory.class));
    }

    @Override
    public void configureEndpoints(Map<String, EndpointConnectorPlugin<?, ?>> endpoints) {
        endpoints.putIfAbsent("llm-openai", EndpointBuilder.build("llm-openai", LlmOpenAiEndpointConnectorFactory.class));
    }

    @Override
    public void configurePolicies(Map<String, PolicyPlugin> policies) {
        policies.put("request-fields-to-headers", PolicyBuilder.build("request-fields-to-headers", RequestFieldsToHeadersPolicy.class));
    }

    @Override
    public void configureApi(ReactableApi<?> api, Class<?> definitionClass) {
        if (isV4Api(definitionClass)) {
            updateEndpoints((Api) api.getDefinition(), endpoint ->
                endpoint.setConfiguration("{\"baseUrl\":\"http://localhost:" + wiremock.port() + "\"}")
            );
        }
    }

    @Test
    void should_keep_the_model_and_stream_flag_of_the_request_for_later_phases(HttpClient httpClient) {
        String request = "{\"model\":\"m\",\"stream\":false,\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}";
        wiremock.stubFor(post("/v1/chat/completions").willReturn(okJson("{\"id\":\"chatcmpl-1\"}")));

        HttpClientResponse response = sendChat(httpClient, "application/json", request);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.getHeader(RequestFieldsToHeadersPolicy.MODEL_HEADER)).isEqualTo("m");
        assertThat(response.getHeader(RequestFieldsToHeadersPolicy.STREAM_HEADER)).isEqualTo("false");
        wiremock.verify(postRequestedFor(urlEqualTo("/v1/chat/completions")).withRequestBody(equalToJson(request)));
    }

    @Test
    void should_relay_a_body_that_is_not_json_unchanged_without_request_fields(HttpClient httpClient) {
        wiremock.stubFor(post("/v1/chat/completions").willReturn(aResponse().withStatus(400).withBody("bad request")));

        HttpClientResponse response = sendChat(httpClient, "text/plain", "not json");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.getHeader(RequestFieldsToHeadersPolicy.MODEL_HEADER)).isNull();
        assertThat(response.getHeader(RequestFieldsToHeadersPolicy.STREAM_HEADER)).isNull();
        wiremock.verify(postRequestedFor(urlEqualTo("/v1/chat/completions")).withRequestBody(equalTo("not json")));
    }

    // The body is drained in the same chain: a response whose body is never read can hold the connection.
    private static HttpClientResponse sendChat(HttpClient httpClient, String contentType, String body) {
        return httpClient
            .rxRequest(HttpMethod.POST, "/llm-fields/v1/chat/completions")
            .flatMap(request -> request.putHeader("Content-Type", contentType).rxSend(body))
            .flatMap(response -> response.body().map(ignored -> response))
            .timeout(30, TimeUnit.SECONDS)
            .blockingGet();
    }
}
