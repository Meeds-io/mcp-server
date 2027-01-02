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

import java.util.List;
import java.util.Map;

import org.apache.commons.collections4.MapUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import io.meeds.mcp.server.model.McpToolCallItem;
import io.meeds.mcp.server.model.McpToolPrecheckRefusedException;
import io.meeds.mcp.server.model.UserToolOutdatedException;
import io.meeds.mcp.server.plugin.McpToolCallPrecheck;
import io.meeds.mcp.server.util.McpToolUtils;

import lombok.extern.slf4j.Slf4j;

/**
 * Runs the add-ons' prechecks of a tool call before the server asks the user
 * to approve it (see {@link McpToolCallPrecheck}): a call one of them refuses
 * shows no card and doesn't run, and the model reads why.
 */
@Service
@Slf4j
public class McpToolPrecheckService {

  /**
   * The start of the answer of a call whose target changed after it was read
   * (EXO-98327). It stays as it is: ai tells the ends of a call by it.
   */
  public static final String            OUTDATED_RESULT = "Tool execution outdated. ";

  private static final String           NOT_CHECKED   =
                                                    "Not executed: '%s' could not be checked before asking the user to approve it. Don't call it again in this turn: tell the user it could not be prepared.";

  private static final String           NOT_COMPARED  =
                                                    "Not executed: whether what '%s' replaces changed since it was read could not be checked. Don't call it again in this turn: tell the user nothing was changed.";

  private static final String           BAD_ARGUMENTS =
                                                    "Not executed: '%s' needs its arguments as a JSON object. Call it again that way.";

  private static final String           HIDDEN_VALUE  =
                                                    "Not executed: '%s' was called with the mark that hides a password, not with a password. Ask the user which password to use, then call it again with it.";

  private final ObjectProvider<McpToolCallPrecheck> prechecks;

  /**
   * @param prechecks the contributed prechecks, none being a valid state
   */
  public McpToolPrecheckService(ObjectProvider<McpToolCallPrecheck> prechecks) {
    this.prechecks = prechecks;
  }

  /**
   * Runs every precheck supporting the tool on a call, in order; the first
   * refusal ends the check. Whatever the tool, a call whose password is the
   * mark that hides one ({@link McpToolUtils#HIDDEN_PASSWORD}), as the
   * conversation the model reads holds it, is refused first.
   *
   * @param toolName  the MCP tool name
   * @param arguments the call arguments as the tool receives them, null when
   *                    the call input isn't a JSON object
   * @param username  the user the call runs as
   * @param authentication the caller's authentication, may be null
   * @throws McpToolPrecheckRefusedException when the call gives no real
   *           password, or a precheck refuses it,
   *           fails, or can't read its arguments
   */
  public void check(String toolName, Map<String, Object> arguments, String username, Authentication authentication) {
    if (MapUtils.emptyIfNull(arguments)
                .entrySet()
                .stream()
                .anyMatch(argument -> McpToolUtils.isPassword(argument.getKey())
                                      && McpToolUtils.HIDDEN_PASSWORD.equals(argument.getValue()))) {
      throw new McpToolPrecheckRefusedException(HIDDEN_VALUE.formatted(toolName));
    }
    List<McpToolCallPrecheck> supporting = getPrechecks(toolName);
    if (supporting.isEmpty()) {
      return;
    }
    if (arguments == null) {
      throw new McpToolPrecheckRefusedException(BAD_ARGUMENTS.formatted(toolName));
    }
    for (McpToolCallPrecheck precheck : supporting) {
      try {
        precheck.check(toolName, arguments, username, authentication);
      } catch (IllegalArgumentException e) {
        throw new McpToolPrecheckRefusedException(StringUtils.isBlank(e.getMessage()) ? NOT_CHECKED.formatted(toolName) :
                                                                                     e.getMessage());
      } catch (RuntimeException e) {
        log.warn("Precheck '{}' failed on a call of tool '{}', the call is refused", precheck, toolName, e);
        throw new McpToolPrecheckRefusedException(NOT_CHECKED.formatted(toolName));
      }
    }
  }

  /**
   * @param toolName the MCP tool name
   * @return whether a precheck reads the rights of the user on the calls of
   *         that tool (EXO-98516); one that can't tell counts as one that does,
   *         so that the call is checked
   */
  public boolean checksRights(String toolName) {
    return getPrechecks(toolName).stream().anyMatch(precheck -> {
      try {
        return precheck.checksRights(toolName);
      } catch (RuntimeException e) {
        log.warn("Precheck '{}' couldn't tell whether it checks the rights on tool '{}'", precheck, toolName, e);
        return true;
      }
    });
  }

