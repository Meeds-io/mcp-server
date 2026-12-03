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

import static io.meeds.mcp.server.tool.util.McpToolPluginUtils.clampLimit;
import static io.meeds.mcp.server.tool.util.McpToolPluginUtils.getInteger;
import static io.meeds.mcp.server.tool.util.UserToolUtils.buildExperiences;
import static io.meeds.mcp.server.tool.util.UserToolUtils.toUserModel;
import static io.meeds.mcp.server.tool.util.UserToolUtils.MAX_CHECKS_PER_PAGE;
import static io.meeds.mcp.server.tool.util.UserToolUtils.viewableBy;
import static io.meeds.mcp.server.tool.util.UserToolUtils.viewablePage;
import static io.meeds.mcp.server.util.McpToolUtils.formatDate;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.commons.lang3.ArrayUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.file.services.FileService;
import org.exoplatform.commons.utils.ListAccess;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.portal.config.UserPortalConfigService;
import org.exoplatform.services.user.UserStateModel;
import org.exoplatform.services.user.UserStateService;
import org.exoplatform.social.attachment.AttachmentService;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.manager.RelationshipManager;
import org.exoplatform.social.core.model.AvatarAttachment;
import org.exoplatform.social.core.model.BannerAttachment;
import org.exoplatform.social.core.profile.ProfileFilter;
import org.exoplatform.social.core.profileproperty.ProfilePropertyService;
import org.exoplatform.social.core.profileproperty.model.ProfilePropertySetting;
import org.exoplatform.social.core.relationship.model.Relationship;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.upload.UploadService;

import io.meeds.mcp.server.model.ActingIdentity;
import io.meeds.mcp.server.plugin.McpToolPlugin;
import io.meeds.mcp.server.tool.model.ExperienceModel;
import io.meeds.mcp.server.tool.model.OnlineStatusModel;
import io.meeds.mcp.server.tool.model.ProfileFieldVisibilityModel;
import io.meeds.mcp.server.tool.model.ProfileFieldVisibilityModel.ToggleableField;
import io.meeds.mcp.server.tool.model.UserModel;
import io.meeds.mcp.server.tool.model.UsersPageModel;
import io.meeds.mcp.server.tool.model.ViewablePage;
import io.meeds.mcp.server.tool.service.PageTokenService;
import io.meeds.mcp.server.tool.util.UploadToolUtils;
import io.meeds.mcp.server.tool.util.UserToolUtils;
import io.meeds.mcp.server.util.McpToolUtils;
import io.meeds.social.translation.service.TranslationService;
import io.meeds.social.user.plugin.UserAclPlugin;

import lombok.SneakyThrows;

@Service
public class UserMcpTool implements McpToolPlugin {

  /**
   * The one answer, in an answer limited to a space, for a user who does not
   * exist, is disabled or whom some member of that space may not view, so
   * that the members reading it can't tell whether an account exists: the
   * PO's text (EXO-95671).
   */
  static final String             PERSON_NOT_SHAREABLE_HERE  =
                                                             "I can't provide information about this person here. Ask me in a private conversation for more details.";

  /**
   * The profile setting of a user's phones, which Social's configuration may
   * register; the phone parameter of update_my_profile writes
   * {@link Profile#DISPLAYED_PHONE}.
   */
  private static final String     PHONES_SETTING     = "phones";

  private static final String     USER_NOT_FOUND     = "User '%s' doesn't exist. Use search_users to find a valid username.";

  /** The connections a guest's page reads at once; any other caller's reads its limit and one more. */
  private static final int        CONNECTIONS_BATCH       = 100;

  private IdentityManager         identityManager;

  private ProfilePropertyService  profilePropertyService;

  private UserACL                 userAcl;

  private TranslationService      translationService;

  private UserPortalConfigService portalConfigService;

  private RelationshipManager     relationshipManager;

  private UserStateService        userStateService;

  @Autowired
  private AttachmentService       attachmentService;

  @Autowired
  private SpaceService            spaceService;

  @Autowired
  private FileService             fileService;

  @Autowired
  private UploadService           uploadService;

  @Autowired
  private PageTokenService        pageTokenService;

  public UserMcpTool(IdentityManager identityManager,
                     ProfilePropertyService profilePropertyService,
                     UserACL userAcl,
                     TranslationService translationService,
                     UserPortalConfigService portalConfigService,
                     RelationshipManager relationshipManager,
                     UserStateService userStateService) {
    this.identityManager = identityManager;
    this.profilePropertyService = profilePropertyService;
    this.userAcl = userAcl;
    this.translationService = translationService;
    this.portalConfigService = portalConfigService;
    this.relationshipManager = relationshipManager;
    this.userStateService = userStateService;
  }

  public UserModel getMyUserInformation() {
    String username = getCurrentUserName();
    return user(username);
  }

