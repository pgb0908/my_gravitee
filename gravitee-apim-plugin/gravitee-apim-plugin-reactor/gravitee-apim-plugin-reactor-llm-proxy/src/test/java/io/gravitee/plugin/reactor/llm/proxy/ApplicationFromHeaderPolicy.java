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

import io.gravitee.gateway.reactive.api.context.ContextAttributes;
import io.gravitee.gateway.reactive.api.context.http.HttpPlainExecutionContext;
import io.gravitee.gateway.reactive.api.policy.http.HttpPolicy;
import io.reactivex.rxjava3.core.Completable;

/** Test policy standing in for an API Key plan: the request names its application, so tests get distinct consumers. */
public class ApplicationFromHeaderPolicy implements HttpPolicy {

    static final String APPLICATION_HEADER = "X-Test-Application";

    @Override
    public String id() {
        return "application-from-header";
    }

    @Override
    public Completable onRequest(HttpPlainExecutionContext ctx) {
        return Completable.fromRunnable(() -> {
            String application = ctx.request().headers().get(APPLICATION_HEADER);
            if (application != null) {
                ctx.setAttribute(ContextAttributes.ATTR_APPLICATION, application);
            }
        });
    }
}
