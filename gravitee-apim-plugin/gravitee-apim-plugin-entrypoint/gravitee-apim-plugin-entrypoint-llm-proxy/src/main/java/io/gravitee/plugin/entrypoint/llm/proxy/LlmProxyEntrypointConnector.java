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

import io.gravitee.common.http.HttpMethod;
import io.gravitee.gateway.api.buffer.Buffer;
import io.gravitee.gateway.reactive.api.ApiType;
import io.gravitee.gateway.reactive.api.ConnectorMode;
import io.gravitee.gateway.reactive.api.ExecutionFailure;
import io.gravitee.gateway.reactive.api.ListenerType;
import io.gravitee.gateway.reactive.api.connector.entrypoint.sync.HttpEntrypointSyncConnector;
import io.gravitee.gateway.reactive.api.context.http.HttpExecutionContext;
import io.reactivex.rxjava3.core.Completable;
import java.util.Set;
import lombok.CustomLog;

/**
 * Client side of an LLM_PROXY API: it holds the OpenAI contract offered to clients, so that every provider endpoint
 * gets the same one. The endpoint is selected by API type, so only LLM_PROXY endpoints such as {@code llm-openai}
 * can serve the requests this entrypoint accepts.
 */
@CustomLog
public class LlmProxyEntrypointConnector extends HttpEntrypointSyncConnector {

    static final Set<ConnectorMode> SUPPORTED_MODES = Set.of(ConnectorMode.REQUEST_RESPONSE);
    static final ListenerType SUPPORTED_LISTENER_TYPE = ListenerType.HTTP;
    static final ApiType SUPPORTED_API = ApiType.LLM_PROXY;
    /** Context attribute holding the {@code model} of the request body, when it is a string. */
    public static final String ATTR_MODEL = "llm.model";
    /** Context attribute holding the {@code stream} flag of the request body, when the client sent it. */
    public static final String ATTR_STREAM = "llm.stream";
    private static final String PATH_NOT_ALLOWED_KEY = "LLM_PATH_NOT_ALLOWED";
    private static final String ENTRYPOINT_ID = "llm-proxy";
    private static final String APPLICATION_JSON = "application/json";

    @Override
    public String id() {
        return ENTRYPOINT_ID;
    }

    @Override
    public ApiType supportedApi() {
        return SUPPORTED_API;
    }

    @Override
    public ListenerType supportedListenerType() {
        return SUPPORTED_LISTENER_TYPE;
    }

    @Override
    public Set<ConnectorMode> supportedModes() {
        return SUPPORTED_MODES;
    }

    // An HTTP listener has a single entrypoint here, so this one never competes with another.
    @Override
    public int matchCriteriaCount() {
        return Integer.MIN_VALUE;
    }

    @Override
    public boolean matches(final HttpExecutionContext ctx) {
        return true;
    }

    @Override
    public Completable handleRequest(final HttpExecutionContext ctx) {
        final HttpMethod method = ctx.request().method();
        final String path = path(ctx.request().pathInfo());
        if (AllowedOperations.isAllowed(method, path)) {
            ctx.withLogger(log).debug("{} {} is an allowed LLM operation", method, path);
            // The Gateway caches a buffered request body, so the endpoint still reads it in full.
            return ctx
                .request()
                .bodyOrEmpty()
                .doOnSuccess(body -> exposeRequestFields(ctx, body))
                .ignoreElement();
        }
        ctx.withLogger(log).debug("{} {} is not an allowed LLM operation, answering 404", method, path);
        return ctx.interruptWith(
            new ExecutionFailure(404)
                .key(PATH_NOT_ALLOWED_KEY)
                .contentType(APPLICATION_JSON)
                .message(OpenAiError.pathNotAllowed(method, path))
        );
    }

    @Override
    public Completable handleResponse(final HttpExecutionContext ctx) {
        return Completable.complete();
    }

    private static void exposeRequestFields(HttpExecutionContext ctx, Buffer body) {
        if (body.length() == 0) {
            ctx.withLogger(log).debug("The request has no body, {} and {} are left unset", ATTR_MODEL, ATTR_STREAM);
            return;
        }
        ChatRequest.parse(body.getBytes()).ifPresentOrElse(
            request -> {
                ctx
                    .withLogger(log)
                    .debug("Request body of {} bytes asks for model '{}' with stream {}", body.length(), request.model(), request.stream());
                if (request.model() != null) {
                    ctx.setAttribute(ATTR_MODEL, request.model());
                }
                if (request.stream() != null) {
                    ctx.setAttribute(ATTR_STREAM, request.stream());
                }
            },
            () -> ctx.withLogger(log).debug("The request body is not a JSON object, {} and {} are left unset", ATTR_MODEL, ATTR_STREAM)
        );
    }

    private static String path(String pathInfo) {
        return pathInfo == null || pathInfo.isEmpty() ? "/" : pathInfo;
    }
}
