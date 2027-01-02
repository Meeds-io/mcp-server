/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2020 - 2025 Meeds Association contact@meeds.io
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

import static io.meeds.mcp.server.tool.util.McpToolPluginUtils.clampLimit;
import static io.meeds.mcp.server.tool.util.McpToolPluginUtils.MAX_LIMIT;
import static io.meeds.mcp.server.tool.util.McpToolPluginUtils.getInteger;
import static io.meeds.mcp.server.util.McpToolUtils.contentToHtml;
import static io.meeds.mcp.server.util.McpToolUtils.linksToMentions;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.ArrayUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import org.exoplatform.commons.ObjectAlreadyExistsException;
import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.file.services.FileService;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.portal.config.UserPortalConfigService;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.social.attachment.AttachmentService;
import org.exoplatform.social.attachment.model.ObjectAttachmentDetail;
import org.exoplatform.social.attachment.model.ObjectAttachmentList;
import org.exoplatform.social.attachment.model.UploadedAttachmentDetail;
import org.exoplatform.social.common.RealtimeListAccess;
import org.exoplatform.social.core.activity.ActivityFilter;
import org.exoplatform.social.core.activity.ActivityStreamType;
import org.exoplatform.social.core.activity.filter.ActivitySearchFilter;
import org.exoplatform.social.core.activity.model.ActivitySearchResult;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.activity.model.ExoSocialActivityImpl;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.jpa.search.ActivitySearchConnector;
import org.exoplatform.social.core.manager.ActivityManager;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.processor.I18NActivityProcessor;
import org.exoplatform.social.core.profileproperty.ProfilePropertyService;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.social.core.utils.MentionUtils;

import io.meeds.mcp.server.model.ActingIdentity;
import io.meeds.mcp.server.model.ToolRefusalException;
import io.meeds.mcp.server.plugin.McpToolPlugin;
import io.meeds.mcp.server.tool.model.ActivityCollectionModel;
import io.meeds.mcp.server.tool.model.ActivityCommentModel;
import io.meeds.mcp.server.tool.model.ActivityModel;
import io.meeds.mcp.server.tool.model.ActivitySummaryModel;
import io.meeds.mcp.server.tool.model.AttachmentModel;
import io.meeds.mcp.server.tool.model.UserModel;
import io.meeds.mcp.server.tool.model.UsersPageModel;
import io.meeds.mcp.server.tool.model.ViewablePage;
import io.meeds.mcp.server.tool.service.PageTokenService;
import io.meeds.mcp.server.tool.util.ActivityToolUtils;
import io.meeds.mcp.server.tool.util.UploadToolUtils;
import io.meeds.mcp.server.tool.util.UserToolUtils;
import io.meeds.mcp.server.util.McpToolUtils;
import io.meeds.portal.permlink.service.PermanentLinkService;
import io.meeds.social.translation.service.TranslationService;
import io.meeds.social.user.plugin.UserAclPlugin;

import org.exoplatform.upload.UploadService;

import lombok.SneakyThrows;

@Service
public class ActivityMcpTool implements McpToolPlugin {

  private static final Log        LOG                      = ExoLogger.getLogger(ActivityMcpTool.class);

  private static final int        MAX_TO_LOAD              = 100;

  /** How many activities a read limited to one author scans at most. */
  private static final int        MAX_SCANNED_FOR_AUTHOR   = 1000;

  private static final String     ACTIVITY_ACCESS_DENIED   = "Activity with id '%s' isn't accessible for user";

  private static final String     ACTIVITY_NOT_FOUND       =
                                                     "Activity with id '%s' doesn't exists. Use Tool search_activities to find activities by content";

  private static final String     USER_ACCESS_SPACE_DENIED = "User %s can't access Space with id '%s'";

  static final String             ACTIVITY_OBJECT_TYPE     = "activity";

  // a comment's id / metadata object id is the numeric id prefixed with "comment"
  private static final String     COMMENT_ID_PREFIX        = "comment";

  /** Template parameter holding the current text of an edited comment. */
  private static final String     COMMENT_TEMPLATE_PARAM   = "comment";

  private static final String     NOT_SCOPE_SPACE_MEMBER   =
                                                         "User '%s' isn't a member of the space this call is limited to, so the text can't mention them";

  private static final String     SCOPE_UNREADABLE         =
                                                         "The space this call is limited to can't be read, so the text can't mention a user";

  @Autowired
  private PageTokenService        pageTokenService;

  @Autowired
  private ActivityManager         activityManager;

  @Autowired
  private ActivitySearchConnector activitySearchConnector;

  @Autowired
  private SpaceService            spaceService;

  @Autowired
  private TranslationService      translationService;

  @Autowired
  private IdentityManager         identityManager;

  @Autowired
  private ProfilePropertyService  profilePropertyService;

  @Autowired
  private UserACL                 userAcl;

  @Autowired
  private UserPortalConfigService portalConfigService;

  @Autowired
  private PermanentLinkService    permanentLinkService;

  @Autowired
  private I18NActivityProcessor   i18NActivityProcessor;

  @Autowired
  private AttachmentService       attachmentService;

  @Autowired
  private UploadService           uploadService;

  @Autowired
  private FileService             fileService;

  /** The clock the periods are read on; a test sets a fixed one. */
  Clock                           clock = Clock.systemUTC();

  /**
   * Returns the start of a period of days that ends today: midnight of the
   * user's day, that number of days ago, in the user's time zone, the server's
   * when they have none, as the dates a tool returns are (EXO-94298). On a
   * day whose midnight a daylight-saving switch skips, the day's first
   * instant. A change at that very instant is in the period.
   *
   * @param days the number of days to look back
   * @return the instant the period starts
   */
  Instant getSinceStart(long days) {
    TimeZone userTimeZone = McpToolUtils.getUserTimeZone();
    ZoneId zone = userTimeZone == null ? ZoneId.systemDefault() : userTimeZone.toZoneId();
    return LocalDate.now(clock.withZone(zone)).minusDays(days).atStartOfDay(zone).toInstant();
  }

  /**
   * Lists the activities updated since a number of days, reading the stream
   * newest first, by pages of {@link McpToolPlugin#DEFAULT_LIMIT}, and stopping
   * at the first page holding none of them or once {@link #MAX_TO_LOAD}
   * activities were read. When it stops on that bound, it reads the next
   * activity of the stream and says {@code has_more} only when that one
   * exists and is updated since then too. An activity deleted between the
   * listing of its id and its read is skipped, and each activity is read
   * once, so none is listed empty. With an author, it keeps that person's
   * posts only and reads on, up to {@link #MAX_SCANNED_FOR_AUTHOR} activities,
   * until {@link #MAX_TO_LOAD} of them are found, so other people's posts
   * never hide that person's.
   *
   * @param spaceId restrict to one space, or null for every stream the user
   *                  sees
   * @param days    the number of days to look back, from midnight of the
   *                  user's day in their time zone, see {@link #getSinceStart(long)}
   * @param author  the username of the person whose posts to keep, or empty
   *                  for every person
   * @return the activities updated since then, at most {@link #MAX_TO_LOAD}
   * @throws IllegalAccessException  when the user can't view the space
   * @throws ObjectNotFoundException when the space or the author doesn't exist
   */
  @SneakyThrows
  public ActivityCollectionModel getActivitiesSinceDays(Long spaceId, Long days, String author) throws IllegalAccessException, // NOSONAR
                                                                                                ObjectNotFoundException {
    org.exoplatform.services.security.Identity currentUser = getCurrentUserAclIdentity();
    String currentUsername = currentUser.getUserId();
    Identity currentUserIdentity = identityManager.getOrCreateUserIdentity(currentUsername);
    String authorId = getAuthorIdentityId(author);
    ActivityFilter activityFilter = new ActivityFilter();
    if (spaceId != null && spaceId > 0) {
      Space space = spaceService.getSpaceById(spaceId);
      if (space == null) {
        throw new ObjectNotFoundException("Space with id %s doesn't exist. Use get_my_spaces to search for spaces by name".formatted(spaceId));
      } else if (!spaceService.canViewSpace(space, currentUsername)) {
        throw new IllegalAccessException(USER_ACCESS_SPACE_DENIED.formatted(currentUsername, spaceId));
      }
      Identity spaceIdentity = identityManager.getOrCreateSpaceIdentity(space.getPrettyName());
      activityFilter.setStreamType(ActivityStreamType.ANY_SPACE_ACTIVITY);
      activityFilter.setSpaceIdentityId(spaceIdentity.getIdentityId());
    } else {
      activityFilter.setStreamType(ActivityStreamType.ALL_STREAM);
    }
    long sinceTimestamp = getSinceStart(days).toEpochMilli();

    RealtimeListAccess<ExoSocialActivity> listAccess = activityManager.getActivitiesByFilterWithListAccess(currentUserIdentity,
                                                                                                          activityFilter);
    int maxToScan = authorId == null ? MAX_TO_LOAD : MAX_SCANNED_FOR_AUTHOR;
    List<ActivitySummaryModel> result = new ArrayList<>();
    int offset = 0;
    // A read limited to one author scans up to MAX_SCANNED_FOR_AUTHOR
    // activities: it loads them by pages of MAX_LIMIT, not of ten
    int limit = authorId == null ? DEFAULT_LIMIT : MAX_LIMIT;
    while (offset < maxToScan && result.size() < MAX_TO_LOAD) {
      List<String> activityIds = listAccess.loadIdsAsList(offset, limit);
      if (CollectionUtils.isEmpty(activityIds)) {
        break;
      }
      List<ExoSocialActivity> activities = activityIds.stream()
                                                      .map(activityManager::getActivity)
                                                      .filter(Objects::nonNull)
                                                      .filter(a -> getLastChangeTime(a) >= sinceTimestamp)
                                                      .toList();
      if (activities.isEmpty()) {
        break;
      }
      activities.stream()
                .filter(a -> authorId == null || authorId.equals(a.getPosterId()))
                .limit((long) MAX_TO_LOAD - result.size())
                .map(this::toActivitySummaryModel)
                .filter(Objects::nonNull)
                .forEach(result::add);
      offset += limit;
    }
    boolean hasMore = authorId == null ? offset >= MAX_TO_LOAD && hasActivitySince(listAccess, MAX_TO_LOAD, sinceTimestamp)
                                       : result.size() >= MAX_TO_LOAD
                                           || offset >= maxToScan && hasActivitySince(listAccess, maxToScan, sinceTimestamp);
    return new ActivityCollectionModel(result, MAX_TO_LOAD, hasMore, null);
  }