  /**
   * Returns the profile of a user the caller may open, as the profile page
   * decides it: a guest caller, by the membership test of
   * {@link UserAclPlugin#isGuest}, gets only a user that social's user ACL
   * plugin grants with VIEW, checked on the username of the identity found,
   * never on the requested value alone; any other caller gets every user. A
   * guest gets the same answer for a user that does not exist, is disabled or
   * is refused, so that the answer does not tell whether an account exists.
   *
   * An answer limited to a space ({@link #getScopeSpaceId()}), which every
   * member of that space reads, gives the profile only when every member may
   * view it ({@code UserToolUtils#viewableByEveryReader}), and otherwise
   * refuses with {@link #PERSON_NOT_SHAREABLE_HERE}, the same answer as for a
   * user that does not exist or is disabled. A guest caller's own test runs
   * first and still decides whether the profile is given, but its refusal is
   * given there as that same text, so that no reader of the answer can tell
   * whether the account exists (EXO-95671).
   *
   * @return the user, or null when no enabled user has this username, the
   *         caller is not a guest and the answer is not limited to a space
   * @throws IllegalAccessException when the answer is limited to a space and
   *           no enabled user that the caller, when a guest, and every member
   *           of it may view has this username, with
   *           {@link #PERSON_NOT_SHAREABLE_HERE}; otherwise when the caller is
   *           a guest and no enabled user they may view has this username
   */
  public UserModel getUserByUsername(String username) throws IllegalAccessException {
    if (StringUtils.isBlank(username)) {
      throw new IllegalArgumentException("Parameter 'username' is mandatory");
    }
    Identity identity = identityManager.getOrCreateUserIdentity(username);
    try {
      checkGuestMayView(username, identity);
    } catch (IllegalAccessException e) {
      if (getScopeSpaceId() != null) {
        throw new IllegalAccessException(PERSON_NOT_SHAREABLE_HERE);
      }
      throw e;
    }
    checkEveryReaderMayView(identity);
    if (identity == null || !identity.isEnable()) {
      return null;
    }
    return user(identity.getRemoteId());
  }

