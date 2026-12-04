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

import io.gravitee.gateway.api.buffer.Buffer;
import io.gravitee.gateway.reactive.api.ApiType;
import io.gravitee.gateway.reactive.api.ConnectorMode;
import io.gravitee.gateway.reactive.api.ExecutionFailure;
import io.gravitee.gateway.reactive.api.connector.endpoint.sync.HttpEndpointSyncConnector;
import io.gravitee.gateway.reactive.api.context.ContextAttributes;
import io.gravitee.gateway.reactive.api.context.http.HttpExecutionContext;
import io.gravitee.gateway.reactive.api.context.http.HttpRequest;
import io.gravitee.gateway.reactive.api.context.http.HttpResponse;
import io.gravitee.plugin.endpoint.llm.openai.configuration.LlmOpenAiEndpointConnectorConfiguration;
import io.gravitee.plugin.endpoint.llm.openai.configuration.LlmOpenAiEndpointConnectorSharedConfiguration;
import io.gravitee.plugin.endpoint.llm.openai.provider.ProviderAddress;
import io.gravitee.plugin.endpoint.llm.openai.provider.ProviderAnswer;
import io.gravitee.plugin.endpoint.llm.openai.provider.ProviderCall;
import io.gravitee.plugin.endpoint.llm.openai.provider.ProviderClient;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Flowable;
import io.vertx.core.http.HttpMethod;
import io.vertx.rxjava3.core.Vertx;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.CustomLog;

@CustomLog
public class LlmOpenAiEndpointConnector extends HttpEndpointSyncConnector {

    // The Gateway picks the endpoint whose API type equals the entrypoint's: only llm-proxy entrypoints reach the provider.
    static final ApiType SUPPORTED_API = ApiType.LLM_PROXY;
    static final Set<ConnectorMode> SUPPORTED_MODES = Set.of(ConnectorMode.REQUEST_RESPONSE);
    static final String PROVIDER_UNREACHABLE_KEY = "LLM_PROVIDER_UNREACHABLE";
    static final String PATH_NOT_ALLOWED_KEY = "LLM_PATH_NOT_ALLOWED";
    private static final String ENDPOINT_ID = "llm-openai";
    private static final String CONTENT_TYPE = "Content-Type";
    private static final String AUTHORIZATION = "Authorization";
    private static final String APPLICATION_JSON = "application/json";
    private static final List<String> FORWARDED_REQUEST_HEADERS = List.of(CONTENT_TYPE, "Accept");

    final LlmOpenAiEndpointConnectorConfiguration configuration;
    final LlmOpenAiEndpointConnectorSharedConfiguration sharedConfiguration;
    private final ProviderClient providerClient;

    public LlmOpenAiEndpointConnector(
        LlmOpenAiEndpointConnectorConfiguration configuration,
        LlmOpenAiEndpointConnectorSharedConfiguration sharedConfiguration
    ) {
        if (configuration.getBaseUrl() == null || configuration.getBaseUrl().isBlank()) {
            throw new IllegalArgumentException("baseUrl cannot be null or empty");
        }
        this.configuration = configuration;
        this.sharedConfiguration = sharedConfiguration;
        this.providerClient = new ProviderClient(ProviderAddress.parse(configuration.getBaseUrl()));
    }

    @Override
    public String id() {
        return ENDPOINT_ID;
    }

    @Override
    public ApiType supportedApi() {
        return SUPPORTED_API;
    }

    @Override
    public Set<ConnectorMode> supportedModes() {
        return SUPPORTED_MODES;
    }

    @Override
    public Completable connect(HttpExecutionContext ctx) {
        // Checked before the relay chain: its error handler turns every failure into a 502, an interruption included.
        final HttpMethod method = HttpMethod.valueOf(ctx.request().method().name());
        final String path = path(ctx.request());
        if (!AllowedOperations.isAllowed(method, path)) {
            return ctx.interruptWith(
                new ExecutionFailure(404)
                    .key(PATH_NOT_ALLOWED_KEY)
                    .contentType(APPLICATION_JSON)
                    .message(OpenAiError.pathNotAllowed(method, path))
            );
        }
        return ctx
            .request()
            .bodyOrEmpty()
            .flatMap(body ->
                providerClient.send(ctx.getComponent(Vertx.class), providerCall(ctx.request(), body, sharedConfiguration.getApiKey()))
            )
            .doOnSuccess(answer -> {
                writeResponse(ctx.response(), answer);
                logUsage(ctx, answer);
            })
            .ignoreElement()
            .onErrorResumeNext(error -> {
                ctx.withLogger(log).warn("Unable to reach the LLM provider at {}", configuration.getBaseUrl(), error);
                return ctx.interruptWith(
                    new ExecutionFailure(502).key(PROVIDER_UNREACHABLE_KEY).message("The LLM provider could not be reached").cause(error)
                );
            });
    }

    @Override
    protected void doStop() {
        providerClient
            .close()
            .subscribe(
                () -> {},
                error -> log.warn("Unable to close the HTTP client of the llm-openai endpoint for {}", configuration.getBaseUrl(), error)
            );
    }

    // The client's own Authorization is never forwarded (it is not in FORWARDED_REQUEST_HEADERS): the provider only
    // ever sees the configured key, so clients cannot use or probe the provider with credentials of their own.
    private static ProviderCall providerCall(HttpRequest request, Buffer body, String apiKey) {
        final Map<String, String> headers = new LinkedHashMap<>();
        FORWARDED_REQUEST_HEADERS.forEach(name -> {
            final String value = request.headers().get(name);
            if (value != null) {
                headers.put(name, value);
            }
        });
        if (apiKey != null && !apiKey.isBlank()) {
            headers.put(AUTHORIZATION, "Bearer " + apiKey);
        }
        return new ProviderCall(HttpMethod.valueOf(request.method().name()), pathAndQuery(request), headers, body.getBytes());
    }

    private static String path(HttpRequest request) {
        return request.pathInfo() == null || request.pathInfo().isEmpty() ? "/" : request.pathInfo();
    }

    private static String pathAndQuery(HttpRequest request) {
        final String uri = request.uri();
        final int queryStart = uri.indexOf('?');
        return queryStart < 0 ? path(request) : path(request) + uri.substring(queryStart);
    }

    private static void logUsage(HttpExecutionContext ctx, ProviderAnswer answer) {
        Usage.from(answer.contentType(), answer.body()).ifPresent(usage ->
            ctx
                .withLogger(log)
                .info(
                    "llm.usage api={} model={} prompt_tokens={} completion_tokens={} total_tokens={}",
                    ctx.<String>getAttribute(ContextAttributes.ATTR_API),
                    usage.model(),
                    usage.promptTokens(),
                    usage.completionTokens(),
                    usage.totalTokens()
                )
        );
    }

    private static void writeResponse(HttpResponse response, ProviderAnswer answer) {
        response.status(answer.status());
        if (answer.contentType() != null) {
            response.headers().set(CONTENT_TYPE, answer.contentType());
        }
        // body() is ignored on a response the gateway treats as streaming (an event stream without Content-Length),
        // chunks() is honoured either way.
        response.chunks(Flowable.just(Buffer.buffer(answer.body())));
    }
}
