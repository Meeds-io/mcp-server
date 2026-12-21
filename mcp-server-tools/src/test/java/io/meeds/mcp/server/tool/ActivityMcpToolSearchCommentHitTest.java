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
package io.meeds.mcp.server.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.social.core.activity.model.ActivitySearchResult;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.jpa.search.ActivitySearchConnector;
import org.exoplatform.social.core.manager.ActivityManager;
import org.exoplatform.social.core.manager.IdentityManager;

import io.meeds.mcp.server.tool.model.ActivityModel;
import io.meeds.mcp.server.tool.model.ActivitySummaryModel;
import io.meeds.mcp.server.tool.util.ActivityToolUtils;

/**
 * A search hit that is a comment stands for the activity it comments, read as
 * the current user may see it, and never fails the other hits.
 */
class ActivityMcpToolSearchCommentHitTest {

  private final ActivityManager                activityManager         = mock(ActivityManager.class);

  private final IdentityManager                identityManager         = mock(IdentityManager.class);

  private final ActivitySearchConnector        activitySearchConnector = mock(ActivitySearchConnector.class);

  private final ActivityMcpTool                activityMcpTool         = new ActivityMcpTool();

  private final Map<String, ExoSocialActivity> stored                  = new HashMap<>();

  private final Set<String>                    hiddenIds               = new HashSet<>();

  private MockedStatic<ActivityToolUtils>      toolUtils;

  /**
   * Wires the tool with mock managers, a current user and a search connector
   * answering the hits each test sets.
   */
  @BeforeEach
  void setUp() {
    ReflectionTestUtils.setField(activityMcpTool, "activityManager", activityManager);
    ReflectionTestUtils.setField(activityMcpTool, "identityManager", identityManager);
    ReflectionTestUtils.setField(activityMcpTool, "activitySearchConnector", activitySearchConnector);
    ConversationState.setCurrent(new ConversationState(new Identity("john")));
    when(identityManager.getOrCreateUserIdentity(anyString())).thenAnswer(inv -> new org.exoplatform.social.core.identity.model.Identity(inv.<String>getArgument(0)));
    when(activityManager.getActivity(anyString())).thenAnswer(inv -> stored.get(inv.<String>getArgument(0)));
    when(activityManager.isActivityViewable(any(), any())).thenAnswer(inv -> {
      Identity asker = inv.getArgument(1);
      return asker != null && "john".equals(asker.getUserId())
          && !hiddenIds.contains(inv.<ExoSocialActivity>getArgument(0).getId());
    });
    toolUtils = Mockito.mockStatic(ActivityToolUtils.class);
    toolUtils.when(() -> ActivityToolUtils.toActivityModel(any(),
                                                           any(),
                                                           any(),
                                                           any(),
                                                           any(),
                                                           any(),
                                                           any(),
                                                           any(),
                                                           any(),
                                                           any(ExoSocialActivity.class),
                                                           any(),
                                                           any()))
             .thenAnswer(inv -> {
               ExoSocialActivity activity = inv.getArgument(9);
               // Fails as the storage does when a comment id reaches a count
               long id = Long.parseLong(activity.getId());
               ActivityModel model = mock(ActivityModel.class);
               when(model.id()).thenReturn(id);
               return model;
             });
    toolUtils.when(() -> ActivityToolUtils.toActivitySummaryModel(any(ActivityModel.class)))
             .thenAnswer(inv -> {
               ActivitySummaryModel summary = mock(ActivitySummaryModel.class);
               long id = inv.<ActivityModel>getArgument(0).id();
               when(summary.id()).thenReturn(id);
               return summary;
             });
  }

  /**
   * Closes the static mock and clears the current user.
   */
  @AfterEach
  void tearDown() {
    toolUtils.close();
    ConversationState.setCurrent(null);
  }

  /**
   * A comment hit is returned as the activity it comments, between the other
   * hits, in the search order.
   */
  @Test
  void commentHitIsReturnedAsItsActivity() throws Exception { // NOSONAR
    activity("1");
    activity("2");
    comment("156", "2");
    activity("3");
    hits(1, 156, 3);

    assertEquals(List.of(1L, 2L, 3L), search());
  }

  /**
   * A comment hit whose activity is already a hit returns that activity once.
   */
  @Test
  void commentHitOnAnActivityAlreadyFoundIsNotRepeated() throws Exception { // NOSONAR
    activity("2");
    comment("156", "2");
    comment("157", "2");
    activity("3");
    hits(2, 156, 3, 157);

    assertEquals(List.of(2L, 3L), search());
  }

  /**
   * A comment hit whose activity the user may not view is left out; the other
   * hits are kept.
   */
  @Test
  void commentHitOnAnActivityTheUserCannotViewIsLeftOut() throws Exception { // NOSONAR
    activity("1");
    activity("2");
    comment("156", "2");
    hiddenIds.add("2");
    hits(1, 156);

    assertEquals(List.of(1L), search());
  }

  /**
   * An activity hit the user may not view is left out.
   */
  @Test
  void activityHitTheUserCannotViewIsLeftOut() throws Exception { // NOSONAR
    activity("1");
    activity("2");
    hiddenIds.add("2");
    hits(1, 2);

    assertEquals(List.of(1L), search());
  }

  /**
   * A comment hit whose activity is gone, or a hit gone itself, is left out;
   * the other hits are kept.
   */
  @Test
  void hitWhoseActivityIsGoneIsLeftOut() throws Exception { // NOSONAR
    activity("1");
    comment("156", "99");
    hits(156, 1, 404);

    assertEquals(List.of(1L), search());
  }

  /**
   * @return the ids of what the search for a text answers
   */
  private List<Long> search() throws Exception {
    return activityMcpTool.searchActivities("purchase request", null, false, 0, 10)
                          .stream()
                          .map(ActivitySummaryModel::id)
                          .toList();
  }

  /**
   * Stores an activity.
   *
   * @param id its id
   */
  private void activity(String id) {
    ExoSocialActivity activity = mock(ExoSocialActivity.class);
    when(activity.getId()).thenReturn(id);
    stored.put(id, activity);
  }

  /**
   * Stores a comment, read by its number as the storage reads it: its id
   * carries the comment prefix.
   *
   * @param number its number
   * @param parentId the id of the activity it comments
   */
  private void comment(String number, String parentId) {
    ExoSocialActivity comment = mock(ExoSocialActivity.class);
    when(comment.getId()).thenReturn("comment" + number);
    when(comment.isComment()).thenReturn(true);
    when(comment.getParentId()).thenReturn(parentId);
    stored.put(number, comment);
  }

  /**
   * Makes the search connector answer these ids, in this order.
   *
   * @param ids the ids of the hits
   */
  private void hits(long... ids) {
    List<ActivitySearchResult> results = Arrays.stream(ids).mapToObj(id -> {
      ActivitySearchResult result = new ActivitySearchResult();
      result.setId(id);
      return result;
    }).toList();
    when(activitySearchConnector.search(any(), any(), anyLong(), anyLong())).thenReturn(results);
  }

}
