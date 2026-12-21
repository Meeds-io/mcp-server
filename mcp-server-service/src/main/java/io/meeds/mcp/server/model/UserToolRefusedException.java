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
 * A tool call the server's approval gate refuses: because nobody can approve
 * it, for an agent account acting as itself, or because the user it runs as
 * set the tool to « Never ». Traced as denied, not as an error, and still an
 * {@link IllegalStateException} for every caller.
 */
public class UserToolRefusedException extends IllegalStateException {

  private static final long serialVersionUID = -3108223450217093815L;

  /**
   * @param message the explanation the model reads
   */
  public UserToolRefusedException(String message) {
    super(message);
  }

}
