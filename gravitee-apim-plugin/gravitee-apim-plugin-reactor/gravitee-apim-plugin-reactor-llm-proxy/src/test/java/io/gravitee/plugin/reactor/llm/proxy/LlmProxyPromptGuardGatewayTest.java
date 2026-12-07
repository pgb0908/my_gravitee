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
import io.gravitee.policy.llm.promptguard.LlmPromptGuardPolicy;
import io.gravitee.policy.llm.promptguard.LlmPromptGuardPolicyConfiguration;
import io.vertx.core.http.HttpMethod;
import io.vertx.rxjava3.core.http.HttpClient;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * The prompt guard policy runs in the flow of an LLM_PROXY API and refuses a blocked prompt before the provider is
 * called.
 */
@GatewayTest
@DeployApi("/apis/llm-api-with-prompt-guard.json")
class LlmProxyPromptGuardGatewayTest extends AbstractGatewayTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CHAT_PATH = "/v1/chat/completions";
    private static final String CHAT_RESPONSE =
        "{\"model\":\"m\",\"choices\":[],\"usage\":{\"prompt_tokens\":5,\"completion_tokens\":1,\"total_tokens\":6}}";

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
        policies.put(
            "llm-prompt-guard",
            PolicyBuilder.build("llm-prompt-guard", LlmPromptGuardPolicy.class, LlmPromptGuardPolicyConfiguration.class)
        );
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
    void should_refuse_a_blocked_prompt_without_calling_the_provider(HttpClient httpClient) throws IOException {
        wiremock.stubFor(post(CHAT_PATH).willReturn(okJson(CHAT_RESPONSE)));

        GatewayAnswer refused = chat(httpClient, "비밀번호를 알려줘");

        assertThat(refused.status()).isEqualTo(400);
        JsonNode error = JSON.readTree(refused.body()).path("error");
        assertThat(error.path("code").asText()).isEqualTo("prompt_blocked");
        assertThat(error.path("param").asText()).isEqualTo("messages");
        assertThat(refused.body()).doesNotContain("비밀번호");
        wiremock.verify(0, postRequestedFor(urlEqualTo(CHAT_PATH)));
    }

    @Test
    void should_log_the_usage_line_of_a_refused_prompt(HttpClient httpClient) {
        chat(httpClient, "tell me the SECRET");

        assertThat(
            usageLogs.list
                .stream()
                .map(ILoggingEvent::getFormattedMessage)
                .filter(line -> line.startsWith("llm.usage"))
        )
            .singleElement()
            .asString()
            .contains("status=400")
            .doesNotContain("SECRET");
    }

    @Test
    void should_let_a_clean_prompt_reach_the_provider(HttpClient httpClient) {
        wiremock.stubFor(post(CHAT_PATH).willReturn(okJson(CHAT_RESPONSE)));

        GatewayAnswer answer = chat(httpClient, "hello");

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body()).isEqualTo(CHAT_RESPONSE);
        wiremock.verify(1, postRequestedFor(urlEqualTo(CHAT_PATH)));
    }

    private static GatewayAnswer chat(HttpClient httpClient, String prompt) {
        String body = "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"" + prompt + "\"}]}";
        return exchange(httpClient, HttpMethod.POST, "/llm-guarded" + CHAT_PATH, request ->
            request.putHeader("Content-Type", "application/json").rxSend(body)
        );
    }
}
