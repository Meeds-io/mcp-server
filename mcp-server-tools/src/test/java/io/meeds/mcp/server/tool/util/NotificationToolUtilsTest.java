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
package io.meeds.mcp.server.tool.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.api.notification.model.NotificationInfo;
import org.exoplatform.commons.api.notification.model.PluginKey;
import org.exoplatform.commons.api.notification.service.WebNotificationService;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.portal.config.UserPortalConfigService;

import io.meeds.mcp.server.tool.model.NotificationModel;
import io.meeds.portal.permlink.model.PermanentLinkObject;
import io.meeds.portal.permlink.service.PermanentLinkService;
import io.meeds.social.activity.plugin.ActivityPermanentLinkPlugin;

class NotificationToolUtilsTest {

  private final WebNotificationService webNotificationService = mock(WebNotificationService.class);

  @Test
  void toNotificationModelMapsAllFields() {
    when(webNotificationService.getNotificationMessage(any(), anyBoolean())).thenReturn("<p>Hello</p>");

    NotificationInfo notification = NotificationInfo.instance()
                                                    .setId("42")
                                                    .setTitle("A title")
                                                    .key(new PluginKey("RelationshipReceivedRequestPlugin"))
                                                    .setFrom("mary")
                                                    .setRead(true)
                                                    .setLastModifiedDate(1_700_000_000_000L);

    NotificationModel model = NotificationToolUtils.toNotificationModel(webNotificationService, null, notification);

    assertNotNull(model);
    assertEquals("42", model.id());
    assertEquals("A title", model.title());
    assertEquals("RelationshipReceivedRequestPlugin", model.plugin());
    assertEquals("<p>Hello</p>", model.message());
    assertEquals("mary", model.from());
    assertTrue(model.read());
    assertNotNull(model.createdDate());
  }

  @Test
  void toNotificationModelWithNullKeyHasNullPlugin() {
    when(webNotificationService.getNotificationMessage(any(), anyBoolean())).thenReturn("message");

    NotificationInfo notification = NotificationInfo.instance()
                                                    .setId("1")
                                                    .setFrom("john")
                                                    .setRead(false);

    NotificationModel model = NotificationToolUtils.toNotificationModel(webNotificationService, null, notification);

    assertNull(model.plugin());
    assertFalse(model.read());
    assertEquals("john", model.from());
  }

  @Test
  void senderFallsBackToOwnerParameterWhenFromIsBlank() {
    when(webNotificationService.getNotificationMessage(any(), anyBoolean())).thenReturn("message");

    Map<String, String> ownerParameters = new HashMap<>();
    ownerParameters.put("poster", "alice");

    NotificationInfo notification = NotificationInfo.instance()
                                                    .setId("2")
                                                    .setFrom("")
                                                    .setOwnerParameter(ownerParameters);

    NotificationModel model = NotificationToolUtils.toNotificationModel(webNotificationService, null, notification);

    assertEquals("alice", model.from());
  }

  @Test
  void senderResolvesLaterOwnerParameterKeyWhenEarlierKeysAreMissing() {
    when(webNotificationService.getNotificationMessage(any(), anyBoolean())).thenReturn("message");

    Map<String, String> ownerParameters = new HashMap<>();
    // none of the earlier keys (poster/username/...) are present, only "creator"
    ownerParameters.put("creator", "bob");

    NotificationInfo notification = NotificationInfo.instance()
                                                    .setId("3")
                                                    .setFrom(null)
                                                    .setOwnerParameter(ownerParameters);

    NotificationModel model = NotificationToolUtils.toNotificationModel(webNotificationService, null, notification);

    assertEquals("bob", model.from());
  }

  @Test
  void senderIsNullWhenNoOwnerParameterMatches() {
    when(webNotificationService.getNotificationMessage(any(), anyBoolean())).thenReturn("message");

    Map<String, String> ownerParameters = new HashMap<>();
    ownerParameters.put("unrelated", "value");

    NotificationInfo notification = NotificationInfo.instance()
                                                    .setId("4")
                                                    .setFrom(" ")
                                                    .setOwnerParameter(ownerParameters);

    NotificationModel model = NotificationToolUtils.toNotificationModel(webNotificationService, null, notification);

    assertNull(model.from());
  }

  @Test
  void senderIsNullWhenFromBlankAndNoOwnerParameters() {
    when(webNotificationService.getNotificationMessage(any(), anyBoolean())).thenReturn("message");

    NotificationInfo notification = NotificationInfo.instance()
                                                    .setId("5")
                                                    .setFrom("");

    NotificationModel model = NotificationToolUtils.toNotificationModel(webNotificationService, null, notification);

    assertNull(model.from());
  }

