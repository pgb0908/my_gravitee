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
package io.gravitee.policy.llm.promptguard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Finds the blocked words in the messages of an OpenAI chat completion request, ignoring case.
 * <p>
 * A word is found anywhere in a message, not only between word boundaries: Korean attaches particles to words
 * ("비밀번호를"), so boundaries would miss them.
 */
final class BlockedWords {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<String> words;

    private BlockedWords(List<String> words) {
        this.words = words;
    }

    static BlockedWords of(List<String> words) {
        if (words == null) {
            return new BlockedWords(List.of());
        }
        return new BlockedWords(
            words
                .stream()
                .filter(Objects::nonNull)
                .filter(word -> !word.isBlank())
                .map(word -> word.toLowerCase(Locale.ROOT))
                .toList()
        );
    }

    boolean foundIn(byte[] body) {
        if (words.isEmpty() || body.length == 0) {
            return false;
        }
        final JsonNode messages = messagesOf(body);
        if (messages == null) {
            return false;
        }
        for (JsonNode message : messages) {
            if (foundInContent(message.path("content"))) {
                return true;
            }
        }
        return false;
    }

    // A body that is not a chat request goes on to the provider, which knows best how to refuse it.
    private static JsonNode messagesOf(byte[] body) {
        try {
            final JsonNode messages = JSON.readTree(body).path("messages");
            return messages.isArray() ? messages : null;
        } catch (IOException e) {
            return null;
        }
    }

    private boolean foundInContent(JsonNode content) {
        if (content.isTextual()) {
            return foundInText(content.asText());
        }
        for (JsonNode part : content) {
            if (part.path("text").isTextual() && foundInText(part.path("text").asText())) {
                return true;
            }
        }
        return false;
    }

    private boolean foundInText(String text) {
        final String lowerCase = text.toLowerCase(Locale.ROOT);
        return words.stream().anyMatch(lowerCase::contains);
    }
}
