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

import static io.meeds.mcp.server.tool.util.UserToolUtils.MAX_GUEST_REFUSED_CHECKS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class UserToolUtilsTest {

  /**
   * The offset and the limit count only the viewable users, and a null
   * username is skipped without being counted. Mutants: the test removed,
   * which lists b; the offset counting every user, which gives d for offset 1;
   * a null counted as refused or as viewable.
   */
  @Test
  void viewablePageCountsOnlyTheViewableUsers() {
    List<String> usernames = Arrays.asList("a", null, "b", "c", "d");
    Predicate<String> viewable = username -> !"b".equals(username);

    assertEquals(List.of("a", "c"), UserToolUtils.viewablePage(usernames.iterator(), viewable, 0, 2));
    assertEquals(List.of("c", "d"), UserToolUtils.viewablePage(usernames.iterator(), viewable, 1, 10));
  }

  /**
   * A page whose users are all viewable reaches past the first
   * {@value UserToolUtils#MAX_GUEST_REFUSED_CHECKS} users: the guard counts
   * refused users, never positions. Mutant: the guard on the users read,
   * which returns nothing.
   */
  @Test
  void viewablePageReachesEveryViewableUserPastTheGuard() {
    List<String> usernames = IntStream.range(0, 1100).mapToObj(i -> "user" + i).toList();

    assertEquals(List.of("user1050", "user1051"),
                 UserToolUtils.viewablePage(usernames.iterator(), username -> true, 1050, 2));
  }

  /**
   * The scan ends once {@value UserToolUtils#MAX_GUEST_REFUSED_CHECKS} users
   * were refused, keeping what it found, and tests no user past the one that
   * ends it; it also ends as soon as the page is full. Mutants: the guard
   * removed, which returns the late viewable user; the guard off by one,
   * which returns it once one refused user less comes before it; the
   * page-full condition removed, which tests every user.
   */
  @Test
  void viewablePageStopsAfterItsRefusedChecksOrAFullPage() {
    List<String> usernames = new ArrayList<>();
    usernames.add("first");
    IntStream.range(0, MAX_GUEST_REFUSED_CHECKS).forEach(i -> usernames.add("refused" + i));
    usernames.add("late");
    AtomicInteger tests = new AtomicInteger();
    Predicate<String> viewable = username -> {
      tests.incrementAndGet();
      return !username.startsWith("refused");
    };

    assertEquals(List.of("first"), UserToolUtils.viewablePage(usernames.iterator(), viewable, 0, 10));
    assertEquals(MAX_GUEST_REFUSED_CHECKS + 1, tests.get());

    usernames.remove(MAX_GUEST_REFUSED_CHECKS);
    assertEquals(List.of("first", "late"), UserToolUtils.viewablePage(usernames.iterator(), viewable, 0, 10));

    tests.set(0);
    assertEquals(List.of("first"), UserToolUtils.viewablePage(usernames.iterator(), viewable, 0, 1));
    assertEquals(1, tests.get());
  }

  /**
   * An empty list gives an empty page.
   */
  @Test
  void viewablePageOfNoUsersIsEmpty() {
    assertTrue(UserToolUtils.viewablePage(List.<String> of().iterator(), username -> true, 0, 10).isEmpty());
  }

}
