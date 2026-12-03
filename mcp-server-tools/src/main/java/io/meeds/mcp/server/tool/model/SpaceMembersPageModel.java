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
package io.meeds.mcp.server.tool.model;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A page of the members of a space, with their roles, where the next page starts, and the note the answer
 * carries when users were left out of it: an answer limited to a space is
 * read by every member of that space, so it lists only the users every member
 * may view.
 *
 * @param members    the page
 * @param nextOffset the value to send as offset to read the next page,
 *                     which tells nothing of where it starts, null when
 *                     the list has ended
 * @param hasMore    whether a next page may hold more users
 * @param note       the note to add to the answer, null when no user was left
 *                     out for a member
 */
@JsonInclude(value = Include.NON_NULL)
public record SpaceMembersPageModel(
                                  @JsonProperty("members")
                                  List<SpaceMemberModel> members,
                                  @JsonProperty("next_offset")
                                  String nextOffset,
                                  @JsonProperty("has_more")
                                  boolean hasMore,
                                  @JsonProperty("note")
                                  String note) {

  /**
   * @param members    the page
   * @param nextOffset the value to send as offset to read the next page,
   *                     which tells nothing of where it starts, null when
   *                     the list has ended
   * @param note       the note, or null
   */
  public SpaceMembersPageModel(List<SpaceMemberModel> members, String nextOffset, String note) {
    this(members, nextOffset, nextOffset != null, note);
  }
}
