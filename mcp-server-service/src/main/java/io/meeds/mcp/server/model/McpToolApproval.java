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
 * How a call was let through: by whom, where, and for which of its items.
 *
 * @param approver the login of the person who approved the call, null when a
 *          standing approval lets it run
 * @param onPlatform true when the call was approved on the platform, false when
 *          it ran under a standing approval or was approved on a card
 * @param acceptedItems the items the person accepted on that card, all of them
 *          under a standing approval; null for a call approved as a whole
 * @param editedInput the call to run instead, when the person changed its text
 *          on the card, or null
 */
public record McpToolApproval(String approver, boolean onPlatform, AcceptedItems acceptedItems, String editedInput) {

  /**
   * @param approver who approved the call, or null
   * @param onPlatform whether it was approved on the platform
   * @param acceptedItems the accepted items, or null
   */
  public McpToolApproval(String approver, boolean onPlatform, AcceptedItems acceptedItems) {
    this(approver, onPlatform, acceptedItems, null);
  }

}
