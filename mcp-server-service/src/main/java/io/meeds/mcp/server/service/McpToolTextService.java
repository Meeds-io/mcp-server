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
package io.meeds.mcp.server.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.meeds.mcp.server.model.CardEdit;
import io.meeds.mcp.server.model.CardEdit.Refusal;
import io.meeds.mcp.server.model.CardTexts;
import io.meeds.mcp.server.service.McpToolApprovalService.ShownCall;
import io.meeds.mcp.server.util.EditableTextUtils;
import io.meeds.mcp.server.util.McpToolUtils;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Lets a user change the texts of a call before approving it (EXO-98632). The
 * edited call is always made from the one the server holds: only the arguments
 * the tool's definition names as texts change, whatever the page sends.
 */
@Service
public class McpToolTextService {

  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  @Autowired
  private McpToolApprovalService  approvalService;

  @Autowired
  private McpServerToolService    toolService;

  /**
   * @param id       the call identifier
   * @param username the user the card is shown to
   * @return the texts to edit, or null when the card doesn't wait for this
   *         user, or when one of its texts can't be edited as plain text
   */
  public CardTexts getTexts(String id, String username) {
    ShownCall call = approvalService.getShownCall(id, username);
    if (call == null) {
      return null;
    }
    Map<String, String> formats = toolService.getTextArguments(call.toolName());
    Map<String, String> texts = readTexts(readArguments(call.toolInput()), formats);
    if (texts.isEmpty()) {
      return null;
    }
    Map<String, Integer> maxLengths = new LinkedHashMap<>();
    texts.keySet().forEach(argument -> maxLengths.put(argument, EditableTextUtils.getMaxLength(formats.get(argument))));
    // a card has a text to edit only when the call it was raised for has it
    Map<String, String> proposed = readTexts(readArguments(call.proposedInput()), formats);
    return new CardTexts(call.revision(), texts, proposed, maxLengths);
  }

  /**
   * Changes the texts of a waiting card. A text left as it was keeps the form
   * the assistant gave it.
   *
   * @param id       the call identifier
   * @param username the user the card is shown to
   * @param revision the revision the texts were edited on
   * @param texts    all the card's texts, by argument name
   * @return what became of the edit
   */
  public CardEdit editTexts(String id, String username, int revision, Map<String, String> texts) {
    ShownCall call = approvalService.getShownCall(id, username);
    if (call == null) {
      return CardEdit.refused(Refusal.NOT_WAITING, 0);
    } else if (call.revision() != revision) {
      return CardEdit.refused(Refusal.OUTDATED, call.revision());
    }
    Map<String, String> formats = toolService.getTextArguments(call.toolName());
    ObjectNode arguments = readArguments(call.toolInput());
    Map<String, String> shownTexts = readTexts(arguments, formats);
    if (shownTexts.isEmpty()) {
      return CardEdit.refused(Refusal.NOT_EDITABLE, revision);
    } else if (texts == null || !texts.keySet().equals(shownTexts.keySet()) || texts.values().stream().anyMatch(Objects::isNull)) {
      return CardEdit.refused(Refusal.WRONG_TEXTS, revision);
    }
    boolean changed = false;
    for (Map.Entry<String, String> shown : shownTexts.entrySet()) {
      String argument = shown.getKey();
      String text = texts.get(argument);
      if (text.equals(shown.getValue())) {
        continue;
      }
      String key = getKeys(arguments, argument).getFirst();
      String previous = arguments.get(key).stringValue();
      CardEdit refusal = checkText(revision, argument, formats.get(argument), previous, text);
      if (refusal != null) {
        return refusal;
      }
      arguments.put(key, EditableTextUtils.toToolText(formats.get(argument), text));
      changed = true;
    }
    return changed ? editCard(id, username, revision, arguments) : CardEdit.done(revision);
  }

  /**
   * Gives a waiting card the texts the assistant wrote, as a new revision: an
   * answer to the first card approves nothing any more.
   *
   * @param id       the call identifier
   * @param username the user the card is shown to
   * @param revision the revision the card shows
   * @return what became of the edit
   */
  public CardEdit restoreTexts(String id, String username, int revision) {
    ShownCall call = approvalService.getShownCall(id, username);
    if (call == null) {
      return CardEdit.refused(Refusal.NOT_WAITING, 0);
    } else if (call.revision() != revision) {
      return CardEdit.refused(Refusal.OUTDATED, call.revision());
    }
    ObjectNode arguments = readArguments(call.toolInput());
    ObjectNode proposed = readArguments(call.proposedInput());
    List<String> keys = readTexts(arguments, toolService.getTextArguments(call.toolName())).keySet()
                                                                                           .stream()
                                                                                           .map(name -> getKeys(arguments, name).getFirst())
                                                                                           .toList();
    if (keys.isEmpty() || proposed == null || !keys.stream().allMatch(key -> isText(proposed.get(key)))) {
      return CardEdit.refused(Refusal.NOT_EDITABLE, revision);
    }
    keys.forEach(key -> arguments.set(key, proposed.get(key)));
    return editCard(id, username, revision, arguments);
  }

