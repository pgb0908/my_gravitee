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
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.gravitee.plugin.reactor.llm.proxy.GatewayAnswer.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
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
import io.gravitee.plugin.endpoint.llm.openai.LlmOpenAiEndpointConnectorFactory;
import io.gravitee.plugin.entrypoint.EntrypointConnectorPlugin;
import io.gravitee.plugin.entrypoint.llm.proxy.LlmProxyEntrypointConnectorFactory;
import io.vertx.core.http.HttpMethod;
import io.vertx.rxjava3.core.http.HttpClient;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The model of a chat request picks the endpoint groups to call, and a failed group hands over to the next one. */
@GatewayTest
@DeployApi("/apis/llm-api-routing.json")
class LlmProxyRoutingGatewayTest extends AbstractGatewayTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PRIMARY = "/primary/v1/chat/completions";
    private static final String SECONDARY = "/secondary/v1/chat/completions";
    private static final String CHAT_RESPONSE = "{\"id\":\"chatcmpl-1\",\"object\":\"chat.completion\",\"choices\":[]}";
    private static final String PROVIDER_ERROR = "{\"error\":{\"message\":\"overloaded\"}}";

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
    public void configureApi(ReactableApi<?> api, Class<?> definitionClass) {
        if (!isV4Api(definitionClass)) {
            return;
        }
        updateEndpoints((Api) api.getDefinition(), endpoint -> {
            String baseUrl = switch (endpoint.getName()) {
                case "unreachable-provider" -> "http://localhost:" + closedPort();
                case "primary-provider" -> "http://localhost:" + wiremock.port() + "/primary";
                default -> "http://localhost:" + wiremock.port() + "/secondary";
            };
            endpoint.setConfiguration("{\"baseUrl\":\"" + baseUrl + "\"}");
        });
    }

    @Test
    void should_send_a_model_only_to_the_provider_serving_it(HttpClient httpClient) {
        wiremock.stubFor(post(PRIMARY).willReturn(okJson(CHAT_RESPONSE)));

        GatewayAnswer answer = chat(httpClient, "chat-a");

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body()).isEqualTo(CHAT_RESPONSE);
        wiremock.verify(1, postRequestedFor(urlEqualTo(PRIMARY)));
        wiremock.verify(0, postRequestedFor(urlEqualTo(SECONDARY)));
    }

    @Test
    void should_hand_over_to_the_next_provider_when_the_first_is_unavailable(HttpClient httpClient) {
        assertHandOverAfter(httpClient, 503);
    }

    @Test
    void should_hand_over_to_the_next_provider_when_the_first_is_rate_limited(HttpClient httpClient) {
        assertHandOverAfter(httpClient, 429);
    }

    @Test
    void should_hand_over_to_the_next_provider_when_the_first_cannot_be_reached(HttpClient httpClient) {
        wiremock.stubFor(post(SECONDARY).willReturn(okJson(CHAT_RESPONSE)));

        GatewayAnswer answer = chat(httpClient, "chat-down");

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body()).isEqualTo(CHAT_RESPONSE);
    }

    @Test
    void should_pass_on_a_client_error_without_handing_over(HttpClient httpClient) {
        wiremock.stubFor(post(PRIMARY).willReturn(providerError(400)));

        GatewayAnswer answer = chat(httpClient, "chat-shared");

        assertThat(answer.status()).isEqualTo(400);
        assertThat(answer.body()).isEqualTo(PROVIDER_ERROR);
        wiremock.verify(0, postRequestedFor(urlEqualTo(SECONDARY)));
    }

    @Test
    void should_pass_on_the_answer_of_the_last_provider_when_every_provider_fails(HttpClient httpClient) {
        String lastError = "{\"error\":{\"message\":\"secondary overloaded\"}}";
        wiremock.stubFor(post(PRIMARY).willReturn(providerError(503)));
        wiremock.stubFor(
            post(SECONDARY).willReturn(aResponse().withStatus(503).withHeader("Content-Type", "application/json").withBody(lastError))
        );

        GatewayAnswer answer = chat(httpClient, "chat-shared");

        assertThat(answer.status()).isEqualTo(503);
        assertThat(answer.body()).isEqualTo(lastError);
    }

    @Test
    void should_answer_404_in_the_openai_format_for_a_model_no_provider_serves(HttpClient httpClient) throws IOException {
        GatewayAnswer answer = chat(httpClient, "nope");

        assertThat(answer.status()).isEqualTo(404);
        JsonNode error = JSON.readTree(answer.body()).path("error");
        assertThat(error.path("code").asText()).isEqualTo("model_not_found");
        assertThat(error.path("param").asText()).isEqualTo("model");
        assertThat(error.path("message").asText()).contains("nope");
        wiremock.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void should_answer_400_in_the_openai_format_for_a_chat_request_without_model(HttpClient httpClient) throws IOException {
        GatewayAnswer answer = send(httpClient, HttpMethod.POST, "/llm-routing/v1/chat/completions", "{\"messages\":[]}");

        assertThat(answer.status()).isEqualTo(400);
        JsonNode error = JSON.readTree(answer.body()).path("error");
        assertThat(error.path("type").asText()).isEqualTo("invalid_request_error");
        assertThat(error.path("param").asText()).isEqualTo("model");
        wiremock.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void should_list_the_models_of_the_routing_table_without_calling_a_provider(HttpClient httpClient) throws IOException {
        GatewayAnswer answer = send(httpClient, HttpMethod.GET, "/llm-routing/v1/models", null);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.contentType()).isEqualTo("application/json");
        JsonNode list = JSON.readTree(answer.body());
        assertThat(list.path("object").asText()).isEqualTo("list");
        assertThat(list.path("data").findValuesAsText("id")).containsExactly("chat-down", "chat-a", "chat-shared");
        assertThat(list.path("data").findValuesAsText("object")).containsOnly("model");
        wiremock.verify(0, anyRequestedFor(anyUrl()));
    }

    private void assertHandOverAfter(HttpClient httpClient, int firstStatus) {
        wiremock.stubFor(post(PRIMARY).willReturn(providerError(firstStatus)));
        wiremock.stubFor(post(SECONDARY).willReturn(okJson(CHAT_RESPONSE)));

        GatewayAnswer answer = chat(httpClient, "chat-shared");

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body()).isEqualTo(CHAT_RESPONSE);
        wiremock.verify(1, postRequestedFor(urlEqualTo(PRIMARY)));
        wiremock.verify(postRequestedFor(urlEqualTo(SECONDARY)).withRequestBody(equalToJson(chatRequest("chat-shared"))));
    }

    private static GatewayAnswer chat(HttpClient httpClient, String model) {
        return send(httpClient, HttpMethod.POST, "/llm-routing/v1/chat/completions", chatRequest(model));
    }

    private static String chatRequest(String model) {
        return "{\"model\":\"" + model + "\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}";
    }

    private static ResponseDefinitionBuilder providerError(int status) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(PROVIDER_ERROR);
    }

    // A port nothing listens on, so that connecting to it is refused straight away.
    private static int closedPort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to find a free local port for the unreachable provider", e);
        }
    }
}
