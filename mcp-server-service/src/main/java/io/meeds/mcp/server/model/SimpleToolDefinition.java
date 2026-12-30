/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2020 - 2025 Meeds Association contact@meeds.io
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
package io.meeds.mcp.server.model;

import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.springframework.ai.tool.definition.ToolDefinition;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import lombok.AccessLevel;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/**
 * One MCP tool definition, as shipped in an {@code ai-tool-definitions.json}
 * file and as persisted with the administrator's edits. A key this model does
 * not know does not fail the parsing: it is collected in
 * {@link #unknownPropertyNames()}, so the reader decides what the entry is
 * worth. A misspelled {@code require_approval} or {@code annotations} key
 * would otherwise leave the field at its permissive default.
 */
@Data
@NoArgsConstructor
public class SimpleToolDefinition implements ToolDefinition {

  @JsonProperty("name")
  private String          name;

  @JsonProperty("title")
  private String          title;

  @JsonProperty("description")
  private String          description;

  @JsonProperty("input_schema")
  @JsonDeserialize(using = JsonObjectToStringDeserializer.class)
  private String          inputSchema;

  @JsonProperty("require_approval")
  private boolean         requireApproval;

  @JsonProperty("disabled")
  private boolean         disabled;

  @JsonProperty("annotations")
  @JsonInclude(Include.NON_EMPTY)
  private ToolAnnotations annotations;

  /**
   * The Font Awesome icon name of the tool ({@code fa-clipboard}), declared by
   * the add-on that ships it. Owned by the add-on: always read from its file,
   * never from the persisted copy.
   */
  @JsonProperty("icon")
  @JsonInclude(Include.NON_EMPTY)
  private String          icon;

  /**
   * The keys of the entry that this model does not know, with their values.
   * Never serialized, so the persisted copy never carries them.
   */
  @JsonIgnore
  @Getter(AccessLevel.NONE)
  @Setter(AccessLevel.NONE)
  @EqualsAndHashCode.Exclude
  @ToString.Exclude
  private Map<String, Object> unknownProperties;

  /**
   * How the tool may be called while a call is limited to one space, null
   * when it can't be. Owned by the add-on, like the icon: always read from its
   * file, never from the persisted copy.
   */
  @JsonProperty("space_scope")
  @JsonInclude(Include.NON_EMPTY)
  private SpaceScopeDeclaration spaceScope;

  /**
   * Whether a call from an outside AI app, which carries no chat conversation
   * and so can't show an approval card, waits for its user's approval on the
   * platform (see
   * {@link io.meeds.mcp.server.plugin.McpToolApprovalStore}). A tool that
   * declares it stays approval-gated: an administrator can't switch its
   * approval off. Every call an outside AI app makes to it with its own
   * token waits for that approval, whatever write scope that token holds,
   * and no standing approval covers it; a read-only token is refused. A call
   * made with the platform's own client follows the usual approval rules;
   * the calls of an agent an outside AI app asks are covered by the AI
   * add-on, which refuses such a tool there. A tool that declares an
   * {@code items_argument} too is refused to an outside AI app, before its
   * user is asked: that approval can't tell which items are accepted.
   * The server marks the
   * approved call for the tool in its tool context, under
   * {@link io.meeds.mcp.server.util.McpServerUtils#TOOL_CONTEXT_PLATFORM_APPROVAL_KEY}.
   * Owned by the add-on, like the icon: always read from its file, never from
   * the persisted copy.
   */
  @JsonProperty("approval_outside_chat")
  @JsonInclude(Include.NON_DEFAULT)
  private boolean               approvalOutsideChat;

  /**
   * Whether every call of the tool shows its card, whatever an administrator
   * or a user allowed: a caller that can't show one is refused. Owned by the
   * add-on, like the icon: always read from its file, never from the persisted
   * copy, so no administrator switches it off.
   */
  @JsonProperty("always_ask")
  @JsonInclude(Include.NON_DEFAULT)
  private boolean         alwaysAsk;

