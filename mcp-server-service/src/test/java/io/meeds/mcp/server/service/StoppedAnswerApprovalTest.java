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
package io.meeds.mcp.server.service;

import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_APPROVED_BY_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.MAX_TURN_ID_LENGTH;
import static io.meeds.mcp.server.util.McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_CONVERSATION_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ID;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_TURN_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_USER_NAME_PARAM;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.cometd.bayeux.server.ServerChannel;
import org.cometd.bayeux.server.ServerMessage;
import org.cometd.bayeux.server.ServerSession;
import org.mortbay.cometd.continuation.EXoContinuationBayeux;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2TokenIntrospectionClaimNames;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.ws.frameworks.cometd.ContinuationService;

import io.meeds.mcp.server.constant.McpToolGrantScope;
import io.meeds.mcp.server.constant.UserToolRequestType;
import io.meeds.mcp.server.model.McpToolGrant;
import io.meeds.mcp.server.model.McpToolGrantChoice;
import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.model.UserToolApprovalRequest;
import io.meeds.mcp.server.model.UserToolStoppedException;
import io.meeds.mcp.server.plugin.McpToolCallPrecheck;
import io.meeds.mcp.server.plugin.McpToolPlugin;
import io.meeds.mcp.server.plugin.SpaceScopeResolver;

/**
 * Follows an approval-gated call through the real approval service and the real
 * tool callback once the answer that made it was stopped (EXO-98324).
 */
