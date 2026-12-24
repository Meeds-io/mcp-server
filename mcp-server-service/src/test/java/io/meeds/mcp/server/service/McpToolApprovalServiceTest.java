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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_AGENT_NAME_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_APPROVED_BY_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_APPROVED_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_PROPOSAL_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_RUN_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_EXECUTION_EVENT;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_INPUT_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.ARGUMENTS_TOO_LARGE_NOTE;
import static io.meeds.mcp.server.util.McpToolUtils.MAX_PUBLISHED_INPUT_LENGTH;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_TURN_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.MAX_TURN_ID_LENGTH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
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
import org.mockito.ArgumentCaptor;
import org.mortbay.cometd.continuation.EXoContinuationBayeux;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.ws.frameworks.cometd.ContinuationService;

import io.meeds.mcp.server.constant.McpToolGrantOwnerType;
import io.meeds.mcp.server.constant.McpToolGrantScope;
import io.meeds.mcp.server.constant.Origin;
import io.meeds.mcp.server.constant.UserToolRequestType;
import io.meeds.mcp.server.model.ActingIdentity;
import io.meeds.mcp.server.model.McpToolGrant;
import io.meeds.mcp.server.model.McpToolGrantChoice;
import io.meeds.mcp.server.model.McpToolGrantConstraint;
import io.meeds.mcp.server.model.McpToolGrantRequest;
import io.meeds.mcp.server.model.UserToolApprovalAnswer;
import io.meeds.mcp.server.model.UserToolApprovalRequest;
import io.meeds.mcp.server.model.UserToolExecution;
import io.meeds.mcp.server.model.UserToolKeptException;
import io.meeds.mcp.server.model.UserToolTimeoutException;

import lombok.SneakyThrows;

@SpringBootTest(classes = McpToolApprovalService.class, properties = {
  "meeds.mcp.tool.userApproval.timeout=200",
  "meeds.mcp.tool.userApproval.timeoutCheckInterval=50"
})
@Timeout(value = 5, unit = TimeUnit.SECONDS)
class McpToolApprovalServiceTest {

  private static final String            USERNAME     = "root";

  private static final String            WS_CLIENT_ID = "ws-client-id";

