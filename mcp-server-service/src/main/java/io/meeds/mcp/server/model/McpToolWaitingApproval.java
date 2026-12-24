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
 * A call from an outside AI app that waits for its user's approval on the
 * platform, as the server hands it to its
 * {@link io.meeds.mcp.server.plugin.McpToolApprovalStore}.
 *
 * @param id        the call identifier, unique per call
 * @param username  the user who approves it, the one the call runs as
 * @param toolName  the MCP tool name
 * @param toolInput the call input, as the model sent it
 * @param clientId  the OAuth client id of the outside app, may be null
 * @param timeout   how long the call waits for the answer, in milliseconds
 */
public record McpToolWaitingApproval(String id,
                                     String username,
                                     String toolName,
                                     String toolInput,
                                     String clientId,
                                     long timeout) {
}
