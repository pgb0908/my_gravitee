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
package io.gravitee.plugin.endpoint.llm.openai.provider;

import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Single;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpClientOptions;
import io.vertx.core.http.RequestOptions;
import io.vertx.rxjava3.core.Vertx;
import io.vertx.rxjava3.core.http.HttpClient;
import io.vertx.rxjava3.core.http.HttpClientRequest;
import io.vertx.rxjava3.core.http.HttpClientResponse;
import lombok.CustomLog;

/**
 * Sends calls to one provider over a single pooled HTTP client.
 * <p>
 * Answers are returned as soon as their head is received; their body is read as it is subscribed to.
 */
@CustomLog
public class ProviderClient {

    private final ProviderAddress address;
    private HttpClient httpClient;

    public ProviderClient(ProviderAddress address) {
        this.address = address;
    }

    public Single<ProviderAnswer> send(Vertx vertx, ProviderCall call) {
        return Single.defer(() -> httpClient(vertx).rxRequest(requestOptions(call)))
            .flatMap(request -> send(request, call.body()))
            .map(response -> new ProviderAnswer(response.statusCode(), response.getHeader("Content-Type"), body(response)));
    }

    public synchronized Completable close() {
        final HttpClient client = httpClient;
        httpClient = null;
        return client == null ? Completable.complete() : client.close();
    }

    // The client is created lazily because Vert.x is only reachable from a request's execution context.
    private synchronized HttpClient httpClient(Vertx vertx) {
        if (httpClient == null) {
            log.debug("Creating the HTTP client for the LLM provider at {}:{} (TLS: {})", address.host(), address.port(), address.ssl());
            httpClient = vertx.createHttpClient(new HttpClientOptions());
        }
        return httpClient;
    }

    private RequestOptions requestOptions(ProviderCall call) {
        final RequestOptions options = new RequestOptions()
            .setMethod(call.method())
            .setHost(address.host())
            .setPort(address.port())
            .setSsl(address.ssl())
            .setURI(address.uri(call.pathAndQuery()));
        call.headers().forEach(options::putHeader);
        return options;
    }

    // Taken as soon as the head is received, so that no chunk is missed. A client gone away resets the provider request
    // rather than letting the provider generate, and charge, an answer nobody reads.
    private static Flowable<byte[]> body(HttpClientResponse response) {
        return response
            .toFlowable()
            .map(Buffer::getBytes)
            .doOnCancel(() -> {
                log.debug("The answer is no longer read, resetting the request to the LLM provider");
                response.request().reset();
            });
    }

    private static Single<HttpClientResponse> send(HttpClientRequest request, byte[] body) {
        return body.length == 0 ? request.rxSend() : request.rxSend(Buffer.buffer(body));
    }
}
