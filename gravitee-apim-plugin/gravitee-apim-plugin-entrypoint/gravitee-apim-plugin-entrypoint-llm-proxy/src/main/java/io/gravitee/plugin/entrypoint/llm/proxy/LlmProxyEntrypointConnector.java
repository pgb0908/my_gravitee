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
import io.gravitee.gateway.reactive.api.ApiType;
import io.gravitee.gateway.reactive.api.ConnectorMode;
import io.gravitee.gateway.reactive.api.ExecutionFailure;
import io.gravitee.gateway.reactive.api.ListenerType;
import io.gravitee.gateway.reactive.api.connector.entrypoint.sync.HttpEntrypointSyncConnector;
import io.gravitee.gateway.reactive.api.context.http.HttpExecutionContext;
import io.reactivex.rxjava3.core.Completable;
import java.util.Set;

/**
 * Client side of an LLM_PROXY API: it holds the OpenAI contract offered to clients, so that every provider endpoint
 * gets the same one. The endpoint is selected by API type, so only LLM_PROXY endpoints such as {@code llm-openai}
 * can serve the requests this entrypoint accepts.
 */
public class LlmProxyEntrypointConnector extends HttpEntrypointSyncConnector {

    static final Set<ConnectorMode> SUPPORTED_MODES = Set.of(ConnectorMode.REQUEST_RESPONSE);
    static final ListenerType SUPPORTED_LISTENER_TYPE = ListenerType.HTTP;
    static final ApiType SUPPORTED_API = ApiType.LLM_PROXY;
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
            return Completable.complete();
        }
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

    private static String path(String pathInfo) {
        return pathInfo == null || pathInfo.isEmpty() ? "/" : pathInfo;
    }
}
