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

import static io.meeds.mcp.server.tool.util.SpaceToolUtils.getUserRoles;
import static io.meeds.mcp.server.tool.util.SpaceToolUtils.toSpaceModel;
import static io.meeds.mcp.server.tool.util.SpaceToolUtils.toSpaceRegistration;
import static io.meeds.mcp.server.tool.util.SpaceToolUtils.toSpaceVisibility;
import static io.meeds.mcp.server.tool.util.McpToolPluginUtils.MAX_LIMIT;
import static io.meeds.mcp.server.tool.util.SpaceToolUtils.withJoinedDate;
import static io.meeds.mcp.server.tool.util.McpToolPluginUtils.clampLimit;
import static io.meeds.mcp.server.tool.util.McpToolPluginUtils.getInteger;
import static io.meeds.mcp.server.tool.util.McpToolPluginUtils.parseInstantArgument;
import static io.meeds.mcp.server.tool.util.UserToolUtils.getUserIdentities;
import static io.meeds.mcp.server.tool.util.UserToolUtils.toUserModel;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.ArrayUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.commons.file.services.FileService;
import org.exoplatform.commons.utils.ListAccess;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.portal.config.UserPortalConfigService;
import org.exoplatform.social.attachment.AttachmentService;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.model.AvatarAttachment;
import org.exoplatform.social.core.model.BannerAttachment;
import org.exoplatform.social.core.profileproperty.ProfilePropertyService;
import org.exoplatform.social.core.space.SpaceException;
import org.exoplatform.social.core.space.SpaceFilter;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.upload.UploadService;

import io.meeds.mcp.server.model.ActingIdentity;
import io.meeds.mcp.server.plugin.McpToolPlugin;
import io.meeds.mcp.server.tool.constant.Registration;
import io.meeds.mcp.server.tool.constant.SpaceRole;
import io.meeds.mcp.server.tool.constant.Visibility;
import io.meeds.mcp.server.tool.model.SpaceJoinRequestModel;
import io.meeds.mcp.server.tool.model.SpaceJoinRequestsPageModel;
import io.meeds.mcp.server.tool.model.SpaceMemberModel;
import io.meeds.mcp.server.tool.model.SpaceModel;
import io.meeds.mcp.server.tool.model.SpaceSummaryModel;
import io.meeds.mcp.server.tool.model.SubSpacesPageModel;
import io.meeds.mcp.server.tool.model.UserModel;
import io.meeds.mcp.server.tool.util.UploadToolUtils;
import io.meeds.mcp.server.util.McpToolUtils;
import io.meeds.social.space.constant.SpaceRegistration;
import io.meeds.social.space.constant.SpaceVisibility;
import io.meeds.social.space.template.model.SpaceTemplate;
import io.meeds.social.space.template.service.SpaceTemplateService;
import io.meeds.social.translation.service.TranslationService;

import lombok.SneakyThrows;

@Service
public class SpaceMcpTool implements McpToolPlugin {

  /**
   * The loads a page of sub-spaces makes at most under a space scope, each of
   * {@code limit} sub-spaces, so a parent whose sub-spaces are mostly hidden
   * can't make one call read them all.
   */
  static final int                MAX_SCOPED_SUB_SPACES_LOADS = 5;

  /**
   * The loads a page of the join requests of every managed space makes at
   * most, each of {@code limit} requests, so a run of requesters whose
   * profiles can't be shown can't make one call read the whole list.
   */
  static final int                MAX_JOIN_REQUESTS_LOADS  = 5;

  private static final String     MSG_JOIN_REQUESTS_SPACE_REQUIRED = "A call limited to a space lists the join requests of that space only: send its space_id.";

  private static final String     MSG_SPACE_DOESN_T_EXIST  = "Space with Id '%s' doesn't exist";

  private static final String     MSG_SPACE_USER_NOT_ADMIN = "Space with Id '%s' can't be managed by current user";

  private static final String     MSG_SPACE_ONLY_MANAGER   = "User '%s' is the only manager of space '%s'. Promote another member to manager first.";

  private static final String     MSG_SPACE_ALL_MANAGERS   = "Removing these users would leave space '%s' without a manager. Promote another member to manager first.";

  private static final String     MSG_SPACE_USER_NOT_DELETER = "Space with Id '%s' can't be deleted by current user";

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
  private SpaceTemplateService    spaceTemplateService;

  @Autowired
  private AttachmentService       attachmentService;

  @Autowired
  private FileService             fileService;

  @Autowired
  private UploadService           uploadService;

  public SpaceModel createSpace(long spaceTemplateId, // NOSONAR
                                String name,
                                String description,
                                Visibility visibility,
                                Registration registration,
                                List<String> usernamesToInvite,
                                Long parentSpaceId) throws SpaceException {
    Space spaceToCreate = new Space();
    spaceToCreate.setTemplateId(spaceTemplateId);
    spaceToCreate.setDisplayName(name);
    spaceToCreate.setDescription(description);
    SpaceVisibility spaceVisibility = toSpaceVisibility(visibility);
    spaceToCreate.setVisibility(spaceVisibility == null ? null : spaceVisibility.name().toLowerCase());
    SpaceRegistration spaceRegistration = toSpaceRegistration(registration);
    spaceToCreate.setRegistration(spaceRegistration == null ? null : spaceRegistration.name().toLowerCase());
    String currentUsername = getCurrentUserName();
    Space createdSpace;
    if (parentSpaceId != null && parentSpaceId > 0) {
      Space parentSpace = spaceService.getSpaceById(parentSpaceId);
      if (parentSpace == null) {
        throw new IllegalArgumentException("Parent space with id '%s' doesn't exist. Use get_my_spaces or get_all_spaces to find a valid parent space.".formatted(parentSpaceId));
      }
      checkSubspaceAllowed(parentSpace, spaceTemplateId);
      createdSpace = spaceService.createSpace(spaceToCreate,
                                              currentUsername,
                                              getUserIdentities(identityManager, usernamesToInvite),
                                              parentSpaceId);
    } else {
      createdSpace = spaceService.createSpace(spaceToCreate,
                                              currentUsername,
                                              getUserIdentities(identityManager, usernamesToInvite));
    }
    return toSpaceModel(spaceService, createdSpace, currentUsername);
  }

