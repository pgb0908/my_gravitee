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
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.gravitee.plugin.reactor.llm.proxy.GatewayAnswer.exchange;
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
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * An application that has used the token limit of its plan is refused before the provider is called. Each test uses
 * its own application, as the gateway, and so the tokens used, are shared by the whole class.
 */
@GatewayTest
@DeployApi("/apis/llm-api-with-token-limit.json")
class LlmProxyTokenLimitGatewayTest extends AbstractGatewayTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CHAT_PATH = "/v1/chat/completions";
    // 60 tokens per answer against a limit of 100: the first answer leaves 40, the second goes past the limit.
    private static final String CHAT_RESPONSE =
        "{\"model\":\"m\",\"choices\":[],\"usage\":{\"prompt_tokens\":50,\"completion_tokens\":10,\"total_tokens\":60}}";
    private static final String STREAM_RESPONSE =
        "data: {\"model\":\"m\",\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}\n\n" +
        "data: {\"model\":\"m\",\"choices\":[],\"usage\":{\"prompt_tokens\":50,\"completion_tokens\":10,\"total_tokens\":60}}\n\n" +
        "data: [DONE]\n\n";

    private final Logger usageLogger = (Logger) LoggerFactory.getLogger(LlmUsageProcessor.class);
    private ListAppender<ILoggingEvent> usageLogs;
    private Level usageLoggerLevel;

    @BeforeEach
    void capture_usage_logs() {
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
        policies.put("application-from-header", PolicyBuilder.build("application-from-header", ApplicationFromHeaderPolicy.class));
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
    void should_refuse_an_application_past_its_limit_without_calling_the_provider(HttpClient httpClient) throws IOException {
        wiremock.stubFor(post(CHAT_PATH).willReturn(okJson(CHAT_RESPONSE)));

        assertThat(chat(httpClient, "greedy-app", false).status()).isEqualTo(200);
        assertThat(chat(httpClient, "greedy-app", false).status()).isEqualTo(200);
        GatewayAnswer refused = chat(httpClient, "greedy-app", false);

        assertThat(refused.status()).isEqualTo(429);
        JsonNode error = JSON.readTree(refused.body()).path("error");
        assertThat(error.path("code").asText()).isEqualTo("rate_limit_exceeded");
        assertThat(error.path("type").asText()).isEqualTo("tokens");
        wiremock.verify(2, postRequestedFor(urlEqualTo(CHAT_PATH)));
    }

    @Test
    void should_keep_serving_another_application_of_the_same_plan(HttpClient httpClient) {
        wiremock.stubFor(post(CHAT_PATH).willReturn(okJson(CHAT_RESPONSE)));
        chat(httpClient, "busy-app", false);
        chat(httpClient, "busy-app", false);

        assertThat(chat(httpClient, "busy-app", false).status()).isEqualTo(429);
        assertThat(chat(httpClient, "quiet-app", false).status()).isEqualTo(200);
    }

    @Test
    void should_count_the_tokens_of_streamed_answers(HttpClient httpClient) {
        wiremock.stubFor(
            post(CHAT_PATH).willReturn(
                aResponse().withStatus(200).withHeader("Content-Type", "text/event-stream").withBody(STREAM_RESPONSE)
            )
        );

        assertThat(chat(httpClient, "streaming-app", true).status()).isEqualTo(200);
        assertThat(chat(httpClient, "streaming-app", true).status()).isEqualTo(200);

        assertThat(chat(httpClient, "streaming-app", true).status()).isEqualTo(429);
        wiremock.verify(2, postRequestedFor(urlEqualTo(CHAT_PATH)));
    }

    @Test
    void should_log_the_usage_line_of_a_refused_request(HttpClient httpClient) {
        wiremock.stubFor(post(CHAT_PATH).willReturn(okJson(CHAT_RESPONSE)));
        chat(httpClient, "logged-app", false);
        chat(httpClient, "logged-app", false);

        chat(httpClient, "logged-app", false);

        assertThat(usageLines())
            .last()
            .isEqualTo(
                "llm.usage api=llm-api-with-token-limit plan=default_plan application=logged-app status=429 stream=- " +
                    "requested_model=m model=- prompt_tokens=- completion_tokens=- total_tokens=-"
            );
    }

    private static GatewayAnswer chat(HttpClient httpClient, String application, boolean stream) {
        String body = "{\"model\":\"m\"," + (stream ? "\"stream\":true," : "") + "\"messages\":[]}";
        return exchange(httpClient, HttpMethod.POST, "/llm-limited" + CHAT_PATH, request ->
            request
                .putHeader("Content-Type", "application/json")
                .putHeader(ApplicationFromHeaderPolicy.APPLICATION_HEADER, application)
                .rxSend(body)
        );
    }

    private List<String> usageLines() {
        return usageLogs.list
            .stream()
            .map(ILoggingEvent::getFormattedMessage)
            .filter(line -> line.startsWith("llm.usage"))
            .toList();
    }
}
