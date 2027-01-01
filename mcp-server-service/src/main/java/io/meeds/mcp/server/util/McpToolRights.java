/*
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2027 Meeds Association contact@meeds.io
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
package io.meeds.mcp.server.util;

import java.util.Map;

/**
 * What the add-ons' checks of a user's rights share (EXO-98516), see
 * {@link io.meeds.mcp.server.plugin.McpToolCallPrecheck#checksRights(String)}:
 * the two answers the assistant reads, and how an id is read.
 */
public final class McpToolRights {

  /** What the user can't see gets the same answer as what doesn't exist. */
  public static final String NOT_FOUND     =
                                       "Not executed: nothing with that id exists, or the user can't see it. Tell them that you can't find it, or that they can't see it. Don't say which.";

  /** A role, never a person. */
  public static final String ADMINISTRATOR = "An administrator";

  /** How the refusal of a missing right starts. */
  private static final String NO_RIGHT     = "Not executed, and nothing was asked: the user has no right to ";

  private static final String NOT_ALLOWED  = NO_RIGHT + "%s. %s can. Tell them both, and don't call it again for that.";

  private McpToolRights() {
  }

  /**
   * @return the refusal of a call on something the user can't see, or that
   *         doesn't exist
   */
  public static IllegalArgumentException notFound() {
    return new IllegalArgumentException(NOT_FOUND);
  }

  /**
   * @param action what the user has no right to do, as an infinitive
   * @param whoCan the role that can, to start a sentence
   * @return the refusal naming both
   */
  public static IllegalArgumentException notAllowed(String action, String whoCan) {
    return new IllegalArgumentException(NOT_ALLOWED.formatted(action, whoCan));
  }

  /**
   * Tells a refusal of this class from any other failure: its text is all that
   * crosses the MCP protocol.
   *
   * @param text what a call was answered, null for nothing
   * @return true when the user has no right to do it, or can't see what it is
   *         on
   */
  public static boolean isRefusal(String text) {
    return text != null && (text.contains(NO_RIGHT) || text.contains(NOT_FOUND));
  }

  /**
   * @param arguments the call arguments
   * @param name the argument's name, in camel case
   * @return its value, null when it is absent or no whole number: the tool then
   *         tells what it needs
   */
  public static Long id(Map<String, Object> arguments, String name) {
    Object value = arguments.get(name);
    if (value instanceof Number number) {
      return number.longValue();
    }
    try {
      return value == null ? null : Long.valueOf(String.valueOf(value).trim());
    } catch (NumberFormatException e) {
      return null;
    }
  }

}
