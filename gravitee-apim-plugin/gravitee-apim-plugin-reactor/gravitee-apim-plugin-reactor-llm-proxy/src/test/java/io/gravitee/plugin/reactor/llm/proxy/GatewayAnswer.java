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

import io.reactivex.rxjava3.core.Single;
import io.vertx.core.http.HttpMethod;
import io.vertx.rxjava3.core.http.HttpClient;
import io.vertx.rxjava3.core.http.HttpClientRequest;
import io.vertx.rxjava3.core.http.HttpClientResponse;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

record GatewayAnswer(int status, String contentType, String body) {
    static GatewayAnswer send(HttpClient httpClient, HttpMethod method, String path, String body) {
        return exchange(httpClient, method, path, request -> {
            if (body == null) {
                return request.rxSend();
            }
            return request.putHeader("Content-Type", "application/json").rxSend(body);
        });
    }

    // Status, header and body are collected in one chain: reading the body later could miss it once the response ended.
    static GatewayAnswer exchange(
        HttpClient httpClient,
        HttpMethod method,
        String path,
        Function<HttpClientRequest, Single<HttpClientResponse>> sender
    ) {
        return httpClient
            .rxRequest(method, path)
            .flatMap(sender::apply)
            .flatMap(response ->
                response.body().map(body -> new GatewayAnswer(response.statusCode(), response.getHeader("Content-Type"), body.toString()))
            )
            .timeout(30, TimeUnit.SECONDS)
            .blockingGet();
    }
}