  /**
   * @param revision the card's revision
   * @param argument the name of the text
   * @param format   its format
   * @param previous the text the call holds
   * @param text     the text typed by the user
   * @return why it is refused, or null when it isn't
   */
  private CardEdit checkText(int revision, String argument, String format, String previous, String text) {
    int maxLength = EditableTextUtils.getMaxLength(format);
    if (text.length() > maxLength) {
      return new CardEdit(revision, Refusal.TOO_LONG, argument, String.valueOf(maxLength));
    } else if (StringUtils.isBlank(text) && !EditableTextUtils.LINE_FORMAT.equals(format)) {
      return new CardEdit(revision, Refusal.BLANK, argument, null);
    }
    String edited = EditableTextUtils.toToolText(format, text);
    Set<String> mentions = EditableTextUtils.getNewMentions(format, previous, edited);
    if (!mentions.isEmpty()) {
      return new CardEdit(revision, Refusal.NEW_MENTION, argument, mentions.iterator().next());
    }
    Set<String> links = EditableTextUtils.getNewContentLinks(format, previous, edited);
    return links.isEmpty() ? null : new CardEdit(revision, Refusal.NEW_LINK, argument, links.iterator().next());
  }

  /**
   * @param id        the call identifier
   * @param username  the user the card is shown to
   * @param revision  the revision the card must still show
   * @param arguments the whole call with its new texts
   * @return what became of the edit
   */
  private CardEdit editCard(String id, String username, int revision, ObjectNode arguments) {
    String toolInput = MAPPER.writeValueAsString(arguments);
    if (toolInput.length() > McpToolUtils.MAX_PUBLISHED_INPUT_LENGTH) {
      return CardEdit.refused(Refusal.TOO_LONG, revision);
    }
    OptionalInt edited = approvalService.editCard(id, username, revision, toolInput);
    if (edited.isPresent()) {
      return CardEdit.done(edited.getAsInt());
    }
    // the card ended, or was edited from another page, in the meantime
    ShownCall call = approvalService.getShownCall(id, username);
    return call == null ? CardEdit.refused(Refusal.NOT_WAITING, 0) : CardEdit.refused(Refusal.OUTDATED, call.revision());
  }

  /**
   * @param toolInput the arguments of a call
   * @return the arguments, or null when they aren't a JSON object
   */
  private ObjectNode readArguments(String toolInput) {
    try {
      return StringUtils.isNotBlank(toolInput) && MAPPER.readTree(toolInput) instanceof ObjectNode arguments ? arguments : null;
    } catch (JacksonException e) {
      return null;
    }
  }

  /**
   * @param arguments the arguments of a call, may be null
   * @param formats   the format of each text the tool names
   * @return the plain text of each one the call holds, by its name, empty when
   *         one of them can't be edited
   */
  private Map<String, String> readTexts(ObjectNode arguments, Map<String, String> formats) {
    Map<String, String> texts = new LinkedHashMap<>();
    if (arguments == null) {
      return texts;
    }
    for (Map.Entry<String, String> format : formats.entrySet()) {
      List<String> keys = getKeys(arguments, format.getKey());
      if (keys.size() > 1) {
        // the tool would receive one of them only, maybe not the edited one
        return Map.of();
      }
      JsonNode value = keys.isEmpty() ? null : arguments.get(keys.getFirst());
      if (value == null || value.isNull()) {
        continue;
      }
      String text = isText(value) ? EditableTextUtils.toPlainText(format.getValue(), value.stringValue()) : null;
      if (text == null) {
        return Map.of();
      }
      texts.put(format.getKey(), text);
    }
    return texts;
  }

  /**
   * Finds a text in a call the way the tool receives it: {@code html_content}
   * and {@code htmlContent} are the same argument.
   *
   * @param arguments the arguments of a call
   * @param name      the name of a text, as the tool's definition says
   * @return each name the call gives it, usually one
   */
  private static List<String> getKeys(ObjectNode arguments, String name) {
    String boundName = McpToolUtils.toCamelCase(name);
    return arguments.propertyNames().stream().filter(key -> boundName.equals(McpToolUtils.toCamelCase(key))).toList();
  }

  /**
   * @param value an argument's value, may be null
   * @return whether it is a text
   */
  private static boolean isText(JsonNode value) {
    return value != null && value.isString();
  }

}
