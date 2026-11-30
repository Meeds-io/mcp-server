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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.commons.utils.ListAccess;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.portal.config.UserPortalConfigService;
import org.exoplatform.portal.config.model.PortalConfig;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.services.user.UserStateService;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.manager.RelationshipManager;
import org.exoplatform.social.core.profile.ProfileFilter;
import org.exoplatform.social.core.profileproperty.ProfilePropertyService;
import org.exoplatform.social.core.space.SpaceUtils;

import io.meeds.mcp.server.tool.model.OnlineStatusModel;
import io.meeds.mcp.server.tool.model.UserModel;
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

  private static final String                         DENIED                 =
                                                             "User '%s' isn't accessible by the current user: neither their details nor their profile page can be viewed.";

  private final IdentityManager                       identityManager        = mock(IdentityManager.class);

  private final UserACL                               userAcl                = mock(UserACL.class);

  private final UserPortalConfigService               portalConfigService    = mock(UserPortalConfigService.class);

  private final UserStateService                      userStateService       = mock(UserStateService.class);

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
                                                                                  mock(RelationshipManager.class),
                                                                                  userStateService);

  @BeforeEach
  void setUp() {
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

}
