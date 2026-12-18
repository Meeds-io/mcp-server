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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import org.exoplatform.services.security.ConversationState;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.profileproperty.ProfilePropertyService;
import org.exoplatform.social.core.profileproperty.model.ProfilePropertySetting;

import io.meeds.mcp.server.tool.model.ExperienceModel;
import io.meeds.mcp.server.tool.model.UserModel;
import io.meeds.mcp.server.tool.test.IntegrationTestBase;

/**
 * A profile field its owner hid is left out of what an MCP user tool returns
 * for another user, as on the profile page, unless the viewer is the owner or an
 * administrator. Runs the real profile property and setting services, as a
 * viewer who is neither the owner nor an administrator unless the test says
 * otherwise.
 * <p>
 * The first, last and display name gates are not pinned: those fields cannot be
 * hidden by default ({@code social.profile.unHiddenable.properties}), so an
 * owner has no way to hide them. The experiences have no setting by default: the
 * test creates one, visible and hideable, to pin their gate.
 */
class UserMcpToolProfileVisibilityTest extends IntegrationTestBase {

  private static final String    OWNER           = "mary";

  /** A user who is neither the owner nor an administrator */
  private static final String    VIEWER          = "demo";

  private static final String    ADMIN           = "root";

  private static final String    HIDDEN_CITY     = "Paris";

  private static final String    SHOWN_COMPANY   = "Meeds";

  private static final String    COUNTRY         = "FR";

  private static final String    DEPARTMENT      = "Research";

  private static final String    TEAM            = "Platform";

  private static final String    POSITION        = "Developer";

  private static final String    ABOUT_ME        = "bio of mary";

  @Autowired
  private IdentityManager        identityManager;

  @Autowired
  private ProfilePropertyService profilePropertyService;

  @Autowired
  private UserMcpTool            userMcpTool;

  private final List<Long>       createdSettings = new ArrayList<>();

  private final List<Long>       hiddenSettings  = new ArrayList<>();

  private long                   ownerIdentityId;

  @Override
  protected void setUp() {
    Identity owner = identityManager.getOrCreateUserIdentity(OWNER);
    ownerIdentityId = Long.parseLong(owner.getId());
    Profile profile = owner.getProfile();
    profile.setProperty(Profile.CITY, HIDDEN_CITY);
    profile.setProperty(Profile.COMPANY, SHOWN_COMPANY);
    profile.setProperty(Profile.COUNTRY, COUNTRY);
    profile.setProperty(Profile.DEPARTMENT, DEPARTMENT);
    profile.setProperty(Profile.TEAM, TEAM);
    profile.setProperty(Profile.POSITION, POSITION);
    profile.setProperty(Profile.ABOUT_ME, ABOUT_ME);
    identityManager.updateProfile(profile);
    // the test kernel's default user is an administrator
    actAs(VIEWER);
  }

  @Override
  protected void tearDown() {
    hiddenSettings.forEach(id -> profilePropertyService.showPropertySetting(ownerIdentityId, id));
    createdSettings.forEach(id -> profilePropertyService.deleteProfilePropertySetting(id));
    Profile profile = identityManager.getOrCreateUserIdentity(OWNER).getProfile();
    List.of(Profile.CITY,
            Profile.COMPANY,
            Profile.COUNTRY,
            Profile.DEPARTMENT,
            Profile.TEAM,
            Profile.POSITION,
            Profile.ABOUT_ME)
        .forEach(profile::removeProperty);
    profile.setProperty(Profile.EXPERIENCES, new ArrayList<>());
    identityManager.updateProfile(profile);
  }

  @Test
  void hiddenFieldIsNotReturnedToAnotherUser() throws IllegalAccessException {
    ProfilePropertySetting city = visibleHiddenableSetting(Profile.CITY);
    visibleHiddenableSetting(Profile.COMPANY);
    hide(city);

    UserModel user = userMcpTool.getUserByUsername(OWNER);

    assertNotNull(user);
    assertNull(user.getCity(), "A field its owner hid must not be returned to another user");
    assertEquals(SHOWN_COMPANY, user.getCompany(), "A field its owner did not hide is still returned");
  }

  @Test
  void everyFieldTheOwnerHidIsLeftOut() throws IllegalAccessException {
    List<String> fields = List.of(Profile.CITY,
                                  Profile.COMPANY,
                                  Profile.COUNTRY,
                                  Profile.DEPARTMENT,
                                  Profile.TEAM,
                                  Profile.POSITION);
    fields.forEach(field -> hide(visibleHiddenableSetting(field)));

    UserModel user = userMcpTool.getUserByUsername(OWNER);

    assertNull(user.getCity());
    assertNull(user.getCompany());
    assertNull(user.getCountry());
    assertNull(user.getDepartment());
    assertNull(user.getTeam());
    assertNull(user.getPosition());

    actAs(OWNER);
    UserModel own = userMcpTool.getUserByUsername(OWNER);
    assertEquals(HIDDEN_CITY, own.getCity());
    assertEquals(SHOWN_COMPANY, own.getCompany());
    assertEquals(COUNTRY, own.getCountry());
    assertEquals(DEPARTMENT, own.getDepartment());
    assertEquals(TEAM, own.getTeam());
    assertEquals(POSITION, own.getPosition());
  }

