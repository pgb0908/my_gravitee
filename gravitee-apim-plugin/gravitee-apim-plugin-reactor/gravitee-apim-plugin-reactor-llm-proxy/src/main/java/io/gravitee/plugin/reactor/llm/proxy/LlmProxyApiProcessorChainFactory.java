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

import io.gravitee.gateway.reactive.core.processor.Processor;
import io.gravitee.gateway.reactive.handlers.api.v4.Api;
import io.gravitee.gateway.reactive.handlers.api.v4.processor.ApiProcessorChainFactory;
import io.gravitee.gateway.report.ReporterService;
import io.gravitee.node.api.Node;
import io.gravitee.node.api.configuration.Configuration;
import java.util.List;

/** The default V4 processor chains, plus the usage line written after the response is handled. */
class LlmProxyApiProcessorChainFactory extends ApiProcessorChainFactory {

    private final LlmUsageProcessor usageProcessor = new LlmUsageProcessor();

    LlmProxyApiProcessorChainFactory(Configuration configuration, Node node, ReporterService reporterService) {
        super(configuration, node, reporterService);
    }

    @Override
    protected List<Processor> afterHandleProcessors(Api api) {
        final List<Processor> processors = super.afterHandleProcessors(api);
        processors.add(usageProcessor);
        return processors;
    }
}
