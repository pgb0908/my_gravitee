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
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.gravitee.plugin.reactor.llm.proxy.GatewayAnswer.exchange;
import static io.gravitee.plugin.reactor.llm.proxy.GatewayAnswer.send;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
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
import io.gravitee.plugin.endpoint.llm.openai.LlmOpenAiEndpointConnector;
import io.gravitee.plugin.endpoint.llm.openai.LlmOpenAiEndpointConnectorFactory;
import io.gravitee.plugin.entrypoint.EntrypointConnectorPlugin;
import io.gravitee.plugin.entrypoint.http.proxy.HttpProxyEntrypointConnectorFactory;
import io.vertx.core.http.HttpMethod;
import io.vertx.rxjava3.core.http.HttpClient;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * The Phase 2 endpoint behaviours, run through an API of type LLM_PROXY: they only pass when this reactor runs the API.
 */
@GatewayTest
@DeployApi({ "/apis/llm-proxy-api.json", "/apis/proxy-api.json" })
class LlmProxyReactorGatewayTest extends AbstractGatewayTest {

    private static final String CHAT_REQUEST = "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}";
    private static final String CHAT_RESPONSE =
        "{\"id\":\"chatcmpl-1\",\"object\":\"chat.completion\",\"model\":\"m\"," +
        "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"Hello\"},\"finish_reason\":\"stop\"}]," +
        "\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":1,\"total_tokens\":4}}";

    private final Logger connectorLogger = (Logger) LoggerFactory.getLogger(LlmOpenAiEndpointConnector.class);
    private ListAppender<ILoggingEvent> connectorLogs;
    private Level connectorLoggerLevel;

    @BeforeEach
    void capture_connector_logs() {
        connectorLoggerLevel = connectorLogger.getLevel();
        connectorLogger.setLevel(Level.INFO);
        connectorLogs = new ListAppender<>();
        connectorLogs.start();
        connectorLogger.addAppender(connectorLogs);
    }

    @AfterEach
    void release_connector_logs() {
        connectorLogger.detachAppender(connectorLogs);
        connectorLogger.setLevel(connectorLoggerLevel);
    }

    @Override
    public void configureReactors(Set<ReactorPlugin<? extends ReactorFactory<?>>> reactors) {
        reactors.add(LlmProxyReactorPlugin.INSTANCE);
    }

    @Override
    public void configureEntrypoints(Map<String, EntrypointConnectorPlugin<?, ?>> entrypoints) {
        entrypoints.putIfAbsent("http-proxy", EntrypointBuilder.build("http-proxy", HttpProxyEntrypointConnectorFactory.class));
    }

    @Override
    public void configureEndpoints(Map<String, EndpointConnectorPlugin<?, ?>> endpoints) {
        endpoints.putIfAbsent("llm-openai", EndpointBuilder.build("llm-openai", LlmOpenAiEndpointConnectorFactory.class));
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
    void should_relay_a_chat_completion_of_an_llm_proxy_api(HttpClient httpClient) {
        wiremock.stubFor(post("/v1/chat/completions").willReturn(okJson(CHAT_RESPONSE)));

        GatewayAnswer answer = send(httpClient, HttpMethod.POST, "/llm/v1/chat/completions", CHAT_REQUEST);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.contentType()).isEqualTo("application/json");
        assertThat(answer.body()).isEqualTo(CHAT_RESPONSE);
        wiremock.verify(postRequestedFor(urlEqualTo("/v1/chat/completions")).withRequestBody(equalToJson(CHAT_REQUEST)));
    }

    @Test
    void should_relay_a_models_request_with_its_query_string(HttpClient httpClient) {
        wiremock.stubFor(get(urlPathEqualTo("/v1/models")).willReturn(okJson("{\"object\":\"list\",\"data\":[]}")));

        GatewayAnswer answer = send(httpClient, HttpMethod.GET, "/llm/v1/models?limit=1", null);

        assertThat(answer.status()).isEqualTo(200);
        wiremock.verify(getRequestedFor(urlEqualTo("/v1/models?limit=1")));
    }

    @Test
    void should_not_forward_the_client_authorization_to_the_provider(HttpClient httpClient) {
        wiremock.stubFor(post("/v1/chat/completions").willReturn(okJson(CHAT_RESPONSE)));

        GatewayAnswer answer = exchange(httpClient, HttpMethod.POST, "/llm/v1/chat/completions", request ->
            request.putHeader("Content-Type", "application/json").putHeader("Authorization", "Bearer client-token").rxSend(CHAT_REQUEST)
        );

        assertThat(answer.status()).isEqualTo(200);
        wiremock.verify(postRequestedFor(urlEqualTo("/v1/chat/completions")).withoutHeader("Authorization"));
    }

    @Test
    void should_reject_a_path_outside_the_allow_list_without_calling_the_provider(HttpClient httpClient) {
        GatewayAnswer answer = send(httpClient, HttpMethod.POST, "/llm/v1/files", "{}");

        assertThat(answer.status()).isEqualTo(404);
        assertThat(answer.body()).contains("\"code\":\"path_not_allowed\"");
        assertThat(wiremock.getAllServeEvents()).isEmpty();
    }

    @Test
    void should_log_the_token_usage_with_the_llm_proxy_api_id(HttpClient httpClient) {
        wiremock.stubFor(post("/v1/chat/completions").willReturn(okJson(CHAT_RESPONSE)));

        send(httpClient, HttpMethod.POST, "/llm/v1/chat/completions", CHAT_REQUEST);

        assertThat(connectorLogs.list)
            .extracting(ILoggingEvent::getFormattedMessage)
            .filteredOn(line -> line.startsWith("llm.usage"))
            .containsExactly("llm.usage api=llm-proxy-api model=m prompt_tokens=3 completion_tokens=1 total_tokens=4");
    }

    @Test
    void should_keep_serving_a_proxy_api_next_to_an_llm_proxy_api(HttpClient httpClient) {
        wiremock.stubFor(
            post("/v1/chat/completions").willReturn(
                aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(CHAT_RESPONSE)
            )
        );

        GatewayAnswer answer = send(httpClient, HttpMethod.POST, "/proxy/v1/chat/completions", CHAT_REQUEST);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body()).isEqualTo(CHAT_RESPONSE);
        wiremock.verify(postRequestedFor(urlEqualTo("/v1/chat/completions")).withHeader("Content-Type", equalTo("application/json")));
    }
}
