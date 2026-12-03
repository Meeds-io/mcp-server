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
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.mockito.MockedStatic;

import org.exoplatform.commons.utils.ListAccess;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.portal.config.UserPortalConfigService;
import org.exoplatform.portal.config.model.PortalConfig;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.services.user.UserStateModel;
import org.exoplatform.services.user.UserStateService;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.manager.RelationshipManager;
import org.exoplatform.social.core.profile.ProfileFilter;
import org.exoplatform.social.core.profileproperty.ProfilePropertyService;
import org.exoplatform.social.core.relationship.model.Relationship;
import org.exoplatform.social.core.space.SpaceUtils;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.mcp.server.tool.model.OnlineStatusModel;
import io.meeds.mcp.server.tool.model.UserModel;
import io.meeds.mcp.server.tool.model.UsersPageModel;
import io.meeds.mcp.server.tool.service.PageTokenService;
import io.meeds.mcp.server.tool.service.PageTokens;
import io.meeds.mcp.server.tool.util.UserToolUtils;
import io.meeds.mcp.server.util.McpToolUtils;
import io.meeds.social.translation.service.TranslationService;
import io.meeds.social.user.plugin.UserAclPlugin;

/**
 * Pins the view check of {@link UserMcpTool#getUserByUsername(String)} with
 * plain mocks: the rule itself is social's user ACL plugin, which the lighter
 * integration-test container of {@link UserMcpToolTest} does not decide for a
 * guest. The default caller is a guest, a member of
 * {@link SpaceUtils#PLATFORM_EXTERNALS_GROUP}.
 */
class UserMcpToolAclTest {

  private static final String                         VIEWER                 = "guest";

  private static final long                           SPACE_ID               = 7L;

  private static final String                         ONLINE                 = "list_online_users";

  private static final String                         USERB_CONNECTIONS      = "list_user_connections:userb";

  private static final String                         DENIED                 =
                                                             "User '%s' isn't accessible by the current user: neither their details nor their profile page can be viewed.";

  private final PageTokenService                      tokens                 = PageTokens.create();

  private final IdentityManager                       identityManager        = mock(IdentityManager.class);

  private final UserACL                               userAcl                = mock(UserACL.class);

  private final UserPortalConfigService               portalConfigService    = mock(UserPortalConfigService.class);

  private final UserStateService                      userStateService       = mock(UserStateService.class);

  private final RelationshipManager                   relationshipManager    = mock(RelationshipManager.class);

  private final SpaceService                          spaceService           = mock(SpaceService.class);

  private final Space                                 space                  = new Space();


  private final org.exoplatform.services.security.Identity viewerAclIdentity =
                                                                             new org.exoplatform.services.security.Identity(VIEWER,
                                                                                                                            List.of(new MembershipEntry(SpaceUtils.PLATFORM_EXTERNALS_GROUP,
                                                                                                                                                        "member")));

  private final UserMcpTool                           userMcpTool            =
                                                                  new UserMcpTool(identityManager,
                                                                                  mock(ProfilePropertyService.class),
                                                                                  userAcl,
                                                                                  mock(TranslationService.class),
                                                                                  portalConfigService,
                                                                                  relationshipManager,
                                                                                  userStateService);

  @BeforeEach
  void setUp() {
    ReflectionTestUtils.setField(userMcpTool, "pageTokenService", tokens);
    ConversationState.setCurrent(new ConversationState(viewerAclIdentity));
    // What building a profile needs, so that a missing check fails on the
    // assertion and not on an unstubbed collaborator
    when(userAcl.getUserIdentity(VIEWER)).thenReturn(viewerAclIdentity);
    PortalConfig site = mock(PortalConfig.class);
    when(site.getName()).thenReturn("dw");
    when(portalConfigService.getDefaultSite(anyString())).thenReturn(site);
  }

  @AfterEach
  void tearDown() {
    ConversationState.setCurrent(null);
  }