  /**
   * Reads the items of a call the user accepts one by one, for its card. One
   * that fails leaves the card without them: it then offers nothing to accept.
   *
   * @param toolName  the MCP tool name
   * @param arguments the call arguments as the tool receives them, null when
   *                    the call input isn't a JSON object
   * @param reader    the user who reads the card
   * @return the items, null when no precheck tells them
   */
  public List<McpToolCallItem> getItems(String toolName, Map<String, Object> arguments, String reader) {
    if (arguments == null) {
      return null; // NOSONAR no items isn't an empty list of them
    }
    for (McpToolCallPrecheck precheck : getPrechecks(toolName)) {
      try {
        List<McpToolCallItem> items = precheck.getItems(toolName, arguments, reader);
        if (items != null) {
          return items;
        }
      } catch (RuntimeException e) {
        log.warn("Precheck '{}' couldn't tell the items of a call of tool '{}'", precheck, toolName, e);
      }
    }
    return null; // NOSONAR as above
  }

  /**
   * Reads the names of what a call acts on, for its card (EXO-98516). A precheck
   * that fails tells none.
   *
   * @param toolName  the MCP tool name
   * @param arguments the call arguments as the tool receives them, null when
   *                    the call input isn't a JSON object
   * @param reader    the user who reads the card
   * @return the facts, null when no precheck tells them
   */
  public Map<String, String> getFacts(String toolName, Map<String, Object> arguments, String reader) {
    if (arguments == null) {
      return null; // NOSONAR no facts isn't an empty set of them
    }
    for (McpToolCallPrecheck precheck : getPrechecks(toolName)) {
      try {
        Map<String, String> facts = precheck.getFacts(toolName, arguments, reader);
        if (facts != null) {
          return facts;
        }
      } catch (RuntimeException e) {
        log.warn("Precheck '{}' couldn't name what a call of tool '{}' acts on", precheck, toolName, e);
      }
    }
    return null; // NOSONAR as above
  }

  /**
   * Checks, right before a call runs, that its target is still what its caller
   * read (EXO-98327); a call that came with no state is let through.
   *
   * @param toolName      the MCP tool name
   * @param arguments     the call arguments as the tool receives them, null
   *                        when the call input isn't a JSON object
   * @param username      the user the call runs as
   * @param expectedState the state the internal client sent, null for none
   * @throws UserToolOutdatedException when a precheck finds the target changed
   * @throws McpToolPrecheckRefusedException when a precheck fails, or can't
   *           read its arguments
   */
  public void checkTargetUnchanged(String toolName, Map<String, Object> arguments, String username, String expectedState) {
    List<McpToolCallPrecheck> supporting = StringUtils.isBlank(expectedState) ? List.of() : getPrechecks(toolName);
    if (supporting.isEmpty()) {
      return;
    }
    if (arguments == null) {
      throw new McpToolPrecheckRefusedException(BAD_ARGUMENTS.formatted(toolName));
    }
    for (McpToolCallPrecheck precheck : supporting) {
      try {
        precheck.checkTargetUnchanged(toolName, arguments, username, expectedState);
      } catch (IllegalArgumentException e) {
        throw new UserToolOutdatedException(OUTDATED_RESULT + StringUtils.defaultString(e.getMessage()));
      } catch (RuntimeException e) {
        log.warn("Precheck '{}' couldn't tell whether the target of a call of tool '{}' changed, the call is refused",
                 precheck,
                 toolName,
                 e);
        throw new McpToolPrecheckRefusedException(NOT_COMPARED.formatted(toolName));
      }
    }
  }

  /**
   * @param toolName the MCP tool name
   * @return every precheck supporting the tool, empty when none
   */
  private List<McpToolCallPrecheck> getPrechecks(String toolName) {
    if (prechecks == null || StringUtils.isBlank(toolName)) {
      return List.of();
    }
    return prechecks.orderedStream().filter(precheck -> supports(precheck, toolName)).toList();
  }

  /**
   * @param precheck a contributed precheck
   * @param toolName the MCP tool name
   * @return whether it supports the tool, false when it fails to say
   */
  private boolean supports(McpToolCallPrecheck precheck, String toolName) {
    try {
      return precheck.supports(toolName);
    } catch (RuntimeException e) {
      log.warn("Precheck '{}' failed to tell whether it checks tool '{}'", precheck, toolName, e);
      return false;
    }
  }

}