  /**
   * Updates the settings of a space the current user manages. The current user
   * is the editor of the update, as in the Social REST endpoint.
   *
   * @param spaceId the space
   * @param name the new display name, ignored when blank
   * @param description the new description, ignored when blank
   * @param visibility the new visibility, ignored when null
   * @param registration the new registration, ignored when null
   * @return the updated space
   */
  @SneakyThrows
  public SpaceModel updateSpaceSettings(long spaceId,
                                        String name,
                                        String description,
                                        Visibility visibility,
                                        Registration registration) {
    Space spaceToUpdate = spaceService.getSpaceById(spaceId);
    if (spaceToUpdate == null) {
      throw new ObjectNotFoundException("Space with id '%s' doesn't exists. Use 'get_managed_spaces' (using 'query' param for searched keyword) Tool to retrieve a space which the user will be able to update.");
    } else if (!spaceService.canManageSpace(spaceToUpdate, getCurrentUserName())) {
      throw new IllegalAccessException("Space with id '%s' isn't editable by current user.");
    }
    if (StringUtils.isNotBlank(name)) {
      spaceToUpdate.setDisplayName(name);
    }
    if (StringUtils.isNotBlank(description)) {
      spaceToUpdate.setDescription(description);
    }
    SpaceVisibility spaceVisibility = toSpaceVisibility(visibility);
    if (spaceVisibility != null) {
      spaceToUpdate.setVisibility(spaceVisibility.name().toLowerCase());
    }
    SpaceRegistration spaceRegistration = toSpaceRegistration(registration);
    if (spaceRegistration != null) {
      spaceToUpdate.setRegistration(spaceRegistration.name().toLowerCase());
    }
    String currentUsername = getCurrentUserName();
    spaceToUpdate.setEditor(currentUsername);
    Space updatedSpace = spaceService.updateSpace(spaceToUpdate);
    return toSpaceModel(spaceService, updatedSpace, currentUsername);
  }

  @SneakyThrows
  public List<SpaceModel> getAllSpaces(String query,
                                       Integer offset,
                                       Integer limit) {

    String currentUsername = getCurrentUserName();
    ListAccess<Space> spacesListAccess = spaceService.getAccessibleSpacesByFilter(currentUsername, new SpaceFilter(query));
    Space[] spaces = spacesListAccess.load(getInteger(offset, DEFAULT_OFFSET), clampLimit(limit, DEFAULT_LIMIT));
    return spaces == null ? Collections.emptyList() :
                          Stream.of(spaces)
                                .map(s -> toSpaceModel(spaceService, s, currentUsername))
                                .toList();
  }

  @SneakyThrows
  public List<SpaceModel> getMySpaces(String query,
                                      Integer offset,
                                      Integer limit) {
    String currentUsername = getCurrentUserName();
    ListAccess<Space> spacesListAccess = spaceService.getMemberSpacesByFilter(currentUsername, new SpaceFilter(query));
    Space[] spaces = spacesListAccess.load(getInteger(offset, DEFAULT_OFFSET), clampLimit(limit, DEFAULT_LIMIT));
    return spaces == null ? Collections.emptyList() :
                          Stream.of(spaces)
                                .map(s -> withJoinedDate(spaceService, toSpaceModel(spaceService, s, currentUsername), currentUsername))
                                .toList();
  }

  @SneakyThrows
  public long countMySpaces(String query) {
    String currentUsername = getCurrentUserName();
    ListAccess<Space> spacesListAccess = spaceService.getMemberSpacesByFilter(currentUsername, new SpaceFilter(query));
    return spacesListAccess.getSize();
  }

  @SneakyThrows
  public List<SpaceModel> getManagedSpaces(String query,
                                           Integer offset,
                                           Integer limit) {
    String currentUsername = getCurrentUserName();
    ListAccess<Space> spacesListAccess = spaceService.getManagerSpacesByFilter(currentUsername, new SpaceFilter(query));
    Space[] spaces = spacesListAccess.load(getInteger(offset, DEFAULT_OFFSET), clampLimit(limit, DEFAULT_LIMIT));
    return spaces == null ? Collections.emptyList() :
                          Stream.of(spaces)
                                .map(s -> withJoinedDate(spaceService, toSpaceModel(spaceService, s, currentUsername), currentUsername))
                                .toList();
  }

  @SneakyThrows
  public SpaceModel getSpaceById(long spaceId) {
    String currentUsername = getCurrentUserName();
    Space space = spaceService.getSpaceById(spaceId);
    if (space == null
        || (Space.HIDDEN.equals(space.getVisibility())
            && !spaceService.canViewSpace(space, currentUsername))) {
      return null;
    } else {
      return withJoinedDate(spaceService, toSpaceModel(spaceService, space, currentUsername), currentUsername);
    }
  }

