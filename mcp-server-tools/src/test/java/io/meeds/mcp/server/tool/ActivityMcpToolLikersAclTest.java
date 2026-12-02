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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.portal.config.UserPortalConfigService;
import org.exoplatform.portal.config.model.PortalConfig;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.ActivityManager;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.profileproperty.ProfilePropertyService;
import org.exoplatform.social.core.space.SpaceUtils;

import io.meeds.mcp.server.tool.model.UserModel;
import io.meeds.mcp.server.tool.model.UsersPageModel;
import io.meeds.social.translation.service.TranslationService;
import io.meeds.social.user.plugin.UserAclPlugin;

/**
 * Pins the guest rule of {@link ActivityMcpTool#getActivityLikers} with plain
 * mocks: a guest, a member of {@link SpaceUtils#PLATFORM_EXTERNALS_GROUP}, gets
 * only the likers social's user ACL plugin grants them with VIEW.
 */
class ActivityMcpToolLikersAclTest {

  private static final long       ACTIVITY_ID     = 12L;

  private final ActivityManager   activityManager = mock(ActivityManager.class);

  private final IdentityManager   identityManager = mock(IdentityManager.class);

  private final UserACL           userAcl         = mock(UserACL.class);

  private final ExoSocialActivity activity        = mock(ExoSocialActivity.class);

  private final Identity          guest           = new Identity("guest",
                                                                 List.of(new MembershipEntry(SpaceUtils.PLATFORM_EXTERNALS_GROUP,
                                                                                             "member")));

  private final ActivityMcpTool   activityMcpTool = new ActivityMcpTool() {
                                                    @Override
                                                    public Locale getCurrentUserLocale(String username) {
                                                      return Locale.ENGLISH;
                                                    }
                                                  };

