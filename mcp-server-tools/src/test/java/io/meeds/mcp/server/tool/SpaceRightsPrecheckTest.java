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
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.mcp.server.util.McpToolRights;

/**
 * The deletion of a space its user may not delete is refused before they are
 * asked to approve it (EXO-98516).
 */
@ExtendWith(MockitoExtension.class)
class SpaceRightsPrecheckTest {

  private static final String USER = "samuel";

  @Mock
  private SpaceService        spaceService;

  @InjectMocks
  private SpaceRightsPrecheck precheck;

  @Test
  void checksTheDeletionOnly() {
    assertTrue(precheck.supports("delete_space"));
    assertTrue(precheck.checksRights("delete_space"));
    assertFalse(precheck.supports("leave_space"));
  }

  /** Allowed, refused by name, hidden, gone. Mutants: a right inverted; the name told to who can't see it. */
  @Test
  void readsTheRightToDelete() {
    Space space = new Space();
    space.setDisplayName("Sales");
    lenient().when(spaceService.getSpaceById(5L)).thenReturn(space);
    assertEquals(McpToolRights.NOT_FOUND, refusal(6));
    assertEquals(McpToolRights.NOT_FOUND, refusal(5));
    when(spaceService.canViewSpace(space, USER)).thenReturn(true);
    assertTrue(refusal(5).contains("delete the space 'Sales'. An administrator can."));
    when(spaceService.canDeleteSpace(space, USER)).thenReturn(true);
    assertDoesNotThrow(() -> precheck.check("delete_space", Map.of("spaceId", 5), USER));
    assertDoesNotThrow(() -> precheck.check("delete_space", Map.of(), USER));
  }

  private String refusal(int spaceId) {
    return assertThrows(IllegalArgumentException.class,
                        () -> precheck.check("delete_space", Map.of("spaceId", spaceId), USER)).getMessage();
  }

}
