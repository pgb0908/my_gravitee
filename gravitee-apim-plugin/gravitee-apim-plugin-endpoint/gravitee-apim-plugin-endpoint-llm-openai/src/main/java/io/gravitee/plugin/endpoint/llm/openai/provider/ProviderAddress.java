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

import java.net.URI;
import java.net.URISyntaxException;

/**
 * Where the provider listens, parsed once from the configured base URL.
 */
public record ProviderAddress(String host, int port, boolean ssl, String basePath) {
    public static ProviderAddress parse(String baseUrl) {
        final URI uri;
        try {
            uri = new URI(baseUrl.strip());
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("baseUrl is not a valid URL", e);
        }
        final String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw new IllegalArgumentException("baseUrl must use the http or https scheme");
        }
        if (uri.getHost() == null) {
            throw new IllegalArgumentException("baseUrl must contain a host");
        }
        final boolean ssl = "https".equalsIgnoreCase(scheme);
        final int port = uri.getPort() != -1 ? uri.getPort() : ssl ? 443 : 80;
        return new ProviderAddress(uri.getHost(), port, ssl, withoutTrailingSlash(uri.getRawPath()));
    }

    /**
     * @param pathAndQuery the client path below the API context path, with its query string, starting with "/"
     */
    public String uri(String pathAndQuery) {
        return basePath + pathAndQuery;
    }

    private static String withoutTrailingSlash(String path) {
        if (path == null || path.isEmpty()) {
            return "";
        }
        return path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }
}
