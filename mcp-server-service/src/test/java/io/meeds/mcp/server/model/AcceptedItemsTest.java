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
package io.meeds.mcp.server.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Pins how the accepted items of a call are read and told (EXO-98465).
 */
class AcceptedItemsTest {

  @Test
  void numbersAreReadInOrder() {
    AcceptedItems items = AcceptedItems.ofNumbers("10,2,1");
    assertEquals(List.of(1, 2, 10), items.numbers());
    assertEquals("1,2,10", items.toValue());
    assertEquals(items, AcceptedItems.ofValue(items.toValue()));
    assertEquals(List.of(1, 2, 10), items.toNumbers(12));
    assertTrue(items.isWithin(10));
    assertFalse(items.isWithin(9));
  }

  @Test
  void anythingElseIsNoChoice() {
    for (String value : new String[] { null, "", " ", "0", "1,", ",1", "1,,2", "1, 2", "1,1", "-1", "+1", "1.5", "true", "all", "99999" }) {
      assertNull(AcceptedItems.ofNumbers(value), value);
    }
    assertNull(AcceptedItems.ofValue(null));
    assertNull(AcceptedItems.ofValue("ALL,1"));
  }

  /**
   * A list that got lost is never all of them, however the record is built.
   */
  @Test
  void aLostListIsRefused() {
    List<Integer> withNull = Arrays.asList(1, null);
    List<Integer> none = List.of();
    List<Integer> zero = List.of(0, 1);
    List<Integer> twice = List.of(1, 1);
    List<Integer> one = List.of(1);
    assertThrows(IllegalArgumentException.class, () -> new AcceptedItems(false, null));
    assertThrows(IllegalArgumentException.class, () -> new AcceptedItems(true, null));
    assertThrows(IllegalArgumentException.class, () -> new AcceptedItems(false, none));
    assertThrows(IllegalArgumentException.class, () -> new AcceptedItems(false, withNull));
    assertThrows(IllegalArgumentException.class, () -> new AcceptedItems(false, zero));
    assertThrows(IllegalArgumentException.class, () -> new AcceptedItems(false, twice));
    assertThrows(IllegalArgumentException.class, () -> new AcceptedItems(true, one));
    assertFalse(new AcceptedItems(false, List.of(4, 1)).isWithin(3));
  }

  @Test
  void allIsSaidByTheServerOnly() {
    assertEquals(AcceptedItems.ALL, AcceptedItems.ofValue(AcceptedItems.ALL.toValue()));
    assertEquals(List.of(1, 2, 3), AcceptedItems.ALL.toNumbers(3));
    assertTrue(AcceptedItems.ALL.isWithin(1));
  }

  /**
   * A very long answer is read without filling the stack. Mutant: the numbers
   * matched with a group that can go back.
   */
  @Test
  void aVeryLongAnswerIsRead() {
    assertNull(AcceptedItems.ofNumbers("1" + ",1".repeat(200_000)));
    assertNull(AcceptedItems.ofValue("1" + ",1".repeat(200_000) + ","));
  }

}
