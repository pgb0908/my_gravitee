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

import static io.gravitee.gateway.reactive.api.context.InternalContextAttributes.ATTR_INTERNAL_EXECUTION_FAILURE;
import static io.gravitee.gateway.reactive.core.v4.invoker.HttpEndpointInvoker.ATTR_INTERNAL_FAILOVER_ENDPOINT_NAME;

import io.gravitee.common.http.HttpMethod;
import io.gravitee.gateway.api.buffer.Buffer;
import io.gravitee.gateway.api.http.HttpHeaderNames;
import io.gravitee.gateway.reactive.api.ExecutionFailure;
import io.gravitee.gateway.reactive.api.context.http.HttpExecutionContext;
import io.gravitee.gateway.reactive.api.context.http.HttpRequest;
import io.gravitee.gateway.reactive.api.context.http.HttpResponse;
import io.gravitee.gateway.reactive.api.invoker.HttpInvoker;
import io.gravitee.gateway.reactive.core.context.interruption.InterruptionFailureException;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Single;
import java.util.List;
import lombok.CustomLog;

/**
 * Sends a chat completion to the endpoint groups serving its model, one after the other: a group that fails in a way
 * another provider may not (unreachable, 5xx, 429) hands over to the next one. A group that answered with any other
 * status, a streamed answer included, is final, so the client never gets parts of two answers.
 * <p>
 * The model list is answered from the routing table, without calling a provider.
 */
@CustomLog
class ModelRoutingInvoker implements HttpInvoker {

    static final String MODEL_NOT_FOUND_KEY = "LLM_MODEL_NOT_FOUND";
    static final String MODEL_MISSING_KEY = "LLM_MODEL_MISSING";
    private static final String MODELS_PATH = "/v1/models";
    private static final String APPLICATION_JSON = "application/json";
    private static final int TOO_MANY_REQUESTS = 429;

    private final HttpInvoker endpointInvoker;
    private final ModelRoutes routes;

    ModelRoutingInvoker(HttpInvoker endpointInvoker, ModelRoutes routes) {
        this.endpointInvoker = endpointInvoker;
        this.routes = routes;
    }

    @Override
    public String getId() {
        return "llm-model-routing-invoker";
    }

    @Override
    public Completable invoke(HttpExecutionContext ctx) {
        return Completable.defer(() -> {
            if (isModelList(ctx.request())) {
                ctx.withLogger(log).debug("Answering the model list from the routing table: {}", routes.models());
                return answerModelList(ctx.response());
            }
            if (!(ctx.getAttribute(LlmUsageProcessor.ATTR_REQUESTED_MODEL) instanceof String model)) {
                ctx.withLogger(log).debug("The request names no model, answering 400");
                return ctx.interruptWith(openAiFailure(400, MODEL_MISSING_KEY, OpenAiBodies.modelMissing()));
            }
            final List<String> groups = routes.groupsFor(model);
            if (groups.isEmpty()) {
                ctx.withLogger(log).debug("No provider group serves model '{}', answering 404", model);
                return ctx.interruptWith(openAiFailure(404, MODEL_NOT_FOUND_KEY, OpenAiBodies.modelNotFound(model)));
            }
            ctx.withLogger(log).debug("Model '{}' is served by provider groups {}", model, groups);
            return invoke(ctx, groups, 0);
        });
    }

    private Completable invoke(HttpExecutionContext ctx, List<String> groups, int index) {
        final String group = groups.get(index);
        final boolean last = index == groups.size() - 1;
        return Completable.defer(() -> {
            ctx.withLogger(log).debug("Calling provider group '{}' (attempt {} of {})", group, index + 1, groups.size());
            ctx.setInternalAttribute(ATTR_INTERNAL_FAILOVER_ENDPOINT_NAME, group);
            return endpointInvoker.invoke(ctx);
        })
            .andThen(
                Single.fromCallable(() -> {
                    final int status = ctx.response().status();
                    ctx.withLogger(log).debug("Provider group '{}' answered {}", group, status);
                    return !last && isHandOverStatus(status);
                })
            )
            .onErrorResumeNext(error -> {
                ctx.withLogger(log).debug("Provider group '{}' failed: {}", group, describe(error));
                return !last && isHandOverFailure(error) ? Single.just(true) : Single.error(error);
            })
            .flatMapCompletable(handOver -> {
                if (!handOver) {
                    return Completable.complete();
                }
                ctx.withLogger(log).warn("The LLM provider group '{}' failed, handing over to '{}'", group, groups.get(index + 1));
                return discardFailedAnswer(ctx).andThen(invoke(ctx, groups, index + 1));
            });
    }

    // The failed answer is read to its end so that its provider connection is released, and its headers are dropped
    // so that they do not end up on the next provider's answer.
    private static Completable discardFailedAnswer(HttpExecutionContext ctx) {
        return ctx
            .response()
            .chunks()
            .ignoreElements()
            .onErrorComplete()
            .doOnComplete(() -> {
                ctx.removeInternalAttribute(ATTR_INTERNAL_EXECUTION_FAILURE);
                ctx.response().headers().clear();
                ctx.response().chunks(Flowable.empty());
            });
    }

    private static boolean isHandOverStatus(int status) {
        return status >= 500 || status == TOO_MANY_REQUESTS;
    }

    // The llm-openai endpoint interrupts with a 5xx when the provider cannot be reached.
    private static boolean isHandOverFailure(Throwable error) {
        return error instanceof InterruptionFailureException interruption && interruption.getExecutionFailure().statusCode() >= 500;
    }

    private static String describe(Throwable error) {
        if (error instanceof InterruptionFailureException interruption) {
            final ExecutionFailure failure = interruption.getExecutionFailure();
            return "interrupted with status " + failure.statusCode() + " and key " + failure.key();
        }
        return error.toString();
    }

    private static boolean isModelList(HttpRequest request) {
        return request.method() == HttpMethod.GET && MODELS_PATH.equals(request.pathInfo());
    }

    private Completable answerModelList(HttpResponse response) {
        return Completable.fromRunnable(() -> {
            response.status(200);
            response.headers().set(HttpHeaderNames.CONTENT_TYPE, APPLICATION_JSON);
            response.chunks(Flowable.just(Buffer.buffer(OpenAiBodies.modelList(routes.models()))));
        });
    }

    private static ExecutionFailure openAiFailure(int status, String key, String body) {
        return new ExecutionFailure(status).key(key).contentType(APPLICATION_JSON).message(body);
    }
}
