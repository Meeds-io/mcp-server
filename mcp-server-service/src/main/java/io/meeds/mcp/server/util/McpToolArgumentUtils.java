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
package io.meeds.mcp.server.util;

import static io.meeds.mcp.server.util.McpToolUtils.toCamelCase;
import static io.meeds.mcp.server.util.McpToolUtils.toSnakeCase;

import java.util.Collection;
import java.util.List;

/**
 * Matches the argument names of a tool call with the ones the tool declares.
 */
public final class McpToolArgumentUtils {

  private McpToolArgumentUtils() {
  }

  /**
   * @param name          an argument name of a call
   * @param declaredNames the argument names a tool declares
   * @return the declared names the argument gives: the name itself when it is
   *         declared, else every declared name {@code d} whose
   *         {@code toCamelCase(d)} or {@code toSnakeCase(d)} it is, sorted; no
   *         wider spelling matches
   */
  public static List<String> matchingDeclaredNames(String name, Collection<String> declaredNames) {
    if (declaredNames.contains(name)) {
      return List.of(name);
    }
    return declaredNames.stream()
                        .filter(declaredName -> name.equals(toCamelCase(declaredName)) || name.equals(toSnakeCase(declaredName)))
                        .sorted()
                        .toList();
  }

}
