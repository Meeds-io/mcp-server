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

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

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
import io.meeds.mcp.server.tool.util.NotificationToolUtils.NotificationScan;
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
   * no post (« -samueltest », « 175-root », « project.152 »): it gets no
   * link and the permanent links are not asked; a comment id still gets its
   * post's link.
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

  /**
   * A flood of notifications from another person fills the first pages: the
   * person's own notifications below it are still found (EXO-96880, 104
   * notifications from one colleague hid another's comments). Mutant: the
   * scan reads one page only.
   */
  @Test
  void scanFindsThePersonBelowAFloodFromSomeoneElse() {
    List<NotificationInfo> all = new ArrayList<>();
    long now = 1_765_000_000_000L;
    for (int i = 0; i < 150; i++) {
      all.add(notification("lea-" + i, "lea", now - i * 1000L));
    }
    all.add(notification("sam-1", "samueltest", now - 200_000L));
    all.add(notification("sam-2", "samueltest", now - 300_000L));

    List<NotificationInfo> found = NotificationToolUtils.scanNotifications(loader(all), "samueltest", null, 0, 100).notifications();

    assertEquals(List.of("sam-1", "sam-2"), found.stream().map(NotificationInfo::getId).toList());
  }

  /**
   * A like merged under a later liker keeps the person only in its likers
   * parameter, comma-separated: it is still the person's. Mutant: only the
   * from field is compared.
   */
  @Test
  void aLikeMergedUnderALaterLikerIsStillThePersons() {
    NotificationInfo merged = notification("like-1", "lea", 1_765_000_000_000L).with("likers", "samueltest, lea");

    assertTrue(NotificationToolUtils.isFromPerson(merged, "samueltest"));
    assertTrue(NotificationToolUtils.isFromPerson(merged, "lea"));
    assertFalse(NotificationToolUtils.isFromPerson(merged, "samuel"));
  }

  /**
   * A space invitation names who invited in its profile parameter, while its
   * from field may be the user: it is the inviter's. A parameter that names
   * no actor (the space) never matches. Mutant: the person parameters are
   * not read.
   */
  @Test
  void anInvitationIsTheInvitersThroughItsProfileParameter() {
    NotificationInfo invitation = notification("invite-1", "alitest", 1_765_000_000_000L).with("profile", "samueltest")
                                                                                       .with("spaceId", "samueltest");
    NotificationInfo spaceOnly = notification("space-1", "alitest", 1_765_000_000_000L).with("spaceId", "samueltest");

    assertTrue(NotificationToolUtils.isFromPerson(invitation, "samueltest"));
    assertFalse(NotificationToolUtils.isFromPerson(spaceOnly, "samueltest"));
  }

  /**
   * The scan keeps a notification dated exactly at the bound and stops at the
   * first older one, without loading another page. Mutants: the comparison
   * inverted or made inclusive of older ones; the stop removed.
   */
  @Test
  void scanStopsAtTheFirstNotificationOlderThanTheBound() {
    long since = 1_765_000_000_000L;
    List<NotificationInfo> all = new ArrayList<>();
    all.add(notification("new", "samueltest", since + 1000L));
    all.add(notification("edge", "samueltest", since));
    all.add(notification("old", "samueltest", since - 1L));
    for (int i = 0; i < 300; i++) {
      all.add(notification("older-" + i, "samueltest", since - 10_000L - i));
    }
    AtomicInteger loads = new AtomicInteger();

    NotificationScan scan = NotificationToolUtils.scanNotifications(counting(loader(all), loads),
                                                                    null,
                                                                    Instant.ofEpochMilli(since),
                                                                    0,
                                                                    100);

    assertEquals(List.of("new", "edge"), scan.notifications().stream().map(NotificationInfo::getId).toList());
    assertNull(scan.nextOffset());
    assertEquals(1, loads.get());
  }

  /**
   * The scan reads at most MAX_SCANNED notifications, whatever their number,
   * and says where it stopped: a read from that offset goes on and finds the
   * person below the bound. Mutants: the bound removed; no next offset at the
   * bound; the next read starting again from the top.
   */
  @Test
  void aScanCutAtTheBoundSaysWhereToReadOn() {
    List<NotificationInfo> all = new ArrayList<>();
    for (int i = 0; i < NotificationToolUtils.MAX_SCANNED + 500; i++) {
      all.add(notification("n-" + i, i == NotificationToolUtils.MAX_SCANNED + 10 ? "samueltest" : "lea", 1_765_000_000_000L - i));
    }
    AtomicInteger loads = new AtomicInteger();

    NotificationScan first = NotificationToolUtils.scanNotifications(counting(loader(all), loads), "samueltest", null, 0, 10);

    assertTrue(first.notifications().isEmpty());
    assertEquals(NotificationToolUtils.MAX_SCANNED, first.nextOffset());
    assertEquals(NotificationToolUtils.MAX_SCANNED / NotificationToolUtils.SCAN_PAGE_SIZE, loads.get());

    NotificationScan next = NotificationToolUtils.scanNotifications(loader(all), "samueltest", null, first.nextOffset(), 10);

    assertEquals(List.of("n-" + (NotificationToolUtils.MAX_SCANNED + 10)),
                 next.notifications().stream().map(NotificationInfo::getId).toList());
    assertNull(next.nextOffset());
  }

  /**
   * A scan that fills its limit stops there and gives the position after its
   * last match, so on a list that does not change between the reads the next
   * read neither repeats nor skips a match; at the end of the list it gives
   * none. Mutants: the limit ignored; the next offset
   * off by one; a next offset at the end of the list.
   */
  @Test
  void aFullPageGivesThePositionAfterItsLastMatch() {
    List<NotificationInfo> all = new ArrayList<>();
    for (int i = 0; i < 20; i++) {
      all.add(notification("n-" + i, i % 2 == 0 ? "samueltest" : "lea", 1_765_000_000_000L - i));
    }

    NotificationScan first = NotificationToolUtils.scanNotifications(loader(all), "samueltest", null, 0, 3);

    assertEquals(List.of("n-0", "n-2", "n-4"), first.notifications().stream().map(NotificationInfo::getId).toList());
    assertEquals(5, first.nextOffset());

    NotificationScan next = NotificationToolUtils.scanNotifications(loader(all), "samueltest", null, first.nextOffset(), 3);

    assertEquals(List.of("n-6", "n-8", "n-10"), next.notifications().stream().map(NotificationInfo::getId).toList());

    NotificationScan last = NotificationToolUtils.scanNotifications(loader(all), "samueltest", null, 15, 10);

    assertEquals(List.of("n-16", "n-18"), last.notifications().stream().map(NotificationInfo::getId).toList());
    assertNull(last.nextOffset());
    assertNull(NotificationToolUtils.scanNotifications(loader(all), null, null, 19, 1).nextOffset());
  }

  /**
   * A plain read says more may remain after a full page, at the offset after
   * it, and nothing after a short one. Mutants: a full page read as the end;
   * a short page read as full; the next offset off by one.
   */
  @Test
  void aPlainReadGivesTheNextOffsetAfterAFullPageOnly() {
    List<NotificationInfo> all = new ArrayList<>();
    for (int i = 0; i < 25; i++) {
      all.add(notification("n-" + i, "lea", 1_765_000_000_000L - i));
    }

    NotificationScan full = NotificationToolUtils.readPage(loader(all), 10, 10);
    NotificationScan exact = NotificationToolUtils.readPage(loader(all), 15, 10);
    NotificationScan shortPage = NotificationToolUtils.readPage(loader(all), 20, 10);

    assertEquals("n-10", full.notifications().get(0).getId());
    assertEquals(20, full.nextOffset());
    assertEquals(10, exact.notifications().size());
    assertEquals(25, exact.nextOffset());
    assertEquals(5, shortPage.notifications().size());
    assertNull(shortPage.nextOffset());
  }

  /**
   * A plain read near the largest integer says nothing remains instead of a
   * wrapped, negative offset, and a page the store answers as null is an
   * empty one. Mutants: the next offset computed in int; the null page read
   * as is.
   */
  @Test
  void aPlainReadEndsAtTheLargestIntegerAndOnANullPage() {
    List<NotificationInfo> full = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      full.add(notification("n-" + i, "lea", 1_765_000_000_000L - i));
    }

    assertNull(NotificationToolUtils.readPage((offset, limit) -> full, Integer.MAX_VALUE - 5, 10).nextOffset());
    NotificationScan none = NotificationToolUtils.readPage((offset, limit) -> null, 0, 10);
    assertTrue(none.notifications().isEmpty());
    assertNull(none.nextOffset());
  }

  /**
   * An offset near the largest integer reads what remains and says nothing
   * remains, instead of answering the same offset again forever. Mutant: the
   * scan's end computed in int, which wraps.
   */
  @Test
  void anOffsetNearTheLargestIntegerEndsTheRead() {
    List<NotificationInfo> all = List.of(notification("n-0", "samueltest", 1_765_000_000_000L));

    NotificationScan scan = NotificationToolUtils.scanNotifications(loader(all), "samueltest", null, Integer.MAX_VALUE - 10, 10);

    assertTrue(scan.notifications().isEmpty());
    assertNull(scan.nextOffset());
  }

  /**
   * Builds a notification with an id, a sender and a date.
   *
   * @param id the id
   * @param from the sender
   * @param date the date, in epoch milliseconds
   * @return the notification
   */
  private static NotificationInfo notification(String id, String from, long date) {
    return NotificationInfo.instance().setId(id).setFrom(from).setLastModifiedDate(date);
  }

  /**
   * Pages a fixed list, as the storage does.
   *
   * @param all the notifications, most recent first
   * @return the page loader
   */
  private static BiFunction<Integer, Integer, List<NotificationInfo>> loader(List<NotificationInfo> all) {
    return (offset, limit) -> offset >= all.size() ? List.of() : all.subList(offset, Math.min(all.size(), offset + limit));
  }

  /**
   * Counts the pages a loader serves.
   *
   * @param loader the loader
   * @param loads the counter
   * @return the counting loader
   */
  private static BiFunction<Integer, Integer, List<NotificationInfo>> counting(BiFunction<Integer, Integer, List<NotificationInfo>> loader,
                                                                               AtomicInteger loads) {
    return (offset, limit) -> {
      loads.incrementAndGet();
      return loader.apply(offset, limit);
    };
  }

}
