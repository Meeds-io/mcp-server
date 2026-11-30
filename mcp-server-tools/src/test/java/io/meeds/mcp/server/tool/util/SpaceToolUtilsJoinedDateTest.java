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
package io.meeds.mcp.server.tool.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import java.time.Instant;
import java.util.List;
import java.util.TimeZone;

import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.MockedStatic;

import org.exoplatform.commons.utils.ISO8601;
import org.exoplatform.social.core.space.spi.SpaceService;

import tools.jackson.databind.json.JsonMapper;

import io.meeds.mcp.server.tool.constant.SpaceRole;
import io.meeds.mcp.server.tool.model.SpaceModel;
import io.meeds.mcp.server.util.McpToolUtils;

/**
 * The date a user joined a space, never its creation date (EXO-95697).
 */
class SpaceToolUtilsJoinedDateTest {

  private static final long   SPACE_ID = 12L;

  private static final String USER     = "mary";

  private final SpaceService  spaceService = mock(SpaceService.class);

  /**
   * A member gets the membership date social keeps, to the second, and not
   * the creation date the model already carries.
   * Mutants: the creation date copied; the date left out for a member.
   */
  @Test
  void aMemberGetsTheDateTheyJoined() {
    Instant joined = Instant.parse("2026-11-12T09:30:15Z");
    when(spaceService.getSpaceMembershipDate(SPACE_ID, USER)).thenReturn(joined);
    SpaceModel model = space(List.of(SpaceRole.MEMBER));
    model.setCreatedDate("2020-01-01T00:00:00.000Z");

    try (MockedStatic<McpToolUtils> mcpToolUtils = mockStatic(McpToolUtils.class,
                                                              withSettings().defaultAnswer(Answers.CALLS_REAL_METHODS))) {
      mcpToolUtils.when(McpToolUtils::getUserTimeZone).thenReturn(TimeZone.getTimeZone("UTC"));
      SpaceToolUtils.withJoinedDate(spaceService, model, USER);
    }

    assertEquals(joined.getEpochSecond(), ISO8601.parse(model.getJoinedDate()).getTimeInMillis() / 1000);
    assertEquals("2020-01-01T00:00:00.000Z", model.getCreatedDate());
  }

  /**
   * A member whose join date social did not keep is told « unknown », so the
   * agent never falls back on the creation date.
   * Mutant: the unknown case left absent.
   */
  @Test
  void aMemberWithNoKeptDateGetsUnknown() {
    when(spaceService.getSpaceMembershipDate(SPACE_ID, USER)).thenReturn(null);
    SpaceModel model = space(List.of(SpaceRole.MEMBER, SpaceRole.MANAGER));

    SpaceToolUtils.withJoinedDate(spaceService, model, USER);

    assertEquals(SpaceModel.JOINED_DATE_UNKNOWN, model.getJoinedDate());
  }

  /**
   * A user who is not a member gets no joined date, and social is not read.
   * Mutants: the member check dropped or inverted.
   */
  @Test
  void aNonMemberGetsNoJoinedDate() {
    SpaceModel invited = space(List.of(SpaceRole.INVITED));
    SpaceModel none = space(null);

    SpaceToolUtils.withJoinedDate(spaceService, invited, USER);
    SpaceToolUtils.withJoinedDate(spaceService, none, USER);

    assertNull(invited.getJoinedDate());
    assertNull(none.getJoinedDate());
    assertNull(SpaceToolUtils.withJoinedDate(spaceService, null, USER));
    verify(spaceService, never()).getSpaceMembershipDate(anyLong(), nullable(String.class));
  }

  /**
   * The joined date leaves the tool as joined_date, and a model without one
   * writes no such key.
   */
  @Test
  void theJoinedDateIsWrittenAsJoinedDate() {
    SpaceModel model = space(List.of(SpaceRole.MEMBER));
    String before = JsonMapper.builder().build().writeValueAsString(model);
    model.setJoinedDate(SpaceModel.JOINED_DATE_UNKNOWN);

    String json = JsonMapper.builder().build().writeValueAsString(model);

    assertTrue(json.contains("\"joined_date\":\"unknown\""), json);
    assertTrue(!before.contains("joined_date"), before);
  }

  /**
   * @param roles the acting user's roles in the space, or null
   * @return a space model with those roles
   */
  private SpaceModel space(List<SpaceRole> roles) {
    SpaceModel model = new SpaceModel();
    model.setSpaceId(SPACE_ID);
    model.setMyRoles(roles);
    return model;
  }
}
