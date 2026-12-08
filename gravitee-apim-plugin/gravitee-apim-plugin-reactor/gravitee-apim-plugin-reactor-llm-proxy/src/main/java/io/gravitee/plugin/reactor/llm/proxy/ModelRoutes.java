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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.gravitee.definition.model.v4.endpointgroup.EndpointGroup;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Which endpoint groups serve which model, read from the {@code models} list of each group's shared configuration.
 * A model served by several groups is tried in the order the groups are defined in the API.
 */
final class ModelRoutes {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String MODELS = "models";

    private final Map<String, List<String>> groupsByModel;

    private ModelRoutes(Map<String, List<String>> groupsByModel) {
        this.groupsByModel = groupsByModel;
    }

    /**
     * @throws IllegalArgumentException when a group's {@code models} is not a list of strings
     */
    static ModelRoutes of(List<EndpointGroup> groups) {
        final Map<String, List<String>> groupsByModel = new LinkedHashMap<>();
        for (EndpointGroup group : groups) {
            for (String model : models(group)) {
                final List<String> serving = groupsByModel.computeIfAbsent(model, any -> new ArrayList<>());
                if (!serving.contains(group.getName())) {
                    serving.add(group.getName());
                }
            }
        }
        return new ModelRoutes(groupsByModel);
    }

    boolean isEmpty() {
        return groupsByModel.isEmpty();
    }

    List<String> groupsFor(String model) {
        return model == null ? List.of() : groupsByModel.getOrDefault(model, List.of());
    }

    List<String> models() {
        return List.copyOf(groupsByModel.keySet());
    }

    @Override
    public String toString() {
        return groupsByModel.toString();
    }

    private static List<String> models(EndpointGroup group) {
        if (group.getSharedConfiguration() == null) {
            return List.of();
        }
        final JsonNode models = sharedConfiguration(group).get(MODELS);
        if (models == null || models.isNull()) {
            return List.of();
        }
        if (!models.isArray()) {
            throw invalid(group, "'models' must be a list of model names");
        }
        final List<String> names = new ArrayList<>();
        for (JsonNode model : models) {
            if (!model.isTextual()) {
                throw invalid(group, "'models' must only contain model names");
            }
            names.add(model.asText());
        }
        return names;
    }

    // The parse error is not kept as the cause: its message quotes the configuration, which holds the provider key.
    private static JsonNode sharedConfiguration(EndpointGroup group) {
        try {
            return JSON.readTree(group.getSharedConfiguration());
        } catch (JsonProcessingException e) {
            throw invalid(group, "its shared configuration is not valid JSON");
        }
    }

    private static IllegalArgumentException invalid(EndpointGroup group, String reason) {
        return new IllegalArgumentException("Endpoint group '" + group.getName() + "' cannot be routed to: " + reason);
    }
}
