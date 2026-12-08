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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import io.meeds.mcp.server.tool.NotificationMcpTool;

class NotificationFieldsProjectionTest {

  /**
   * list_notifications declares a list envelope, so the server keeps offering
   * it the fields argument. Mutant: the method declares Object, whose answer
   * no projection reads.
   *
   * @throws NoSuchMethodException when the tool method is renamed
   */
  @Test
  void listNotificationsKeepsTheFieldsArgument() throws NoSuchMethodException {
    var returnType = NotificationMcpTool.class.getMethod("listNotifications",
                                                         Boolean.class,
                                                         String.class,
                                                         String.class,
                                                         String.class,
                                                         Integer.class,
                                                         Integer.class)
                                              .getGenericReturnType();

    assertTrue(McpServerUtils.isListType(returnType));
    assertFalse(McpServerUtils.itemKeys(returnType).isEmpty());
  }
}
