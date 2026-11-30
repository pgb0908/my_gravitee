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
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.gravitee.apim.gateway.tests.sdk.AbstractGatewayTest;
import io.gravitee.apim.gateway.tests.sdk.annotations.DeployApi;
import io.gravitee.apim.gateway.tests.sdk.annotations.GatewayTest;
import io.gravitee.apim.gateway.tests.sdk.connector.EndpointBuilder;
import io.gravitee.apim.gateway.tests.sdk.connector.EntrypointBuilder;
import io.gravitee.definition.model.v4.Api;
import io.gravitee.gateway.reactor.ReactableApi;
import io.gravitee.plugin.endpoint.EndpointConnectorPlugin;
import io.gravitee.plugin.entrypoint.EntrypointConnectorPlugin;
import io.gravitee.plugin.entrypoint.http.proxy.HttpProxyEntrypointConnectorFactory;
import io.reactivex.rxjava3.core.Single;
import io.vertx.core.http.HttpMethod;
import io.vertx.rxjava3.core.http.HttpClient;
import io.vertx.rxjava3.core.http.HttpClientRequest;
import io.vertx.rxjava3.core.http.HttpClientResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

@GatewayTest
@DeployApi("/apis/llm-api.json")
class LlmOpenAiEndpointConnectorGatewayTest extends AbstractGatewayTest {

    private static final String UNREACHABLE_API_ID = "llm-api-unreachable";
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
        // A new appender per test: the gateway test SDK keeps one test instance for the whole class.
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
    public void configureEntrypoints(Map<String, EntrypointConnectorPlugin<?, ?>> entrypoints) {
        entrypoints.putIfAbsent("http-proxy", EntrypointBuilder.build("http-proxy", HttpProxyEntrypointConnectorFactory.class));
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
        int providerPort = UNREACHABLE_API_ID.equals(api.getId()) ? closedPort() : wiremock.port();
        updateEndpoints((Api) api.getDefinition(), endpoint ->
            endpoint.setConfiguration("{\"baseUrl\":\"http://localhost:" + providerPort + "\"}")
        );
    }

