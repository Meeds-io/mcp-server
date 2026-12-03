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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.stubbing.Answer;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.commons.utils.ListAccess;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.portal.config.UserPortalConfigService;
import org.exoplatform.portal.config.model.PortalConfig;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.profileproperty.ProfilePropertyService;
import org.exoplatform.social.core.space.SpaceUtils;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.mcp.server.plugin.McpToolPlugin;
import io.meeds.mcp.server.tool.constant.SpaceRole;
import io.meeds.mcp.server.tool.model.SpaceMemberModel;
import io.meeds.mcp.server.tool.model.SpaceMembersPageModel;
import io.meeds.mcp.server.tool.model.SpaceModel;
import io.meeds.mcp.server.tool.model.SpaceUsersPageModel;
import io.meeds.mcp.server.tool.model.SubSpacesPageModel;
import io.meeds.mcp.server.tool.model.UserModel;
import io.meeds.mcp.server.tool.service.PageTokenService;
import io.meeds.mcp.server.tool.service.PageTokens;
import io.meeds.mcp.server.tool.util.UserToolUtils;
import io.meeds.mcp.server.util.McpToolUtils;
import io.meeds.social.translation.service.TranslationService;
import io.meeds.social.user.plugin.UserAclPlugin;

/**
 * Exercises the permission gates of {@link SpaceMcpTool} in isolation (plain
 * mocks, no Spring/Kernel context), so that a refusal is pinned independently
 * of the space ACL setup of the integration container.
 */
class SpaceMcpToolAclTest {

  private static final String USERNAME = "john";

  private static final long   SPACE_ID = 7L;

  private static final String MEMBERS  = "get_space_members:" + SPACE_ID;

  private final PageTokenService tokens = PageTokens.create();

  private final SpaceService  spaceService = mock(SpaceService.class);

  private final SpaceMcpTool  spaceMcpTool = new SpaceMcpTool();

  private final Space         space        = new Space();

  /**
   * Wires the mocked space service and the current user.
   */
  @BeforeEach
  void setUp() {
    ReflectionTestUtils.setField(spaceMcpTool, "spaceService", spaceService);
    ReflectionTestUtils.setField(spaceMcpTool, "pageTokenService", tokens);
    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
    space.setId(String.valueOf(SPACE_ID));
    when(spaceService.getSpaceById(SPACE_ID)).thenReturn(space);
  }

  /**
   * Clears the current user.
   */
  @AfterEach
  void tearDown() {
    ConversationState.setCurrent(null);
  }

