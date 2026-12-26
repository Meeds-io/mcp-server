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
 * One tool call of the internal client, as the store of approvals compares it
 * with the calls a person approved before they were made
 * ({@link io.meeds.mcp.server.plugin.McpToolGrantProvider#takeApprovedCall(McpToolApprovedCallRequest)}).
 * Each field comes from the server's own resolution of the call, the last
 * three from headers only the internal client can send: they name the approval
 * the call claims, and approve nothing by themselves.
 *
 * @param username       the user the tool runs as
 * @param toolName       the MCP tool name (snake case)
 * @param arguments      the call arguments as received (JSON), before the
 *                         space scope check may add the space to them
 * @param agentNameId    the calling agent, or null when the call announced
 *                         none
 * @param conversationId the conversation the call announced
 * @param turnId         the turn the call announced
 * @param proposalId     the approved proposal the call says it runs
 */
public record McpToolApprovedCallRequest(String username,
                                         String toolName,
                                         String arguments,
                                         String agentNameId,
                                         String conversationId,
                                         String turnId,
                                         Long proposalId) {
}