  public List<UserModel> listUsersOfSpaceByRole(long spaceId,
                                                SpaceRole spaceRole,
                                                Integer offset,
                                                Integer limit) {
    String currentUsername = getCurrentUserName();
    Space space = spaceService.getSpaceById(spaceId);
    if (space != null
        && (!Space.HIDDEN.equals(space.getVisibility())
            || spaceService.canViewSpace(space, currentUsername))) {
      String[] usernames = switch (spaceRole) {
      case MANAGER:
        yield space.getManagers();
      case REDACTOR:
        yield space.getRedactors();
      case PUBLISHER:
        yield space.getPublishers();
      case INVITED:
        yield space.getInvitedUsers();
      case PENDING:
        yield space.getPendingUsers();
      default:
        yield space.getMembers();
      };
      if (ArrayUtils.isNotEmpty(usernames)) {
        return Stream.of(usernames)
                     .skip(getInteger(offset, DEFAULT_OFFSET))
                     .limit(clampLimit(limit, DEFAULT_LIMIT))
                     .map(u -> toUserModel(identityManager,
                                           profilePropertyService,
                                           userAcl,
                                           translationService,
                                           portalConfigService,
                                           u,
                                           currentUsername,
                                           getLocale(null),
                                           false))
                     .filter(Objects::nonNull)
                     .toList();
      }
    }
    return Collections.emptyList();
  }

  public void inviteUsersToSpace(long spaceId,
                                 List<String> usernamesToInvite) {
    String currentUsername = getCurrentUserName();
    Space space = spaceService.getSpaceById(spaceId);
    if (space == null) {
      throw new IllegalStateException(MSG_SPACE_DOESN_T_EXIST.formatted(spaceId));
    } else if (!spaceService.canManageSpace(space, currentUsername)) {
      throw new IllegalStateException(MSG_SPACE_USER_NOT_ADMIN.formatted(spaceId));
    } else if (CollectionUtils.isNotEmpty(usernamesToInvite)) {
      usernamesToInvite.forEach(u -> spaceService.addInvitedUser(space, u.startsWith("@") ? u.substring(1) : u));
    }
  }

  /**
   * Removes users from a space the current user manages. Refused before any
   * removal when one of them is the space's only manager, or when the list
   * holds every manager; each user is then checked again against the space as
   * stored, right before its removal, so that a change made elsewhere before
   * that read is taken into account. The read and the removal are not one
   * transaction: a manager demoted or removed elsewhere between them, by a
   * concurrent removal of the other manager among others, can still leave the
   * space without one. A refusal at that point leaves the users removed before
   * it removed. The current user is the editor of each removal, as in the
   * Social REST endpoint.
   *
   * @param spaceId the space
   * @param usernamesToRemove the users, possibly prefixed with "@"
   * @throws IllegalStateException when the space doesn't exist, the current
   *           user can't manage it, or a removal would leave it without a
   *           manager
   */
  public void removeUsersFromSpace(long spaceId,
                                   List<String> usernamesToRemove) {
    String currentUsername = getCurrentUserName();
    Space space = spaceService.getSpaceById(spaceId);
    if (space == null) {
      throw new IllegalStateException(MSG_SPACE_DOESN_T_EXIST.formatted(spaceId));
    } else if (!spaceService.canManageSpace(space, currentUsername)) {
      throw new IllegalStateException(MSG_SPACE_USER_NOT_ADMIN.formatted(spaceId));
    } else if (CollectionUtils.isNotEmpty(usernamesToRemove)) {
      List<String> usernames = usernamesToRemove.stream().map(this::normalize).distinct().toList();
      usernames.forEach(u -> checkNotOnlyManager(space, u));
      checkKeepsAManager(space, usernames);
      // the managers may change elsewhere while the list is removed: each
      // user is checked against the space as stored right before its removal
      usernames.forEach(u -> {
        Space current = spaceService.getSpaceById(spaceId);
        if (current == null) {
          throw new IllegalStateException(MSG_SPACE_DOESN_T_EXIST.formatted(spaceId));
        }
        checkNotOnlyManager(current, u);
        current.setEditor(currentUsername);
        spaceService.removeMember(current, u);
      });
    }
  }

  public void setUserRoleInSpace(long spaceId,
                                 String username,
                                 SpaceRole spaceRole) {
    Space space = spaceService.getSpaceById(spaceId);
    if (space == null) {
      throw new IllegalStateException(MSG_SPACE_DOESN_T_EXIST.formatted(spaceId));
    } else if (!spaceService.canManageSpace(space, getCurrentUserName())) {
      throw new IllegalStateException(MSG_SPACE_USER_NOT_ADMIN.formatted(spaceId));
    } else if (!spaceService.isMember(space, username)) {
      throw new IllegalStateException("User '%s' isn't member of the space '%s' yet. Invite it before changing its role inside the space.".formatted(username,
                                                                                                                                                     spaceId));
    }
    switch (spaceRole) {
    case MANAGER: {
      spaceService.setManager(space, username, true);
      break;
    }
    case REDACTOR: {
      spaceService.addRedactor(space, username);
      break;
    }
    case PUBLISHER: {
      spaceService.addPublisher(space, username);
      break;
    }
    default:
      throw new IllegalArgumentException("Unexpected value: " + spaceRole);
    }
  }

  /**
   * Removes a role of a member of a space the current user manages. The
   * current user is the editor of the change, as in the Social REST endpoint.
   *
   * @param spaceId the space
   * @param username the member
   * @param spaceRole the role to remove
   * @throws IllegalStateException when the space doesn't exist, the current
   *           user can't manage it, the user isn't a member of it, or the role
   *           is the manager one of its only manager
   */
  public void removeUserRoleInSpace(long spaceId,
                                    String username,
                                    SpaceRole spaceRole) {
    Space space = spaceService.getSpaceById(spaceId);
    if (space == null) {
      throw new IllegalStateException(MSG_SPACE_DOESN_T_EXIST.formatted(spaceId));
    } else if (!spaceService.canManageSpace(space, getCurrentUserName())) {
      throw new IllegalStateException(MSG_SPACE_USER_NOT_ADMIN.formatted(spaceId));
    } else if (!spaceService.isMember(space, username)) {
      throw new IllegalStateException("User '%s' isn't member of the space '%s' yet, thus it doesn't have any role inside it yet.".formatted(username,
                                                                                                                                             spaceId));
    }
    space.setEditor(getCurrentUserName());
    switch (spaceRole) {
    case MANAGER: {
      checkNotOnlyManager(space, username);
      spaceService.setManager(space, username, false);
      break;
    }
    case REDACTOR: {
      spaceService.removeRedactor(space, username);
      break;
    }
    case PUBLISHER: {
      spaceService.removePublisher(space, username);
      break;
    }
    default:
      throw new IllegalArgumentException("Unexpected value: " + spaceRole);
    }
  }

