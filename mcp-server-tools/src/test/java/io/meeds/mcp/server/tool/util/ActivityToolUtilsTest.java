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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

import org.exoplatform.portal.config.UserACL;
import org.exoplatform.portal.config.UserPortalConfigService;
import org.exoplatform.services.security.Identity;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.manager.ActivityManager;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.processor.I18NActivityProcessor;
import org.exoplatform.social.core.profileproperty.ProfilePropertyService;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.mcp.server.tool.model.ActivityCommentModel;
import io.meeds.mcp.server.tool.model.ActivityModel;
import io.meeds.mcp.server.tool.model.ActivitySummaryModel;
import io.meeds.mcp.server.tool.model.SpaceModel;
import io.meeds.mcp.server.tool.model.UserModel;
import io.meeds.portal.permlink.service.PermanentLinkService;
import io.meeds.social.translation.service.TranslationService;

class ActivityToolUtilsTest {

  private static final String           TESTUSER               = "testuser";

  private final ActivityManager         activityManager        = mock(ActivityManager.class);

  private final SpaceService            spaceService           = mock(SpaceService.class);

  private final IdentityManager         identityManager        = mock(IdentityManager.class);

  private final UserACL                 userAcl                = mock(UserACL.class);

  private final PermanentLinkService    permanentLinkService   = mock(PermanentLinkService.class);

  private final ProfilePropertyService  profilePropertyService = mock(ProfilePropertyService.class);

  private final TranslationService      translationService     = mock(TranslationService.class);

  private final I18NActivityProcessor   i18NActivityProcessor  = mock(I18NActivityProcessor.class);

  private final UserPortalConfigService portalConfigService    = mock(UserPortalConfigService.class);

  private final Identity                currentUserAclIdentity = mock(Identity.class);

  @Test
  void toActivityCommentModelStripsCommentPrefixFromParentCommentId() {
    // Reproduces the reported crash: replying to a reply stores the parent
    // comment id prefixed with "comment" (e.g. "comment474424"), which used
    // to be passed straight to Long.parseLong and blow up with a
    // NumberFormatException.
    String commentId = "comment474431";
    ExoSocialActivity commentActivity = mock(ExoSocialActivity.class);
    when(commentActivity.getParentId()).thenReturn("474400");
    when(commentActivity.getParentCommentId()).thenReturn("comment474424");

    when(activityManager.getActivity(commentId)).thenReturn(commentActivity);
    when(currentUserAclIdentity.getUserId()).thenReturn(TESTUSER);
    when(identityManager.getOrCreateUserIdentity(TESTUSER)).thenReturn(mock(org.exoplatform.social.core.identity.model.Identity.class));

    ActivityCommentModel model = ActivityToolUtils.toActivityCommentModel(activityManager,
                                                                          spaceService,
                                                                          identityManager,
                                                                          userAcl,
                                                                          permanentLinkService,
                                                                          profilePropertyService,
                                                                          translationService,
                                                                          i18NActivityProcessor,
                                                                          portalConfigService,
                                                                          commentId,
                                                                          currentUserAclIdentity,
                                                                          null);

    assertEquals(474431L, model.id());
    assertEquals(474400L, model.activityId());
    assertEquals(474424L, model.parentCommentId());
  }

  @Test
  void toActivityCommentModelWithoutParentCommentIdIsNull() {
    String commentId = "comment474431";
    ExoSocialActivity commentActivity = mock(ExoSocialActivity.class);
    when(commentActivity.getParentId()).thenReturn("474400");
    when(commentActivity.getParentCommentId()).thenReturn(null);

    when(activityManager.getActivity(commentId)).thenReturn(commentActivity);
    when(currentUserAclIdentity.getUserId()).thenReturn(TESTUSER);
    when(identityManager.getOrCreateUserIdentity(TESTUSER)).thenReturn(mock(org.exoplatform.social.core.identity.model.Identity.class));

    ActivityCommentModel model = ActivityToolUtils.toActivityCommentModel(activityManager,
                                                                          spaceService,
                                                                          identityManager,
                                                                          userAcl,
                                                                          permanentLinkService,
                                                                          profilePropertyService,
                                                                          translationService,
                                                                          i18NActivityProcessor,
                                                                          portalConfigService,
                                                                          commentId,
                                                                          currentUserAclIdentity,
                                                                          null);

    assertEquals(474431L, model.id());
    assertEquals(474400L, model.activityId());
    assertNull(model.parentCommentId());
  }

  /**
   * A comment maps with the number of its replies: its id carries the comment
   * prefix, which the comment count is never asked with, as the storage reads
   * it as a number.
   */
  @Test
  void toActivityModelOfACommentCountsItsRepliesByItsNumber() {
    ExoSocialActivity comment = mock(ExoSocialActivity.class);
    when(comment.getId()).thenReturn("comment156");
    when(comment.isComment()).thenReturn(true);
    when(comment.getParentId()).thenReturn("150");
    when(currentUserAclIdentity.getUserId()).thenReturn(TESTUSER);
    when(identityManager.getOrCreateUserIdentity(TESTUSER)).thenReturn(mock(org.exoplatform.social.core.identity.model.Identity.class));
    when(activityManager.getNumberOfAllComments(anyString())).thenAnswer(inv -> {
      // The storage parses the id as a number
      Long.parseLong(inv.<String>getArgument(0));
      return 2;
    });

    ActivityModel model = ActivityToolUtils.toActivityModel(activityManager,
                                                            spaceService,
                                                            identityManager,
                                                            userAcl,
                                                            permanentLinkService,
                                                            profilePropertyService,
                                                            translationService,
                                                            i18NActivityProcessor,
                                                            portalConfigService,
                                                            comment,
                                                            currentUserAclIdentity,
                                                            null);

    assertEquals(156L, model.id());
    assertEquals(2, model.numberOfComments());
    verify(activityManager).getNumberOfAllComments("156");
  }

  /**
   * A list item keeps every field of the activity, and reduces its author,
   * the author of its pin and its space to what names them.
   */
  @Test
  void toActivitySummaryModelKeepsTheNamesOfTheAuthorAndTheSpace() {
    UserModel author = new UserModel();
    author.setUsername("john");
    author.setDisplayName("John Smith");
    author.setAvatarUrl("https://host/avatar");
    UserModel pinAuthor = new UserModel();
    pinAuthor.setUsername("mary");
    SpaceModel space = new SpaceModel();
    space.setSpaceId(7L);
    space.setName("Marketing");
    space.setMembersCount(12);
    ActivityModel activity = new ActivityModel(3L, null, "content", "url", "pin", "updated", "created", null, "news", "4",
                                               1, 2, 3, true, false, false, true, true, false, pinAuthor, author, space);

    ActivitySummaryModel item = ActivityToolUtils.toActivitySummaryModel(activity);

    assertEquals(3L, item.id());
    assertEquals("content", item.content());
    assertEquals("news", item.referencedContentType());
    assertEquals(2, item.numberOfComments());
    assertEquals(true, item.canEdit());
    assertEquals("john", item.author().username());
    assertEquals("John Smith", item.author().displayName());
    assertEquals("mary", item.pinAuthor().username());
    assertNull(item.pinAuthor().displayName());
    assertEquals(7L, item.space().spaceId());
    assertEquals("Marketing", item.space().name());
    assertNull(ActivityToolUtils.toActivitySummaryModel(null));
  }

}
