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
package io.meeds.mcp.server.plugin;

import java.util.List;
import java.util.Map;

import org.springframework.security.core.Authentication;

import io.meeds.mcp.server.model.McpToolCallItem;

/**
 * Checks a call of one add-on's tools before the server asks the user to
 * approve it, so that a call the tool would refuse anyway never shows an
 * approval card. It runs for every call of a tool it supports once the call
 * passed the scope, space scope and "always ask" checks, before the standing
 * approvals and the card.
 * <p>
 * A precheck only refuses: it never lets a call skip its card or a grant, and
 * it never replaces the tool's own checks, which still run when the call is
 * approved. It refuses by throwing an {@link IllegalArgumentException} whose
 * message the model reads, as a refusal of the tool itself would; any other
 * exception refuses the call too, with a generic message. A precheck that
 * fails to tell whether it supports a tool is not applied to it.
 * <p>
 * The arguments arrive exactly as the tool method receives them (camel-case
 * keys, values as parsed from the call input); a key may map to {@code null},
 * which reads as an omitted argument.
 * <p>
 * A precheck throws only refusals it wrote for the model: any other failure,
 * a storage or engine {@link IllegalArgumentException} included, is mapped to
 * a fixed text of its own, or let out as another exception, which refuses the
 * call with the generic message. The server passes an
 * {@link IllegalArgumentException}'s message to the model as it is.
 * <p>
 * A contributor is a dedicated Spring {@code @Service} with an explicit,
 * unique bean name, non-final (the Kernel/Spring bridge exports it to the MCP
 * server as a proxy of its class). It is never the tool plugin class itself:
 * every public method of an {@code McpToolPlugin} is a tool candidate.
 */
public interface McpToolCallPrecheck {

  /**
   * @param toolName the MCP tool name
   * @return true when this precheck checks the calls of that tool
   */
  boolean supports(String toolName);

  /**
   * Checks a call before its approval, reading and changing nothing the call
   * would change.
   *
   * @param toolName  the MCP tool name
   * @param arguments the call arguments as the tool receives them, never null
   * @param username  the user the call runs as
   * @throws IllegalArgumentException with the message the model reads, when
   *           the call is refused
   */
  void check(String toolName, Map<String, Object> arguments, String username);

  /**
   * Checks a call before its approval, knowing who makes it: the server
   * calls this method, whose default ignores the caller and calls
   * {@link #check(String, Map, String)}. A precheck that refuses some callers
   * (a token without a scope, an outside AI app) overrides it.
   *
   * @param toolName       the MCP tool name
   * @param arguments      the call arguments as the tool receives them, never
   *                         null
   * @param username       the user the call runs as
   * @param authentication the caller's authentication, as the server checked
   *                         it before the call, may be null
   * @throws IllegalArgumentException with the message the model reads, when
   *           the call is refused
   */
  default void check(String toolName, Map<String, Object> arguments, String username, Authentication authentication) {
    check(toolName, arguments, username);
  }

  /**
   * Tells whether {@link #check(String, Map, String)} refuses a call its user
   * has no right to make (EXO-98516). Such a check also applies to the call of
   * an unattended run, before it is kept for a person to decide: a request
   * nobody may approve is then never shown. It replaces no check of the tool,
   * which still reads the rights when the call runs.
   *
   * @param toolName the MCP tool name
   * @return true when this precheck checks the rights on that tool's calls;
   *         false by default
   */
  default boolean checksRights(String toolName) {
    return false;
  }

  /**
   * Describes the items of a call the user accepts one by one, for its card:
   * what each one replaces, what it writes, and whether it can still be made.
   * It is no check: whether the reader may have the call run isn't told.
   *
   * @param toolName  the MCP tool name
   * @param arguments the call arguments as the tool receives them, never null
   * @param reader    the user who reads the card, whose right to see applies
   * @return the items in the order of the call, one per item of its list; null
   *         when the tool has none, or when the reader may not see them
   */
  default List<McpToolCallItem> getItems(String toolName, Map<String, Object> arguments, String reader) {
    return null; // NOSONAR no items isn't an empty list of them
  }

  /**
   * Names what a call acts on, for its card, when the client that draws it
   * can't read it itself (EXO-98516): a name, a text, a person. It is no check:
   * whether the reader may have the call run isn't told.
   *
   * @param toolName  the MCP tool name
   * @param arguments the call arguments as the tool receives them, never null
   * @param reader    the user who reads the card, whose right to see applies
   * @return the facts, by a name the tool's add-on documents, as it stores
   *         them: a text people wrote may hold HTML, which is sanitized before
   *         it is shown; a user is given by their username; null when the tool
   *         has none, or when the reader may not see what the call acts on
   */
  default Map<String, String> getFacts(String toolName, Map<String, Object> arguments, String reader) {
    return null; // NOSONAR no facts isn't an empty set of them
  }

  /**
   * Checks, right before an approved or allowed call runs, that what it
   * replaces is still what the internal client read before making it. Called
   * only for a call that came with a state; nothing is checked by default.
   *
   * @param toolName      the MCP tool name
   * @param arguments     the call arguments as the tool receives them, never
   *                        null
   * @param username      the user the call runs as
   * @param expectedState the state the internal client sent with the call, as
   *                        this precheck's add-on wrote it, never blank
   * @throws IllegalArgumentException with the message the model reads, when
   *           the target changed since
   */
  default void checkTargetUnchanged(String toolName, Map<String, Object> arguments, String username, String expectedState) {
    // most tools replace nothing their caller read
  }

}