  /**
   * Sets a space's avatar from an image provided as exactly one of an http(s)
   * URL, a base64 string, an ACL-checked reference to a readable platform
   * attachment, or the upload id of a file the current user sent with
   * {@code start_upload}. Only a manager of the space may change it.
   *
   * @param spaceId the space
   * @param imageUrl the public http(s) URL of the image, or null
   * @param imageBase64 the base64 bytes of the image, or null
   * @param attachmentObjectType the type of the object holding an attachment
   *          to use, or null
   * @param attachmentObjectId the id of the object holding an attachment to
   *          use, or null
   * @param uploadId the upload id of an image the current user uploaded, or
   *          null; consumed by the call
   * @return the updated space
   * @throws IllegalAccessException when the user does not manage the space, or
   *           may not read the attachment
   * @throws ObjectNotFoundException when the space, the attachment or the
   *           upload does not exist
   */
  public SpaceModel setSpaceAvatar(long spaceId,
                                   String imageUrl,
                                   String imageBase64,
                                   String attachmentObjectType,
                                   String attachmentObjectId,
                                   String uploadId) throws IllegalAccessException, ObjectNotFoundException {
    return setSpaceImage(spaceId,
                         true,
                         new UploadToolUtils.ImageSource(imageUrl, imageBase64, attachmentObjectType, attachmentObjectId, uploadId));
  }

  /**
   * Sets a space's banner from an image provided as exactly one of an http(s)
   * URL, a base64 string, an ACL-checked reference to a readable platform
   * attachment, or the upload id of a file the current user sent with
   * {@code start_upload}. Only a manager of the space may change it.
   *
   * @param spaceId the space
   * @param imageUrl the public http(s) URL of the image, or null
   * @param imageBase64 the base64 bytes of the image, or null
   * @param attachmentObjectType the type of the object holding an attachment
   *          to use, or null
   * @param attachmentObjectId the id of the object holding an attachment to
   *          use, or null
   * @param uploadId the upload id of an image the current user uploaded, or
   *          null; consumed by the call
   * @return the updated space
   * @throws IllegalAccessException when the user does not manage the space, or
   *           may not read the attachment
   * @throws ObjectNotFoundException when the space, the attachment or the
   *           upload does not exist
   */
  public SpaceModel setSpaceBanner(long spaceId,
                                   String imageUrl,
                                   String imageBase64,
                                   String attachmentObjectType,
                                   String attachmentObjectId,
                                   String uploadId) throws IllegalAccessException, ObjectNotFoundException {
    return setSpaceImage(spaceId,
                         false,
                         new UploadToolUtils.ImageSource(imageUrl, imageBase64, attachmentObjectType, attachmentObjectId, uploadId));
  }

  // ---------------------------------------------------------------------------
  // Self-service membership (acting as the current user)
  // ---------------------------------------------------------------------------

  public SpaceModel joinSpace(long spaceId) throws ObjectNotFoundException {
    String currentUsername = getCurrentUserName();
    Space space = requireSpace(spaceId);
    if (spaceService.isMember(space, currentUsername)) {
      throw new IllegalStateException("You are already a member of space '%s'.".formatted(space.getDisplayName()));
    }
    if (!Space.OPEN.equals(space.getRegistration())) {
      throw new IllegalStateException("Space '%s' can't be joined directly. If it requires validation use request_to_join_space, otherwise you need an invitation.".formatted(space.getDisplayName()));
    }
    spaceService.addMember(space, currentUsername);
    return toSpaceModel(spaceService, space, currentUsername);
  }

  public SpaceModel requestToJoinSpace(long spaceId) throws ObjectNotFoundException {
    String currentUsername = getCurrentUserName();
    Space space = requireSpace(spaceId);
    if (spaceService.isMember(space, currentUsername)) {
      throw new IllegalStateException("You are already a member of space '%s'.".formatted(space.getDisplayName()));
    } else if (spaceService.isPendingUser(space, currentUsername)) {
      throw new IllegalStateException("You already have a pending join request for space '%s'.".formatted(space.getDisplayName()));
    }
    if (Space.OPEN.equals(space.getRegistration())) {
      spaceService.addMember(space, currentUsername);
    } else if (Space.VALIDATION.equals(space.getRegistration())) {
      spaceService.addPendingUser(space, currentUsername);
    } else {
      throw new IllegalStateException("Space '%s' is invitation-only; you can't request to join it.".formatted(space.getDisplayName()));
    }
    return toSpaceModel(spaceService, space, currentUsername);
  }

  public SpaceModel cancelJoinRequest(long spaceId) throws ObjectNotFoundException {
    String currentUsername = getCurrentUserName();
    Space space = requireSpace(spaceId);
    if (!spaceService.isPendingUser(space, currentUsername)) {
      throw new IllegalStateException("You have no pending join request for space '%s'.".formatted(space.getDisplayName()));
    }
    spaceService.removePendingUser(space, currentUsername);
    return toSpaceModel(spaceService, space, currentUsername);
  }

