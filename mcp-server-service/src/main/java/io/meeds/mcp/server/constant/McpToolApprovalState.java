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
package io.meeds.mcp.server.constant;

/**
 * Where a call waiting for its user's approval on the platform stands, as its
 * {@link io.meeds.mcp.server.plugin.McpToolApprovalStore} keeps it.
 */
public enum McpToolApprovalState {

  /** Not answered yet, and its wait has not ended. */
  WAITING,

  /** The user approved the call: it runs. */
  APPROVED,

  /** The user denied the call: it does not run. */
  DENIED,

  /** The wait ended with no answer, or the call was taken over as stale. */
  EXPIRED;

}
