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
package io.meeds.mcp.server.constant;

public enum UserToolRequestType {

  APPROVAL_REQUEST, APPROVAL_ANSWER, APPROVAL_TIMEOUT, TOOL_EXECUTION_START, TOOL_EXECUTION_FINISHED, TOOL_EXECUTION_ERROR, TOOL_EXECUTION_DENIED,

  /**
   * An approval-gated call ran without a card because a standing approval
   * covered it; the event names the grant and its owner type.
   */
  TOOL_EXECUTION_GRANTED,

  /**
   * A call limited to one space was refused by its space scope: the tool (a
   * write outside an approved proposal, or a tool that may reach outside that
   * space) or the call's arguments aren't available to such a call. Nobody
   * refused it.
   */
  TOOL_EXECUTION_OUT_OF_SCOPE,

  /**
   * The user kept the approval card for later: the call was not run and not
   * declined; the chat may store it so that it is decided later.
   */
  APPROVAL_KEPT,

  /**
   * The answer the call was made for was stopped, by the user or by the
   * server: the call was not run, nobody declined it, and it isn't kept.
   */
  APPROVAL_STOPPED,

  /**
   * What the call replaces changed after the caller read it: the call was not
   * run, approved or allowed as it was, and nobody declined it.
   */
  TOOL_EXECUTION_OUTDATED,

  /**
   * Sent only to the page that answered a card its server node doesn't wait on
   * (any more), so that the page stops sending its answer. It says nothing of
   * how the card ended, nor whether another node still waits on it.
   */
  APPROVAL_NOT_WAITING;

}