    @Test
    void should_relay_chat_completion_body_and_return_provider_status_and_body(HttpClient httpClient) {
        wiremock.stubFor(post("/v1/chat/completions").willReturn(okJson(CHAT_RESPONSE)));

        GatewayAnswer answer = send(httpClient, HttpMethod.POST, "/llm/v1/chat/completions", CHAT_REQUEST);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.contentType()).isEqualTo("application/json");
        assertThat(answer.body()).isEqualTo(CHAT_RESPONSE);
        wiremock.verify(
            postRequestedFor(urlEqualTo("/v1/chat/completions"))
                .withHeader("Content-Type", equalTo("application/json"))
                .withRequestBody(equalToJson(CHAT_REQUEST))
        );
    }

    @Test
    void should_relay_models_request_with_its_query_string(HttpClient httpClient) {
        wiremock.stubFor(get(urlPathEqualTo("/v1/models")).willReturn(okJson("{\"object\":\"list\",\"data\":[]}")));

        GatewayAnswer answer = send(httpClient, HttpMethod.GET, "/llm/v1/models?limit=1", null);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body()).isEqualTo("{\"object\":\"list\",\"data\":[]}");
        wiremock.verify(getRequestedFor(urlEqualTo("/v1/models?limit=1")));
    }

    @Test
    void should_return_provider_error_status_and_body_unchanged(HttpClient httpClient) {
        String error = "{\"error\":{\"message\":\"model 'nope' not found\",\"type\":\"not_found_error\"}}";
        wiremock.stubFor(
            post("/v1/chat/completions").willReturn(
                aResponse().withStatus(404).withHeader("Content-Type", "application/json").withBody(error)
            )
        );

        GatewayAnswer answer = send(httpClient, HttpMethod.POST, "/llm/v1/chat/completions", CHAT_REQUEST);

        assertThat(answer.status()).isEqualTo(404);
        assertThat(answer.body()).isEqualTo(error);
    }

    @Test
    void should_not_forward_client_headers_other_than_content_type_and_accept(HttpClient httpClient) {
        wiremock.stubFor(post("/v1/chat/completions").willReturn(okJson(CHAT_RESPONSE)));

        GatewayAnswer answer = exchange(httpClient, HttpMethod.POST, "/llm/v1/chat/completions", request ->
            request
                .putHeader("Content-Type", "application/json")
                .putHeader("Accept", "application/json")
                .putHeader("X-Client-Secret", "do-not-forward")
                .rxSend(CHAT_REQUEST)
        );

        assertThat(answer.status()).isEqualTo(200);
        assertThat(wiremock.findAll(postRequestedFor(urlEqualTo("/v1/chat/completions"))))
            .singleElement()
            .satisfies(request -> {
                assertThat(request.getHeader("Accept")).isEqualTo("application/json");
                assertThat(request.containsHeader("X-Client-Secret")).isFalse();
            });
    }

    @Test
    void should_return_the_whole_event_stream_when_the_provider_streams(HttpClient httpClient) {
        String events = "data: {\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}\n\ndata: [DONE]\n\n";
        wiremock.stubFor(
            post("/v1/chat/completions").willReturn(
                aResponse().withStatus(200).withHeader("Content-Type", "text/event-stream").withBody(events)
            )
        );

        GatewayAnswer answer = send(httpClient, HttpMethod.POST, "/llm/v1/chat/completions", CHAT_REQUEST);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.contentType()).isEqualTo("text/event-stream");
        assertThat(answer.body()).isEqualTo(events);
    }

    @Test
    @DeployApi("/apis/llm-api-with-key.json")
    void should_send_the_configured_api_key_instead_of_the_client_authorization(HttpClient httpClient) {
        wiremock.stubFor(post("/v1/chat/completions").willReturn(okJson(CHAT_RESPONSE)));

        GatewayAnswer answer = exchange(httpClient, HttpMethod.POST, "/llm-keyed/v1/chat/completions", request ->
            request.putHeader("Content-Type", "application/json").putHeader("Authorization", "Bearer client-token").rxSend(CHAT_REQUEST)
        );

        assertThat(answer.status()).isEqualTo(200);
        wiremock.verify(postRequestedFor(urlEqualTo("/v1/chat/completions")).withHeader("Authorization", equalTo("Bearer sk-test")));
    }

    @Test
    void should_not_send_any_authorization_when_no_api_key_is_configured(HttpClient httpClient) {
        wiremock.stubFor(post("/v1/chat/completions").willReturn(okJson(CHAT_RESPONSE)));

        GatewayAnswer answer = exchange(httpClient, HttpMethod.POST, "/llm/v1/chat/completions", request ->
            request.putHeader("Content-Type", "application/json").putHeader("Authorization", "Bearer client-token").rxSend(CHAT_REQUEST)
        );

        assertThat(answer.status()).isEqualTo(200);
        wiremock.verify(postRequestedFor(urlEqualTo("/v1/chat/completions")).withoutHeader("Authorization"));
    }

    @Test
    void should_reject_a_path_outside_the_allow_list_without_calling_the_provider(HttpClient httpClient) throws JsonProcessingException {
        GatewayAnswer answer = exchange(httpClient, HttpMethod.POST, "/llm/v1/files", request ->
            request.putHeader("Content-Type", "application/json").putHeader("Accept", "application/json").rxSend("{}")
        );

        assertThat(answer.status()).isEqualTo(404);
        assertThat(answer.contentType()).isEqualTo("application/json");
        ObjectMapper json = new ObjectMapper();
        assertThat(json.readTree(answer.body())).isEqualTo(
            json.readTree(
                "{\"error\":{\"message\":\"Path not allowed: POST /v1/files\",\"type\":\"invalid_request_error\",\"param\":null,\"code\":\"path_not_allowed\"}}"
            )
        );
        assertThat(wiremock.getAllServeEvents()).isEmpty();
    }

    @Test
    void should_reject_an_allowed_path_called_with_another_method(HttpClient httpClient) {
        GatewayAnswer answer = send(httpClient, HttpMethod.GET, "/llm/v1/chat/completions", null);

        assertThat(answer.status()).isEqualTo(404);
        assertThat(wiremock.getAllServeEvents()).isEmpty();
    }

    @Test
    void should_log_the_model_and_token_usage_of_a_chat_completion(HttpClient httpClient) {
        wiremock.stubFor(post("/v1/chat/completions").willReturn(okJson(CHAT_RESPONSE)));

        GatewayAnswer answer = send(httpClient, HttpMethod.POST, "/llm/v1/chat/completions", CHAT_REQUEST);

        assertThat(answer.body()).isEqualTo(CHAT_RESPONSE);
        assertThat(usageLines()).containsExactly("llm.usage api=llm-api model=m prompt_tokens=3 completion_tokens=1 total_tokens=4");
    }

    @Test
    void should_relay_a_response_without_usage_unchanged_and_log_no_usage(HttpClient httpClient) {
        wiremock.stubFor(get("/v1/models").willReturn(okJson("{\"object\":\"list\",\"data\":[]}")));
        wiremock.stubFor(
            post("/v1/chat/completions").willReturn(
                aResponse().withStatus(500).withHeader("Content-Type", "application/json").withBody("internal error, not json")
            )
        );

        GatewayAnswer models = send(httpClient, HttpMethod.GET, "/llm/v1/models", null);
        GatewayAnswer failure = send(httpClient, HttpMethod.POST, "/llm/v1/chat/completions", CHAT_REQUEST);

        assertThat(models.status()).isEqualTo(200);
        assertThat(models.body()).isEqualTo("{\"object\":\"list\",\"data\":[]}");
        assertThat(failure.status()).isEqualTo(500);
        assertThat(failure.body()).isEqualTo("internal error, not json");
        assertThat(usageLines()).isEmpty();
    }

    @Test
    @DeployApi("/apis/llm-api-unreachable.json")
    void should_answer_502_when_the_provider_cannot_be_reached(HttpClient httpClient) {
        GatewayAnswer answer = send(httpClient, HttpMethod.POST, "/llm-unreachable/v1/chat/completions", CHAT_REQUEST);

        assertThat(answer.status()).isEqualTo(502);
    }

    private List<String> usageLines() {
        return connectorLogs.list
            .stream()
            .map(ILoggingEvent::getFormattedMessage)
            .filter(line -> line.startsWith("llm.usage"))
            .toList();
    }

    private static GatewayAnswer send(HttpClient httpClient, HttpMethod method, String path, String body) {
        return exchange(httpClient, method, path, request -> {
            if (body == null) {
                return request.rxSend();
            }
            return request.putHeader("Content-Type", "application/json").rxSend(body);
        });
    }

    // Status, header and body are collected in one chain: reading the body later could miss it once the response ended.
    private static GatewayAnswer exchange(
        HttpClient httpClient,
        HttpMethod method,
        String path,
        Function<HttpClientRequest, Single<HttpClientResponse>> sender
    ) {
        return httpClient
            .rxRequest(method, path)
            .flatMap(sender::apply)
            .flatMap(response ->
                response.body().map(body -> new GatewayAnswer(response.statusCode(), response.getHeader("Content-Type"), body.toString()))
            )
            .timeout(30, TimeUnit.SECONDS)
            .blockingGet();
    }

    private record GatewayAnswer(int status, String contentType, String body) {}

    // A port nothing listens on, so that connecting to it is refused straight away.
    private static int closedPort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to find a free local port for the unreachable provider", e);
        }
    }
}
