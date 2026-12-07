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
package io.gravitee.plugin.endpoint.llm.openai;

import static org.assertj.core.api.Assertions.assertThat;

import io.gravitee.gateway.api.buffer.Buffer;
import io.reactivex.rxjava3.core.Flowable;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SseUsageTapTest {

    private static final String CONTENT_EVENT = "data: {\"model\":\"m\",\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}\n\n";
    private static final String USAGE_EVENT =
        "data: {\"model\":\"m\",\"choices\":[],\"usage\":{\"prompt_tokens\":30,\"completion_tokens\":10,\"total_tokens\":40}}\n\n";
    private static final String DONE_EVENT = "data: [DONE]\n\n";

    private final List<Usage> usages = new ArrayList<>();

    @Test
    void should_read_the_usage_of_a_usage_event_received_in_one_chunk() {
        List<String> sent = tap(false, CONTENT_EVENT, USAGE_EVENT, DONE_EVENT);

        assertThat(usages).containsExactly(new Usage("m", 30, 10, 40));
        assertThat(String.join("", sent)).isEqualTo(CONTENT_EVENT + USAGE_EVENT + DONE_EVENT);
    }

    @Test
    void should_read_a_usage_event_split_across_chunks() {
        String stream = CONTENT_EVENT + USAGE_EVENT + DONE_EVENT;
        int cut = CONTENT_EVENT.length() + 25;

        List<String> sent = tap(false, stream.substring(0, cut), stream.substring(cut));

        assertThat(usages).containsExactly(new Usage("m", 30, 10, 40));
        assertThat(String.join("", sent)).isEqualTo(stream);
    }

    @Test
    void should_send_each_event_as_soon_as_it_is_complete() {
        List<String> sent = tap(false, CONTENT_EVENT + "data: {\"choi", "ces\":[]}\n\n" + DONE_EVENT);

        assertThat(sent).containsExactly(CONTENT_EVENT, "data: {\"choices\":[]}\n\n", DONE_EVENT);
    }

    @Test
    void should_hide_the_usage_event_the_gateway_asked_for() {
        List<String> sent = tap(true, CONTENT_EVENT, USAGE_EVENT, DONE_EVENT);

        assertThat(usages).containsExactly(new Usage("m", 30, 10, 40));
        assertThat(String.join("", sent)).isEqualTo(CONTENT_EVENT + DONE_EVENT);
    }

    @Test
    void should_keep_an_event_with_choices_even_when_it_carries_the_usage() {
        String lastContentWithUsage =
            "data: {\"model\":\"m\",\"choices\":[{\"delta\":{}}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}\n\n";

        List<String> sent = tap(true, lastContentWithUsage, DONE_EVENT);

        assertThat(usages).containsExactly(new Usage("m", 1, 1, 2));
        assertThat(String.join("", sent)).isEqualTo(lastContentWithUsage + DONE_EVENT);
    }

    @Test
    void should_read_events_separated_by_crlf() {
        String usageEvent = USAGE_EVENT.replace("\n", "\r\n");
        String doneEvent = DONE_EVENT.replace("\n", "\r\n");

        List<String> sent = tap(true, usageEvent, doneEvent);

        assertThat(usages).containsExactly(new Usage("m", 30, 10, 40));
        assertThat(String.join("", sent)).isEqualTo(doneEvent);
    }

    @Test
    void should_find_no_usage_in_a_stream_without_usage_event() {
        List<String> sent = tap(true, CONTENT_EVENT, DONE_EVENT);

        assertThat(usages).isEmpty();
        assertThat(String.join("", sent)).isEqualTo(CONTENT_EVENT + DONE_EVENT);
    }

    @Test
    void should_send_an_unterminated_last_event_when_the_stream_ends() {
        List<String> sent = tap(false, CONTENT_EVENT, "data: [DONE]");

        assertThat(String.join("", sent)).isEqualTo(CONTENT_EVENT + "data: [DONE]");
    }

    private List<String> tap(boolean hideGatewayUsageEvent, String... chunks) {
        return Flowable.fromArray(chunks)
            .map(Buffer::buffer)
            .compose(new SseUsageTap(hideGatewayUsageEvent, usages::add))
            .map(Buffer::toString)
            .toList()
            .blockingGet();
    }
}
