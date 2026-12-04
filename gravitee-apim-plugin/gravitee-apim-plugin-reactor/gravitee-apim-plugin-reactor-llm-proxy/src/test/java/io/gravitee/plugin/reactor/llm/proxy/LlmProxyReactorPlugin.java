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

import io.gravitee.apim.plugin.reactor.ReactorPlugin;
import io.gravitee.plugin.core.api.PluginManifest;
import java.net.URL;
import java.nio.file.Path;

/** Registers the reactor in a test Gateway the way the plugin zip does: {@code type=reactor}, {@code class=LlmProxyApiReactorFactory}. */
final class LlmProxyReactorPlugin implements ReactorPlugin<LlmProxyApiReactorFactory> {

    static final LlmProxyReactorPlugin INSTANCE = new LlmProxyReactorPlugin();

    private LlmProxyReactorPlugin() {}

    @Override
    public Class<LlmProxyApiReactorFactory> reactorFactory() {
        return LlmProxyApiReactorFactory.class;
    }

    @Override
    public String id() {
        return "llm-proxy";
    }

    @Override
    public String clazz() {
        return LlmProxyApiReactorFactory.class.getName();
    }

    @Override
    public Path path() {
        return null;
    }

    @Override
    public PluginManifest manifest() {
        return null;
    }

    @Override
    public URL[] dependencies() {
        return new URL[0];
    }

    @Override
    public boolean deployed() {
        return true;
    }
}