  @Test
  void getUserByUsernameRefusedWhenTheViewerMayNotViewTheUser() {
    Identity zoe = spy(userIdentity("zoe"));
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(zoe);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "zoe", viewerAclIdentity)).thenReturn(false);

    IllegalAccessException exception = assertThrows(IllegalAccessException.class,
                                                    () -> userMcpTool.getUserByUsername("zoe"));

    assertEquals("User 'zoe' isn't accessible by the current user: neither their details nor their profile page can be viewed.", exception.getMessage());
    verify(zoe, never()).getProfile();
  }

  @Test
  void getUserByUsernameReturnsTheUserTheViewerMayView() throws Exception {
    Identity userb = userIdentity("userb");
    when(identityManager.getOrCreateUserIdentity("userb")).thenReturn(userb);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userb", viewerAclIdentity)).thenReturn(true);

    UserModel user = userMcpTool.getUserByUsername("userb");

    assertNotNull(user);
    assertEquals("userb", user.getUsername());
  }

  @Test
  void getUserByUsernameGivesAnInternalViewerAUserTheRuleWouldRefuse() throws Exception {
    org.exoplatform.services.security.Identity internalViewer = internalViewer();
    ConversationState.setCurrent(new ConversationState(internalViewer));
    when(userAcl.getUserIdentity("internal")).thenReturn(internalViewer);
    when(identityManager.getOrCreateUserIdentity("userg")).thenReturn(userIdentity("userg"));

    UserModel user = userMcpTool.getUserByUsername("userg");

    assertNotNull(user);
    assertEquals("userg", user.getUsername());
    verify(userAcl, never()).hasAccessPermission(anyString(), anyString(), any(org.exoplatform.services.security.Identity.class));
  }

  /**
   * Pins the invariant that the rule is asked about the identity the lookup
   * returned, never about the argument, whatever input makes the two differ:
   * the mapping of "@usera" to usera is the test's, not the real lookup's.
   */
  @Test
  void getUserByUsernameChecksViewOnTheUsernameOfTheIdentityFound() {
    when(identityManager.getOrCreateUserIdentity("@usera")).thenReturn(userIdentity("usera"));

    assertThrows(IllegalAccessException.class, () -> userMcpTool.getUserByUsername("@usera"));

    verify(userAcl).hasAccessPermission(eq(UserAclPlugin.OBJECT_TYPE), eq("usera"), same(viewerAclIdentity));
    verify(userAcl, never()).hasAccessPermission(anyString(), eq("@usera"), any(org.exoplatform.services.security.Identity.class));
  }

  @Test
  void getUserByUsernameAnswersAGuestAboutAnUnknownUserAsAboutARefusedOne() {
    IllegalAccessException exception = assertThrows(IllegalAccessException.class,
                                                    () -> userMcpTool.getUserByUsername("nobody"));

    assertEquals("User 'nobody' isn't accessible by the current user: neither their details nor their profile page can be viewed.", exception.getMessage());
    verifyNoInteractions(userAcl);
  }

  @Test
  void getUserByUsernameAnswersAGuestAboutADisabledUserAsAboutARefusedOne() {
    Identity disabled = userIdentity("disabled");
    disabled.setEnable(false);
    when(identityManager.getOrCreateUserIdentity("disabled")).thenReturn(disabled);

    IllegalAccessException exception = assertThrows(IllegalAccessException.class,
                                                    () -> userMcpTool.getUserByUsername("disabled"));

    assertEquals("User 'disabled' isn't accessible by the current user: neither their details nor their profile page can be viewed.", exception.getMessage());
    verifyNoInteractions(userAcl);
  }

  @Test
  void getUserByUsernameReturnsNullToAnInternalViewerForAnUnknownUser() throws Exception {
    ConversationState.setCurrent(new ConversationState(internalViewer()));

    assertNull(userMcpTool.getUserByUsername("nobody"));

    verifyNoInteractions(userAcl);
  }

  @Test
  void getUserByUsernameReturnsNullToAnInternalViewerForADisabledUser() throws Exception {
    ConversationState.setCurrent(new ConversationState(internalViewer()));
    Identity disabled = userIdentity("disabled");
    disabled.setEnable(false);
    when(identityManager.getOrCreateUserIdentity("disabled")).thenReturn(disabled);

    assertNull(userMcpTool.getUserByUsername("disabled"));

    verifyNoInteractions(userAcl);
  }

  @Test
  void getUserByUsernameRefusesABlankUsername() {
    assertThrows(IllegalArgumentException.class, () -> userMcpTool.getUserByUsername(" "));

    verifyNoInteractions(userAcl);
  }

  @Test
  void getUserOnlineStatusRefusedWhenTheViewerMayNotViewTheUser() {
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(userIdentity("zoe"));
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "zoe", viewerAclIdentity)).thenReturn(false);

    IllegalAccessException exception = assertThrows(IllegalAccessException.class,
                                                    () -> userMcpTool.getUserOnlineStatus("zoe"));

    assertEquals(DENIED.formatted("zoe"), exception.getMessage());
    verifyNoInteractions(userStateService);
  }

  @Test
  void getUserOnlineStatusReturnsThePresenceOfAUserTheViewerMayView() throws Exception {
    when(identityManager.getOrCreateUserIdentity("userb")).thenReturn(userIdentity("userb"));
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userb", viewerAclIdentity)).thenReturn(true);
    when(userStateService.isOnline("userb")).thenReturn(true);

    OnlineStatusModel status = userMcpTool.getUserOnlineStatus("@userb");

    assertTrue(status.online());
  }

  @Test
  void getUserOnlineStatusAnswersAGuestAboutAnUnknownOrDisabledUserAsAboutARefusedOne() {
    Identity disabled = userIdentity("disabled");
    disabled.setEnable(false);
    when(identityManager.getOrCreateUserIdentity("disabled")).thenReturn(disabled);

    assertEquals(DENIED.formatted("nobody"),
                 assertThrows(IllegalAccessException.class, () -> userMcpTool.getUserOnlineStatus("nobody")).getMessage());
    assertEquals(DENIED.formatted("disabled"),
                 assertThrows(IllegalAccessException.class, () -> userMcpTool.getUserOnlineStatus("disabled")).getMessage());
    verifyNoInteractions(userAcl, userStateService);
  }

  @Test
  void getUserOnlineStatusGivesAnInternalViewerAnyUserAndNamesAnUnknownOne() throws Exception {
    org.exoplatform.services.security.Identity internalViewer = internalViewer();
    ConversationState.setCurrent(new ConversationState(internalViewer));
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(userIdentity("zoe"));

    assertNotNull(userMcpTool.getUserOnlineStatus("zoe"));
    IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                                                      () -> userMcpTool.getUserOnlineStatus("nobody"));
    assertEquals("User 'nobody' doesn't exist. Use search_users to find a valid username.", exception.getMessage());
    verify(userAcl, never()).hasAccessPermission(anyString(), anyString(), any(org.exoplatform.services.security.Identity.class));
  }

  @Test
  void searchUsersDropsForAGuestTheProfileLinkOfAUserTheyMayNotView() {
    mockSearchResults(userIdentity("zoe"), userIdentity("userb"));
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "zoe", viewerAclIdentity)).thenReturn(false);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userb", viewerAclIdentity)).thenReturn(true);

    List<UserModel> users = userMcpTool.searchUsers("u", 0, 10);

    assertEquals(2, users.size());
    assertEquals("zoe", users.get(0).getUsername());
    assertNull(users.get(0).getProfilePageUrl());
    assertEquals("userb", users.get(1).getUsername());
    assertTrue(users.get(1).getProfilePageUrl().endsWith("/profile/userb"));
  }

  @Test
  void searchUsersKeepsEveryProfileLinkForAnInternalViewer() {
    ConversationState.setCurrent(new ConversationState(internalViewer()));
    mockSearchResults(userIdentity("zoe"));

    List<UserModel> users = userMcpTool.searchUsers("u", 0, 10);

    assertTrue(users.get(0).getProfilePageUrl().endsWith("/profile/zoe"));
    verify(userAcl, never()).hasAccessPermission(anyString(), anyString(), any(org.exoplatform.services.security.Identity.class));
  }

  @Test
  void listUserConnectionsRefusedWhenTheViewerMayNotViewTheUser() {
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(userIdentity("zoe"));

    assertEquals(DENIED.formatted("zoe"),
                 assertThrows(IllegalAccessException.class, () -> userMcpTool.listUserConnections("zoe", null, 10)).getMessage());
    assertEquals(DENIED.formatted("nobody"),
                 assertThrows(IllegalAccessException.class, () -> userMcpTool.listUserConnections("nobody", null, 10)).getMessage());
    verifyNoInteractions(relationshipManager);
  }

  @Test
  void listUserConnectionsGivesAGuestOnlyTheConnectionsTheyMayView() throws Exception {
    Identity userb = userIdentity("userb");
    when(identityManager.getOrCreateUserIdentity("userb")).thenReturn(userb);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userb", viewerAclIdentity)).thenReturn(true);
    ListAccess<Identity> connections = listAccess(userIdentity("zoe"), userIdentity("userc"));
    when(relationshipManager.getConnections(userb)).thenReturn(connections);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userc", viewerAclIdentity)).thenReturn(true);

    assertEquals(List.of("userc"), usernames(userMcpTool.listUserConnections("userb", null, 10)));
  }

  @Test
  void listUserConnectionsGivesAnInternalViewerEveryConnection() throws Exception {
    ConversationState.setCurrent(new ConversationState(internalViewer()));
    Identity userb = userIdentity("userb");
    when(identityManager.getOrCreateUserIdentity("userb")).thenReturn(userb);
    ListAccess<Identity> connections = listAccess(userIdentity("zoe"), userIdentity("userc"));
    when(relationshipManager.getConnections(userb)).thenReturn(connections);

    assertEquals(List.of("zoe", "userc"), usernames(userMcpTool.listUserConnections("userb", null, 10)));
    verify(userAcl, never()).hasAccessPermission(anyString(), anyString(), any(org.exoplatform.services.security.Identity.class));
    // An internal viewer's page reads its limit and one more, in one load
    verify(connections).load(0, 11);
    verify(connections, never()).load(0, 100);
  }

  @Test
  void getConnectionStatusRefusedWhenTheViewerMayNotViewTheUser() {
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(userIdentity("zoe"));

    assertEquals(DENIED.formatted("zoe"),
                 assertThrows(IllegalAccessException.class, () -> userMcpTool.getConnectionStatus("zoe")).getMessage());
    assertEquals(DENIED.formatted("nobody"),
                 assertThrows(IllegalAccessException.class, () -> userMcpTool.getConnectionStatus("nobody")).getMessage());
    verify(relationshipManager, never()).getStatus(any(), any());
  }

  /**
   * A guest reads their relationship with a user they may not view when they
   * have one, here a request that user sent them, as they may accept it.
   * Mutant: the relationship ignored, which refuses it.
   */
  @Test
  void getConnectionStatusAnswersAGuestAboutAUserTheyHaveARequestFrom() throws Exception {
    Identity me = userIdentity(VIEWER);
    Identity zoe = userIdentity("zoe");
    when(identityManager.getOrCreateUserIdentity(VIEWER)).thenReturn(me);
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(zoe);
    when(relationshipManager.get(me, zoe)).thenReturn(new Relationship(zoe, me, Relationship.Type.PENDING));
    when(relationshipManager.getStatus(me, zoe)).thenReturn(Relationship.Type.PENDING);

    assertEquals("PENDING", userMcpTool.getConnectionStatus("zoe"));
  }

  /**
   * An internal caller reads no relationship to be let through the guest
   * check. Mutant: the relationship read before the guest test.
   */
  @Test
  void acceptConnectionRequestReadsTheRelationshipOnceForAnInternalViewer() throws Exception {
    org.exoplatform.services.security.Identity internalViewer = internalViewer();
    ConversationState.setCurrent(new ConversationState(internalViewer));
    Identity me = userIdentity("internal");
    Identity zoe = userIdentity("zoe");
    when(identityManager.getOrCreateUserIdentity("internal")).thenReturn(me);
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(zoe);
    when(relationshipManager.get(zoe, me)).thenReturn(new Relationship(zoe, me, Relationship.Type.PENDING));

    userMcpTool.acceptConnectionRequest("zoe");

    verify(relationshipManager).get(zoe, me);
    verify(relationshipManager, never()).get(me, zoe);
  }

  @Test
  void getConnectionStatusAnswersAGuestAboutAUserTheyMayView() throws Exception {
    Identity me = userIdentity(VIEWER);
    Identity userb = userIdentity("userb");
    when(identityManager.getOrCreateUserIdentity(VIEWER)).thenReturn(me);
    when(identityManager.getOrCreateUserIdentity("userb")).thenReturn(userb);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userb", viewerAclIdentity)).thenReturn(true);
    when(relationshipManager.getStatus(me, userb)).thenReturn(Relationship.Type.CONFIRMED);

    assertEquals("CONFIRMED", userMcpTool.getConnectionStatus("userb"));
  }

  @Test
  void getConnectionStatusNamesAnUnknownUserToAnInternalViewer() {
    ConversationState.setCurrent(new ConversationState(internalViewer()));

    assertEquals("User 'nobody' doesn't exist. Use search_users to find a valid username.",
                 assertThrows(IllegalArgumentException.class, () -> userMcpTool.getConnectionStatus("nobody")).getMessage());
  }

  @Test
  void listConnectionSuggestionsGivesAGuestOnlyTheUsersTheyMayView() {
    Identity me = userIdentity(VIEWER);
    when(identityManager.getOrCreateUserIdentity(VIEWER)).thenReturn(me);
    Map<Identity, Integer> suggestions = new LinkedHashMap<>();
    for (String username : List.of("zoe", "userc")) {
      Identity identity = userIdentity(username);
      suggestions.put(identity, 1);
      when(identityManager.getOrCreateUserIdentity(username)).thenReturn(identity);
    }
    when(relationshipManager.getSuggestions(me, 0, 0, 10 + UserToolUtils.MAX_CHECKS_PER_PAGE)).thenReturn(suggestions);
    when(relationshipManager.getSuggestions(me, 0, 0, 10)).thenReturn(suggestions);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userc", viewerAclIdentity)).thenReturn(true);

    assertEquals(List.of("userc"), usernames(userMcpTool.listConnectionSuggestions(10)));

    ConversationState.setCurrent(new ConversationState(internalViewer()));
    when(identityManager.getOrCreateUserIdentity("internal")).thenReturn(me);
    assertEquals(List.of("zoe", "userc"), usernames(userMcpTool.listConnectionSuggestions(10)));
    // Only the guest's suggestions are read past the limit
    verify(relationshipManager, times(1)).getSuggestions(me, 0, 0, 10 + UserToolUtils.MAX_CHECKS_PER_PAGE);
    verify(relationshipManager, times(1)).getSuggestions(me, 0, 0, 10);
  }

  /**
   * A guest whose first {@code limit} suggestions are users they may not view
   * still gets the viewable suggestions that follow, up to {@code limit}:
   * their suggestions are read further than the limit, then filtered. An
   * internal viewer's are read to the limit only, which
   * {@link #listConnectionSuggestionsGivesAGuestOnlyTheUsersTheyMayView}
   * verifies. Mutants: the suggestions
   * read to the limit for a guest, which returns nothing; the page not
   * limited, which returns both viewable ones.
   */
  @Test
  void listConnectionSuggestionsReadsAGuestsSuggestionsPastTheLimit() {
    Identity me = userIdentity(VIEWER);
    when(identityManager.getOrCreateUserIdentity(VIEWER)).thenReturn(me);
    Map<Identity, Integer> suggestions = new LinkedHashMap<>();
    for (String username : List.of("zoe", "usere", "userc", "userd")) {
      Identity identity = userIdentity(username);
      suggestions.put(identity, 1);
      when(identityManager.getOrCreateUserIdentity(username)).thenReturn(identity);
    }
    when(relationshipManager.getSuggestions(me, 0, 0, 2 + UserToolUtils.MAX_CHECKS_PER_PAGE)).thenReturn(suggestions);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userc", viewerAclIdentity)).thenReturn(true);

    assertEquals(List.of("userc"), usernames(userMcpTool.listConnectionSuggestions(2)));

    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userd", viewerAclIdentity)).thenReturn(true);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "usere", viewerAclIdentity)).thenReturn(true);
    assertEquals(List.of("usere", "userc"), usernames(userMcpTool.listConnectionSuggestions(2)));
  }

  /**
   * A guest's page of online users stops once it ran
   * {@value UserToolUtils#MAX_CHECKS_PER_PAGE} checks, checks no user past
   * them, and says where the next page starts, which reaches the late
   * viewable user. Mutants: no guard, which returns the late user on the
   * first page; the next offset absent or counting listed users.
   */
  @Test
  void listOnlineUsersStopsAGuestsPageAfterItsRefusedChecks() {
    List<UserStateModel> online = new java.util.ArrayList<>();
    for (int i = 0; i < UserToolUtils.MAX_CHECKS_PER_PAGE; i++) {
      online.add(new UserStateModel("user" + i, 0L, "available"));
    }
    online.add(new UserStateModel("late", 0L, "available"));
    when(userStateService.online()).thenReturn(online);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "late", viewerAclIdentity)).thenReturn(true);

    UsersPageModel<OnlineStatusModel> first = userMcpTool.listOnlineUsers(null, 10);
    assertTrue(first.users().isEmpty());
    assertEquals(UserToolUtils.MAX_CHECKS_PER_PAGE, tokens.positionOf(first.nextOffset(), caller(), ONLINE));
    assertTrue(first.hasMore());
    verify(userAcl, never()).hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "late", viewerAclIdentity);

    UsersPageModel<OnlineStatusModel> next = userMcpTool.listOnlineUsers(first.nextOffset(), 10);
    assertEquals(List.of("late"), next.users().stream().map(OnlineStatusModel::username).toList());
    assertNull(next.nextOffset());
  }

  /**
   * A guest gets the presence of the online users they may view only, and the
   * offset is a position in the list of online users: offset 2 starts at
   * userd. An internal viewer gets every online user. Mutant: the offset
   * counting viewable users, which gives nothing at offset 2.
   */
  @Test
  void listOnlineUsersGivesAGuestOnlyTheUsersTheyMayView() {
    when(userStateService.online()).thenReturn(List.of(new UserStateModel("zoe", 0L, "available"),
                                                       new UserStateModel("userc", 0L, "available"),
                                                       new UserStateModel("userd", 0L, "available")));
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userc", viewerAclIdentity)).thenReturn(true);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userd", viewerAclIdentity)).thenReturn(true);

    assertEquals(List.of("userc", "userd"), userMcpTool.listOnlineUsers(null, 10).users().stream().map(OnlineStatusModel::username).toList());
    assertEquals(List.of("userd"), userMcpTool.listOnlineUsers(tokens.tokenOf(2, caller(), ONLINE), 10).users().stream().map(OnlineStatusModel::username).toList());

    ConversationState.setCurrent(new ConversationState(internalViewer()));
    assertEquals(List.of("zoe", "userc", "userd"),
                 userMcpTool.listOnlineUsers(null, 10).users().stream().map(OnlineStatusModel::username).toList());
  }

  /**
   * A guest's page of connections is read by batches until it is full, and its
   * offset is a position in the list of connections: of 150 connections, only
   * the 121st and the 141st are viewable, so offset 121 gives the 141st alone.
   * Mutants: a single batch, which returns nothing; the offset counting
   * viewable connections, which returns nothing at offset 121.
   */
  @Test
  void listUserConnectionsReadsAGuestsPageAcrossBatchesWithAnOffsetAmongViewableUsers() throws Exception {
    Identity userb = userIdentity("userb");
    when(identityManager.getOrCreateUserIdentity("userb")).thenReturn(userb);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userb", viewerAclIdentity)).thenReturn(true);
    Identity[] connections = new Identity[150];
    for (int i = 0; i < connections.length; i++) {
      connections[i] = userIdentity("user" + i);
    }
    ListAccess<Identity> listAccess = listAccess(connections);
    when(relationshipManager.getConnections(userb)).thenReturn(listAccess);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "user120", viewerAclIdentity)).thenReturn(true);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "user140", viewerAclIdentity)).thenReturn(true);

    assertEquals(List.of("user120", "user140"), usernames(userMcpTool.listUserConnections("userb", null, 10)));
    assertEquals(List.of("user140"), usernames(userMcpTool.listUserConnections("userb", tokens.tokenOf(121, caller(), USERB_CONNECTIONS), 10)));
  }

  /**
   * A guest's page of connections stops once it ran
   * {@value UserToolUtils#MAX_CHECKS_PER_PAGE} checks and says where the next
   * page starts, which reaches the viewable connection after them. Mutants:
   * the guard removed, which returns it on the first page; no next offset.
   */
  @Test
  void listUserConnectionsStopsAGuestsPageAfterItsRefusedChecks() throws Exception {
    Identity userb = userIdentity("userb");
    when(identityManager.getOrCreateUserIdentity("userb")).thenReturn(userb);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userb", viewerAclIdentity)).thenReturn(true);
    Identity[] connections = new Identity[1100];
    for (int i = 0; i < connections.length; i++) {
      connections[i] = userIdentity("user" + i);
    }
    ListAccess<Identity> listAccess = listAccess(connections);
    when(relationshipManager.getConnections(userb)).thenReturn(listAccess);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "user1000", viewerAclIdentity)).thenReturn(true);

    UsersPageModel<UserModel> first = userMcpTool.listUserConnections("userb", null, 10);
    assertTrue(first.users().isEmpty());
    assertEquals(UserToolUtils.MAX_CHECKS_PER_PAGE, tokens.positionOf(first.nextOffset(), caller(), USERB_CONNECTIONS));
    assertEquals(List.of("user1000"), usernames(userMcpTool.listUserConnections("userb", first.nextOffset(), 1)));
  }

  /**
   * A guest who may view every connection reaches, by the offset, a
   * connection past the first 1000, and a page holds no more than its limit
   * even when one batch holds more viewable connections. Mutants: a guard
   * on the connections read, which returns nothing at offset 1050; the page
   * not limited within a batch, which returns two at limit 1.
   */
  @Test
  void listUserConnectionsReachesAGuestEveryConnectionTheyMayView() throws Exception {
    Identity userb = userIdentity("userb");
    when(identityManager.getOrCreateUserIdentity("userb")).thenReturn(userb);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userb", viewerAclIdentity)).thenReturn(true);
    Identity[] connections = new Identity[1100];
    for (int i = 0; i < connections.length; i++) {
      connections[i] = userIdentity("user" + i);
    }
    ListAccess<Identity> listAccess = listAccess(connections);
    when(relationshipManager.getConnections(userb)).thenReturn(listAccess);
    when(userAcl.hasAccessPermission(eq(UserAclPlugin.OBJECT_TYPE), anyString(), same(viewerAclIdentity))).thenReturn(true);

    assertEquals(List.of("user1050", "user1051"), usernames(userMcpTool.listUserConnections("userb", tokens.tokenOf(1050, caller(), USERB_CONNECTIONS), 2)));
    assertEquals(List.of("user0"), usernames(userMcpTool.listUserConnections("userb", null, 1)));
  }

  /**
   * A guest's relationship lets them reach only an enabled user: a disabled
   * user they have a request from gets the answer of an unknown user.
   * Mutant: the enabled test removed, which answers PENDING.
   */
  @Test
  void getConnectionStatusAnswersAGuestAboutADisabledRelatedUserAsAboutARefusedOne() {
    Identity me = userIdentity(VIEWER);
    Identity zoe = userIdentity("zoe");
    zoe.setEnable(false);
    when(identityManager.getOrCreateUserIdentity(VIEWER)).thenReturn(me);
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(zoe);
    when(relationshipManager.get(me, zoe)).thenReturn(new Relationship(zoe, me, Relationship.Type.PENDING));
    when(relationshipManager.getStatus(me, zoe)).thenReturn(Relationship.Type.PENDING);

    assertEquals(DENIED.formatted("zoe"),
                 assertThrows(IllegalAccessException.class, () -> userMcpTool.getConnectionStatus("zoe")).getMessage());
  }

  @Test
  void sendConnectionRequestRefusedToAGuestForAUserTheyMayNotView() throws Exception {
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(userIdentity("zoe"));

    assertEquals(DENIED.formatted("zoe"),
                 assertThrows(IllegalAccessException.class, () -> userMcpTool.sendConnectionRequest("zoe")).getMessage());
    assertEquals(DENIED.formatted("nobody"),
                 assertThrows(IllegalAccessException.class, () -> userMcpTool.sendConnectionRequest("nobody")).getMessage());
    verifyNoInteractions(relationshipManager);
  }

  @Test
  void sendConnectionRequestLetsAGuestInviteAUserTheyMayView() throws Exception {
    Identity me = userIdentity(VIEWER);
    Identity userb = userIdentity("userb");
    when(identityManager.getOrCreateUserIdentity(VIEWER)).thenReturn(me);
    when(identityManager.getOrCreateUserIdentity("userb")).thenReturn(userb);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userb", viewerAclIdentity)).thenReturn(true);

    userMcpTool.sendConnectionRequest("userb");

    verify(relationshipManager).inviteToConnect(me, userb);
  }

  /**
   * A guest answers a request they received from a user they may not view,
   * since they have a relationship with them; with no relationship, the answer
   * is the one of an unknown user. Mutant: the relationship ignored, which
   * refuses the request the guest received.
   */
  @Test
  void acceptAndRefuseConnectionRequestLetAGuestAnswerARequestTheyReceived() throws Exception {
    Identity me = userIdentity(VIEWER);
    Identity zoe = userIdentity("zoe");
    Identity userc = userIdentity("userc");
    when(identityManager.getOrCreateUserIdentity(VIEWER)).thenReturn(me);
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(zoe);
    when(identityManager.getOrCreateUserIdentity("userc")).thenReturn(userc);
    Relationship request = new Relationship(zoe, me, Relationship.Type.PENDING);
    when(relationshipManager.get(zoe, me)).thenReturn(request);
    when(relationshipManager.get(me, zoe)).thenReturn(request);

    userMcpTool.acceptConnectionRequest("zoe");
    userMcpTool.refuseConnectionRequest("zoe");

    verify(relationshipManager).confirm(me, zoe);
    verify(relationshipManager).deny(me, zoe);
    assertEquals(DENIED.formatted("userc"),
                 assertThrows(IllegalAccessException.class, () -> userMcpTool.acceptConnectionRequest("userc")).getMessage());
    assertEquals(DENIED.formatted("userc"),
                 assertThrows(IllegalAccessException.class, () -> userMcpTool.refuseConnectionRequest("userc")).getMessage());
    assertEquals(DENIED.formatted("nobody"),
                 assertThrows(IllegalAccessException.class, () -> userMcpTool.acceptConnectionRequest("nobody")).getMessage());
  }

  /**
   * A guest withdraws a relationship they have with a user they may not view;
   * with none, the answer is the one of an unknown user, never "no
   * relationship", which would tell that the account exists.
   */
  @Test
  void removeConnectionAnswersAGuestWithNoRelationshipAsAboutAnUnknownUser() throws Exception {
    Identity me = userIdentity(VIEWER);
    Identity zoe = userIdentity("zoe");
    Identity userc = userIdentity("userc");
    when(identityManager.getOrCreateUserIdentity(VIEWER)).thenReturn(me);
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(zoe);
    when(identityManager.getOrCreateUserIdentity("userc")).thenReturn(userc);
    Relationship sent = new Relationship(me, zoe, Relationship.Type.PENDING);
    when(relationshipManager.get(me, zoe)).thenReturn(sent);

    userMcpTool.removeConnection("zoe");

    verify(relationshipManager).delete(sent);
    assertEquals(DENIED.formatted("userc"),
                 assertThrows(IllegalAccessException.class, () -> userMcpTool.removeConnection("userc")).getMessage());
  }

  /**
   * In an answer limited to a space, a profile some member of that space may
   * not view is refused with the PO's text, though the asker and the other
   * members may view it; the profile is not read. Mutants: the readers' test
   * removed, which returns zoe; another text.
   */
  @Test
  void getUserByUsernameInAnAnswerReadInASpaceRefusesAProfileOneMemberMayNotView() {
    Long[] scope = { SPACE_ID };
    UserMcpTool tool = scopedTool(scope);
    ConversationState.setCurrent(new ConversationState(internalViewer()));
    Identity zoe = spy(userIdentity("zoe"));
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(zoe);
    org.exoplatform.services.security.Identity alice = readerIdentity("alice");
    org.exoplatform.services.security.Identity gina = readerIdentity("gina");
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "zoe", alice)).thenReturn(true);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "zoe", gina)).thenReturn(false);
    space.setMembers(new String[] { "alice", "gina" });

    assertEquals("I can't provide information about this person here. Ask me in a private conversation for more details.",
                 assertThrows(IllegalAccessException.class, () -> tool.getUserByUsername("zoe")).getMessage());
    verify(zoe, never()).getProfile();
  }

  /**
   * In an answer limited to a space, a user that does not exist and a
   * disabled one get the same text as a profile some member may not view, so
   * that the members reading the answer can't tell whether an account exists;
   * with no scope, a private conversation, both read as no user. Mutants: the
   * missing or disabled user returned as null under a scope; the text given
   * with no scope.
   */
  @Test
  void getUserByUsernameInAnAnswerReadInASpaceGivesAMissingOrDisabledUserTheSameText() throws Exception {
    Long[] scope = { SPACE_ID };
    UserMcpTool tool = scopedTool(scope);
    ConversationState.setCurrent(new ConversationState(internalViewer()));
    Identity disabled = userIdentity("former");
    disabled.setEnable(false);
    when(identityManager.getOrCreateUserIdentity("former")).thenReturn(disabled);
    space.setMembers(new String[] { "alice", "gina" });

    for (String username : List.of("nobody", "former")) {
      assertEquals(UserMcpTool.PERSON_NOT_SHAREABLE_HERE,
                   assertThrows(IllegalAccessException.class, () -> tool.getUserByUsername(username)).getMessage());
    }

    scope[0] = null;
    assertNull(tool.getUserByUsername("nobody"));
    assertNull(tool.getUserByUsername("former"));
  }

  /**
   * In an answer limited to a space, a profile every member may view is
   * given, and a member's own profile with no check; with no scope, a private
   * conversation, the asker's own access decides, whatever the members may
   * view. Mutants: the readers' test applied with no scope, which refuses
   * zoe; a member checked, which refuses gina.
   */
  @Test
  void getUserByUsernameGivesAProfileEveryMemberMayViewAndAnyProfileInAPrivateConversation() throws Exception {
    Long[] scope = { SPACE_ID };
    UserMcpTool tool = scopedTool(scope);
    ConversationState.setCurrent(new ConversationState(internalViewer()));
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(userIdentity("zoe"));
    when(identityManager.getOrCreateUserIdentity("gina")).thenReturn(userIdentity("gina"));
    org.exoplatform.services.security.Identity alice = readerIdentity("alice");
    org.exoplatform.services.security.Identity gina = readerIdentity("gina");
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "zoe", alice)).thenReturn(true);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "zoe", gina)).thenReturn(true);
    space.setMembers(new String[] { "alice", "gina" });

    assertEquals("zoe", tool.getUserByUsername("zoe").getUsername());
    assertEquals("gina", tool.getUserByUsername("gina").getUsername());
    verify(userAcl, never()).hasAccessPermission(eq(UserAclPlugin.OBJECT_TYPE), eq("gina"), any(org.exoplatform.services.security.Identity.class));

    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "zoe", gina)).thenReturn(false);
    scope[0] = null;
    assertEquals("zoe", tool.getUserByUsername("zoe").getUsername());
  }

  /**
   * A guest asker in an answer limited to a space: a user the guest may not
   * view, a user the guest may view but a member may not, and a user who does
   * not exist all get the space's one text, so that no reader of the answer
   * can tell whether the account exists (EXO-95671); with no scope, the guest
   * keeps their own refusal for the first and the last. Mutants: the guest's
   * refusal left as it is under a scope, which gives zoe and nobody the
   * guest's text; the guest's refusal turned into the space's text with no
   * scope, which gives it to them in a private conversation.
   */
  @Test
  void getUserByUsernameInAnAnswerReadInASpaceGivesAGuestAskerTheOneText() throws Exception {
    Long[] scope = { SPACE_ID };
    UserMcpTool tool = scopedTool(scope);
    Identity zoe = userIdentity("zoe");
    Identity userc = userIdentity("userc");
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(zoe);
    when(identityManager.getOrCreateUserIdentity("userc")).thenReturn(userc);
    org.exoplatform.services.security.Identity gina = readerIdentity("gina");
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userc", viewerAclIdentity)).thenReturn(true);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "zoe", gina)).thenReturn(false);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userc", gina)).thenReturn(false);
    space.setMembers(new String[] { VIEWER, "gina" });

    for (String username : new String[] { "zoe", "userc", "nobody" }) {
      assertEquals(UserMcpTool.PERSON_NOT_SHAREABLE_HERE,
                   assertThrows(IllegalAccessException.class, () -> tool.getUserByUsername(username)).getMessage(),
                   username);
    }

    scope[0] = null;
    assertEquals(DENIED.formatted("zoe"),
                 assertThrows(IllegalAccessException.class, () -> tool.getUserByUsername("zoe")).getMessage());
    assertEquals(DENIED.formatted("nobody"),
                 assertThrows(IllegalAccessException.class, () -> tool.getUserByUsername("nobody")).getMessage());
    assertEquals("userc", tool.getUserByUsername("userc").getUsername());
  }

  /**
   * An acting identity that cannot be read refuses get_user_by_username,
   * never reads as a private conversation. Mutant: the exception read as no
   * scope, which returns zoe.
   */
  @Test
  void getUserByUsernameIsRefusedWhenTheIdentityCannotBeRead() {
    ConversationState.setCurrent(new ConversationState(internalViewer()));
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(userIdentity("zoe"));
    try (MockedStatic<McpToolUtils> mcpToolUtils = mockStatic(McpToolUtils.class, CALLS_REAL_METHODS)) {
      mcpToolUtils.when(McpToolUtils::getCurrentActingIdentity).thenThrow(new IllegalStateException("refused identity"));

      assertThrows(IllegalStateException.class, () -> userMcpTool.getUserByUsername("zoe"));
    }
  }

  private UserMcpTool scopedTool(Long[] scope) {
    UserMcpTool tool = new UserMcpTool(identityManager,
                                       mock(ProfilePropertyService.class),
                                       userAcl,
                                       mock(TranslationService.class),
                                       portalConfigService,
                                       relationshipManager,
                                       userStateService) {
      @Override
      protected Long getScopeSpaceId() {
        return scope[0];
      }
    };
    ReflectionTestUtils.setField(tool, "spaceService", spaceService);
    ReflectionTestUtils.setField(tool, "pageTokenService", tokens);
    space.setId(String.valueOf(SPACE_ID));
    when(spaceService.getSpaceById(SPACE_ID)).thenReturn(space);
    return tool;
  }

  private org.exoplatform.services.security.Identity readerIdentity(String username) {
    org.exoplatform.services.security.Identity identity = new org.exoplatform.services.security.Identity(username);
    when(userAcl.getUserIdentity(username)).thenReturn(identity);
    return identity;
  }

  private List<String> usernames(List<UserModel> users) {
    return users.stream().map(UserModel::getUsername).toList();
  }

  private List<String> usernames(UsersPageModel<UserModel> page) {
    return usernames(page.users());
  }

  @SuppressWarnings("unchecked")
  private ListAccess<Identity> listAccess(Identity... identities) throws Exception {
    ListAccess<Identity> listAccess = mock(ListAccess.class);
    when(listAccess.load(anyInt(), anyInt())).thenAnswer(invocation -> {
      int from = Math.min(invocation.getArgument(0, Integer.class), identities.length);
      int to = Math.min(from + invocation.getArgument(1, Integer.class), identities.length);
      return Arrays.copyOfRange(identities, from, to);
    });
    for (Identity identity : identities) {
      when(identityManager.getOrCreateUserIdentity(identity.getRemoteId())).thenReturn(identity);
    }
    return listAccess;
  }

  @SuppressWarnings("unchecked")
  private void mockSearchResults(Identity... identities) {
    ListAccess<Identity> listAccess = mock(ListAccess.class);
    try {
      when(listAccess.load(0, 10)).thenReturn(identities);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
    when(identityManager.getIdentitiesByProfileFilter(eq(OrganizationIdentityProvider.NAME), any(ProfileFilter.class), anyBoolean()))
                                                                                                                               .thenReturn(listAccess);
    for (Identity identity : identities) {
      when(identityManager.getOrCreateUserIdentity(identity.getRemoteId())).thenReturn(identity);
    }
  }

  private org.exoplatform.services.security.Identity internalViewer() {
    return new org.exoplatform.services.security.Identity("internal",
                                                          List.of(new MembershipEntry("/platform/users", "member")));
  }

  private Identity userIdentity(String username) {
    Identity identity = new Identity(OrganizationIdentityProvider.NAME, username);
    identity.setId(String.valueOf(Math.abs(username.hashCode())));
    identity.setEnable(true);
    Profile profile = new Profile(identity);
    identity.setProfile(profile);
    return identity;
  }

  private static String caller() {
    return ConversationState.getCurrent().getIdentity().getUserId();
  }

}