  /**
   * A guest gets, among the members of a space and the holders of a role, only
   * the users social's user ACL plugin grants them with VIEW, the offset
   * being a position in the space's list: offset 2 starts at userd. An
   * internal viewer gets them all. Mutants: either filter removed, which lists
   * zoe to the guest; the offset counting viewable users, which gives nothing
   * at offset 2.
   */
  @Test
  void spaceUserListsGiveAGuestOnlyTheUsersTheyMayView() throws Exception {
    Identity guest = new Identity(USERNAME, List.of(new MembershipEntry(SpaceUtils.PLATFORM_EXTERNALS_GROUP, "member")));
    ConversationState.setCurrent(new ConversationState(guest));
    UserACL userAcl = mock(UserACL.class);
    IdentityManager identityManager = mock(IdentityManager.class);
    UserPortalConfigService portalConfigService = mock(UserPortalConfigService.class);
    PortalConfig site = mock(PortalConfig.class);
    when(site.getName()).thenReturn("dw");
    when(portalConfigService.getDefaultSite(anyString())).thenReturn(site);
    ReflectionTestUtils.setField(spaceMcpTool, "userAcl", userAcl);
    ReflectionTestUtils.setField(spaceMcpTool, "identityManager", identityManager);
    ReflectionTestUtils.setField(spaceMcpTool, "portalConfigService", portalConfigService);
    ReflectionTestUtils.setField(spaceMcpTool, "profilePropertyService", mock(ProfilePropertyService.class));
    ReflectionTestUtils.setField(spaceMcpTool, "translationService", mock(TranslationService.class));
    for (String username : List.of("zoe", "userc", "userd")) {
      org.exoplatform.social.core.identity.model.Identity identity =
                                                                    new org.exoplatform.social.core.identity.model.Identity(OrganizationIdentityProvider.NAME,
                                                                                                                            username);
      identity.setId(String.valueOf(Math.abs(username.hashCode())));
      identity.setEnable(true);
      identity.setProfile(new Profile(identity));
      when(identityManager.getOrCreateUserIdentity(username)).thenReturn(identity);
    }
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userc", guest)).thenReturn(true);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userd", guest)).thenReturn(true);
    space.setVisibility(Space.PRIVATE);
    space.setMembers(new String[] { "zoe", "userc", "userd" });
    space.setManagers(new String[] { "zoe", "userd" });

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://meeds.io");

      assertEquals(List.of("userc", "userd"),
                   spaceMcpTool.getSpaceMembers(SPACE_ID, null, 10).members().stream().map(m -> m.user().getUsername()).toList());
      assertEquals(List.of("userd"),
                   spaceMcpTool.getSpaceMembers(SPACE_ID, tokens.tokenOf(2, USERNAME, MEMBERS), 10).members().stream().map(m -> m.user().getUsername()).toList());
      assertEquals(List.of("userd"),
                   spaceMcpTool.listUsersOfSpaceByRole(SPACE_ID, SpaceRole.MANAGER, null, 10).users().stream().map(UserModel::getUsername).toList());
      assertEquals(List.of("userc", "userd"),
                   spaceMcpTool.listUsersOfSpaceByRole(SPACE_ID, SpaceRole.MEMBER, null, 10).users().stream().map(UserModel::getUsername).toList());
      assertEquals(List.of("userd"),
                   spaceMcpTool.listUsersOfSpaceByRole(SPACE_ID, SpaceRole.MEMBER, tokens.tokenOf(2, USERNAME, role(SpaceRole.MEMBER)), 10).users().stream().map(UserModel::getUsername).toList());

      ConversationState.setCurrent(new ConversationState(new Identity(USERNAME, List.of(new MembershipEntry("/platform/users", "member")))));
      assertEquals(List.of("zoe", "userc", "userd"),
                   spaceMcpTool.getSpaceMembers(SPACE_ID, null, 10).members().stream().map(SpaceMemberModel::user).map(UserModel::getUsername).toList());
      assertEquals(List.of("zoe", "userd"),
                   spaceMcpTool.listUsersOfSpaceByRole(SPACE_ID, SpaceRole.MANAGER, null, 10).users().stream().map(UserModel::getUsername).toList());
    }
  }

  /**
   * A guest's page of a space's users stops once it ran
   * {@value UserToolUtils#MAX_CHECKS_PER_PAGE} checks and says where the next
   * page starts; an internal viewer reaches the member at once. Mutants: the
   * guard removed, which returns it on the guest's first page; no next
   * offset.
   */
  @Test
  void spaceUserListsStopAGuestsPageAfterItsRefusedChecks() throws Exception {
    Identity guest = new Identity(USERNAME, List.of(new MembershipEntry(SpaceUtils.PLATFORM_EXTERNALS_GROUP, "member")));
    ConversationState.setCurrent(new ConversationState(guest));
    UserACL userAcl = mock(UserACL.class);
    IdentityManager identityManager = mock(IdentityManager.class);
    UserPortalConfigService portalConfigService = mock(UserPortalConfigService.class);
    PortalConfig site = mock(PortalConfig.class);
    when(site.getName()).thenReturn("dw");
    when(portalConfigService.getDefaultSite(anyString())).thenReturn(site);
    ReflectionTestUtils.setField(spaceMcpTool, "userAcl", userAcl);
    ReflectionTestUtils.setField(spaceMcpTool, "identityManager", identityManager);
    ReflectionTestUtils.setField(spaceMcpTool, "portalConfigService", portalConfigService);
    ReflectionTestUtils.setField(spaceMcpTool, "profilePropertyService", mock(ProfilePropertyService.class));
    ReflectionTestUtils.setField(spaceMcpTool, "translationService", mock(TranslationService.class));
    String[] members = new String[1100];
    for (int i = 0; i < members.length; i++) {
      members[i] = "user" + i;
    }
    org.exoplatform.social.core.identity.model.Identity last =
                                                              new org.exoplatform.social.core.identity.model.Identity(OrganizationIdentityProvider.NAME,
                                                                                                                      "user1050");
    last.setId("1050");
    last.setEnable(true);
    last.setProfile(new Profile(last));
    when(identityManager.getOrCreateUserIdentity("user1050")).thenReturn(last);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "user1050", guest)).thenReturn(true);
    space.setVisibility(Space.PRIVATE);
    space.setMembers(members);

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://meeds.io");

      SpaceMembersPageModel membersPage = spaceMcpTool.getSpaceMembers(SPACE_ID, null, 10);
      assertTrue(membersPage.members().isEmpty());
      assertEquals(UserToolUtils.MAX_CHECKS_PER_PAGE, tokens.positionOf(membersPage.nextOffset(), USERNAME, MEMBERS));
      assertEquals(List.of("user1050"),
                   spaceMcpTool.getSpaceMembers(SPACE_ID, membersPage.nextOffset(), 10)
                               .members()
                               .stream()
                               .map(m -> m.user().getUsername())
                               .toList());
      SpaceUsersPageModel users = spaceMcpTool.listUsersOfSpaceByRole(SPACE_ID, SpaceRole.MEMBER, null, 10);
      assertTrue(users.users().isEmpty());
      assertTrue(users.hasMore());
      assertEquals(List.of("user1050"),
                   spaceMcpTool.listUsersOfSpaceByRole(SPACE_ID, SpaceRole.MEMBER, users.nextOffset(), 10)
                               .users()
                               .stream()
                               .map(UserModel::getUsername)
                               .toList());

      ConversationState.setCurrent(new ConversationState(new Identity(USERNAME, List.of(new MembershipEntry("/platform/users", "member")))));
      assertEquals(List.of("user1050"),
                   spaceMcpTool.getSpaceMembers(SPACE_ID, tokens.tokenOf(1050, USERNAME, MEMBERS), 10).members().stream().map(m -> m.user().getUsername()).toList());
    }
  }

  /**
   * A guest who may view every member of a space reaches, by the offset, a
   * member past the first 1000, on both lists. Mutant: a guard on the users
   * read, which returns nothing.
   */
  @Test
  void spaceUserListsReachAGuestEveryUserTheyMayView() throws Exception {
    Identity guest = new Identity(USERNAME, List.of(new MembershipEntry(SpaceUtils.PLATFORM_EXTERNALS_GROUP, "member")));
    ConversationState.setCurrent(new ConversationState(guest));
    UserACL userAcl = mock(UserACL.class);
    IdentityManager identityManager = mock(IdentityManager.class);
    UserPortalConfigService portalConfigService = mock(UserPortalConfigService.class);
    PortalConfig site = mock(PortalConfig.class);
    when(site.getName()).thenReturn("dw");
    when(portalConfigService.getDefaultSite(anyString())).thenReturn(site);
    ReflectionTestUtils.setField(spaceMcpTool, "userAcl", userAcl);
    ReflectionTestUtils.setField(spaceMcpTool, "identityManager", identityManager);
    ReflectionTestUtils.setField(spaceMcpTool, "portalConfigService", portalConfigService);
    ReflectionTestUtils.setField(spaceMcpTool, "profilePropertyService", mock(ProfilePropertyService.class));
    ReflectionTestUtils.setField(spaceMcpTool, "translationService", mock(TranslationService.class));
    String[] members = new String[1100];
    for (int i = 0; i < members.length; i++) {
      members[i] = "user" + i;
    }
    org.exoplatform.social.core.identity.model.Identity reached =
                                                                 new org.exoplatform.social.core.identity.model.Identity(OrganizationIdentityProvider.NAME,
                                                                                                                         "user1050");
    reached.setId("1050");
    reached.setEnable(true);
    reached.setProfile(new Profile(reached));
    when(identityManager.getOrCreateUserIdentity("user1050")).thenReturn(reached);
    when(userAcl.hasAccessPermission(eq(UserAclPlugin.OBJECT_TYPE), anyString(), same(guest))).thenReturn(true);
    space.setVisibility(Space.PRIVATE);
    space.setMembers(members);

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://meeds.io");

      assertEquals(List.of("user1050"),
                   spaceMcpTool.getSpaceMembers(SPACE_ID, tokens.tokenOf(1050, USERNAME, MEMBERS), 1).members().stream().map(m -> m.user().getUsername()).toList());
      assertEquals(List.of("user1050"),
                   spaceMcpTool.listUsersOfSpaceByRole(SPACE_ID, SpaceRole.MEMBER, tokens.tokenOf(1050, USERNAME, role(SpaceRole.MEMBER)), 1).users()
                               .stream()
                               .map(UserModel::getUsername)
                               .toList());
    }
  }

  /**
   * A call limited to a space lists the sub-spaces the user can access but
   * the hidden ones, which the members of the space its answer is posted in
   * may not know of; a call limited to no space lists them all. Mutants: the
   * hidden filter removed, which lists the hidden one under a scope; the
   * filter applied whatever the scope, which drops it without one.
   */
  @Test
  void listSubSpacesLeavesOutHiddenOnesUnderASpaceScope() throws Exception {
    Space hidden = subSpace(21L, Space.HIDDEN);
    Space listed = subSpace(22L, Space.PRIVATE);
    space.setVisibility(Space.PRIVATE);
    @SuppressWarnings("unchecked")
    ListAccess<Space> subSpaces = mock(ListAccess.class);
    when(subSpaces.load(0, 10)).thenReturn(new Space[] { hidden, listed });
    when(spaceService.getAccessibleSpacesByFilter(eq(USERNAME), any())).thenReturn(subSpaces);
    Long[] scope = { SPACE_ID };
    SpaceMcpTool tool = new SpaceMcpTool() {
      @Override
      protected Long getScopeSpaceId() {
        return scope[0];
      }
    };
    ReflectionTestUtils.setField(tool, "spaceService", spaceService);
    ReflectionTestUtils.setField(tool, "pageTokenService", tokens);

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://meeds.io");

      assertEquals(List.of(22L), tool.listSubSpaces(SPACE_ID, 0, 10).subSpaces().stream().map(SpaceModel::getSpaceId).toList());

      scope[0] = null;
      assertEquals(List.of(21L, 22L), tool.listSubSpaces(SPACE_ID, 0, 10).subSpaces().stream().map(SpaceModel::getSpaceId).toList());
    }
  }

  /**
   * Under a space scope, a page whose loaded sub-spaces were partly hidden
   * loads on from where it stopped until it holds {@code limit} sub-spaces,
   * and the next page starts right after the last sub-space it read, so the
   * one after it is neither skipped nor repeated. Mutants: a single load under
   * a scope, which returns one sub-space; the next offset set to
   * {@code offset + limit} or to the end of the last load, which skips 25.
   */
  @Test
  void listSubSpacesUnderASpaceScopeLoadsOnUntilThePageIsFull() throws Exception {
    ListAccess<Space> subSpaces = mockSubSpaces();
    when(subSpaces.load(0, 2)).thenReturn(new Space[] { subSpace(21L, Space.HIDDEN), subSpace(22L, Space.PRIVATE) });
    when(subSpaces.load(2, 2)).thenReturn(new Space[] { subSpace(24L, Space.PUBLIC), subSpace(25L, Space.PRIVATE) });
    when(subSpaces.load(3, 2)).thenReturn(new Space[] { subSpace(25L, Space.PRIVATE) });
    SpaceMcpTool tool = toolLimitedTo(SPACE_ID);

    try (MockedStatic<CommonsUtils> commonsUtils = mockCurrentDomain()) {
      SubSpacesPageModel page = tool.listSubSpaces(SPACE_ID, 0, 2);
      assertEquals(List.of(22L, 24L), spaceIds(page));
      assertEquals(3, page.nextOffset());

      SubSpacesPageModel nextPage = tool.listSubSpaces(SPACE_ID, page.nextOffset(), 2);
      assertEquals(List.of(25L), spaceIds(nextPage));
      assertNull(nextPage.nextOffset());
    }
  }

  /**
   * Under a space scope, a first load whose sub-spaces are all hidden doesn't
   * end the page: the next load is read, and a load shorter than the limit
   * ends the list, which the page says with no next offset. Mutants: a single
   * load under a scope, which returns an empty page; the end of the list not
   * detected, which reports a next offset.
   */
  @Test
  void listSubSpacesUnderASpaceScopeReadsPastAnAllHiddenLoadToTheEnd() throws Exception {
    ListAccess<Space> subSpaces = mockSubSpaces();
    when(subSpaces.load(4, 2)).thenReturn(new Space[] { subSpace(21L, Space.HIDDEN), subSpace(22L, Space.HIDDEN) });
    when(subSpaces.load(6, 2)).thenReturn(new Space[] { subSpace(23L, Space.PRIVATE) });
    SpaceMcpTool tool = toolLimitedTo(SPACE_ID);

    try (MockedStatic<CommonsUtils> commonsUtils = mockCurrentDomain()) {
      SubSpacesPageModel page = tool.listSubSpaces(SPACE_ID, 4, 2);

      assertEquals(List.of(23L), spaceIds(page));
      assertNull(page.nextOffset());
    }
  }

  /**
   * Under a space scope, a parent whose sub-spaces are all hidden is read
   * {@value SpaceMcpTool#MAX_SCOPED_SUB_SPACES_LOADS} loads at most per call;
   * the page then comes back empty with the offset the next call resumes at,
   * past every sub-space read. Mutants: no bound on the loads, which reads a
   * sixth one; the next offset left at the call's offset, which makes the
   * model read the same sub-spaces again.
   */
  @Test
  void listSubSpacesUnderASpaceScopeStopsAfterItsMaximumLoads() throws Exception {
    ListAccess<Space> subSpaces = mockSubSpaces();
    when(subSpaces.load(anyInt(), eq(2))).thenReturn(new Space[] { subSpace(21L, Space.HIDDEN), subSpace(22L, Space.HIDDEN) });
    SpaceMcpTool tool = toolLimitedTo(SPACE_ID);

    SubSpacesPageModel page = tool.listSubSpaces(SPACE_ID, 0, 2);

    assertEquals(List.of(), page.subSpaces());
    assertEquals(2 * SpaceMcpTool.MAX_SCOPED_SUB_SPACES_LOADS, page.nextOffset());
    verify(subSpaces, times(SpaceMcpTool.MAX_SCOPED_SUB_SPACES_LOADS)).load(anyInt(), eq(2));
    verify(subSpaces, never()).load(2 * SpaceMcpTool.MAX_SCOPED_SUB_SPACES_LOADS, 2);
  }

  /**
   * A call limited to no space keeps the hidden sub-spaces in a page of one
   * load, and reports the next offset when the page is full, none when the
   * load came back short. Mutants: the hidden ones left out without a scope;
   * no next offset on a full page; a next offset on a short one.
   */
  @Test
  void listSubSpacesWithoutScopeMakesOneLoad() throws Exception {
    ListAccess<Space> subSpaces = mockSubSpaces();
    when(subSpaces.load(0, 2)).thenReturn(new Space[] { subSpace(21L, Space.HIDDEN), subSpace(22L, Space.PRIVATE) });
    when(subSpaces.load(2, 2)).thenReturn(new Space[] { subSpace(23L, Space.PRIVATE) });
    SpaceMcpTool tool = toolLimitedTo(null);

    try (MockedStatic<CommonsUtils> commonsUtils = mockCurrentDomain()) {
      SubSpacesPageModel page = tool.listSubSpaces(SPACE_ID, 0, 2);
      assertEquals(List.of(21L, 22L), spaceIds(page));
      assertEquals(2, page.nextOffset());
      verify(subSpaces, never()).load(2, 2);

      SubSpacesPageModel lastPage = tool.listSubSpaces(SPACE_ID, 2, 2);
      assertEquals(List.of(23L), spaceIds(lastPage));
      assertNull(lastPage.nextOffset());
    }
  }

  /**
   * A limit above 100 loads pages of 100 sub-spaces, and the page says
   * has_more exactly when it gives a next offset. Mutants: the limit not
   * capped, which loads 500; has_more not derived from the next offset.
   */
  @Test
  void listSubSpacesCapsTheLimitAndSaysWhenMoreFollow() throws Exception {
    ListAccess<Space> subSpaces = mockSubSpaces();
    Space[] fullLoad = new Space[100];
    for (int i = 0; i < fullLoad.length; i++) {
      fullLoad[i] = subSpace(1000L + i, Space.PRIVATE);
    }
    when(subSpaces.load(0, 100)).thenReturn(fullLoad);
    when(subSpaces.load(100, 100)).thenReturn(new Space[] { subSpace(23L, Space.PRIVATE) });
    SpaceMcpTool tool = toolLimitedTo(null);

    try (MockedStatic<CommonsUtils> commonsUtils = mockCurrentDomain()) {
      SubSpacesPageModel page = tool.listSubSpaces(SPACE_ID, 0, 500);
      assertEquals(100, page.subSpaces().size());
      assertEquals(100, page.nextOffset());
      assertTrue(page.hasMore());
      verify(subSpaces, never()).load(0, 500);

      SubSpacesPageModel lastPage = tool.listSubSpaces(SPACE_ID, 100, 500);
      assertEquals(List.of(23L), spaceIds(lastPage));
      assertNull(lastPage.nextOffset());
      assertFalse(lastPage.hasMore());
    }
  }

  /**
   * A negative limit is refused before any sub-space is loaded: such a page
   * could never be full. A limit of 0, like none, takes the default page
   * size. Mutants: the raw limit refused when not positive, which refuses 0;
   * the refusal after the list is asked for.
   */
  @Test
  void listSubSpacesRefusesANegativeLimitAndDefaultsAZeroOne() throws Exception {
    ListAccess<Space> subSpaces = mockSubSpaces();
    SpaceMcpTool tool = toolLimitedTo(SPACE_ID);

    assertThrows(IllegalArgumentException.class, () -> tool.listSubSpaces(SPACE_ID, 0, -1));
    verify(spaceService, never()).getAccessibleSpacesByFilter(anyString(), any());

    assertNull(tool.listSubSpaces(SPACE_ID, 0, 0).nextOffset());
    verify(subSpaces).load(0, McpToolPlugin.DEFAULT_LIMIT);
  }

  /**
   * When the call's identity can't be read, the space scope is unknown, so
   * the listing is refused before any sub-space is loaded rather than run as
   * a call limited to no space, which would list the hidden ones. Mutants: the
   * exception caught and read as no scope, which lists them; the scope read
   * after the load.
   */
  @Test
  void listSubSpacesIsRefusedWhenTheIdentityCannotBeRead() throws Exception {
    ListAccess<Space> subSpaces = mockSubSpaces();
    try (MockedStatic<McpToolUtils> mcpToolUtils = mockStatic(McpToolUtils.class, CALLS_REAL_METHODS)) {
      mcpToolUtils.when(McpToolUtils::getCurrentActingIdentity).thenThrow(new IllegalStateException("refused identity"));

      assertThrows(IllegalStateException.class, () -> spaceMcpTool.listSubSpaces(SPACE_ID, 0, 10));
    }

    verify(spaceService, never()).getAccessibleSpacesByFilter(anyString(), any());
    verify(subSpaces, never()).load(anyInt(), anyInt());
  }

  /**
   * A space manager who doesn't hold the delete permission can't delete the
   * space.
   */
  @Test
  void deleteSpaceDeniedWhenUserCannotDelete() throws Exception {
    when(spaceService.canManageSpace(space, USERNAME)).thenReturn(true);
    when(spaceService.canDeleteSpace(space, USERNAME)).thenReturn(false);

    assertThrows(IllegalStateException.class, () -> spaceMcpTool.deleteSpace(SPACE_ID));

    verify(spaceService, never()).deleteSpace(any(Space.class));
  }

  /**
   * A user holding the delete permission deletes the space, with themselves as
   * the editor of the deletion.
   */
  @Test
  void deleteSpaceSetsEditorWhenUserCanDelete() throws Exception {
    when(spaceService.canDeleteSpace(space, USERNAME)).thenReturn(true);

    spaceMcpTool.deleteSpace(SPACE_ID);

    assertEquals(USERNAME, space.getEditor());
    verify(spaceService).deleteSpace(space);
  }

  /**
   * Removing the only manager of a space from it is refused.
   */
  @Test
  void removeUsersFromSpaceRefusesOnlyManager() {
    allowManagement();
    when(spaceService.isOnlyManager(space, "mary")).thenReturn(true);

    assertThrows(IllegalStateException.class,
                 () -> spaceMcpTool.removeUsersFromSpace(SPACE_ID, List.of("@mary")));

    verify(spaceService, never()).removeMember(any(Space.class), any());
  }

  /**
   * A refusal for one user of the list removes none of them.
   */
  @Test
  void removeUsersFromSpaceRemovesNoneWhenOneIsOnlyManager() {
    allowManagement();
    when(spaceService.isOnlyManager(space, "mary")).thenReturn(true);

    assertThrows(IllegalStateException.class,
                 () -> spaceMcpTool.removeUsersFromSpace(SPACE_ID, List.of("paul", "mary")));

    verify(spaceService, never()).removeMember(any(Space.class), any());
  }

  /**
   * A list holding every manager of the space is refused before any removal,
   * though none of them is the only manager. Mutant: the up-front check left
   * out, which removed both managers.
   */
  @Test
  void removeUsersFromSpaceRefusesRemovingEveryManager() {
    allowManagement();
    space.setManagers(new String[] { "paul", "mary" });

    assertThrows(IllegalStateException.class,
                 () -> spaceMcpTool.removeUsersFromSpace(SPACE_ID, List.of("@paul", "mary")));

    verify(spaceService, never()).removeMember(any(Space.class), any());
  }

  /**
   * A manager who became the only one after the list was checked, through a
   * change made elsewhere, is not removed: each user is checked against the
   * space as stored right before its removal. Mutant: the check made on the
   * space read at the start, which removed the last manager.
   */
  @Test
  void removeUsersFromSpaceRechecksTheStoredSpaceBeforeEachRemoval() {
    allowManagement();
    space.setManagers(new String[] { "paul", "mary", "jack" });
    Space afterPaul = new Space();
    afterPaul.setId(String.valueOf(SPACE_ID));
    afterPaul.setManagers(new String[] { "mary" });
    when(spaceService.getSpaceById(SPACE_ID)).thenReturn(space, space, afterPaul);
    // as SpaceServiceImpl#isOnlyManager reads it: from the managers of the given object
    when(spaceService.isOnlyManager(any(Space.class), anyString())).thenAnswer(invocation -> {
      String[] managers = invocation.<Space> getArgument(0).getManagers();
      return managers != null && managers.length == 1 && managers[0].equals(invocation.getArgument(1));
    });

    assertThrows(IllegalStateException.class,
                 () -> spaceMcpTool.removeUsersFromSpace(SPACE_ID, List.of("paul", "mary")));

    verify(spaceService).removeMember(any(Space.class), eq("paul"));
    verify(spaceService, never()).removeMember(any(Space.class), eq("mary"));
  }

  /**
   * A space deleted while the list is removed is reported as missing, not as a
   * null pointer failure. Mutant: the null guard removed, which fails with a
   * NullPointerException when the removal sets its editor.
   */
  @Test
  void removeUsersFromSpaceRefusesASpaceDeletedMeanwhile() {
    allowManagement();
    space.setManagers(new String[] { "paul", "mary" });
    when(spaceService.getSpaceById(SPACE_ID)).thenReturn(space, null);

    IllegalStateException refusal = assertThrows(IllegalStateException.class,
                                                 () -> spaceMcpTool.removeUsersFromSpace(SPACE_ID, List.of("paul")));

    assertEquals(String.format("Space with Id '%s' doesn't exist", SPACE_ID), refusal.getMessage());
    verify(spaceService, never()).removeMember(any(Space.class), any());
  }

  /**
   * A list that keeps a manager removes the managers it names.
   */
  @Test
  void removeUsersFromSpaceRemovesManagersWhenOneRemains() {
    allowManagement();
    space.setManagers(new String[] { "paul", "mary", "jack" });

    spaceMcpTool.removeUsersFromSpace(SPACE_ID, List.of("paul", "mary"));

    verify(spaceService).removeMember(space, "paul");
    verify(spaceService).removeMember(space, "mary");
  }

  /**
   * Members who aren't the only manager are removed, the "@" prefix being
   * ignored.
   */
  @Test
  void removeUsersFromSpaceRemovesNonOnlyManagers() {
    allowManagement();

    spaceMcpTool.removeUsersFromSpace(SPACE_ID, List.of("@paul", "mary"));

    verify(spaceService).removeMember(space, "paul");
    verify(spaceService).removeMember(space, "mary");
  }

  /**
   * The space passed to each removal carries the current user as its editor,
   * on the instance re-read right before that removal.
   */
  @Test
  void removeUsersFromSpaceSetsEditorOnTheSpaceOfEachRemoval() {
    allowManagement();
    Space stored = new Space();
    stored.setId(String.valueOf(SPACE_ID));
    when(spaceService.getSpaceById(SPACE_ID)).thenReturn(space, space, stored, stored);
    List<String> editors = new ArrayList<>();
    doAnswer(invocation -> editors.add(invocation.<Space> getArgument(0).getEditor())).when(spaceService)
                                                                                    .removeMember(any(Space.class), anyString());

    spaceMcpTool.removeUsersFromSpace(SPACE_ID, List.of("paul", "mary"));

    assertEquals(List.of(USERNAME, USERNAME), editors);
    assertEquals(USERNAME, stored.getEditor());
  }

  /**
   * Removing the manager role of the only manager of a space is refused.
   */
  @Test
  void removeUserRoleInSpaceRefusesOnlyManagerRole() {
    allowManagement();
    when(spaceService.isMember(space, "mary")).thenReturn(true);
    when(spaceService.isOnlyManager(space, "mary")).thenReturn(true);

    assertThrows(IllegalStateException.class,
                 () -> spaceMcpTool.removeUserRoleInSpace(SPACE_ID, "mary", SpaceRole.MANAGER));

    verify(spaceService, never()).setManager(any(Space.class), any(), anyBoolean());
  }

  /**
   * Removing the manager role of a manager who isn't the only one succeeds.
   */
  @Test
  void removeUserRoleInSpaceRemovesManagerRoleWhenNotOnlyManager() {
    allowManagement();
    when(spaceService.isMember(space, "mary")).thenReturn(true);

    spaceMcpTool.removeUserRoleInSpace(SPACE_ID, "mary", SpaceRole.MANAGER);

    verify(spaceService).setManager(space, "mary", false);
  }

  /**
   * Other roles aren't concerned by the last manager guard, as in the Social
   * REST endpoint.
   */
  @Test
  void removeUserRoleInSpaceRemovesRedactorRoleOfOnlyManager() {
    allowManagement();
    when(spaceService.isMember(space, "mary")).thenReturn(true);
    when(spaceService.isOnlyManager(space, "mary")).thenReturn(true);

    spaceMcpTool.removeUserRoleInSpace(SPACE_ID, "mary", SpaceRole.REDACTOR);

    verify(spaceService).removeRedactor(space, "mary");
  }

  /**
   * Whatever the role removed, the space passed to the service carries the
   * current user as its editor.
   */
  @Test
  void removeUserRoleInSpaceSetsEditor() {
    allowManagement();
    when(spaceService.isMember(space, "mary")).thenReturn(true);
    List<String> editors = new ArrayList<>();
    Answer<Object> recordEditor = invocation -> editors.add(invocation.<Space> getArgument(0).getEditor());
    doAnswer(recordEditor).when(spaceService).setManager(any(Space.class), eq("mary"), eq(false));
    doAnswer(recordEditor).when(spaceService).removeRedactor(any(Space.class), eq("mary"));
    doAnswer(recordEditor).when(spaceService).removePublisher(any(Space.class), eq("mary"));

    spaceMcpTool.removeUserRoleInSpace(SPACE_ID, "mary", SpaceRole.MANAGER);
    spaceMcpTool.removeUserRoleInSpace(SPACE_ID, "mary", SpaceRole.REDACTOR);
    spaceMcpTool.removeUserRoleInSpace(SPACE_ID, "mary", SpaceRole.PUBLISHER);

    assertEquals(List.of(USERNAME, USERNAME, USERNAME), editors);
  }

  /**
   * The space passed to the update carries the current user as its editor. The
   * update ends the call there, the mapping of its result being out of scope.
   */
  @Test
  void updateSpaceSettingsSetsEditor() {
    allowManagement();
    ArgumentCaptor<Space> updated = ArgumentCaptor.forClass(Space.class);
    when(spaceService.updateSpace(updated.capture())).thenThrow(new IllegalStateException("stop"));

    assertThrows(IllegalStateException.class,
                 () -> spaceMcpTool.updateSpaceSettings(SPACE_ID, "New name", null, null, null));

    assertEquals(USERNAME, updated.getValue().getEditor());
  }

  /**
   * Lets the current user manage the space.
   */
  private void allowManagement() {
    when(spaceService.canManageSpace(space, USERNAME)).thenReturn(true);
  }

  /**
   * An answer limited to a space is read by every member of that space: its
   * list of invited users keeps only those every member may view, and says so
   * with the note; a member (a reader) passes with no check. The same call
   * limited to no space lists every invited user as the caller sees them, with
   * no note. Mutants: the readers' test removed, which lists zoe under the
   * scope; the note never set, or set without a user left out; the readers'
   * test applied with no scope, which drops zoe; a reader checked, which
   * reads userc's permission.
   */
  @Test
  void spaceUserListsOfAScopedAnswerKeepOnlyTheUsersEveryReaderMayView() throws Exception {
    Long[] scope = { SPACE_ID };
    SpaceMcpTool tool = scopedTool(scope);
    UserACL userAcl = (UserACL) ReflectionTestUtils.getField(tool, "userAcl");
    Identity internal = new Identity(USERNAME, List.of(new MembershipEntry("/platform/users", "member")));
    ConversationState.setCurrent(new ConversationState(internal));
    Identity alice = new Identity("alice", List.of(new MembershipEntry("/platform/users", "member")));
    Identity gina = new Identity("gina", List.of(new MembershipEntry(SpaceUtils.PLATFORM_EXTERNALS_GROUP, "member")));
    when(userAcl.getUserIdentity("alice")).thenReturn(alice);
    Identity userc = new Identity("userc", List.of(new MembershipEntry("/platform/users", "member")));
    when(userAcl.getUserIdentity("gina")).thenReturn(gina);
    when(userAcl.getUserIdentity("userc")).thenReturn(userc);
    when(userAcl.hasAccessPermission(eq(UserAclPlugin.OBJECT_TYPE), anyString(), same(alice))).thenReturn(true);
    when(userAcl.hasAccessPermission(eq(UserAclPlugin.OBJECT_TYPE), anyString(), same(userc))).thenReturn(true);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userd", gina)).thenReturn(true);
    space.setVisibility(Space.PRIVATE);
    space.setMembers(new String[] { "alice", "gina", "userc" });
    space.setInvitedUsers(new String[] { "zoe", "userd" });

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://meeds.io");

      SpaceUsersPageModel invited = tool.listUsersOfSpaceByRole(SPACE_ID, SpaceRole.INVITED, null, 10);
      assertEquals(List.of("userd"), invited.users().stream().map(UserModel::getUsername).toList());
      assertEquals(SpaceMcpTool.NOT_ALL_READERS_NOTE, invited.note());

      SpaceUsersPageModel members = tool.listUsersOfSpaceByRole(SPACE_ID, SpaceRole.MEMBER, null, 10);
      assertEquals(List.of("alice", "gina", "userc"), members.users().stream().map(UserModel::getUsername).toList());
      assertNull(members.note());
      verify(userAcl, never()).hasAccessPermission(eq(UserAclPlugin.OBJECT_TYPE), eq("userc"), any(Identity.class));

      SpaceMembersPageModel spaceMembers = tool.getSpaceMembers(SPACE_ID, null, 10);
      assertEquals(List.of("alice", "gina", "userc"),
                   spaceMembers.members().stream().map(m -> m.user().getUsername()).toList());
      assertNull(spaceMembers.note());

      scope[0] = null;
      invited = tool.listUsersOfSpaceByRole(SPACE_ID, SpaceRole.INVITED, null, 10);
      assertEquals(List.of("zoe", "userd"), invited.users().stream().map(UserModel::getUsername).toList());
      assertNull(invited.note());
    }
  }

  /**
   * Under a space scope, a guest caller's own refusal leaves a member out of
   * get_space_members with no note, as a private conversation would: asking
   * there would list them no more. Mutant: the note set on the caller's own
   * refusal, which adds it here.
   */
  @Test
  void getSpaceMembersOfAScopedAnswerAddsNoNoteForTheCallersOwnRefusal() throws Exception {
    Long[] scope = { SPACE_ID };
    SpaceMcpTool tool = scopedTool(scope);
    UserACL userAcl = (UserACL) ReflectionTestUtils.getField(tool, "userAcl");
    Identity guest = new Identity(USERNAME, List.of(new MembershipEntry(SpaceUtils.PLATFORM_EXTERNALS_GROUP, "member")));
    ConversationState.setCurrent(new ConversationState(guest));
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userc", guest)).thenReturn(true);
    space.setVisibility(Space.PRIVATE);
    space.setMembers(new String[] { "zoe", "userc" });

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://meeds.io");

      SpaceMembersPageModel page = tool.getSpaceMembers(SPACE_ID, null, 10);
      assertEquals(List.of("userc"), page.members().stream().map(m -> m.user().getUsername()).toList());
      assertNull(page.note());

      scope[0] = null;
      page = tool.getSpaceMembers(SPACE_ID, null, 10);
      assertEquals(List.of("userc"), page.members().stream().map(m -> m.user().getUsername()).toList());
      assertNull(page.note());
    }
  }

  /**
   * A user every reader may view is kept, each reader's identity read once
   * for the whole answer; a reader with no identity views no one; a space
   * with no reader keeps no one. Mutants: the readers' identities read per
   * user; a missing reader identity read as a grant.
   */
  @Test
  void viewableByEveryReaderReadsEachReaderOnceAndRefusesWhatOneMayNotView() {
    UserACL userAcl = mock(UserACL.class);
    ReflectionTestUtils.setField(spaceMcpTool, "userAcl", userAcl);
    Identity alice = new Identity("alice");
    when(userAcl.getUserIdentity("alice")).thenReturn(alice);
    when(userAcl.hasAccessPermission(eq(UserAclPlugin.OBJECT_TYPE), anyString(), same(alice))).thenReturn(true);

    AtomicInteger checks = new AtomicInteger();
    Predicate<String> test = UserToolUtils.viewableByEveryReader(userAcl, new String[] { "alice" }, checks);
    assertTrue(test.test("zoe"));
    assertTrue(test.test("userd"));
    verify(userAcl, times(1)).getUserIdentity("alice");
    assertEquals(2, checks.get());

    assertFalse(UserToolUtils.viewableByEveryReader(userAcl, new String[] { "alice", "ghost" }, checks).test("zoe"));
    assertFalse(UserToolUtils.viewableByEveryReader(userAcl, new String[0], checks).test("zoe"));
  }

  /**
   * The member checks of an answer limited to a space count against the
   * checks one page runs: of a space with more members than that budget, the
   * first invited user is decided against every member, then the page ends
   * and says where the next one starts. Mutants: the member checks not
   * counted, which decides the three invited users; no next offset.
   */
  @Test
  void spaceUserListsOfAScopedAnswerBoundTheirMemberChecks() throws Exception {
    Long[] scope = { SPACE_ID };
    SpaceMcpTool tool = scopedTool(scope);
    UserACL userAcl = (UserACL) ReflectionTestUtils.getField(tool, "userAcl");
    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME,
                                                                    List.of(new MembershipEntry("/platform/users", "member")))));
    String[] members = new String[UserToolUtils.MAX_CHECKS_PER_PAGE + 500];
    for (int i = 0; i < members.length; i++) {
      members[i] = "member" + i;
    }
    when(userAcl.getUserIdentity(anyString())).thenAnswer(invocation -> new Identity(invocation.getArgument(0, String.class)));
    when(userAcl.hasAccessPermission(eq(UserAclPlugin.OBJECT_TYPE), anyString(), any(Identity.class))).thenReturn(true);
    space.setVisibility(Space.PRIVATE);
    space.setMembers(members);
    space.setInvitedUsers(new String[] { "zoe", "userc", "userd" });

    try (MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class)) {
      commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://meeds.io");

      SpaceUsersPageModel page = tool.listUsersOfSpaceByRole(SPACE_ID, SpaceRole.INVITED, null, 10);
      assertEquals(List.of("zoe"), page.users().stream().map(UserModel::getUsername).toList());
      assertEquals(1, tokens.positionOf(page.nextOffset(), USERNAME, role(SpaceRole.INVITED)));
      assertTrue(page.hasMore());
      assertNull(page.note());
    }
    verify(userAcl, times(members.length)).hasAccessPermission(eq(UserAclPlugin.OBJECT_TYPE), anyString(), any(Identity.class));
  }

  /**
   * An acting identity that cannot be read refuses the two space user lists,
   * never reads as an answer limited to no space. Mutant: the exception read
   * as no scope, which lists the users.
   */
  @Test
  void spaceUserListsAreRefusedWhenTheIdentityCannotBeRead() {
    space.setVisibility(Space.PRIVATE);
    space.setMembers(new String[] { "zoe" });
    ReflectionTestUtils.setField(spaceMcpTool, "userAcl", mock(UserACL.class));
    try (MockedStatic<McpToolUtils> mcpToolUtils = mockStatic(McpToolUtils.class, CALLS_REAL_METHODS)) {
      mcpToolUtils.when(McpToolUtils::getCurrentActingIdentity).thenThrow(new IllegalStateException("refused identity"));

      assertThrows(IllegalStateException.class, () -> spaceMcpTool.getSpaceMembers(SPACE_ID, null, 10));
      assertThrows(IllegalStateException.class,
                   () -> spaceMcpTool.listUsersOfSpaceByRole(SPACE_ID, SpaceRole.MEMBER, null, 10));
    }
  }

  private SpaceMcpTool scopedTool(Long[] scope) {
    SpaceMcpTool tool = new SpaceMcpTool() {
      @Override
      protected Long getScopeSpaceId() {
        return scope[0];
      }
    };
    UserACL userAcl = mock(UserACL.class);
    IdentityManager identityManager = mock(IdentityManager.class);
    UserPortalConfigService portalConfigService = mock(UserPortalConfigService.class);
    PortalConfig site = mock(PortalConfig.class);
    when(site.getName()).thenReturn("dw");
    when(portalConfigService.getDefaultSite(anyString())).thenReturn(site);
    ReflectionTestUtils.setField(tool, "spaceService", spaceService);
    ReflectionTestUtils.setField(tool, "pageTokenService", tokens);
    ReflectionTestUtils.setField(tool, "userAcl", userAcl);
    ReflectionTestUtils.setField(tool, "identityManager", identityManager);
    ReflectionTestUtils.setField(tool, "portalConfigService", portalConfigService);
    ReflectionTestUtils.setField(tool, "profilePropertyService", mock(ProfilePropertyService.class));
    ReflectionTestUtils.setField(tool, "translationService", mock(TranslationService.class));
    for (String username : List.of("alice", "gina", "zoe", "userc", "userd")) {
      org.exoplatform.social.core.identity.model.Identity identity =
                                                                    new org.exoplatform.social.core.identity.model.Identity(OrganizationIdentityProvider.NAME,
                                                                                                                            username);
      identity.setId(String.valueOf(Math.abs(username.hashCode())));
      identity.setEnable(true);
      identity.setProfile(new Profile(identity));
      when(identityManager.getOrCreateUserIdentity(username)).thenReturn(identity);
    }
    return tool;
  }

  /**
   * @return the mocked list of the space's sub-spaces the current user can
   *         access, returned by the space service
   */
  private ListAccess<Space> mockSubSpaces() {
    space.setVisibility(Space.PRIVATE);
    @SuppressWarnings("unchecked")
    ListAccess<Space> subSpaces = mock(ListAccess.class);
    when(spaceService.getAccessibleSpacesByFilter(eq(USERNAME), any())).thenReturn(subSpaces);
    return subSpaces;
  }

  /**
   * @param scopeSpaceId the space the calls are limited to, null for none
   * @return a tool whose calls are limited to that space
   */
  private SpaceMcpTool toolLimitedTo(Long scopeSpaceId) {
    SpaceMcpTool tool = new SpaceMcpTool() {
      @Override
      protected Long getScopeSpaceId() {
        return scopeSpaceId;
      }
    };
    ReflectionTestUtils.setField(tool, "spaceService", spaceService);
    ReflectionTestUtils.setField(tool, "pageTokenService", tokens);
    return tool;
  }

  /**
   * @return the static mock answering the domain the space models are built
   *         with
   */
  private static MockedStatic<CommonsUtils> mockCurrentDomain() {
    MockedStatic<CommonsUtils> commonsUtils = mockStatic(CommonsUtils.class);
    commonsUtils.when(CommonsUtils::getCurrentDomain).thenReturn("https://meeds.io");
    return commonsUtils;
  }

  /**
   * @param page a page of sub-spaces
   * @return the ids of its sub-spaces
   */
  private static List<Long> spaceIds(SubSpacesPageModel page) {
    return page.subSpaces().stream().map(SpaceModel::getSpaceId).toList();
  }

  /**
   * @param id         the sub-space id
   * @param visibility its visibility
   * @return a sub-space of the space, with no member
   */
  private static Space subSpace(long id, String visibility) {
    Space subSpace = new Space();
    subSpace.setId(String.valueOf(id));
    subSpace.setVisibility(visibility);
    subSpace.setRegistration(Space.OPEN);
    subSpace.setParentSpaceId(SPACE_ID);
    subSpace.setTemplateId(1L);
    subSpace.setMembers(new String[0]);
    subSpace.setManagers(new String[0]);
    return subSpace;
  }

  private static String role(SpaceRole role) {
    return "list_users_of_space_by_role:" + SPACE_ID + ":" + role;
  }

}
