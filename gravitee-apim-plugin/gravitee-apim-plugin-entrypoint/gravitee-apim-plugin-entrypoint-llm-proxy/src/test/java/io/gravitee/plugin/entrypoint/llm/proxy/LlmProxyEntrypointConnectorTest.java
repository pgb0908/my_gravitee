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
package io.gravitee.plugin.entrypoint.llm.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.gravitee.common.http.HttpMethod;
import io.gravitee.gateway.api.buffer.Buffer;
import io.gravitee.gateway.reactive.api.ApiType;
import io.gravitee.gateway.reactive.api.ConnectorMode;
import io.gravitee.gateway.reactive.api.ExecutionFailure;
import io.gravitee.gateway.reactive.api.ListenerType;
import io.gravitee.gateway.reactive.api.context.http.HttpExecutionContext;
import io.gravitee.gateway.reactive.api.context.http.HttpRequest;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Single;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.Logger;

@ExtendWith(MockitoExtension.class)
class LlmProxyEntrypointConnectorTest {

    @Mock
    private HttpExecutionContext ctx;

    @Mock
    private HttpRequest request;

    private final LlmProxyEntrypointConnector cut = new LlmProxyEntrypointConnector();

    @BeforeEach
    void setUp() {
        lenient().when(ctx.withLogger(any())).thenReturn(mock(Logger.class));
    }

    @Test
    void should_be_identified_as_llm_proxy() {
        assertThat(cut.id()).isEqualTo("llm-proxy");
    }

    @Test
    void should_support_llm_proxy_apis_on_http_listeners_in_request_response_mode() {
        assertThat(cut.supportedApi()).isEqualTo(ApiType.LLM_PROXY);
        assertThat(cut.supportedListenerType()).isEqualTo(ListenerType.HTTP);
        assertThat(cut.supportedModes()).containsExactly(ConnectorMode.REQUEST_RESPONSE);
    }

    @Test
    void should_match_every_request_of_its_listener() {
        assertThat(cut.matches(ctx)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({ "POST, /v1/chat/completions", "GET, /v1/models" })
    void should_let_the_allowed_openai_operations_through(String method, String path) {
        givenRequest(HttpMethod.valueOf(method), path);
        givenBody("");

        cut.handleRequest(ctx).test().assertComplete();

        verify(ctx, never()).interruptWith(any());
    }

    @ParameterizedTest
    @CsvSource({ "POST, /v1/files", "GET, /v1/chat/completions" })
    void should_refuse_any_other_operation_with_an_openai_error_before_the_endpoint(String method, String path)
        throws JsonProcessingException {
        givenRequest(HttpMethod.valueOf(method), path);
        when(ctx.interruptWith(any())).thenReturn(Completable.error(new IllegalStateException("interrupted")));

        cut.handleRequest(ctx).test().assertError(IllegalStateException.class);

        ExecutionFailure failure = interruption();
        assertThat(failure.statusCode()).isEqualTo(404);
        assertThat(failure.key()).isEqualTo("LLM_PATH_NOT_ALLOWED");
        assertThat(failure.contentType()).isEqualTo("application/json");
        JsonNode error = new ObjectMapper().readTree(failure.message()).get("error");
        assertThat(error.get("message").asText()).isEqualTo("Path not allowed: " + method + " " + path);
        assertThat(error.get("code").asText()).isEqualTo("path_not_allowed");
    }

    @Test
    void should_refuse_a_request_without_a_path_as_the_root_path() throws JsonProcessingException {
        givenRequest(HttpMethod.GET, null);
        when(ctx.interruptWith(any())).thenReturn(Completable.complete());

        cut.handleRequest(ctx).test().assertComplete();

        JsonNode error = new ObjectMapper().readTree(interruption().message()).get("error");
        assertThat(error.get("message").asText()).isEqualTo("Path not allowed: GET /");
    }

    @Test
    void should_expose_the_model_and_the_stream_flag_of_the_request_body_as_attributes() {
        givenRequest(HttpMethod.POST, "/v1/chat/completions");
        givenBody("{\"model\":\"gpt-4o\",\"stream\":true,\"messages\":[]}");

        cut.handleRequest(ctx).test().assertComplete();

        verify(ctx).setAttribute(LlmProxyEntrypointConnector.ATTR_MODEL, "gpt-4o");
        verify(ctx).setAttribute(LlmProxyEntrypointConnector.ATTR_STREAM, true);
    }

    @Test
    void should_let_a_body_that_is_not_json_through_without_attributes() {
        givenRequest(HttpMethod.POST, "/v1/chat/completions");
        givenBody("not json");
        when(ctx.withLogger(any())).thenAnswer(invocation -> invocation.getArgument(0));

        cut.handleRequest(ctx).test().assertComplete();

        verify(ctx, never()).setAttribute(anyString(), any());
        verify(ctx, never()).interruptWith(any());
    }

    @Test
    void should_pass_the_response_through_unchanged() {
        cut.handleResponse(ctx).test().assertComplete();
    }

    private void givenRequest(HttpMethod method, String pathInfo) {
        when(ctx.request()).thenReturn(request);
        when(request.method()).thenReturn(method);
        when(request.pathInfo()).thenReturn(pathInfo);
    }

    private void givenBody(String body) {
        when(request.bodyOrEmpty()).thenReturn(Single.just(Buffer.buffer(body)));
    }

    private ExecutionFailure interruption() {
        ArgumentCaptor<ExecutionFailure> failure = ArgumentCaptor.forClass(ExecutionFailure.class);
        verify(ctx).interruptWith(failure.capture());
        return failure.getValue();
    }
}