  /**
   * On a platform whose main site is not the default one, the post a like,
   * comment or mention notification names is linked on that site, through
   * the platform's own activity permanent link, never a fixed « dw » path
   * (EXO-95711).
   * Mutants: a fixed site path; the link left out; the current domain
   * dropped.
   */
  @Test
  void activityUrlFollowsThePlatformsOwnSite() throws Exception { // NOSONAR
    when(webNotificationService.getNotificationMessage(any(), anyBoolean())).thenReturn("message");
    UserPortalConfigService portalConfigService = mock(UserPortalConfigService.class);
    when(portalConfigService.getMetaPortal()).thenReturn("intranet");
    ActivityPermanentLinkPlugin plugin = new ActivityPermanentLinkPlugin();
    ReflectionTestUtils.setField(plugin, "portalConfigService", portalConfigService);
    PermanentLinkService permanentLinkService = mock(PermanentLinkService.class);
    when(permanentLinkService.getLink(any(PermanentLinkObject.class))).thenAnswer(invocation -> plugin.getDirectAccessUrl(invocation.getArgument(0)));

    Map<String, String> ownerParameters = new HashMap<>();
    ownerParameters.put("activityId", "345");
    ownerParameters.put("likersId", "alice");
    NotificationInfo notification = NotificationInfo.instance()
                                                    .setId("6")
                                                    .setFrom("alice")
                                                    .setOwnerParameter(ownerParameters);

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://example.org");
      NotificationModel model = NotificationToolUtils.toNotificationModel(webNotificationService,
                                                                          permanentLinkService,
                                                                          notification);

      assertEquals("https://example.org/portal/intranet/activity?id=345", model.activityUrl());
      assertFalse(model.activityUrl().contains("/dw/"), model.activityUrl());
    }
  }

  /**
   * A notification that names no post, or whose post has no permanent link,
   * gets no link, and the notification is still returned; without the
   * permanent links service there is no link either.
   * Mutants: the blank-id guard dropped; the not-found case thrown to the
   * agent.
   */
  @Test
  void activityUrlIsAbsentWhenNoPostIsNamed() throws Exception { // NOSONAR
    when(webNotificationService.getNotificationMessage(any(), anyBoolean())).thenReturn("message");
    PermanentLinkService permanentLinkService = mock(PermanentLinkService.class);
    when(permanentLinkService.getLink(any(PermanentLinkObject.class))).thenThrow(new ObjectNotFoundException("gone"));

    Map<String, String> missingPost = new HashMap<>();
    missingPost.put("activityId", "999");
    NotificationInfo noParameter = NotificationInfo.instance().setId("7").setFrom("bob");
    NotificationInfo blankParameter = NotificationInfo.instance().setId("8").setFrom("bob").setOwnerParameter(new HashMap<>(Map.of("activityId", " ")));
    NotificationInfo goneParameter = NotificationInfo.instance().setId("9").setFrom("bob").setOwnerParameter(missingPost);

    assertNull(NotificationToolUtils.toNotificationModel(webNotificationService, permanentLinkService, noParameter).activityUrl());
    assertNull(NotificationToolUtils.toNotificationModel(webNotificationService, permanentLinkService, blankParameter).activityUrl());
    NotificationModel gone = NotificationToolUtils.toNotificationModel(webNotificationService, permanentLinkService, goneParameter);
    assertNull(gone.activityUrl());
    assertEquals("9", gone.id());
    assertNull(NotificationToolUtils.toNotificationModel(webNotificationService, null, goneParameter).activityUrl());
    verify(permanentLinkService, times(1)).getLink(any(PermanentLinkObject.class));
  }


  /**
   * A task notification reuses the activityId parameter for a value that is
   * no post (« -samueltest », « 175-root », « project.152 » on the test
   * platform, 30 Nov): it gets no link and the permanent links are not asked;
   * a comment id still gets its post's link.
   * Mutants: the id-form guard dropped (junk links come back); the
   * « comment » prefix refused.
   */
  @Test
  void activityUrlIsAbsentWhenTheActivityIdIsNoPost() throws Exception { // NOSONAR
    when(webNotificationService.getNotificationMessage(any(), anyBoolean())).thenReturn("message");
    PermanentLinkService permanentLinkService = mock(PermanentLinkService.class);
    when(permanentLinkService.getLink(any(PermanentLinkObject.class))).thenAnswer(invocation -> "/portal/intranet/activity?id="
        + invocation.getArgument(0, PermanentLinkObject.class).getObjectId().replace("comment", ""));

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://example.org");
      for (String junk : new String[] { "-samueltest", "175-root", "project.152" }) {
        NotificationInfo task = NotificationInfo.instance()
                                                .setId("10")
                                                .key(new PluginKey("TaskAssignPlugin"))
                                                .setFrom("samueltest")
                                                .setOwnerParameter(new HashMap<>(Map.of("activityId", junk, "taskId", "22100")));
        assertNull(NotificationToolUtils.toNotificationModel(webNotificationService, permanentLinkService, task).activityUrl(), junk);
      }
      verify(permanentLinkService, never()).getLink(any(PermanentLinkObject.class));

      NotificationInfo comment = NotificationInfo.instance()
                                                 .setId("11")
                                                 .setFrom("samueltest")
                                                 .setOwnerParameter(new HashMap<>(Map.of("activityId", "comment67")));
      assertEquals("https://example.org/portal/intranet/activity?id=67",
                   NotificationToolUtils.toNotificationModel(webNotificationService, permanentLinkService, comment).activityUrl());
    }
  }

}
