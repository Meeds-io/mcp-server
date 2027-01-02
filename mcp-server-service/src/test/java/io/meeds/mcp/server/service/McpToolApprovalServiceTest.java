/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2020 - 2026 Meeds Association contact@meeds.io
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

import static io.meeds.mcp.server.service.McpToolApprovalService.COMETD_CHANNEL;
import static io.meeds.mcp.server.util.McpServerUtils.TOOL_CONTEXT_PROGRESS_TOKEN_KEY;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_AGENT_NAME_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_APPROVED_BY_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_APPROVED_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_PROPOSAL_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_RETRY_MESSAGE_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_RUN_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_EXECUTION_EVENT;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_INPUT_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.ARGUMENTS_TOO_LARGE_NOTE;
import static io.meeds.mcp.server.util.McpToolUtils.MAX_PUBLISHED_INPUT_LENGTH;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_TURN_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.MAX_TURN_ID_LENGTH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.ai.mcp.McpToolUtils.TOOL_CONTEXT_MCP_EXCHANGE_KEY;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.cometd.bayeux.MarkedReference;
import org.cometd.bayeux.server.ServerChannel;
import org.cometd.bayeux.server.ServerMessage.Mutable;
import org.cometd.bayeux.server.ServerSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.mortbay.cometd.continuation.EXoContinuationBayeux;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.ws.frameworks.cometd.ContinuationService;

import io.meeds.mcp.server.constant.McpToolApprovalState;
import io.meeds.mcp.server.constant.McpToolGrantOwnerType;
import io.meeds.mcp.server.constant.McpToolGrantScope;
import io.meeds.mcp.server.constant.Origin;
import io.meeds.mcp.server.constant.UserToolRequestType;
import io.meeds.mcp.server.model.AcceptedItems;
import io.meeds.mcp.server.model.ActingIdentity;
import io.meeds.mcp.server.model.McpToolGrant;
import io.meeds.mcp.server.model.McpToolGrantChoice;
import io.meeds.mcp.server.model.McpToolGrantConstraint;
import io.meeds.mcp.server.model.McpToolGrantRequest;
import io.meeds.mcp.server.model.McpToolWaitingApproval;
import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.model.ToolRefusalException;
import io.meeds.mcp.server.model.UserToolApprovalAnswer;
import io.meeds.mcp.server.model.UserToolApprovalRequest;
import io.meeds.mcp.server.model.UserToolDeniedException;
import io.meeds.mcp.server.model.UserToolExecution;
import io.meeds.mcp.server.model.UserToolKeptException;
import io.meeds.mcp.server.model.UserToolRefusedException;
import io.meeds.mcp.server.model.UserToolTimeoutException;
import io.meeds.mcp.server.plugin.McpToolApprovalStore;
import io.meeds.mcp.server.util.McpToolUtils;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.ProgressNotification;

import lombok.SneakyThrows;

/**
 * A card waits for its answer however slow the machine: it expires only in the
 * tests that check an expiry, which shorten the card timeout with
 * {@link #letCardsExpire()}. Card calls run on the test's own threads, and the
 * tear down ends them, so no test publishes an event into a later one.
 */
