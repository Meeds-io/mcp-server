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

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.security.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.profileproperty.ProfilePropertyService;
import org.exoplatform.social.core.profileproperty.model.ProfilePropertySetting;

import io.meeds.mcp.server.plugin.McpToolCallPrecheck;
import io.meeds.mcp.server.util.McpToolRights;

/**
 * Refuses a change of the user's own profile before they are asked to approve
 * it, when an administrator locked the field, or when there is nothing to change
 * (EXO-98516): the removal of a work experience, and a field hidden or shown. It
 * changes nothing and replaces no check: {@link UserMcpTool} reads the same
 * again when the call runs.
 */
@Service(ProfileRightsPrecheck.BEAN_NAME)
public class ProfileRightsPrecheck implements McpToolCallPrecheck {

  /** The bean's name, unique across the add-ons' prechecks. */
  public static final String           BEAN_NAME         = "profileRightsPrecheck";

  private static final String          REMOVE_EXPERIENCE = "remove_work_experience";

  private static final String          SET_VISIBILITY    = "set_profile_field_visibility";

  private static final Set<String>     TOOLS             = Set.of(REMOVE_EXPERIENCE, SET_VISIBILITY);

  /** The refusal of a field nobody can hide, or that doesn't exist. */
  static final String                  MSG_NO_SUCH_FIELD =
                                                         "Not executed, and nothing was asked: no field of that name can be hidden or shown. Call get_profile_field_visibility to read those that can.";

  private final ProfilePropertyService profilePropertyService;

  private final IdentityManager        identityManager;

  private final UserACL                userAcl;

  /**
   * @param profilePropertyService reads the fields of a profile
   * @param identityManager reads the user's profile
   * @param userAcl tells an administrator, whom no lock stops
   */
  @Autowired
  public ProfileRightsPrecheck(ProfilePropertyService profilePropertyService, IdentityManager identityManager, UserACL userAcl) {
    this.profilePropertyService = profilePropertyService;
    this.identityManager = identityManager;
    this.userAcl = userAcl;
  }

  /**
   * @param toolName the MCP tool name
   * @return true for the two changes it checks
   */
  @Override
  public boolean supports(String toolName) {
    return toolName != null && TOOLS.contains(toolName);
  }

  /**
   * @param toolName the MCP tool name
   * @return true for what this precheck supports
   */
  @Override
  public boolean checksRights(String toolName) {
    return supports(toolName);
  }

  /**
   * @param toolName the MCP tool name
   * @param arguments the call arguments, camel-case keys
   * @param username the user the call runs as
   * @throws IllegalArgumentException with a text written for the assistant when
   *           the user may not make the change, or when it is on nothing
   */
  @Override
  public void check(String toolName, Map<String, Object> arguments, String username) {
    boolean experience = REMOVE_EXPERIENCE.equals(toolName);
    String target = Objects.toString(arguments.get(experience ? "experienceId" : "fieldName"), null);
    if (StringUtils.isBlank(target)) {
      // the tool tells what it needs
      return;
    }
    if (experience) {
      checkExperience(target, username);
    } else {
      checkField(target, username);
    }
  }

  /**
   * @param experienceId one of the user's work experiences
   * @param username the user the call runs as
   */
  private void checkExperience(String experienceId, String username) {
    if (isLocked(profilePropertyService.getProfileSettingByName(Profile.EXPERIENCES), username)) {
      throw McpToolRights.notAllowed("change their work experiences", McpToolRights.ADMINISTRATOR);
    }
    Profile profile = identityManager.getProfile(identityManager.getOrCreateUserIdentity(username));
    if (!(profile.getProperty(Profile.EXPERIENCES) instanceof List<?> experiences)
        || experiences.stream()
                      .noneMatch(item -> item instanceof Map<?, ?> experience
                                         && experienceId.equals(String.valueOf(experience.get(Profile.EXPERIENCES_ID))))) {
      throw McpToolRights.notFound();
    }
  }

  /**
   * @param fieldName the field to hide or show
   * @param username the user the call runs as
   */
  private void checkField(String fieldName, String username) {
    ProfilePropertySetting field = profilePropertyService.getProfileSettingByName(fieldName);
    if (field == null
        || !profilePropertyService.isPropertySettingHiddenable(field.getId())
        || profilePropertyService.getUnhiddenableProfileProperties().contains(field.getPropertyName())) {
      throw new IllegalArgumentException(MSG_NO_SUCH_FIELD);
    } else if (isLocked(field, username)) {
      throw McpToolRights.notAllowed("choose who sees this field", McpToolRights.ADMINISTRATOR);
    }
  }

  /**
   * @param field a field, null when the platform keeps no setting of it
   * @param username the user the call runs as
   * @return true when an administrator locked it and the user isn't one
   */
  private boolean isLocked(ProfilePropertySetting field, String username) {
    if (field == null || field.isEditable()) {
      return false;
    }
    Identity user = userAcl.getUserIdentity(username);
    return user == null || !user.isMemberOf(userAcl.getAdminGroups());
  }

}
