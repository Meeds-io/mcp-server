/*
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2027 Meeds Association contact@meeds.io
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

import java.util.Map;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.security.Identity;
import org.exoplatform.social.attachment.AttachmentService;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.manager.ActivityManager;
import org.exoplatform.social.core.manager.IdentityManager;

import io.meeds.mcp.server.plugin.McpToolCallPrecheck;
import io.meeds.mcp.server.util.McpToolRights;

/**
 * Refuses the removal of an image from a comment before its user is asked to
 * approve it, when they have no right to edit the comment (EXO-98516). It
 * changes nothing and replaces no check:
 * {@link ActivityMcpTool#removeImageFromComment(long, String)} reads the right
 * again when the call runs.
 */
@Service(CommentImageRightsPrecheck.BEAN_NAME)
public class CommentImageRightsPrecheck implements McpToolCallPrecheck {

  /** The bean's name, unique across the add-ons' prechecks. */
  public static final String    BEAN_NAME         = "commentImageRightsPrecheck";

  private static final String   TOOL              = "remove_image_from_comment";

  private static final String   COMMENT_ID_PREFIX = "comment";

  /** The refusal of a comment that nobody can change, its author included. */
  static final String           MSG_NOT_EDITABLE  =
                                                 "Not executed, and nothing was asked: this comment can't be changed, not even by its author. Tell the user, and don't call it again for that.";

  private final ActivityManager activityManager;

  private final IdentityManager identityManager;

  private final UserACL         userAcl;

  private final AttachmentService attachmentService;

  /**
   * @param activityManager reads the comments and the user's rights on them
   * @param identityManager reads a comment's author
   * @param userAcl reads the identity the rights are checked for
   * @param attachmentService reads the comment's images
   */
  @Autowired
  public CommentImageRightsPrecheck(ActivityManager activityManager,
                                    IdentityManager identityManager,
                                    UserACL userAcl,
                                    AttachmentService attachmentService) {
    this.activityManager = activityManager;
    this.identityManager = identityManager;
    this.userAcl = userAcl;
    this.attachmentService = attachmentService;
  }

  /**
   * @param toolName the MCP tool name
   * @return true for {@value #TOOL} only
   */
  @Override
  public boolean supports(String toolName) {
    return TOOL.equals(toolName);
  }

  /**
   * @param toolName the MCP tool name
   * @return true for what this precheck supports
   */
  @Override
  public boolean checksRights(String toolName) {
    return supports(toolName);
  }

  /**
   * @param toolName the MCP tool name
   * @param arguments the call arguments, camel-case keys
   * @param username the user the call runs as
   * @throws IllegalArgumentException with a text written for the assistant when
   *           the user may not edit the comment, or can't see it, or when it
   *           has no such image
   */
  @Override
  public void check(String toolName, Map<String, Object> arguments, String username) {
    Long commentId = McpToolRights.id(arguments, "commentId");
    if (commentId == null) {
      // the tool tells what it needs
      return;
    }
    ExoSocialActivity comment = activityManager.getActivity(COMMENT_ID_PREFIX + commentId);
    Identity user = userAcl.getUserIdentity(username);
    if (comment == null || !comment.isComment() || user == null) {
      throw McpToolRights.notFound();
    } else if (!activityManager.isActivityEditable(comment, user)) {
      if (!activityManager.isActivityViewable(comment, user)) {
        throw McpToolRights.notFound();
      } else if (isEditableByItsAuthor(comment)) {
        throw McpToolRights.notAllowed("change this comment", "Only its author");
      }
      throw new IllegalArgumentException(MSG_NOT_EDITABLE);
    }
    checkImage(COMMENT_ID_PREFIX + commentId, Objects.toString(arguments.get("fileId"), null), user);
  }

  /**
   * Refuses, as {@link ActivityMcpTool} does when the call runs, an image that
   * isn't the comment's, or none named among several.
   *
   * @param commentId the comment
   * @param fileId the image, blank for the only one
   * @param user the user the call runs as
   * @throws IllegalArgumentException with the tool's own text
   */
  private void checkImage(String commentId, String fileId, Identity user) {
    try {
      ActivityMcpTool.attachmentToRemove(attachmentService.getAttachmentFileIds(ActivityMcpTool.ACTIVITY_OBJECT_TYPE, commentId, user), fileId);
    } catch (ObjectNotFoundException e) {
      throw new IllegalArgumentException(e.getMessage(), e);
    } catch (IllegalAccessException e) {
      throw McpToolRights.notFound();
    }
  }

  /**
   * @param comment a comment the user may not edit
   * @return true when its author may: not a comment written by the platform, nor
   *         any when comments can't be edited
   */
  private boolean isEditableByItsAuthor(ExoSocialActivity comment) {
    org.exoplatform.social.core.identity.model.Identity author = identityManager.getIdentity(comment.getPosterId());
    Identity authorIdentity = author == null ? null : userAcl.getUserIdentity(author.getRemoteId());
    return authorIdentity != null && activityManager.isActivityEditable(comment, authorIdentity);
  }

}
