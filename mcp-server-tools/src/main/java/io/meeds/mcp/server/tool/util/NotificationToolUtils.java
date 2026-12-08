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

import static io.meeds.mcp.server.util.McpToolUtils.formatDate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;

import org.exoplatform.commons.api.notification.model.NotificationInfo;
import org.exoplatform.commons.api.notification.service.WebNotificationService;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

import io.meeds.mcp.server.tool.model.NotificationModel;
import io.meeds.portal.permlink.model.PermanentLinkObject;
import io.meeds.portal.permlink.service.PermanentLinkService;
import io.meeds.social.activity.plugin.ActivityPermanentLinkPlugin;

public class NotificationToolUtils {

  /** How many notifications one filtered read scans at most. */
  public static final int       MAX_SCANNED             = 1000;

  /** The page size of a filtered read's scan. */
  static final int              SCAN_PAGE_SIZE          = 100;

  /** The notification parameter holding the id of the post it is about. */
  static final String           ACTIVITY_ID_PARAMETER   = "activityId";

  /**
   * The form of a post or comment id, as the activity permanent link takes it:
   * digits, optionally prefixed with « comment ». Other plugins reuse the
   * activityId parameter for other values (the task ones put « -user »,
   * « 175-root » or « project.152 » there), which name no post.
   */
  private static final Pattern  ACTIVITY_ID_PATTERN     = Pattern.compile("(comment)?\\d+");

  private static final Log      LOG                     = ExoLogger.getLogger(NotificationToolUtils.class);

  /**
   * Owner parameter keys used, in order, to resolve the sender username of a
   * notification when {@link NotificationInfo#getFrom()} is blank. Mirrors the
   * social WebNotificationRestEntityBuilder resolution.
   */
  private static final String[] SENDER_OWNER_PARAMETERS = {
    "poster", "username", "profile", "sender", "modifier", "MODIFIER_ID", "SENDER_ID", "request_from", "creator", "creatorId"
  };

  /**
   * Parameters whose value names a person who acted in a notification: its
   * poster, liker, sender, creator, modifier or inviter. A merged like keeps
   * every liker, comma-separated, in {@code likers}; the {@code from} field
   * holds only the latest one.
   */
  private static final String[] PERSON_PARAMETERS       = {
    "likers", "likersId", "poster", "username", "profile", "sender", "modifier", "MODIFIER_ID", "SENDER_ID",
    "request_from", "creator", "creatorId", "FROM_USER"
  };

  private NotificationToolUtils() {
    // Utils class
  }

  /**
   * Maps a web notification to the model returned to the agent, with the
   * permanent link of the post its {@code activityId} parameter names.
   *
   * @param webNotificationService the service rendering the notification's
   *          message
   * @param permanentLinkService the platform's permanent links, or null to
   *          give no link
   * @param notification the notification
   * @return the notification model
   */
  @SuppressWarnings("removal") // getNotificationMessage is the only message-rendering API; still used by social's own REST layer
  public static NotificationModel toNotificationModel(WebNotificationService webNotificationService,
                                                      PermanentLinkService permanentLinkService,
                                                      NotificationInfo notification) {
    return new NotificationModel(notification.getId(),
                                 notification.getTitle(),
                                 notification.getKey() == null ? null : notification.getKey().getId(),
                                 webNotificationService.getNotificationMessage(notification, true),
                                 getSender(notification),
                                 notification.isRead(),
                                 formatDate(notification.getLastModifiedDate()),
                                 notification.getOwnerParameter(),
                                 getActivityUrl(permanentLinkService, notification));
  }

