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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.security.Identity;
import org.exoplatform.social.attachment.AttachmentService;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.manager.ActivityManager;
import org.exoplatform.social.core.manager.IdentityManager;

import io.meeds.mcp.server.util.McpToolRights;

/**
 * The removal of an image from a comment its user may not edit is refused
 * before they are asked to approve it (EXO-98516).
 */
class CommentImageRightsPrecheckTest {

  private static final String              USER            = "samuel";

  private final ActivityManager            activityManager = mock(ActivityManager.class);

  private final IdentityManager            identityManager = mock(IdentityManager.class);

  private final UserACL                    userAcl         = mock(UserACL.class);

  private final AttachmentService          attachmentService = mock(AttachmentService.class);

  private final ExoSocialActivity          comment         = mock(ExoSocialActivity.class);

  private final Identity                   user            = new Identity(USER);

  private final Identity                   author          = new Identity("mary");

  private final CommentImageRightsPrecheck precheck        =
                                                    new CommentImageRightsPrecheck(activityManager, identityManager, userAcl, attachmentService);

  @BeforeEach
  void setUp() throws Exception {
    when(attachmentService.getAttachmentFileIds("activity", "comment7", user)).thenReturn(List.of("11"));
    org.exoplatform.social.core.identity.model.Identity mary =
                                                             new org.exoplatform.social.core.identity.model.Identity("organization",
                                                                                                                     "mary");
    when(comment.isComment()).thenReturn(true);
    when(comment.getPosterId()).thenReturn("31");
    when(identityManager.getIdentity("31")).thenReturn(mary);
    when(userAcl.getUserIdentity(USER)).thenReturn(user);
    when(userAcl.getUserIdentity("mary")).thenReturn(author);
    when(activityManager.getActivity("comment7")).thenReturn(comment);
  }

  @Test
  void checksTheRemovalOnly() {
    assertTrue(precheck.supports("remove_image_from_comment"));
    assertTrue(precheck.checksRights("remove_image_from_comment"));
    assertFalse(precheck.supports("remove_image_from_activity"));
  }

  /** Who may edit the comment is asked; a missing id is left to the tool. */
  @Test
  void whoMayEditTheCommentIsAsked() {
    when(activityManager.isActivityEditable(comment, user)).thenReturn(true);
    assertDoesNotThrow(() -> remove(Map.of("commentId", 7)));
    assertDoesNotThrow(() -> remove(Map.of()));
  }

  /**
   * An image the tool wouldn't remove is never asked for: none, one among
   * several not named, or another comment's.
   *
   * @throws Exception never
   */
  @Test
  void anImageTheToolWouldRefuseIsNeverAsked() throws Exception {
    when(activityManager.isActivityEditable(comment, user)).thenReturn(true);
    assertDoesNotThrow(() -> remove(Map.of("commentId", 7, "fileId", "11")));
    assertTrue(assertThrows(IllegalArgumentException.class, () -> remove(Map.of("commentId", 7, "fileId", "12"))).getMessage()
                                                                                                                 .contains("'12'"));
    when(attachmentService.getAttachmentFileIds("activity", "comment7", user)).thenReturn(List.of("11", "12"));
    assertTrue(refusal(7).contains("several attachments"), refusal(7));
    assertDoesNotThrow(() -> remove(Map.of("commentId", 7, "fileId", 12)));
    when(attachmentService.getAttachmentFileIds("activity", "comment7", user)).thenReturn(List.of());
    assertTrue(refusal(7).contains("no attachment"), refusal(7));
    when(attachmentService.getAttachmentFileIds("activity", "comment7", user)).thenThrow(new IllegalAccessException());
    assertEquals(McpToolRights.NOT_FOUND, refusal(7));
  }

  /** Who only sees it is told that its author can. */
  @Test
  void whoOnlySeesItIsToldWhoCan() {
    when(activityManager.isActivityViewable(comment, user)).thenReturn(true);
    when(activityManager.isActivityEditable(comment, author)).thenReturn(true);
    assertTrue(refusal(7).contains("change this comment. Only its author can."), refusal(7));
  }

  /** A comment the platform wrote: its author isn't said to be able to. */
  @Test
  void oneNobodyCanChangeSaysSo() {
    when(activityManager.isActivityViewable(comment, user)).thenReturn(true);
    assertEquals(CommentImageRightsPrecheck.MSG_NOT_EDITABLE, refusal(7));
    when(identityManager.getIdentity("31")).thenReturn(null);
    assertEquals(CommentImageRightsPrecheck.MSG_NOT_EDITABLE, refusal(7));
  }

  /** One they can't see, none, or what is no comment read the same. */
  @Test
  void oneTheyCantSeeReadsAsNone() {
    when(activityManager.isActivityEditable(comment, author)).thenReturn(true);
    assertEquals(McpToolRights.NOT_FOUND, refusal(7));
    assertEquals(McpToolRights.NOT_FOUND, refusal(8));
    when(activityManager.isActivityViewable(comment, user)).thenReturn(true);
    when(comment.isComment()).thenReturn(false);
    assertEquals(McpToolRights.NOT_FOUND, refusal(7));
  }

  /**
   * @param arguments the call's arguments
   */
  private void remove(Map<String, Object> arguments) {
    precheck.check("remove_image_from_comment", arguments, USER);
  }

  /**
   * @param commentId a comment
   * @return what the assistant reads
   */
  private String refusal(int commentId) {
    return assertThrows(IllegalArgumentException.class, () -> remove(Map.of("commentId", commentId))).getMessage();
  }

}
