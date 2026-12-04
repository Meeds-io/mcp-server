/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2026 Meeds Association contact@meeds.io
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.exoplatform.portal.config.UserACL;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.manager.ActivityManager;
import org.exoplatform.social.core.manager.IdentityManager;

import io.meeds.mcp.server.tool.plugin.CommentSpaceScopeResolver;

/**
 * Pins which space a comment belongs to for the space scope decision.
 */
@ExtendWith(MockitoExtension.class)
class CommentSpaceScopeResolverTest {

  @Mock
  private ActivityManager           activityManager;

  @Mock
  private IdentityManager           identityManager;

  @Mock
  private UserACL                   userAcl;

  @InjectMocks
  private CommentSpaceScopeResolver resolver;

  /**
   * A comment, and a reply to a comment, belong to the space of the activity
   * they comment on: social gives a reply the top activity as its parent.
   * Mutants: the parent not read; the comment's own space id read instead.
   */
  @Test
  void commentBelongsToTheSpaceOfItsActivity() {
    ExoSocialActivity post = activity(false, "12", null);
    ExoSocialActivity comment = activity(true, null, "7");
    ExoSocialActivity reply = activity(true, "99", "7");
    when(activityManager.getActivity("7")).thenReturn(post);
    when(activityManager.getActivity("21")).thenReturn(comment);
    when(activityManager.getActivity("22")).thenReturn(reply);

    assertThat(resolver.getName()).isEqualTo("comment");
    assertThat(resolver.spaceOf("21")).isEqualTo(12L);
    assertThat(resolver.spaceOf("22")).isEqualTo(12L);
  }

  /**
   * An activity that isn't a comment belongs to no space here, so a comment
   * tool never reaches a post by its id, even one that names a parent.
   * Mutant: the comment check removed.
   */
  @Test
  void activityIsNotAComment() {
    ExoSocialActivity post = activity(false, "12", null);
    ExoSocialActivity withParent = activity(false, "12", "7");
    when(activityManager.getActivity("7")).thenReturn(post);
    when(activityManager.getActivity("8")).thenReturn(withParent);

    assertThat(resolver.spaceOf("7")).isNull();
    assertThat(resolver.spaceOf("8")).isNull();
  }

  /**
   * A comment on a user stream's activity, a comment whose parent is missing,
   * is itself a comment or isn't named, a missing comment and a failing
   * lookup belong to no space, and so does a parent whose space id isn't a
   * plain number, a signed one included. Mutants: the parent's comment or
   * space check removed; the exception let through.
   */
  @Test
  void otherCommentsBelongToNoSpace() {
    ExoSocialActivity userStreamPost = activity(false, null, null);
    ExoSocialActivity commentAsParent = activity(true, "12", "8");
    ExoSocialActivity onUserStream = activity(true, null, "1");
    ExoSocialActivity parentMissing = activity(true, null, "404");
    ExoSocialActivity parentIsComment = activity(true, null, "2");
    ExoSocialActivity noParent = activity(true, null, null);
    ExoSocialActivity signedSpacePost = activity(false, "+12", null);
    ExoSocialActivity onSignedSpace = activity(true, null, "3");
    when(activityManager.getActivity("1")).thenReturn(userStreamPost);
    when(activityManager.getActivity("2")).thenReturn(commentAsParent);
    when(activityManager.getActivity("11")).thenReturn(onUserStream);
    when(activityManager.getActivity("12")).thenReturn(parentMissing);
    when(activityManager.getActivity("13")).thenReturn(parentIsComment);
    when(activityManager.getActivity("14")).thenReturn(noParent);
    when(activityManager.getActivity("3")).thenReturn(signedSpacePost);
    when(activityManager.getActivity("17")).thenReturn(onSignedSpace);
    when(activityManager.getActivity("15")).thenThrow(new IllegalStateException("database down"));

    assertThat(resolver.spaceOf("11")).isNull();
    assertThat(resolver.spaceOf("12")).isNull();
    assertThat(resolver.spaceOf("13")).isNull();
    assertThat(resolver.spaceOf("14")).isNull();
    assertThat(resolver.spaceOf("15")).isNull();
    assertThat(resolver.spaceOf("16")).isNull();
    assertThat(resolver.spaceOf("17")).isNull();
    verify(activityManager, never()).getActivity((String) null);
  }

