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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.gravitee.gateway.reactive.api.ExecutionFailure;
import io.gravitee.gateway.reactive.api.context.http.HttpPlainExecutionContext;
import io.gravitee.gateway.reactive.api.policy.http.HttpPolicy;
import io.reactivex.rxjava3.core.Completable;
import lombok.CustomLog;

/**
 * Refuses, before the provider is called, a chat completion whose messages contain a blocked word.
 * <p>
 * The refusal does not name the word, so that a client cannot probe the list, and neither the prompt nor the word is
 * logged.
 */
@CustomLog
public class LlmPromptGuardPolicy implements HttpPolicy {

    static final String PROMPT_BLOCKED_KEY = "LLM_PROMPT_BLOCKED";
    private static final String PROMPT_BLOCKED_BODY = promptBlockedBody();

    private final BlockedWords blockedWords;

    public LlmPromptGuardPolicy(LlmPromptGuardPolicyConfiguration configuration) {
        this.blockedWords = BlockedWords.of(configuration.getBlockedWords());
    }

    @Override
    public String id() {
        return "llm-prompt-guard";
    }

    @Override
    public Completable onRequest(HttpPlainExecutionContext ctx) {
        return ctx
            .request()
            .bodyOrEmpty()
            .flatMapCompletable(body -> {
                if (!blockedWords.foundIn(body.getBytes())) {
                    ctx.withLogger(log).debug("No blocked word in the prompt of {} bytes, letting it through", body.length());
                    return Completable.complete();
                }
                // The word that matched is not logged: it would put part of the prompt in the logs.
                ctx.withLogger(log).debug("The prompt of {} bytes contains a blocked word, answering 400", body.length());
                return ctx.interruptWith(
                    new ExecutionFailure(400).key(PROMPT_BLOCKED_KEY).contentType("application/json").message(PROMPT_BLOCKED_BODY)
                );
            });
    }

    private static String promptBlockedBody() {
        final ObjectMapper json = new ObjectMapper();
        final ObjectNode error = json
            .createObjectNode()
            .put("message", "The prompt contains content that is not allowed")
            .put("type", "invalid_request_error")
            .put("param", "messages")
            .put("code", "prompt_blocked");
        try {
            return json.writeValueAsString(json.createObjectNode().set("error", error));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to write the prompt blocked body", e);
        }
    }
}
