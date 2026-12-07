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
import static io.gravitee.plugin.reactor.llm.proxy.GatewayAnswer.send;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.gravitee.apim.gateway.tests.sdk.AbstractGatewayTest;
import io.gravitee.apim.gateway.tests.sdk.annotations.DeployApi;
import io.gravitee.apim.gateway.tests.sdk.annotations.GatewayTest;
import io.gravitee.apim.gateway.tests.sdk.configuration.GatewayConfigurationBuilder;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** The usage line is written once the response has been sent, so it sees what is only known at the end of the response. */
@GatewayTest
@DeployApi("/apis/llm-api-with-tokens-on-response-end.json")
class LlmProxyUsageAfterResponseGatewayTest extends AbstractGatewayTest {

    private static final int REQUEST_TIMEOUT_MS = 500;
    private static final String CHAT_REQUEST = "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}";
    // No usage field: the only token count the line can show is the one the policy sets at the end of the response.
    private static final String CHAT_RESPONSE_WITHOUT_USAGE = "{\"id\":\"chatcmpl-1\",\"object\":\"chat.completion\",\"model\":\"m\"}";
    private static final String EVENTS_WITHOUT_USAGE = "data: {\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}\n\ndata: [DONE]\n\n";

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
    protected void configureGateway(GatewayConfigurationBuilder gatewayConfigurationBuilder) {
        super.configureGateway(gatewayConfigurationBuilder);
        gatewayConfigurationBuilder.set("http.requestTimeout", REQUEST_TIMEOUT_MS);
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
        policies.put("tokens-on-response-end", PolicyBuilder.build("tokens-on-response-end", TokensOnResponseEndPolicy.class));
    }

    @Override
    public void configureApi(ReactableApi<?> api, Class<?> definitionClass) {
        if (isV4Api(definitionClass)) {
            updateEndpoints((Api) api.getDefinition(), endpoint ->
                endpoint.setConfiguration("{\"baseUrl\":\"http://localhost:" + wiremock.port() + "\"}")
            );
        }
    }

    // An event stream: the gateway hands its chunks to the client as they come instead of buffering them first.
    @Test
    void should_log_the_tokens_known_only_once_the_response_has_been_sent(HttpClient httpClient) {
        wiremock.stubFor(
            post("/v1/chat/completions").willReturn(
                aResponse().withStatus(200).withHeader("Content-Type", "text/event-stream").withBody(EVENTS_WITHOUT_USAGE)
            )
        );

        GatewayAnswer answer = send(httpClient, HttpMethod.POST, "/llm-late-usage/v1/chat/completions", CHAT_REQUEST);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body()).isEqualTo(EVENTS_WITHOUT_USAGE);
        assertThat(usageLines()).containsExactly(
            "llm.usage api=llm-api-with-tokens-on-response-end plan=default_plan application=1 status=200 stream=- " +
                "requested_model=m model=- prompt_tokens=- completion_tokens=- total_tokens=" +
                TokensOnResponseEndPolicy.TOTAL_TOKENS
        );
    }

    @Test
    void should_log_a_request_cut_by_the_request_timeout(HttpClient httpClient) {
        wiremock.stubFor(
            post("/v1/chat/completions").willReturn(okJson(CHAT_RESPONSE_WITHOUT_USAGE).withFixedDelay(REQUEST_TIMEOUT_MS * 4))
        );

        GatewayAnswer answer = send(httpClient, HttpMethod.POST, "/llm-late-usage/v1/chat/completions", CHAT_REQUEST);

        assertThat(answer.status()).isEqualTo(504);
        assertThat(usageLines()).containsExactly(
            "llm.usage api=llm-api-with-tokens-on-response-end plan=default_plan application=1 status=504 stream=- " +
                "requested_model=m model=- prompt_tokens=- completion_tokens=- total_tokens=-"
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