  @Test
  void experiencesAreNotReturnedToAnotherUserWhenTheirOwnerHidThem() throws IllegalAccessException {
    actAs(OWNER);
    userMcpTool.addWorkExperience("Meeds", "Engineer", null, null, null, null, null);
    ProfilePropertySetting experiences = visibleHiddenableSetting(Profile.EXPERIENCES);
    actAs(VIEWER);
    assertFalse(isEmpty(userMcpTool.getUserByUsername(OWNER).getExperiences()),
                "Experiences with a visible setting that nobody hid are returned");

    hide(experiences);

    assertTrue(isEmpty(userMcpTool.getUserByUsername(OWNER).getExperiences()));
    actAs(OWNER);
    assertFalse(isEmpty(userMcpTool.getUserByUsername(OWNER).getExperiences()));
    actAs(ADMIN);
    assertFalse(isEmpty(userMcpTool.getUserByUsername(OWNER).getExperiences()));
  }

  @Test
  void hiddenFieldIsNotReturnedByAUsersList() {
    ProfilePropertySetting city = visibleHiddenableSetting(Profile.CITY);
    visibleHiddenableSetting(Profile.COMPANY);
    hide(city);
    when(profileSearchConnector.search(any(),
                                       any(),
                                       any(),
                                       anyLong(),
                                       anyLong())).thenReturn(List.of(String.valueOf(ownerIdentityId)));

    List<UserModel> users = userMcpTool.searchUsers(OWNER, 0, 10);

    UserModel user = users.stream().filter(u -> OWNER.equals(u.getUsername())).findFirst().orElse(null);
    assertNotNull(user);
    assertNull(user.getCity());
    assertEquals(SHOWN_COMPANY, user.getCompany());
  }

  @Test
  void visibleFieldIsReturnedWhenNothingIsHidden() throws IllegalAccessException {
    visibleHiddenableSetting(Profile.CITY);
    visibleHiddenableSetting(Profile.COMPANY);

    UserModel user = userMcpTool.getUserByUsername(OWNER);

    assertEquals(HIDDEN_CITY, user.getCity());
    assertEquals(SHOWN_COMPANY, user.getCompany());
  }

  @Test
  void hiddenFieldIsReturnedToItsOwner() throws IllegalAccessException {
    ProfilePropertySetting city = visibleHiddenableSetting(Profile.CITY);
    hide(city);
    actAs(OWNER);

    UserModel user = userMcpTool.getUserByUsername(OWNER);

    assertEquals(HIDDEN_CITY, user.getCity());
  }

  @Test
  void hiddenFieldIsReturnedToAnAdministrator() throws IllegalAccessException {
    ProfilePropertySetting city = visibleHiddenableSetting(Profile.CITY);
    hide(city);
    actAs(ADMIN);

    UserModel user = userMcpTool.getUserByUsername(OWNER);

    assertEquals(HIDDEN_CITY, user.getCity());
  }

  @Test
  void aboutMeIsReturnedWhenItHasNoSetting() throws IllegalAccessException {
    assertNull(profilePropertyService.getProfileSettingByName(Profile.ABOUT_ME),
               "About me has no profile property setting in a default deployment");

    UserModel user = userMcpTool.getUserByUsername(OWNER);

    assertEquals(ABOUT_ME, user.getAboutMe());
  }

  @Test
  void aboutMeIsNotReturnedToAnotherUserWhenItsOwnerHidIt() throws IllegalAccessException {
    ProfilePropertySetting aboutMe = visibleHiddenableSetting(Profile.ABOUT_ME);
    hide(aboutMe);

    assertNull(userMcpTool.getUserByUsername(OWNER).getAboutMe());

    actAs(OWNER);
    assertEquals(ABOUT_ME, userMcpTool.getUserByUsername(OWNER).getAboutMe());
    actAs(ADMIN);
    assertEquals(ABOUT_ME, userMcpTool.getUserByUsername(OWNER).getAboutMe());
  }

  @Test
  void aboutMeIsReturnedWhenItsSettingIsVisibleAndNotHidden() throws IllegalAccessException {
    visibleHiddenableSetting(Profile.ABOUT_ME);

    assertEquals(ABOUT_ME, userMcpTool.getUserByUsername(OWNER).getAboutMe());
  }

  private ProfilePropertySetting visibleHiddenableSetting(String name) {
    ProfilePropertySetting setting = profilePropertyService.getProfileSettingByName(name);
    if (setting == null) {
      try {
        setting = new ProfilePropertySetting();
        setting.setPropertyName(name);
        setting.setPropertyType("text");
        setting.setActive(true);
        setting.setVisible(true);
        setting.setEditable(true);
        setting.setHiddenbale(true);
        setting = profilePropertyService.createPropertySetting(setting);
        createdSettings.add(setting.getId());
      } catch (Exception e) {
        throw new IllegalStateException("Unable to create the profile property setting " + name, e);
      }
    }
    assertTrue(setting.isVisible(), "The setting %s must be visible on the platform".formatted(name));
    assertTrue(profilePropertyService.isPropertySettingHiddenable(setting.getId()),
               "The setting %s must be hiddenable".formatted(name));
    return setting;
  }

  private void hide(ProfilePropertySetting setting) {
    profilePropertyService.hidePropertySetting(ownerIdentityId, setting.getId());
    hiddenSettings.add(setting.getId());
  }

  private static boolean isEmpty(List<ExperienceModel> experiences) {
    return experiences == null || experiences.isEmpty();
  }

  private void actAs(String username) {
    ConversationState.setCurrent(new ConversationState(new org.exoplatform.services.security.Identity(username)));
  }

}
