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

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * The tool definitions one server holds, with the stored value they were built
 * from. Neither the map nor its definitions change once the snapshot is in use:
 * another stored value gives a new snapshot, made of new objects. The map and
 * the list can't be changed by those who get them.
 *
 * @param definitions             the definitions of the registry, by tool name
 * @param leftOutSavedDefinitions the saved definitions of tools that aren't in
 *                                the registry, stored back: at a save
 *                                every one of them, at a start only those of
 *                                the tools left out for a key this server does
 *                                not know
 * @param storedContent           the stored value the definitions were built
 *                                from, or null when none was read
 */
public record ToolDefinitionsSnapshot(Map<String, SimpleToolDefinition> definitions,
                                      List<SimpleToolDefinition> leftOutSavedDefinitions,
                                      String storedContent) {

  public ToolDefinitionsSnapshot {
    definitions = Collections.unmodifiableMap(definitions);
    leftOutSavedDefinitions = Collections.unmodifiableList(leftOutSavedDefinitions);
  }

  /**
   * @param content the stored value
   * @return the same definitions, built from that value
   */
  public ToolDefinitionsSnapshot withStoredContent(String content) {
    return new ToolDefinitionsSnapshot(definitions, leftOutSavedDefinitions, content);
  }

}