  /**
   * Builds the absolute permanent link of the post a notification names, as
   * the activity tools do: the platform's own link for the activity, so it
   * opens on whatever site the platform uses, never a fixed site path
   * (EXO-95711).
   *
   * @param permanentLinkService the platform's permanent links, or null
   * @param notification the notification
   * @return the link, or null when the notification names no post (no
   *         activityId parameter, or one that is not a post or comment id) or
   *         the link cannot be built
   */
  static String getActivityUrl(PermanentLinkService permanentLinkService, NotificationInfo notification) {
    Map<String, String> ownerParameters = notification.getOwnerParameter();
    String activityId = ownerParameters == null ? null : ownerParameters.get(ACTIVITY_ID_PARAMETER);
    if (permanentLinkService == null || activityId == null || !ACTIVITY_ID_PATTERN.matcher(activityId).matches()) {
      return null;
    }
    try {
      String link = permanentLinkService.getLink(new PermanentLinkObject(ActivityPermanentLinkPlugin.OBJECT_TYPE, activityId));
      return StringUtils.isBlank(link) ? null : CommonsUtils.getCurrentDomain() + link;
    } catch (ObjectNotFoundException e) {
      LOG.debug("No permanent link for activity {} of notification {}", activityId, notification.getId(), e);
      return null;
    }
  }

  private static String getSender(NotificationInfo notification) {
    if (StringUtils.isNotBlank(notification.getFrom())) {
      return notification.getFrom();
    }
    Map<String, String> ownerParameters = notification.getOwnerParameter();
    if (ownerParameters == null) {
      return null;
    }
    for (String parameter : SENDER_OWNER_PARAMETERS) {
      String username = ownerParameters.get(parameter);
      if (StringUtils.isNotBlank(username)) {
        return username;
      }
    }
    return null;
  }

  /**
   * Tells whether a person acted in a notification: its sender, or a person
   * one of its parameters names, a merged like's earlier likers included.
   *
   * @param notification the notification
   * @param username the person's username
   * @return true when the notification comes from that person or names them
   *         as one who acted
   */
  public static boolean isFromPerson(NotificationInfo notification, String username) {
    if (username.equals(notification.getFrom())) {
      return true;
    }
    Map<String, String> ownerParameters = notification.getOwnerParameter();
    if (ownerParameters == null) {
      return false;
    }
    return Arrays.stream(PERSON_PARAMETERS)
                 .map(ownerParameters::get)
                 .filter(StringUtils::isNotBlank)
                 .flatMap(value -> Arrays.stream(value.split(",")))
                 .map(String::trim)
                 .anyMatch(username::equals);
  }

  /**
   * Reads the user's notifications, most recent first, keeping those from a
   * person and on or after an instant. It scans pages of the whole list, so
   * notifications from other people never hide the person's, and stops at the
   * first notification older than the instant, or after {@link #MAX_SCANNED}
   * notifications.
   *
   * @param pageLoader loads a page of the user's notifications, most recent
   *          first, from an offset and a limit
   * @param fromUser the person's username, or null to keep every person
   * @param since the oldest instant kept, or null for no bound
   * @param offset how many matching notifications to skip
   * @param limit how many matching notifications to return at most
   * @return the matching notifications of the requested page
   */
  public static List<NotificationInfo> scanNotifications(BiFunction<Integer, Integer, List<NotificationInfo>> pageLoader,
                                                         String fromUser,
                                                         Instant since,
                                                         int offset,
                                                         int limit) {
    List<NotificationInfo> matches = new ArrayList<>();
    int wanted = offset + limit;
    for (int scanned = 0; scanned < MAX_SCANNED && matches.size() < wanted; scanned += SCAN_PAGE_SIZE) {
      List<NotificationInfo> page = pageLoader.apply(scanned, SCAN_PAGE_SIZE);
      if (page == null || page.isEmpty()) {
        break;
      }
      for (NotificationInfo notification : page) {
        if (since != null && notification.getLastModifiedDate() < since.toEpochMilli()) {
          return cutPage(matches, offset, limit);
        }
        if (fromUser == null || isFromPerson(notification, fromUser)) {
          matches.add(notification);
        }
      }
      if (page.size() < SCAN_PAGE_SIZE) {
        break;
      }
    }
    return cutPage(matches, offset, limit);
  }

  /**
   * Cuts a page out of the matching notifications.
   *
   * @param matches the matching notifications, most recent first
   * @param offset how many to skip
   * @param limit how many to return at most
   * @return the page
   */
  private static List<NotificationInfo> cutPage(List<NotificationInfo> matches, int offset, int limit) {
    if (offset >= matches.size()) {
      return List.of();
    }
    return List.copyOf(matches.subList(offset, Math.min(matches.size(), offset + limit)));
  }

}
