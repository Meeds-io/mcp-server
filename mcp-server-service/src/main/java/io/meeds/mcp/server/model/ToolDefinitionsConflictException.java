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

/**
 * A save of a tool given up because the stored tool definitions changed at each
 * try to store them: a state of the moment, the same save can be sent again.
 * Still an {@link IllegalStateException} for every caller.
 */
public class ToolDefinitionsConflictException extends IllegalStateException {

  private static final long serialVersionUID = -2931716047259018562L;

  /**
   * @param message the explanation, naming the tool
   */
  public ToolDefinitionsConflictException(String message) {
    super(message);
  }

}