@SpringBootTest(classes = McpToolApprovalService.class, properties = {
  "meeds.mcp.tool.userApproval.timeout=200",
  "meeds.mcp.tool.userApproval.timeoutCheckInterval=50"
})
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class McpToolApprovalServiceTest {

  private static final String            USERNAME     = "root";

  private static final String            WS_CLIENT_ID = "ws-client-id";

  private static final String            REQUEST_ID   = "request-id";

  /** How long a test waits for a state that is always reached, unless there is a defect. */
  private static final long              WAIT_SECONDS = 30;

  /** A card timeout that no test reaches. */
  private static final long              NO_EXPIRY    = 600_000;

  private final ExecutorService          cardCalls    = Executors.newCachedThreadPool();

  /** The short card timeout this class configures. */
  @Value("${meeds.mcp.tool.userApproval.timeout}")
  private long                           shortTimeout;

  @MockitoBean
  private ContinuationService            continuationService;

  @MockitoBean
  private EXoContinuationBayeux          continuationBayeux;

  @MockitoBean
  private ListenerService                listenerService;

  @MockitoBean
  private McpToolGrantService            grantService;

  @MockitoBean
  private ServerChannel                  serverChannel;

  @MockitoBean
  private MarkedReference<ServerChannel> serverChannelReference;

  @MockitoBean
  private ServerSession                  serverSession;

  @MockitoBean
  private ServerChannel                  channel;

  @MockitoBean
  private Mutable                        message;

  @MockitoBean
  private McpToolApprovalStore           approvalStore;

  @MockitoBean
  private McpServerToolService           toolService;

  @MockitoSpyBean
  private McpToolApprovalService         service;

  /**
   * The grant is created through the plain method: the woven
   * {@code @ContainerTransactional} wrapper would boot a kernel, and is pinned
   * by {@link #grantCreationBindsAContainer()} instead.
   */
  @BeforeEach
  void setUp() {
    doAnswer(invocation -> service.buildGrant(invocation.getArgument(0),
                                              invocation.getArgument(1),
                                              invocation.getArgument(2))).when(service)
                                                                         .createGrant(any(), any(), any());
    getRequests().clear();
    getAnswers().clear();
    // The expiry checker first wakes the cards one card timeout after its
    // start, so it starts with the short one
    letCardsExpire();
    service.init();
    setField("timeout", NO_EXPIRY);
  }

  @AfterEach
  @SneakyThrows
  void tearDown() {
    try {
      // A card left pending expires, then publishes its last event before the
      // mocks are reset
      setField("timeout", 0L);
      cardCalls.shutdown();
      assertThat(cardCalls.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS)).as("card calls ended").isTrue();
    } finally {
      cardCalls.shutdownNow();
      service.shutdown();
    }
  }

  @Test
  void initRegistersWebSocketListener() {
    when(continuationBayeux.createChannelIfAbsent(COMETD_CHANNEL)).thenReturn(serverChannelReference);
    when(serverChannelReference.getReference()).thenReturn(serverChannel);

    service.init();

    verify(continuationBayeux, atLeastOnce()).createChannelIfAbsent(COMETD_CHANNEL);
    verify(serverChannel).addListener(any(ServerChannel.MessageListener.class));

    service.shutdown();
  }

  @Test
  void shutdownStopsExecutor() {
    when(continuationBayeux.createChannelIfAbsent(COMETD_CHANNEL)).thenReturn(serverChannelReference);
    when(serverChannelReference.getReference()).thenReturn(serverChannel);

    service.init();
    service.shutdown();
  }

  @Test
  void receiveAnswerRejectsUnknownRequest() {
    assertThatThrownBy(() -> service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true)).isInstanceOf(IllegalStateException.class)
                                                                                   .hasMessageContaining("doesn't exists");
  }

  @Test
  void receiveAnswerRejectsUnsubscribedWebSocketClient() {
    putRequestAndAnswer(REQUEST_ID, USERNAME);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(false);
    assertThatThrownBy(() -> service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true)).isInstanceOf(IllegalAccessException.class)
                                                                                   .hasMessageContaining("isn't subscribed");
  }

  @Test
  @SneakyThrows
  void receiveAnswerMarksAnswerAsApproved() {
    UserToolApprovalRequest request = putRequestAndAnswer(REQUEST_ID, USERNAME);
    UserToolApprovalAnswer answer = getAnswers().get(REQUEST_ID);

    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true);

    assertThat(answer.isAnswered()).isTrue();
    assertThat(answer.isApproved()).isTrue();
    assertThat(request.getUsername()).isEqualTo(USERNAME);
  }

  @Test
  void traceToolExecutionSendsCometdMessageAndBroadcastsEvent() throws Exception { // NOSONAR
    UserToolExecution execution = UserToolExecution.builder()
                                                   .id(REQUEST_ID)
                                                   .conversationId("conversation-id")
                                                   .username(USERNAME)
                                                   .toolName("testTool")
                                                   .toolInput("{\"message\":\"hello\"}")
                                                   .toolOutput("done")
                                                   .toolExecutionType(UserToolRequestType.TOOL_EXECUTION_FINISHED)
                                                   .startTime(System.currentTimeMillis() - 100)
                                                   .completed(true)
                                                   .build();

    service.traceToolExecution(execution);

    ArgumentCaptor<String> messageCaptor = ArgumentCaptor.forClass(String.class);

    verify(continuationService).sendMessage(eq(USERNAME),
                                            eq(COMETD_CHANNEL),
                                            messageCaptor.capture());

    String json = messageCaptor.getValue();

    assertThat(json).contains("\"toolName\":\"testTool\"");
    assertThat(json).contains("\"toolOutput\":\"done\"");
    assertThat(json).contains("\"completed\":\"true\"");
    assertThat(json).contains("\"type\":\"TOOL_EXECUTION_FINISHED\"");

    verify(listenerService).broadcast(eq(AI_AGENT_TOOL_EXECUTION_EVENT),
                                      eq(USERNAME),
                                      any(Map.class));
  }

  @Test
  void webSocketListenerIgnoresWrongChannel() {
    McpToolApprovalService.WebSocketServerListener listener = service.new WebSocketServerListener();

    when(channel.getId()).thenReturn("/wrong/channel");

    boolean handled = listener.onMessage(serverSession, channel, message);

    assertThat(handled).isFalse();
  }

  @Test
  void webSocketListenerIgnoresNullData() {
    McpToolApprovalService.WebSocketServerListener listener = service.new WebSocketServerListener();

    when(channel.getId()).thenReturn(COMETD_CHANNEL);
    when(message.getData()).thenReturn(null);

    boolean handled = listener.onMessage(serverSession, channel, message);

    assertThat(handled).isFalse();
  }

  @Test
  void webSocketListenerIgnoresNonAnswerMessage() {
    McpToolApprovalService.WebSocketServerListener listener = service.new WebSocketServerListener();

    when(channel.getId()).thenReturn(COMETD_CHANNEL);
    when(message.getData()).thenReturn("ping");

    boolean handled = listener.onMessage(serverSession, channel, message);

    assertThat(handled).isFalse();
  }

  @Test
  void webSocketListenerReceivesApprovalAnswer() {
    McpToolApprovalService.WebSocketServerListener listener = service.new WebSocketServerListener();

    putRequestAndAnswer(REQUEST_ID, USERNAME);

    when(channel.getId()).thenReturn(COMETD_CHANNEL);
    when(message.getData()).thenReturn("answer:%s:true".formatted(REQUEST_ID));
    when(serverSession.getId()).thenReturn(WS_CLIENT_ID);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    boolean handled = listener.onMessage(serverSession, channel, message);

    assertThat(handled).isTrue();
    assertThat(getAnswers().get(REQUEST_ID).isAnswered()).isTrue();
    assertThat(getAnswers().get(REQUEST_ID).isApproved()).isTrue();
  }

  @Test
  @SneakyThrows
  void requestApprovalReturnsTrueWhenApproved() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    Future<Boolean> future = cardCalls.submit(() -> service.requestApproval(REQUEST_ID,
                                                                            "conv",
                                                                            "tool",
                                                                            "{}",
                                                                            USERNAME));
    awaitRequestRegistered(REQUEST_ID);
    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true);
    assertThat(future.get(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  @SneakyThrows
  void requestApprovalThrowsOnTimeout() {
    letCardsExpire();
    assertThatThrownBy(() -> service.requestApproval(REQUEST_ID,
                                                     "conv",
                                                     "tool",
                                                     "{}",
                                                     USERNAME)).isInstanceOf(UserToolTimeoutException.class);
  }

  /**
   * A card whose user is away (EXO-97384) is kept for later when its wait
   * ends, as if the user had answered « Keep for later »: the call ends as
   * kept, never as timed out.
   */
  @Test
  @SneakyThrows
  void aCardMarkedAwayIsKeptWhenItsWaitEnds() {
    CompletableFuture<Boolean> future = CompletableFuture.supplyAsync(() -> service.requestApproval(REQUEST_ID,
                                                                                                    "conv",
                                                                                                    "tool",
                                                                                                    "{}",
                                                                                                    USERNAME));
    awaitRequestRegistered(REQUEST_ID);
    assertThat(service.keepOnTimeout(REQUEST_ID, USERNAME)).isTrue();
    letCardsExpire();

    assertThatThrownBy(() -> future.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(UserToolKeptException.class)
                                                              .hasMessageContaining(McpToolApprovalService.KEPT_RESULT);
    ArgumentCaptor<Map<String, String>> events = ArgumentCaptor.forClass(Map.class);
    verify(listenerService, atLeastOnce()).broadcast(eq(AI_AGENT_TOOL_EXECUTION_EVENT), eq(USERNAME), events.capture());
    assertThat(events.getAllValues()).extracting(payload -> payload.get("type"))
                                     .contains("APPROVAL_KEPT")
                                     .doesNotContain("APPROVAL_TIMEOUT");
  }

  /**
   * A card marked away is still answered as usual before its wait ends.
   */
  @Test
  @SneakyThrows
  void aCardMarkedAwayIsStillAnsweredBeforeItsWaitEnds() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);
    CompletableFuture<Boolean> future = CompletableFuture.supplyAsync(() -> service.requestApproval(REQUEST_ID,
                                                                                                    "conv",
                                                                                                    "tool",
                                                                                                    "{}",
                                                                                                    USERNAME));
    awaitRequestRegistered(REQUEST_ID);
    service.keepOnTimeout(REQUEST_ID, USERNAME);
    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true);

    assertThat(future.get(1, TimeUnit.SECONDS)).isTrue();
  }

  /**
   * Only the card's own user's card is marked: another user's, or an
   * unknown card, is left as it is.
   */
  @Test
  @SneakyThrows
  void onlyTheCardsOwnUserMarksItAway() {
    putRequestAndAnswer(REQUEST_ID, USERNAME);

    assertThat(service.keepOnTimeout(REQUEST_ID, "otherUser")).isFalse();
    assertThat(service.keepOnTimeout("unknown", USERNAME)).isFalse();
    assertThat(service.keepOnTimeout(REQUEST_ID, null)).isFalse();
    assertThat(getRequests().get(REQUEST_ID).isKeepOnTimeout()).isFalse();
  }

  /**
   * A page opened after a card was raised (from its notification) gets the
   * cards still waiting in its conversation (EXO-97384): sent again to the
   * user's pages only, as first sent, and told to no listener, which would
   * take it for a new card.
   */
  @Test
  @SneakyThrows
  void aWaitingCardIsSentAgainToItsUsersPages() {
    CompletableFuture<Boolean> future = CompletableFuture.supplyAsync(() -> service.requestApproval(REQUEST_ID,
                                                                                                    "conv",
                                                                                                    "tool",
                                                                                                    "{}",
                                                                                                    USERNAME));
    awaitRequestRegistered(REQUEST_ID);
    ArgumentCaptor<String> first = ArgumentCaptor.forClass(String.class);
    // the card is registered before it is sent
    verify(continuationService, timeout(2000)).sendMessage(eq(USERNAME), eq(COMETD_CHANNEL), first.capture());

    assertThat(service.resendWaitingCards(USERNAME, "conv")).isEqualTo(1);

    ArgumentCaptor<String> messages = ArgumentCaptor.forClass(String.class);
    verify(continuationService, times(2)).sendMessage(eq(USERNAME), eq(COMETD_CHANNEL), messages.capture());
    // as first sent, marked as sent again
    assertThat(first.getValue()).doesNotContain("\"resent\"");
    assertThat(messages.getAllValues().get(1)).contains("\"resent\":\"true\"")
                                              .contains("\"id\":\"" + REQUEST_ID + "\"")
                                              .contains("\"type\":\"APPROVAL_REQUEST\"");
    verify(listenerService, times(1)).broadcast(eq(AI_AGENT_TOOL_EXECUTION_EVENT), eq(USERNAME), any());
    service.keepOnTimeout(REQUEST_ID, USERNAME);
    letCardsExpire();
    assertThatThrownBy(() -> future.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(UserToolKeptException.class);
  }

  /**
   * A card answered, or being answered, is not waiting any more: it is not
   * sent again, even while its waiter has not woken yet. Mutant: the answer
   * check removed.
   */
  @Test
  void anAnsweredOrClaimedCardIsNotSentAgain() {
    UserToolApprovalRequest answered = putRequestAndAnswer("answered", USERNAME);
    answered.setConversationId("conv");
    answered.setPublishedParameters(Map.of("id", "answered"));
    getAnswers().get("answered").setAnswered(true);
    UserToolApprovalRequest claimed = putRequestAndAnswer("claimed", USERNAME);
    claimed.setConversationId("conv");
    claimed.setPublishedParameters(Map.of("id", "claimed"));
    getAnswers().get("claimed").setClaimed(true);
    UserToolApprovalRequest waiting = putRequestAndAnswer("waiting", USERNAME);
    waiting.setConversationId("conv");
    waiting.setPublishedParameters(Map.of("id", "waiting"));

    assertThat(service.resendWaitingCards(USERNAME, "conv")).isEqualTo(1);
  }

  /**
   * Another user's card, a card of another conversation, or none is sent
   * again to nobody. Mutant: the owner or the conversation check removed.
   */
  @Test
  @SneakyThrows
  void onlyTheUsersOwnCardsOfThatConversationAreSentAgain() {
    CompletableFuture<Boolean> future = CompletableFuture.supplyAsync(() -> service.requestApproval(REQUEST_ID,
                                                                                                    "conv",
                                                                                                    "tool",
                                                                                                    "{}",
                                                                                                    USERNAME));
    awaitRequestRegistered(REQUEST_ID);
    verify(continuationService, timeout(2000)).sendMessage(any(), eq(COMETD_CHANNEL), any());

    assertThat(service.resendWaitingCards("otherUser", "conv")).isZero();
    assertThat(service.resendWaitingCards(USERNAME, "other-conv")).isZero();
    assertThat(service.resendWaitingCards(USERNAME, null)).isZero();
    assertThat(service.resendWaitingCards(null, "conv")).isZero();

    verify(continuationService, times(1)).sendMessage(any(), eq(COMETD_CHANNEL), any());
    service.keepOnTimeout(REQUEST_ID, USERNAME);
    letCardsExpire();
    assertThatThrownBy(() -> future.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(UserToolKeptException.class);
  }

  @Test
  @SneakyThrows
  void requestApprovalWithoutConversationTimesOutInsteadOfFailing() {
    letCardsExpire();
    // A null conversation id (or tool name) must reach the UI as an empty
    // string, not blow up the request in Map.of
    assertThatThrownBy(() -> service.requestApproval(REQUEST_ID,
                                                     null,
                                                     null,
                                                     "{}",
                                                     USERNAME)).isInstanceOf(UserToolTimeoutException.class);

    ArgumentCaptor<String> messages = ArgumentCaptor.forClass(String.class);
    verify(continuationService, atLeastOnce()).sendMessage(eq(USERNAME), eq(COMETD_CHANNEL), messages.capture());
    assertThat(messages.getAllValues()).allMatch(sentMessage -> sentMessage.contains("\"conversationId\":\"\""));
  }

  @Test
  @SneakyThrows
  void requestApprovalWithoutConversationStillDeliversTheAnswer() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    Future<Boolean> future = cardCalls.submit(() -> service.requestApproval(REQUEST_ID,
                                                                            null,
                                                                            "tool",
                                                                            "{}",
                                                                            USERNAME));
    awaitRequestRegistered(REQUEST_ID);
    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, false);
    assertThat(future.get(WAIT_SECONDS, TimeUnit.SECONDS)).isFalse();
  }

  /**
   * The card carries the chat turn that started the call, and the decision is
   * the answer's, never the turn id's.
   */
  @Test
  @SneakyThrows
  void requestApprovalPublishesTheTurnIdOnTheCard() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    Future<Boolean> future = cardCalls.submit(() -> service.requestApproval(REQUEST_ID,
                                                                            "conv",
                                                                            "turn-7",
                                                                            "tool",
                                                                            "{}",
                                                                            USERNAME,
                                                                            null,
                                                                            false,
                                                                            null));
    awaitRequestRegistered(REQUEST_ID);
    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, false);

    assertThat(future.get(WAIT_SECONDS, TimeUnit.SECONDS)).isFalse();
    assertThat(publishedApprovalRequest()).contains("\"" + AI_AGENT_TOOL_TURN_ID_PARAM + "\":\"turn-7\"");
  }

  @Test
  @SneakyThrows
  void requestApprovalDecisionIsTheSameWithoutATurnId() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    Future<Boolean> future = cardCalls.submit(() -> service.requestApproval(REQUEST_ID,
                                                                            "conv",
                                                                            null,
                                                                            "tool",
                                                                            "{}",
                                                                            USERNAME,
                                                                            null,
                                                                            false,
                                                                            null));
    awaitRequestRegistered(REQUEST_ID);
    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true);

    assertThat(future.get(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
    assertThat(publishedApprovalRequest()).doesNotContain("\"" + AI_AGENT_TOOL_TURN_ID_PARAM + "\"");
  }

  @Test
  void requestApprovalOmitsABlankTurnId() {
    letCardsExpire();
    assertThatThrownBy(() -> service.requestApproval(REQUEST_ID,
                                                     "conv",
                                                     "   ",
                                                     "tool",
                                                     "{}",
                                                     USERNAME,
                                                     null,
                                                     false,
                                                     null)).isInstanceOf(UserToolTimeoutException.class);

    assertThat(publishedApprovalRequest()).doesNotContain("\"" + AI_AGENT_TOOL_TURN_ID_PARAM + "\"");
  }

  @Test
  void requestApprovalDropsAnOverLongTurnId() {
    letCardsExpire();
    assertThatThrownBy(() -> service.requestApproval(REQUEST_ID,
                                                     "conv",
                                                     "t".repeat(MAX_TURN_ID_LENGTH + 1),
                                                     "tool",
                                                     "{}",
                                                     USERNAME,
                                                     null,
                                                     false,
                                                     null)).isInstanceOf(UserToolTimeoutException.class);

    assertThat(publishedApprovalRequest()).doesNotContain("\"" + AI_AGENT_TOOL_TURN_ID_PARAM + "\"");
  }

  /**
   * A call input carrying a 2 MB image: the card, its answer, its timeout and
   * the traces publish the placeholder to the chat and to the listeners, never
   * the image, while the pending call keeps the full input for grant matching.
   */
  @Test
  @SneakyThrows
  void publishedStepsCarryThePlaceholderInsteadOfTheImage() {
    String input = bigImageInput();
    McpToolGrantRequest grantRequest = new McpToolGrantRequest("image-card", USERNAME, "upload", input, "agent-1", "conv", "mcp-internal", false);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    Future<Boolean> answered = cardCalls.submit(() -> service.requestApproval("image-card",
                                                                              "conv",
                                                                              "turn-1",
                                                                              "upload",
                                                                              input,
                                                                              USERNAME,
                                                                              grantRequest,
                                                                              false,
                                                                              null));
    awaitRequestRegistered("image-card");
    assertThat(getRequests().get("image-card").getGrantRequest().toolInput()).isEqualTo(input);
    service.receiveAnswer("image-card", WS_CLIENT_ID, true);
    assertThat(answered.get(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
    letCardsExpire();
    assertThatThrownBy(() -> service.requestApproval("expired-image-card", "conv", "turn-1", "upload", input, USERNAME,
                                                     grantRequest, false, null)).isInstanceOf(UserToolTimeoutException.class);
    service.traceToolExecution(UserToolExecution.builder()
                                                .id("image-card")
                                                .username(USERNAME)
                                                .toolName("upload")
                                                .toolInput(input)
                                                .toolExecutionType(UserToolRequestType.TOOL_EXECUTION_START)
                                                .startTime(System.currentTimeMillis())
                                                .build());

    assertThat(publishedMessages()).hasSize(5)
                                   .allSatisfy(message -> assertThat(message).contains("[image, 2.0 MB]")
                                                                             .hasSizeLessThan(2_000));
    assertThat(publishedEvents()).extracting(event -> event.get(AI_AGENT_TOOL_ID_PARAM))
                                 .containsExactly("image-card",
                                                  "image-card",
                                                  "expired-image-card",
                                                  "expired-image-card",
                                                  "image-card");
    assertThat(publishedEvents()).allSatisfy(event -> assertThat(event.get(AI_AGENT_TOOL_INPUT_PARAM)).contains("[image, 2.0 MB]")
                                                                                                      .hasSizeLessThan(200));
  }

  /**
   * Who approved a call, its proposal and its run go out with its trace, for
   * EVA's Actions taken (EXO-98145); a call without them carries none, and
   * none reads as the answer to a card.
   */
  @Test
  void theApprovalOfACallGoesOutWithItsTrace() {
    service.traceToolExecution(UserToolExecution.builder()
                                                .id(REQUEST_ID)
                                                .username(USERNAME)
                                                .toolName("tool")
                                                .approvedBy("mary")
                                                .proposalId(42L)
                                                .runId(9L)
                                                .toolExecutionType(UserToolRequestType.TOOL_EXECUTION_FINISHED)
                                                .startTime(System.currentTimeMillis())
                                                .build());
    service.traceToolExecution(UserToolExecution.builder()
                                                .id("other")
                                                .username(USERNAME)
                                                .toolName("tool")
                                                .approvedBy(" ")
                                                .toolExecutionType(UserToolRequestType.TOOL_EXECUTION_FINISHED)
                                                .startTime(System.currentTimeMillis())
                                                .build());

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, String>> events = ArgumentCaptor.forClass(Map.class);
    verify(listenerService, times(2)).broadcast(eq(AI_AGENT_TOOL_EXECUTION_EVENT), eq(USERNAME), events.capture());
    assertThat(events.getAllValues().get(0)).containsEntry(AI_AGENT_TOOL_APPROVED_BY_PARAM, "mary")
                                            .containsEntry(AI_AGENT_TOOL_PROPOSAL_ID_PARAM, "42")
                                            .containsEntry(AI_AGENT_TOOL_RUN_ID_PARAM, "9")
                                            .doesNotContainKey(AI_AGENT_TOOL_APPROVED_PARAM);
    assertThat(events.getAllValues().get(1)).doesNotContainKeys(AI_AGENT_TOOL_APPROVED_BY_PARAM,
                                                                AI_AGENT_TOOL_PROPOSAL_ID_PARAM,
                                                                AI_AGENT_TOOL_RUN_ID_PARAM);
  }

  /**
   * The agent a call ran for goes out with its trace, so that EVA's Activity
   * view names it (EXO-97383); a call with no agent carries none.
   */
  @Test
  void theAgentOfACallGoesOutWithItsTrace() {
    service.traceToolExecution(UserToolExecution.builder()
                                                .id(REQUEST_ID)
                                                .username(USERNAME)
                                                .toolName("tool")
                                                .agentNameId("agent-1")
                                                .toolExecutionType(UserToolRequestType.TOOL_EXECUTION_FINISHED)
                                                .startTime(System.currentTimeMillis())
                                                .build());
    service.traceToolExecution(UserToolExecution.builder()
                                                .id("other")
                                                .username(USERNAME)
                                                .toolName("tool")
                                                .agentNameId(" ")
                                                .toolExecutionType(UserToolRequestType.TOOL_EXECUTION_FINISHED)
                                                .startTime(System.currentTimeMillis())
                                                .build());

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, String>> events = ArgumentCaptor.forClass(Map.class);
    verify(listenerService, times(2)).broadcast(eq(AI_AGENT_TOOL_EXECUTION_EVENT), eq(USERNAME), events.capture());
    assertThat(events.getAllValues().get(0)).containsEntry(AI_AGENT_TOOL_AGENT_NAME_ID_PARAM, "agent-1");
    assertThat(events.getAllValues().get(1)).doesNotContainKey(AI_AGENT_TOOL_AGENT_NAME_ID_PARAM);
  }

  /**
   * A call input without a {@code _base64} argument is published as it is.
   */
  @Test
  void inputWithoutBase64IsPublishedUnchanged() {
    String input = "{ \"message\" : \"hello\" }";

    service.traceToolExecution(UserToolExecution.builder()
                                                .id(REQUEST_ID)
                                                .username(USERNAME)
                                                .toolName("tool")
                                                .toolInput(input)
                                                .toolExecutionType(UserToolRequestType.TOOL_EXECUTION_START)
                                                .startTime(System.currentTimeMillis())
                                                .build());

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, String>> events = ArgumentCaptor.forClass(Map.class);
    verify(listenerService).broadcast(eq(AI_AGENT_TOOL_EXECUTION_EVENT), eq(USERNAME), events.capture());
    assertThat(events.getValue()).containsEntry(AI_AGENT_TOOL_INPUT_PARAM, input);
  }

  /**
   * A long input that can't be read as a JSON object is published as the
   * note, so that no multi-MB value goes out.
   */
  @Test
  void unparsableLongInputIsPublishedAsTheNote() {
    String input = "{\"image_base64\":\"" + "A".repeat(MAX_PUBLISHED_INPUT_LENGTH + 1);

    service.traceToolExecution(UserToolExecution.builder()
                                                .id(REQUEST_ID)
                                                .username(USERNAME)
                                                .toolName("tool")
                                                .toolInput(input)
                                                .toolExecutionType(UserToolRequestType.TOOL_EXECUTION_START)
                                                .startTime(System.currentTimeMillis())
                                                .build());

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, String>> events = ArgumentCaptor.forClass(Map.class);
    verify(listenerService).broadcast(eq(AI_AGENT_TOOL_EXECUTION_EVENT), eq(USERNAME), events.capture());
    assertThat(events.getValue()).containsEntry(AI_AGENT_TOOL_INPUT_PARAM, ARGUMENTS_TOO_LARGE_NOTE);
  }

  /**
   * @return a call input whose image decodes to 2 MB
   */
  private static String bigImageInput() {
    return "{\"image_base64\":\"data:image/png;base64," + "A".repeat(2_796_203) + "\"}";
  }

  /**
   * @return the APPROVAL_REQUEST message sent to the user, as JSON
   */
  private String publishedApprovalRequest() {
    ArgumentCaptor<String> messages = ArgumentCaptor.forClass(String.class);
    verify(continuationService, atLeastOnce()).sendMessage(eq(USERNAME), eq(COMETD_CHANNEL), messages.capture());
    return messages.getAllValues()
                   .stream()
                   .filter(m -> m.contains("\"type\":\"" + UserToolRequestType.APPROVAL_REQUEST.name() + "\""))
                   .findFirst()
                   .orElseThrow();
  }

  /**
   * An "Always allow" answer approves the call and creates its grant once,
   * from the pending call the server recorded, however many times the card
   * resends it.
   */
  @Test
  @SneakyThrows
  void alwaysAnswerCreatesTheGrantOnceFromThePendingCall() {
    McpToolGrantRequest grantRequest = grantRequest();
    McpToolGrantConstraint constraint = new McpToolGrantConstraint(McpToolGrantConstraint.EMAIL_DOMAIN_KIND, "example.com");
    UserToolApprovalRequest request = putRequestAndAnswer(REQUEST_ID, USERNAME);
    request.setGrantRequest(grantRequest);
    request.setGrantable(true);
    request.setOfferedConstraint(constraint);
    McpToolGrantChoice choice = new McpToolGrantChoice(McpToolGrantScope.AGENT, 7, true);
    McpToolGrant grant = McpToolGrant.builder().id(12L).ownerType(McpToolGrantOwnerType.USER).build();
    when(grantService.createGrant(grantRequest, choice, constraint)).thenReturn(grant);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true, true, choice);
    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true, true, choice);

    UserToolApprovalAnswer answer = getAnswers().get(REQUEST_ID);
    assertThat(answer.isApproved()).isTrue();
    assertThat(answer.getGrant()).isSameAs(grant);
    verify(grantService, times(1)).createGrant(grantRequest, choice, constraint);
  }

  /**
   * "Always allow" on a card that couldn't offer it approves the call once and
   * creates nothing.
   */
  @Test
  @SneakyThrows
  void alwaysAnswerOnNonGrantableCardApprovesOnceWithoutGrant() {
    UserToolApprovalRequest request = putRequestAndAnswer(REQUEST_ID, USERNAME);
    request.setGrantRequest(grantRequest());
    request.setGrantable(false);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true, true, new McpToolGrantChoice(McpToolGrantScope.TOOL, 1, false));

    UserToolApprovalAnswer answer = getAnswers().get(REQUEST_ID);
    assertThat(answer.isApproved()).isTrue();
    assertThat(answer.getGrant()).isNull();
    verify(grantService, never()).createGrant(any(), any(), any());
  }

  /**
   * "Always allow" with a choice the card doesn't offer (parsed as null)
   * approves the call once and creates nothing.
   */
  @Test
  @SneakyThrows
  void alwaysAnswerWithInvalidChoiceApprovesOnceWithoutGrant() {
    UserToolApprovalRequest request = putRequestAndAnswer(REQUEST_ID, USERNAME);
    request.setGrantRequest(grantRequest());
    request.setGrantable(true);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true, true, null);

    assertThat(getAnswers().get(REQUEST_ID).isApproved()).isTrue();
    verify(grantService, never()).createGrant(any(), any(), any());
  }

  /**
   * A grant store failure still approves the call once.
   */
  @Test
  @SneakyThrows
  void alwaysAnswerApprovesOnceWhenTheGrantCannotBeCreated() {
    UserToolApprovalRequest request = putRequestAndAnswer(REQUEST_ID, USERNAME);
    request.setGrantRequest(grantRequest());
    request.setGrantable(true);
    when(grantService.createGrant(any(), any(), any())).thenThrow(new IllegalStateException("store down"));
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true, true, new McpToolGrantChoice(McpToolGrantScope.TOOL, 1, false));

    assertThat(getAnswers().get(REQUEST_ID).isApproved()).isTrue();
    assertThat(getAnswers().get(REQUEST_ID).getGrant()).isNull();
  }

  /**
   * The first answer wins: a later copy, even a different one, changes
   * nothing.
   */
  @Test
  @SneakyThrows
  void firstAnswerWins() {
    putRequestAndAnswer(REQUEST_ID, USERNAME);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, false);
    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true, true, new McpToolGrantChoice(McpToolGrantScope.TOOL, 1, false));

    assertThat(getAnswers().get(REQUEST_ID).isApproved()).isFalse();
    verify(grantService, never()).createGrant(any(), any(), any());
  }

  /**
   * A card kept for later ends the wait with {@link UserToolKeptException},
   * never approved, and publishes {@code APPROVAL_KEPT} rather than an answer
   * or a timeout, so the chat records it as kept and not as declined.
   */
  @Test
  @SneakyThrows
  void keepAnswerEndsTheWaitAsKeptNeverApproved() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    CompletableFuture<Boolean> future = CompletableFuture.supplyAsync(() -> service.requestApproval(REQUEST_ID,
                                                                                                    "conv",
                                                                                                    "tool",
                                                                                                    "{}",
                                                                                                    USERNAME));
    awaitRequestRegistered(REQUEST_ID);
    service.receiveKeepAnswer(REQUEST_ID, WS_CLIENT_ID);

    assertThatThrownBy(() -> future.get(1, TimeUnit.SECONDS)).hasCauseInstanceOf(UserToolKeptException.class)
                                                              .hasMessageContaining(McpToolApprovalService.KEPT_RESULT);
    ArgumentCaptor<Map<String, String>> events = ArgumentCaptor.forClass(Map.class);
    verify(listenerService, atLeastOnce()).broadcast(eq(AI_AGENT_TOOL_EXECUTION_EVENT), eq(USERNAME), events.capture());
    assertThat(events.getAllValues()).extracting(payload -> payload.get("type"))
                                     .contains("APPROVAL_KEPT")
                                     .doesNotContain("APPROVAL_ANSWER", "APPROVAL_TIMEOUT");
  }

  /**
   * Keep is an answer like any other: the first one counts, so a keep after
   * an approval changes nothing and an approval after a keep changes nothing.
   */
  @Test
  @SneakyThrows
  void keepAnswerIsTheFirstAnswerOrNothing() {
    putRequestAndAnswer(REQUEST_ID, USERNAME);
    putRequestAndAnswer("other", USERNAME);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true);
    service.receiveKeepAnswer(REQUEST_ID, WS_CLIENT_ID);
    service.receiveKeepAnswer("other", WS_CLIENT_ID);
    service.receiveAnswer("other", WS_CLIENT_ID, true);

    assertThat(getAnswers().get(REQUEST_ID).isApproved()).isTrue();
    assertThat(getAnswers().get(REQUEST_ID).isKept()).isFalse();
    assertThat(getAnswers().get("other").isKept()).isTrue();
    assertThat(getAnswers().get("other").isApproved()).isFalse();
  }

  /**
   * Only the client subscribed as the requesting user may keep a card.
   */
  @Test
  void keepAnswerFromAnotherClientIsRefused() {
    putRequestAndAnswer(REQUEST_ID, USERNAME);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(false);

    assertThatThrownBy(() -> service.receiveKeepAnswer(REQUEST_ID, WS_CLIENT_ID)).isInstanceOf(IllegalAccessException.class);
    assertThat(getAnswers().get(REQUEST_ID).isAnswered()).isFalse();
  }

  /**
   * The listener reads {@code answer:<id>:keep} as a keep, not as a denial.
   */
  @Test
  void webSocketListenerParsesKeepAnswer() {
    McpToolApprovalService.WebSocketServerListener listener = service.new WebSocketServerListener();
    putRequestAndAnswer(REQUEST_ID, USERNAME);
    when(channel.getId()).thenReturn(COMETD_CHANNEL);
    when(message.getData()).thenReturn("answer:%s:keep".formatted(REQUEST_ID));
    when(serverSession.getId()).thenReturn(WS_CLIENT_ID);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    boolean handled = listener.onMessage(serverSession, channel, message);

    assertThat(handled).isTrue();
    assertThat(getAnswers().get(REQUEST_ID).isAnswered()).isTrue();
    assertThat(getAnswers().get(REQUEST_ID).isKept()).isTrue();
    assertThat(getAnswers().get(REQUEST_ID).isApproved()).isFalse();
  }

  /**
   * Only a client subscribed as the requesting user may answer "Always
   * allow"; nothing is created for anyone else.
   */
  @Test
  void alwaysAnswerFromAnotherClientIsRefused() {
    UserToolApprovalRequest request = putRequestAndAnswer(REQUEST_ID, USERNAME);
    request.setGrantRequest(grantRequest());
    request.setGrantable(true);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(false);

    assertThatThrownBy(() -> service.receiveAnswer(REQUEST_ID,
                                                   WS_CLIENT_ID,
                                                   true,
                                                   true,
                                                   new McpToolGrantChoice(McpToolGrantScope.TOOL, 1, false))).isInstanceOf(IllegalAccessException.class);
    assertThat(getAnswers().get(REQUEST_ID).isAnswered()).isFalse();
    verify(grantService, never()).createGrant(any(), any(), any());
  }

  /**
   * The listener parses the "Always allow" answer format and hands the
   * checked choice over.
   */
  @Test
  void webSocketListenerParsesAlwaysAnswer() {
    McpToolApprovalService.WebSocketServerListener listener = service.new WebSocketServerListener();
    UserToolApprovalRequest request = putRequestAndAnswer(REQUEST_ID, USERNAME);
    request.setGrantRequest(grantRequest());
    request.setGrantable(true);
    McpToolGrantChoice choice = new McpToolGrantChoice(McpToolGrantScope.AGENT, 30, false);
    when(grantService.parseChoice("AGENT", "30", "ANY")).thenReturn(choice);
    when(channel.getId()).thenReturn(COMETD_CHANNEL);
    when(message.getData()).thenReturn("answer:%s:always:AGENT:30:ANY".formatted(REQUEST_ID));
    when(serverSession.getId()).thenReturn(WS_CLIENT_ID);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    boolean handled = listener.onMessage(serverSession, channel, message);

    assertThat(handled).isTrue();
    assertThat(getAnswers().get(REQUEST_ID).isApproved()).isTrue();
    verify(grantService).createGrant(request.getGrantRequest(), choice, null);
  }

  /**
   * On a card whose items are accepted one by one (EXO-98465), a yes that names
   * them approves these only, and the card and its answer tell the page so.
   */
  @Test
  @SneakyThrows
  void itemsAnswerApprovesTheItemsItNames() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);
    Future<AcceptedItems> future = requestItems(3);
    answer("items:3,1");
    assertThat(future.get(WAIT_SECONDS, TimeUnit.SECONDS).numbers()).containsExactly(1, 3);

    ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
    verify(continuationService, times(2)).sendMessage(eq(USERNAME), eq(COMETD_CHANNEL), sent.capture());
    assertThat(sent.getAllValues().get(0)).contains("\"itemCount\":\"3\"");
    assertThat(sent.getAllValues().get(1)).contains("\"acceptedItems\":\"1,3\"", "\"approved\":\"true\"");
  }

  @Test
  @SneakyThrows
  void aNoOnACardWithItemsDeniesTheCall() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);
    Future<AcceptedItems> future = requestItems(3);
    answer("false");
    assertThatThrownBy(() -> future.get(WAIT_SECONDS, TimeUnit.SECONDS)).hasCauseInstanceOf(UserToolDeniedException.class);
  }

  /**
   * A yes that names no item, or one the call doesn't have, approves nothing
   * and creates no standing approval: a page opened before an upgrade answers
   * « true » or « always ».
   */
  @Test
  @SneakyThrows
  void aYesThatDoesNotNameItsItemsRightlyIsRefused() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);
    when(grantService.parseChoice(any(), any(), any())).thenReturn(new McpToolGrantChoice(McpToolGrantScope.AGENT, 7, false));
    for (String answer : List.of("true",
                                 "true:2",
                                 "always:AGENT:7:ANY",
                                 "items",
                                 "items:0",
                                 "items:4",
                                 "items:1,1",
                                 "items:all",
                                 "items:4:always:AGENT:7:ANY")) {
      UserToolApprovalRequest request = putRequestAndAnswer(REQUEST_ID, USERNAME);
      request.setGrantRequest(grantRequest());
      request.setGrantable(true);
      request.setItemCount(3);
      answer(answer);
      assertChoiceMissing(answer);
    }
    verify(grantService, never()).createGrant(any(), any(), any());
  }

  /**
   * The page is told why nothing was done, and the model not to try again.
   */
  @Test
  @SneakyThrows
  void aRefusedYesIsToldToThePageAndTheModel() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);
    Future<AcceptedItems> future = requestItems(3);
    answer("true");
    assertThatThrownBy(() -> future.get(WAIT_SECONDS, TimeUnit.SECONDS)).hasCauseInstanceOf(UserToolRefusedException.class)
                                                              .hasMessageContaining("nothing was written")
                                                              .hasMessageContaining("make no other call");
    ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
    verify(continuationService, times(2)).sendMessage(eq(USERNAME), eq(COMETD_CHANNEL), sent.capture());
    assertThat(sent.getAllValues().get(1)).contains("\"approved\":\"false\"", "\"choiceMissing\":\"true\"")
                                          .doesNotContain("acceptedItems");
  }

  /**
   * A card approved as a whole tells nothing of items.
   */
  @Test
  @SneakyThrows
  void aWholeCardTellsNothingOfItems() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);
    Future<Boolean> future = cardCalls.submit(() -> service.requestApproval(REQUEST_ID,
                                                                            "conv",
                                                                            "tool",
                                                                            "{}",
                                                                            USERNAME));
    awaitRequestRegistered(REQUEST_ID);
    answer("true");
    assertThat(future.get(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
    ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
    verify(continuationService, times(2)).sendMessage(eq(USERNAME), eq(COMETD_CHANNEL), sent.capture());
    assertThat(sent.getAllValues()).noneMatch(json -> json.contains("itemCount") || json.contains("acceptedItems")
                                                      || json.contains("choiceMissing"));
  }

  /**
   * A card sent again asks for its items as the first one did.
   */
  @Test
  @SneakyThrows
  void aCardWithItemsSentAgainStillAsksThem() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);
    Future<AcceptedItems> future = requestItems(3);
    verify(continuationService, timeout(TimeUnit.SECONDS.toMillis(WAIT_SECONDS))).sendMessage(eq(USERNAME), eq(COMETD_CHANNEL), any());
    assertThat(service.resendWaitingCards(USERNAME, "conv")).isEqualTo(1);
    answer("items:1");
    assertThat(future.get(WAIT_SECONDS, TimeUnit.SECONDS).numbers()).containsExactly(1);
    ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
    verify(continuationService, times(3)).sendMessage(eq(USERNAME), eq(COMETD_CHANNEL), sent.capture());
    assertThat(sent.getAllValues().get(1)).contains("\"resent\":\"true\"", "\"itemCount\":\"3\"");
  }

  /**
   * The first answer wins, another user's is refused, and an "Always allow"
   * whose choice is invalid approves its items once.
   */
  @Test
  void itemsAnswerFollowsTheRulesOfAnyAnswer() {
    UserToolApprovalRequest request = putRequestAndAnswer(REQUEST_ID, USERNAME);
    request.setGrantRequest(grantRequest());
    request.setGrantable(true);
    request.setItemCount(3);
    AcceptedItems first = AcceptedItems.ofNumbers("1");
    assertThatThrownBy(() -> service.receiveItemsAnswer(REQUEST_ID, "another-client", first, false, null))
      .isInstanceOf(IllegalAccessException.class);
    assertThat(getAnswers().get(REQUEST_ID).isAnswered()).isFalse();

    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);
    answer("items:1:always:AGENT:-1:ANY");
    answer("items:2,3");
    UserToolApprovalAnswer answer = getAnswers().get(REQUEST_ID);
    assertThat(answer.isApproved()).isTrue();
    assertThat(answer.getAcceptedItems()).isEqualTo(first);
    verify(grantService, never()).createGrant(any(), any(), any());
  }

  /**
   * All of them is the server's word: an answer can't say it, even in code.
   */
  @Test
  @SneakyThrows
  void allIsNoAnswer() {
    putRequestAndAnswer(REQUEST_ID, USERNAME).setItemCount(3);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);
    service.receiveItemsAnswer(REQUEST_ID, WS_CLIENT_ID, AcceptedItems.ALL, false, null);
    assertChoiceMissing("all");
  }

  private void assertChoiceMissing(String value) {
    UserToolApprovalAnswer answer = getAnswers().get(REQUEST_ID);
    assertThat(answer.isAnswered()).as(value).isTrue();
    assertThat(answer.isApproved()).as(value).isFalse();
    assertThat(answer.isChoiceMissing()).as(value).isTrue();
  }

  /**
   * "Always allow" on a card with items still approves the named ones only for
   * this call.
   */
  @Test
  @SneakyThrows
  void itemsAnswerMayAlwaysAllowToo() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);
    McpToolGrantChoice choice = new McpToolGrantChoice(McpToolGrantScope.AGENT, 7, false);
    when(grantService.parseChoice("AGENT", "7", "ANY")).thenReturn(choice);
    Future<AcceptedItems> future = requestItems(3);
    answer("items:2:always:AGENT:7:ANY");
    assertThat(future.get(WAIT_SECONDS, TimeUnit.SECONDS).numbers()).containsExactly(2);
    verify(grantService, times(1)).createGrant(any(), eq(choice), any());
  }

  /**
   * A card approved as a whole has no items to name.
   */
  @Test
  @SneakyThrows
  void itemsAnswerOnACardWithoutItemsIsRefused() {
    putRequestAndAnswer(REQUEST_ID, USERNAME);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);
    answer("items:1");
    UserToolApprovalAnswer answer = getAnswers().get(REQUEST_ID);
    assertThat(answer.isAnswered()).isTrue();
    assertThat(answer.isApproved()).isFalse();
    assertThat(answer.isChoiceMissing()).isTrue();
  }

  @Test
  void aCardWithItemsNeedsOne() {
    assertThatThrownBy(() -> service.requestItemsApproval(REQUEST_ID, "conv", null, "tool", "{}", USERNAME, null, false, null, 0))
      .isInstanceOf(IllegalArgumentException.class);
  }

  private Future<AcceptedItems> requestItems(int itemCount) {
    Future<AcceptedItems> future = cardCalls.submit(() -> service.requestItemsApproval(REQUEST_ID,
                                                                                       "conv",
                                                                                       null,
                                                                                       "tool",
                                                                                       "{}",
                                                                                       USERNAME,
                                                                                       grantRequest(),
                                                                                       true,
                                                                                       null,
                                                                                       itemCount));
    awaitRequestRegistered(REQUEST_ID);
    return future;
  }

  private void answer(String value) {
    when(channel.getId()).thenReturn(COMETD_CHANNEL);
    when(message.getData()).thenReturn("answer:%s:%s".formatted(REQUEST_ID, value));
    when(serverSession.getId()).thenReturn(WS_CLIENT_ID);
    assertThat(service.new WebSocketServerListener().onMessage(serverSession, channel, message)).isTrue();
  }

  /**
   * A truncated answer is ignored rather than failing the listener.
   */
  @Test
  void webSocketListenerIgnoresTruncatedAnswer() {
    McpToolApprovalService.WebSocketServerListener listener = service.new WebSocketServerListener();
    when(channel.getId()).thenReturn(COMETD_CHANNEL);
    when(message.getData()).thenReturn("answer:%s".formatted(REQUEST_ID));

    assertThat(listener.onMessage(serverSession, channel, message)).isFalse();
  }

  /**
   * The card carries the title of its tool's definition; without one, it says
   * nothing of it.
   */
  @Test
  @SneakyThrows
  void cardCarriesTheTitleOfItsTool() {
    SimpleToolDefinition titled = mock(SimpleToolDefinition.class);
    when(titled.getTitle()).thenReturn("Delete a space");
    SimpleToolDefinition untitled = mock(SimpleToolDefinition.class);
    when(untitled.getTitle()).thenReturn(" ");
    when(toolService.getToolDefinitionByMethodName("deleteSpace")).thenReturn(titled);
    when(toolService.getToolDefinitionByMethodName("leaveSpace")).thenReturn(untitled);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    assertThat(cardOf("deleteSpace")).contains("\"toolTitle\":\"Delete a space\"");
    assertThat(cardOf("leaveSpace")).contains("APPROVAL_REQUEST").doesNotContain("toolTitle");
    assertThat(cardOf("unknownTool")).contains("APPROVAL_REQUEST").doesNotContain("toolTitle");

    when(toolService.getToolDefinitionByMethodName("brokenTool")).thenThrow(new IllegalStateException("unreadable"));
    assertThat(cardOf("brokenTool")).contains("APPROVAL_REQUEST").doesNotContain("toolTitle");

    when(toolService.getToolDefinitionByMethodName("unparsedTool")).thenAnswer(call -> {
      throw new IOException("not JSON");
    });
    assertThat(cardOf("unparsedTool")).contains("APPROVAL_REQUEST").doesNotContain("toolTitle");
  }

  /**
   * @param toolName the tool a call names
   * @return the card its user's pages receive, as JSON
   */
  @SneakyThrows
  private String cardOf(String toolName) {
    String id = "card-" + toolName;
    Future<Boolean> future = cardCalls.submit(() -> service.requestApproval(id, "conv", null, toolName, "{}", USERNAME, grantRequest(), false, null));
    awaitRequestRegistered(id);
    service.receiveAnswer(id, WS_CLIENT_ID, true, false, null);
    assertThat(future.get(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
    ArgumentCaptor<String> messages = ArgumentCaptor.forClass(String.class);
    verify(continuationService, atLeastOnce()).sendMessage(eq(USERNAME), eq(COMETD_CHANNEL), messages.capture());
    return messages.getAllValues().stream().filter(sent -> sent.contains(id) && sent.contains("APPROVAL_REQUEST")).findFirst().orElseThrow();
  }

  /**
   * The card tells whether it may offer "Always allow" and which limit, and
   * the answer event names the grant created.
   */
  @Test
  @SneakyThrows
  void grantableCardAdvertisesTheOfferAndTheAnswerNamesTheGrant() {
    McpToolGrantRequest grantRequest = grantRequest();
    McpToolGrantConstraint constraint = new McpToolGrantConstraint(McpToolGrantConstraint.EMAIL_DOMAIN_KIND, "example.com");
    McpToolGrantChoice choice = new McpToolGrantChoice(McpToolGrantScope.AGENT, 7, true);
    when(grantService.createGrant(grantRequest, choice, constraint)).thenReturn(McpToolGrant.builder()
                                                                                         .id(44L)
                                                                                         .ownerType(McpToolGrantOwnerType.USER)
                                                                                         .expiresAt(java.time.Instant.ofEpochMilli(1000))
                                                                                         .build());
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);
    when(grantService.getMaxDays()).thenReturn(14);

    Future<Boolean> future = cardCalls.submit(() -> service.requestApproval(REQUEST_ID,
                                                                            "conv",
                                                                            null,
                                                                            "sendEmail",
                                                                            "{}",
                                                                            USERNAME,
                                                                            grantRequest,
                                                                            true,
                                                                            constraint));
    awaitRequestRegistered(REQUEST_ID);
    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true, true, choice);
    assertThat(future.get(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

    ArgumentCaptor<String> messages = ArgumentCaptor.forClass(String.class);
    verify(continuationService, atLeastOnce()).sendMessage(eq(USERNAME), eq(COMETD_CHANNEL), messages.capture());
    assertThat(messages.getAllValues().get(0)).contains("\"grantable\":\"true\"")
                                              .contains("\"grantConstraintValue\":\"example.com\"")
                                              .contains("\"agentNameId\":\"agent-1\"")
                                              .contains("\"grantMaxDays\":\"14\"");
    assertThat(messages.getAllValues().get(1)).contains("\"grantId\":\"44\"")
                                              .contains("\"grantExpiresAt\":\"1000\"");
  }

  /**
   * Every step of a call whose acting identity is known names who acted, for
   * whom, through which agents (a JSON array) and on which trigger; a step
   * without one carries none of these keys, and the event's source stays the
   * subject.
   */
  @Test
  @SuppressWarnings("unchecked")
  void traceCarriesTheActingIdentity() {
    UserToolExecution execution = UserToolExecution.builder()
                                                   .id(REQUEST_ID)
                                                   .username(USERNAME)
                                                   .toolName("testTool")
                                                   .toolExecutionType(UserToolRequestType.TOOL_EXECUTION_START)
                                                   .startTime(System.currentTimeMillis())
                                                   .actorUserName(USERNAME)
                                                   .actorKind("USER")
                                                   .onBehalfOf(USERNAME)
                                                   .agentChain(List.of("COMPLETION", "A,B"))
                                                   .origin("CHAT")
                                                   .build();

    service.traceToolExecution(execution);
    service.traceToolExecution(UserToolExecution.builder()
                                                .id(REQUEST_ID)
                                                .username(USERNAME)
                                                .toolName("testTool")
                                                .toolExecutionType(UserToolRequestType.TOOL_EXECUTION_START)
                                                .startTime(System.currentTimeMillis())
                                                .build());

    ArgumentCaptor<Map<String, String>> events = ArgumentCaptor.forClass(Map.class);
    verify(listenerService, times(2)).broadcast(eq(AI_AGENT_TOOL_EXECUTION_EVENT), eq(USERNAME), events.capture());
    assertThat(events.getAllValues().get(0)).containsEntry("actorUserName", USERNAME)
                                            .containsEntry("actorKind", "USER")
                                            .containsEntry("onBehalfOf", USERNAME)
                                            .containsEntry("agentChain", "[\"COMPLETION\",\"A,B\"]")
                                            .containsEntry("origin", "CHAT");
    assertThat(events.getAllValues().get(1)).doesNotContainKeys("actorUserName", "actorKind", "onBehalfOf", "agentChain", "origin");
  }

  /**
   * T11: the card, its answer and its timeout carry the acting identity the
   * server resolved, so the drawer names who is about to act and for whom
   * without guessing; an agent acting as itself carries no person.
   */
  @Test
  @SneakyThrows
  void cardAnswerAndTimeoutCarryTheActingIdentity() {
    ActingIdentity actingIdentity = ActingIdentity.person(USERNAME, Origin.CHAT).withHop("COMPLETION").withHop("EMAIL_ASSISTANT");
    McpToolGrantRequest grantRequest = new McpToolGrantRequest("identity-card",
                                                               USERNAME,
                                                               "send_email",
                                                               "{}",
                                                               "EMAIL_ASSISTANT",
                                                               "conv",
                                                               "mcp-internal",
                                                               false,
                                                               actingIdentity);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    Future<Boolean> answered = cardCalls.submit(() -> service.requestApproval("identity-card",
                                                                              "conv",
                                                                              null,
                                                                              "sendEmail",
                                                                              "{}",
                                                                              USERNAME,
                                                                              grantRequest,
                                                                              false,
                                                                              null));
    awaitRequestRegistered("identity-card");
    service.receiveAnswer("identity-card", WS_CLIENT_ID, true);
    assertThat(answered.get(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
    letCardsExpire();
    assertThatThrownBy(() -> service.requestApproval("expired-identity-card", "conv", null, "sendEmail", "{}", USERNAME,
                                                     grantRequest, false, null)).isInstanceOf(UserToolTimeoutException.class);

    List<Map<String, String>> payloads = publishedEvents();
    assertThat(payloads).extracting(payload -> payload.get("type"))
                        .contains("APPROVAL_REQUEST", "APPROVAL_ANSWER", "APPROVAL_TIMEOUT");
    assertThat(payloads).allSatisfy(payload -> assertThat(payload).containsEntry("actorUserName", USERNAME)
                                                                  .containsEntry("actorKind", "USER")
                                                                  .containsEntry("onBehalfOf", USERNAME)
                                                                  .containsEntry("agentChain",
                                                                                 "[\"COMPLETION\",\"EMAIL_ASSISTANT\"]")
                                                                  .containsEntry("origin", "CHAT"));
  }

  /**
   * A card without a grant request never advertises "Always allow".
   */
  @Test
  @SneakyThrows
  void cardWithoutGrantRequestIsNotGrantable() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);
    Future<Boolean> future = cardCalls.submit(() -> service.requestApproval(REQUEST_ID,
                                                                            "conv",
                                                                            null,
                                                                            "tool",
                                                                            "{}",
                                                                            USERNAME,
                                                                            null,
                                                                            true,
                                                                            null));
    awaitRequestRegistered(REQUEST_ID);
    assertThat(getRequests().get(REQUEST_ID).isGrantable()).isFalse();
    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true);
    assertThat(future.get(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
  }

  /**
   * A slow grant store does not hold the card's lock: while one card's
   * "Always allow" grant is still being written, another pending card still
   * times out, since the timeout checker wakes each card under its lock.
   */
  @Test
  @SneakyThrows
  void aSlowGrantWriteDoesNotStopAnotherCardFromTimingOut() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);
    CountDownLatch writing = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    McpToolGrant grant = McpToolGrant.builder().id(12L).ownerType(McpToolGrantOwnerType.USER).build();
    when(grantService.createGrant(any(), any(), any())).thenAnswer(invocation -> {
      writing.countDown();
      release.await();
      return grant;
    });
    Future<Boolean> slow = cardCalls.submit(() -> service.requestApproval("slow",
                                                                          "conv",
                                                                          null,
                                                                          "send_email",
                                                                          "{}",
                                                                          USERNAME,
                                                                          grantRequest(),
                                                                          true,
                                                                          null));
    awaitRequestRegistered("slow");
    Future<Void> answer = cardCalls.submit(() -> {
      service.receiveAnswer("slow", WS_CLIENT_ID, true, true, new McpToolGrantChoice(McpToolGrantScope.TOOL, 7, false));
      return null;
    });
    try {
      assertThat(writing.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

      letCardsExpire();
      Future<Boolean> other = cardCalls.submit(() -> service.requestApproval("other",
                                                                             "conv",
                                                                             null,
                                                                             "send_email",
                                                                             "{}",
                                                                             USERNAME,
                                                                             null,
                                                                             false,
                                                                             null));
      assertThatThrownBy(() -> other.get(WAIT_SECONDS, TimeUnit.SECONDS)).hasCauseInstanceOf(UserToolTimeoutException.class);
    } finally {
      release.countDown();
    }
    answer.get(WAIT_SECONDS, TimeUnit.SECONDS);
    assertThat(slow.get(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
  }

  /**
   * An "Always allow" answer that reaches a card after its timeout, before the
   * checker has woken its waiter, creates no standing approval: the user was
   * told the call timed out. The test holds the card's lock, so the waiter
   * cannot leave while the answer is received, and the call still ends in a
   * timeout once the lock is released.
   */
  @Test
  @SneakyThrows
  void alwaysAnswerOnATimedOutCardCreatesNoGrant() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);
    Future<Boolean> call = cardCalls.submit(() -> service.requestApproval(REQUEST_ID,
                                                                          "conv",
                                                                          null,
                                                                          "send_email",
                                                                          "{}",
                                                                          USERNAME,
                                                                          grantRequest(),
                                                                          true,
                                                                          null));
    awaitRequestRegistered(REQUEST_ID);
    UserToolApprovalRequest request = getRequests().get(REQUEST_ID);
    UserToolApprovalAnswer answer = getAnswers().get(REQUEST_ID);
    synchronized (request) {
      letCardsExpire();
      while (!request.isTimedOut(shortTimeout)) {
        Thread.sleep(10);
      }
      service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true, true, new McpToolGrantChoice(McpToolGrantScope.TOOL, 7, false));

      assertThat(answer.isClaimed()).isFalse();
      assertThat(answer.isAnswered()).isFalse();
    }

    assertThatThrownBy(() -> call.get(WAIT_SECONDS, TimeUnit.SECONDS)).hasCauseInstanceOf(UserToolTimeoutException.class);
    verify(service, never()).createGrant(any(), any(), any());
    verify(grantService, never()).createGrant(any(), any(), any());
  }

  /**
   * The grant of an "Always allow" answer is created on the CometD thread,
   * which has no portal container bound: the method that creates it binds
   * one (the AspectJ-woven @ContainerTransactional), or the store's setting
   * reads and its row write would run without one.
   *
   * @throws NoSuchMethodException when the method is renamed
   */
  @Test
  void grantCreationBindsAContainer() throws NoSuchMethodException {
    java.lang.reflect.Method createGrant = McpToolApprovalService.class.getDeclaredMethod("createGrant",
                                                                                          String.class,
                                                                                          UserToolApprovalRequest.class,
                                                                                          McpToolGrantChoice.class);
    assertThat(createGrant.isAnnotationPresent(io.meeds.common.ContainerTransactional.class)).isTrue();
  }

  /**
   * D-11: a call from an outside AI app is recorded in the approval store
   * with the wait it gets, and the store's answer, false when the user
   * already waits on a call of that tool, is returned. Mutant: the store's
   * answer ignored.
   */
  @Test
  void recordOutsideChatApproval_recordsTheCallWithItsWait() {
    when(approvalStore.register(any())).thenReturn(true, false);

    assertThat(service.isOutsideChatApprovalAvailable()).isTrue();
    assertThat(service.recordOutsideChatApproval(REQUEST_ID, "save_skill", "{}", USERNAME, "outside-app")).isTrue();
    assertThat(service.recordOutsideChatApproval("request-2", "save_skill", "{}", USERNAME, "outside-app")).isFalse();

    verify(approvalStore).register(new McpToolWaitingApproval(REQUEST_ID, USERNAME, "save_skill", "{}", "outside-app", NO_EXPIRY));
  }

  /**
   * D-11: with no approval store installed, calls from outside AI apps can't
   * wait on the platform, and recording one is refused. Mutant: the
   * availability answering true.
   */
  @Test
  void outsideChatApproval_noStoreInstalled_unavailable() {
    Object installedStores = getField("approvalStores");
    @SuppressWarnings("unchecked")
    ObjectProvider<McpToolApprovalStore> noStore = mock(ObjectProvider.class);
    setField("approvalStores", noStore);
    try {
      assertThat(service.isOutsideChatApprovalAvailable()).isFalse();
      assertThatThrownBy(() -> service.recordOutsideChatApproval(REQUEST_ID, "save_skill", "{}", USERNAME, null))
        .isInstanceOf(IllegalStateException.class);
    } finally {
      setField("approvalStores", installedStores);
    }
  }

  /**
   * D-11: while a call waits for its approval on the platform, its request's
   * progress token gets a progress notification at each check, none missed:
   * the seconds waited, increasing and never above the seconds of the wait.
   * A call nobody answers is then expired, refused as timed out, and
   * forgotten by the store. Mutant: no progress sent, a check without one, or
   * the same progress each time.
   */
  @Test
  void awaitOutsideChatApproval_sendsIncreasingProgressWhileWaiting() {
    letCardsExpire();
    McpSyncServerExchange exchange = mock(McpSyncServerExchange.class);
    when(approvalStore.check(REQUEST_ID)).thenReturn(McpToolApprovalState.WAITING);
    when(approvalStore.expire(REQUEST_ID)).thenReturn(McpToolApprovalState.EXPIRED);
    ToolContext toolContext = new ToolContext(Map.of(TOOL_CONTEXT_MCP_EXCHANGE_KEY, exchange, TOOL_CONTEXT_PROGRESS_TOKEN_KEY, "p-1"));

    assertThatThrownBy(() -> service.awaitOutsideChatApproval(REQUEST_ID, toolContext, null)).isInstanceOf(UserToolTimeoutException.class);

    ArgumentCaptor<ProgressNotification> progress = ArgumentCaptor.forClass(ProgressNotification.class);
    verify(exchange, atLeastOnce()).progressNotification(progress.capture());
    List<ProgressNotification> sent = progress.getAllValues();
    assertThat(sent).hasSizeGreaterThanOrEqualTo(2);
    for (int i = 0; i < sent.size(); i++) {
      assertThat(sent.get(i).progressToken()).isEqualTo("p-1");
      assertThat(sent.get(i).total()).isEqualTo(0.2);
      assertThat(sent.get(i).message()).isEqualTo("Waiting for the user's approval on the platform");
      assertThat(sent.get(i).progress()).isGreaterThan(i == 0 ? 0 : sent.get(i - 1).progress());
      assertThat(sent.get(i).progress()).isLessThanOrEqualTo(0.2);
    }
    verify(approvalStore, times(sent.size())).check(REQUEST_ID);
    verify(approvalStore).expire(REQUEST_ID);
    verify(approvalStore).remove(REQUEST_ID);
  }

  /**
   * D-11: a thread interrupted during the wait does not get the call approved:
   * the wait ends with no answer, the call is expired and refused as timed
   * out, the interruption is kept for the caller, and the store forgets the
   * call. Mutant: an interrupted wait answering approved.
   */
  @Test
  void awaitOutsideChatApproval_interruptedWhileWaiting_doesNotApprove() {
    when(approvalStore.expire(REQUEST_ID)).thenReturn(McpToolApprovalState.EXPIRED);

    Thread.currentThread().interrupt();
    try {
      assertThatThrownBy(() -> service.awaitOutsideChatApproval(REQUEST_ID, null, null)).isInstanceOf(UserToolTimeoutException.class);
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted(); // NOSONAR clears the flag the code under test restored
    }

    verify(approvalStore, never()).check(any());
    verify(approvalStore).expire(REQUEST_ID);
    verify(approvalStore).remove(REQUEST_ID);
  }

  /**
   * D-11: with several approval stores installed, none is used: calls from
   * outside AI apps can't wait on the platform, recording one is refused, and
   * no store is asked anything. Mutant: the unique store looked up as the
   * available one.
   */
  @Test
  void outsideChatApproval_severalStoresInstalled_unavailable() {
    McpToolApprovalStore firstStore = mock(McpToolApprovalStore.class);
    McpToolApprovalStore secondStore = mock(McpToolApprovalStore.class);
    DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
    beanFactory.registerSingleton("firstApprovalStore", firstStore);
    beanFactory.registerSingleton("secondApprovalStore", secondStore);
    Object installedStores = getField("approvalStores");
    setField("approvalStores", beanFactory.getBeanProvider(McpToolApprovalStore.class));
    try {
      assertThat(service.isOutsideChatApprovalAvailable()).isFalse();
      assertThatThrownBy(() -> service.recordOutsideChatApproval(REQUEST_ID, "save_skill", "{}", USERNAME, null))
        .isInstanceOf(IllegalStateException.class);
      assertThatThrownBy(() -> service.awaitOutsideChatApproval(REQUEST_ID, null, null)).isInstanceOf(IllegalStateException.class);
    } finally {
      setField("approvalStores", installedStores);
    }

    verify(firstStore, never()).register(any());
    verify(secondStore, never()).register(any());
    verify(firstStore, never()).check(any());
    verify(secondStore, never()).check(any());
  }

  /**
   * D-11: the text of a call that expired unanswered names the place the store
   * says the user approves it, and names no place when the store gives none,
   * gives a blank one, or fails to tell. Mutant: the text ignoring the store's
   * place, or naming a place the store did not give.
   */
  @Test
  void awaitOutsideChatApproval_expired_namesThePlaceTheStoreGives() {
    letCardsExpire();
    when(approvalStore.check(REQUEST_ID)).thenReturn(McpToolApprovalState.WAITING);
    when(approvalStore.expire(REQUEST_ID)).thenReturn(McpToolApprovalState.EXPIRED);
    when(approvalStore.getApprovalPlace()).thenReturn("from your notifications or from the approvals drawer at /portal/approvals");

    assertThatThrownBy(() -> service.awaitOutsideChatApproval(REQUEST_ID, null, null)).isInstanceOf(UserToolTimeoutException.class)
                                                                                      .hasMessageContaining("not approved on the platform in time")
                                                                                      .hasMessageContaining("You approve such a call from your notifications or from the approvals drawer at /portal/approvals while it waits.");

    for (String noPlace : new String[] { null, "", "  " }) {
      when(approvalStore.getApprovalPlace()).thenReturn(noPlace);
      assertThatThrownBy(() -> service.awaitOutsideChatApproval(REQUEST_ID, null, null)).isInstanceOf(UserToolTimeoutException.class)
                                                                                        .hasMessageContaining("not approved on the platform in time")
                                                                                        .hasMessageNotContaining("You approve");
    }
    when(approvalStore.getApprovalPlace()).thenThrow(new IllegalStateException("store failure"));
    assertThatThrownBy(() -> service.awaitOutsideChatApproval(REQUEST_ID, null, null)).isInstanceOf(UserToolTimeoutException.class)
                                                                                      .hasMessageNotContaining("You approve");
  }

  /**
   * D-11: what runs before the wait runs once the call is recorded and before
   * the first check, and when it fails the store forgets the call, nothing is
   * checked, and the failure goes on: no call nobody waits on stays in the
   * store. Mutant: it running outside the scope that forgets the call.
   */
  @Test
  void awaitOutsideChatApproval_beforeWaitFails_forgetsTheCall() {
    IllegalStateException failure = new IllegalStateException("trace failed");

    assertThatThrownBy(() -> service.awaitOutsideChatApproval(REQUEST_ID, null, () -> {
      throw failure;
    })).isSameAs(failure);

    verify(approvalStore).remove(REQUEST_ID);
    verify(approvalStore, never()).check(any());
    verify(approvalStore, never()).expire(any());
  }

  /**
   * D-11: an answer given on the platform to a call from an outside AI app is
   * published as the chat card's answer is: an APPROVAL_ANSWER with the call's
   * id, tool, input, approver and answer, no conversation and no grant, to the
   * approver's channel and to the platform listeners, for an approval and for
   * a denial. Mutant: no answer published.
   */
  @Test
  @SuppressWarnings("unchecked")
  void traceOutsideChatApprovalAnswer_publishesTheAnswerAsTheCardDoes() {
    McpToolGrantRequest grantRequest = new McpToolGrantRequest(REQUEST_ID, USERNAME, "save_skill", "{\"name\":\"x\"}", "agent-1", null, "outside-app", false);

    service.traceOutsideChatApprovalAnswer(grantRequest, "saveSkill", USERNAME, true);
    service.traceOutsideChatApprovalAnswer(grantRequest, "saveSkill", USERNAME, false);

    ArgumentCaptor<Map<String, String>> events = ArgumentCaptor.forClass(Map.class);
    verify(listenerService, times(2)).broadcast(eq(AI_AGENT_TOOL_EXECUTION_EVENT), eq(USERNAME), events.capture());
    verify(continuationService, times(2)).sendMessage(eq(USERNAME), eq(COMETD_CHANNEL), any());
    List<Map<String, String>> payloads = events.getAllValues();
    assertThat(payloads).allSatisfy(payload -> assertThat(payload).containsEntry("id", REQUEST_ID)
                                                                  .containsEntry("type", "APPROVAL_ANSWER")
                                                                  .containsEntry("conversationId", "")
                                                                  .containsEntry("toolName", "saveSkill")
                                                                  .containsEntry("toolInput", "{\"name\":\"x\"}")
                                                                  .containsEntry("username", USERNAME)
                                                                  .doesNotContainKey("grantId"));
    assertThat(payloads).extracting(payload -> payload.get("approved")).containsExactly("true", "false");
  }

  /**
   * D-11: a request that carried no progress token gets no progress
   * notification while its call waits. Mutant: progress sent whatever the
   * request carried.
   */
  @Test
  void awaitOutsideChatApproval_withoutProgressToken_sendsNoProgress() {
    letCardsExpire();
    McpSyncServerExchange exchange = mock(McpSyncServerExchange.class);
    when(approvalStore.check(REQUEST_ID)).thenReturn(McpToolApprovalState.WAITING);
    when(approvalStore.expire(REQUEST_ID)).thenReturn(McpToolApprovalState.EXPIRED);

    ToolContext toolContext = new ToolContext(Map.of(TOOL_CONTEXT_MCP_EXCHANGE_KEY, exchange));

    assertThatThrownBy(() -> service.awaitOutsideChatApproval(REQUEST_ID, toolContext, null)).isInstanceOf(UserToolTimeoutException.class);

    verify(exchange, never()).progressNotification(any());
    verify(approvalStore, atLeastOnce()).check(REQUEST_ID);
  }

  /**
   * D-11: a call approved on the platform while it waits stops waiting and
   * runs: it is never expired, and the store forgets it once read. Mutant:
   * the answer read only at the end of the wait.
   */
  @Test
  void awaitOutsideChatApproval_approvedWhileWaiting_runsWithoutExpiring() {
    when(approvalStore.check(REQUEST_ID)).thenReturn(McpToolApprovalState.WAITING, McpToolApprovalState.APPROVED);

    assertThat(service.awaitOutsideChatApproval(REQUEST_ID, null, null)).isTrue();

    verify(approvalStore, times(2)).check(REQUEST_ID);
    verify(approvalStore, never()).expire(any());
    verify(approvalStore).remove(REQUEST_ID);
  }

  /**
   * D-11: a call denied on the platform doesn't run. Mutant: a denial read
   * as an approval.
   */
  @Test
  void awaitOutsideChatApproval_denied_doesNotRun() {
    when(approvalStore.check(REQUEST_ID)).thenReturn(McpToolApprovalState.DENIED);

    assertThat(service.awaitOutsideChatApproval(REQUEST_ID, null, null)).isFalse();

    verify(approvalStore, never()).expire(any());
    verify(approvalStore).remove(REQUEST_ID);
  }

  /**
   * D-11: answer and expiry are exclusive, and the call follows the final
   * state the store returns: an approval that reached the store just before
   * the expiry runs the call. Mutant: an expired wait always refused.
   */
  @Test
  void awaitOutsideChatApproval_answerBeforeTheExpiry_followsTheFinalState() {
    letCardsExpire();
    when(approvalStore.check(REQUEST_ID)).thenReturn(McpToolApprovalState.WAITING);
    when(approvalStore.expire(REQUEST_ID)).thenReturn(McpToolApprovalState.APPROVED);

    assertThat(service.awaitOutsideChatApproval(REQUEST_ID, null, null)).isTrue();

    verify(approvalStore).remove(REQUEST_ID);
  }

  /**
   * D-11: a store that fails to record a call refuses it with a fixed text,
   * never the store's own message. Mutant: the store's exception let through.
   */
  @Test
  void recordOutsideChatApproval_storeFailure_refusedWithAFixedText() {
    when(approvalStore.register(any())).thenThrow(new IllegalStateException("ORA-00001: unique constraint violated"));

    assertThatThrownBy(() -> service.recordOutsideChatApproval(REQUEST_ID, "save_skill", "{}", USERNAME, null))
      .isInstanceOf(ToolRefusalException.class)
      .hasMessageStartingWith("The call could not wait for the user's approval on the platform")
      .hasMessageNotContaining("ORA-00001");
  }

  /**
   * D-11: a check that fails counts as a check with no answer, so that the
   * call keeps waiting and runs once the next check reads the approval.
   * Mutant: a failed check ending the wait.
   */
  @Test
  void awaitOutsideChatApproval_checkFailure_keepsWaiting() {
    when(approvalStore.check(REQUEST_ID)).thenThrow(new IllegalStateException("connection reset"))
                                         .thenReturn(McpToolApprovalState.APPROVED);

    assertThat(service.awaitOutsideChatApproval(REQUEST_ID, null, null)).isTrue();

    verify(approvalStore, times(2)).check(REQUEST_ID);
    verify(approvalStore, never()).expire(any());
  }

  /**
   * D-11: a store that keeps failing leaves the expiry to settle the call; an
   * expiry that fails refuses it with a fixed text, never the store's own
   * message, and the store is still asked to forget it. Mutant: the store's
   * exception let through.
   */
  @Test
  void awaitOutsideChatApproval_expiryFailure_refusedWithAFixedText() {
    letCardsExpire();
    when(approvalStore.check(REQUEST_ID)).thenThrow(new IllegalStateException("connection reset"));
    when(approvalStore.expire(REQUEST_ID)).thenThrow(new IllegalStateException("connection refused"));

    assertThatThrownBy(() -> service.awaitOutsideChatApproval(REQUEST_ID, null, null))
      .isInstanceOf(ToolRefusalException.class)
      .hasMessageStartingWith("The call could not wait for the user's approval on the platform")
      .hasMessageNotContaining("connection");
    verify(approvalStore).remove(REQUEST_ID);
  }

  /**
   * D-11: an expiry the store answers with no state is a call whose time is
   * up: it is refused as timed out, never with an error of its own, and the
   * store is still asked to forget it. Mutant: the null state let through to
   * the switch, which fails with a NullPointerException.
   */
  @Test
  void awaitOutsideChatApproval_expiryWithoutState_timesOut() {
    letCardsExpire();
    when(approvalStore.check(REQUEST_ID)).thenReturn(McpToolApprovalState.WAITING);
    when(approvalStore.expire(REQUEST_ID)).thenReturn(null);

    assertThatThrownBy(() -> service.awaitOutsideChatApproval(REQUEST_ID, null, null)).isInstanceOf(UserToolTimeoutException.class);
    verify(approvalStore).remove(REQUEST_ID);
  }

  /**
   * D-11: a store that fails to forget an approved call doesn't change its
   * outcome: the call still runs. Mutant: the failure let through, which
   * fails an approved call.
   */
  @Test
  void awaitOutsideChatApproval_removeFailure_keepsTheOutcome() {
    when(approvalStore.check(REQUEST_ID)).thenReturn(McpToolApprovalState.APPROVED);
    doThrow(new IllegalStateException("connection reset")).when(approvalStore).remove(REQUEST_ID);

    assertThat(service.awaitOutsideChatApproval(REQUEST_ID, null, null)).isTrue();
  }

  /**
   * @return a pending call as the gate would resolve it
   */
  private McpToolGrantRequest grantRequest() {
    return new McpToolGrantRequest(REQUEST_ID, USERNAME, "send_email", "{}", "agent-1", "conv", "mcp-internal", false);
  }

  private UserToolApprovalRequest putRequestAndAnswer(String id, String username) {
    UserToolApprovalRequest request = new UserToolApprovalRequest(username);
    UserToolApprovalAnswer answer = new UserToolApprovalAnswer(username);

    getRequests().put(id, request);
    getAnswers().put(id, answer);

    return request;
  }

  @SuppressWarnings("unchecked")
  private Map<String, UserToolApprovalRequest> getRequests() {
    return (Map<String, UserToolApprovalRequest>) getField("userRequests");
  }

  @SuppressWarnings("unchecked")
  private Map<String, UserToolApprovalAnswer> getAnswers() {
    return (Map<String, UserToolApprovalAnswer>) getField("userAnswers");
  }

  @SneakyThrows
  private void setField(String name, Object value) {
    Field field = McpToolApprovalService.class.getDeclaredField(name);
    field.setAccessible(true); // NOSONAR
    field.set(service, value); // NOSONAR
  }

  @SneakyThrows
  private Object getField(String name) {
    Field field = McpToolApprovalService.class.getDeclaredField(name);
    field.setAccessible(true); // NOSONAR
    return field.get(service);
  }

  /**
   * Waits until a card can be answered: the service records its request, then
   * its answer.
   */
  @SneakyThrows
  private void awaitRequestRegistered(String id) {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
    while (!getRequests().containsKey(id) || !getAnswers().containsKey(id)) {
      if (System.nanoTime() > deadline) {
        throw new AssertionError("Approval request was not registered");
      }
      Thread.sleep(10);
    }
  }

  /**
   * Cards expire after the configured short timeout from now on.
   */
  private void letCardsExpire() {
    setField("timeout", shortTimeout);
  }

  /**
   * @return the messages sent to the user, in order
   */
  private List<String> publishedMessages() {
    ArgumentCaptor<String> messages = ArgumentCaptor.forClass(String.class);
    verify(continuationService, atLeastOnce()).sendMessage(eq(USERNAME), eq(COMETD_CHANNEL), messages.capture());
    return messages.getAllValues();
  }

  /**
   * @return the listener events of the cards, in order
   */
  @SuppressWarnings("unchecked")
  private List<Map<String, String>> publishedEvents() {
    ArgumentCaptor<Map<String, String>> events = ArgumentCaptor.forClass(Map.class);
    verify(listenerService, atLeastOnce()).broadcast(eq(AI_AGENT_TOOL_EXECUTION_EVENT), eq(USERNAME), events.capture());
    return events.getAllValues();
  }

  /**
   * An approval card waits 5 minutes before it expires by default
   * (EXO-91527); this class overrides the property, so the default is read
   * from the field's annotation. Mutant: the default set back to 120000.
   *
   * @throws Exception when the field is missing
   */
  @Test
  void timeout_defaultsToFiveMinutes() throws Exception {
    assertThat(McpToolApprovalService.class.getDeclaredField("timeout").getAnnotation(Value.class).value())
      .isEqualTo("${meeds.mcp.tool.userApproval.timeout:300000}");
  }

  @Test
  void isExportedToTheOtherWebapps() {
    // the bridge exports @Service beans only: a @Component stays unseen by EVA
    assertTrue(McpToolApprovalService.class.isAnnotationPresent(org.springframework.stereotype.Service.class));
  }

  /**
   * A step names the answer its turn answers again, as its own call says, and
   * names none outside a retried turn. Mutant: the number left out.
   */
  @Test
  @SneakyThrows
  void aStepNamesTheAnswerItsTurnAnswersAgain() {
    UserToolExecution execution = UserToolExecution.builder()
                                                   .id(REQUEST_ID)
                                                   .conversationId("conv")
                                                   .username(USERNAME)
                                                   .toolName("tool")
                                                   .toolExecutionType(UserToolRequestType.TOOL_EXECUTION_FINISHED)
                                                   .completed(true)
                                                   .build();
    service.traceToolExecution(execution);
    try (MockedStatic<McpToolUtils> utils = mockStatic(McpToolUtils.class, CALLS_REAL_METHODS)) {
      utils.when(McpToolUtils::getCurrentRetryMessageId).thenReturn(12L);
      service.traceToolExecution(execution);
    }

    ArgumentCaptor<Map<String, String>> events = ArgumentCaptor.forClass(Map.class);
    verify(listenerService, times(2)).broadcast(eq(AI_AGENT_TOOL_EXECUTION_EVENT), eq(USERNAME), events.capture());
    assertThat(events.getAllValues()).extracting(payload -> payload.get(AI_AGENT_TOOL_RETRY_MESSAGE_ID_PARAM))
                                     .containsExactly(null, "12");
  }

  /**
   * A card, its answer and its end name the answer their turn answers again:
   * each is stored by the call's own number. Mutants: the number left out of
   * the request, of the answer, of the end.
   *
   * @param approved whether the card is answered, not left to expire
   */
  @ParameterizedTest
  @ValueSource(booleans = { true, false })
  @SneakyThrows
  void aCardNamesTheAnswerItsTurnAnswersAgain(boolean approved) {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);
    Future<?> call = cardCalls.submit(() -> {
      // the mock is the thread's own: the card waits on the call's thread
      try (MockedStatic<McpToolUtils> utils = mockStatic(McpToolUtils.class, CALLS_REAL_METHODS)) {
        utils.when(McpToolUtils::getCurrentRetryMessageId).thenReturn(12L);
        return service.requestApproval(REQUEST_ID, "conv", "tool", "{}", USERNAME);
      }
    });
    awaitRequestRegistered(REQUEST_ID);
    if (approved) {
      service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true);
      call.get(WAIT_SECONDS, TimeUnit.SECONDS);
    } else {
      letCardsExpire();
      assertThatThrownBy(() -> call.get(WAIT_SECONDS, TimeUnit.SECONDS)).hasCauseInstanceOf(UserToolTimeoutException.class);
    }

    ArgumentCaptor<Map<String, String>> events = ArgumentCaptor.forClass(Map.class);
    verify(listenerService, times(2)).broadcast(eq(AI_AGENT_TOOL_EXECUTION_EVENT), eq(USERNAME), events.capture());
    assertThat(events.getAllValues()).extracting(payload -> payload.get("type"))
                                     .containsExactly("APPROVAL_REQUEST", approved ? "APPROVAL_ANSWER" : "APPROVAL_TIMEOUT");
    assertThat(events.getAllValues()).extracting(payload -> payload.get(AI_AGENT_TOOL_RETRY_MESSAGE_ID_PARAM)).containsOnly("12");
  }

  /**
   * A step names its turn to the listeners, never to the pages: one that did
   * not start the turn would take the step for an earlier turn's. Mutants: the
   * turn left out of the event; the turn sent to the pages.
   */
  @Test
  @SneakyThrows
  void aStepNamesItsTurnToTheListenersOnly() {
    UserToolExecution execution = UserToolExecution.builder()
                                                   .id(REQUEST_ID)
                                                   .conversationId("conv")
                                                   .username(USERNAME)
                                                   .toolName("tool")
                                                   .toolExecutionType(UserToolRequestType.TOOL_EXECUTION_FINISHED)
                                                   .completed(true)
                                                   .build();
    try (MockedStatic<McpToolUtils> utils = mockStatic(McpToolUtils.class, CALLS_REAL_METHODS)) {
      utils.when(McpToolUtils::getCurrentTurnId).thenReturn("turn-7");
      service.traceToolExecution(execution);
    }

    ArgumentCaptor<Map<String, String>> event = ArgumentCaptor.forClass(Map.class);
    verify(listenerService).broadcast(eq(AI_AGENT_TOOL_EXECUTION_EVENT), eq(USERNAME), event.capture());
    assertThat(event.getValue()).containsEntry(AI_AGENT_TOOL_TURN_ID_PARAM, "turn-7");
    ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
    verify(continuationService).sendMessage(eq(USERNAME), any(), sent.capture());
    assertThat(sent.getValue()).doesNotContain(AI_AGENT_TOOL_TURN_ID_PARAM);
  }

}