  /**
   * Searches users. For a guest caller ({@link UserAclPlugin#isGuest}), a
   * result they may not view with social's user ACL plugin keeps its basic
   * information but not its profile page URL, which the profile page would
   * refuse them.
   */
  @SneakyThrows
  public List<UserModel> searchUsers(String query,
                                     Integer offset,
                                     Integer limit) {
    String username = getCurrentUserName();

    ProfileFilter filter = new ProfileFilter();
    filter.setName(StringUtils.isBlank(query) ? "" : query);
    filter.setSearchUserName(true);
    filter.setSearchEmail(false);
    filter.setEnabled(true);
    filter.setViewerIdentity(identityManager.getOrCreateUserIdentity(username));
    ListAccess<Identity> identityListAccess = identityManager.getIdentitiesByProfileFilter(OrganizationIdentityProvider.NAME,
                                                                                           filter,
                                                                                           true);
    Identity[] identities = identityListAccess.load(getInteger(offset, DEFAULT_OFFSET),
                                                    clampLimit(limit, DEFAULT_LIMIT));
    List<UserModel> users = toUserModels(identities);
    org.exoplatform.services.security.Identity viewer = getCurrentUserAclIdentity();
    if (UserAclPlugin.isGuest(viewer)) {
      users.stream()
           .filter(Objects::nonNull)
           .filter(user -> !userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, user.getUsername(), viewer))
           .forEach(user -> user.setProfilePageUrl(null));
    }
    return users;
  }

  @SuppressWarnings("deprecation")
  public long getUsersCount() {
    String username = getCurrentUserName();
    if (userAcl.getUserIdentity(username).isMemberOf("/platform/users")) {
      return identityManager.getIdentitiesCount(OrganizationIdentityProvider.NAME);
    } else {
      throw new IllegalStateException("Guest users can't access this information");
    }
  }

  /**
   * Sets the current user's profile avatar from an image provided as exactly one
   * of an http(s) URL, a base64 string, an ACL-checked reference to a file
   * already attached to a platform object, or the upload id of a file the user
   * sent with {@code start_upload}. Acts as the current user, so the avatar
   * always belongs to the caller. Refused with an
   * {@code IllegalAccessException}, before the image is fetched, when the
   * platform marks the avatar as not editable, unless the user is an
   * administrator.
   *
   * @param imageUrl the public http(s) URL of the image, or null
   * @param imageBase64 the base64 bytes of the image, or null
   * @param attachmentObjectType the type of the object holding an attachment
   *          to use, or null
   * @param attachmentObjectId the id of the object holding an attachment to
   *          use, or null
   * @param uploadId the upload id of an image the user uploaded, or null;
   *          consumed by the call
   * @return the updated user
   * @throws IllegalAccessException when the avatar is not editable, or the
   *           attachment not readable
   * @throws ObjectNotFoundException when the profile, the attachment or the
   *           upload does not exist
   */
  public UserModel setMyAvatar(String imageUrl,
                               String imageBase64,
                               String attachmentObjectType,
                               String attachmentObjectId,
                               String uploadId) throws IllegalAccessException, ObjectNotFoundException {
    return setProfileImage(Profile.AVATAR,
                           new UploadToolUtils.ImageSource(imageUrl, imageBase64, attachmentObjectType, attachmentObjectId, uploadId));
  }

  /**
   * Sets the current user's profile banner from an image provided as exactly one
   * of an http(s) URL, a base64 string, an ACL-checked reference to a readable
   * platform attachment, or the upload id of a file the user sent with
   * {@code start_upload}. Acts as the current user. Refused with an
   * {@code IllegalAccessException}, before the image is fetched, when the
   * platform marks the banner as not editable, unless the user is an
   * administrator.
   *
   * @param imageUrl the public http(s) URL of the image, or null
   * @param imageBase64 the base64 bytes of the image, or null
   * @param attachmentObjectType the type of the object holding an attachment
   *          to use, or null
   * @param attachmentObjectId the id of the object holding an attachment to
   *          use, or null
   * @param uploadId the upload id of an image the user uploaded, or null;
   *          consumed by the call
   * @return the updated user
   * @throws IllegalAccessException when the banner is not editable, or the
   *           attachment not readable
   * @throws ObjectNotFoundException when the profile, the attachment or the
   *           upload does not exist
   */
  public UserModel setMyBanner(String imageUrl,
                               String imageBase64,
                               String attachmentObjectType,
                               String attachmentObjectId,
                               String uploadId) throws IllegalAccessException, ObjectNotFoundException {
    return setProfileImage(Profile.BANNER,
                           new UploadToolUtils.ImageSource(imageUrl, imageBase64, attachmentObjectType, attachmentObjectId, uploadId));
  }

  /**
   * Sets the avatar or the banner of the current user from the given image
   * source, once the platform setting of that property allows it.
   *
   * @param property {@link Profile#AVATAR} or {@link Profile#BANNER}
   * @param source the one source of the image
   * @return the updated user
   * @throws IllegalAccessException when the property is not editable, or the
   *           attachment not readable
   * @throws ObjectNotFoundException when the profile, the attachment or the
   *           upload does not exist
   */
  private UserModel setProfileImage(String property,
                                    UploadToolUtils.ImageSource source) throws IllegalAccessException, ObjectNotFoundException {
    String username = getCurrentUserName();
    assertEditable(username, property);
    UploadToolUtils.FetchedContent image = UploadToolUtils.resolveImage(attachmentService,
                                                                      fileService,
                                                                      uploadService,
                                                                      getCurrentUserAclIdentity(),
                                                                      source,
                                                                      UploadToolUtils.DEFAULT_MAX_BYTES);
    Identity userIdentity = identityManager.getOrCreateUserIdentity(username);
    if (userIdentity == null || userIdentity.getProfile() == null) {
      throw new ObjectNotFoundException("No profile found for the current user.");
    }
    Profile profile = userIdentity.getProfile();
    try (InputStream inputStream = new ByteArrayInputStream(image.bytes())) {
      if (Profile.AVATAR.equals(property)) {
        profile.setProperty(Profile.AVATAR,
                            new AvatarAttachment(null,
                                                 image.fileName(),
                                                 image.mimeType(),
                                                 inputStream,
                                                 System.currentTimeMillis()));
        profile.setListUpdateTypes(List.of(Profile.UpdateType.AVATAR));
      } else {
        profile.setProperty(Profile.BANNER,
                            new BannerAttachment(null,
                                                 image.fileName(),
                                                 image.mimeType(),
                                                 inputStream,
                                                 System.currentTimeMillis()));
        profile.setListUpdateTypes(List.of(Profile.UpdateType.BANNER));
      }
      identityManager.updateProfile(profile, username, true);
    } catch (IOException e) {
      throw new IllegalStateException("Could not update the profile image: " + e.getMessage());
    }
    return getMyUserInformation();
  }

  // ---------------------------------------------------------------------------
  // Connections / relationships (acting as the current user)
  // ---------------------------------------------------------------------------

  @SneakyThrows
  public List<UserModel> listConnectionRequests(Integer offset, Integer limit) {
    ListAccess<Identity> listAccess = relationshipManager.getIncomingWithListAccess(me());
    return toUserModels(listAccess.load(getInteger(offset, DEFAULT_OFFSET), clampLimit(limit, DEFAULT_LIMIT)));
  }

  @SneakyThrows
  public List<UserModel> listSentConnectionRequests(Integer offset, Integer limit) {
    ListAccess<Identity> listAccess = relationshipManager.getOutgoing(me());
    return toUserModels(listAccess.load(getInteger(offset, DEFAULT_OFFSET), clampLimit(limit, DEFAULT_LIMIT)));
  }

  @SneakyThrows
  public List<UserModel> listMyConnections(String query, Integer offset, Integer limit) {
    Identity currentIdentity = me();
    ListAccess<Identity> listAccess;
    if (StringUtils.isBlank(query)) {
      listAccess = relationshipManager.getConnections(currentIdentity);
    } else {
      ProfileFilter filter = new ProfileFilter();
      filter.setName(query);
      filter.setViewerIdentity(currentIdentity);
      listAccess = relationshipManager.getConnectionsByFilter(currentIdentity, filter);
    }
    return toUserModels(listAccess.load(getInteger(offset, DEFAULT_OFFSET), clampLimit(limit, DEFAULT_LIMIT)));
  }

  /**
   * Lists the connections of a user. A guest caller gets them only for a user
   * they may view, with the same answer as {@link #getUserByUsername} for a
   * user that does not exist, is disabled or is refused, and only the
   * connections they may view. The offset is the next_offset of the previous
   * page, an opaque value ({@link PageTokenService}) that holds a position in
   * the list of connections, and the page gives the one of the next page: the
   * connections are read by batches from that position on, as far as
   * {@link UserToolUtils#viewablePage} needs.
   *
   * @throws IllegalAccessException when the caller is a guest and no enabled
   *           user they may view has this username
   */
  @SneakyThrows
  public UsersPageModel<UserModel> listUserConnections(String username, String offset, Integer limit) {
    Identity identity = findIdentity(username);
    checkGuestMayView(username, identity);
    if (identity == null) {
      throw new IllegalArgumentException(USER_NOT_FOUND.formatted(username));
    }
    String caller = getCurrentUserName();
    String list = "list_user_connections:" + identity.getRemoteId();
    int pageOffset = pageTokenService.positionOf(offset, caller, list);
    ListAccess<Identity> listAccess = relationshipManager.getConnections(identity);
    int pageLimit = clampLimit(limit, DEFAULT_LIMIT);
    int batch = UserAclPlugin.isGuest(getCurrentUserAclIdentity()) ? CONNECTIONS_BATCH : pageLimit + 1;
    AtomicInteger checks = new AtomicInteger();
    ViewablePage<Identity> page = viewablePage(Stream.iterate(pageOffset, from -> from + batch)
                                                     .map(from -> loadConnections(listAccess, from, batch))
                                                     .takeWhile(ArrayUtils::isNotEmpty)
                                                     .flatMap(Stream::of)
                                                     .iterator(),
                                               pageOffset,
                                               Identity::getRemoteId,
                                               viewableBy(userAcl, getCurrentUserAclIdentity(), checks),
                                               checks,
                                               pageLimit);
    String next = pageTokenService.tokenOf(page.nextOffset(), caller, list);
    return new UsersPageModel<>(page.items().stream().map(Identity::getRemoteId).map(this::user).filter(Objects::nonNull).toList(),
                                next,
                                next != null);
  }

  /**
   * Returns the caller's relationship with a user. A guest caller gets it only
   * for a user they may view or already have a relationship with, with the
   * same answer as {@link #getUserByUsername} for a user that does not exist,
   * is disabled or is refused.
   *
   * @throws IllegalAccessException when the caller is a guest and no enabled
   *           user they may view has this username
   */
  public String getConnectionStatus(String username) throws IllegalAccessException {
    Identity identity = findIdentity(username);
    checkGuestMayReach(username, identity, isGuestRelatedTo(identity));
    if (identity == null) {
      throw new IllegalArgumentException(USER_NOT_FOUND.formatted(username));
    }
    Relationship.Type type = relationshipManager.getStatus(me(), identity);
    return type == null ? "NOT_CONNECTED" : type.name();
  }

  /**
   * Suggests users to connect with. A guest caller gets only the users they
   * may view: their suggestions are read {@link UserToolUtils#MAX_CHECKS_PER_PAGE}
   * further than {@code limit}, so that suggestions they may not view do not
   * leave the page short of the viewable ones that follow, within the checks
   * one page runs ({@link UserToolUtils#viewablePage}).
   */
  public List<UserModel> listConnectionSuggestions(Integer limit) {
    int pageLimit = clampLimit(limit, DEFAULT_LIMIT);
    AtomicInteger checks = new AtomicInteger();
    Predicate<String> viewable = viewableBy(userAcl, getCurrentUserAclIdentity(), checks);
    int read = UserAclPlugin.isGuest(getCurrentUserAclIdentity()) ? pageLimit + MAX_CHECKS_PER_PAGE : pageLimit;
    Map<Identity, Integer> suggestions = relationshipManager.getSuggestions(me(), 0, 0, read);
    if (suggestions == null || suggestions.isEmpty()) {
      return Collections.emptyList();
    }
    return viewablePage(suggestions.keySet().iterator(), 0, Identity::getRemoteId, viewable, checks, pageLimit).items()
                                                                                                             .stream()
                                                                                                             .map(Identity::getRemoteId)
                                                                                                             .map(this::user)
                                                                                                             .toList();
  }

  /**
   * Sends a connection request. A guest caller may send one only to a user they
   * may view, with the same answer as {@link #getUserByUsername} for a user
   * that does not exist, is disabled or is refused.
   *
   * @param username the user to invite
   */
  @SneakyThrows
  public void sendConnectionRequest(String username) {
    Identity found = findIdentity(username);
    checkGuestMayView(username, found);
    Identity target = requireIdentity(username);
    Identity currentIdentity = me();
    if (StringUtils.equals(target.getRemoteId(), currentIdentity.getRemoteId())) {
      throw new IllegalArgumentException("You can't send a connection request to yourself.");
    }
    Relationship.Type status = relationshipManager.getStatus(currentIdentity, target);
    if (status == Relationship.Type.CONFIRMED) {
      throw new IllegalStateException("You are already connected with '%s'.".formatted(username));
    } else if (status == Relationship.Type.PENDING) {
      throw new IllegalStateException("A connection request with '%s' is already pending.".formatted(username));
    }
    relationshipManager.inviteToConnect(currentIdentity, target);
  }

  /**
   * Accepts the pending connection request sent by the given user to the
   * current user.
   *
   * @param username the user who sent the request
   */
  @SneakyThrows
  public void acceptConnectionRequest(String username) {
    Identity currentIdentity = me();
    Identity found = findIdentity(username);
    checkGuestMayReach(username, found, isGuestRelatedTo(found));
    Identity sender = requireIdentity(username);
    Relationship relationship = relationshipManager.get(sender, currentIdentity);
    if (relationship == null || relationship.getStatus() != Relationship.Type.PENDING || !isReceiver(relationship, currentIdentity)) {
      throw new IllegalStateException("There is no pending connection request from '%s'. Use list_connection_requests to see incoming requests.".formatted(username));
    }
    relationshipManager.confirm(currentIdentity, sender);
  }

  /**
   * Refuses the pending connection request sent by the given user to the
   * current user.
   *
   * @param username the user who sent the request
   */
  @SneakyThrows
  public void refuseConnectionRequest(String username) {
    Identity currentIdentity = me();
    Identity found = findIdentity(username);
    checkGuestMayReach(username, found, isGuestRelatedTo(found));
    Identity sender = requireIdentity(username);
    Relationship relationship = relationshipManager.get(sender, currentIdentity);
    if (relationship == null || relationship.getStatus() != Relationship.Type.PENDING || !isReceiver(relationship, currentIdentity)) {
      throw new IllegalStateException("There is no pending connection request from '%s'.".formatted(username));
    }
    relationshipManager.deny(currentIdentity, sender);
  }

  /**
   * Removes the relationship of the current user with a user. A guest caller
   * gets the same answer as {@link #getUserByUsername} for a user that does
   * not exist, is disabled, or whom they may not view and have no
   * relationship with.
   *
   * @param username the other user
   */
  @SneakyThrows
  public void removeConnection(String username) {
    Identity found = findIdentity(username);
    checkGuestMayReach(username, found, isGuestRelatedTo(found));
    Identity other = requireIdentity(username);
    Relationship relationship = relationshipManager.get(me(), other);
    if (relationship == null) {
      throw new IllegalStateException("You have no relationship with '%s' to remove.".formatted(username));
    }
    relationshipManager.delete(relationship);
  }

  /**
   * Updates the given profile fields of the current user. A field the platform
   * marks as not editable can only be changed by an administrator: for any
   * other user, a value given for it is refused with an
   * {@code IllegalAccessException}, before any field is written.
   *
   * @return the updated user
   */
  @SneakyThrows
  public UserModel updateMyProfile(String aboutMe, // NOSONAR
                                   String position,
                                   String company,
                                   String department,
                                   String team,
                                   String city,
                                   String country,
                                   String phones,
                                   String urls) {
    String username = getCurrentUserName();
    Identity identity = identityManager.getOrCreateUserIdentity(username);
    Profile profile = identityManager.getProfile(identity);
    assertEditable(username, Profile.ABOUT_ME, aboutMe);
    assertEditable(username, Profile.POSITION, position);
    assertEditable(username, Profile.COMPANY, company);
    assertEditable(username, Profile.DEPARTMENT, department);
    assertEditable(username, Profile.TEAM, team);
    assertEditable(username, Profile.CITY, city);
    assertEditable(username, Profile.COUNTRY, country);
    // the parameter writes displayedPhone; a "phones" setting an administrator locks governs it too
    assertEditable(username, Profile.DISPLAYED_PHONE, phones);
    assertEditable(username, PHONES_SETTING, phones);
    assertEditable(username, Profile.CONTACT_URLS, urls);
    boolean changed = setIfPresent(profile, Profile.ABOUT_ME, aboutMe);
    changed = setIfPresent(profile, Profile.POSITION, position) || changed;
    changed = setIfPresent(profile, Profile.COMPANY, company) || changed;
    changed = setIfPresent(profile, Profile.DEPARTMENT, department) || changed;
    changed = setIfPresent(profile, Profile.TEAM, team) || changed;
    changed = setIfPresent(profile, Profile.CITY, city) || changed;
    changed = setIfPresent(profile, Profile.COUNTRY, country) || changed;
    changed = setIfPresent(profile, Profile.DISPLAYED_PHONE, phones) || changed;
    changed = setUrlsIfPresent(profile, urls) || changed;
    if (!changed) {
      throw new IllegalArgumentException("No profile field provided to update. Provide at least one of: about_me, position, company, department, team, city, country, phones, urls.");
    }
    identityManager.updateProfile(profile, username, true);
    return user(username);
  }

  // ---------------------------------------------------------------------------
  // Work experience (current user)
  // ---------------------------------------------------------------------------

  /**
   * Adds a work experience to the current user's profile. Refused with an
   * {@code IllegalAccessException} when the platform marks the experiences as
   * not editable, unless the user is an administrator.
   *
   * @return the experiences of the current user after the change
   */
  @SneakyThrows
  public List<ExperienceModel> addWorkExperience(String company, // NOSONAR
                                                 String position,
                                                 String skills,
                                                 String startDate,
                                                 String endDate,
                                                 Boolean isCurrent,
                                                 String description) {
    if (StringUtils.isBlank(company)) {
      throw new IllegalArgumentException("'company' is mandatory to add a work experience.");
    }
    String username = getCurrentUserName();
    assertEditable(username, Profile.EXPERIENCES);
    Profile profile = identityManager.getProfile(identityManager.getOrCreateUserIdentity(username));
    List<Map<String, Object>> experiences = mutableExperiences(profile);

    // No id is set: the storage layer assigns a fresh DB sequence id
    // (SEQ_SOC_EXPERIENCE_ID) to the new experience.
    Map<String, Object> experience = new HashMap<>();
    experience.put(Profile.EXPERIENCES_COMPANY, company);
    applyExperienceFields(experience, position, skills, startDate, endDate, isCurrent, description);
    experiences.add(experience);

    return saveExperiences(username, profile, experiences);
  }

  /**
   * Updates a work experience of the current user's profile. Refused with an
   * {@code IllegalAccessException} when the platform marks the experiences as
   * not editable, unless the user is an administrator.
   *
   * @return the experiences of the current user after the change
   */
  @SneakyThrows
  public List<ExperienceModel> updateWorkExperience(String experienceId, // NOSONAR
                                                    String company,
                                                    String position,
                                                    String skills,
                                                    String startDate,
                                                    String endDate,
                                                    Boolean isCurrent,
                                                    String description) throws ObjectNotFoundException {
    if (StringUtils.isBlank(experienceId)) {
      throw new IllegalArgumentException("'experience_id' is mandatory. Call get_my_user_information first to get the experience_id.");
    }
    String username = getCurrentUserName();
    assertEditable(username, Profile.EXPERIENCES);
    Profile profile = identityManager.getProfile(identityManager.getOrCreateUserIdentity(username));
    List<Map<String, Object>> experiences = mutableExperiences(profile);
    Map<String, Object> experience = findExperience(experiences, experienceId);

    // Patch only the supplied fields, leaving omitted ones untouched.
    if (company != null) {
      experience.put(Profile.EXPERIENCES_COMPANY, company);
    }
    applyExperienceFields(experience, position, skills, startDate, endDate, isCurrent, description);

    return saveExperiences(username, profile, experiences);
  }

  /**
   * Removes a work experience from the current user's profile. Refused with an
   * {@code IllegalAccessException} when the platform marks the experiences as
   * not editable, unless the user is an administrator.
   *
   * @return the experiences of the current user after the change
   */
  @SneakyThrows
  public List<ExperienceModel> removeWorkExperience(String experienceId) throws ObjectNotFoundException {
    if (StringUtils.isBlank(experienceId)) {
      throw new IllegalArgumentException("'experience_id' is mandatory. Call get_my_user_information first to get the experience_id.");
    }
    String username = getCurrentUserName();
    assertEditable(username, Profile.EXPERIENCES);
    Profile profile = identityManager.getProfile(identityManager.getOrCreateUserIdentity(username));
    List<Map<String, Object>> experiences = mutableExperiences(profile);
    // findExperience throws ObjectNotFoundException if the id is unknown
    Map<String, Object> experience = findExperience(experiences, experienceId);
    experiences.remove(experience);

    return saveExperiences(username, profile, experiences);
  }

  // ---------------------------------------------------------------------------
  // Profile field visibility (current user)
  // ---------------------------------------------------------------------------

  /**
   * Hides or shows one of the current user's profile fields. A field the
   * platform marks as not editable is refused to a non-administrator, as
   * Social's visibility endpoint refuses it before toggling.
   *
   * @param fieldName the field
   * @param hidden true to hide it, false or null to show it
   * @return the user's field visibility after the change
   */
  @SneakyThrows
  public ProfileFieldVisibilityModel setProfileFieldVisibility(String fieldName, Boolean hidden) {
    if (StringUtils.isBlank(fieldName)) {
      throw new IllegalArgumentException("'field_name' is mandatory.");
    }
    String username = getCurrentUserName();
    List<ProfilePropertySetting> toggleable = toggleableSettings(username);
    ProfilePropertySetting setting = toggleable.stream()
                                               .filter(s -> fieldName.equals(s.getPropertyName()))
                                               .findFirst()
                                               .orElse(null);
    if (setting == null) {
      // Distinguish a field that exists but can't be hidden from a plain unknown name.
      ProfilePropertySetting existing = profilePropertyService.getProfileSettingByName(fieldName);
      if (existing != null) {
        // a hiddenable field an administrator locked is refused for that reason
        if (hiddenableSettings().stream().anyMatch(s -> s.getId().equals(existing.getId()))) {
          assertEditable(username, existing.getPropertyName());
        }
        throw new IllegalArgumentException("The '%s' field can't be hidden.".formatted(fieldName));
      }
      String validNames = toggleable.stream().map(ProfilePropertySetting::getPropertyName).collect(Collectors.joining(", "));
      throw new IllegalArgumentException("Unknown field '%s'. Toggleable fields are: %s. Call get_profile_field_visibility to see them.".formatted(fieldName,
                                                                                                                                                 validNames));
    }
    long myUserIdentityId = Long.parseLong(me().getId());
    if (Boolean.TRUE.equals(hidden)) {
      profilePropertyService.hidePropertySetting(myUserIdentityId, setting.getId());
    } else {
      profilePropertyService.showPropertySetting(myUserIdentityId, setting.getId());
    }
    return getProfileFieldVisibility();
  }

  public ProfileFieldVisibilityModel getProfileFieldVisibility() {
    long myUserIdentityId = Long.parseLong(me().getId());
    List<Long> hiddenIds = profilePropertyService.getHiddenProfilePropertyIds(myUserIdentityId);
    List<ToggleableField> toggleableFields = toggleableSettings(getCurrentUserName()).stream()
                                                                 .map(s -> new ToggleableField(s.getPropertyName(),
                                                                                               hiddenIds.contains(s.getId())))
                                                                 .toList();
    List<String> hiddenFields = hiddenableSettings().stream()
                                                    .filter(s -> hiddenIds.contains(s.getId()))
                                                    .map(ProfilePropertySetting::getPropertyName)
                                                    .toList();
    return new ProfileFieldVisibilityModel(hiddenFields, toggleableFields);
  }

  /**
   * The profile property settings whose visibility the user can toggle: the
   * hiddenable ones the user may edit, since a field an administrator locked is
   * refused to a non-administrator, as Social's visibility endpoint refuses it.
   *
   * @param username the user
   * @return the settings
   */
  private List<ProfilePropertySetting> toggleableSettings(String username) {
    boolean administrator = isAdministrator(username);
    return hiddenableSettings().stream().filter(s -> administrator || s.isEditable()).toList();
  }

  /**
   * All hiddenable profile property settings: {@code isPropertySettingHiddenable}
   * already excludes child properties and non-hiddenable flags, and the explicit
   * un-hiddenable list is left out.
   */
  private List<ProfilePropertySetting> hiddenableSettings() {
    List<String> unhiddenable = profilePropertyService.getUnhiddenableProfileProperties();
    return profilePropertyService.getPropertySettings()
                                 .stream()
                                 .filter(s -> profilePropertyService.isPropertySettingHiddenable(s.getId())
                                              && !unhiddenable.contains(s.getPropertyName()))
                                 .toList();
  }

  // ---------------------------------------------------------------------------
  // Online presence
  // ---------------------------------------------------------------------------

  /**
   * Returns the presence of a user. A guest caller gets it only for a user they
   * may view, with the same answer as {@link #getUserByUsername} for a user
   * that does not exist, is disabled or is refused.
   *
   * @throws IllegalAccessException when the caller is a guest and no enabled
   *           user they may view has this username
   */
  @SuppressWarnings("deprecation") // UserStateModel.getLastActivity has no non-deprecated replacement yet
  public OnlineStatusModel getUserOnlineStatus(String username) throws IllegalAccessException {
    Identity identity = findIdentity(username);
    checkGuestMayView(username, identity);
    if (identity == null) {
      throw new IllegalArgumentException(USER_NOT_FOUND.formatted(username));
    }
    String remoteId = identity.getRemoteId();
    boolean online = userStateService.isOnline(remoteId);
    UserStateModel state = userStateService.getUserState(remoteId);
    return new OnlineStatusModel(remoteId,
                                 online,
                                 state == null ? null : state.getStatus(),
                                 state == null || state.getLastActivity() <= 0 ? null : formatDate(state.getLastActivity()));
  }

  /**
   * Lists the online users. A guest caller gets only the users they may view.
   * The offset is the next_offset of the previous page, an opaque value
   * ({@link PageTokenService}) that holds a position in the list of online
   * users, and the page gives the one of the next page
   * ({@link UserToolUtils#viewablePage}).
   */
  @SuppressWarnings("deprecation") // UserStateModel.getLastActivity has no non-deprecated replacement yet
  public UsersPageModel<OnlineStatusModel> listOnlineUsers(String offset, Integer limit) {
    String caller = getCurrentUserName();
    String list = "list_online_users";
    int pageOffset = pageTokenService.positionOf(offset, caller, list);
    List<UserStateModel> online = userStateService.online();
    if (online == null) {
      return new UsersPageModel<>(Collections.emptyList(), null, false);
    }
    AtomicInteger checks = new AtomicInteger();
    ViewablePage<UserStateModel> page = viewablePage(online.subList(Math.min(pageOffset, online.size()), online.size()).iterator(),
                                                     pageOffset,
                                                     UserStateModel::getUserId,
                                                     viewableBy(userAcl, getCurrentUserAclIdentity(), checks),
                                                     checks,
                                                     clampLimit(limit, DEFAULT_LIMIT));
    String next = pageTokenService.tokenOf(page.nextOffset(), caller, list);
    return new UsersPageModel<>(page.items()
                                    .stream()
                                    .map(state -> new OnlineStatusModel(state.getUserId(),
                                                                        true,
                                                                        state.getStatus(),
                                                                        state.getLastActivity() <= 0 ? null
                                                                                                     : formatDate(state.getLastActivity())))
                                    .toList(),
                                next,
                                next != null);
  }

  /**
   * Checks whether the given identity is the receiver of a relationship, the
   * only side allowed to accept or refuse a connection request.
   */
  private boolean isReceiver(Relationship relationship, Identity identity) {
    return relationship.getReceiver() != null && StringUtils.equals(relationship.getReceiver().getId(), identity.getId());
  }

  private Identity me() {
    return identityManager.getOrCreateUserIdentity(getCurrentUserName());
  }

  /**
   * Refuses, in an answer limited to a space, a user who does not exist, is
   * disabled or whom some member of that space may not view, with one answer
   * for the three: a user who is a member passes with no check, and any other
   * user is checked against each member, up to one VIEW check per member,
   * stopping at the first one refused. An acting identity that cannot be read
   * refuses the call ({@link #getScopeSpaceId()} throws).
   */
  private void checkEveryReaderMayView(Identity identity) throws IllegalAccessException {
    Long scopeSpaceId = getScopeSpaceId();
    if (scopeSpaceId != null) {
      if (identity == null || !identity.isEnable()) {
        throw new IllegalAccessException(PERSON_NOT_SHAREABLE_HERE);
      }
      Space readersSpace = spaceService.getSpaceById(scopeSpaceId);
      if (!UserToolUtils.viewableByEveryReader(userAcl, readersSpace == null ? null : readersSpace.getMembers(), new AtomicInteger())
                        .test(identity.getRemoteId())) {
        throw new IllegalAccessException(PERSON_NOT_SHAREABLE_HERE);
      }
    }
  }

  /**
   * @return the space the current call is limited to, null when it isn't
   * @throws IllegalStateException when the call's identity can't be read
   */
  protected Long getScopeSpaceId() {
    ActingIdentity actingIdentity = McpToolUtils.getCurrentActingIdentity();
    return actingIdentity == null ? null : actingIdentity.spaceScope();
  }

  private Identity requireIdentity(String username) {
    Identity identity = findIdentity(username);
    if (identity == null) {
      throw new IllegalArgumentException(USER_NOT_FOUND.formatted(username));
    }
    return identity;
  }

  /**
   * Loads a batch of connections, from the given position.
   */
  @SneakyThrows
  private Identity[] loadConnections(ListAccess<Identity> listAccess, int from, int size) {
    return listAccess.load(from, size);
  }

  private Identity findIdentity(String username) {
    if (StringUtils.isBlank(username)) {
      throw new IllegalArgumentException("'username' is mandatory");
    }
    String remoteId = username.startsWith("@") ? username.substring(1) : username;
    return identityManager.getOrCreateUserIdentity(remoteId);
  }

  /**
   * Tells whether the caller is a guest with a relationship (any the
   * platform keeps: a request received or sent, a connection, an ignored one) with the given user; reads no
   * relationship for any other caller.
   */
  private boolean isGuestRelatedTo(Identity identity) {
    return identity != null
           && UserAclPlugin.isGuest(getCurrentUserAclIdentity())
           && relationshipManager.get(me(), identity) != null;
  }

  /**
   * Refuses a guest caller ({@link UserAclPlugin#isGuest}) a user that does not
   * exist, is disabled, or that social's user ACL plugin does not grant them
   * with VIEW, checked on the username of the identity found, with one answer
   * for the three so that it does not tell whether an account exists. Any other
   * caller passes.
   */
  private void checkGuestMayView(String username, Identity identity) throws IllegalAccessException {
    checkGuestMayReach(username, identity, false);
  }

  /**
   * Refuses a guest caller a user as {@link #checkGuestMayView} does, unless
   * the guest already has a relationship with that enabled user, which the
   * guest may then answer or withdraw.
   */
  private void checkGuestMayReach(String username, Identity identity, boolean related) throws IllegalAccessException {
    org.exoplatform.services.security.Identity viewer = getCurrentUserAclIdentity();
    if (UserAclPlugin.isGuest(viewer)
        && (identity == null || !identity.isEnable()
            || (!related && !userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, identity.getRemoteId(), viewer)))) {
      throw new IllegalAccessException(UserToolUtils.USER_ACCESS_DENIED.formatted(username));
    }
  }

  private UserModel user(String username) {
    String viewer = getCurrentUserName();
    return toUserModel(identityManager,
                       profilePropertyService,
                       userAcl,
                       translationService,
                       portalConfigService,
                       username,
                       viewer,
                       getCurrentUserLocale(viewer),
                       false);
  }

  private List<UserModel> toUserModels(Identity[] identities) {
    if (ArrayUtils.isEmpty(identities)) {
      return Collections.emptyList();
    }
    return Stream.of(identities)
                 .map(Identity::getRemoteId)
                 .map(this::user)
                 .toList();
  }

  private boolean setIfPresent(Profile profile, String propertyName, String value) {
    if (value == null) {
      return false;
    }
    profile.setProperty(propertyName, value);
    return true;
  }

  /**
   * Refuses a provided value for a profile field that is not editable, unless
   * the user is an administrator. Absent values are ignored, as they leave the
   * field untouched.
   */
  private void assertEditable(String username, String propertyName, String value) throws IllegalAccessException {
    if (value == null) {
      return;
    }
    assertEditable(username, propertyName);
  }

  /**
   * Refuses a write to a profile field that is not editable, unless the user is
   * an administrator, as the social REST layer does for every profile field.
   */
  private void assertEditable(String username, String propertyName) throws IllegalAccessException {
    ProfilePropertySetting propertySetting = profilePropertyService.getProfileSettingByName(propertyName);
    if (propertySetting != null
        && !propertySetting.isEditable()
        && !isAdministrator(username)) {
      throw new IllegalAccessException("Not allowed to update non modifiable field '%s'".formatted(propertyName));
    }
  }

  private boolean isAdministrator(String username) {
    return userAcl.getUserIdentity(username).isMemberOf(userAcl.getAdminGroups());
  }

  /**
   * {@code Profile.CONTACT_URLS} is stored as a {@code List<Map<String,String>>}
   * where each entry maps the url to itself (key == value == url), matching how
   * the social REST layer and storage persist urls. Accepts a comma-separated
   * list of urls; an empty (but non-null) value clears the urls.
   */
  private boolean setUrlsIfPresent(Profile profile, String urls) {
    if (urls == null) {
      return false;
    }
    List<Map<String, String>> urlList = new ArrayList<>();
    for (String url : urls.split(",")) {
      String trimmed = url.trim();
      if (!trimmed.isEmpty()) {
        Map<String, String> urlMap = new HashMap<>();
        urlMap.put(trimmed, trimmed);
        urlList.add(urlMap);
      }
    }
    profile.setProperty(Profile.CONTACT_URLS, urlList);
    return true;
  }

  @SuppressWarnings("unchecked")
  private List<Map<String, Object>> mutableExperiences(Profile profile) {
    List<Map<String, Object>> experiences = new ArrayList<>();
    Object raw = profile.getProperty(Profile.EXPERIENCES);
    if (raw instanceof List<?> list) {
      for (Object item : list) {
        if (item instanceof Map<?, ?> map) {
          experiences.add(new HashMap<>((Map<String, Object>) map));
        }
      }
    }
    return experiences;
  }

  private Map<String, Object> findExperience(List<Map<String, Object>> experiences,
                                             String experienceId) throws ObjectNotFoundException {
    return experiences.stream()
                      .filter(e -> experienceId.equals(String.valueOf(e.get(Profile.EXPERIENCES_ID))))
                      .findFirst()
                      .orElseThrow(() -> new ObjectNotFoundException("No work experience found with experience_id '%s'. Call get_my_user_information to list your experiences and their experience_id.".formatted(experienceId)));
  }

  private void applyExperienceFields(Map<String, Object> experience, // NOSONAR
                                     String position,
                                     String skills,
                                     String startDate,
                                     String endDate,
                                     Boolean isCurrent,
                                     String description) {
    if (position != null) {
      experience.put(Profile.EXPERIENCES_POSITION, position);
    }
    if (skills != null) {
      experience.put(Profile.EXPERIENCES_SKILLS, skills);
    }
    if (description != null) {
      experience.put(Profile.EXPERIENCES_DESCRIPTION, description);
    }
    if (startDate != null) {
      experience.put(Profile.EXPERIENCES_START_DATE, normalizeExperienceDate(startDate, "start_date"));
    }
    if (endDate != null) {
      experience.put(Profile.EXPERIENCES_END_DATE, normalizeExperienceDate(endDate, "end_date"));
    }
    if (Boolean.TRUE.equals(isCurrent)) {
      // The platform derives "is current" from the absence of an end date, so
      // an ongoing experience must not carry one.
      experience.remove(Profile.EXPERIENCES_END_DATE);
      experience.put(Profile.EXPERIENCES_IS_CURRENT, Boolean.TRUE);
    } else if (Boolean.FALSE.equals(isCurrent)) {
      experience.put(Profile.EXPERIENCES_IS_CURRENT, Boolean.FALSE);
    }
  }

  /**
   * Work-experience dates are persisted in a {@code VARCHAR(10)} column, i.e. as
   * an ISO local date ({@code yyyy-MM-dd}). We accept an ISO local date or a full
   * ISO date-time and normalize it to {@code yyyy-MM-dd}.
   */
  private String normalizeExperienceDate(String date, String fieldName) {
    if (StringUtils.isBlank(date)) {
      return null;
    }
    try {
      return LocalDate.parse(date.trim()).toString();
    } catch (DateTimeParseException e) {
      try {
        return OffsetDateTime.parse(date.trim()).toLocalDate().toString();
      } catch (DateTimeParseException e2) {
        throw new IllegalArgumentException("Invalid '%s' value '%s'. Provide the date in ISO format yyyy-MM-dd (e.g. 2024-01-15).".formatted(fieldName, date));
      }
    }
  }

  private List<ExperienceModel> saveExperiences(String username, Profile profile, List<Map<String, Object>> experiences) {
    profile.setProperty(Profile.EXPERIENCES, experiences);
    identityManager.updateProfile(profile, username, true);
    // Re-read to reflect storage-generated ids and derived isCurrent values.
    Profile updated = identityManager.getProfile(identityManager.getOrCreateUserIdentity(username));
    return buildExperiences(updated);
  }

}