  public SpaceModel leaveSpace(long spaceId) throws ObjectNotFoundException {
    String currentUsername = getCurrentUserName();
    Space space = requireSpace(spaceId);
    if (!spaceService.isMember(space, currentUsername)) {
      throw new IllegalStateException("You are not a member of space '%s'.".formatted(space.getDisplayName()));
    }
    if (spaceService.isManager(space, currentUsername) && space.getManagers().length <= 1) {
      throw new IllegalStateException("You are the only manager of space '%s'. Promote another member to manager before leaving.".formatted(space.getDisplayName()));
    }
    spaceService.removeMember(space, currentUsername);
    return toSpaceModel(spaceService, space, currentUsername);
  }

  public SpaceModel acceptSpaceInvitation(long spaceId) throws ObjectNotFoundException {
    String currentUsername = getCurrentUserName();
    Space space = requireSpace(spaceId);
    if (!spaceService.isInvitedUser(space, currentUsername)) {
      throw new IllegalStateException("You have no invitation to space '%s'.".formatted(space.getDisplayName()));
    }
    spaceService.addMember(space, currentUsername);
    return toSpaceModel(spaceService, space, currentUsername);
  }

  public SpaceModel declineSpaceInvitation(long spaceId) throws ObjectNotFoundException {
    String currentUsername = getCurrentUserName();
    Space space = requireSpace(spaceId);
    if (!spaceService.isInvitedUser(space, currentUsername)) {
      throw new IllegalStateException("You have no invitation to space '%s'.".formatted(space.getDisplayName()));
    }
    spaceService.removeInvitedUser(space, currentUsername);
    return toSpaceModel(spaceService, space, currentUsername);
  }

  /**
   * Lists the pending requests to join a space, or, without a space, those of
   * every space the current user is a manager of, in one call. A page holds
   * at most {@code limit} requests and may hold fewer while more follow, when
   * a requester's profile can't be shown: the next page starts at the page's
   * {@code next_offset}, absent once the list has ended.
   *
   * @param spaceId the space, or null for every space the current user is a
   *          manager of
   * @param offset the index of the first request, 0 by default
   * @param limit the most requests, 10 by default and 100 at most
   * @return the page of requests, each with its space and its requester
   * @throws ObjectNotFoundException when the space doesn't exist
   * @throws IllegalStateException when the current user can't manage the
   *           space, or when a call limited to a space names none
   */
  public SpaceJoinRequestsPageModel listSpaceJoinRequests(Long spaceId,
                                                          Integer offset,
                                                          Integer limit) throws ObjectNotFoundException {
    String currentUsername = getCurrentUserName();
    int position = getInteger(offset, DEFAULT_OFFSET);
    if (position < 0) {
      throw new IllegalArgumentException("The offset must be zero or more.");
    }
    int pageSize = clampLimit(limit, DEFAULT_LIMIT);
    if (spaceId == null) {
      if (getScopeSpaceId() != null) {
        throw new IllegalStateException(MSG_JOIN_REQUESTS_SPACE_REQUIRED);
      }
      return listJoinRequestsOfManagedSpaces(currentUsername, position, pageSize);
    }
    Space space = requireSpace(spaceId);
    if (!spaceService.canManageSpace(space, currentUsername)) {
      throw new IllegalStateException(MSG_SPACE_USER_NOT_ADMIN.formatted(spaceId));
    }
    String[] pendingUsers = space.getPendingUsers();
    if (ArrayUtils.isEmpty(pendingUsers)) {
      return new SpaceJoinRequestsPageModel(Collections.emptyList(), null);
    }
    SpaceSummaryModel spaceSummary = new SpaceSummaryModel(spaceId, space.getDisplayName());
    List<SpaceJoinRequestModel> requests = new ArrayList<>();
    while (position < pendingUsers.length && requests.size() < pageSize) {
      UserModel requester = user(pendingUsers[position++], currentUsername);
      if (requester != null) {
        requests.add(new SpaceJoinRequestModel(spaceSummary, requester));
      }
    }
    return new SpaceJoinRequestsPageModel(requests, position < pendingUsers.length ? position : null);
  }

  /**
   * Lists the pending join requests of every space where the current user is
   * a manager, as social's requests to manage list them, from where the last
   * page stopped: it loads again until the page holds {@code pageSize}
   * requests or the list ends, at most {@link #MAX_JOIN_REQUESTS_LOADS} times,
   * so a page whose requesters can't be shown is not read as the list's end.
   *
   * @param currentUsername the user who asks
   * @param offset the index of the first request
   * @param pageSize the most requests of the page
   * @return the page of requests, with the offset the next one starts at
   */
  @SneakyThrows
  private SpaceJoinRequestsPageModel listJoinRequestsOfManagedSpaces(String currentUsername,
                                                                     int offset,
                                                                     int pageSize) {
    ListAccess<Space> requestsListAccess = spaceService.getPendingSpaceRequestsToManage(currentUsername);
    List<SpaceJoinRequestModel> requests = new ArrayList<>();
    int position = offset;
    for (int load = 0; load < MAX_JOIN_REQUESTS_LOADS; load++) {
      Space[] spaces = requestsListAccess.load(position, pageSize);
      int loaded = spaces == null ? 0 : spaces.length;
      int read = 0;
      while (read < loaded && requests.size() < pageSize) {
        Space space = spaces[read++];
        position++;
        String[] pendingUsers = space.getPendingUsers();
        UserModel requester = ArrayUtils.isEmpty(pendingUsers) ? null : user(pendingUsers[0], currentUsername);
        if (requester != null) {
          requests.add(new SpaceJoinRequestModel(new SpaceSummaryModel(Long.parseLong(space.getId()),
                                                                       space.getDisplayName()),
                                                 requester));
        }
      }
      if (loaded < pageSize && read == loaded) {
        return new SpaceJoinRequestsPageModel(requests, null);
      } else if (requests.size() == pageSize) {
        break;
      }
    }
    return new SpaceJoinRequestsPageModel(requests, position);
  }

