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
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.ai.tool.execution.DefaultToolCallResultConverter;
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
import org.exoplatform.social.core.profileproperty.model.ProfilePropertySetting;
import org.exoplatform.social.core.space.SpaceUtils;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.mcp.server.tool.model.UserModel;
import io.meeds.mcp.server.tool.service.PageTokenService;
import io.meeds.mcp.server.tool.service.PageTokens;
import io.meeds.mcp.server.util.McpToolUtils;
import io.meeds.mcp.server.tool.model.UsersPageModel;
import io.meeds.social.translation.service.TranslationService;
import io.meeds.social.user.plugin.UserAclPlugin;

import tools.jackson.databind.json.JsonMapper;

/**
 * Pins the guest rule of {@link ActivityMcpTool#getActivityLikers} with plain
 * mocks: a guest, a member of {@link SpaceUtils#PLATFORM_EXTERNALS_GROUP}, gets
 * only the likers social's user ACL plugin grants them with VIEW.
 */
class ActivityMcpToolLikersAclTest {

  private static final long       ACTIVITY_ID     = 12L;

  private static final long       SPACE_ID        = 7L;

  private static final long       OTHER_ACTIVITY_ID = 13L;

  private static final String     LIST            = "get_activity_likers:" + ACTIVITY_ID;

  private final PageTokenService  tokens          = PageTokens.create();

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
    ReflectionTestUtils.setField(activityMcpTool, "pageTokenService", tokens);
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
      Profile profile = new Profile(identity);
      profile.setProperty(Profile.ABOUT_ME, "About " + username);
      profile.setProperty(Profile.FIRST_NAME, "First " + username);
      profile.setProperty(Profile.LAST_NAME, "Last " + username);
      profile.setProperty(Profile.FULL_NAME, "First " + username + " Last " + username);
      identity.setProfile(profile);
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

