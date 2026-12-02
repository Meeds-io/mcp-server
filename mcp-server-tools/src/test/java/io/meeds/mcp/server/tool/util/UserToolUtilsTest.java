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

import static io.meeds.mcp.server.tool.util.UserToolUtils.MAX_CHECKS_PER_PAGE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import io.meeds.mcp.server.tool.model.ViewablePage;

class UserToolUtilsTest {

  /**
   * A page keeps the items whose user passes the test, passes over an item
   * with no username, and says where the next page starts: the position after
   * the last item read, counting every item. Mutants: the test removed, which
   * lists b; the next position counting kept items only; a null username
   * tested.
   */
  @Test
  void viewablePageKeepsTheViewableUsersAndSaysWhereTheNextPageStarts() {
    List<String> usernames = Arrays.asList("a", null, "b", "c", "d");
    AtomicInteger checks = new AtomicInteger();
    Predicate<String> viewable = counting(username -> !"b".equals(username), checks);

    ViewablePage<String> first = UserToolUtils.viewablePage(usernames.iterator(), 0, Function.identity(), viewable, checks, 2);
    assertEquals(List.of("a", "c"), first.items());
    assertEquals(4, first.nextOffset());

    ViewablePage<String> next = UserToolUtils.viewablePage(usernames.subList(4, 5).iterator(), 4, Function.identity(), viewable, checks, 2);
    assertEquals(List.of("d"), next.items());
    assertNull(next.nextOffset());
    assertEquals(4, checks.get());
  }

  /**
   * A page ends once it ran {@value UserToolUtils#MAX_CHECKS_PER_PAGE} checks,
   * tests no item past them, and says where the next page starts; it also
   * ends as soon as it is full. Mutants: the guard removed, which returns the
   * late user; the guard off by one; the page-full condition removed, which
   * tests every user.
   */
  @Test
  void viewablePageEndsAfterItsChecksOrAFullPage() {
    List<String> usernames = new java.util.ArrayList<>();
    usernames.add("first");
    IntStream.range(0, MAX_CHECKS_PER_PAGE - 1).forEach(i -> usernames.add("refused" + i));
    usernames.add("late");
    AtomicInteger checks = new AtomicInteger();
    Predicate<String> viewable = counting(username -> !username.startsWith("refused"), checks);

    ViewablePage<String> page = UserToolUtils.viewablePage(usernames.iterator(), 0, Function.identity(), viewable, checks, 10);
    assertEquals(List.of("first"), page.items());
    assertEquals(MAX_CHECKS_PER_PAGE, page.nextOffset());
    assertEquals(MAX_CHECKS_PER_PAGE, checks.get());

    checks.set(0);
    ViewablePage<String> full = UserToolUtils.viewablePage(usernames.iterator(), 0, Function.identity(), viewable, checks, 1);
    assertEquals(List.of("first"), full.items());
    assertEquals(1, full.nextOffset());
    assertEquals(1, checks.get());
  }

  /**
   * The item being decided when the checks run out is always decided, so a
   * page moves forward by one item at least. Mutant: the guard tested after
   * reading the item, which returns an empty page at the same position.
   */
  @Test
  void viewablePageDecidesOneItemAtLeast() {
    AtomicInteger checks = new AtomicInteger();
    Predicate<String> costly = username -> {
      checks.addAndGet(MAX_CHECKS_PER_PAGE + 1);
      return true;
    };

    ViewablePage<String> page = UserToolUtils.viewablePage(List.of("a", "b").iterator(), 7, Function.identity(), costly, checks, 10);
    assertEquals(List.of("a"), page.items());
    assertEquals(8, page.nextOffset());
  }

  /**
   * An empty list gives an empty page with no next one.
   */
  @Test
  void viewablePageOfNoUsersIsEmpty() {
    ViewablePage<String> page = UserToolUtils.viewablePage(List.<String> of().iterator(), 0, Function.identity(), u -> true,
                                                           new AtomicInteger(), 10);
    assertTrue(page.items().isEmpty());
    assertNull(page.nextOffset());
  }

  private static Predicate<String> counting(Predicate<String> test, AtomicInteger checks) {
    return username -> {
      checks.incrementAndGet();
      return test.test(username);
    };
  }

}
