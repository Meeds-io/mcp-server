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
package io.meeds.mcp.server.service;

import java.util.List;

import io.meeds.mcp.server.model.AcceptedItems;
import io.meeds.mcp.server.plugin.McpToolPlugin;
import io.meeds.mcp.server.util.McpToolUtils;

/**
 * A tool whose items are accepted one by one, which answers the ones it was
 * told to write.
 */
public class ItemsToolPlugin implements McpToolPlugin {

  private final Runnable onRun;

  /**
   * @param onRun what the test does when the tool runs, before it writes
   */
  public ItemsToolPlugin(Runnable onRun) {
    this.onRun = onRun;
  }

  public String applyChanges(List<String> noteChanges) {
    onRun.run();
    AcceptedItems acceptedItems = McpToolUtils.getCurrentAcceptedItems();
    return acceptedItems == null ? "nothing" : "written " + acceptedItems.toNumbers(noteChanges.size());
  }

}
