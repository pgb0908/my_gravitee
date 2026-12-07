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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.gravitee.gateway.api.buffer.Buffer;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.FlowableTransformer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import org.reactivestreams.Publisher;

/**
 * Relays a server-sent event stream one event at a time, and reads the token usage of the event that reports it.
 * <p>
 * Events are cut at blank lines, so an event split across chunks is read once whole; the bytes sent are the bytes
 * received, less the usage event when the gateway asked for it on the client's behalf.
 */
final class SseUsageTap implements FlowableTransformer<Buffer, Buffer> {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DATA_FIELD = "data:";
    private static final String END_OF_STREAM = "[DONE]";

    private final boolean hideGatewayUsageEvent;
    private final Consumer<Usage> onUsage;

    SseUsageTap(boolean hideGatewayUsageEvent, Consumer<Usage> onUsage) {
        this.hideGatewayUsageEvent = hideGatewayUsageEvent;
        this.onUsage = onUsage;
    }

    @Override
    public Publisher<Buffer> apply(Flowable<Buffer> chunks) {
        return Flowable.defer(() -> {
            final EventSplitter splitter = new EventSplitter();
            return chunks
                .concatMapIterable(chunk -> splitter.completeEvents(chunk.getBytes()))
                .concatWith(Flowable.defer(() -> Flowable.fromIterable(splitter.rest())))
                .filter(this::relay)
                .map(Buffer::buffer);
        });
    }

    private boolean relay(byte[] event) {
        final JsonNode data = data(event);
        if (data == null) {
            return true;
        }
        final boolean reportsUsage = Usage.from(data)
            .map(usage -> {
                onUsage.accept(usage);
                return true;
            })
            .orElse(false);
        final JsonNode choices = data.path("choices");
        final boolean usageOnly = reportsUsage && choices.isArray() && choices.isEmpty();
        return !(hideGatewayUsageEvent && usageOnly);
    }

    // The JSON of the event's data lines, or null for the end marker, a comment, or data that is not JSON.
    private static JsonNode data(byte[] event) {
        final StringBuilder data = new StringBuilder();
        for (String line : new String(event, StandardCharsets.UTF_8).split("\\r?\\n")) {
            if (line.startsWith(DATA_FIELD)) {
                final String value = line.substring(DATA_FIELD.length());
                data.append(value.startsWith(" ") ? value.substring(1) : value);
            }
        }
        if (data.isEmpty() || END_OF_STREAM.contentEquals(data)) {
            return null;
        }
        try {
            return JSON.readTree(data.toString());
        } catch (IOException e) {
            return null;
        }
    }

    /** Cuts bytes into events ending with a blank line, keeping an unfinished event for the next chunk. */
    private static final class EventSplitter {

        private byte[] pending = new byte[0];

        List<byte[]> completeEvents(byte[] chunk) {
            final byte[] bytes = Arrays.copyOf(pending, pending.length + chunk.length);
            System.arraycopy(chunk, 0, bytes, pending.length, chunk.length);
            final List<byte[]> events = new ArrayList<>();
            int start = 0;
            for (int i = 0; i < bytes.length; i++) {
                final int end = eventEnd(bytes, i);
                if (end > 0) {
                    events.add(Arrays.copyOfRange(bytes, start, end));
                    start = end;
                    i = end - 1;
                }
            }
            pending = Arrays.copyOfRange(bytes, start, bytes.length);
            return events;
        }

        // What is left when the stream ends: a last event without its blank line.
        List<byte[]> rest() {
            return pending.length == 0 ? List.of() : List.of(pending);
        }

        // The index right after a blank line starting at the line break at i, or -1.
        private static int eventEnd(byte[] bytes, int i) {
            if (bytes[i] != '\n' || i + 1 >= bytes.length) {
                return -1;
            }
            if (bytes[i + 1] == '\n') {
                return i + 2;
            }
            if (bytes[i + 1] == '\r' && i + 2 < bytes.length && bytes[i + 2] == '\n') {
                return i + 3;
            }
            return -1;
        }
    }
}