  /**
   * Resolves the person whose posts a read keeps.
   *
   * @param author the username, with or without a leading {@code @}, or empty
   * @return the person's identity id, or null when no author was given
   * @throws ObjectNotFoundException when no user has that username
   */
  private String getAuthorIdentityId(String author) throws ObjectNotFoundException {
    if (StringUtils.isBlank(author)) {
      return null;
    }
    String username = StringUtils.removeStart(author.trim(), "@");
    Identity authorIdentity = identityManager.getOrCreateUserIdentity(username);
    if (authorIdentity == null) {
      throw new ObjectNotFoundException("User '%s' doesn't exist. Use search_users to find a valid username.".formatted(author));
    }
    return authorIdentity.getId();
  }

  /**
   * Tells whether the activity at a position of a stream exists and changed
   * since a time.
   *
   * @param listAccess     the stream
   * @param position       the activity's index in the stream
   * @param sinceTimestamp the time, in milliseconds
   * @return true when the stream holds an activity there, readable and
   *         changed at or after that time
   */
  private boolean hasActivitySince(RealtimeListAccess<ExoSocialActivity> listAccess, int position, long sinceTimestamp) {
    List<String> activityIds = listAccess.loadIdsAsList(position, 1);
    if (CollectionUtils.isEmpty(activityIds)) {
      return false;
    }
    ExoSocialActivity activity = activityManager.getActivity(activityIds.get(0));
    return activity != null && getLastChangeTime(activity) >= sinceTimestamp;
  }

  /**
   * Gives the time an activity last changed: its update time when it has one,
   * its posting time otherwise.
   *
   * @param activity the activity
   * @return the time in milliseconds
   */
  private long getLastChangeTime(ExoSocialActivity activity) {
    Date updated = activity.getUpdated();
    return updated == null ? activity.getPostedTime() : updated.getTime();
  }

  /**
   * Lists a page of the activities of a space, or of every stream the user
   * sees.
   *
   * @param spaceId restrict to one space, or null for every stream the user
   *                  sees
   * @param offset  index of the first activity to retrieve
   * @param limit   maximum number of activities to retrieve, at most
   *                  {@link io.meeds.mcp.server.tool.util.McpToolPluginUtils#MAX_LIMIT}
   * @return the activities, each one with its author and space reduced to
   *         what names them
   * @throws IllegalAccessException  when the user can't view the space
   * @throws ObjectNotFoundException when the space doesn't exist
   */
  @SneakyThrows
  public List<ActivitySummaryModel> getActivities(Long spaceId,
                                           Integer offset,
                                           Integer limit) throws IllegalAccessException, ObjectNotFoundException {
    org.exoplatform.services.security.Identity currentUser = getCurrentUserAclIdentity();
    String currentUsername = currentUser.getUserId();
    Identity currentUserIdentity = identityManager.getOrCreateUserIdentity(currentUsername);
    ActivityFilter activityFilter = new ActivityFilter();
    if (spaceId != null && spaceId > 0) {
      Space space = spaceService.getSpaceById(spaceId);
      if (space == null) {
        throw new ObjectNotFoundException("Space with id %s doesn't exist. Use get_my_spaces to search for spaces by name".formatted(spaceId));
      } else if (!spaceService.canViewSpace(space, currentUsername)) {
        throw new IllegalAccessException(USER_ACCESS_SPACE_DENIED.formatted(currentUsername, spaceId));
      }
      Identity spaceIdentity = identityManager.getOrCreateSpaceIdentity(space.getPrettyName());
      activityFilter.setStreamType(ActivityStreamType.ANY_SPACE_ACTIVITY);
      activityFilter.setSpaceIdentityId(spaceIdentity.getIdentityId());
    } else {
      activityFilter.setStreamType(ActivityStreamType.ALL_STREAM);
    }
    List<String> activityIds = activityManager.getActivitiesByFilterWithListAccess(currentUserIdentity,
                                                                                   activityFilter)
                                              .loadIdsAsList(getInteger(offset, DEFAULT_OFFSET),
                                                             clampLimit(limit, DEFAULT_LIMIT));
    return activityIds.stream()
                      .map(this::toActivitySummaryModel)
                      .filter(Objects::nonNull)
                      .toList();
  }