      assertEquals(List.of("userc", "userd"), usernames(activityMcpTool.getActivityLikers(ACTIVITY_ID, null, 10)));
      assertEquals(List.of("userd"), usernames(activityMcpTool.getActivityLikers(ACTIVITY_ID, tokens.tokenOf(2, "guest", LIST), 10)));
    }
  }

  @Test
  void getActivityLikersGivesAnInternalViewerEveryLiker() throws Exception {
    ConversationState.setCurrent(new ConversationState(new Identity("internal",
                                                                    List.of(new MembershipEntry("/platform/users", "member")))));

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://meeds.io");

      assertEquals(List.of("zoe", "userc", "userd"), usernames(activityMcpTool.getActivityLikers(ACTIVITY_ID, null, 10)));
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

      UsersPageModel<UserModel> first = activityMcpTool.getActivityLikers(ACTIVITY_ID, null, 1);
      assertEquals(List.of("zoe"), usernames(first));
      assertEquals(4, tokens.positionOf(first.nextOffset(), "internal", LIST));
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

      UsersPageModel<UserModel> first = activityMcpTool.getActivityLikers(ACTIVITY_ID, null, 10);
      assertTrue(first.users().isEmpty());
      assertEquals(count - 1, tokens.positionOf(first.nextOffset(), "guest", LIST));
      assertThrows(NumberFormatException.class, () -> Integer.parseInt(first.nextOffset()));
      assertTrue(first.hasMore());
      UsersPageModel<UserModel> next = activityMcpTool.getActivityLikers(ACTIVITY_ID, first.nextOffset(), 10);
      assertEquals(List.of(late), usernames(next));
      assertNull(next.nextOffset());
    }
  }

  /**
   * The offset is a value the likers of this activity gave this caller: the
   * next_offset the likers of another activity gave the same caller, or a
   * position written by hand, is refused with the text that says what to
   * send. Mutants: the activity left out of the list's name, which opens the
   * other activity's value; a plain number read as a position.
   */
  @Test
  void getActivityLikersRefusesAnOffsetThisListDidNotGive() throws Exception {
    ConversationState.setCurrent(new ConversationState(guest));
    ExoSocialActivity other = mock(ExoSocialActivity.class);
    when(activityManager.getActivity(String.valueOf(OTHER_ACTIVITY_ID))).thenReturn(other);
    when(activityManager.isActivityViewable(eq(other), any())).thenReturn(true);
    when(other.getLikeIdentityIds()).thenReturn(new String[] { "1", "2", "3" });
    String otherValue = activityMcpTool.getActivityLikers(OTHER_ACTIVITY_ID, null, 1).nextOffset();
    assertEquals(1, activityMcpTool.getActivityLikers(OTHER_ACTIVITY_ID, otherValue, 1).users().size());

    for (String offset : List.of(otherValue, "2")) {
      assertEquals(PageTokenService.OFFSET_NOT_GIVEN,
                   assertThrows(IllegalArgumentException.class,
                                () -> activityMcpTool.getActivityLikers(ACTIVITY_ID, offset, 10)).getMessage());
    }
  }

  /**
   * In an answer limited to a space, every liker the asker may view is kept,
   * with no note, as the activity's likes list shows them to every member;
   * a liker some member may not view keeps only the entry that list shows,
   * here zoe's username, names, avatar and kind of account and no other
   * field, while a liker every member may view keeps the full entry. The
   * names are visible profile fields, so the full entry carries them.
   * Mutants: the readers' test dropping zoe; zoe's full entry kept; zoe's
   * entry copied whole with only the profile page link and the login id
   * taken out, which keeps her banner and about me; zoe's names left out of
   * her entry; userc reduced as well.
   */
  @Test
  void getActivityLikersInAnAnswerReadInASpaceKeepsEveryLikerAndOnlyTheNamesOfOneAMemberMayNotView() throws Exception {
    ConversationState.setCurrent(new ConversationState(internalViewer()));
    Identity alice = readerIdentity("alice");
    Identity gina = readerIdentity("gina");
    for (String liker : List.of("zoe", "userc", "userd")) {
      when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, liker, alice)).thenReturn(true);
      when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, liker, gina)).thenReturn(!"zoe".equals(liker));
    }
    ActivityMcpTool tool = scopedTool(new String[] { "alice", "gina" });
    ProfilePropertyService profilePropertyService =
                                                  (ProfilePropertyService) ReflectionTestUtils.getField(activityMcpTool,
                                                                                                        "profilePropertyService");
    for (String name : List.of(Profile.FIRST_NAME, Profile.LAST_NAME, Profile.FULL_NAME)) {
      ProfilePropertySetting setting = new ProfilePropertySetting();
      setting.setVisible(true);
      when(profilePropertyService.getProfileSettingByName(name)).thenReturn(setting);
    }

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://meeds.io");

      UsersPageModel<UserModel> page = tool.getActivityLikers(ACTIVITY_ID, null, 10);
      assertEquals(List.of("zoe", "userc", "userd"), usernames(page));
      Set<String> likesListFields = Set.of("username",
                                           "first_name",
                                           "last_name",
                                           "display_name",
                                           "avatar_url",
                                           "is_guest",
                                           "is_internal",
                                           // the converter writes UserModel's isGuest() and isInternal() under
                                           // their bean names too, on every user the tools answer
                                           "guest",
                                           "internal",
                                           // and getName(), the display name
                                           "name");
      Set<String> zoe = answeredKeys(page.users().get(0));
      assertTrue(zoe.containsAll(Set.of("avatar_url", "first_name", "last_name", "display_name")), zoe::toString);
      assertTrue(likesListFields.containsAll(zoe), zoe::toString);
      Set<String> userc = answeredKeys(page.users().get(1));
      assertTrue(userc.containsAll(Set.of("profile_page_url", "login_id", "banner_url", "about_me")), userc::toString);
    }
  }

  /**
   * A guest asker in an answer limited to a space gets only the likers they
   * may view, as in a private conversation: zoe stays out, never reduced.
   * Mutant: the readers' test alone, which lists zoe.
   */
  @Test
  void getActivityLikersInAnAnswerReadInASpaceChecksAGuestAskerFirst() throws Exception {
    ConversationState.setCurrent(new ConversationState(guest));
    Identity gina = readerIdentity("gina");
    when(userAcl.hasAccessPermission(eq(UserAclPlugin.OBJECT_TYPE), anyString(), eq(gina))).thenReturn(true);
    ActivityMcpTool tool = scopedTool(new String[] { "guest", "gina" });

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://meeds.io");

      assertEquals(List.of("userc", "userd"), usernames(tool.getActivityLikers(ACTIVITY_ID, null, 10)));
    }
  }

  /**
   * In an answer limited to a space, the members' checks count in the page's
   * checks: with 300 members, the last of whom may view no liker, each liker
   * costs 300 checks, so a page of 10 ends after the fourth liker and says
   * where the next one starts. Mutant: the members' checks not counted, which
   * lists 10 likers.
   */
  @Test
  void getActivityLikersInAnAnswerReadInASpaceCountsTheMembersChecks() throws Exception {
    ConversationState.setCurrent(new ConversationState(internalViewer()));
    String[] members = new String[300];
    for (int i = 0; i < members.length; i++) {
      members[i] = "member" + i;
      Identity reader = readerIdentity(members[i]);
      when(userAcl.hasAccessPermission(eq(UserAclPlugin.OBJECT_TYPE), anyString(), eq(reader))).thenReturn(i < members.length - 1);
    }
    String[] ids = new String[12];
    for (int i = 0; i < ids.length; i++) {
      ids[i] = String.valueOf(2000 + i);
      likerIdentity("liker" + i, 2000L + i);
    }
    when(activity.getLikeIdentityIds()).thenReturn(ids);
    ActivityMcpTool tool = scopedTool(members);

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://meeds.io");

      UsersPageModel<UserModel> page = tool.getActivityLikers(ACTIVITY_ID, null, 10);
      assertEquals(List.of("liker0", "liker1", "liker2", "liker3"), usernames(page));
      assertEquals(4, tokens.positionOf(page.nextOffset(), "internal", LIST));
    }
  }

  /**
   * An acting identity that cannot be read refuses get_activity_likers, never
   * reads as a private conversation. Mutant: the exception read as no scope,
   * which lists every liker.
   */
  @Test
  void getActivityLikersIsRefusedWhenTheIdentityCannotBeRead() {
    ConversationState.setCurrent(new ConversationState(internalViewer()));
    try (MockedStatic<McpToolUtils> mcpToolUtils = mockStatic(McpToolUtils.class)) {
      mcpToolUtils.when(McpToolUtils::getCurrentActingIdentity).thenThrow(new IllegalStateException("refused identity"));

      assertThrows(IllegalStateException.class, () -> activityMcpTool.getActivityLikers(ACTIVITY_ID, null, 10));
    }
  }

  private ActivityMcpTool scopedTool(String[] members) {
    SpaceService spaceService = mock(SpaceService.class);
    Space space = new Space();
    space.setId(SPACE_ID);
    space.setMembers(members);
    when(spaceService.getSpaceById(SPACE_ID)).thenReturn(space);
    ActivityMcpTool tool = new ActivityMcpTool() {
      @Override
      public Locale getCurrentUserLocale(String username) {
        return Locale.ENGLISH;
      }

      @Override
      protected Long getScopeSpaceId() {
        return SPACE_ID;
      }
    };
    for (String field : List.of("activityManager",
                                "identityManager",
                                "userAcl",
                                "portalConfigService",
                                "profilePropertyService",
                                "translationService",
                                "pageTokenService")) {
      ReflectionTestUtils.setField(tool, field, ReflectionTestUtils.getField(activityMcpTool, field));
    }
    ReflectionTestUtils.setField(tool, "spaceService", spaceService);
    return tool;
  }

  private Identity readerIdentity(String username) {
    Identity reader = new Identity(username, List.of(new MembershipEntry("/platform/users", "member")));
    when(userAcl.getUserIdentity(username)).thenReturn(reader);
    return reader;
  }

  private Identity internalViewer() {
    return new Identity("internal", List.of(new MembershipEntry("/platform/users", "member")));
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

  /**
   * Returns the keys of a user as the tool's answer carries it to the model:
   * the JSON Spring AI's result converter writes.
   */
  private static Set<String> answeredKeys(UserModel user) {
    String json = new DefaultToolCallResultConverter().convert(user, UserModel.class);
    return new java.util.HashSet<>(JsonMapper.builder().build().readTree(json).propertyNames());
  }

  private List<String> usernames(UsersPageModel<UserModel> page) {
    return page.users().stream().map(UserModel::getUsername).toList();
  }

}
