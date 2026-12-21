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
 * A page of pending join requests.
 *
 * @param requests   the requests of the page, possibly fewer than the limit
 *                     asked while more follow
 * @param nextOffset the offset the next page starts at, null when the list
 *                     has ended
 * @param hasMore    true when more requests may follow, that is when
 *                     {@code nextOffset} is not null; on the list of every
 *                     managed space, a page that ends exactly at the end of
 *                     the list still says it, and the next page is then
 *                     empty
 */
@JsonInclude(value = Include.NON_NULL)
public record SpaceJoinRequestsPageModel(
                                         List<SpaceJoinRequestModel> requests,
                                         @JsonProperty("next_offset")
                                         Integer nextOffset,
                                         @JsonProperty("has_more")
                                         boolean hasMore) {

  /**
   * @param requests   the requests of the page
   * @param nextOffset the offset the next page starts at, null when the list
   *                     has ended
   */
  public SpaceJoinRequestsPageModel(List<SpaceJoinRequestModel> requests, Integer nextOffset) {
    this(requests, nextOffset, nextOffset != null);
  }
}
