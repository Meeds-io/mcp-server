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

import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.mcp.server.plugin.McpToolCallPrecheck;
import io.meeds.mcp.server.util.McpToolRights;

/**
 * Refuses the deletion of a space before its user is asked to approve it, when
 * they have no right to delete it (EXO-98516). It changes nothing and replaces
 * no check: {@link SpaceMcpTool#deleteSpace(long)} reads the right again when
 * the call runs.
 */
@Service(SpaceRightsPrecheck.BEAN_NAME)
public class SpaceRightsPrecheck implements McpToolCallPrecheck {

  /** The bean's name, unique across the add-ons' prechecks. */
  public static final String  BEAN_NAME = "spaceRightsPrecheck";

  private static final String TOOL      = "delete_space";

  private final SpaceService  spaceService;

  /**
   * @param spaceService reads the spaces and the user's rights on them
   */
  @Autowired
  public SpaceRightsPrecheck(SpaceService spaceService) {
    this.spaceService = spaceService;
  }

  /**
   * @param toolName the MCP tool name
   * @return true for {@value #TOOL} only
   */
  @Override
  public boolean supports(String toolName) {
    return TOOL.equals(toolName);
  }

  /**
   * @param toolName the MCP tool name
   * @return true for the tool this precheck supports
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
   *           the user may not delete the space, or can't see it
   */
  @Override
  public void check(String toolName, Map<String, Object> arguments, String username) {
    Long spaceId = McpToolRights.id(arguments, "spaceId");
    if (spaceId == null) {
      return;
    }
    Space space = spaceService.getSpaceById(spaceId);
    if (space == null) {
      throw McpToolRights.notFound();
    } else if (!spaceService.canDeleteSpace(space, username)) {
      if (!spaceService.canViewSpace(space, username)) {
        throw McpToolRights.notFound();
      }
      // who else may is the choice of the space's template
      throw McpToolRights.notAllowed("delete the space '%s'".formatted(space.getDisplayName()), McpToolRights.ADMINISTRATOR);
    }
  }

}
