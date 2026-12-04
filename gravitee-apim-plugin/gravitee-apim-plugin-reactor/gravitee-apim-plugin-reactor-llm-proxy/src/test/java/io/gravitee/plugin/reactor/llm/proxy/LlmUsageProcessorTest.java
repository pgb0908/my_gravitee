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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.gravitee.gateway.core.component.CustomComponentProvider;
import io.gravitee.gateway.reactive.api.context.ContextAttributes;
import io.gravitee.gateway.reactive.core.context.DefaultExecutionContext;
import io.gravitee.gateway.reactive.core.context.MutableRequest;
import io.gravitee.gateway.reactive.core.context.MutableResponse;
import io.gravitee.node.api.Node;
import io.gravitee.plugin.endpoint.llm.openai.LlmOpenAiEndpointConnector;
import io.gravitee.plugin.entrypoint.llm.proxy.LlmProxyEntrypointConnector;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class LlmUsageProcessorTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(LlmUsageProcessor.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final MutableResponse response = mock(MutableResponse.class);
    private final DefaultExecutionContext ctx = new DefaultExecutionContext(mock(MutableRequest.class), response);
    private final LlmUsageProcessor processor = new LlmUsageProcessor();

    @BeforeEach
    void captureLogs() {
        // The execution context logger reads the node to tag its lines.
        CustomComponentProvider components = new CustomComponentProvider();
        components.add(Node.class, mock(Node.class));
        ctx.componentProvider(components);
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
    }

    @Test
    void should_log_one_usage_line_from_the_request_attributes_and_the_response_status() {
        when(response.status()).thenReturn(200);
        ctx.setAttribute(ContextAttributes.ATTR_API, "llm-api");
        ctx.setAttribute(ContextAttributes.ATTR_PLAN, "free");
        ctx.setAttribute(ContextAttributes.ATTR_APPLICATION, "chatbot");
        ctx.setAttribute(LlmProxyEntrypointConnector.ATTR_MODEL, "gpt-4o");
        ctx.setAttribute(LlmProxyEntrypointConnector.ATTR_STREAM, false);
        ctx.setAttribute(LlmOpenAiEndpointConnector.ATTR_RESPONSE_MODEL, "gpt-4o-2024");
        ctx.setAttribute(LlmOpenAiEndpointConnector.ATTR_PROMPT_TOKENS, 3L);
        ctx.setAttribute(LlmOpenAiEndpointConnector.ATTR_COMPLETION_TOKENS, 1L);
        ctx.setAttribute(LlmOpenAiEndpointConnector.ATTR_TOTAL_TOKENS, 4L);

        processor.execute(ctx).test().assertComplete();

        assertThat(lines()).containsExactly(
            "llm.usage api=llm-api plan=free application=chatbot status=200 stream=false " +
                "requested_model=gpt-4o model=gpt-4o-2024 prompt_tokens=3 completion_tokens=1 total_tokens=4"
        );
    }

    @Test
    void should_log_dashes_for_a_request_that_never_reached_the_provider() {
        when(response.status()).thenReturn(404);
        ctx.setAttribute(ContextAttributes.ATTR_API, "llm-api");

        processor.execute(ctx).test().assertComplete();

        assertThat(lines()).containsExactly(
            "llm.usage api=llm-api plan=- application=- status=404 stream=- " +
                "requested_model=- model=- prompt_tokens=- completion_tokens=- total_tokens=-"
        );
    }

    @Test
    void should_not_log_the_subscription_id_which_a_keyless_plan_sets_to_the_client_address() {
        when(response.status()).thenReturn(200);
        ctx.setAttribute(ContextAttributes.ATTR_SUBSCRIPTION_ID, "203.0.113.7");

        processor.execute(ctx).test().assertComplete();

        assertThat(lines()).singleElement().asString().doesNotContain("203.0.113.7");
    }

    @Test
    void should_write_a_dash_for_an_attribute_of_an_unexpected_type() {
        when(response.status()).thenReturn(200);
        ctx.setAttribute(LlmProxyEntrypointConnector.ATTR_MODEL, 42);
        ctx.setAttribute(LlmOpenAiEndpointConnector.ATTR_PROMPT_TOKENS, "3");

        processor.execute(ctx).test().assertComplete();

        assertThat(lines()).singleElement().asString().contains("requested_model=- ").contains("prompt_tokens=- ");
    }

    @Test
    void should_complete_without_a_usage_line_when_reading_the_context_fails() {
        when(response.status()).thenThrow(new IllegalStateException("boom"));

        processor.execute(ctx).test().assertComplete();

        assertThat(lines()).isEmpty();
        assertThat(logs.list).anyMatch(event -> event.getFormattedMessage().startsWith("Unable to log the LLM usage"));
    }

    @Test
    void should_read_the_attributes_written_by_the_llm_proxy_entrypoint_and_the_llm_openai_endpoint() {
        assertThat(List.of(LlmUsageProcessor.ATTR_REQUESTED_MODEL, LlmUsageProcessor.ATTR_STREAM)).containsExactly(
            LlmProxyEntrypointConnector.ATTR_MODEL,
            LlmProxyEntrypointConnector.ATTR_STREAM
        );
        assertThat(
            List.of(
                LlmUsageProcessor.ATTR_RESPONSE_MODEL,
                LlmUsageProcessor.ATTR_PROMPT_TOKENS,
                LlmUsageProcessor.ATTR_COMPLETION_TOKENS,
                LlmUsageProcessor.ATTR_TOTAL_TOKENS
            )
        ).containsExactly(
            LlmOpenAiEndpointConnector.ATTR_RESPONSE_MODEL,
            LlmOpenAiEndpointConnector.ATTR_PROMPT_TOKENS,
            LlmOpenAiEndpointConnector.ATTR_COMPLETION_TOKENS,
            LlmOpenAiEndpointConnector.ATTR_TOTAL_TOKENS
        );
    }

    private List<String> lines() {
        return logs.list
            .stream()
            .map(ILoggingEvent::getFormattedMessage)
            .filter(line -> line.startsWith("llm.usage"))
            .toList();
    }
}
