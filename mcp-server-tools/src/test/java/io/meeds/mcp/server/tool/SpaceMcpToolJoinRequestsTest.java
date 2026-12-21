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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.utils.ListAccess;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.mcp.server.tool.model.SpaceJoinRequestsPageModel;
import io.meeds.mcp.server.tool.model.UserModel;
import io.meeds.mcp.server.tool.util.UserToolUtils;
import io.meeds.mcp.server.util.McpToolUtils;

/**
 * Pins {@code list_space_join_requests}: without a space, one call lists the
 * pending requests of every space the current user manages, as social's
 * requests to manage list them; with a space, that space's requests; and in
 * both cases a page whose requesters can't all be shown is filled on and
 * gives the offset the next page starts at (EXO-98003).
 */
class SpaceMcpToolJoinRequestsTest {

  private static final String       USERNAME = "john";

  private static final long         SPACE_ID = 7L;

  /** A requester whose profile can't be shown: toUserModel answers null. */
  private static final String       GHOST    = "ghost";

  private final SpaceService        spaceService = mock(SpaceService.class);

  private ListAccess<Space>         requestsToManage;

  private MockedStatic<UserToolUtils> userToolUtils;

  /**
   * Wires the mocked space service, the current user, the managed spaces'
   * requests and a user mapping that shows every requester but the ghost.
   */
  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
    requestsToManage = mock(ListAccess.class);
    when(spaceService.getPendingSpaceRequestsToManage(USERNAME)).thenReturn(requestsToManage);
    userToolUtils = mockStatic(UserToolUtils.class, CALLS_REAL_METHODS);
    userToolUtils.when(() -> UserToolUtils.toUserModel(any(),
                                                      any(),
                                                      any(),
                                                      any(),
                                                      any(),
                                                      anyString(),
                                                      any(),
                                                      any(),
                                                      anyBoolean()))
                 .thenAnswer(invocation -> {
                   String username = invocation.getArgument(5);
                   if (GHOST.equals(username)) {
                     return null;
                   }
                   UserModel user = new UserModel();
                   user.setUsername(username);
                   return user;
                 });
  }

  /**
   * Clears the current user and the static mock.
   */
  @AfterEach
  void tearDown() {
    userToolUtils.close();
    ConversationState.setCurrent(null);
  }

  /**
   * Without a space, one call answers the requests of every managed space,
   * each with its space, from social's requests to manage, and reads no space
   * one by one. Mutants: the absent space read as a space id (a refusal or a
   * not-found); the space of each request left out or taken from the first
   * one.
   */
  @Test
  void withoutASpaceOneCallListsTheRequestsOfEveryManagedSpace() throws Exception {
    when(requestsToManage.load(0, 10)).thenReturn(new Space[] { request(7L, "Support", "mary"),
        request(7L, "Support", "demo"), request(8L, "Hiring", "mary") });

    SpaceJoinRequestsPageModel page = toolLimitedTo(null).listSpaceJoinRequests(null, null, null);

    assertEquals(List.of("7:Support:mary", "7:Support:demo", "8:Hiring:mary"), describe(page));
    assertNull(page.nextOffset());
    assertFalse(page.hasMore());
    verify(spaceService, never()).getSpaceById(anyLong());
    verify(spaceService, never()).canManageSpace(any(), anyString());
  }

  /**
   * A full page says where the next one starts, and the last page says the
   * list has ended. Mutants: no next offset on a full page; a next offset on
   * the last one.
   */
  @Test
  void withoutASpaceAFullPageGivesTheNextOffset() throws Exception {
    when(requestsToManage.load(0, 2)).thenReturn(new Space[] { request(7L, "Support", "mary"),
        request(7L, "Support", "demo") });
    when(requestsToManage.load(2, 2)).thenReturn(new Space[] { request(8L, "Hiring", "mary") });
    SpaceMcpTool tool = toolLimitedTo(null);

    SpaceJoinRequestsPageModel first = tool.listSpaceJoinRequests(null, 0, 2);
    assertEquals(List.of("7:Support:mary", "7:Support:demo"), describe(first));
    assertEquals(2, first.nextOffset());
    assertTrue(first.hasMore());

    SpaceJoinRequestsPageModel last = tool.listSpaceJoinRequests(null, 2, 2);
    assertEquals(List.of("8:Hiring:mary"), describe(last));
    assertNull(last.nextOffset());
  }

  /**
   * A loaded page whose requester can't be shown is filled on from where the
   * load stopped, and the next page starts right after the last request read,
   * so a short page is never read as the list's end. Mutants: a single load,
   * which answers one request; the next offset set to {@code offset + limit}.
   */
  @Test
  void withoutASpaceAPageIsFilledPastARequesterNotShown() throws Exception {
    when(requestsToManage.load(0, 2)).thenReturn(new Space[] { request(7L, "Support", GHOST),
        request(7L, "Support", "mary") });
    when(requestsToManage.load(2, 2)).thenReturn(new Space[] { request(8L, "Hiring", "demo"),
        request(8L, "Hiring", "root") });

    SpaceJoinRequestsPageModel page = toolLimitedTo(null).listSpaceJoinRequests(null, 0, 2);

    assertEquals(List.of("7:Support:mary", "8:Hiring:demo"), describe(page));
    assertEquals(3, page.nextOffset());
  }

  /**
   * A first load whose requesters are all hidden is not the list's end: the
   * page loads on and answers the requests of the next load. Mutant: the
   * list ended when a full load shows no requester.
   */
  @Test
  void withoutASpaceAFirstLoadOfHiddenRequestersIsNotTheEnd() throws Exception {
    when(requestsToManage.load(0, 2)).thenReturn(new Space[] { request(7L, "Support", GHOST),
        request(7L, "Support", GHOST) });
    when(requestsToManage.load(2, 2)).thenReturn(new Space[] { request(8L, "Hiring", "mary"),
        request(8L, "Hiring", "demo") });

    SpaceJoinRequestsPageModel page = toolLimitedTo(null).listSpaceJoinRequests(null, 0, 2);

    assertEquals(List.of("8:Hiring:mary", "8:Hiring:demo"), describe(page));
    assertEquals(4, page.nextOffset());
  }

  /**
   * A page stops after {@code MAX_JOIN_REQUESTS_LOADS} loads of hidden
   * requesters and still says where the next page starts, so the model reads
   * on rather than taking it as the end. Mutants: no next offset after the
   * last load; a load more than the cap.
   */
  @Test
  void withoutASpaceAPageOfOnlyHiddenRequestersStopsAtTheCapAndGivesTheNextOffset() throws Exception {
    when(requestsToManage.load(anyInt(), anyInt())).thenReturn(new Space[] { request(7L, "Support", GHOST),
        request(7L, "Support", GHOST) });

    SpaceJoinRequestsPageModel page = toolLimitedTo(null).listSpaceJoinRequests(null, 0, 2);

    assertTrue(page.requests().isEmpty());
    assertEquals(2 * SpaceMcpTool.MAX_JOIN_REQUESTS_LOADS, page.nextOffset());
    verify(requestsToManage, times(SpaceMcpTool.MAX_JOIN_REQUESTS_LOADS)).load(anyInt(), anyInt());
  }

  /**
   * A call limited to a space never lists every managed space: the server
   * fills an absent space with the scope's, and the tool refuses a scoped call
   * that still has none. Mutant: the scope check removed, which lists them
   * all.
   */
  @Test
  void aCallLimitedToASpaceWithoutItIsRefused() throws Exception {
    SpaceMcpTool tool = toolLimitedTo(SPACE_ID);

    IllegalStateException refusal = assertThrows(IllegalStateException.class,
                                                 () -> tool.listSpaceJoinRequests(null, 0, 10));

    assertTrue(refusal.getMessage().contains("space_id"));
    verify(spaceService, never()).getPendingSpaceRequestsToManage(anyString());
    verify(requestsToManage, never()).load(anyInt(), anyInt());
  }

  /**
   * When the call's identity can't be read, the scope is unknown, so the
   * listing of every managed space is refused rather than run as a call
   * limited to no space. Mutant: the exception caught and read as no scope.
   */
  @Test
  void withoutASpaceTheListingIsRefusedWhenTheIdentityCannotBeRead() throws Exception {
    SpaceMcpTool tool = toolWithRealScope();
    try (MockedStatic<McpToolUtils> mcpToolUtils = mockStatic(McpToolUtils.class, CALLS_REAL_METHODS)) {
      mcpToolUtils.when(McpToolUtils::getCurrentActingIdentity).thenThrow(new IllegalStateException("refused identity"));

      assertThrows(IllegalStateException.class, () -> tool.listSpaceJoinRequests(null, 0, 10));
    }

    verify(spaceService, never()).getPendingSpaceRequestsToManage(anyString());
  }

  /**
   * With a space, its page is filled past a requester who can't be shown and
   * says where the next page starts. Mutants: the page cut at
   * {@code offset + limit} before mapping, which answers one request; no next
   * offset while a request follows.
   */
  @Test
  void withASpaceThePageIsFilledAndGivesTheNextOffset() throws Exception {
    Space space = request(SPACE_ID, "Support", GHOST);
    space.setPendingUsers(new String[] { GHOST, "mary", "demo", "root" });
    when(spaceService.getSpaceById(SPACE_ID)).thenReturn(space);
    when(spaceService.canManageSpace(space, USERNAME)).thenReturn(true);
    SpaceMcpTool tool = toolLimitedTo(null);

    SpaceJoinRequestsPageModel first = tool.listSpaceJoinRequests(SPACE_ID, 0, 2);
    assertEquals(List.of("7:Support:mary", "7:Support:demo"), describe(first));
    assertEquals(3, first.nextOffset());

    SpaceJoinRequestsPageModel last = tool.listSpaceJoinRequests(SPACE_ID, 3, 2);
    assertEquals(List.of("7:Support:root"), describe(last));
    assertNull(last.nextOffset());
    verify(spaceService, never()).getPendingSpaceRequestsToManage(anyString());
  }

  /**
   * With a space the current user can't manage, the requests stay hidden.
   * Mutant: the manage check removed.
   */
  @Test
  void withASpaceTheCurrentUserCannotManageTheListingIsRefused() {
    Space space = request(SPACE_ID, "Support", "mary");
    when(spaceService.getSpaceById(SPACE_ID)).thenReturn(space);
    when(spaceService.canManageSpace(space, USERNAME)).thenReturn(false);

    assertThrows(IllegalStateException.class, () -> toolLimitedTo(null).listSpaceJoinRequests(SPACE_ID, 0, 10));
  }

  /**
   * A negative offset is refused with a text naming it, never handed to the
   * storage, whose own message would reach the agent. Mutant: the check
   * removed.
   */
  @Test
  void aNegativeOffsetIsRefused() throws Exception {
    IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
                                                    () -> toolLimitedTo(null).listSpaceJoinRequests(null, -1, 10));

    assertTrue(refusal.getMessage().contains("offset"));
    verify(requestsToManage, never()).load(anyInt(), anyInt());
  }

  /**
   * @param scopeSpaceId the space the calls are limited to, null for none
   * @return a tool whose calls are limited to that space
   */
  private SpaceMcpTool toolLimitedTo(Long scopeSpaceId) {
    SpaceMcpTool tool = new SpaceMcpTool() {
      @Override
      protected Long getScopeSpaceId() {
        return scopeSpaceId;
      }
    };
    ReflectionTestUtils.setField(tool, "spaceService", spaceService);
    return tool;
  }

  /**
   * @return a tool that reads its scope from the call's acting identity
   */
  private SpaceMcpTool toolWithRealScope() {
    SpaceMcpTool tool = new SpaceMcpTool();
    ReflectionTestUtils.setField(tool, "spaceService", spaceService);
    return tool;
  }

  /**
   * @param spaceId   the space id
   * @param name      its display name
   * @param requester the user who asks to join it
   * @return the space as social's requests to manage list it: one pending user
   */
  private static Space request(long spaceId, String name, String requester) {
    Space space = new Space();
    space.setId(String.valueOf(spaceId));
    space.setDisplayName(name);
    space.setPendingUsers(new String[] { requester });
    return space;
  }

  /**
   * @param page a page of join requests
   * @return each request as {@code <space id>:<space name>:<username>}
   */
  private static List<String> describe(SpaceJoinRequestsPageModel page) {
    return page.requests()
               .stream()
               .map(r -> r.space().spaceId() + ":" + r.space().name() + ":" + r.user().getUsername())
               .toList();
  }
}