  /**
   * The list argument whose items the user accepts one by one on the card
   * (EXO-98465), null when a call is approved as a whole. The tool then writes
   * only what {@code McpToolUtils.getCurrentAcceptedItems()} says. With
   * {@code approval_outside_chat}, it is refused to an outside AI app. Owned by the
   * add-on, like the icon: always read from its file, never from the persisted
   * copy.
   */
  @JsonProperty("items_argument")
  @JsonInclude(Include.NON_EMPTY)
  private String          itemsArgument;

  /**
   * The arguments whose text the user may change on the card before approving
   * (EXO-98632), each with its format: {@code line}, {@code plain} or
   * {@code html}. Null or empty when the card is approved as it is. Owned by
   * the add-on, like the icon: always read from its file, never from the
   * persisted copy.
   */
  @JsonProperty("text_arguments")
  @JsonInclude(Include.NON_EMPTY)
  private Map<String, String> textArguments;

  /**
   * Builds a definition with no icon.
   *
   * @param name            the tool name
   * @param title           the readable title
   * @param description     the description given to the model
   * @param inputSchema     the JSON schema of the arguments
   * @param requireApproval whether a call asks the user first
   * @param disabled        whether the tool is switched off
   * @param annotations     the MCP hints, or null
   */
  public SimpleToolDefinition(String name,
                              String title,
                              String description,
                              String inputSchema,
                              boolean requireApproval,
                              boolean disabled,
                              ToolAnnotations annotations) {
    this.name = name;
    this.title = title;
    this.description = description;
    this.inputSchema = inputSchema;
    this.requireApproval = requireApproval;
    this.disabled = disabled;
    this.annotations = annotations;
  }

  /**
   * Copies a definition, its icon, its space scope, its "always ask" mark, its
   * items and text arguments and its unknown keys included.
   *
   * @param simpleToolDefinition the definition to copy
   */
  public SimpleToolDefinition(SimpleToolDefinition simpleToolDefinition) {
    this(simpleToolDefinition.name,
         simpleToolDefinition.title,
         simpleToolDefinition.description,
         simpleToolDefinition.inputSchema,
         simpleToolDefinition.requireApproval,
         simpleToolDefinition.disabled,
         simpleToolDefinition.annotations);
    this.icon = simpleToolDefinition.icon;
    this.unknownProperties = simpleToolDefinition.unknownProperties == null ? null :
                                                                             new LinkedHashMap<>(simpleToolDefinition.unknownProperties);
    this.spaceScope = simpleToolDefinition.spaceScope;
    this.approvalOutsideChat = simpleToolDefinition.approvalOutsideChat;
    this.alwaysAsk = simpleToolDefinition.alwaysAsk;
    this.itemsArgument = simpleToolDefinition.itemsArgument;
    this.textArguments = simpleToolDefinition.textArguments == null ? null : new LinkedHashMap<>(simpleToolDefinition.textArguments);
  }

  @Override
  public String name() {
    return name;
  }

  @Override
  public String description() {
    return description;
  }

  public String title() {
    return title;
  }

  @Override
  public String inputSchema() {
    return inputSchema;
  }

  /**
   * Collects a key of the JSON entry that no field of this model maps.
   *
   * @param key   the unknown key
   * @param value its value
   */
  @JsonAnySetter
  public void addUnknownProperty(String key, Object value) {
    if (unknownProperties == null) {
      unknownProperties = new LinkedHashMap<>();
    }
    unknownProperties.put(key, value);
  }

  /**
   * @return the keys of the JSON entry that this model does not know, in their
   *         order in the entry, empty when there are none
   */
  public Set<String> unknownPropertyNames() {
    return unknownProperties == null ? Collections.emptySet() : Collections.unmodifiableSet(unknownProperties.keySet());
  }

  public static class JsonObjectToStringDeserializer extends JsonDeserializer<String> {
    @Override
    public String deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
      ObjectMapper mapper = (ObjectMapper) p.getCodec();
      return mapper.readTree(p).toString();
    }
  }

}