  private static final String            REQUEST_ID   = "request-id";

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
    service.init();
  }

  @AfterEach
  void tearDown() {
    service.shutdown();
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

    Future<Boolean> future = CompletableFuture.supplyAsync(() -> service.requestApproval(REQUEST_ID,
                                                                                         "conv",
                                                                                         "tool",
                                                                                         "{}",
                                                                                         USERNAME));
    awaitRequestRegistered(REQUEST_ID);
    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true);
    assertThat(future.get(1, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  @SneakyThrows
  void requestApprovalThrowsOnTimeout() {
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
    assertThatThrownBy(() -> future.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(UserToolKeptException.class);
  }

  @Test
  @SneakyThrows
  void requestApprovalWithoutConversationTimesOutInsteadOfFailing() {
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

    Future<Boolean> future = CompletableFuture.supplyAsync(() -> service.requestApproval(REQUEST_ID,
                                                                                         null,
                                                                                         "tool",
                                                                                         "{}",
                                                                                         USERNAME));
    awaitRequestRegistered(REQUEST_ID);
    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, false);
    assertThat(future.get(1, TimeUnit.SECONDS)).isFalse();
  }

  /**
   * The card carries the chat turn that started the call, and the decision is
   * the answer's, never the turn id's.
   */
  @Test
  @SneakyThrows
  void requestApprovalPublishesTheTurnIdOnTheCard() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    Future<Boolean> future = CompletableFuture.supplyAsync(() -> service.requestApproval(REQUEST_ID,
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

    assertThat(future.get(1, TimeUnit.SECONDS)).isFalse();
    assertThat(publishedApprovalRequest()).contains("\"" + AI_AGENT_TOOL_TURN_ID_PARAM + "\":\"turn-7\"");
  }

  @Test
  @SneakyThrows
  void requestApprovalDecisionIsTheSameWithoutATurnId() {
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    Future<Boolean> future = CompletableFuture.supplyAsync(() -> service.requestApproval(REQUEST_ID,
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

    assertThat(future.get(1, TimeUnit.SECONDS)).isTrue();
    assertThat(publishedApprovalRequest()).doesNotContain("\"" + AI_AGENT_TOOL_TURN_ID_PARAM + "\"");
  }

  @Test
  void requestApprovalOmitsABlankTurnId() {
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
    McpToolGrantRequest grantRequest = new McpToolGrantRequest(REQUEST_ID, USERNAME, "upload", input, "agent-1", "conv", "mcp-internal", false);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    Future<Boolean> answered = CompletableFuture.supplyAsync(() -> service.requestApproval(REQUEST_ID,
                                                                                           "conv",
                                                                                           "turn-1",
                                                                                           "upload",
                                                                                           input,
                                                                                           USERNAME,
                                                                                           grantRequest,
                                                                                           false,
                                                                                           null));
    awaitRequestRegistered(REQUEST_ID);
    assertThat(getRequests().get(REQUEST_ID).getGrantRequest().toolInput()).isEqualTo(input);
    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true);
    assertThat(answered.get(1, TimeUnit.SECONDS)).isTrue();
    assertThatThrownBy(() -> service.requestApproval("timed-out", "conv", "turn-1", "upload", input, USERNAME, grantRequest, false, null))
                                                                                                                                         .isInstanceOf(UserToolTimeoutException.class);
    service.traceToolExecution(UserToolExecution.builder()
                                                .id(REQUEST_ID)
                                                .username(USERNAME)
                                                .toolName("upload")
                                                .toolInput(input)
                                                .toolExecutionType(UserToolRequestType.TOOL_EXECUTION_START)
                                                .startTime(System.currentTimeMillis())
                                                .build());

    ArgumentCaptor<String> messages = ArgumentCaptor.forClass(String.class);
    verify(continuationService, atLeastOnce()).sendMessage(eq(USERNAME), eq(COMETD_CHANNEL), messages.capture());
    assertThat(messages.getAllValues()).hasSize(5)
                                       .allSatisfy(message -> assertThat(message).contains("[image, 2.0 MB]")
                                                                                 .hasSizeLessThan(2_000));
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, String>> events = ArgumentCaptor.forClass(Map.class);
    verify(listenerService, atLeastOnce()).broadcast(eq(AI_AGENT_TOOL_EXECUTION_EVENT), eq(USERNAME), events.capture());
    assertThat(events.getAllValues()).hasSize(5)
                                     .allSatisfy(event -> assertThat(event.get(AI_AGENT_TOOL_INPUT_PARAM)).contains("[image, 2.0 MB]")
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

    Future<Boolean> future = CompletableFuture.supplyAsync(() -> service.requestApproval(REQUEST_ID,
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
    assertThat(future.get(1, TimeUnit.SECONDS)).isTrue();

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
  @SuppressWarnings("unchecked")
  void cardAnswerAndTimeoutCarryTheActingIdentity() {
    ActingIdentity actingIdentity = ActingIdentity.person(USERNAME, Origin.CHAT).withHop("COMPLETION").withHop("EMAIL_ASSISTANT");
    McpToolGrantRequest grantRequest = new McpToolGrantRequest(REQUEST_ID,
                                                               USERNAME,
                                                               "send_email",
                                                               "{}",
                                                               "EMAIL_ASSISTANT",
                                                               "conv",
                                                               "mcp-internal",
                                                               false,
                                                               actingIdentity);
    when(continuationBayeux.isSubscribed(USERNAME, WS_CLIENT_ID)).thenReturn(true);

    Future<Boolean> answered = CompletableFuture.supplyAsync(() -> service.requestApproval(REQUEST_ID,
                                                                                           "conv",
                                                                                           null,
                                                                                           "sendEmail",
                                                                                           "{}",
                                                                                           USERNAME,
                                                                                           grantRequest,
                                                                                           false,
                                                                                           null));
    awaitRequestRegistered(REQUEST_ID);
    service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true);
    assertThat(answered.get(1, TimeUnit.SECONDS)).isTrue();
    assertThatThrownBy(() -> service.requestApproval("timed-out", "conv", null, "sendEmail", "{}", USERNAME, grantRequest, false, null))
                                                                                                                              .isInstanceOf(UserToolTimeoutException.class);

    ArgumentCaptor<Map<String, String>> events = ArgumentCaptor.forClass(Map.class);
    verify(listenerService, atLeastOnce()).broadcast(eq(AI_AGENT_TOOL_EXECUTION_EVENT), eq(USERNAME), events.capture());
    List<Map<String, String>> payloads = events.getAllValues();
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
    Future<Boolean> future = CompletableFuture.supplyAsync(() -> service.requestApproval(REQUEST_ID,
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
    assertThat(future.get(1, TimeUnit.SECONDS)).isTrue();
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
    Future<Boolean> slow = CompletableFuture.supplyAsync(() -> service.requestApproval("slow",
                                                                                       "conv",
                                                                                       null,
                                                                                       "send_email",
                                                                                       "{}",
                                                                                       USERNAME,
                                                                                       grantRequest(),
                                                                                       true,
                                                                                       null));
    awaitRequestRegistered("slow");
    CompletableFuture<Void> answer = CompletableFuture.runAsync(() -> {
      try {
        service.receiveAnswer("slow", WS_CLIENT_ID, true, true, new McpToolGrantChoice(McpToolGrantScope.TOOL, 7, false));
      } catch (IllegalAccessException e) {
        throw new IllegalStateException(e);
      }
    });
    assertThat(writing.await(1, TimeUnit.SECONDS)).isTrue();

    Future<Boolean> other = CompletableFuture.supplyAsync(() -> service.requestApproval("other",
                                                                                        "conv",
                                                                                        null,
                                                                                        "send_email",
                                                                                        "{}",
                                                                                        USERNAME,
                                                                                        null,
                                                                                        false,
                                                                                        null));
    assertThatThrownBy(() -> other.get(2, TimeUnit.SECONDS)).hasCauseInstanceOf(UserToolTimeoutException.class);

    release.countDown();
    answer.get(1, TimeUnit.SECONDS);
    assertThat(slow.get(1, TimeUnit.SECONDS)).isTrue();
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
    Future<Boolean> call = CompletableFuture.supplyAsync(() -> service.requestApproval(REQUEST_ID,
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
      while (!request.isTimedOut((long) getField("timeout"))) {
        Thread.sleep(10);
      }
      service.receiveAnswer(REQUEST_ID, WS_CLIENT_ID, true, true, new McpToolGrantChoice(McpToolGrantScope.TOOL, 7, false));

      assertThat(answer.isClaimed()).isFalse();
      assertThat(answer.isAnswered()).isFalse();
    }

    assertThatThrownBy(() -> call.get(2, TimeUnit.SECONDS)).hasCauseInstanceOf(UserToolTimeoutException.class);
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

  @SneakyThrows
  private void awaitRequestRegistered(String id) {
    long deadline = System.currentTimeMillis() + 1000;
    while (!getRequests().containsKey(id)) {
      if (System.currentTimeMillis() > deadline) {
        throw new AssertionError("Approval request was not registered");
      }
      Thread.sleep(50);
    }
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

}
