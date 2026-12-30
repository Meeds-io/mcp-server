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

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.apache.commons.lang3.StringUtils;

/**
 * Which items of a tool call are accepted, the changes of a note for instance
 * (EXO-98465): some of them, by their numbers, or all. It is told beside the
 * call, never in its arguments, and a missing one never means all.
 *
 * @param all whether all the items are accepted, always said and never guessed
 *          from missing numbers
 * @param numbers the numbers of the accepted items, from 1, in order; empty
 *          when all are accepted
 */
public record AcceptedItems(boolean all, List<Integer> numbers) {

  /** All the items, which only the server says: no answer on a card can. */
  public static final AcceptedItems ALL       = new AcceptedItems(true, List.of());

  private static final String       ALL_VALUE = "all";

  /** Never goes back over the numbers it read, so a very long value can't fill the stack. */
  private static final Pattern      NUMBERS   = Pattern.compile("[1-9]\\d{0,3}(?:,[1-9]\\d{0,3})*+");

  /**
   * @param all whether all the items are accepted
   * @param numbers the numbers of the accepted items, in any order; empty when
   *          all are accepted
   * @throws IllegalArgumentException when the numbers are missing, empty though
   *           not all are accepted, below 1 or given twice
   */
  public AcceptedItems {
    if (numbers == null || all != numbers.isEmpty()) {
      throw new IllegalArgumentException("Accepted items are either all or named by their numbers");
    } else if (numbers.stream().anyMatch(number -> number == null || number < 1)
               || numbers.stream().distinct().count() != numbers.size()) {
      throw new IllegalArgumentException("Accepted items are numbered from 1, each named once");
    }
    numbers = numbers.stream().sorted().toList();
  }

  /**
   * Reads the numbers a user accepted on a card.
   *
   * @param value the numbers, separated by commas
   * @return the accepted items, null when there is none, one is given twice or
   *         the value is anything else
   */
  public static AcceptedItems ofNumbers(String value) {
    if (value == null || !NUMBERS.matcher(value).matches()) {
      return null;
    }
    List<Integer> numbers = Arrays.stream(value.split(",")).map(Integer::valueOf).toList();
    return numbers.stream().distinct().count() == numbers.size() ? new AcceptedItems(false, numbers) : null;
  }

  /**
   * Reads the value the internal client sends beside a call.
   *
   * @param value the numbers, or all, as {@link #toValue()} writes them
   * @return the accepted items, null when the value says none
   */
  public static AcceptedItems ofValue(String value) {
    String trimmed = StringUtils.trimToNull(value);
    return ALL_VALUE.equals(trimmed) ? ALL : ofNumbers(trimmed);
  }

  /**
   * @return the value sent beside a call
   */
  public String toValue() {
    return all ? ALL_VALUE : numbers.stream().map(String::valueOf).collect(Collectors.joining(","));
  }

  /**
   * @param itemCount how many items the call has
   * @return whether the call has all the accepted items
   */
  public boolean isWithin(int itemCount) {
    return all || numbers.getLast() <= itemCount;
  }

  /**
   * @param itemCount how many items the call has
   * @return the numbers of the accepted ones, in order
   */
  public List<Integer> toNumbers(int itemCount) {
    return all ? IntStream.rangeClosed(1, itemCount).boxed().toList() : numbers;
  }

}
