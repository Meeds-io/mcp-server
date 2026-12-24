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
package io.meeds.mcp.server.model;

import static io.meeds.mcp.server.util.McpToolUtils.normalizeTurnId;

import org.apache.commons.lang3.StringUtils;

/**
 * The answer a tool call is made for, as the user can stop it (EXO-98324):
 * known by its user and its chat turn, or by its user and its conversation
 * when it has no turn, as the run of an asked agent, which has a conversation
 * of its own. The conversation is left out of an answer known by its turn, so
 * that two answers of one conversation are never taken for each other.
 *
 * @param username       the user the answer is for
 * @param turnId         the chat turn, or null
 * @param conversationId the conversation, null when the turn is known
 */
public record StoppedAnswer(String username, String turnId, String conversationId) {

  /**
   * @param username       the user the answer is for
   * @param conversationId the conversation of the answer
   * @param turnId         the chat turn of the answer, null or blank for none
   * @return the answer, or null when nothing identifies it: a turn id too long
   *         to be one is never taken for no turn, which would name the whole
   *         conversation
   */
  public static StoppedAnswer of(String username, String conversationId, String turnId) {
    String boundedTurnId = normalizeTurnId(turnId);
    boolean invalidTurnId = boundedTurnId == null && StringUtils.isNotBlank(turnId);
    if (StringUtils.isBlank(username) || invalidTurnId || (boundedTurnId == null && StringUtils.isBlank(conversationId))) {
      return null;
    }
    return new StoppedAnswer(username, boundedTurnId, boundedTurnId == null ? conversationId : null);
  }

}