@ExtendWith(MockitoExtension.class)
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class StoppedAnswerApprovalTest {

  private static final String                USERNAME        = "john";

  private static final String                OTHER_USERNAME  = "mary";

  private static final String                WS_CLIENT_ID    = "ws-client-id";

  private static final String                CONVERSATION_ID = "conv-1";

  private static final String                TURN_ID         = "turn-1";

  private static final String                TOOL_METHOD     = "createThing";

  @Mock
  private ApplicationContext                 applicationContext;

  @Mock
  private McpServerToolService               mcpServerToolService;

  @Mock
  private McpToolGrantService                grantService;

  @Mock
  private UserACL                            userAcl;

  @Mock
  private ContinuationService                continuationService;

  @Mock
  private EXoContinuationBayeux              continuationBayeux;

  @Mock
  private ListenerService                    listenerService;

  @Mock
  private ObjectProvider<SpaceScopeResolver>  spaceScopeResolvers;

  @Mock
  private ObjectProvider<McpToolCallPrecheck> prechecks;

  private final ThingToolPlugin              plugin          = new ThingToolPlugin();

  private final ExecutorService              serverThreads   = Executors.newCachedThreadPool();

  private McpToolApprovalService             approvalService;

  private ToolCallback                       toolCallback;

  @BeforeEach
  void setUp() {
    approvalService = new McpToolApprovalService();
    ReflectionTestUtils.setField(approvalService, "continuationService", continuationService);
    ReflectionTestUtils.setField(approvalService, "continuationBayeux", continuationBayeux);
    ReflectionTestUtils.setField(approvalService, "listenerService", listenerService);
    ReflectionTestUtils.setField(approvalService, "grantService", grantService);
    ReflectionTestUtils.setField(approvalService, "timeout", 300000L);
    ReflectionTestUtils.setField(approvalService, "timeoutCheckInterval", 5000L);
    approvalService.init();

    lenient().when(continuationBayeux.isSubscribed(any(), eq(WS_CLIENT_ID))).thenReturn(true);
    lenient().when(spaceScopeResolvers.orderedStream()).thenAnswer(invocation -> Stream.empty());
    lenient().when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.empty());
    lenient().when(userAcl.getUserIdentity(any())).thenAnswer(invocation -> new Identity(invocation.<String> getArgument(0)));
    lenient().when(mcpServerToolService.isAllowedTool(eq(TOOL_METHOD), any())).thenReturn(true);
    lenient().when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(true);
    lenient().when(mcpServerToolService.getToolDefinitionByMethodName(TOOL_METHOD))
             .thenReturn(new SimpleToolDefinition(TOOL_METHOD,
                                                  "Create",
                                                  "Creates a thing",
                                                  "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}}}",
                                                  true,
                                                  false,
                                                  null));
    toolCallback = new McpToolCallbackProviderService(applicationContext,
                                                      mcpServerToolService,
                                                      approvalService,
                                                      userAcl,
                                                      List.of(plugin),
                                                      grantService,
                                                      new McpToolSpaceScopeService(spaceScopeResolvers),
                                                      new McpToolPrecheckService(prechecks)).getToolCallbacks()[0];
  }

  @AfterEach
  void tearDown() {
    approvalService.shutdown();
    serverThreads.shutdownNow();
  }

  /**
   * The user stops the answer while its card waits, then a late « Confirm »
   * comes: the call ends at the stop and its tool never runs. Two checks hold
   * it, the card's and the one before the tool starts. Mutant: neither made.
   *
   * @throws Exception when the call doesn't end
   */
  @Test
  void aLateConfirmDoesNotRunTheToolOnceItsAnswerIsStopped() throws Exception {
    CompletableFuture<String> call = callTool(USERNAME, CONVERSATION_ID, TURN_ID);
    String cardId = awaitCards(1, call).iterator().next();

    assertEquals(1, approvalService.stopCards(USERNAME, CONVERSATION_ID, TURN_ID));
    answerIfWaiting(() -> approvalService.receiveAnswer(cardId, WS_CLIENT_ID, true));

    assertStopped(call);
    assertEquals(0, plugin.runs.get());
    assertTrue(published(UserToolRequestType.APPROVAL_STOPPED, "true"));
  }

  /**
   * An answer that reaches a stopped card before its call has ended changes
   * nothing: neither « Confirm », nor « Always allow », nor « Keep for later ».
   * The card's lock is held here, so that the call can't end first. Mutant: the
   * stopped card not read when an answer comes.
   *
   * @throws Exception when the call doesn't end
   */
  @Test
  void noAnswerCountsOnAStoppedCard() throws Exception {
    CompletableFuture<String> call = callTool(USERNAME, CONVERSATION_ID, TURN_ID);
    String cardId = awaitCards(1, call).iterator().next();
    UserToolApprovalRequest card = requests().get(cardId);
    card.setGrantable(true);

    synchronized (card) {
      approvalService.stopCards(USERNAME, CONVERSATION_ID, TURN_ID);
      approvalService.receiveAnswer(cardId, WS_CLIENT_ID, true, true, new McpToolGrantChoice(McpToolGrantScope.TOOL, 1, false));
      approvalService.receiveKeepAnswer(cardId, WS_CLIENT_ID);
      approvalService.receiveAnswer(cardId, WS_CLIENT_ID, true);
    }

    assertStopped(call);
    assertEquals(0, plugin.runs.get());
    verify(grantService, never()).createGrant(any(), any(), any());
    assertFalse(published(UserToolRequestType.APPROVAL_KEPT, null));
  }

  /**
   * A call that arrives after the stop shows no card and doesn't run. Mutant:
   * the stop not remembered.
   *
   * @throws Exception when the call doesn't end
   */
  @Test
  void aCallComingAfterTheStopShowsNoCard() throws Exception {
    assertEquals(0, approvalService.stopCards(USERNAME, CONVERSATION_ID, TURN_ID));

    assertStopped(callTool(USERNAME, CONVERSATION_ID, TURN_ID));

    assertEquals(0, plugin.runs.get());
    assertFalse(published(UserToolRequestType.APPROVAL_REQUEST, null));
    assertTrue(mockingDetails(continuationService).getInvocations()
                                                  .stream()
                                                  .map(invocation -> String.valueOf(invocation.getArguments()[2]))
                                                  .anyMatch(sent -> sent.contains("\"APPROVAL_STOPPED\"")
                                                                    && sent.contains("\"" + TURN_ID + "\"")));
  }

  /**
   * The answer is stopped after its user confirmed, before the tool starts: the
   * tool doesn't run and no start is traced. Mutant: no check before the start.
   *
   * @throws Exception when the call doesn't end
   */
  @Test
  void aConfirmedCallStoppedBeforeItsToolStartsDoesNotRun() throws Exception {
    AtomicInteger checks = new AtomicInteger();
    when(mcpServerToolService.isAllowedTool(eq(TOOL_METHOD), any())).thenAnswer(invocation -> {
      if (checks.incrementAndGet() == 2) { // the check made once approved
        approvalService.stopCards(USERNAME, CONVERSATION_ID, TURN_ID);
      }
      return true;
    });
    CompletableFuture<String> call = callTool(USERNAME, CONVERSATION_ID, TURN_ID);
    approvalService.receiveAnswer(awaitCards(1, call).iterator().next(), WS_CLIENT_ID, true);

    assertStopped(call);
    assertEquals(2, checks.get());
    assertEquals(0, plugin.runs.get());
    assertFalse(published(UserToolRequestType.TOOL_EXECUTION_START, null));
  }

  /**
   * A call confirmed then stopped before its tool starts names nobody as its
   * approver, or Actions taken would list an action that wasn't done
   * (EXO-98145); the same call left alone names the user who confirmed it.
   * Mutant: the approver set as soon as the card is answered.
   *
   * @throws Exception when a call doesn't end
   */
  @Test
  void aConfirmedCallThenStoppedNamesNoApprover() throws Exception {
    AtomicInteger checks = new AtomicInteger();
    when(mcpServerToolService.isAllowedTool(eq(TOOL_METHOD), any())).thenAnswer(invocation -> {
      if (checks.incrementAndGet() == 2) { // the check made once approved
        approvalService.stopCards(USERNAME, CONVERSATION_ID, TURN_ID);
      }
      return true;
    });
    CompletableFuture<String> stopped = callTool(USERNAME, CONVERSATION_ID, TURN_ID);
    approvalService.receiveAnswer(awaitCards(1, stopped).iterator().next(), WS_CLIENT_ID, true);
    assertStopped(stopped);
    assertFalse(approverNamed());

    CompletableFuture<String> other = callTool(USERNAME, CONVERSATION_ID, "turn-2");
    approvalService.receiveAnswer(awaitCards(1, other).iterator().next(), WS_CLIENT_ID, true);
    assertTrue(other.get(20, TimeUnit.SECONDS).contains("Created Bob"));
    assertTrue(approverNamed());
  }

  /**
   * A card marked to be kept because its user is away ends as stopped, not as
   * kept. Mutant: the keep read before the stop.
   *
   * @throws Exception when the call doesn't end
   */
  @Test
  void theCardOfAnAwayUserIsNotKeptOnceItsAnswerIsStopped() throws Exception {
    CompletableFuture<String> call = callTool(USERNAME, CONVERSATION_ID, TURN_ID);
    assertTrue(approvalService.keepOnTimeout(awaitCards(1, call).iterator().next(), USERNAME));

    approvalService.stopCards(USERNAME, CONVERSATION_ID, TURN_ID);

    assertStopped(call);
    assertFalse(published(UserToolRequestType.APPROVAL_KEPT, null));
  }

  /**
   * A stop ends the cards of its own answer only: another user's card of the
   * same conversation and turn ids, another answer's card of the same
   * conversation and a card with no turn still wait, and run once confirmed.
   * Mutants: the user, or the turn, left out of what is compared.
   *
   * @throws Exception when a call doesn't end
   */
  @Test
  void aStopLeavesEveryOtherAnswerWaiting() throws Exception {
    List<CompletableFuture<String>> others = List.of(callTool(OTHER_USERNAME, CONVERSATION_ID, TURN_ID),
                                                     callTool(USERNAME, CONVERSATION_ID, "turn-2"),
                                                     callTool(USERNAME, CONVERSATION_ID, null));
    Set<String> otherCards = Set.copyOf(awaitCards(3, others.toArray(CompletableFuture[]::new)));

    assertEquals(0, approvalService.stopCards(USERNAME, CONVERSATION_ID, TURN_ID));
    assertEquals(otherCards, requests().keySet());
    for (String cardId : otherCards) {
      approvalService.receiveAnswer(cardId, WS_CLIENT_ID, true);
    }

    for (CompletableFuture<String> other : others) {
      assertTrue(other.get(20, TimeUnit.SECONDS).contains("Created Bob"));
    }
    assertEquals(3, plugin.runs.get());
  }

  /**
   * An asked agent's run has no turn but a conversation of its own: its stop
   * ends the card of that conversation, and no other conversation's.
   *
   * @throws Exception when a call doesn't end
   */
  @Test
  void aStopWithoutATurnEndsItsOwnConversationOnly() throws Exception {
    CompletableFuture<String> other = callTool(USERNAME, "conv-2", null);
    String otherCard = awaitCards(1, other).iterator().next();
    CompletableFuture<String> asked = callTool(USERNAME, CONVERSATION_ID, null);
    awaitCards(2, other, asked);

    assertEquals(1, approvalService.stopCards(USERNAME, CONVERSATION_ID, null));

    assertStopped(asked);
    approvalService.receiveAnswer(otherCard, WS_CLIENT_ID, true);
    assertTrue(other.get(20, TimeUnit.SECONDS).contains("Created Bob"));
  }

  /**
   * One user's stops are bounded, the oldest forgotten first, and never make
   * another user's forgotten; a stop that names no answer does nothing.
   */
  @Test
  void theStopsRememberedAreBoundedPerUser() {
    approvalService.stopCards(OTHER_USERNAME, CONVERSATION_ID, "turn-0");
    for (int i = 0; i <= McpToolApprovalService.MAX_STOPPED_ANSWERS_PER_USER; i++) {
      approvalService.stopCards(USERNAME, CONVERSATION_ID, "turn-" + i);
    }

    assertDoesNotThrow(() -> approvalService.checkNotStopped(USERNAME, CONVERSATION_ID, "turn-0"));
    assertThrows(UserToolStoppedException.class, () -> approvalService.checkNotStopped(USERNAME, CONVERSATION_ID, "turn-1"));
    assertThrows(UserToolStoppedException.class, () -> approvalService.checkNotStopped(OTHER_USERNAME, CONVERSATION_ID, "turn-0"));
    assertEquals(0, approvalService.stopCards(null, CONVERSATION_ID, TURN_ID));
    assertEquals(0, approvalService.stopCards(USERNAME, null, null));
  }

  /**
   * An answer to a card that doesn't wait any more is told so to the page that
   * sent it, and to nobody else. Mutant: the unknown card not looked for.
   */
  @Test
  void onlyThePageThatAnsweredIsToldTheCardDoesNotWait() {
    ServerSession page = mock(ServerSession.class);
    ServerChannel channel = mock(ServerChannel.class);
    ServerMessage.Mutable message = mock(ServerMessage.Mutable.class);
    when(channel.getId()).thenReturn(McpToolApprovalService.COMETD_CHANNEL);
    when(message.getData()).thenReturn("answer:gone:true");

    assertTrue(approvalService.new WebSocketServerListener().onMessage(page, channel, message));

    ArgumentCaptor<Object> told = ArgumentCaptor.forClass(Object.class);
    verify(page).deliver(isNull(), eq(McpToolApprovalService.COMETD_CHANNEL), told.capture(), any());
    assertTrue(told.getValue().toString().contains("\"APPROVAL_NOT_WAITING\""));
    assertTrue(told.getValue().toString().contains("\"gone\""));
    verifyNoInteractions(continuationService, listenerService);
  }

  /**
   * A stop that lands between a call's first check and its card: the card's own
   * check refuses it. Mutant: that check removed from {@code requestApproval}.
   */
  @Test
  void aStopBeforeTheCardIsSentIsSeenByTheCard() {
    approvalService.stopCards(USERNAME, CONVERSATION_ID, TURN_ID);

    assertThrows(UserToolStoppedException.class,
                 () -> approvalService.requestApproval("card", CONVERSATION_ID, TURN_ID, TOOL_METHOD, "{}", USERNAME, null, false, null));

    assertTrue(requests().isEmpty());
    assertFalse(published(UserToolRequestType.APPROVAL_REQUEST, null));
  }

  /**
   * A stopped card is not sent again to a page opened before its call ended.
   * Mutant: the stop not read when the waiting cards are sent again.
   *
   * @throws Exception when the call doesn't end
   */
  @Test
  void aStoppedCardIsNotSentAgain() throws Exception {
    CompletableFuture<String> call = callTool(USERNAME, CONVERSATION_ID, TURN_ID);
    UserToolApprovalRequest card = requests().get(awaitCards(1, call).iterator().next());

    synchronized (card) { // the call can't end first
      assertEquals(1, approvalService.resendWaitingCards(USERNAME, CONVERSATION_ID));
      approvalService.stopCards(USERNAME, CONVERSATION_ID, TURN_ID);
      assertEquals(0, approvalService.resendWaitingCards(USERNAME, CONVERSATION_ID));
    }

    assertStopped(call);
  }

  /**
   * The answer is stopped while « Always allow » creates its permission: the
   * user gave it before the stop, so it stays, but the tool doesn't run.
   *
   * @throws Exception when the call doesn't end
   */
  @Test
  void aStopDuringAlwaysAllowKeepsThePermissionAndDoesNotRunTheTool() throws Exception {
    McpToolGrantChoice choice = new McpToolGrantChoice(McpToolGrantScope.TOOL, 1, false);
    when(grantService.createGrant(any(), eq(choice), any())).thenAnswer(invocation -> {
      assertEquals(0, approvalService.stopCards(USERNAME, CONVERSATION_ID, TURN_ID));
      return McpToolGrant.builder().id(5L).build();
    });
    CompletableFuture<String> call = callTool(USERNAME, CONVERSATION_ID, TURN_ID);
    String cardId = awaitCards(1, call).iterator().next();
    requests().get(cardId).setGrantable(true);

    approvalService.receiveAnswer(cardId, WS_CLIENT_ID, true, true, choice);

    assertStopped(call);
    verify(grantService).createGrant(any(), eq(choice), any());
    assertEquals(0, plugin.runs.get());
    assertTrue(published(UserToolRequestType.APPROVAL_STOPPED, "true"));
  }

  /**
   * A call already covered by a standing approval that arrives after the stop
   * doesn't run, and the approval is neither looked up nor counted as used.
   * Mutant: the stop read after the standing approval.
   *
   * @throws Exception when the call doesn't end
   */
  @Test
  void aStoppedCallNeverUsesAStandingApproval() throws Exception {
    lenient().when(grantService.findApplicableGrant(any(), any())).thenReturn(McpToolGrant.builder().id(5L).build());
    approvalService.stopCards(USERNAME, CONVERSATION_ID, TURN_ID);

    assertStopped(callTool(USERNAME, CONVERSATION_ID, TURN_ID));

    assertEquals(0, plugin.runs.get());
    verify(grantService, never()).recordUse(any(), any());
    assertFalse(published(UserToolRequestType.TOOL_EXECUTION_GRANTED, null));
  }

  /**
   * A turn id too long to be one stops nothing: it is never taken for « no turn
   * », which would stop the conversation's calls. Mutant: it read as no turn.
   */
  @Test
  void aStopWithAnInvalidTurnStopsNothing() {
    assertEquals(0, approvalService.stopCards(USERNAME, CONVERSATION_ID, "t".repeat(MAX_TURN_ID_LENGTH + 1)));

    assertDoesNotThrow(() -> approvalService.checkNotStopped(USERNAME, CONVERSATION_ID, null));
  }

  /**
   * An expired stop is freed though its user never stops anything again, and one
   * still useful stays. Mutant: the expired stops not freed.
   */
  @Test
  void expiredStopsAreFreedWithoutTheirUser() {
    approvalService.stopCards(USERNAME, CONVERSATION_ID, TURN_ID);
    approvalService.forgetExpiredStops();
    assertEquals(1, stops().size());

    ReflectionTestUtils.setField(approvalService, "timeout", -1L);
    approvalService.forgetExpiredStops();
    assertTrue(stops().isEmpty());
  }

  /**
   * The check that wakes the waiting cards frees the expired stops too. Mutant:
   * the expired stops freed by no periodic check.
   *
   * @throws InterruptedException when the wait is interrupted
   */
  @Test
  void thePeriodicCheckFreesExpiredStops() throws InterruptedException {
    ReflectionTestUtils.setField(approvalService, "timeout", 50L);
    ReflectionTestUtils.setField(approvalService, "timeoutCheckInterval", 20L);
    approvalService.stopCards(USERNAME, CONVERSATION_ID, TURN_ID);
    approvalService.init();

    long deadline = System.currentTimeMillis() + 10_000;
    while (!stops().isEmpty() && System.currentTimeMillis() < deadline) {
      Thread.sleep(20);
    }
    assertTrue(stops().isEmpty());
  }

  /**
   * An answer relayed by another server node is not replied to: its session is
   * no page. Mutant: the relay not looked for.
   */
  @Test
  void aRelayedAnswerIsNotRepliedTo() {
    ServerSession node = mock(ServerSession.class);
    ServerChannel channel = mock(ServerChannel.class);
    ServerMessage.Mutable message = mock(ServerMessage.Mutable.class);
    when(channel.getId()).thenReturn(McpToolApprovalService.COMETD_CHANNEL);
    when(message.getData()).thenReturn("answer:gone:true");
    when(continuationBayeux.isRelayed(node)).thenReturn(true);

    approvalService.new WebSocketServerListener().onMessage(node, channel, message);

    verify(node, never()).deliver(any(), any(), any(), any());
  }

  /**
   * Calls the tool on a thread of its own, as the server does for each call.
   *
   * @param username       the user the call is for
   * @param conversationId the conversation of the call
   * @param turnId         the chat turn of the call, null for none
   * @return the call's end
   */
  private CompletableFuture<String> callTool(String username, String conversationId, String turnId) {
    CompletableFuture<String> call = new CompletableFuture<>();
    serverThreads.execute(() -> {
      try {
        call.complete(callAsTheInternalClient(username, conversationId, turnId));
      } catch (Throwable e) { // NOSONAR an error too must end the wait
        call.completeExceptionally(e);
      }
    });
    return call;
  }

  /**
   * Answers a card that may have ended already, which the service refuses.
   *
   * @param answer the answer
   * @throws Exception when the answer is refused for another reason
   */
  private static void answerIfWaiting(Executable answer) throws Exception {
    try {
      answer.execute();
    } catch (IllegalStateException e) {
      assertTrue(e.getMessage().contains("doesn't exists"), e.getMessage());
    } catch (Throwable e) { // NOSONAR what an Executable declares
      throw new IllegalStateException("Unexpected refusal", e);
    }
  }

  /**
   * @param call the call expected to end as stopped
   */
  private static void assertStopped(CompletableFuture<String> call) {
    ExecutionException end = assertThrows(ExecutionException.class, () -> call.get(90, TimeUnit.SECONDS));
    assertInstanceOf(UserToolStoppedException.class, end.getCause());
  }

  /**
   * @param type      the step looked for
   * @param completed the step's completed flag, null for any
   * @return whether that step was published to the user's pages
   */
  private boolean published(UserToolRequestType type, String completed) {
    return mockingDetails(continuationService).getInvocations()
                                              .stream()
                                              .filter(invocation -> "sendMessage".equals(invocation.getMethod().getName()))
                                              .map(invocation -> String.valueOf(invocation.getArguments()[2]))
                                              .anyMatch(sent -> sent.contains("\"" + type.name() + "\"")
                                                                && (completed == null
                                                                    || sent.contains("\"completed\":\"" + completed + "\"")));
  }

  /**
   * @return whether an event of a call named the user as its approver
   */
  private boolean approverNamed() {
    return mockingDetails(listenerService).getInvocations()
                                          .stream()
                                          .flatMap(invocation -> Stream.of(invocation.getArguments()))
                                          .anyMatch(argument -> argument instanceof Map<?, ?> parameters
                                                                && USERNAME.equals(parameters.get(AI_AGENT_TOOL_APPROVED_BY_PARAM)));
  }

  /**
   * Calls the tool as EVA's internal client does, on the current thread.
   *
   * @param username       the user the call is for
   * @param conversationId the conversation of the call
   * @param turnId         the chat turn of the call, null for none
   * @return the tool's output
   */
  private String callAsTheInternalClient(String username, String conversationId, String turnId) {
    List<GrantedAuthority> authorities = List.of(new SimpleGrantedAuthority("SCOPE_mcp.tools.writeWithApproval"));
    DefaultOAuth2AuthenticatedPrincipal principal =
                                                  new DefaultOAuth2AuthenticatedPrincipal(MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                                                                                          Map.of(OAuth2TokenIntrospectionClaimNames.SUB,
                                                                                                 MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                                                                                                 OAuth2TokenIntrospectionClaimNames.CLIENT_ID,
                                                                                                 MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID),
                                                                                          authorities);
    OAuth2AccessToken accessToken = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER,
                                                          "internal-token",
                                                          Instant.now(),
                                                          Instant.now().plusSeconds(60));
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(TOOL_CONTEXT_ID_PARAM, TOOL_CONTEXT_ID);
    request.addHeader(TOOL_CONTEXT_USER_NAME_PARAM, username);
    request.addHeader(TOOL_CONTEXT_CONVERSATION_ID_PARAM, conversationId);
    if (turnId != null) {
      request.addHeader(TOOL_CONTEXT_TURN_ID_PARAM, turnId);
    }
    SecurityContextHolder.getContext().setAuthentication(new BearerTokenAuthentication(principal, accessToken, authorities));
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    ConversationState.setCurrent(new ConversationState(new Identity(username)));
    try {
      return toolCallback.call("{\"name\":\"Bob\"}");
    } finally {
      RequestContextHolder.resetRequestAttributes();
      SecurityContextHolder.clearContext();
      ConversationState.setCurrent(null);
    }
  }

  /**
   * Waits for the cards. The wait is long because the first call of a JVM boots
   * the kernel container, through the call's {@code @ContainerTransactional}.
   *
   * @param count how many cards are expected
   * @param calls the calls that raise them, whose failure is reported when one
   *          ends before its card
   * @return the ids of the waiting cards, once sent to their users
   * @throws InterruptedException when interrupted while waiting
   */
  private Set<String> awaitCards(int count, CompletableFuture<?>... calls) throws InterruptedException {
    long deadline = System.currentTimeMillis() + 90000;
    while (System.currentTimeMillis() < deadline) {
      for (CompletableFuture<?> call : calls) {
        if (call.isCompletedExceptionally()) {
          throw new AssertionError("The call ended before its card", call.exceptionNow());
        }
      }
      Map<String, UserToolApprovalRequest> requests = requests();
      if (requests.size() == count && requests.values().stream().allMatch(card -> card.getPublishedParameters() != null)) {
        return Set.copyOf(requests.keySet());
      }
      Thread.sleep(20);
    }
    throw new AssertionError("%s approval cards were expected".formatted(count));
  }

  /**
   * @return the service's waiting cards by id
   */
  @SuppressWarnings("unchecked")
  private Map<String, UserToolApprovalRequest> requests() {
    return (Map<String, UserToolApprovalRequest>) ReflectionTestUtils.getField(approvalService, "userRequests");
  }

  /**
   * @return the stops the service remembers, by user
   */
  private Map<?, ?> stops() {
    return (Map<?, ?>) ReflectionTestUtils.getField(approvalService, "stoppedAnswers");
  }

  /** A tool that counts its runs. */
  public static class ThingToolPlugin implements McpToolPlugin {

    private final AtomicInteger runs = new AtomicInteger();

    /**
     * @param name the name of the thing
     * @return what was created
     */
    public String createThing(String name) {
      runs.incrementAndGet();
      return "Created " + name;
    }

  }

}