  /**
   * Lists a page of the activity stream of a user, as the current user sees
   * it.
   *
   * @param username the user whose stream to read, with or without a leading
   *                   {@code @}
   * @param offset   index of the first activity to retrieve
   * @param limit    maximum number of activities to retrieve, at most
   *                   {@link io.meeds.mcp.server.tool.util.McpToolPluginUtils#MAX_LIMIT}
   * @return the activities, each one with its author and space reduced to
   *         what names them
   * @throws ObjectNotFoundException when the user doesn't exist and the caller
   *           is not a guest
   * @throws IllegalAccessException when the caller is a guest
   *           ({@link UserAclPlugin#isGuest}) and no enabled user they may view
   *           with social's user ACL plugin has this username: one answer for
   *           a user that does not exist, is disabled or is refused, so that it
   *           does not tell whether an account exists
   */
  public List<ActivitySummaryModel> getUserActivityStream(String username,
                                                   Integer offset,
                                                   Integer limit) throws ObjectNotFoundException, IllegalAccessException {
    org.exoplatform.services.security.Identity viewer = getCurrentUserAclIdentity();
    String targetUsername = username != null && username.startsWith("@") ? username.substring(1) : username;
    Identity ownerIdentity = identityManager.getOrCreateUserIdentity(targetUsername);
    if (UserAclPlugin.isGuest(viewer)
        && (ownerIdentity == null || !ownerIdentity.isEnable()
            || !userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, ownerIdentity.getRemoteId(), viewer))) {
      throw new IllegalAccessException(UserToolUtils.USER_ACCESS_DENIED.formatted(username));
    }
    if (ownerIdentity == null) {
      throw new ObjectNotFoundException("User '%s' doesn't exist. Use search_users to find a valid username.".formatted(username));
    }
    Identity viewerIdentity = identityManager.getOrCreateUserIdentity(viewer.getUserId());
    // The offset is the raw position in the stream: keep only the entries of
    // the loaded page that the viewer can see
    List<String> activityIds = activityManager.getActivitiesWithListAccess(ownerIdentity, viewerIdentity)
                                              .loadIdsAsList(getInteger(offset, DEFAULT_OFFSET),
                                                             clampLimit(limit, DEFAULT_LIMIT));
    return activityIds.stream()
                      .filter(activityId -> {
                        ExoSocialActivity activity = activityManager.getActivity(activityId);
                        return activity != null && activityManager.isActivityViewable(activity, viewer);
                      })
                      .map(this::toActivitySummaryModel)
                      .filter(Objects::nonNull)
                      .toList();
  }

  public ActivityModel getActivity(long activityId) throws IllegalAccessException, ObjectNotFoundException {
    org.exoplatform.services.security.Identity authenticatedUserIdentity = getCurrentUserAclIdentity();
    ExoSocialActivity activity = activityManager.getActivity(String.valueOf(activityId));
    if (activity == null) {
      throw new ObjectNotFoundException(ACTIVITY_NOT_FOUND.formatted(activityId));
    } else if (!activityManager.isActivityViewable(activity, authenticatedUserIdentity)) {
      throw new IllegalAccessException(ACTIVITY_ACCESS_DENIED.formatted(activityId));
    } else if (activity.isComment()) {
      throw new IllegalAccessException("Activity with id '%s' is a comment. Use get_activity_comment to get an activity comment by its id".formatted(activityId));
    }
    return toActivityModel(activity.getId());
  }

  public ActivityCommentModel getActivityComment(long activityCommentId) throws IllegalAccessException, ObjectNotFoundException {
    org.exoplatform.services.security.Identity authenticatedUserIdentity = getCurrentUserAclIdentity();
    ExoSocialActivity activity = activityManager.getActivity(String.valueOf(activityCommentId));
    if (activity == null) {
      throw new ObjectNotFoundException(ACTIVITY_NOT_FOUND.formatted(activityCommentId));
    } else if (!activityManager.isActivityViewable(activity, authenticatedUserIdentity)) {
      throw new IllegalAccessException(ACTIVITY_ACCESS_DENIED.formatted(activityCommentId));
    } else if (!activity.isComment()) {
      throw new IllegalAccessException("Activity with id '%s' is a comment. Use get_activity_comment to get an activity comment by its id".formatted(activityCommentId));
    }
    return toActivityCommentModel(activity.getId());
  }

  /**
   * Parses a caller-supplied scheduled publication time into epoch milliseconds.
   * An explicit offset or zone is honoured; a bare local date-time such as
   * {@code 2026-08-01T09:00} is resolved in the <b>current user's</b> timezone,
   * which is the wall clock the user reasons about (and the one every date this
   * tool returns is rendered in). Resolving it in the server timezone instead
   * would silently publish at the wrong hour for anyone elsewhere.
   *
   * @param publicationStartTime ISO-8601 date-time, or blank for an immediate post
   * @return the publication time in milliseconds, or null when blank
   */
  private Long parsePublicationStartTime(String publicationStartTime) {
    if (StringUtils.isBlank(publicationStartTime)) {
      return null;
    }
    String value = publicationStartTime.trim();
    try {
      return OffsetDateTime.parse(value).toInstant().toEpochMilli();
    } catch (DateTimeParseException e) { // NOSONAR - fall back to a zone-less value
      try {
        return LocalDateTime.parse(value)
                            .atZone(McpToolUtils.getUserTimeZone().toZoneId())
                            .toInstant()
                            .toEpochMilli();
      } catch (DateTimeParseException e2) { // NOSONAR - reported to the caller below
        throw new IllegalArgumentException(("The scheduled publication time '%s' isn't a valid ISO-8601 date-time. "
            + "Use for instance 2026-08-01T09:00 (interpreted in the user's timezone) "
            + "or 2026-08-01T09:00+02:00.").formatted(publicationStartTime));
      }
    }
  }

  /**
   * Rejects a scheduled publication time that isn't strictly in the future. The
   * social layer raises an i18n message key here, which is meaningless to an LLM,
   * so the check is done up-front with an actionable message instead.
   *
   * @param publicationStartTime publication time in milliseconds, may be null
   */
  private void checkPublicationStartTimeInFuture(Long publicationStartTime) {
    if (publicationStartTime != null && publicationStartTime <= System.currentTimeMillis()) {
      throw new IllegalArgumentException(("The scheduled publication time must be in the future, but '%s' is in the past. "
          + "Pick a later time, or omit it to post immediately.").formatted(McpToolUtils.formatDate(publicationStartTime)));
    }
  }

  /**
   * Posts an activity as the current user, in a space or in the user's stream.
   * In a call limited to a space, a post must not name anyone outside that
   * space: every user the text mentions must be a member or a super manager
   * of it.
   *
   * @param spaceId              the space to post in, or null for the user's
   *                             stream
   * @param htmlContent          the post, in HTML or Markdown
   * @param publicationStartTime the scheduled publication time, or null to post
   *                             now
   * @return the posted activity
   * @throws IllegalAccessException  when the user can't post there, or the text
   *                                 mentions a user outside the space the call
   *                                 is limited to
   * @throws ObjectNotFoundException when the space doesn't exist
   */
  public ActivityModel createActivity(Long spaceId,
                                      String htmlContent,
                                      String publicationStartTime) throws IllegalAccessException, ObjectNotFoundException {
    checkScopeSpaceMembers(() -> mentionedUsers(htmlContent));
    return postActivity(spaceId, htmlContent, publicationStartTime);
  }

  /**
   * Posts an activity as the current user, without the mention check its
   * callers have already run.
   *
   * @param spaceId              the space to post in, or null for the user's
   *                             stream
   * @param htmlContent          the post, in HTML or Markdown
   * @param publicationStartTime the scheduled publication time, or null to post
   *                             now
   * @return the posted activity
   * @throws IllegalAccessException  when the user can't post there
   * @throws ObjectNotFoundException when the space doesn't exist
   */
  private ActivityModel postActivity(Long spaceId,
                                     String htmlContent,
                                     String publicationStartTime) throws IllegalAccessException, ObjectNotFoundException {
    if (StringUtils.isBlank(htmlContent)) {
      throw new IllegalArgumentException("Activity 'content' attribute is mandatory");
    }
    Long scheduledTime = parsePublicationStartTime(publicationStartTime);
    checkPublicationStartTimeInFuture(scheduledTime);
    htmlContent = contentToHtml(htmlContent);
    org.exoplatform.services.security.Identity userIdentity = getCurrentUserAclIdentity();
    String currentUsername = userIdentity.getUserId();
    Identity authenticatedUserIdentity = identityManager.getOrCreateUserIdentity(currentUsername);
    Identity spaceIdentity = null;
    if (spaceId != null && spaceId > 0) {
      Space space = spaceService.getSpaceById(spaceId);
      if (space == null) {
        throw new ObjectNotFoundException("Space with id '%s' doesn't exists. Use get_my_Spaces Tool to search for a space by its name.".formatted(spaceId));
      }
      spaceIdentity = identityManager.getOrCreateSpaceIdentity(space.getPrettyName());
      if (!activityManager.canPostActivityInStream(userIdentity, spaceIdentity)) {
        throw new IllegalAccessException("Current User isn't allowed to post an activity into the Space with id '%s' doesn't exists. Use get_my_Spaces Tool to search for a space by its name.".formatted(spaceId));
      }
    } else if (!activityManager.canPostActivityInStream(userIdentity, authenticatedUserIdentity)) {
      throw new IllegalAccessException("Current User isn't allowed to post an activity without choosing a space.");
    }

    ExoSocialActivity activity = new ExoSocialActivityImpl();
    activity.setTitle(htmlContent);
    activity.setUserId(authenticatedUserIdentity.getId());
    if (scheduledTime != null) {
      // Social hides the activity and defers its lifecycle events (so no
      // notification fires) until the publication job claims it.
      activity.setPublicationStartTime(scheduledTime);
    }
    if (spaceIdentity != null) {
      activityManager.saveActivityNoReturn(spaceIdentity, activity);
    } else {
      activityManager.saveActivityNoReturn(authenticatedUserIdentity, activity);
    }
    return toActivityModel(activity.getId());
  }

  /**
   * Posts an activity carrying an image, as the current user; when the image
   * can't be attached the post is deleted again. In a call limited to a space,
   * every user the text mentions must be a member or a super manager of that
   * space, checked before the image is staged.
   *
   * @param spaceId              the space to post in, or null for the user's
   *                             stream
   * @param htmlContent          the post, in HTML or Markdown
   * @param imageUrl             URL of the image, may be null
   * @param imageBase64          base64 content of the image, may be null
   * @param attachmentObjectType type of the object an existing attachment is
   *                             copied from, may be null
   * @param attachmentObjectId   identifier of the object an existing attachment
   *                             is copied from, may be null
   * @param uploadId             upload id of an image the current user sent
   *                             with start_upload, may be null; consumed by
   *                             the call
   * @param altText              alternative text of the image, may be null
   * @return the posted activity
   * @throws IllegalAccessException  when the user can't post there, or the text
   *                                 mentions a user outside the space the call
   *                                 is limited to
   * @throws ObjectNotFoundException when the space doesn't exist
   */
  public ActivityModel createActivityWithImage(Long spaceId,
                                               String htmlContent,
                                               String imageUrl,
                                               String imageBase64,
                                               String attachmentObjectType,
                                               String attachmentObjectId,
                                               String uploadId,
                                               String altText) throws IllegalAccessException, ObjectNotFoundException {
    UploadToolUtils.ImageSource source = new UploadToolUtils.ImageSource(imageUrl,
                                                                         imageBase64,
                                                                         attachmentObjectType,
                                                                         attachmentObjectId,
                                                                         uploadId);
    if (hasNoImageSource(source)) {
      throw new IllegalArgumentException("Provide an image via attachment_object_id, image_url, upload_id or image_base64. To post without an image, use create_activity.");
    }
    checkScopeSpaceMembers(() -> mentionedUsers(htmlContent));
    String stagedUploadId = resolveImageUploadId(source);
    ActivityModel model;
    try {
      model = postActivity(spaceId, htmlContent, null);
    } catch (IllegalAccessException e) {
      UploadToolUtils.release(uploadService, stagedUploadId);
      throw new IllegalAccessException(withConsumedUploadHint(e.getMessage(), source));
    } catch (ObjectNotFoundException e) {
      UploadToolUtils.release(uploadService, stagedUploadId);
      throw new ObjectNotFoundException(withConsumedUploadHint(e.getMessage(), source));
    } catch (RuntimeException e) {
      UploadToolUtils.release(uploadService, stagedUploadId);
      throw e;
    }
    try {
      attachUploadToObject(ACTIVITY_OBJECT_TYPE, String.valueOf(model.id()), stagedUploadId, altText);
    } catch (RuntimeException e) {
      deleteActivityQuietly(String.valueOf(model.id()));
      throw new IllegalStateException("The image could not be attached, so the post was not created: " + e.getMessage()
          + ". Nothing was posted; retry create_activity_with_image.", e);
    }
    return toActivityModel(String.valueOf(model.id()));
  }

  /**
   * Attaches an image to an activity the current user may edit.
   *
   * @param activityId           identifier of the activity
   * @param imageUrl             URL of the image, may be null
   * @param imageBase64          base64 content of the image, may be null
   * @param attachmentObjectType type of the object an existing attachment is
   *                             copied from, may be null
   * @param attachmentObjectId   identifier of the object an existing attachment
   *                             is copied from, may be null
   * @param uploadId             upload id of an image the current user sent
   *                             with start_upload, may be null; consumed by
   *                             the call
   * @param altText              alternative text of the image, may be null
   * @return the updated activity
   * @throws IllegalAccessException  when the user can't edit the activity, or
   *                                 read the attachment
   * @throws ObjectNotFoundException when the activity, the attachment or the
   *                                 upload doesn't exist
   */
  public ActivityModel attachImageToActivity(long activityId,
                                            String imageUrl,
                                            String imageBase64,
                                            String attachmentObjectType,
                                            String attachmentObjectId,
                                            String uploadId,
                                            String altText) throws IllegalAccessException, ObjectNotFoundException {
    org.exoplatform.services.security.Identity userIdentity = getCurrentUserAclIdentity();
    ExoSocialActivity activity = activityManager.getActivity(String.valueOf(activityId));
    if (activity == null) {
      throw new ObjectNotFoundException(ACTIVITY_NOT_FOUND.formatted(activityId));
    }
    if (!activityManager.isActivityEditable(activity, userIdentity)) {
      throw new IllegalAccessException("Activity with id '%s' can't be edited by current user".formatted(activityId));
    }
    String stagedUploadId = resolveImageUploadId(new UploadToolUtils.ImageSource(imageUrl,
                                                                                 imageBase64,
                                                                                 attachmentObjectType,
                                                                                 attachmentObjectId,
                                                                                 uploadId));
    attachUploadToObject(ACTIVITY_OBJECT_TYPE, String.valueOf(activityId), stagedUploadId, altText);
    return toActivityModel(String.valueOf(activityId));
  }

  /**
   * Resolves the image from exactly one source — a public URL, base64 bytes, an
   * existing platform attachment (by object type + id), or a file the current
   * user uploaded with start_upload — and stages it under a new upload id. The
   * attachment and the upload are read <b>as the current user</b>, so the
   * attachment's ACL and the upload's owner are enforced; the user's upload is
   * consumed.
   *
   * @param source the one source of the image
   * @return the upload id the image is staged under, released by
   *         {@link #attachUploadToObject}
   * @throws IllegalAccessException  when the user can't read the attachment
   * @throws ObjectNotFoundException when the attachment or the upload doesn't
   *                                 exist
   */
  private String resolveImageUploadId(UploadToolUtils.ImageSource source) throws IllegalAccessException,
                                                                          ObjectNotFoundException {
    UploadToolUtils.FetchedContent image = UploadToolUtils.resolveImage(attachmentService,
                                                                      fileService,
                                                                      uploadService,
                                                                      getCurrentUserAclIdentity(),
                                                                      source,
                                                                      UploadToolUtils.DEFAULT_MAX_BYTES);
    return UploadToolUtils.materialize(uploadService, image.bytes(), image.fileName(), image.mimeType());
  }

  /**
   * @param source an image source
   * @return true when it names no image at all: no attachment, URL, upload id
   *         or base64
   */
  private static boolean hasNoImageSource(UploadToolUtils.ImageSource source) {
    return StringUtils.isAllBlank(source.attachmentObjectId(), source.imageUrl(), source.uploadId(), source.imageBase64());
  }

  /**
   * Adds to a refusal met after the image was read that the user's upload, if
   * the image came from one, is spent: the image is read before the post is
   * written, and reading an upload consumes it.
   *
   * @param message the refusal's message
   * @param source the image source of the call
   * @return the message, with the hint when the source is an upload id
   */
  private static String withConsumedUploadHint(String message, UploadToolUtils.ImageSource source) {
    return StringUtils.isBlank(source.uploadId()) ? message
                                                   : message + " The upload_id was consumed: call start_upload again, run its "
                                                       + "curl command, then retry with the new upload_id.";
  }

  private void attachUploadToObject(String objectType, String objectId, String uploadId, String altText) {
    org.exoplatform.services.security.Identity userIdentity = getCurrentUserAclIdentity();
    long userIdentityId = Long.parseLong(identityManager.getOrCreateUserIdentity(userIdentity.getUserId()).getId());
    try {
      UploadedAttachmentDetail detail = new UploadedAttachmentDetail(uploadService.getUploadResource(uploadId));
      if (StringUtils.isNotBlank(altText)) {
        detail.setAltText(altText);
      }
      attachmentService.saveAttachment(detail, objectType, objectId, null, userIdentityId);
    } catch (IOException | ObjectAlreadyExistsException | ObjectNotFoundException e) {
      throw new IllegalStateException("Could not attach the image: " + e.getMessage(), e);
    } finally {
      UploadToolUtils.release(uploadService, uploadId);
    }
  }

  /**
   * @param htmlContent a post or a comment, in HTML or Markdown
   * @return the users the text mentions, read from the HTML it is stored as,
   *         with the parser the mention notifications use; none for a blank
   *         text
   */
  private static Collection<String> mentionedUsers(String htmlContent) {
    return StringUtils.isBlank(htmlContent) ? List.of() : MentionUtils.getMentionedUsernames(contentToHtml(htmlContent));
  }

  /**
   * Gives the users the stored text of a post or a comment mentions. The text
   * it is read with doesn't tell them: a link anyone can write looks the same
   * as a mention there. Neither do the people Social saved as mentioned, which
   * count those of the comments of a post.
   *
   * @param activityId the post or the comment
   * @return the identity ids of these users
   */
  private Set<String> getMentionedUserIds(long activityId) {
    return activityManager.getMentionedUsernames(String.valueOf(activityId))
                          .stream()
                          .map(this::getUserIdentityId)
                          .filter(Objects::nonNull)
                          .collect(Collectors.toSet());
  }

  /**
   * @param username a user, in any case the platform finds them with
   * @return the id of their identity, null when there is none
   */
  private String getUserIdentityId(String username) {
    Identity identity = identityManager.getOrCreateUserIdentity(username);
    return identity == null ? null : identity.getId();
  }

  /**
   * @param mentionedUserIds the identity ids of the users the stored text of a
   *                         post or a comment mentions, before its edit
   * @param htmlContent      its new text, in HTML or Markdown
   * @return the users the new text mentions and the stored one doesn't
   */
  private Collection<String> newlyMentionedUsers(Set<String> mentionedUserIds, String htmlContent) {
    return mentionedUsers(htmlContent).stream()
                                      .filter(username -> !isMentioned(mentionedUserIds, username))
                                      .toList();
  }

  /**
   * @param mentionedUserIds the identity ids of the users a text mentions
   * @param username         a user
   * @return true when the user is one of them
   */
  private boolean isMentioned(Set<String> mentionedUserIds, String username) {
    String identityId = getUserIdentityId(username);
    return identityId != null && mentionedUserIds.contains(identityId);
  }

  /**
   * Puts the mentions back in the texts of a post or a comment that was read
   * with their links, so that saving it for another change keeps them.
   *
   * @param activity         the post or the comment, as it was read
   * @param mentionedUserIds the identity ids of the users its stored text
   *                         mentions
   */
  private void restoreMentions(ExoSocialActivity activity, Set<String> mentionedUserIds) {
    Predicate<String> mentioned = username -> isMentioned(mentionedUserIds, username);
    activity.setTitle(linksToMentions(activity.getTitle(), mentioned));
    activity.setBody(linksToMentions(activity.getBody(), mentioned));
    if (activity.getTemplateParams() != null) {
      Map<String, String> templateParams = new HashMap<>(activity.getTemplateParams());
      templateParams.replaceAll((name, value) -> linksToMentions(value, mentioned));
      activity.setTemplateParams(templateParams);
    }
  }

  /**
   * @return the space the current call is limited to, null when it isn't
   * @throws IllegalStateException when the call's identity can't be read
   */
  protected Long getScopeSpaceId() {
    ActingIdentity identity = McpToolUtils.getCurrentActingIdentity();
    return identity == null ? null : identity.spaceScope();
  }

  /**
   * Checks the users a text written in a call limited to a space mentions are
   * members, or super managers, of that space: a post or a comment of such a
   * call must not name anyone outside the space, and the space scope reads the
   * space of the post only, not the people its text names. The scope is read
   * once, the mentions only for a limited call, and the space only when
   * someone is mentioned. Role mentions resolve to the post's space and are
   * not users here. A call that isn't limited is not checked; one whose
   * identity can't be read is refused when its text mentions someone.
   *
   * @param people the users the text mentions, read only for a limited call
   * @throws IllegalAccessException when the call is limited to a space one of
   *           them is neither a member nor a super manager of, or its identity
   *           can't be read and the text mentions someone
   */
  private void checkScopeSpaceMembers(Supplier<Collection<String>> people) throws IllegalAccessException {
    Long spaceId;
    try {
      spaceId = getScopeSpaceId();
    } catch (IllegalStateException e) {
      if (people.get().isEmpty()) {
        return;
      }
      throw new IllegalAccessException(SCOPE_UNREADABLE);
    }
    if (spaceId == null) {
      return;
    }
    Collection<String> usernames = people.get();
    if (usernames.isEmpty()) {
      return;
    }
    Space space = spaceService.getSpaceById(spaceId);
    for (String username : usernames) {
      if (space == null || !(spaceService.isMember(space, username) || spaceService.isSuperManager(space, username))) {
        throw new IllegalAccessException(NOT_SCOPE_SPACE_MEMBER.formatted(username));
      }
    }
  }

  // Best-effort compensating delete used when an activity/comment was just created but its
  // image attachment then failed: without this, the post would stay live with no image and a
  // retry would create a duplicate (see create_activity_with_image / create_activity_comment_with_image).
  private void deleteActivityQuietly(String activityId) {
    try {
      ExoSocialActivity activity = activityManager.getActivity(activityId);
      if (activity != null) {
        activityManager.deleteActivity(activity);
      }
    } catch (RuntimeException e) {
      LOG.warn("Could not roll back activity {} after a failed image attachment", activityId, e);
    }
  }

  /**
   * Changes the text of an activity the current user can edit, or the
   * publication time of one still scheduled. In a call limited to a space,
   * the new text must not name anyone more outside that space: every user it
   * mentions and the stored text doesn't must be a member or a super manager
   * of it. A text that isn't changed keeps its mentions.
   *
   * @param activityId           the activity
   * @param htmlContent          the new text, in HTML or Markdown, or blank to
   *                             keep it
   * @param publicationStartTime the new publication time of a scheduled
   *                             activity, or blank to keep it
   * @return the updated activity
   * @throws IllegalAccessException  when the user can't edit the activity, or
   *                                 the new text adds the mention of a user
   *                                 outside the space the call is limited to
   * @throws ObjectNotFoundException when the activity doesn't exist
   */
  public ActivityModel updateActivity(long activityId,
                                      String htmlContent,
                                      String publicationStartTime) throws IllegalAccessException, ObjectNotFoundException {
    if (StringUtils.isBlank(htmlContent) && StringUtils.isBlank(publicationStartTime)) {
      throw new IllegalArgumentException("Nothing to update: provide a new 'html_content', a new 'publication_start_time', or both.");
    }
    org.exoplatform.services.security.Identity authenticatedUserIdentity = getCurrentUserAclIdentity();
    ExoSocialActivity activity = activityManager.getActivity(String.valueOf(activityId));
    if (activity == null) {
      throw new ObjectNotFoundException(ACTIVITY_NOT_FOUND.formatted(activityId));
    } else if (!activityManager.isActivityEditable(activity, authenticatedUserIdentity)) {
      throw new IllegalAccessException("Activity with id '%s' can't be edited by current user".formatted(activityId));
    }
    Set<String> mentionedUserIds = getMentionedUserIds(activityId);
    checkScopeSpaceMembers(() -> newlyMentionedUsers(mentionedUserIds, htmlContent));
    Long scheduledTime = parsePublicationStartTime(publicationStartTime);
    if (scheduledTime != null) {
      if (activity.getPublicationStartTime() == null) {
        // Social forbids adding a publication time to an already posted activity
        throw new IllegalArgumentException(("Activity with id '%s' is already published, so it can't be rescheduled. "
            + "A publication time can only be changed while the post is still scheduled.").formatted(activityId));
      }
      checkPublicationStartTimeInFuture(scheduledTime);
      activity.setPublicationStartTime(scheduledTime);
    }
    restoreMentions(activity, mentionedUserIds);
    if (StringUtils.isNotBlank(htmlContent)) {
      activity.setTitle(contentToHtml(htmlContent));
    }
    activity.setUpdated(System.currentTimeMillis());
    activityManager.updateActivity(activity, true);
    return toActivityModel(activity.getId());
  }

  /**
   * Lists the activities the current user has scheduled but not yet published.
   * These are deliberately absent from streams and from search_activities, so
   * this is their only discovery path.
   *
   * @param spaceId restrict to one space, or null for every space the user sees
   * @param offset  index of the first activity to retrieve
   * @param limit   maximum number of activities to retrieve
   * @return the list of pending scheduled activities, soonest first
   */
  public List<ActivitySummaryModel> getScheduledActivities(Long spaceId,
                                                    Integer offset,
                                                    Integer limit) throws IllegalAccessException, ObjectNotFoundException {
    org.exoplatform.services.security.Identity currentUser = getCurrentUserAclIdentity();
    String currentUsername = currentUser.getUserId();
    Identity currentUserIdentity = identityManager.getOrCreateUserIdentity(currentUsername);
    ActivityFilter activityFilter = new ActivityFilter();
    // The storage layer applies the ACL for this stream type: space content
    // writers see everyone's scheduled posts, other members only their own.
    activityFilter.setStreamType(ActivityStreamType.SCHEDULED_STREAM);
    if (spaceId != null && spaceId > 0) {
      Space space = spaceService.getSpaceById(spaceId);
      if (space == null) {
        throw new ObjectNotFoundException("Space with id %s doesn't exist. Use get_my_spaces to search for spaces by name".formatted(spaceId));
      } else if (!spaceService.canViewSpace(space, currentUsername)) {
        throw new IllegalAccessException(USER_ACCESS_SPACE_DENIED.formatted(currentUsername, spaceId));
      }
      Identity spaceIdentity = identityManager.getOrCreateSpaceIdentity(space.getPrettyName());
      activityFilter.setSpaceIdentityId(spaceIdentity.getIdentityId());
    }
    List<String> activityIds = activityManager.getActivitiesByFilterWithListAccess(currentUserIdentity,
                                                                                   activityFilter)
                                              .loadIdsAsList(getInteger(offset, DEFAULT_OFFSET),
                                                             clampLimit(limit, DEFAULT_LIMIT));
    return activityIds.stream()
                      .map(this::toActivitySummaryModel)
                      .filter(Objects::nonNull)
                      .toList();
  }

  /**
   * Publishes a scheduled activity immediately instead of waiting for its
   * publication time. Publication is idempotent on the social side: publishing
   * an already published activity simply returns its current state.
   *
   * @param activityId id of the scheduled activity to publish now
   * @return the published activity
   */
  public ActivityModel publishScheduledActivityNow(long activityId) throws IllegalAccessException, ObjectNotFoundException {
    org.exoplatform.services.security.Identity authenticatedUserIdentity = getCurrentUserAclIdentity();
    ExoSocialActivity activity = activityManager.getActivity(String.valueOf(activityId));
    if (activity == null) {
      throw new ObjectNotFoundException(ACTIVITY_NOT_FOUND.formatted(activityId));
    } else if (!activityManager.isActivityEditable(activity, authenticatedUserIdentity)) {
      // publishScheduledActivity performs no ACL check of its own, so the
      // caller has to enforce it here, exactly as the REST layer does
      throw new IllegalAccessException("Activity with id '%s' can't be published by current user".formatted(activityId));
    } else if (activity.getPublicationStartTime() == null) {
      throw new IllegalArgumentException("Activity with id '%s' isn't a pending scheduled post, so it can't be published.".formatted(activityId));
    }
    activityManager.publishScheduledActivity(String.valueOf(activityId));
    return toActivityModel(String.valueOf(activityId));
  }

  public void deleteActivity(long activityId) throws IllegalAccessException, ObjectNotFoundException {
    org.exoplatform.services.security.Identity authenticatedUserIdentity = getCurrentUserAclIdentity();
    ExoSocialActivity activity = activityManager.getActivity(String.valueOf(activityId));
    if (activity == null) {
      throw new ObjectNotFoundException(ACTIVITY_NOT_FOUND.formatted(activityId));
    } else if (!activityManager.isActivityDeletable(activity, authenticatedUserIdentity)) {
      throw new IllegalAccessException("Activity with id '%s' can't be deleted by current user".formatted(activityId));
    }
    activityManager.deleteActivity(activity);
  }

  /**
   * Pins an activity to its space stream as the current user. The activity must
   * be viewable by the user before the pin permission is even evaluated, as the
   * REST layer does.
   *
   * @param activityId identifier of the activity to pin
   * @return the activity as stored after the pin, so that the caller reports
   *         the post it acted on and its pinned state rather than assuming them
   * @throws IllegalAccessException  when the activity isn't viewable by the
   *                                 current user or the user can't pin it
   * @throws ObjectNotFoundException when the activity doesn't exist
   */
  public ActivityModel pinActivity(long activityId) throws IllegalAccessException, ObjectNotFoundException {
    org.exoplatform.services.security.Identity authenticatedUserIdentity = getCurrentUserAclIdentity();
    Identity currentUserIdentity = identityManager.getOrCreateUserIdentity(authenticatedUserIdentity.getUserId());
    ExoSocialActivity activity = activityManager.getActivity(String.valueOf(activityId));
    if (activity == null) {
      throw new ObjectNotFoundException(ACTIVITY_NOT_FOUND.formatted(activityId));
    } else if (!activityManager.isActivityViewable(activity, authenticatedUserIdentity)) {
      throw new IllegalAccessException(ACTIVITY_ACCESS_DENIED.formatted(activityId));
    } else if (!activityManager.canPinActivity(activity, currentUserIdentity)) {
      throw new IllegalAccessException("Activity with id '%s' can't be pinned by current user".formatted(activityId));
    }
    activityManager.pinActivity(activity.getId(), currentUserIdentity.getId());
    return toActivityModel(activity.getId());
  }

  /**
   * Unpins an activity from its space stream as the current user. The activity
   * must be viewable by the user before the pin permission is even evaluated,
   * as the REST layer does.
   *
   * @param activityId identifier of the activity to unpin
   * @return the activity as stored after the unpin, so that the caller reports
   *         the post it acted on and its pinned state rather than assuming them
   * @throws IllegalAccessException  when the activity isn't viewable by the
   *                                 current user or the user can't unpin it
   * @throws ObjectNotFoundException when the activity doesn't exist
   */
  public ActivityModel unpinActivity(long activityId) throws IllegalAccessException, ObjectNotFoundException {
    org.exoplatform.services.security.Identity authenticatedUserIdentity = getCurrentUserAclIdentity();
    Identity currentUserIdentity = identityManager.getOrCreateUserIdentity(authenticatedUserIdentity.getUserId());
    ExoSocialActivity activity = activityManager.getActivity(String.valueOf(activityId));
    if (activity == null) {
      throw new ObjectNotFoundException(ACTIVITY_NOT_FOUND.formatted(activityId));
    } else if (!activityManager.isActivityViewable(activity, authenticatedUserIdentity)) {
      throw new IllegalAccessException(ACTIVITY_ACCESS_DENIED.formatted(activityId));
    } else if (!activityManager.canPinActivity(activity, currentUserIdentity)) {
      throw new IllegalAccessException("Activity with id '%s' can't be pinned by current user".formatted(activityId));
    }
    activityManager.unpinActivity(activity.getId());
    return toActivityModel(activity.getId());
  }

  /**
   * Reads the discussion under an activity as the current user: its top-level
   * comments and the replies threaded under them, in thread order. Social
   * places every reply right after the comment it answers and the reply
   * carries that comment as {@code parentCommentId}, so a flat list keeps the
   * thread structure visible; a top-level comment has no
   * {@code parentCommentId}. Social threads one level deep, so a reply is
   * always the child of a top-level comment.
   * <p>
   * {@code offset} and {@code limit} page the top-level comments only: each
   * page carries the replies of the comments it holds, so the number of rows
   * returned can exceed {@code limit}.
   * <p>
   * With {@code newestFirst}, the pages start from the most recent top-level
   * comments, and the rows of a page are in posting order, the most recent
   * first, a reply apart from its parent: the first rows are the page's
   * latest comments, whatever thread they are in (EXO-98780).
   *
   * @param activityId identifier of the activity (post) whose thread is read
   * @param offset index of the first top-level comment, defaults to
   *          {@link #DEFAULT_OFFSET}
   * @param limit number of top-level comments per page, defaults to
   *          {@link #DEFAULT_LIMIT}
   * @param newestFirst true for the most recent comments first, null or false
   *          for the thread order, the oldest first
   * @return the comments of the page with their replies, in thread order, or
   *         the most recent first
   * @throws IllegalAccessException when the current user can't view the
   *           activity
   * @throws ObjectNotFoundException when no activity has that identifier
   */
  public List<ActivityCommentModel> getActivityComments(long activityId,
                                                        Integer offset,
                                                        Integer limit,
                                                        Boolean newestFirst) throws IllegalAccessException,
                                                                             ObjectNotFoundException {
    boolean latestFirst = Boolean.TRUE.equals(newestFirst);
    org.exoplatform.services.security.Identity authenticatedUserIdentity = getCurrentUserAclIdentity();
    ExoSocialActivity activity = activityManager.getActivity(String.valueOf(activityId));
    if (activity == null) {
      throw new ObjectNotFoundException(ACTIVITY_NOT_FOUND.formatted(activityId));
    } else if (!activityManager.isActivityViewable(activity, authenticatedUserIdentity)) {
      throw new IllegalAccessException(ACTIVITY_ACCESS_DENIED.formatted(activityId));
    }
    // loadSubComments = true: the replies of the page's comments come along,
    // each one right after its parent (Social's CommentComparator)
    ExoSocialActivity[] comments = activityManager.getCommentsWithListAccess(activity, true, latestFirst)
                                                  .load(getInteger(offset, DEFAULT_OFFSET), clampLimit(limit, DEFAULT_LIMIT));
    if (comments != null && latestFirst) {
      // Social keeps each thread together, even the latest first: a late reply
      // to an older comment would come after the comments posted before it
      Arrays.sort(comments, Comparator.comparing(ExoSocialActivity::getPostedTime, Comparator.reverseOrder()));
    }
    return comments == null ? Collections.emptyList() :
                            Stream.of(comments)
                                  .map(ExoSocialActivity::getId)
                                  .map(this::toActivityCommentModel)
                                  .toList();
  }

  /**
   * Posts a comment on an activity as the current user. With a
   * {@code parentCommentId} the comment is posted as a threaded reply to that
   * comment, exactly as the "Reply" action of the activity stream does; without
   * one it is a top-level comment, as before this parameter existed. The ACL
   * check is the activity's own view check in both cases: a reply is a comment
   * of the same activity and inherits its visibility, so no second check is
   * needed and none is added. The text is rendered from Markdown to HTML, as
   * a post's is, unless it contains one of the markers
   * {@link io.meeds.mcp.server.util.McpToolUtils#markdownToHtml} reads as
   * "already HTML" ({@code <p>}, {@code <ul>}, {@code <li>}, {@code <div>},
   * {@code <img }). Any other text is rendered as CommonMark, which keeps raw
   * HTML as written and leaves Markdown inside a raw HTML block unrendered.
   * In a call limited to a space, a comment must not name anyone outside that
   * space: every user the rendered comment mentions must be a member or a
   * super manager of it. The mentions are read from the HTML that is saved,
   * as Social reads them, so Markdown around a mention ({@code **@user**})
   * cannot hide it from the check.
   *
   * @param activityId      identifier of the activity to comment on
   * @param comment         comment text, Markdown or HTML
   * @param parentCommentId identifier of the comment to reply to, or null for a
   *                        top-level comment
   * @return the created comment
   * @throws IllegalAccessException  when the activity isn't viewable by the
   *                                 current user, or the comment mentions a
   *                                 user outside the space the call is
   *                                 limited to
   * @throws ObjectNotFoundException when the activity or the parent comment
   *                                 doesn't exist
   */
  public ActivityCommentModel createActivityComment(long activityId,
                                                    String comment,
                                                    Long parentCommentId) throws IllegalAccessException,
                                                                          ObjectNotFoundException {
    checkScopeSpaceMembers(() -> mentionedUsers(comment));
    return saveActivityComment(activityId, comment, parentCommentId);
  }

  /**
   * Posts a comment, or a threaded reply, as the current user, without the
   * mention check its callers have already run. The text is rendered from
   * Markdown to HTML as {@link #createActivityComment} describes.
   *
   * @param activityId      identifier of the activity to comment on
   * @param comment         comment text, Markdown or HTML
   * @param parentCommentId identifier of the comment to reply to, or null for a
   *                        top-level comment
   * @return the created comment
   * @throws IllegalAccessException  when the activity isn't viewable by the
   *                                 current user
   * @throws ObjectNotFoundException when the activity or the parent comment
   *                                 doesn't exist
   */
  private ActivityCommentModel saveActivityComment(long activityId,
                                                   String comment,
                                                   Long parentCommentId) throws IllegalAccessException,
                                                                         ObjectNotFoundException {
    org.exoplatform.services.security.Identity authenticatedUserIdentity = getCurrentUserAclIdentity();
    ExoSocialActivity activity = activityManager.getActivity(String.valueOf(activityId));
    if (activity == null) {
      throw new ObjectNotFoundException(ACTIVITY_NOT_FOUND.formatted(activityId));
    } else if (!activityManager.isActivityViewable(activity, authenticatedUserIdentity)) {
      throw new IllegalAccessException(ACTIVITY_ACCESS_DENIED.formatted(activityId));
    }
    ExoSocialActivity parentComment = getParentComment(activityId, parentCommentId);

    String authenticatedUser = authenticatedUserIdentity.getUserId();
    Identity currentUserIdentity = identityManager.getOrCreateUserIdentity(authenticatedUser);

    ExoSocialActivity commentActivity = new ExoSocialActivityImpl();
    commentActivity.setTitle(contentToHtml(comment));
    commentActivity.setPosterId(currentUserIdentity.getId());
    commentActivity.setUserId(currentUserIdentity.getId());
    if (parentComment != null) {
      // Social threads one level deep: the stream's Reply action answers a reply
      // under the reply's own parent, and the comments drawer only lists the
      // sub-comments of a top-level comment. Follow it, or the reply is stored
      // under a reply and never displayed.
      commentActivity.setParentCommentId(StringUtils.defaultIfBlank(parentComment.getParentCommentId(),
                                                                    parentComment.getId()));
    }
    activityManager.saveComment(activity, commentActivity);
    return toActivityCommentModel(commentActivity.getId());
  }

  /**
   * Resolves the comment a reply answers and checks it belongs to the activity
   * the reply is posted on. Social performs no such check: the storage attaches
   * the new comment under whatever parent id it is given, so a parent from
   * another activity would silently thread the reply into a stream the caller
   * never named. The two objects exist; the target activity is visible, the parent
   * comment's visibility is not checked; what is wrong is the pair of
   * parameters, hence an {@link IllegalArgumentException} (400) that never
   * names the comment's own activity, which the caller may not be allowed to
   * see, not a 404 that would make the model believe the comment doesn't exist.
   *
   * @param activityId      identifier of the activity being commented on
   * @param parentCommentId identifier of the comment to reply to, may be null
   * @return the parent comment, or null when no parent was given
   * @throws ObjectNotFoundException when no comment has the given id
   */
  private ExoSocialActivity getParentComment(long activityId, Long parentCommentId) throws ObjectNotFoundException {
    if (parentCommentId == null) {
      return null;
    }
    ExoSocialActivity parentComment = activityManager.getActivity(COMMENT_ID_PREFIX + parentCommentId);
    if (parentComment == null || !parentComment.isComment()) {
      throw new ObjectNotFoundException("No activity comment found with id '%s'. Use get_activity_comments to list comment ids.".formatted(parentCommentId));
    } else if (!StringUtils.equals(parentComment.getParentId(), String.valueOf(activityId))) {
      // the message never names the comment's actual activity: the caller may not be allowed to see it
      throw new IllegalArgumentException(("Comment with id '%s' can't be the parent: the parent comment "
          + "does not belong to this activity ('%s'). Use get_activity_comment to read the comment's activity_id, if you can "
          + "view it, and pass that activity_id.").formatted(parentCommentId, activityId));
    }
    return parentComment;
  }

  /**
   * Posts a top-level comment carrying an image, as the current user. The
   * comment is created through {@link #createActivityComment} without a parent,
   * then the image is attached to it; when the attachment fails the comment is
   * deleted again so nothing half-posted remains.
   *
   * @param activityId           identifier of the activity to comment on
   * @param comment              comment text, Markdown or HTML
   * @param imageUrl             URL of the image to attach, may be null
   * @param imageBase64          base64 content of the image to attach, may be null
   * @param attachmentObjectType type of the object an existing attachment is
   *                             copied from, may be null
   * @param attachmentObjectId   identifier of the object an existing attachment
   *                             is copied from, may be null
   * @param uploadId             upload id of an image the current user sent
   *                             with start_upload, may be null; consumed by
   *                             the call
   * @param altText              alternative text of the image, may be null
   * @return the created comment
   * @throws IllegalAccessException  when the activity isn't viewable by the
   *                                 current user, or the comment mentions a
   *                                 user outside the space the call is
   *                                 limited to (checked before the image is
   *                                 staged)
   * @throws ObjectNotFoundException when the activity doesn't exist
   */
  public ActivityCommentModel createActivityCommentWithImage(long activityId,
                                                             String comment,
                                                             String imageUrl,
                                                             String imageBase64,
                                                             String attachmentObjectType,
                                                             String attachmentObjectId,
                                                             String uploadId,
                                                             String altText) throws IllegalAccessException,
                                                                             ObjectNotFoundException {
    UploadToolUtils.ImageSource source = new UploadToolUtils.ImageSource(imageUrl,
                                                                         imageBase64,
                                                                         attachmentObjectType,
                                                                         attachmentObjectId,
                                                                         uploadId);
    if (hasNoImageSource(source)) {
      throw new IllegalArgumentException("Provide an image via attachment_object_id, image_url, upload_id or image_base64. To comment without an image, use create_activity_comment.");
    }
    checkScopeSpaceMembers(() -> mentionedUsers(comment));
    String stagedUploadId = resolveImageUploadId(source);
    ActivityCommentModel model;
    try {
      model = saveActivityComment(activityId, comment, null);
    } catch (IllegalAccessException e) {
      UploadToolUtils.release(uploadService, stagedUploadId);
      throw new IllegalAccessException(withConsumedUploadHint(e.getMessage(), source));
    } catch (ObjectNotFoundException e) {
      UploadToolUtils.release(uploadService, stagedUploadId);
      throw new ObjectNotFoundException(withConsumedUploadHint(e.getMessage(), source));
    } catch (RuntimeException e) {
      UploadToolUtils.release(uploadService, stagedUploadId);
      throw e;
    }
    // a comment is itself an activity; its attachment uses object type "activity" with the
    // comment's *prefixed* id ("comment<id>"), which is the metadata object id the comment renders from
    String commentActivityId = COMMENT_ID_PREFIX + model.id();
    try {
      attachUploadToObject(ACTIVITY_OBJECT_TYPE, commentActivityId, stagedUploadId, altText);
    } catch (RuntimeException e) {
      deleteActivityQuietly(commentActivityId);
      throw new IllegalStateException("The image could not be attached, so the comment was not created: " + e.getMessage()
          + ". Nothing was posted; retry create_activity_comment_with_image.", e);
    }
    return toActivityCommentModel(commentActivityId);
  }

  /**
   * Attaches an image to an activity comment the current user may edit.
   *
   * @param commentId            identifier of the comment, without its
   *                             "comment" prefix
   * @param imageUrl             URL of the image, may be null
   * @param imageBase64          base64 content of the image, may be null
   * @param attachmentObjectType type of the object an existing attachment is
   *                             copied from, may be null
   * @param attachmentObjectId   identifier of the object an existing attachment
   *                             is copied from, may be null
   * @param uploadId             upload id of an image the current user sent
   *                             with start_upload, may be null; consumed by
   *                             the call
   * @param altText              alternative text of the image, may be null
   * @return the updated comment
   * @throws IllegalAccessException  when the user can't edit the comment, or
   *                                 read the attachment
   * @throws ObjectNotFoundException when the comment, the attachment or the
   *                                 upload doesn't exist
   */
  public ActivityCommentModel attachImageToComment(long commentId,
                                                   String imageUrl,
                                                   String imageBase64,
                                                   String attachmentObjectType,
                                                   String attachmentObjectId,
                                                   String uploadId,
                                                   String altText) throws IllegalAccessException, ObjectNotFoundException {
    org.exoplatform.services.security.Identity userIdentity = getCurrentUserAclIdentity();
    // comments are looked up / keyed by their prefixed id ("comment<id>")
    String commentActivityId = COMMENT_ID_PREFIX + commentId;
    ExoSocialActivity comment = activityManager.getActivity(commentActivityId);
    if (comment == null || !comment.isComment()) {
      throw new ObjectNotFoundException("No activity comment found with id '%s'. Use get_activity_comments to list comment ids.".formatted(commentId));
    }
    if (!activityManager.isActivityEditable(comment, userIdentity)) {
      throw new IllegalAccessException("Comment with id '%s' can't be edited by current user".formatted(commentId));
    }
    String stagedUploadId = resolveImageUploadId(new UploadToolUtils.ImageSource(imageUrl,
                                                                                 imageBase64,
                                                                                 attachmentObjectType,
                                                                                 attachmentObjectId,
                                                                                 uploadId));
    attachUploadToObject(ACTIVITY_OBJECT_TYPE, commentActivityId, stagedUploadId, altText);
    return toActivityCommentModel(commentActivityId);
  }

  // Lists the attachments (images) on an activity: each one's file id, name,
  // mime type, size and alt text. Read as the current user, so the activity's
  // ACL is enforced. Read-only.
  public List<AttachmentModel> getActivityAttachments(long activityId) throws IllegalAccessException, ObjectNotFoundException {
    return listAttachments(ACTIVITY_OBJECT_TYPE, String.valueOf(activityId));
  }

  // Lists the attachments (images) on an activity comment (keyed by its prefixed
  // id "comment<id>"): file id, name, mime type, size and alt text. Read as the
  // current user, so the comment's ACL is enforced. Read-only.
  public List<AttachmentModel> getCommentAttachments(long commentId) throws IllegalAccessException, ObjectNotFoundException {
    return listAttachments(ACTIVITY_OBJECT_TYPE, COMMENT_ID_PREFIX + commentId);
  }

  private List<AttachmentModel> listAttachments(String objectType, String objectId) throws IllegalAccessException,
                                                                                    ObjectNotFoundException {
    ObjectAttachmentList list = attachmentService.getAttachments(objectType, objectId, getCurrentUserAclIdentity());
    if (list == null || CollectionUtils.isEmpty(list.getAttachments())) {
      return Collections.emptyList();
    }
    return list.getAttachments()
               .stream()
               .map(this::toAttachmentModel)
               .toList();
  }

  private AttachmentModel toAttachmentModel(ObjectAttachmentDetail detail) {
    return new AttachmentModel(detail.getId(), detail.getName(), detail.getMimetype(), detail.getSize(), detail.getAltText());
  }

  // Removes one attachment (image) from an activity by its file id (from
  // get_activity_attachments). When the activity has exactly one attachment,
  // file_id may be omitted. Only a user who can edit the activity may remove it.
  public ActivityModel removeImageFromActivity(long activityId, String fileId) throws IllegalAccessException,
                                                                             ObjectNotFoundException {
    org.exoplatform.services.security.Identity userIdentity = getCurrentUserAclIdentity();
    ExoSocialActivity activity = activityManager.getActivity(String.valueOf(activityId));
    if (activity == null) {
      throw new ObjectNotFoundException(ACTIVITY_NOT_FOUND.formatted(activityId));
    }
    if (!activityManager.isActivityEditable(activity, userIdentity)) {
      throw new IllegalAccessException("Activity with id '%s' can't be edited by current user".formatted(activityId));
    }
    removeAttachment(ACTIVITY_OBJECT_TYPE, String.valueOf(activityId), fileId, userIdentity);
    return toActivityModel(String.valueOf(activityId));
  }

  // Removes one attachment (image) from an activity comment by its file id (from
  // get_comment_attachments). When the comment has exactly one attachment,
  // file_id may be omitted. Only a user who can edit the comment may remove it.
  public ActivityCommentModel removeImageFromComment(long commentId, String fileId) throws IllegalAccessException,
                                                                                   ObjectNotFoundException {
    org.exoplatform.services.security.Identity userIdentity = getCurrentUserAclIdentity();
    String commentActivityId = COMMENT_ID_PREFIX + commentId;
    ExoSocialActivity comment = activityManager.getActivity(commentActivityId);
    if (comment == null || !comment.isComment()) {
      throw new ObjectNotFoundException("No activity comment found with id '%s'. Use get_activity_comments to list comment ids.".formatted(commentId));
    }
    if (!activityManager.isActivityEditable(comment, userIdentity)) {
      throw new IllegalAccessException("Comment with id '%s' can't be edited by current user".formatted(commentId));
    }
    removeAttachment(ACTIVITY_OBJECT_TYPE, commentActivityId, fileId, userIdentity);
    return toActivityCommentModel(commentActivityId);
  }

  // Deletes a single attachment identified by fileId from an object the caller
  // can already edit. Resolves the sole attachment when fileId is omitted, and
  // verifies the fileId actually belongs to the object (via the ACL-checked
  // listing) so nothing outside it can be deleted.
  private void removeAttachment(String objectType,
                                String objectId,
                                String fileId,
                                org.exoplatform.services.security.Identity userIdentity) throws IllegalAccessException,
                                                                                        ObjectNotFoundException {
    String targetFileId = attachmentToRemove(attachmentService.getAttachmentFileIds(objectType, objectId, userIdentity), fileId);
    attachmentService.deleteAttachment(objectType, objectId, targetFileId);
  }

  /**
   * @param fileIds the file ids of an object's attachments, or null
   * @param fileId the one to remove, blank for the only one
   * @return the one to remove
   * @throws ObjectNotFoundException when the object has no attachment, or not
   *           this one
   */
  static String attachmentToRemove(List<String> fileIds, String fileId) throws ObjectNotFoundException {
    if (CollectionUtils.isEmpty(fileIds)) {
      throw new ObjectNotFoundException("This object has no attachment to remove.");
    }
    String targetFileId = StringUtils.trimToNull(fileId);
    if (targetFileId == null) {
      if (fileIds.size() > 1) {
        throw new IllegalArgumentException("This object has several attachments; pass file_id to choose which to remove (use the matching get_*_attachments Tool to list their file ids).");
      }
      targetFileId = fileIds.get(0);
    } else if (!fileIds.contains(targetFileId)) {
      throw new ObjectNotFoundException("No attachment with file_id '%s' on this object. Use the matching get_*_attachments Tool to list the file ids.".formatted(targetFileId));
    }
    return targetFileId;
  }

  /**
   * Replaces the text of an activity comment, as the current user. The
   * permission is Social's own edit check for a comment,
   * {@link ActivityManager#isActivityEditable}, the one its comment update
   * REST endpoint applies: being able to view the comment is not enough, so a
   * reader of the activity cannot rewrite another member's comment, which
   * would keep showing that member as its author. The new text is rendered
   * from Markdown to HTML exactly as {@link #createActivityComment} renders
   * it, with the same "already HTML" markers left untouched; the previous
   * text is kept in the {@code original_comment} template parameter. In a
   * call limited to a space, every user the rendered new text mentions and
   * the stored one doesn't must be a member or a super manager of that space.
   *
   * @param activityCommentId identifier of the comment to update
   * @param comment           new comment text, Markdown or HTML
   * @return the updated comment
   * @throws IllegalAccessException  when the current user can't edit the
   *                                 comment, or the new text adds the mention
   *                                 of a user outside the space the call is
   *                                 limited to
   * @throws ObjectNotFoundException when the comment doesn't exist
   */
  public ActivityCommentModel updateComment(long activityCommentId, String comment) throws IllegalAccessException,
                                                                                    ObjectNotFoundException {
    org.exoplatform.services.security.Identity authenticatedUserIdentity = getCurrentUserAclIdentity();
    ExoSocialActivity commentActivity = activityManager.getActivity(String.valueOf(activityCommentId));
    if (commentActivity == null) {
      throw new ObjectNotFoundException(ACTIVITY_NOT_FOUND.formatted(activityCommentId));
    } else if (!activityManager.isActivityEditable(commentActivity, authenticatedUserIdentity)) {
      throw new IllegalAccessException("Comment with id '%s' can't be edited by current user".formatted(activityCommentId));
    } else if (StringUtils.isBlank(commentActivity.getParentId())) {
      throw new ToolRefusalException("Activity %s isn't a comment".formatted(activityCommentId));
    }
    Set<String> mentionedUserIds = getMentionedUserIds(activityCommentId);
    checkScopeSpaceMembers(() -> newlyMentionedUsers(mentionedUserIds, comment));
    restoreMentions(commentActivity, mentionedUserIds);
    if (commentActivity.getTemplateParams() == null) {
      commentActivity.setTemplateParams(new HashMap<>());
    }
    commentActivity.getTemplateParams().put("original_comment", commentActivity.getTitle());
    String htmlComment = contentToHtml(comment);
    commentActivity.getTemplateParams().put(COMMENT_TEMPLATE_PARAM, htmlComment);
    commentActivity.setTitle(htmlComment);
    commentActivity.setUpdated(System.currentTimeMillis());
    activityManager.updateActivity(commentActivity, true);
    return toActivityCommentModel(commentActivity.getId());
  }

  public ActivityModel shareActivityToSpace(long activityId, long spaceId) throws IllegalAccessException,
                                                                           ObjectNotFoundException {
    org.exoplatform.services.security.Identity currentUserIdentity = getCurrentUserAclIdentity();
    ExoSocialActivity activity = activityManager.getActivity(String.valueOf(activityId));
    if (activity == null) {
      throw new ObjectNotFoundException(ACTIVITY_NOT_FOUND.formatted(activityId));
    } else if (!activityManager.isActivityViewable(activity, currentUserIdentity)) {
      throw new IllegalAccessException(ACTIVITY_ACCESS_DENIED.formatted(activityId));
    }
    Space space = spaceService.getSpaceById(spaceId);
    if (space == null) {
      throw new ObjectNotFoundException("Space with id '%s' doesn't exists. Use get_my_Spaces Tool to search for a space by its name.".formatted(spaceId));
    }
    Identity spaceIdentity = identityManager.getOrCreateSpaceIdentity(space.getPrettyName());
    if (!activityManager.canPostActivityInStream(currentUserIdentity, spaceIdentity)) {
      throw new IllegalAccessException("Current User isn't allowed to post an activity into the Space with id '%s' doesn't exists. Use get_my_Spaces Tool to search for a space by its name.".formatted(spaceId));
    }
    String authenticatedUser = currentUserIdentity.getUserId();
    Identity authenticatedUserIdentity = identityManager.getOrCreateUserIdentity(authenticatedUser);

    ExoSocialActivity activityTemplate = new ExoSocialActivityImpl();
    activityTemplate.setTitle(activity.getTitle());
    activityTemplate.setBody(activity.getBody());
    activityTemplate.setType(activity.getType());
    activityTemplate.setUserId(authenticatedUserIdentity.getId());
    activityTemplate.setFiles(activity.getFiles());
    buildActivityParamsFromEntity(activityTemplate, activity.getTemplateParams());
    List<ExoSocialActivity> sharedActivities = activityManager.shareActivity(activityTemplate,
                                                                             String.valueOf(activityId),
                                                                             List.of(space.getPrettyName()),
                                                                             currentUserIdentity);
    if (CollectionUtils.isNotEmpty(sharedActivities)) {
      return toActivityModel(sharedActivities.get(0).getId());
    } else {
      return null;
    }
  }

  /**
   * Lists the users who liked an activity the caller may view. A guest caller
   * ({@code UserToolUtils#viewableBy}) gets only the likers they may view, the
   * offset being the next_offset of the previous page, an opaque value
   * ({@link PageTokenService}) that holds a position in the list of likers,
   * and the page giving the one of the next page
   * ({@code UserToolUtils#viewablePage}); for every
   * caller, a liker who was deleted or disabled, or whose identity cannot be
   * read, is left out, and the limit counts only the likers the page lists.
   */
  public UsersPageModel<UserModel> getActivityLikers(long activityId,
                                           String offset,
                                           Integer limit) throws IllegalAccessException, ObjectNotFoundException {
    org.exoplatform.services.security.Identity currentUserIdentity = getCurrentUserAclIdentity();
    String list = "get_activity_likers:" + activityId;
    int pageOffset = pageTokenService.positionOf(offset, currentUserIdentity.getUserId(), list);
    ExoSocialActivity activity = activityManager.getActivity(String.valueOf(activityId));
    if (activity == null) {
      throw new ObjectNotFoundException(ACTIVITY_NOT_FOUND.formatted(activityId));
    } else if (!activityManager.isActivityViewable(activity, currentUserIdentity)) {
      throw new IllegalAccessException(ACTIVITY_ACCESS_DENIED.formatted(activityId));
    }

    String[] likerIdentityIds = activity.getLikeIdentityIds();
    if (ArrayUtils.isEmpty(likerIdentityIds)) {
      return new UsersPageModel<>(Collections.emptyList(), null, false);
    } else {
      String currentUsername = currentUserIdentity.getUserId();
      AtomicInteger checks = new AtomicInteger();
      ViewablePage<Identity> page = UserToolUtils.viewablePage(Stream.of(likerIdentityIds)
                                                                     .skip(pageOffset)
                                                                     .map(Long::parseLong)
                                                                     .map(identityManager::getIdentity)
                                                                     .iterator(),
                                                               pageOffset,
                                                               identity -> identity.isDeleted() || !identity.isEnable() ? null
                                                                                                                        : identity.getRemoteId(),
                                                               UserToolUtils.viewableBy(userAcl, currentUserIdentity, checks),
                                                               checks,
                                                               clampLimit(limit, DEFAULT_LIMIT));
      List<UserModel> likers = page.items()
                          .stream()
                          .map(Identity::getRemoteId)
                          .map(u -> UserToolUtils.toUserModel(identityManager,
                                                       profilePropertyService,
                                                       userAcl,
                                                       translationService,
                                                       portalConfigService,
                                                       u,
                                                       currentUsername,
                                                       getCurrentUserLocale(currentUsername),
                                                       false))
                   .filter(Objects::nonNull)
                   .toList();
      String next = pageTokenService.tokenOf(page.nextOffset(), currentUsername, list);
      return new UsersPageModel<>(likers, next, next != null);
    }
  }

  public void likeTheActivity(long activityId) throws IllegalAccessException, ObjectNotFoundException {
    org.exoplatform.services.security.Identity authenticatedUserIdentity = getCurrentUserAclIdentity();
    ExoSocialActivity activity = activityManager.getActivity(String.valueOf(activityId));
    if (activity == null) {
      throw new ObjectNotFoundException(ACTIVITY_NOT_FOUND.formatted(activityId));
    } else if (!activityManager.isActivityViewable(activity, authenticatedUserIdentity)) {
      throw new IllegalAccessException(ACTIVITY_ACCESS_DENIED.formatted(activityId));
    }
    Identity currentUserIdentity = identityManager.getOrCreateUserIdentity(authenticatedUserIdentity.getUserId());
    activityManager.saveLike(activity, currentUserIdentity);
  }

  public void unlikeTheActivity(long activityId) throws IllegalAccessException, ObjectNotFoundException {
    org.exoplatform.services.security.Identity authenticatedUserIdentity = getCurrentUserAclIdentity();
    ExoSocialActivity activity = activityManager.getActivity(String.valueOf(activityId));
    if (activity == null) {
      throw new ObjectNotFoundException(ACTIVITY_NOT_FOUND.formatted(activityId));
    } else if (!activityManager.isActivityViewable(activity, authenticatedUserIdentity)) {
      throw new IllegalAccessException(ACTIVITY_ACCESS_DENIED.formatted(activityId));
    }
    Identity currentUserIdentity = identityManager.getOrCreateUserIdentity(authenticatedUserIdentity.getUserId());
    activityManager.deleteLike(activity, currentUserIdentity);
  }

  /**
   * Searches the activities the current user sees by text, or lists the
   * favorite ones, or, with neither, lists the stream like
   * {@link #getActivities(Long, Integer, Integer)}. A hit that is a comment
   * is returned as the activity it comments, once, and a hit the user may not
   * view is left out.
   *
   * @param query      the text to search
   * @param spaceId    restrict to one space, or null for every stream
   * @param isFavorite whether to return the favorite activities only
   * @param offset     index of the first activity to retrieve
   * @param limit      maximum number of activities to retrieve, at most
   *                     {@link io.meeds.mcp.server.tool.util.McpToolPluginUtils#MAX_LIMIT}
   * @return the activities, each one with its author and space reduced to
   *         what names them
   * @throws IllegalAccessException  when the user can't view the space
   * @throws ObjectNotFoundException when the space doesn't exist
   */
  public List<ActivitySummaryModel> searchActivities(String query,
                                              Long spaceId,
                                              Boolean isFavorite,
                                              Integer offset,
                                              Integer limit) throws IllegalAccessException, ObjectNotFoundException {
    if (StringUtils.isBlank(query) && (isFavorite == null || !isFavorite.booleanValue())) {
      return getActivities(spaceId, offset, limit);
    }
    org.exoplatform.services.security.Identity currentUser = getCurrentUserAclIdentity();
    String currentUsername = currentUser.getUserId();
    Identity currentUserIdentity = identityManager.getOrCreateUserIdentity(currentUsername);

    Identity spaceIdentity = null;
    if (spaceId != null && spaceId > 0) {
      Space space = spaceService.getSpaceById(spaceId);
      if (space == null || !spaceService.canViewSpace(space, currentUsername)) {
        throw new IllegalAccessException(USER_ACCESS_SPACE_DENIED.formatted(currentUsername, spaceId));
      }
      spaceIdentity = identityManager.getOrCreateSpaceIdentity(space.getPrettyName());
    }
    ActivitySearchFilter activityFilter = new ActivitySearchFilter(query,
                                                                   null,
                                                                   null,
                                                                   spaceIdentity
                                                                       == null ? null :
                                                                               Collections.singletonList(spaceIdentity.getIdentityId()),
                                                                   isFavorite != null && isFavorite.booleanValue(),
                                                                   null,
                                                                   null);

    List<ActivitySearchResult> searchResults = activitySearchConnector.search(currentUserIdentity,
                                                                              activityFilter,
                                                                              getInteger(offset, DEFAULT_OFFSET),
                                                                              clampLimit(limit, DEFAULT_LIMIT));
    Set<String> returnedIds = new HashSet<>();
    return searchResults.stream()
                        .map(ActivitySearchResult::getId)
                        .map(String::valueOf)
                        .map(hitId -> getViewableActivityOfSearchHit(hitId, currentUser))
                        .filter(Objects::nonNull)
                        .filter(activity -> returnedIds.add(activity.getId()))
                        .map(this::toActivitySummaryModel)
                        .filter(Objects::nonNull)
                        .toList();
  }

  /**
   * Reads the activity a search hit stands for, as the current user may see
   * it. A hit can be a comment: it then stands for the activity it comments,
   * so that its comment count, its link and its rights are an activity's.
   *
   * @param hitId       the id the search returned
   * @param currentUser the current user's ACL identity
   * @return the activity, {@code null} when it no longer exists or the user
   *         may not view it
   */
  private ExoSocialActivity getViewableActivityOfSearchHit(String hitId,
                                                           org.exoplatform.services.security.Identity currentUser) {
    ExoSocialActivity activity = activityManager.getActivity(hitId);
    if (activity != null && activity.isComment()) {
      activity = StringUtils.isBlank(activity.getParentId()) ? null : activityManager.getActivity(activity.getParentId());
    }
    if (activity == null || activity.isComment() || !activityManager.isActivityViewable(activity, currentUser)) {
      return null;
    }
    return activity;
  }

  private void buildActivityParamsFromEntity(ExoSocialActivity activity, Map<String, ?> templateParams) {
    Map<String, String> currentTemplateParams =
                                              activity.getTemplateParams() == null ? new HashMap<>() :
                                                                                   new HashMap<>(activity.getTemplateParams());
    if (templateParams != null) {
      templateParams.forEach((name, value) -> currentTemplateParams.put(name, (String) value));
    }
    Iterator<Entry<String, String>> entries = currentTemplateParams.entrySet().iterator();
    while (entries.hasNext()) {
      Map.Entry<String, String> entry = entries.next();
      if (entry != null) {
        if (StringUtils.isBlank(entry.getValue())) {
          entry.setValue("");
        } else if (Strings.CS.equals(entry.getValue(), "-")) {
          entry.setValue(null);
        }
      }
    }
    activity.setTemplateParams(currentTemplateParams);
  }

  /**
   * @param activityId the activity id
   * @return the activity as an item of a list of activities, {@code null} when
   *         it doesn't exist
   */
  private ActivitySummaryModel toActivitySummaryModel(String activityId) {
    return ActivityToolUtils.toActivitySummaryModel(toActivityModel(activityId));
  }

  /**
   * @param activity an activity already read
   * @return the activity as an item of a list of activities, as the current
   *         user sees it, without reading it again
   */
  private ActivitySummaryModel toActivitySummaryModel(ExoSocialActivity activity) {
    return ActivityToolUtils.toActivitySummaryModel(ActivityToolUtils.toActivityModel(activityManager,
                                                                                      spaceService,
                                                                                      identityManager,
                                                                                      userAcl,
                                                                                      permanentLinkService,
                                                                                      profilePropertyService,
                                                                                      translationService,
                                                                                      i18NActivityProcessor,
                                                                                      portalConfigService,
                                                                                      activity,
                                                                                      getCurrentUserAclIdentity(),
                                                                                      getCurrentUserLocale()));
  }

  /**
   * @param activityId the activity id
   * @return the activity, as the current user sees it, {@code null} when it
   *         doesn't exist
   */
  private ActivityModel toActivityModel(String activityId) {
    return ActivityToolUtils.toActivityModel(activityManager,
                                             spaceService,
                                             identityManager,
                                             userAcl,
                                             permanentLinkService,
                                             profilePropertyService,
                                             translationService,
                                             i18NActivityProcessor,
                                             portalConfigService,
                                             activityId,
                                             getCurrentUserAclIdentity(),
                                             getCurrentUserLocale());
  }

  private ActivityCommentModel toActivityCommentModel(String commentId) {
    return ActivityToolUtils.toActivityCommentModel(activityManager,
                                                    spaceService,
                                                    identityManager,
                                                    userAcl,
                                                    permanentLinkService,
                                                    profilePropertyService,
                                                    translationService,
                                                    i18NActivityProcessor,
                                                    portalConfigService,
                                                    commentId,
                                                    getCurrentUserAclIdentity(),
                                                    getCurrentUserLocale());
  }

}
