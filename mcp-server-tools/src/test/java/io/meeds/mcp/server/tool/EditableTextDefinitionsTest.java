/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2026 Meeds Association contact@meeds.io
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301, USA.
 */
package io.meeds.mcp.server.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.util.EditableTextUtils;
import io.meeds.mcp.server.util.McpToolUtils;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pins the texts the user may correct on an approval card: the text of a post
 * and of a comment, never where they go. A name that is no text of the tool's
 * input schema would never show a text to edit, with no error.
 */
class EditableTextDefinitionsTest {

  private static final Map<String, Map<String, String>> EDITABLE_TEXTS =
                                                                       Map.of("create_activity",
                                                                              Map.of("html_content",
                                                                                     EditableTextUtils.CONTENT_FORMAT),
                                                                              "create_activity_comment",
                                                                              Map.of("comment", EditableTextUtils.CONTENT_FORMAT));

  /**
   * Only the post and the comment have a text to edit.
   */
  @Test
  void onlyTheTextOfAPostAndOfACommentCanBeEdited() {
    Map<String, Map<String, String>> texts = getDefinitions().stream()
                                                             .filter(tool -> tool.getTextArguments() != null
                                                                 && !tool.getTextArguments().isEmpty())
                                                             .collect(Collectors.toMap(SimpleToolDefinition::getName,
                                                                                       SimpleToolDefinition::getTextArguments));
    assertThat(texts).isEqualTo(EDITABLE_TEXTS);
  }

  /**
   * Each text is a string of its tool's input schema, and its tool asks the
   * user first: without a card there is nothing to edit.
   */
  @Test
  void eachEditableTextIsATextOfAToolThatAsksFirst() {
    List<SimpleToolDefinition> tools = getDefinitions().stream()
                                                       .filter(tool -> EDITABLE_TEXTS.containsKey(tool.getName()))
                                                       .toList();
    assertThat(tools).hasSize(EDITABLE_TEXTS.size());
    tools.forEach(tool -> {
      assertThat(tool.isRequireApproval()).as(tool.getName()).isTrue();
      JsonNode properties = JsonMapper.shared().readTree(tool.getInputSchema()).path("properties");
      tool.getTextArguments()
          .keySet()
          .forEach(text -> assertThat(properties.path(text).path("type").asString()).as(tool.getName() + " " + text)
                                                                                    .isEqualTo("string"));
    });
  }

  /**
   * @return the tool definitions the module ships
   */
  private List<SimpleToolDefinition> getDefinitions() {
    return McpToolUtils.parseToolDefinitions(getClass().getClassLoader().getResource("ai-tool-definitions.json"));
  }

}