  @BeforeEach
  void setUp() {
    UserPortalConfigService portalConfigService = mock(UserPortalConfigService.class);
    PortalConfig site = mock(PortalConfig.class);
    when(site.getName()).thenReturn("dw");
    when(portalConfigService.getDefaultSite(anyString())).thenReturn(site);
    ReflectionTestUtils.setField(activityMcpTool, "activityManager", activityManager);
    ReflectionTestUtils.setField(activityMcpTool, "identityManager", identityManager);
    ReflectionTestUtils.setField(activityMcpTool, "userAcl", userAcl);
    ReflectionTestUtils.setField(activityMcpTool, "portalConfigService", portalConfigService);
    ReflectionTestUtils.setField(activityMcpTool, "profilePropertyService", mock(ProfilePropertyService.class));
    ReflectionTestUtils.setField(activityMcpTool, "translationService", mock(TranslationService.class));
    when(activityManager.getActivity(String.valueOf(ACTIVITY_ID))).thenReturn(activity);
    when(activityManager.isActivityViewable(eq(activity), any())).thenReturn(true);
    when(activity.getLikeIdentityIds()).thenReturn(new String[] { "1", "2", "3" });
    int id = 1;
    for (String username : List.of("zoe", "userc", "userd")) {
      org.exoplatform.social.core.identity.model.Identity identity =
                                                                    new org.exoplatform.social.core.identity.model.Identity(OrganizationIdentityProvider.NAME,
                                                                                                                            username);
      identity.setId(String.valueOf(id));
      identity.setEnable(true);
      identity.setProfile(new Profile(identity));
      when(identityManager.getIdentity(Long.valueOf(id))).thenReturn(identity);
      when(identityManager.getOrCreateUserIdentity(username)).thenReturn(identity);
      id++;
    }
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userc", guest)).thenReturn(true);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userd", guest)).thenReturn(true);
  }

  @AfterEach
  void tearDown() {
    ConversationState.setCurrent(null);
  }

  /**
   * A guest gets only the likers they may view, the offset counting those:
   * the offset is a position in the list of likers, so offset 2 starts at
   * userd. Mutants: the filter removed, which lists zoe; the offset counting
   * viewable likers, which gives nothing at offset 2.
   */
  @Test
  void getActivityLikersGivesAGuestOnlyTheLikersTheyMayView() throws Exception {
    ConversationState.setCurrent(new ConversationState(guest));

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://meeds.io");

      assertEquals(List.of("userc", "userd"), usernames(activityMcpTool.getActivityLikers(ACTIVITY_ID, 0, 10)));
      assertEquals(List.of("userd"), usernames(activityMcpTool.getActivityLikers(ACTIVITY_ID, 2, 10)));
    }
  }

  @Test
  void getActivityLikersGivesAnInternalViewerEveryLiker() throws Exception {
    ConversationState.setCurrent(new ConversationState(new Identity("internal",
                                                                    List.of(new MembershipEntry("/platform/users", "member")))));

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://meeds.io");

      assertEquals(List.of("zoe", "userc", "userd"), usernames(activityMcpTool.getActivityLikers(ACTIVITY_ID, 0, 10)));
    }
    verify(userAcl, never()).hasAccessPermission(anyString(), anyString(), any(Identity.class));
  }

  /**
   * For every caller, the limit counts only the likers the page lists, and the
   * page says where the next one starts. A deleted user keeps an identity,
   * marked deleted and disabled, as social stores it; a disabled one keeps it
   * enabled false. Of a deleted liker, a disabled one, an unreadable id, then
   * zoe and userc, limit 1 gives zoe and the position of userc, where the next
   * page gives userc and ends. Mutants: the deleted or the disabled test
   * removed, which lists that liker first; the next offset counting listed
   * likers, which gives 1.
   */
  @Test
  void getActivityLikersCountsOnlyTheLikersThePageCanList() throws Exception {
    ConversationState.setCurrent(new ConversationState(new Identity("internal",
                                                                    List.of(new MembershipEntry("/platform/users", "member")))));
    org.exoplatform.social.core.identity.model.Identity deleted = likerIdentity("deleted", 97);
    deleted.setDeleted(true);
    org.exoplatform.social.core.identity.model.Identity disabled = likerIdentity("disabled", 98);
    disabled.setEnable(false);
    when(activity.getLikeIdentityIds()).thenReturn(new String[] { "97", "98", "99", "1", "2" });

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://meeds.io");

      UsersPageModel<UserModel> first = activityMcpTool.getActivityLikers(ACTIVITY_ID, 0, 1);
      assertEquals(List.of("zoe"), usernames(first));
      assertEquals(4, first.nextOffset());
      assertTrue(first.hasMore());
      UsersPageModel<UserModel> next = activityMcpTool.getActivityLikers(ACTIVITY_ID, first.nextOffset(), 1);
      assertEquals(List.of("userc"), usernames(next));
      assertNull(next.nextOffset());
      assertFalse(next.hasMore());
    }
  }

  /**
   * A guest's page of likers ends once it ran
   * {@value io.meeds.mcp.server.tool.util.UserToolUtils#MAX_CHECKS_PER_PAGE}
   * checks and says where the next page starts, which reaches the viewable
   * liker past them. Mutants: the guard removed, which returns that liker on
   * the first page; the next offset absent or counting listed likers.
   */
  @Test
  void getActivityLikersResumesAGuestsPagePastItsChecks() throws Exception {
    ConversationState.setCurrent(new ConversationState(guest));
    int count = io.meeds.mcp.server.tool.util.UserToolUtils.MAX_CHECKS_PER_PAGE + 1;
    String[] ids = new String[count];
    for (int i = 0; i < count; i++) {
      ids[i] = String.valueOf(1000 + i);
      likerIdentity("liker" + i, 1000L + i);
    }
    when(activity.getLikeIdentityIds()).thenReturn(ids);
    String late = "liker" + (count - 1);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, late, guest)).thenReturn(true);

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://meeds.io");

      UsersPageModel<UserModel> first = activityMcpTool.getActivityLikers(ACTIVITY_ID, 0, 10);
      assertTrue(first.users().isEmpty());
      assertEquals(count - 1, first.nextOffset());
      assertTrue(first.hasMore());
      UsersPageModel<UserModel> next = activityMcpTool.getActivityLikers(ACTIVITY_ID, first.nextOffset(), 10);
      assertEquals(List.of(late), usernames(next));
      assertNull(next.nextOffset());
    }
  }

  private org.exoplatform.social.core.identity.model.Identity likerIdentity(String username, long id) {
    org.exoplatform.social.core.identity.model.Identity identity =
                                                                  new org.exoplatform.social.core.identity.model.Identity(OrganizationIdentityProvider.NAME,
                                                                                                                          username);
    identity.setId(String.valueOf(id));
    identity.setEnable(true);
    identity.setProfile(new Profile(identity));
    when(identityManager.getIdentity(Long.valueOf(id))).thenReturn(identity);
    when(identityManager.getOrCreateUserIdentity(username)).thenReturn(identity);
    return identity;
  }

  private List<String> usernames(UsersPageModel<UserModel> page) {
    return page.users().stream().map(UserModel::getUsername).toList();
  }

}
