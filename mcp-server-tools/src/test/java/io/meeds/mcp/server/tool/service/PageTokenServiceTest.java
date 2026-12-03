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
package io.meeds.mcp.server.tool.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URL;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import org.exoplatform.commons.api.settings.SettingValue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.util.McpToolUtils;

/**
 * Pins {@link PageTokenService}: the value a page of users answers as
 * next_offset opens only for the caller and the list it was given for, tells
 * nothing of the position it holds, and opens on every node that shares the
 * setting store.
 */
class PageTokenServiceTest {

  private static final String LIST = "list_online_users";

  /**
   * A value opens to the position it was given for, and no value, an empty
   * one or "0" opens to the first page; a list that has ended has no value.
   */
  @Test
  void aValueOpensToItsPositionAndNoneToTheFirstPage() {
    PageTokenService tokens = PageTokens.create();

    assertEquals(1050, tokens.positionOf(tokens.tokenOf(1050, "guest", LIST), "guest", LIST));
    assertEquals(0, tokens.positionOf(null, "guest", LIST));
    assertEquals(0, tokens.positionOf(" ", "guest", LIST));
    assertEquals(0, tokens.positionOf("0", "guest", LIST));
    assertNull(tokens.tokenOf(null, "guest", LIST));
  }

  /**
   * The value tells nothing of the position: it does not hold it as a number,
   * two values for one position differ, and every position gives a value of
   * one length. Mutants: the position sent as is; a fixed IV, which gives one
   * position one value; the position sealed in decimal, whose length grows
   * with its digits.
   */
  @Test
  void aValueTellsNothingOfItsPosition() {
    PageTokenService tokens = PageTokens.create();

    String token = tokens.tokenOf(1050, "guest", LIST);
    assertFalse(token.contains("1050"));
    assertThrows(NumberFormatException.class, () -> Integer.parseInt(token));
    assertNotEquals(token, tokens.tokenOf(1050, "guest", LIST));
    for (int position : new int[] { 0, 9, 99, 1050, Integer.MAX_VALUE }) {
      String value = tokens.tokenOf(position, "guest", LIST);
      assertEquals(token.length(), value.length(), String.valueOf(position));
      assertEquals(position, tokens.positionOf(value, "guest", LIST));
    }
  }

  /**
   * A value given to another caller, given for another list, changed by one
   * character, or a position written by hand is refused with a text that says
   * what to send. Mutants: the caller or the list left out of the associated
   * data, which opens the first two; a plain number read as a position.
   */
  @Test
  void aValueNotGivenToThisCallerForThisListIsRefused() {
    PageTokenService tokens = PageTokens.create();
    String token = tokens.tokenOf(1050, "guest", LIST);
    char last = token.charAt(token.length() - 1);
    String changed = token.substring(0, token.length() - 1) + (last == 'A' ? 'B' : 'A');

    for (String[] call : new String[][] { { token, "other", LIST },
                                          { token, "guest", "list_user_connections:userb" },
                                          { changed, "guest", LIST },
                                          { "1050", "guest", LIST },
                                          { "not a value", "guest", LIST } }) {
      assertEquals(PageTokenService.OFFSET_NOT_GIVEN,
                   assertThrows(IllegalArgumentException.class,
                                () -> tokens.positionOf(call[0], call[1], call[2])).getMessage());
    }
  }

  /**
   * Two nodes that share the setting store share the key: a value one gives
   * opens on the other, even when the other created it at the same time and
   * the one stored last replaced the key it created, which both then seal and
   * open with. A value sealed with the replaced key is refused. Mutant: a key
   * kept in memory, with which the node that created it first keeps sealing
   * values the other refuses.
   */
  @Test
  @SuppressWarnings("rawtypes")
  void aValueOpensOnEveryNodeThatSharesTheSettingStore() {
    Map<String, SettingValue> store = new HashMap<>();
    PageTokenService first = PageTokens.create(store);
    PageTokenService second = PageTokens.create(store);
    String early = first.tokenOf(3, "guest", LIST);

    store.clear();
    assertEquals(5, first.positionOf(second.tokenOf(5, "guest", LIST), "guest", LIST));

    assertEquals(7, second.positionOf(first.tokenOf(7, "guest", LIST), "guest", LIST));
    assertEquals(PageTokenService.OFFSET_NOT_GIVEN,
                 assertThrows(IllegalArgumentException.class, () -> second.positionOf(early, "guest", LIST)).getMessage());
  }

  /**
   * The five tools that answer such a value take it back as offset: their
   * shipped definition types it as a string, with no bound, pattern or enum,
   * which would refuse the value before the tool runs. Mutant: an offset left
   * an integer.
   */
  @Test
  void theToolsThatGiveAValueTakeItBackAsAStringOffset() throws Exception {
    URL url = getClass().getClassLoader().getResource("ai-tool-definitions.json");
    assertNotNull(url);
    Map<String, SimpleToolDefinition> definitions = new HashMap<>();
    McpToolUtils.parseToolDefinitions(url).forEach(definition -> definitions.put(definition.getName(), definition));

    for (String tool : List.of("list_user_connections",
                               "list_online_users",
                               "get_activity_likers",
                               "list_users_of_space_by_role",
                               "get_space_members")) {
      JsonNode offset = new ObjectMapper().readTree(definitions.get(tool).getInputSchema()).path("properties").path("offset");
      assertEquals("string", offset.path("type").asText(), tool);
      for (String bound : List.of("pattern", "enum", "minLength", "maxLength")) {
        assertFalse(offset.has(bound), tool + " " + bound);
      }
    }
  }

}