  /**
   * A person may have a comment changed for them only when social lets them
   * edit it in person ({@code ActivityManager#isActivityEditable}, by default
   * its author): another member's comment, a post, a missing comment, a
   * failing lookup and a deleted, disabled or unknown person are refused.
   * Mutants: the edit check dropped; the comment check dropped; the person
   * checks dropped; the exception let through.
   */
  @Test
  void canEditIsSocialsEditRuleForThePerson() {
    org.exoplatform.services.security.Identity annaAcl = mock(org.exoplatform.services.security.Identity.class);
    org.exoplatform.services.security.Identity paulAcl = mock(org.exoplatform.services.security.Identity.class);
    ExoSocialActivity comment = activity(true, null, "7");
    ExoSocialActivity post = activity(false, "12", null);
    lenient().when(activityManager.isActivityEditable(any(), any())).thenReturn(true);
    lenient().when(activityManager.isActivityEditable(comment, paulAcl)).thenReturn(false);
    lenient().when(activityManager.getActivity("21")).thenReturn(comment);
    lenient().when(activityManager.getActivity("7")).thenReturn(post);
    lenient().when(activityManager.getActivity("4")).thenThrow(new IllegalStateException("database down"));
    Identity active = person(false, true);
    Identity deleted = person(true, true);
    Identity disabled = person(false, false);
    lenient().when(identityManager.getOrCreateUserIdentity(any())).thenReturn(active);
    lenient().when(identityManager.getOrCreateUserIdentity("gone")).thenReturn(deleted);
    lenient().when(identityManager.getOrCreateUserIdentity("off")).thenReturn(disabled);
    lenient().when(identityManager.getOrCreateUserIdentity("ghost")).thenReturn(null);
    lenient().when(userAcl.getUserIdentity(any())).thenReturn(annaAcl);
    lenient().when(userAcl.getUserIdentity("paul")).thenReturn(paulAcl);
    lenient().when(userAcl.getUserIdentity("noacl")).thenReturn(null);

    assertThat(resolver.canEdit("21", "anna")).isTrue();
    assertThat(resolver.canEdit("21", "paul")).as("social says no").isFalse();
    assertThat(resolver.canEdit("7", "anna")).as("a post").isFalse();
    assertThat(resolver.canEdit("3", "anna")).as("a missing comment").isFalse();
    assertThat(resolver.canEdit("4", "anna")).as("a failing lookup").isFalse();
    assertThat(resolver.canEdit("21", "gone")).as("a deleted person").isFalse();
    assertThat(resolver.canEdit("21", "off")).as("a disabled person").isFalse();
    assertThat(resolver.canEdit("21", "ghost")).as("an unknown person").isFalse();
    assertThat(resolver.canEdit("21", "noacl")).as("no ACL identity").isFalse();
    assertThat(resolver.canEdit("21", " ")).as("no person").isFalse();
  }

  /**
   * @param deleted whether the identity is deleted
   * @param enabled whether it is enabled
   * @return a mocked user identity
   */
  private static Identity person(boolean deleted, boolean enabled) {
    Identity identity = mock(Identity.class);
    lenient().when(identity.isDeleted()).thenReturn(deleted);
    lenient().when(identity.isEnable()).thenReturn(enabled);
    return identity;
  }

  /**
   * @param comment whether the activity is a comment
   * @param spaceId the id of the space whose stream holds it, null for none
   * @param parentId the activity a comment comments on, null for none
   * @return a mocked activity
   */
  private static ExoSocialActivity activity(boolean comment, String spaceId, String parentId) {
    ExoSocialActivity activity = mock(ExoSocialActivity.class);
    lenient().when(activity.isComment()).thenReturn(comment);
    lenient().when(activity.getSpaceId()).thenReturn(spaceId);
    lenient().when(activity.getParentId()).thenReturn(parentId);
    return activity;
  }

}
