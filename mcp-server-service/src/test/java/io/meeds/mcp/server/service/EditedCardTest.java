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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import org.cometd.bayeux.server.ServerChannel;
import org.cometd.bayeux.server.ServerMessage;
import org.cometd.bayeux.server.ServerSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mortbay.cometd.continuation.EXoContinuationBayeux;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2TokenIntrospectionClaimNames;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.ws.frameworks.cometd.ContinuationService;

import io.meeds.mcp.server.constant.UserToolRequestType;
import io.meeds.mcp.server.model.McpToolGrantRequest;
import io.meeds.mcp.server.model.UserToolApprovalAnswer;
import io.meeds.mcp.server.model.UserToolApprovalRequest;
import io.meeds.mcp.server.model.UserToolApprovalRequest.Ending;
import io.meeds.mcp.server.model.UserToolDeniedException;
import io.meeds.mcp.server.model.UserToolKeptException;
import io.meeds.mcp.server.model.UserToolExecution;
import io.meeds.mcp.server.model.UserToolStoppedException;
import io.meeds.mcp.server.model.UserToolTimeoutException;
import io.meeds.mcp.server.service.McpToolApprovalService.ShownCall;
import io.meeds.mcp.server.util.McpToolUtils;
import io.meeds.social.util.JsonUtils;

/**
 * The text of a waiting card is edited (EXO-98632): one end, one text, and its
 * pages receive its edits in order, its end last.
 */