  public void acceptSpaceJoinRequest(long spaceId, String username) throws ObjectNotFoundException {
    Space space = manageableSpace(spaceId);
    String target = normalize(username);
    if (!spaceService.isPendingUser(space, target)) {
      throw new IllegalStateException("User '%s' has no pending join request for space '%s'.".formatted(username, space.getDisplayName()));
    }
    spaceService.addMember(space, target);
  }

  public void declineSpaceJoinRequest(long spaceId, String username) throws ObjectNotFoundException {
    Space space = manageableSpace(spaceId);
    String target = normalize(username);
    if (!spaceService.isPendingUser(space, target)) {
      throw new IllegalStateException("User '%s' has no pending join request for space '%s'.".formatted(username, space.getDisplayName()));
    }
    spaceService.removePendingUser(space, target);
  }

  /**
   * Lists the members of a space with their roles. With a join date, lists
   * instead the members who joined on or after it, the most recent first, each
   * with the date they joined: only to a user who may manage the space, the
   * only users social shows these dates to. A call limited to a space (a
   * thread reply, a scheduled run) answers where every member of the space
   * reads it, so it gets one empty entry per member who joined: how many
   * joined, never who nor when. The answer stays a list, so that every caller
   * keeps the {@code fields} projection the server offers on list tools.
   *
   * @param spaceId the space
   * @param offset the index of the first member, 0 by default
   * @param limit the most members, 10 by default and 100 at most
   * @param joinedSince an ISO-8601 date (the start of that day in the user's
   *          time zone) or date-time, or blank for every member
   * @return the members, with their roles, and their join date when one was
   *         asked; with a join date in a call limited to a space, one empty
   *         entry per member who joined
   * @throws ObjectNotFoundException when the space doesn't exist
   * @throws IllegalAccessException when the user can't view the hidden space,
   *           or asks for the join dates of a space they can't manage
   */
  public List<SpaceMemberModel> getSpaceMembers(long spaceId,
                                                Integer offset,
                                                Integer limit,
                                                String joinedSince) throws ObjectNotFoundException, IllegalAccessException {
    String currentUsername = getCurrentUserName();
    Space space = requireSpace(spaceId);
    if (Space.HIDDEN.equals(space.getVisibility()) && !spaceService.canViewSpace(space, currentUsername)) {
      throw new IllegalAccessException("You can't view members of space '%s'.".formatted(spaceId));
    }
    if (StringUtils.isNotBlank(joinedSince)) {
      Instant since = parseInstantArgument("joined_since", joinedSince);
      if (getScopeSpaceId() != null) {
        return countSpaceMembersJoinedSince(space, since, currentUsername);
      }
      return getSpaceMembersJoinedSince(space, since, offset, limit, currentUsername);
    }
    String[] members = space.getMembers();
    if (ArrayUtils.isEmpty(members)) {
      return Collections.emptyList();
    }
    return Stream.of(members)
                 .skip(getInteger(offset, DEFAULT_OFFSET))
                 .limit(clampLimit(limit, DEFAULT_LIMIT))
                 .map(u -> new SpaceMemberModel(user(u, currentUsername), getUserRoles(spaceService, space, u)))
                 .filter(m -> m.user() != null)
                 .toList();
  }

  /**
   * Lists the members who joined the space on or after a date, the most
   * recent first, each with the date they joined. Social's page holds only
   * enabled user identities, the members {@code toUserModel} describes, so
   * the page is not shortened: a member is left out only when disabled
   * between the two reads.
   *
   * @param space the space
   * @param since the earliest join date kept
   * @param offset the index of the first member, 0 by default
   * @param limit the most members, 10 by default and 100 at most
   * @param currentUsername the user who asks
   * @return the members with their roles and join date
   * @throws IllegalAccessException when the user can't manage the space
   */
  private List<SpaceMemberModel> getSpaceMembersJoinedSince(Space space,
                                                            Instant since,
                                                            Integer offset,
                                                            Integer limit,
                                                            String currentUsername) throws IllegalAccessException {
    checkCanReadJoinDates(space, currentUsername);
    long spaceId = Long.parseLong(space.getId());
    return spaceService.getSpaceMembersJoinedSince(spaceId,
                                                   since,
                                                   getInteger(offset, DEFAULT_OFFSET),
                                                   clampLimit(limit, DEFAULT_LIMIT))
                       .entrySet()
                       .stream()
                       .map(member -> new SpaceMemberModel(user(member.getKey(), currentUsername),
                                                           getUserRoles(spaceService, space, member.getKey()),
                                                           McpToolUtils.formatDate(member.getValue().toEpochMilli())))
                       .filter(m -> m.user() != null)
                       .toList();
  }

  /**
   * Counts the members who joined the space on or after a date, for a call
   * whose answer every member of the space reads: neither who joined nor when
   * leaves this method.
   *
   * @param space the space
   * @param since the earliest join date kept
   * @param currentUsername the user who asks
   * @return one empty entry per member who joined since the date
   * @throws IllegalAccessException when the user can't manage the space
   */
  private List<SpaceMemberModel> countSpaceMembersJoinedSince(Space space,
                                                              Instant since,
                                                              String currentUsername) throws IllegalAccessException {
    checkCanReadJoinDates(space, currentUsername);
    int joined = spaceService.getSpaceMembersJoinedSince(Long.parseLong(space.getId()), since, 0, 0).size();
    return Collections.nCopies(joined, new SpaceMemberModel(null, null));
  }

