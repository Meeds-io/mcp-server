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
 * One item of a call whose items the user accepts one by one, as the add-on
 * that ships the tool reads it now, for the card to show.
 *
 * @param heading the heading the item stands under, as the add-on read it; plain
 *          text, never to be shown as HTML; null when none does, or when the
 *          item can't be made
 * @param before what is there now, HTML; for an addition, what it follows
 * @param after what will be written, HTML
 * @param added whether it is added, what is there staying as it is
 * @param possible whether it can still be made
 */
public record McpToolCallItem(String heading, String before, String after, boolean added, boolean possible) {
}
