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
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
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
import io.meeds.mcp.server.model.UserToolTimeoutException;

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

}