@ExtendWith(MockitoExtension.class)
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class EditedCardTest {

  private static final String       USERNAME     = "john";

  private static final String       CLIENT       = "ws-client-id";

  private static final String       ID           = "card-1";

  private static final String       CONVERSATION = "conv-1";

  private static final String       TURN         = "turn-1";

  private static final String       FIRST        = "{\"text\":\"first\"}";

  private static final String       PROPOSED     = "{\"text\":\"as made\"}";

  private static final String       SECOND       = "{\"text\":\"second\"}";

  private static final String       THIRD        = "{\"text\":\"third\"}";

  @Mock
  private ContinuationService       continuationService;

  @Mock
  private EXoContinuationBayeux     continuationBayeux;

  @Mock
  private ListenerService           listenerService;

  @Mock
  private McpToolGrantService       grantService;

  private final List<Map<?, ?>>     sent         = new CopyOnWriteArrayList<>();

  /** The call each approved card lets run. */
  private final Map<String, String> approved     = new ConcurrentHashMap<>();

  /** The last text told for each edited card. */
  private final Map<String, String> edited       = new ConcurrentHashMap<>();

  /** Whether the request is traced before its card, as a tool call does. */
  private volatile boolean          traced;

  private ExecutorService           threads      = Executors.newCachedThreadPool();

  private McpToolApprovalService    service;

  @BeforeEach
  void setUp() {
    start(300000L);
    lenient().when(continuationBayeux.isSubscribed(USERNAME, CLIENT)).thenReturn(true);
    lenient().doAnswer(invocation -> {
      sent.add(JsonUtils.fromJsonString(invocation.getArgument(2), Map.class));
      return null;
    }).when(continuationService).sendMessage(anyString(), anyString(), anyString());
  }

  @AfterEach
  void tearDown() {
    service.shutdown();
    threads.shutdownNow();
  }

  @Test
  void theYesToTheShownTextApprovesIt() throws Exception {
    CompletableFuture<Boolean> call = card(ID);
    assertEquals(OptionalInt.of(1), service.editCard(ID, USERNAME, 0, SECOND));
    page("answer:card-1:edited:1");
    assertTrue(call.get(10, TimeUnit.SECONDS));
    assertEquals(List.of("APPROVAL_REQUEST/null", "APPROVAL_REQUEST/1", "APPROVAL_ANSWER/1"), steps(ID));
    assertEquals(SECOND, last().get("toolInput"));
    assertEquals("true", last().get("approved"));
    assertEquals(PROPOSED, last().get("proposedInput"));
    assertEquals(SECOND, approved.get(ID));
    assertEquals(SECOND, edited.get(ID));
  }

  /**
   * A page asks for the card's text at the first message that names it, and only
   * then. Mutant: the request traced before the card is registered.
   */
  @Test
  void theTextCanBeReadFromTheFirstMessageOfTheCard() throws Exception {
    List<Boolean> readable = new CopyOnWriteArrayList<>();
    doAnswer(invocation -> {
      readable.add(service.getShownCall(ID, USERNAME) != null);
      sent.add(JsonUtils.fromJsonString(invocation.getArgument(2), Map.class));
      return null;
    }).when(continuationService).sendMessage(anyString(), anyString(), anyString());
    traced = true;
    CompletableFuture<Boolean> call = card(ID,
                                            TURN,
                                            new McpToolGrantRequest(ID, USERNAME, "send_email", FIRST, null, CONVERSATION, null, false));
    awaitSteps(2);
    assertEquals(List.of(true, true), readable);
    page("answer:card-1:true");
    assertTrue(call.get(10, TimeUnit.SECONDS));
  }

  /** An edit made between the trace and the card is the last text sent. */
  @Test
  void anEditMadeAtTheFirstMessageWaitsForTheCard() throws Exception {
    List<CompletableFuture<OptionalInt>> edits = new CopyOnWriteArrayList<>();
    doAnswer(invocation -> {
      if (edits.isEmpty()) {
        edits.add(CompletableFuture.supplyAsync(() -> service.editCard(ID, USERNAME, 0, SECOND), threads));
        Thread.sleep(200);
      }
      return null;
    }).when(listenerService).broadcast(any(), any(), any());
    traced = true;
    CompletableFuture<Boolean> call = card(ID);
    awaitSteps(3);
    assertEquals(OptionalInt.of(1), edits.getFirst().get(10, TimeUnit.SECONDS));
    assertEquals(List.of("APPROVAL_REQUEST/null", "APPROVAL_REQUEST/null", "APPROVAL_REQUEST/1"), steps(ID));
    page("answer:card-1:edited:1");
    assertTrue(call.get(10, TimeUnit.SECONDS));
    assertEquals(SECOND, approved.get(ID));
  }

  /** Mutant: the request traced before the stop is looked for. */
  @Test
  void aCallAlreadyStoppedTracesNoRequest() {
    service.stopCards(USERNAME, CONVERSATION, TURN);
    AtomicBoolean asked = new AtomicBoolean();
    assertThrows(UserToolStoppedException.class, () -> ask(() -> asked.set(true)));
    assertFalse(asked.get());
    assertTrue(requests().isEmpty());
  }

  /** Mutant: the card of a call stopped during its trace sent all the same. */
  @Test
  void aCallStoppedWhileItsRequestIsTracedSendsNoCard() {
    assertThrows(UserToolStoppedException.class, () -> ask(() -> service.stopCards(USERNAME, CONVERSATION, TURN)));
    assertEquals(List.of("APPROVAL_STOPPED/null"), steps(ID));
    assertTrue(requests().isEmpty());
  }

  @Test
  void anEditedCardOffersNoStandingApproval() {
    card(ID);
    service.editCard(ID, USERNAME, 0, SECOND);
    assertEquals("false", last().get("grantable"));
    page("answer:card-1:false");
  }

  /** Every answer a page may still repeat once the first text came back. */
  @ParameterizedTest
  @ValueSource(strings = { "true", "always:TOOL:30:ANY", "items:1", "keep", "edited:0", "edited:1", "keep:1", "edited:3" })
  void anAnswerToAnOlderTextDoesNothingAndTheCardIsSentAgainOnce(String answer) throws Exception {
    CompletableFuture<Boolean> call = card(ID);
    service.editCard(ID, USERNAME, 0, SECOND);
    service.editCard(ID, USERNAME, 1, FIRST);
    sent.clear();
    for (int i = 0; i < 5; i++) {
      page("answer:card-1:" + answer);
    }
    assertFalse(call.isDone());
    verify(grantService, never()).createGrant(any(), any(), any());
    assertEquals(List.of("APPROVAL_REQUEST/2"), steps(ID));
    assertEquals("true", last().get("answerOutdated"));
    // a page that waits for its confirmation leaves a resent card aside
    assertNull(last().get("resent"));
    assertEquals(FIRST, last().get("toolInput"));
    // another page of the same user is told too
    when(continuationBayeux.isSubscribed(USERNAME, "other-page")).thenReturn(true);
    page("answer:card-1:" + answer, "other-page");
    assertEquals(List.of("APPROVAL_REQUEST/2", "APPROVAL_REQUEST/2"), steps(ID));
    page("answer:card-1:edited:2");
    assertTrue(call.get(10, TimeUnit.SECONDS));
  }

  @ParameterizedTest
  @ValueSource(strings = { "edited:x", "edited", "edited:0:1", "edited:99999999999", "edited:-1", "keep:x" })
  void anAnswerThatCannotBeReadDoesNothing(String answer) throws Exception {
    CompletableFuture<Boolean> call = card(ID);
    page("answer:card-1:" + answer);
    assertFalse(call.isDone());
    assertEquals(1, sent.size());
    page("answer:card-1:true");
    assertTrue(call.get(10, TimeUnit.SECONDS));
  }

  /** The listeners hold the details a page asks for once it knows the edit. */
  @Test
  void theListenersKnowAnEditBeforeThePages() throws Exception {
    card(ID);
    List<Integer> sentWhenTold = new CopyOnWriteArrayList<>();
    doAnswer(invocation -> sentWhenTold.add(sent.size())).when(listenerService).broadcast(any(), any(), any());
    service.editCard(ID, USERNAME, 0, SECOND);
    assertEquals(List.of(1), sentWhenTold);
    assertEquals(2, sent.size());
    page("answer:card-1:false");
  }

  @Test
  void anEditCountsAndIsToldToTheOthersWhenOneCannotBeReached() throws Exception {
    CompletableFuture<Boolean> call = card(ID);
    doThrow(new NoSuchMethodError("another add-on is older")).when(listenerService).broadcast(any(), any(), any());
    assertEquals(OptionalInt.of(1), service.editCard(ID, USERNAME, 0, SECOND));
    assertEquals("1", last().get("revision"));
    reset(listenerService);
    doThrow(new IllegalStateException("no channel")).when(continuationService).sendMessage(anyString(), anyString(), anyString());
    assertEquals(OptionalInt.of(2), service.editCard(ID, USERNAME, 1, THIRD));
    verify(listenerService).broadcast(any(), any(), any());
    doAnswer(invocation -> null).when(continuationService).sendMessage(anyString(), anyString(), anyString());
    page("answer:card-1:edited:2");
    assertTrue(call.get(10, TimeUnit.SECONDS));
    assertEquals(THIRD, approved.get(ID));
  }

  @Test
  void anEditGivesTheCardNoMoreTime() {
    card(ID);
    long start = requests().get(ID).getStart();
    service.editCard(ID, USERNAME, 0, SECOND);
    service.editCard(ID, USERNAME, 1, THIRD);
    assertEquals(start, requests().get(ID).getStart());
    assertEquals(String.valueOf(start + 300000L), last().get("waitsUntil"));
    page("answer:card-1:false");
  }

  @Test
  void aCardNobodyEditedStaysAsItWas() throws Exception {
    CompletableFuture<Boolean> call = card(ID);
    page("answer:card-1:true");
    assertTrue(call.get(10, TimeUnit.SECONDS));
    assertEquals(FIRST, approved.get(ID));
    assertTrue(edited.isEmpty());
    assertTrue(sent.stream().noneMatch(m -> m.containsKey("revision") || m.containsKey("proposedInput")));
  }

  @Test
  void aCardWithNoTextToEditTakesNoEdit() throws Exception {
    CompletableFuture<Boolean> call = CompletableFuture.supplyAsync(() -> service.requestApproval(ID,
                                                                                                  CONVERSATION,
                                                                                                  "tool",
                                                                                                  FIRST,
                                                                                                  USERNAME),
                                                                    threads);
    awaitSent(ID);
    assertEquals(OptionalInt.empty(), service.editCard(ID, USERNAME, 0, SECOND));
    page("answer:card-1:true");
    assertTrue(call.get(10, TimeUnit.SECONDS));
  }

  @Test
  void aNoNeedsNoRevision() throws Exception {
    CompletableFuture<Boolean> call = card(ID);
    service.editCard(ID, USERNAME, 0, SECOND);
    page("answer:card-1:false");
    assertFalse(call.get(10, TimeUnit.SECONDS));
  }

  @Test
  void keepingAnEditedCardKeepsItsText() {
    CompletableFuture<Boolean> call = card(ID);
    service.editCard(ID, USERNAME, 0, SECOND);
    page("answer:card-1:keep:1");
    assertInstanceOf(UserToolKeptException.class, failure(call));
    assertEquals(List.of("APPROVAL_KEPT", SECOND, "1"), List.of(last().get("type"), last().get("toolInput"), last().get("revision")));
  }

  @Test
  void aCardWhoseTextIsOpenIsKeptWhenItsTimeEnds() {
    // looks at the cards often, and ends them only once all is set
    start(400L);
    ReflectionTestUtils.setField(service, "timeout", 300000L);
    CompletableFuture<Boolean> opened = card("opened");
    CompletableFuture<Boolean> closed = card("closed");
    CompletableFuture<Boolean> away = card("away");
    CompletableFuture<Boolean> edits = card("edits");
    CompletableFuture<Boolean> notKeepable = card("not-keepable");
    assertTrue(service.keepForEdit("opened", USERNAME, true));
    assertTrue(service.keepForEdit("closed", USERNAME, true));
    assertTrue(service.keepForEdit("closed", USERNAME, false));
    // closing the text never removes the mark of a user who is away
    assertTrue(service.keepOnTimeout("away", USERNAME));
    assertTrue(service.keepForEdit("away", USERNAME, false));
    // nor the one of an accepted text
    assertTrue(service.keepForEdit("edits", USERNAME, true));
    service.editCard("edits", USERNAME, 0, SECOND);
    assertTrue(service.keepForEdit("edits", USERNAME, false));
    // closing keeps nothing by itself
    service.editCard("not-keepable", USERNAME, 0, SECOND);
    assertTrue(service.keepForEdit("not-keepable", USERNAME, false));
    ReflectionTestUtils.setField(service, "timeout", 0L);
    assertEquals(McpToolApprovalService.KEPT_RESULT, assertInstanceOf(UserToolKeptException.class, failure(opened)).getMessage());
    assertInstanceOf(UserToolTimeoutException.class, failure(closed));
    assertInstanceOf(UserToolKeptException.class, failure(away));
    assertEquals(McpToolApprovalService.KEPT_RESULT + McpToolApprovalService.KEPT_EDITED_MARK,
                 assertInstanceOf(UserToolKeptException.class, failure(edits)).getMessage());
    assertInstanceOf(UserToolTimeoutException.class, failure(notKeepable));
  }

  @Test
  void onlyItsUserKeepsACardThatWaitsAndHasAText() throws Exception {
    CompletableFuture<Boolean> call = card(ID);
    assertFalse(service.keepForEdit(ID, "mary", true));
    assertFalse(service.keepForEdit(ID, null, true));
    assertFalse(service.keepForEdit(null, USERNAME, true));
    assertFalse(service.keepForEdit("other", USERNAME, true));
    UserToolApprovalRequest request = requests().get(ID);
    synchronized (request) {
      request.setProposedInput(null);
      assertFalse(service.keepForEdit(ID, USERNAME, true));
      request.setProposedInput(PROPOSED);
      request.setEnding(Ending.TIMED_OUT);
      assertFalse(service.keepForEdit(ID, USERNAME, true));
      request.setEnding(null);
      request.setStopped(true);
      assertFalse(service.keepForEdit(ID, USERNAME, true));
      request.setStopped(false);
    }
    page("answer:card-1:true");
    assertTrue(call.get(10, TimeUnit.SECONDS));
  }

  /** The id is read on the thread of the call, never on the one of a page. */
  @Test
  void eachStepOfACallCarriesTheIdItsClientGaveIt() throws Exception {
    callsComeFrom(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);
    publishEachStep();
    assertEquals(6, sent.size());
    sent.forEach(step -> assertEquals("call-7", step.get("callId"), String.valueOf(step.get("type"))));
  }

  @Test
  void theIdOfAnotherClientIsNotRead() throws Exception {
    callsComeFrom("another-client");
    publishEachStep();
    assertEquals(6, sent.size());
    sent.forEach(step -> assertFalse(step.containsKey("callId"), String.valueOf(step.get("type"))));
  }

  /**
   * The chat hides the line of a request its card shows, known by this number
   * (EXO-98768): the card that asks, each of its edits and each of its ends
   * carry it, for the pages and for the history.
   */
  @Test
  void eachMessageOfACardNamesTheProposalItsCallRuns() throws Exception {
    start(400L);
    List<Map<String, String>> told = new CopyOnWriteArrayList<>();
    doAnswer(invocation -> told.add(invocation.getArgument(2))).when(listenerService).broadcast(any(), any(), any());
    callsComeFrom(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID, "42");
    assertInstanceOf(UserToolTimeoutException.class, failure(card("late")));
    start(300000L);
    // in a turn of its own: a stopped turn asks nothing more
    CompletableFuture<Boolean> stopped = card("stopped", "turn-2");
    service.stopCards(USERNAME, CONVERSATION, "turn-2");
    assertInstanceOf(UserToolStoppedException.class, failure(stopped));
    CompletableFuture<Boolean> call = card(ID);
    service.editCard(ID, USERNAME, 0, SECOND);
    page("answer:card-1:edited:1");
    assertTrue(call.get(10, TimeUnit.SECONDS));
    CompletableFuture<Boolean> kept = card("card-2");
    page("answer:card-2:keep");
    assertInstanceOf(UserToolKeptException.class, failure(kept));
    assertEquals(Set.of("APPROVAL_REQUEST", "APPROVAL_ANSWER", "APPROVAL_KEPT", "APPROVAL_STOPPED", "APPROVAL_TIMEOUT"),
                 sent.stream().map(step -> String.valueOf(step.get("type"))).collect(Collectors.toSet()));
    sent.forEach(step -> assertEquals("42", step.get("proposalId"), String.valueOf(step.get("type"))));
    told.forEach(step -> assertEquals("42", step.get("proposalId"), step.get("type")));
    assertEquals(sent.size(), told.size());
  }

  /** Another client, or a number that isn't one, names no proposal. */
  @ParameterizedTest
  @CsvSource({ "another-client,42", "internal,", "internal,x42" })
  void aCardNamesNoProposalItCannotKnow(String client, String proposalId) throws Exception {
    callsComeFrom("internal".equals(client) ? McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID : client, proposalId);
    publishEachStep();
    assertEquals(6, sent.size());
    sent.forEach(step -> assertFalse(step.containsKey("proposalId"), String.valueOf(step.get("type"))));
  }

  @Test
  void onlyItsUserEditsACardAndOnTheRevisionItShows() {
    card(ID);
    assertEquals(OptionalInt.empty(), service.editCard(ID, "mary", 0, SECOND));
    assertEquals(OptionalInt.empty(), service.editCard(ID, null, 0, SECOND));
    assertEquals(OptionalInt.empty(), service.editCard("other", USERNAME, 0, SECOND));
    assertEquals(OptionalInt.empty(), service.editCard(null, USERNAME, 0, SECOND));
    assertEquals(OptionalInt.empty(), service.editCard(ID, USERNAME, 1, SECOND));
    assertEquals(OptionalInt.of(1), service.editCard(ID, USERNAME, 0, SECOND));
    assertEquals(OptionalInt.empty(), service.editCard(ID, USERNAME, 0, THIRD));
    assertEquals(SECOND, last().get("toolInput"));
    page("answer:card-1:false");
  }

  @Test
  void onlyItsUserReadsACardAndWhileItWaits() throws Exception {
    McpToolGrantRequest grantRequest = new McpToolGrantRequest(ID, USERNAME, "send_email", FIRST, null, CONVERSATION, null, false);
    CompletableFuture<Boolean> call = card(ID, TURN, grantRequest);
    assertEquals(new ShownCall("send_email", FIRST, PROPOSED, 0), service.getShownCall(ID, USERNAME));
    service.editCard(ID, USERNAME, 0, SECOND);
    assertEquals(new ShownCall("send_email", SECOND, PROPOSED, 1), service.getShownCall(ID, USERNAME));
    assertNull(service.getShownCall(ID, "mary"));
    assertNull(service.getShownCall(ID, null));
    assertNull(service.getShownCall("other", USERNAME));
    assertNull(service.getShownCall(null, USERNAME));
    UserToolApprovalRequest request = requests().get(ID);
    synchronized (request) {
      // the card's end is decided, its call isn't over yet
      request.setEnding(Ending.TIMED_OUT);
      assertNull(service.getShownCall(ID, USERNAME));
      request.setEnding(null);
    }
    page("answer:card-1:edited:1");
    assertTrue(call.get(10, TimeUnit.SECONDS));
    assertNull(service.getShownCall(ID, USERNAME));
  }

  @Test
  void aPageOpenedLaterReceivesTheEditedText() {
    card(ID);
    service.editCard(ID, USERNAME, 0, SECOND);
    sent.clear();
    assertEquals(1, service.resendWaitingCards(USERNAME, CONVERSATION));
    assertEquals(List.of(SECOND, "1", "true"), List.of(last().get("toolInput"), last().get("revision"), last().get("resent")));
    page("answer:card-1:false");
  }

  /** What comes between the end of the wait and the card's removal changes nothing. */
  @Test
  void nothingChangesACardThatEnded() throws Exception {
    CompletableFuture<Boolean> call = card(ID);
    UserToolApprovalRequest request = requests().get(ID);
    synchronized (request) {
      request.setEnding(Ending.TIMED_OUT);
    }
    sent.clear();
    page("answer:card-1:true");
    page("answer:card-1:keep");
    page("answer:card-1:always:TOOL:30:ANY");
    assertFalse(service.keepOnTimeout(ID, USERNAME));
    assertEquals(0, service.stopCards(USERNAME, CONVERSATION, TURN));
    assertEquals(OptionalInt.empty(), service.editCard(ID, USERNAME, 0, SECOND));
    assertEquals(0, service.resendWaitingCards(USERNAME, CONVERSATION));
    assertTrue(sent.isEmpty());
    assertFalse(call.isDone());
    assertFalse(request.isStopped());
    // the stop is remembered all the same: an approved call doesn't start
    assertThrows(UserToolStoppedException.class, () -> service.checkNotStopped(USERNAME, CONVERSATION, TURN));
  }

  @Test
  void anAlwaysBeingSavedTakesNoEdit() throws Exception {
    CompletableFuture<Boolean> call = card(ID);
    Map<String, UserToolApprovalAnswer> answers = answers();
    synchronized (requests().get(ID)) {
      answers.get(ID).setClaimed(true);
    }
    assertEquals(OptionalInt.empty(), service.editCard(ID, USERNAME, 0, SECOND));
    assertFalse(service.keepForEdit(ID, USERNAME, true));
    synchronized (requests().get(ID)) {
      answers.get(ID).setApproved(true);
      answers.get(ID).setAnswered(true);
      requests().get(ID).notifyAll();
    }
    assertTrue(call.get(10, TimeUnit.SECONDS));
    assertEquals(FIRST, last().get("toolInput"));
  }

  /**
   * An edit is being published when the time runs out: the end waits for it,
   * and another card's time still runs out meanwhile.
   */
  @Test
  void theEndComesAfterAnEditBeingPublishedAndHoldsNoOtherCard() throws Exception {
    start(5000L);
    CountDownLatch publishing = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    doAnswer(invocation -> {
      Map<?, ?> message = JsonUtils.fromJsonString(invocation.getArgument(2), Map.class);
      if ("1".equals(message.get("revision")) && "APPROVAL_REQUEST".equals(message.get("type"))) {
        publishing.countDown();
        release.await(60, TimeUnit.SECONDS);
      }
      sent.add(message);
      return null;
    }).when(continuationService).sendMessage(anyString(), anyString(), anyString());
    CompletableFuture<Boolean> first = card(ID);
    CompletableFuture<Boolean> other = card("card-2");
    threads.submit(() -> service.editCard(ID, USERNAME, 0, SECOND));
    assertTrue(publishing.await(10, TimeUnit.SECONDS));
    // the page repeats its old yes: only the first one waits for its turn
    CompletableFuture<Void> told = CompletableFuture.runAsync(() -> page("answer:card-1:true"), threads);
    long limit = System.currentTimeMillis() + 10000;
    while (requests().get(ID).getToldRevisions().isEmpty()) {
      assertTrue(System.currentTimeMillis() < limit, "the old yes was never refused");
      Thread.onSpinWait();
    }
    CompletableFuture.runAsync(() -> page("answer:card-1:true"), threads).get(10, TimeUnit.SECONDS);
    assertFalse(told.isDone());
    assertInstanceOf(UserToolTimeoutException.class, failure(other));
    Thread.sleep(700);
    assertFalse(first.isDone());
    assertEquals(List.of("APPROVAL_REQUEST/null"), steps(ID));
    release.countDown();
    told.get(10, TimeUnit.SECONDS);
    assertInstanceOf(UserToolTimeoutException.class, failure(first));
    assertEquals(List.of("APPROVAL_REQUEST/null", "APPROVAL_REQUEST/1", "APPROVAL_TIMEOUT/1"), steps(ID));
    assertEquals(SECOND, last().get("toolInput"));
  }

  /** Edits, a yes and a stop race the end of the time, many times. */
  @Test
  void aCardHasOneEndAndOneTextWhateverRacesIt() throws Exception {
    start(40L);
    for (int round = 0; round < 150; round++) {
      String id = "race-" + round;
      String turn = "turn-" + round;
      sent.clear();
      CompletableFuture<Boolean> call = card(id, turn);
      List<CompletableFuture<Void>> racers = List.of(race(() -> service.editCard(id, USERNAME, 0, SECOND)),
                                                     race(() -> service.editCard(id, USERNAME, 1, THIRD)),
                                                     race(() -> page("answer:" + id + ":edited:1")),
                                                     race(() -> service.stopCards(USERNAME, CONVERSATION, turn)));
      Throwable failure = null;
      try {
        assertTrue(call.get(20, TimeUnit.SECONDS));
      } catch (ExecutionException e) {
        failure = e.getCause();
      }
      for (CompletableFuture<Void> racer : racers) {
        racer.get(20, TimeUnit.SECONDS);
      }
      List<Map<?, ?>> events = sent.stream().filter(m -> id.equals(m.get("id")) && !"APPROVAL_NOT_WAITING".equals(m.get("type"))).toList();
      List<Map<?, ?>> cards = events.stream().filter(m -> "APPROVAL_REQUEST".equals(m.get("type")) && m.get("answerOutdated") == null).toList();
      Map<?, ?> end = events.getLast();
      assertEquals(1, events.stream().filter(m -> !"APPROVAL_REQUEST".equals(m.get("type"))).count(), events.toString());
      assertEquals(failure == null ? "APPROVAL_ANSWER" :
                                   failure instanceof UserToolStoppedException ? "APPROVAL_STOPPED" : "APPROVAL_TIMEOUT",
                   end.get("type"));
      for (int i = 0; i < cards.size(); i++) {
        assertEquals(i == 0 ? null : String.valueOf(i), cards.get(i).get("revision"));
      }
      assertEquals(cards.getLast().get("toolInput"), end.get("toolInput"));
      assertEquals(cards.getLast().get("revision"), end.get("revision"));
      if (failure == null) {
        assertEquals("1", end.get("revision"), "a yes to the second text approved another one");
        assertEquals(SECOND, approved.get(id));
      }
    }
  }

  /** A card edited and approved, one kept, and a step of the call itself. */
  private void publishEachStep() throws Exception {
    CompletableFuture<Boolean> call = card(ID);
    service.editCard(ID, USERNAME, 0, SECOND);
    page("answer:card-1:edited:1");
    assertTrue(call.get(10, TimeUnit.SECONDS));
    CompletableFuture<Boolean> kept = card("card-2");
    page("answer:card-2:keep");
    assertInstanceOf(UserToolKeptException.class, failure(kept));
    UserToolExecution execution = UserToolExecution.builder()
                                                   .id(ID)
                                                   .username(USERNAME)
                                                   .toolExecutionType(UserToolRequestType.TOOL_EXECUTION_START)
                                                   .build();
    CompletableFuture.runAsync(() -> service.traceToolExecution(execution), threads).get(10, TimeUnit.SECONDS);
  }

  /** Runs each call on a thread that serves a request of this client. */
  private void callsComeFrom(String clientId) {
    callsComeFrom(clientId, null);
  }

  /** The same, each call running this approved proposal, null for none. */
  private void callsComeFrom(String clientId, String proposalId) {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(McpToolUtils.TOOL_CONTEXT_ID_PARAM, McpToolUtils.TOOL_CONTEXT_ID);
    request.addHeader(McpToolUtils.TOOL_CONTEXT_CALL_ID_PARAM, "call-7");
    if (proposalId != null) {
      request.addHeader(McpToolUtils.TOOL_CONTEXT_PROPOSAL_ID_PARAM, proposalId);
    }
    DefaultOAuth2AuthenticatedPrincipal principal =
                                                  new DefaultOAuth2AuthenticatedPrincipal(USERNAME,
                                                                                          Map.of(OAuth2TokenIntrospectionClaimNames.CLIENT_ID,
                                                                                                 clientId),
                                                                                          List.of());
    OAuth2AccessToken token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER,
                                                    "token",
                                                    Instant.now(),
                                                    Instant.now().plusSeconds(60));
    threads.shutdownNow();
    threads = Executors.newCachedThreadPool(runnable -> new Thread(() -> {
      SecurityContextHolder.getContext().setAuthentication(new BearerTokenAuthentication(principal, token, List.of()));
      RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
      runnable.run();
    }));
  }

  private void start(long timeout) {
    if (service != null) {
      service.shutdown();
    }
    service = new McpToolApprovalService();
    ReflectionTestUtils.setField(service, "continuationService", continuationService);
    ReflectionTestUtils.setField(service, "continuationBayeux", continuationBayeux);
    ReflectionTestUtils.setField(service, "listenerService", listenerService);
    ReflectionTestUtils.setField(service, "grantService", grantService);
    ReflectionTestUtils.setField(service, "timeout", timeout);
    ReflectionTestUtils.setField(service, "timeoutCheckInterval", Math.min(timeout / 4, 5000L));
    service.init();
  }

  private CompletableFuture<Boolean> card(String id) {
    return card(id, TURN);
  }

  private CompletableFuture<Boolean> card(String id, String turn) {
    return card(id, turn, null);
  }

  private CompletableFuture<Boolean> card(String id, String turn, McpToolGrantRequest grantRequest) {
    CompletableFuture<Boolean> call =
                                    CompletableFuture.supplyAsync(() -> {
                                      try {
                                        approved.put(id,
                                                     service.requestTextApproval(id,
                                                                                 CONVERSATION,
                                                                                 turn,
                                                                                 "tool",
                                                                                 FIRST,
                                                                                 PROPOSED,
                                                                                 USERNAME,
                                                                                 grantRequest,
                                                                                 false,
                                                                                 null,
                                                                                 text -> edited.put(id, text),
                                                                                 () -> traceRequest(id)));
                                        return true;
                                      } catch (UserToolDeniedException e) {
                                        return false;
                                      }
                                    }, threads);
    awaitSent(id);
    awaitTold(id);
    return call;
  }

  /** The trace the pages receive before the card, as the tool call sends it. */
  private void traceRequest(String id) {
    if (traced) {
      service.traceToolExecution(UserToolExecution.builder()
                                                  .id(id)
                                                  .username(USERNAME)
                                                  .toolExecutionType(UserToolRequestType.APPROVAL_REQUEST)
                                                  .build());
    }
  }

  /**
   * A card is told to the listeners after it is sent, with its publication lock
   * held: a mock changed before that is changed while the card's thread uses it.
   */
  private void awaitTold(String id) {
    UserToolApprovalRequest request = requests().get(id);
    if (request != null) {
      synchronized (request.getPublicationLock()) {
        assertFalse(sent.isEmpty());
      }
    }
  }

  private void awaitSent(String id) {
    long limit = System.currentTimeMillis() + 10000;
    while (sent.stream().noneMatch(m -> id.equals(m.get("id")))) {
      assertTrue(System.currentTimeMillis() < limit, "the card was never sent");
      Thread.onSpinWait();
    }
  }

  private String ask(Runnable onRegistered) {
    return service.requestTextApproval(ID, CONVERSATION, TURN, "tool", FIRST, PROPOSED, USERNAME, null, false, null, text -> {
    }, onRegistered);
  }

  private void awaitSteps(int count) {
    long limit = System.currentTimeMillis() + 10000;
    while (sent.size() < count) {
      assertTrue(System.currentTimeMillis() < limit, "only " + sent.size() + " messages were sent");
      Thread.onSpinWait();
    }
  }

  private CompletableFuture<Void> race(Runnable action) {
    long delay = ThreadLocalRandom.current().nextLong(0, 60);
    return CompletableFuture.runAsync(action, CompletableFuture.delayedExecutor(delay, TimeUnit.MILLISECONDS, threads));
  }

  private void page(String answer) {
    page(answer, CLIENT);
  }

  private void page(String answer, String client) {
    ServerSession session = mock(ServerSession.class);
    lenient().when(session.getId()).thenReturn(client);
    ServerChannel channel = mock(ServerChannel.class);
    when(channel.getId()).thenReturn(McpToolApprovalService.COMETD_CHANNEL);
    ServerMessage.Mutable message = mock(ServerMessage.Mutable.class);
    when(message.getData()).thenReturn(answer);
    try {
      assertTrue(service.new WebSocketServerListener().onMessage(session, channel, message));
    } catch (IllegalStateException e) {
      // the card was removed between the listener's look and its own
      assertNull(requests().get(answer.split(":")[1]));
    }
  }

  private static Throwable failure(CompletableFuture<Boolean> call) {
    return assertThrows(ExecutionException.class, () -> call.get(20, TimeUnit.SECONDS)).getCause();
  }

  private List<String> steps(String id) {
    return sent.stream().filter(m -> id.equals(m.get("id"))).map(m -> m.get("type") + "/" + m.get("revision")).toList();
  }

  private Map<?, ?> last() {
    return sent.getLast();
  }

  @SuppressWarnings("unchecked")
  private Map<String, UserToolApprovalRequest> requests() {
    return (Map<String, UserToolApprovalRequest>) ReflectionTestUtils.getField(service, "userRequests");
  }

  @SuppressWarnings("unchecked")
  private Map<String, UserToolApprovalAnswer> answers() {
    return (Map<String, UserToolApprovalAnswer>) ReflectionTestUtils.getField(service, "userAnswers");
  }

}
