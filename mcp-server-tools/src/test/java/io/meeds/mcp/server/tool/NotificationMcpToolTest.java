/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2020 - 2026 Meeds Association contact@meeds.io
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
package io.meeds.mcp.server.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import org.exoplatform.commons.exception.ObjectNotFoundException;

import io.meeds.mcp.server.tool.model.NotificationCollectionModel;
import io.meeds.mcp.server.tool.model.NotificationCountModel;
import io.meeds.mcp.server.tool.model.NotificationSettingsModel;
import io.meeds.mcp.server.tool.test.IntegrationTestBase;

class NotificationMcpToolTest extends IntegrationTestBase {

  private static final String    WEB_CHANNEL = "WEB_CHANNEL";

  @Autowired
  private NotificationMcpTool    notificationMcpTool;

  /**
   * Every read, plain or filtered on a person or a date, answers its
   * notifications in the same envelope with the limit it applied, a limit
   * over the maximum cut to it; on this empty store nothing remains. Where a
   * read goes on is pinned in NotificationToolUtilsTest. Mutants: the used
   * limit the one asked or the default.
   */
  @Test
  void everyReadAnswersItsNotificationsWithWhetherMoreRemain() {
    NotificationCollectionModel plain = notificationMcpTool.listNotifications(true, null, null, null, 0, 500);
    NotificationCollectionModel byPerson = notificationMcpTool.listNotifications(false, null, "mary", null, 0, 500);
    NotificationCollectionModel byDate = notificationMcpTool.listNotifications(false, null, null, "2026-01-01", 0, 500);

    for (NotificationCollectionModel answer : List.of(plain, byPerson, byDate)) {
      assertNotNull(answer.notifications());
      assertEquals(100, answer.usedLimit());
      assertFalse(answer.hasMore());
    }
  }

  /**
   * An empty person and an empty date bound, as a model sends them, read as
   * omitted: the plain read answers. Mutant: an empty since parsed.
   */
  @Test
  void listNotificationsReadsEmptyFiltersAsOmitted() {
    assertEquals(notificationMcpTool.listNotifications(false, null, null, null, 0, 10),
                 notificationMcpTool.listNotifications(false, "", " ", "", 0, 10));
  }

  /**
   * An unreadable date bound is refused naming the argument, not answered as
   * an empty list.
   */
  @Test
  void listNotificationsRefusesAnUnreadableSince() {
    IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                                                    () -> notificationMcpTool.listNotifications(false,
                                                                                                null,
                                                                                                "mary",
                                                                                                "last week",
                                                                                                0,
                                                                                                10));
    assertTrue(refused.getMessage().startsWith("since 'last week'"));
  }

  /**
   * An unknown person is refused naming the argument and the tool that finds
   * a username, not answered as an empty list; a known one with a leading @
   * reads. Mutant: the person not resolved.
   */
  @Test
  void listNotificationsRefusesAnUnknownPerson() {
    IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                                                    () -> notificationMcpTool.listNotifications(false,
                                                                                                null,
                                                                                                "nobody-" + UUID.randomUUID(),
                                                                                                null,
                                                                                                0,
                                                                                                10));
    assertTrue(refused.getMessage().startsWith("from_user 'nobody-"));
    assertTrue(refused.getMessage().contains("search_users"));
    assertNotNull(notificationMcpTool.listNotifications(false, null, "@mary", null, 0, 10).notifications());
  }

  @Test
  void getUnreadNotificationsCount() {
    NotificationCountModel count = notificationMcpTool.getUnreadNotificationsCount();

    assertNotNull(count);
    assertTrue(count.unreadCount() >= 0);
  }

  @Test
  void markNotificationReadWhenNotFound() {
    assertThrows(ObjectNotFoundException.class,
                 () -> notificationMcpTool.markNotificationRead("999999999"));
  }

  @Test
  void hideNotificationWhenNotFound() {
    assertThrows(ObjectNotFoundException.class,
                 () -> notificationMcpTool.hideNotification("999999999"));
  }

  @Test
  void markAllNotificationsRead() {
    // No notifications for the test user: should be a no-op without error
    notificationMcpTool.markAllNotificationsRead(null);
    notificationMcpTool.markAllNotificationsRead("SomePlugin");
  }

  @Test
  void getNotificationSettings() {
    NotificationSettingsModel settings = notificationMcpTool.getNotificationSettings();

    assertNotNull(settings);
    assertNotNull(settings.channels());
    assertNotNull(settings.plugins());
  }

  @Test
  void setNotificationChannelEnabled() {
    notificationMcpTool.setNotificationChannelEnabled(WEB_CHANNEL, false);
    notificationMcpTool.setNotificationChannelEnabled(WEB_CHANNEL, true);
  }

  @Test
  void setNotificationPluginEnabled() {
    notificationMcpTool.setNotificationPluginEnabled("SomePlugin", WEB_CHANNEL, true);
    notificationMcpTool.setNotificationPluginEnabled("SomePlugin", WEB_CHANNEL, false);
  }

  @Test
  void muteAndUnmuteSpace() {
    long spaceId = 987654L;

    notificationMcpTool.muteSpaceNotifications(spaceId, true);
    NotificationSettingsModel muted = notificationMcpTool.getNotificationSettings();
    assertNotNull(muted.mutedSpaceIds());
    assertTrue(muted.mutedSpaceIds().contains(spaceId));

    notificationMcpTool.muteSpaceNotifications(spaceId, false);
    NotificationSettingsModel unmuted = notificationMcpTool.getNotificationSettings();
    assertTrue(unmuted.mutedSpaceIds() == null || !unmuted.mutedSpaceIds().contains(spaceId));
  }

}
