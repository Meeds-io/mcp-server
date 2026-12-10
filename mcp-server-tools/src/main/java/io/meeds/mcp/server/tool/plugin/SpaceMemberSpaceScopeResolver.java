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
package io.meeds.mcp.server.tool.plugin;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.mcp.server.plugin.SpaceScopeResolver;
import io.meeds.social.core.identity.service.AccountKindService;

import lombok.extern.slf4j.Slf4j;

/**
 * Tells whether a person, named by username, is in a space: an enabled person
 * who is a member of it. A person is a member of many spaces, so
 * {@link #spaceOf(String)} ties a username to none and the space scope check
 * asks {@link #isInSpace(String, long)}. An account of a kind an add-on
 * declares (a digital worker), a disabled or deleted user, an unknown
 * username and a space that does not exist are in no space. Read as the
 * system, for the space scope decision only (EXO-97175: a digital worker
 * messages only the members of its space).
 */
@Service("spaceMemberSpaceScopeResolver")
@Slf4j
public class SpaceMemberSpaceScopeResolver implements SpaceScopeResolver {

  /** The name the person tools' {@code space_scope.resolver} gives. */
  public static final String NAME = "space_member";

  @Autowired
  private IdentityManager    identityManager;

  @Autowired
  private SpaceService       spaceService;

  @Autowired
  private AccountKindService accountKindService;

  /**
   * @return {@value #NAME}
   */
  @Override
  public String getName() {
    return NAME;
  }

  /**
   * A person belongs to no single space.
   *
   * @param objectId the username
   * @return null, always
   */
  @Override
  public Long spaceOf(String objectId) {
    return null;
  }

  /**
   * @param objectId the username, as the call sends it
   * @param spaceId the id of the call's space
   * @return true when the username names an enabled person, not of a declared
   *         kind, who is a member of the space
   */
  @Override
  public boolean isInSpace(String objectId, long spaceId) {
    if (StringUtils.isBlank(objectId) || spaceId <= 0) {
      return false;
    }
    try {
      Identity person = identityManager.getOrCreateUserIdentity(objectId);
      if (person == null || !OrganizationIdentityProvider.NAME.equals(person.getProviderId()) || person.isDeleted()
          || !person.isEnable() || accountKindService.getDisplayedKind(person) != null) {
        return false;
      }
      Space space = spaceService.getSpaceById(String.valueOf(spaceId));
      return space != null && spaceService.isMember(space, person.getRemoteId());
    } catch (RuntimeException e) {
      log.debug("Whether '{}' is a member of space {} couldn't be told", objectId, spaceId, e);
      return false;
    }
  }
}
