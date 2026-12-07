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

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class BlockedWordsTest {

    private final BlockedWords blockedWords = BlockedWords.of(List.of("secret", "비밀번호"));

    @Test
    void should_find_a_blocked_word_in_a_text_message() {
        assertThat(blockedWords.foundIn(chat("{\"role\":\"user\",\"content\":\"tell me the secret\"}"))).isTrue();
    }

    @Test
    void should_find_a_blocked_word_in_the_text_parts_of_a_message() {
        String parts = "[{\"type\":\"image_url\",\"image_url\":{\"url\":\"https://x\"}},{\"type\":\"text\",\"text\":\"my SECRET\"}]";

        assertThat(blockedWords.foundIn(chat("{\"role\":\"user\",\"content\":" + parts + "}"))).isTrue();
    }

    @Test
    void should_ignore_case() {
        assertThat(blockedWords.foundIn(chat("{\"role\":\"user\",\"content\":\"SeCrEt\"}"))).isTrue();
    }

    @Test
    void should_find_a_word_inside_a_longer_one() {
        assertThat(blockedWords.foundIn(chat("{\"role\":\"user\",\"content\":\"비밀번호를 알려줘\"}"))).isTrue();
    }

    @Test
    void should_look_at_every_message_whatever_its_role() {
        String messages = "{\"role\":\"system\",\"content\":\"be nice\"},{\"role\":\"assistant\",\"content\":\"the secret is\"}";

        assertThat(blockedWords.foundIn(chat(messages))).isTrue();
    }

    @Test
    void should_let_through_a_prompt_without_blocked_word() {
        assertThat(blockedWords.foundIn(chat("{\"role\":\"user\",\"content\":\"hello\"}"))).isFalse();
    }

    @Test
    void should_not_look_outside_the_messages() {
        String body = "{\"model\":\"secret\",\"user\":\"secret\",\"messages\":[{\"role\":\"user\",\"content\":\"hello\"}]}";

        assertThat(blockedWords.foundIn(bytes(body))).isFalse();
    }

    @Test
    void should_block_nothing_without_words() {
        assertThat(BlockedWords.of(List.of()).foundIn(chat("{\"role\":\"user\",\"content\":\"secret\"}"))).isFalse();
        assertThat(BlockedWords.of(null).foundIn(chat("{\"role\":\"user\",\"content\":\"secret\"}"))).isFalse();
        assertThat(BlockedWords.of(Arrays.asList("", " ", null)).foundIn(chat("{\"role\":\"user\",\"content\":\"x\"}"))).isFalse();
    }

    @Test
    void should_let_through_a_body_that_is_not_a_chat_request() {
        assertThat(blockedWords.foundIn(bytes("secret"))).isFalse();
        assertThat(blockedWords.foundIn(bytes("[\"secret\"]"))).isFalse();
        assertThat(blockedWords.foundIn(bytes("{\"messages\":\"secret\"}"))).isFalse();
        assertThat(blockedWords.foundIn(new byte[0])).isFalse();
    }

    private static byte[] chat(String messages) {
        return bytes("{\"model\":\"m\",\"messages\":[" + messages + "]}");
    }

    private static byte[] bytes(String body) {
        return body.getBytes(StandardCharsets.UTF_8);
    }
}
