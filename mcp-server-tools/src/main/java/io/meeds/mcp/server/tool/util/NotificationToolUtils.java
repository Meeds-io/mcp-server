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

import java.util.Map;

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

  /** The notification parameter holding the id of the post it is about. */
  static final String           ACTIVITY_ID_PARAMETER   = "activityId";

  private static final Log      LOG                     = ExoLogger.getLogger(NotificationToolUtils.class);

  /**
   * Owner parameter keys used, in order, to resolve the sender username of a
   * notification when {@link NotificationInfo#getFrom()} is blank. Mirrors the
   * social WebNotificationRestEntityBuilder resolution.
   */
  private static final String[] SENDER_OWNER_PARAMETERS = {
    "poster", "username", "profile", "sender", "modifier", "MODIFIER_ID", "SENDER_ID", "request_from", "creator", "creatorId"
  };

  private NotificationToolUtils() {
    // Utils class
  }

  /**
   * Maps a web notification to the model returned to the agent, with no link
   * to the post it names.
   *
   * @param webNotificationService the service rendering the notification's
   *          message
   * @param notification the notification
   * @return the notification model
   */
  public static NotificationModel toNotificationModel(WebNotificationService webNotificationService,
                                                      NotificationInfo notification) {
    return toNotificationModel(webNotificationService, null, notification);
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
   * @return the link, or null when the notification names no post or the
   *         link cannot be built
   */
  static String getActivityUrl(PermanentLinkService permanentLinkService, NotificationInfo notification) {
    Map<String, String> ownerParameters = notification.getOwnerParameter();
    String activityId = ownerParameters == null ? null : ownerParameters.get(ACTIVITY_ID_PARAMETER);
    if (permanentLinkService == null || StringUtils.isBlank(activityId)) {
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

}
