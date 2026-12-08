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
    /** Context attribute holding the model the provider answered with. */
    public static final String ATTR_RESPONSE_MODEL = "llm.response.model";
    /** Context attributes holding the token counts of the provider answer, as {@code Long}. */
    public static final String ATTR_PROMPT_TOKENS = "llm.usage.prompt_tokens";
    public static final String ATTR_COMPLETION_TOKENS = "llm.usage.completion_tokens";
    public static final String ATTR_TOTAL_TOKENS = "llm.usage.total_tokens";
    static final String PROVIDER_UNREACHABLE_KEY = "LLM_PROVIDER_UNREACHABLE";
    private static final String ENDPOINT_ID = "llm-openai";
    private static final String CONTENT_TYPE = "Content-Type";
    private static final String EVENT_STREAM = "text/event-stream";
    private static final String AUTHORIZATION = "Authorization";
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
        log.debug(
            "llm-openai endpoint created for {} (provider key configured: {})",
            configuration.getBaseUrl(),
            sharedConfiguration != null && sharedConfiguration.getApiKey() != null && !sharedConfiguration.getApiKey().isBlank()
        );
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
        return ctx
            .request()
            .bodyOrEmpty()
            .flatMapCompletable(body -> {
                final ProviderRequestBody requestBody = ProviderRequestBody.prepare(body.getBytes());
                ctx
                    .withLogger(log)
                    .debug(
                        "Calling the LLM provider: {} {}{} with a body of {} bytes (usage requested by the gateway: {})",
                        ctx.request().method(),
                        configuration.getBaseUrl(),
                        path(ctx.request()),
                        requestBody.body().length,
                        requestBody.usageAddedByGateway()
                    );
                final long start = System.currentTimeMillis();
                return providerClient
                    .send(ctx.getComponent(Vertx.class), providerCall(ctx.request(), requestBody.body(), sharedConfiguration.getApiKey()))
                    .doOnSuccess(answer ->
                        ctx
                            .withLogger(log)
                            .debug(
                                "The LLM provider answered {} ({}) in {} ms",
                                answer.status(),
                                answer.contentType(),
                                System.currentTimeMillis() - start
                            )
                    )
                    .flatMapCompletable(answer -> relay(ctx, answer, requestBody.usageAddedByGateway()));
            })
            .onErrorResumeNext(error -> {
                ctx.withLogger(log).warn("Unable to reach the LLM provider at {}", configuration.getBaseUrl(), error);
                return ctx.interruptWith(
                    new ExecutionFailure(502).key(PROVIDER_UNREACHABLE_KEY).message("The LLM provider could not be reached").cause(error)
                );
            });
    }

    // An event stream is passed on event by event, so the client sees the first tokens as soon as they are generated.
    // Any other answer is read whole first, so that its usage is on the context before the response flows run.
    private Completable relay(HttpExecutionContext ctx, ProviderAnswer answer, boolean usageAddedByGateway) {
        final HttpResponse response = ctx.response();
        response.status(answer.status());
        if (answer.contentType() != null) {
            response.headers().set(CONTENT_TYPE, answer.contentType());
        }
        final Flowable<Buffer> body = answer.body().map(Buffer::buffer);
        if (isEventStream(answer.contentType())) {
            ctx.withLogger(log).debug("Relaying the provider answer as an event stream");
            // The response head is already sent when the stream breaks: failing the chunks cuts the client connection,
            // so that a truncated answer is not taken for a complete one.
            response.chunks(
                body
                    .compose(new SseUsageTap(usageAddedByGateway, usage -> exposeUsage(ctx, usage)))
                    .doOnError(error ->
                        ctx.withLogger(log).warn("The event stream of the LLM provider at {} broke off", configuration.getBaseUrl(), error)
                    )
                    .doOnComplete(() -> ctx.withLogger(log).debug("The event stream of the LLM provider ended"))
            );
            return Completable.complete();
        }
        return body
            .reduce(Buffer.buffer(), Buffer::appendBuffer)
            .doOnSuccess(whole -> {
                ctx.withLogger(log).debug("Relaying the whole provider answer of {} bytes", whole.length());
                Usage.from(answer.contentType(), whole.getBytes()).ifPresent(usage -> exposeUsage(ctx, usage));
                // chunks() rather than body(): body() is ignored on a response the gateway treats as streaming.
                response.chunks(Flowable.just(whole));
            })
            .ignoreElement();
    }

    private static boolean isEventStream(String contentType) {
        return contentType != null && contentType.startsWith(EVENT_STREAM);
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
    private static ProviderCall providerCall(HttpRequest request, byte[] body, String apiKey) {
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
        return new ProviderCall(HttpMethod.valueOf(request.method().name()), pathAndQuery(request), headers, body);
    }

    private static String path(HttpRequest request) {
        return request.pathInfo() == null || request.pathInfo().isEmpty() ? "/" : request.pathInfo();
    }

    private static String pathAndQuery(HttpRequest request) {
        final String uri = request.uri();
        final int queryStart = uri.indexOf('?');
        return queryStart < 0 ? path(request) : path(request) + uri.substring(queryStart);
    }

    // The llm-proxy reactor writes the usage line once the response is sent, so every request is logged, failed ones included.
    private static void exposeUsage(HttpExecutionContext ctx, Usage usage) {
        ctx
            .withLogger(log)
            .debug(
                "Provider usage: model '{}', {} prompt + {} completion = {} total tokens",
                usage.model(),
                usage.promptTokens(),
                usage.completionTokens(),
                usage.totalTokens()
            );
        ctx.setAttribute(ATTR_RESPONSE_MODEL, usage.model());
        ctx.setAttribute(ATTR_PROMPT_TOKENS, usage.promptTokens());
        ctx.setAttribute(ATTR_COMPLETION_TOKENS, usage.completionTokens());
        ctx.setAttribute(ATTR_TOTAL_TOKENS, usage.totalTokens());
    }
}
