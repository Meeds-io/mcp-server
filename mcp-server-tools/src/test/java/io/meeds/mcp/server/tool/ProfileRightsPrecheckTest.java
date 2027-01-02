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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.profileproperty.ProfilePropertyService;
import org.exoplatform.social.core.profileproperty.model.ProfilePropertySetting;

import io.meeds.mcp.server.util.McpToolRights;

/**
 * A change of the user's profile they may not make is refused before they are
 * asked to approve it (EXO-98516).
 */
class ProfileRightsPrecheckTest {

  private static final String          USER        = "samuel";

  private static final String          ADMINS      = "/platform/administrators";

  private final ProfilePropertyService properties  = mock(ProfilePropertyService.class);

  private final IdentityManager        identities  = mock(IdentityManager.class);

  private final UserACL                userAcl     = mock(UserACL.class);

  private final ProfilePropertySetting phone       = new ProfilePropertySetting();

  private final ProfilePropertySetting experiences = new ProfilePropertySetting();

  private final Profile                profile     = new Profile();

  private final ProfileRightsPrecheck  precheck    = new ProfileRightsPrecheck(properties, identities, userAcl);

  @BeforeEach
  void setUp() {
    org.exoplatform.social.core.identity.model.Identity samuel =
                                                               new org.exoplatform.social.core.identity.model.Identity("organization",
                                                                                                                       USER);
    phone.setId(4L);
    phone.setPropertyName("phone");
    phone.setEditable(true);
    experiences.setId(5L);
    experiences.setPropertyName(Profile.EXPERIENCES);
    experiences.setEditable(true);
    profile.setProperty(Profile.EXPERIENCES, List.of(Map.of(Profile.EXPERIENCES_ID, "a1")));
    when(properties.getProfileSettingByName("phone")).thenReturn(phone);
    when(properties.getProfileSettingByName(Profile.EXPERIENCES)).thenReturn(experiences);
    when(properties.isPropertySettingHiddenable(4L)).thenReturn(true);
    when(properties.getUnhiddenableProfileProperties()).thenReturn(List.of("fullName"));
    when(identities.getOrCreateUserIdentity(USER)).thenReturn(samuel);
    when(identities.getProfile(samuel)).thenReturn(profile);
    when(userAcl.getAdminGroups()).thenReturn(ADMINS);
    when(userAcl.getUserIdentity(USER)).thenReturn(new Identity(USER));
  }

  @Test
  void checksTheTwoChangesOnly() {
    for (String tool : List.of("remove_work_experience", "set_profile_field_visibility")) {
      assertTrue(precheck.supports(tool), tool);
      assertTrue(precheck.checksRights(tool), tool);
    }
    assertFalse(precheck.supports("add_work_experience"));
    assertFalse(precheck.supports(null));
  }

  /** An open field is asked; a missing name or id is left to the tool. */
  @Test
  void anOpenFieldIsAsked() {
    assertDoesNotThrow(() -> setVisibility("phone"));
    assertDoesNotThrow(() -> removeExperience("a1"));
    assertDoesNotThrow(() -> precheck.check("set_profile_field_visibility", new HashMap<>(), USER));
    assertDoesNotThrow(() -> precheck.check("remove_work_experience", new HashMap<>(), USER));
  }

  /** Experiences the platform keeps no setting of are open. */
  @Test
  void experiencesWithNoSettingAreOpen() {
    when(properties.getProfileSettingByName(Profile.EXPERIENCES)).thenReturn(null);
    assertDoesNotThrow(() -> removeExperience("a1"));
  }

  /** A locked field is an administrator's. */
  @Test
  void aLockedFieldIsAnAdministrators() {
    phone.setEditable(false);
    experiences.setEditable(false);
    String visibility = refusal(() -> setVisibility("phone"));
    assertTrue(visibility.contains("choose who sees this field. An administrator can."), visibility);
    String experience = refusal(() -> removeExperience("a1"));
    assertTrue(experience.contains("change their work experiences. An administrator can."), experience);
    when(userAcl.getUserIdentity(USER)).thenReturn(new Identity(USER, List.of(new MembershipEntry(ADMINS, "*"))));
    assertDoesNotThrow(() -> setVisibility("phone"));
    assertDoesNotThrow(() -> removeExperience("a1"));
  }

  /** A field nobody can hide, or unknown, sends back to the list. */
  @Test
  void aFieldNobodyCanHideIsRefused() {
    assertEquals(ProfileRightsPrecheck.MSG_NO_SUCH_FIELD, refusal(() -> setVisibility("none")));
    when(properties.getUnhiddenableProfileProperties()).thenReturn(List.of("phone"));
    assertEquals(ProfileRightsPrecheck.MSG_NO_SUCH_FIELD, refusal(() -> setVisibility("phone")));
    when(properties.getUnhiddenableProfileProperties()).thenReturn(List.of());
    when(properties.isPropertySettingHiddenable(4L)).thenReturn(false);
    assertEquals(ProfileRightsPrecheck.MSG_NO_SUCH_FIELD, refusal(() -> setVisibility("phone")));
  }

  /** An experience that isn't on their profile. */
  @Test
  void anExperienceTheyDontHaveReadsAsNone() {
    assertEquals(McpToolRights.NOT_FOUND, refusal(() -> removeExperience("b2")));
    profile.setProperty(Profile.EXPERIENCES, null);
    assertEquals(McpToolRights.NOT_FOUND, refusal(() -> removeExperience("a1")));
  }

  /**
   * @param field a field's name
   */
  private void setVisibility(String field) {
    precheck.check("set_profile_field_visibility", Map.of("fieldName", field, "hidden", true), USER);
  }

  /**
   * @param id a work experience
   */
  private void removeExperience(String id) {
    precheck.check("remove_work_experience", Map.of("experienceId", id), USER);
  }

  /**
   * @param call a refused call
   * @return what the assistant reads
   */
  private static String refusal(Runnable call) {
    return assertThrows(IllegalArgumentException.class, call::run).getMessage();
  }

}
