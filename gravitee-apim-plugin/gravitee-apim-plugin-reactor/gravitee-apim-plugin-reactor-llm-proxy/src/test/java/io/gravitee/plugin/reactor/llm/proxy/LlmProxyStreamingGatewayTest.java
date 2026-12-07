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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpMethod;
import io.vertx.core.http.HttpServer;
import io.vertx.rxjava3.core.http.HttpClient;
import io.vertx.rxjava3.core.http.HttpClientResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** A streamed provider answer reaches the client event by event, and its token usage is still logged. */
@GatewayTest
@DeployApi("/apis/llm-api-streaming.json")
class LlmProxyStreamingGatewayTest extends AbstractGatewayTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String STREAM_REQUEST = "{\"model\":\"m\",\"stream\":true,\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}";
    private static final String STREAM_REQUEST_ASKING_FOR_USAGE =
        "{\"model\":\"m\",\"stream\":true,\"stream_options\":{\"include_usage\":true},\"messages\":[]}";
    private static final String CONTENT_EVENT = "data: {\"model\":\"m\",\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}\n\n";
    private static final String USAGE_EVENT =
        "data: {\"model\":\"m\",\"choices\":[],\"usage\":{\"prompt_tokens\":30,\"completion_tokens\":10,\"total_tokens\":40}}\n\n";
    private static final String DONE_EVENT = "data: [DONE]\n\n";

    private static Vertx providerVertx;
    private static HttpServer provider;
    // Completed by the test once the client has received the first event: the provider only then sends the rest.
    private static volatile Promise<Void> restOfStream;
    private static final AtomicReference<String> providerRequestBody = new AtomicReference<>();

    private final Logger usageLogger = (Logger) LoggerFactory.getLogger(LlmUsageProcessor.class);
    private ListAppender<ILoggingEvent> usageLogs;
    private Level usageLoggerLevel;

    @BeforeEach
    void prepare_provider_and_capture_usage_logs() {
        restOfStream = Promise.promise();
        providerRequestBody.set(null);
        usageLoggerLevel = usageLogger.getLevel();
        usageLogger.setLevel(Level.INFO);
        usageLogs = new ListAppender<>();
        usageLogs.start();
        usageLogger.addAppender(usageLogs);
    }

    @AfterEach
    void release_usage_logs() {
        usageLogger.detachAppender(usageLogs);
        usageLogger.setLevel(usageLoggerLevel);
    }

    @AfterAll
    static void stop_provider() {
        if (providerVertx != null) {
            providerVertx.close().await();
        }
    }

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
        if (isV4Api(definitionClass)) {
            int providerPort = startedProvider().actualPort();
            updateEndpoints((Api) api.getDefinition(), endpoint ->
                endpoint.setConfiguration("{\"baseUrl\":\"http://localhost:" + providerPort + "\"}")
            );
        }
    }

    @Test
    void should_send_the_first_event_before_the_provider_has_finished(HttpClient httpClient) {
        List<String> received = streamChat(httpClient, STREAM_REQUEST);

        // Reaching this line means the first event came while the provider was still holding back the rest.
        assertThat(received.get(0)).startsWith(CONTENT_EVENT);
    }

    @Test
    void should_ask_for_the_usage_log_it_and_hide_it_from_a_client_that_did_not_ask(HttpClient httpClient) throws IOException {
        List<String> received = streamChat(httpClient, STREAM_REQUEST);

        assertThat(String.join("", received)).isEqualTo(CONTENT_EVENT + DONE_EVENT);
        JsonNode sent = JSON.readTree(providerRequestBody.get());
        assertThat(sent.path("stream_options").path("include_usage").asBoolean()).isTrue();
        assertThat(usageLines()).containsExactly(
            "llm.usage api=llm-api-streaming plan=default_plan application=1 status=200 stream=true " +
                "requested_model=m model=m prompt_tokens=30 completion_tokens=10 total_tokens=40"
        );
    }

    @Test
    void should_relay_the_usage_event_to_a_client_that_asked_for_it(HttpClient httpClient) {
        List<String> received = streamChat(httpClient, STREAM_REQUEST_ASKING_FOR_USAGE);

        assertThat(String.join("", received)).isEqualTo(CONTENT_EVENT + USAGE_EVENT + DONE_EVENT);
        assertThat(providerRequestBody.get()).isEqualTo(STREAM_REQUEST_ASKING_FOR_USAGE);
    }

    // The provider holds the rest of the stream until the client has the first event: were the gateway to buffer the
    // answer, the first event would never come and this would time out.
    private static List<String> streamChat(HttpClient httpClient, String body) {
        return httpClient
            .rxRequest(HttpMethod.POST, "/llm-stream/v1/chat/completions")
            .flatMap(request -> request.putHeader("Content-Type", "application/json").rxSend(body))
            .flatMapPublisher(HttpClientResponse::toFlowable)
            .map(chunk -> chunk.toString())
            .doOnNext(chunk -> restOfStream.tryComplete())
            .toList()
            .timeout(10, TimeUnit.SECONDS)
            .blockingGet();
    }

    private List<String> usageLines() {
        return usageLogs.list
            .stream()
            .map(ILoggingEvent::getFormattedMessage)
            .filter(line -> line.startsWith("llm.usage"))
            .toList();
    }

    private static synchronized HttpServer startedProvider() {
        if (provider == null) {
            providerVertx = Vertx.vertx();
            provider = providerVertx
                .createHttpServer()
                .requestHandler(request ->
                    request
                        .body()
                        .onSuccess(body -> {
                            providerRequestBody.set(body.toString());
                            var response = request.response().setChunked(true).putHeader("Content-Type", "text/event-stream");
                            response.write(CONTENT_EVENT);
                            restOfStream
                                .future()
                                .onComplete(released -> response.write(USAGE_EVENT).compose(v -> response.end(DONE_EVENT)));
                        })
                )
                .listen(0)
                .await();
        }
        return provider;
    }
}
