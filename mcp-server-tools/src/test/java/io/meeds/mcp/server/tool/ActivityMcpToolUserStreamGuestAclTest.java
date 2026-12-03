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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.common.RealtimeListAccess;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.ActivityManager;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.SpaceUtils;

import io.meeds.social.user.plugin.UserAclPlugin;

/**
 * Pins the guest rule of {@link ActivityMcpTool#getUserActivityStream} with
 * plain mocks: a guest, a member of {@link SpaceUtils#PLATFORM_EXTERNALS_GROUP},
 * gets the stream of a user only when social's user ACL plugin grants them that
 * user with VIEW, and one answer for a user that does not exist, is disabled or
 * is refused.
 */
class ActivityMcpToolUserStreamGuestAclTest {

  private static final String   DENIED          =
                                       "User '%s' isn't accessible by the current user: neither their details nor their profile page can be viewed.";

  private final ActivityManager activityManager = mock(ActivityManager.class);

  private final IdentityManager identityManager = mock(IdentityManager.class);

  private final UserACL         userAcl         = mock(UserACL.class);

  private final Identity        guest           = new Identity("guest",
                                                               List.of(new MembershipEntry(SpaceUtils.PLATFORM_EXTERNALS_GROUP,
                                                                                           "member")));

  private final ActivityMcpTool activityMcpTool = new ActivityMcpTool();

  private RealtimeListAccess<ExoSocialActivity> stream;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    ReflectionTestUtils.setField(activityMcpTool, "activityManager", activityManager);
    ReflectionTestUtils.setField(activityMcpTool, "identityManager", identityManager);
    ReflectionTestUtils.setField(activityMcpTool, "userAcl", userAcl);
    for (String username : List.of("guest", "internal", "zoe", "userc")) {
      when(identityManager.getOrCreateUserIdentity(username)).thenReturn(userIdentity(username, true));
    }
    when(identityManager.getOrCreateUserIdentity("disabled")).thenReturn(userIdentity("disabled", false));
    stream = mock(RealtimeListAccess.class);
    when(stream.loadIdsAsList(anyInt(), anyInt())).thenReturn(List.of());
    when(activityManager.getActivitiesWithListAccess(any(org.exoplatform.social.core.identity.model.Identity.class),
                                                     any(org.exoplatform.social.core.identity.model.Identity.class))).thenReturn(stream);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "userc", guest)).thenReturn(true);
    when(userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, "disabled", guest)).thenReturn(true);
  }

  @AfterEach
  void tearDown() {
    ConversationState.setCurrent(null);
  }

  /**
   * A guest gets one answer, read before any activity, for a user that does
   * not exist, is disabled or that they may not view. Mutants: the guest test
   * removed, which reads zoe's stream and names nobody as unknown; the enabled
   * test removed, which reads the disabled user's stream.
   */
  @Test
  void getUserActivityStreamAnswersAGuestAboutAnUnknownDisabledOrRefusedUserAlike() {
    ConversationState.setCurrent(new ConversationState(guest));

    for (String username : List.of("zoe", "nobody", "disabled", "@zoe")) {
      assertEquals(DENIED.formatted(username),
                   assertThrows(IllegalAccessException.class,
                                () -> activityMcpTool.getUserActivityStream(username, 0, 10)).getMessage());
    }
    verify(activityManager, never()).getActivitiesWithListAccess(any(org.exoplatform.social.core.identity.model.Identity.class),
                                                                 any(org.exoplatform.social.core.identity.model.Identity.class));
  }

  /**
   * A guest reads the stream of a user they may view.
   */
  @Test
  void getUserActivityStreamGivesAGuestTheStreamOfAUserTheyMayView() throws Exception {
    ConversationState.setCurrent(new ConversationState(guest));

    assertTrue(activityMcpTool.getUserActivityStream("userc", 0, 10).isEmpty());
    verify(stream).loadIdsAsList(0, 10);
  }

  /**
   * An internal caller reads any user's stream, with no check of the guest
   * rule, and is told that an unknown user does not exist. Mutant: the rule
   * applied to every caller, which refuses zoe.
   */
  @Test
  void getUserActivityStreamGivesAnInternalCallerAnyUserAndNamesAnUnknownOne() throws Exception {
    ConversationState.setCurrent(new ConversationState(new Identity("internal",
                                                                    List.of(new MembershipEntry("/platform/users", "member")))));

    assertTrue(activityMcpTool.getUserActivityStream("zoe", 0, 10).isEmpty());
    assertEquals("User 'nobody' doesn't exist. Use search_users to find a valid username.",
                 assertThrows(ObjectNotFoundException.class,
                              () -> activityMcpTool.getUserActivityStream("nobody", 0, 10)).getMessage());
    verify(userAcl, never()).hasAccessPermission(any(), any(), any(Identity.class));
  }

  private org.exoplatform.social.core.identity.model.Identity userIdentity(String username, boolean enabled) {
    org.exoplatform.social.core.identity.model.Identity identity =
                                                                  new org.exoplatform.social.core.identity.model.Identity(OrganizationIdentityProvider.NAME,
                                                                                                                          username);
    identity.setId(String.valueOf(Math.abs(username.hashCode())));
    identity.setEnable(enabled);
    return identity;
  }

}