  /**
   * Refuses the join dates of a space's members to a user who can't manage
   * the space, as social does.
   *
   * @param space the space
   * @param currentUsername the user who asks
   * @throws IllegalAccessException when the user can't manage the space
   */
  private void checkCanReadJoinDates(Space space, String currentUsername) throws IllegalAccessException {
    if (!spaceService.canManageSpace(space, currentUsername)) {
      throw new IllegalAccessException(("Only a manager of space '%s' may read when its members joined: "
          + "call again without joined_since.").formatted(space.getId()));
    }
  }

  /**
   * Lists the sub-spaces of a space that the current user can access. A call
   * limited to one space answers where every member of that space reads it,
   * so it leaves out the hidden sub-spaces, which those members may not know
   * of, and loads further until the page holds {@code limit} sub-spaces, the
   * list ends, or {@value #MAX_SCOPED_SUB_SPACES_LOADS} loads of
   * {@code limit} sub-spaces were made. The page then says where the next one
   * starts, after the last sub-space it read: an offset among the accessible
   * sub-spaces, hidden ones included, so no sub-space is skipped or repeated
   * whatever the page left out.
   *
   * @param parentSpaceId the parent space
   * @param offset        the offset among the accessible sub-spaces: 0, or
   *                        the next offset of the previous page
   * @param limit         the page size, a larger one than
   *                        100 is capped
   * @return the sub-spaces of the page, possibly fewer than {@code limit}
   *         while more follow, and the next page's offset, null when the list
   *         has ended
   * @throws ObjectNotFoundException  when the parent space doesn't exist
   * @throws IllegalAccessException   when the parent space is hidden from the
   *                                    current user
   * @throws IllegalArgumentException when the limit is negative
   * @throws IllegalStateException    when the call's identity can't be read,
   *                                    before any sub-space is loaded
   */
  @SneakyThrows
  public SubSpacesPageModel listSubSpaces(long parentSpaceId,
                                          Integer offset,
                                          Integer limit) throws ObjectNotFoundException, IllegalAccessException {
    String currentUsername = getCurrentUserName();
    Space parentSpace = requireSpace(parentSpaceId);
    if (Space.HIDDEN.equals(parentSpace.getVisibility()) && !spaceService.canViewSpace(parentSpace, currentUsername)) {
      throw new IllegalAccessException("You can't view space '%s'.".formatted(parentSpaceId));
    }
    int pageSize = getInteger(limit, DEFAULT_LIMIT);
    if (pageSize <= 0) {
      throw new IllegalArgumentException("The limit must be a positive number.");
    }
    pageSize = Math.min(pageSize, MAX_LIMIT);
    boolean limitedToASpace = getScopeSpaceId() != null;
    SpaceFilter filter = new SpaceFilter((String) null);
    filter.setParentSpaceId(parentSpaceId);
    ListAccess<Space> spacesListAccess = spaceService.getAccessibleSpacesByFilter(currentUsername, filter);
    List<SpaceModel> subSpaces = new ArrayList<>();
    int position = getInteger(offset, DEFAULT_OFFSET);
    int maxLoads = limitedToASpace ? MAX_SCOPED_SUB_SPACES_LOADS : 1;
    for (int load = 0; load < maxLoads; load++) {
      Space[] spaces = spacesListAccess.load(position, pageSize);
      int loaded = spaces == null ? 0 : spaces.length;
      int read = 0;
      while (read < loaded && subSpaces.size() < pageSize) {
        Space space = spaces[read++];
        position++;
        if (!limitedToASpace || !Space.HIDDEN.equals(space.getVisibility())) {
          subSpaces.add(toSpaceModel(spaceService, space, currentUsername));
        }
      }
      if (loaded < pageSize && read == loaded) {
        return new SubSpacesPageModel(subSpaces, null);
      } else if (subSpaces.size() == pageSize) {
        break;
      }
    }
    return new SubSpacesPageModel(subSpaces, position);
  }

  /**
   * Deletes a space the current user holds the delete permission on, with the
   * current user as the editor of the deletion, as the Social REST endpoint
   * does.
   *
   * @param spaceId technical id of the space
   * @throws ObjectNotFoundException when the space doesn't exist
   * @throws SpaceException when the space service refuses the deletion
   */
  public void deleteSpace(long spaceId) throws ObjectNotFoundException, SpaceException {
    String currentUsername = getCurrentUserName();
    Space space = requireSpace(spaceId);
    if (!spaceService.canDeleteSpace(space, currentUsername)) {
      throw new IllegalStateException(MSG_SPACE_USER_NOT_DELETER.formatted(spaceId));
    }
    space.setEditor(currentUsername);
    spaceService.deleteSpace(space);
  }

  private Space requireSpace(long spaceId) throws ObjectNotFoundException {
    Space space = spaceService.getSpaceById(spaceId);
    if (space == null) {
      throw new ObjectNotFoundException("Space with id '%s' doesn't exist. Use get_all_spaces (with 'query') to find a space by name.".formatted(spaceId));
    }
    return space;
  }

