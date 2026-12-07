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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.gravitee.definition.model.v4.endpointgroup.EndpointGroup;
import java.util.List;
import org.junit.jupiter.api.Test;

class ModelRoutesTest {

    @Test
    void should_route_a_model_to_the_only_group_serving_it() {
        ModelRoutes routes = ModelRoutes.of(List.of(group("small", "{\"models\":[\"m1\"]}"), group("big", "{\"models\":[\"m2\"]}")));

        assertThat(routes.groupsFor("m2")).containsExactly("big");
    }

    @Test
    void should_route_a_model_served_by_several_groups_in_their_definition_order() {
        ModelRoutes routes = ModelRoutes.of(
            List.of(
                group("primary", "{\"models\":[\"m\"]}"),
                group("other", "{\"models\":[\"x\"]}"),
                group("backup", "{\"models\":[\"m\"]}")
            )
        );

        assertThat(routes.groupsFor("m")).containsExactly("primary", "backup");
    }

    @Test
    void should_find_no_group_for_a_model_outside_the_table() {
        ModelRoutes routes = ModelRoutes.of(List.of(group("small", "{\"models\":[\"m1\"]}")));

        assertThat(routes.groupsFor("unknown")).isEmpty();
        assertThat(routes.groupsFor(null)).isEmpty();
    }

    @Test
    void should_leave_out_groups_without_models() {
        ModelRoutes routes = ModelRoutes.of(List.of(group("keyed", "{\"apiKey\":\"k\"}"), group("small", "{\"models\":[\"m1\"]}")));

        assertThat(routes.isEmpty()).isFalse();
        assertThat(routes.groupsFor("m1")).containsExactly("small");
    }

    @Test
    void should_be_empty_when_no_group_lists_models() {
        ModelRoutes routes = ModelRoutes.of(List.of(group("keyed", "{\"apiKey\":\"k\"}"), group("bare", null)));

        assertThat(routes.isEmpty()).isTrue();
    }

    @Test
    void should_list_each_model_once_in_the_order_it_first_appears() {
        ModelRoutes routes = ModelRoutes.of(
            List.of(group("a", "{\"models\":[\"m2\",\"m1\"]}"), group("b", "{\"models\":[\"m1\",\"m3\"]}"))
        );

        assertThat(routes.models()).containsExactly("m2", "m1", "m3");
    }

    @Test
    void should_refuse_models_that_are_not_an_array() {
        List<EndpointGroup> groups = List.of(group("a", "{\"models\":\"m1\"}"));

        assertThatThrownBy(() -> ModelRoutes.of(groups))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("'a'");
    }

    @Test
    void should_refuse_models_that_are_not_strings() {
        List<EndpointGroup> groups = List.of(group("a", "{\"models\":[\"m1\",3]}"));

        assertThatThrownBy(() -> ModelRoutes.of(groups))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("'a'");
    }

    @Test
    void should_refuse_a_shared_configuration_that_is_not_json() {
        List<EndpointGroup> groups = List.of(group("a", "{models"));

        assertThatThrownBy(() -> ModelRoutes.of(groups))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("'a'");
    }

    private static EndpointGroup group(String name, String sharedConfiguration) {
        EndpointGroup group = new EndpointGroup();
        group.setName(name);
        group.setSharedConfiguration(sharedConfiguration);
        return group;
    }
}