  /**
   * Verifies a sub-space with the given child template can actually be created
   * under the parent space, since the platform silently allows creation when the
   * parent template declares no sub-space templates. Per-template and global
   * subspace count limits are NOT re-checked here: SpaceService#createSpace(...,
   * parentSpaceId) already enforces both (SpaceTemplate#getAllowedSubspaceTemplates
   * rule limits and #getSubspacesMaxLimit) and throws SpaceException on its own.
   */
  private void checkSubspaceAllowed(Space parentSpace, long childTemplateId) {
    SpaceTemplate parentTemplate = spaceTemplateService.getSpaceTemplate(parentSpace.getTemplateId());
    List<String> allowedSubspaceTemplates = parentTemplate == null ? null : parentTemplate.getAllowedSubspaceTemplates();
    if (allowedSubspaceTemplates == null || allowedSubspaceTemplates.isEmpty()) {
      throw new IllegalStateException("Space '%s' doesn't allow sub-spaces: its template (id %s) declares no allowed sub-space templates.".formatted(parentSpace.getDisplayName(),
                                                                                                                                                    parentSpace.getTemplateId()));
    }
    // rules are formatted as "<childTemplateId>:<maxLimit>"
    boolean childAllowed = allowedSubspaceTemplates.stream()
                                                   .filter(Objects::nonNull)
                                                   .anyMatch(rule -> rule.startsWith(childTemplateId + ":"));
    if (!childAllowed) {
      List<String> allowedTemplateIds = allowedSubspaceTemplates.stream()
                                                                .filter(Objects::nonNull)
                                                                .map(rule -> rule.split(":")[0])
                                                                .toList();
      throw new IllegalArgumentException("Template '%s' can't be used to create a sub-space under '%s'. Allowed sub-space template ids: %s. Use list_space_templates to pick a valid one.".formatted(childTemplateId,
                                                                                                                                                                                                    parentSpace.getDisplayName(),
                                                                                                                                                                                                    allowedTemplateIds));
    }
  }

  private Space manageableSpace(long spaceId) throws ObjectNotFoundException {
    String currentUsername = getCurrentUserName();
    Space space = requireSpace(spaceId);
    if (!spaceService.canManageSpace(space, currentUsername)) {
      throw new IllegalStateException(MSG_SPACE_USER_NOT_ADMIN.formatted(spaceId));
    }
    return space;
  }

  /**
   * Refuses a list of users to remove that holds every manager of the space:
   * none of them is the only manager, yet removing them all would leave the
   * space without one.
   *
   * @param space the space
   * @param usernames the users to remove, normalized
   * @throws IllegalStateException when the list holds every manager
   */
  private void checkKeepsAManager(Space space, List<String> usernames) {
    String[] managers = space.getManagers();
    if (managers != null && managers.length > 0 && usernames.containsAll(Arrays.asList(managers))) {
      throw new IllegalStateException(MSG_SPACE_ALL_MANAGERS.formatted(space.getDisplayName()));
    }
  }

  /**
   * Refuses to remove the only manager of a space from it, or the manager
   * role from them.
   *
   * @param space the space
   * @param username the user, normalized
   * @throws IllegalStateException when the user is the space's only manager
   */
  private void checkNotOnlyManager(Space space, String username) {
    if (spaceService.isOnlyManager(space, username)) {
      throw new IllegalStateException(MSG_SPACE_ONLY_MANAGER.formatted(username, space.getDisplayName()));
    }
  }

  /**
   * @param username a username, possibly prefixed with "@"
   * @return the username without its "@" prefix
   */
  private String normalize(String username) {
    return username != null && username.startsWith("@") ? username.substring(1) : username;
  }

  private UserModel user(String username, String viewer) {
    return toUserModel(identityManager,
                       profilePropertyService,
                       userAcl,
                       translationService,
                       portalConfigService,
                       normalize(username),
                       viewer,
                       getLocale(null),
                       false);
  }

  /**
   * Sets the avatar or the banner of a space from the given image source, once
   * the current user is known to manage the space.
   *
   * @param spaceId the space
   * @param avatar true for the avatar, false for the banner
   * @param source the one source of the image
   * @return the updated space
   * @throws IllegalAccessException when the user does not manage the space, or
   *           may not read the attachment
   * @throws ObjectNotFoundException when the space, the attachment or the
   *           upload does not exist
   */
  private SpaceModel setSpaceImage(long spaceId,
                                   boolean avatar,
                                   UploadToolUtils.ImageSource source) throws IllegalAccessException, ObjectNotFoundException {
    String username = getCurrentUserName();
    Space space = spaceService.getSpaceById(spaceId);
    if (space == null) {
      throw new ObjectNotFoundException(MSG_SPACE_DOESN_T_EXIST.formatted(spaceId));
    } else if (!spaceService.canManageSpace(space, username)) {
      throw new IllegalAccessException(MSG_SPACE_USER_NOT_ADMIN.formatted(spaceId));
    }
    UploadToolUtils.FetchedContent image = UploadToolUtils.resolveImage(attachmentService,
                                                                      fileService,
                                                                      uploadService,
                                                                      getCurrentUserAclIdentity(),
                                                                      source,
                                                                      UploadToolUtils.DEFAULT_MAX_BYTES);
    try (InputStream inputStream = new ByteArrayInputStream(image.bytes())) {
      if (avatar) {
        space.setAvatarAttachment(new AvatarAttachment(null,
                                                       image.fileName(),
                                                       image.mimeType(),
                                                       inputStream,
                                                       System.currentTimeMillis()));
        space = spaceService.updateSpaceAvatar(space, username);
      } else {
        space.setBannerAttachment(new BannerAttachment(null,
                                                       image.fileName(),
                                                       image.mimeType(),
                                                       inputStream,
                                                       System.currentTimeMillis()));
        space = spaceService.updateSpaceBanner(space, username);
      }
    } catch (IOException e) {
      throw new IllegalStateException("Could not update the space image: " + e.getMessage());
    }
    return toSpaceModel(spaceService, space, username);
  }

  /**
   * @return the space the current call is limited to, null when it isn't
   * @throws IllegalStateException when the call's identity can't be read
   */
  protected Long getScopeSpaceId() {
    ActingIdentity identity = McpToolUtils.getCurrentActingIdentity();
    return identity == null ? null : identity.spaceScope();
  }

}
