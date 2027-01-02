/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2020 - 2025 Meeds Association contact@meeds.io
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

import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_ACCEPTED_ITEMS_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_CHOICE_MISSING_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_ITEM_COUNT_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_ACTOR_KIND_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_ACTOR_USER_NAME_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_AGENT_CHAIN_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_AGENT_NAME_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_ANSWER_OUTDATED_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_APPROVED_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_APPROVED_BY_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_CONVERSATION_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_DURATION_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_EXECUTION_EVENT;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_EXEC_COMPLETED_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_GRANTABLE_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_GRANT_CONSTRAINT_KIND_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_GRANT_CONSTRAINT_VALUE_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_GRANT_EXPIRES_AT_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_GRANT_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_CALL_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_GRANT_MAX_DAYS_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_GRANT_OWNER_TYPE_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_INPUT_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_NAME_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_ON_BEHALF_OF_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_ORIGIN_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_OUTPUT_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_PROPOSAL_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_PROPOSED_INPUT_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_RUN_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_START_TIME_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_RESENT_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_REVISION_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_TITLE_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_RETRY_MESSAGE_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_TURN_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_TYPE_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_USERNAME_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.AI_AGENT_TOOL_WAITS_UNTIL_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.getCurrentCallId;
import static io.meeds.mcp.server.util.McpToolUtils.getCurrentRetryMessageId;
import static io.meeds.mcp.server.util.McpToolUtils.getCurrentTurnId;
import static io.meeds.mcp.server.util.McpToolUtils.getCurrentProposalId;
import static io.meeds.mcp.server.util.McpToolUtils.normalizeTurnId;
import static io.meeds.mcp.server.util.McpToolUtils.redactBase64ForPublication;
import static io.meeds.mcp.server.util.McpServerUtils.TOOL_CONTEXT_PROGRESS_TOKEN_KEY;
import static io.meeds.mcp.server.util.McpToolUtils.toAgentChainJson;
import static org.springframework.ai.mcp.McpToolUtils.TOOL_CONTEXT_MCP_EXCHANGE_KEY;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.cometd.bayeux.MarkedReference;
import org.cometd.bayeux.Promise;
import org.cometd.bayeux.server.ServerChannel;
import org.cometd.bayeux.server.ServerMessage.Mutable;
import org.cometd.bayeux.server.ServerSession;
import org.mortbay.cometd.continuation.EXoContinuationBayeux;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.ws.frameworks.cometd.ContinuationService;

import io.meeds.common.ContainerTransactional;
import io.meeds.mcp.server.constant.McpToolApprovalState;
import io.meeds.mcp.server.constant.UserToolRequestType;
import io.meeds.mcp.server.model.AcceptedItems;
import io.meeds.mcp.server.model.ActingIdentity;
import io.meeds.mcp.server.model.McpToolGrant;
import io.meeds.mcp.server.model.McpToolGrantChoice;
import io.meeds.mcp.server.model.McpToolGrantConstraint;
import io.meeds.mcp.server.model.McpToolGrantRequest;
import io.meeds.mcp.server.model.McpToolWaitingApproval;
import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.model.StoppedAnswer;
import io.meeds.mcp.server.model.ToolRefusalException;
import io.meeds.mcp.server.model.UserToolApprovalAnswer;
import io.meeds.mcp.server.model.UserToolApprovalRequest;
import io.meeds.mcp.server.model.UserToolApprovalRequest.Ending;
import io.meeds.mcp.server.model.UserToolDeniedException;
import io.meeds.mcp.server.model.UserToolExecution;
import io.meeds.mcp.server.model.UserToolKeptException;
import io.meeds.mcp.server.model.UserToolRefusedException;
import io.meeds.mcp.server.model.UserToolStoppedException;
import io.meeds.mcp.server.model.UserToolTimeoutException;
import io.meeds.mcp.server.plugin.McpToolApprovalStore;
import io.meeds.social.util.JsonUtils;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.ProgressNotification;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;

/**
 * Asks the user to approve a tool call on a card in their chat, and waits for
 * the answer. The answer travels over CometD as {@code answer:<id>:<true|false>},
 * {@code answer:<id>:keep} to keep the card for later, or, for "Always allow",
 * {@code answer:<id>:always:<AGENT|TOOL>:<days>:<CONSTRAINED|ANY>}. On a card
 * whose items are accepted one by one (EXO-98465), a yes names them:
 * {@code answer:<id>:items:<1,3>}, followed by
 * {@code :always:<AGENT|TOOL>:<days>:<CONSTRAINED|ANY>} for "Always allow". A
 * yes that doesn't, as a page opened before an upgrade sends, approves nothing.
 * On a card whose text was edited (EXO-98632), a yes and a keep name the
 * revision they are for, {@code answer:<id>:edited:<revision>} and
 * {@code answer:<id>:keep:<revision>}: for any other text they do nothing.
 * Only the client subscribed as the requesting user may answer, the first
 * answer wins, and an "Always allow" answer creates its standing approval
 * once, from the pending call the server recorded.
 */
// a @Service, which the Kernel <-> Spring bridge exports to the other webapps
// (EVA keeps away cards and sends waiting cards again, EXO-97384)
@Service
@Slf4j
public class McpToolApprovalService {

  public static final String                   COMETD_CHANNEL = "/eXo/Application/AiAgent";

  private static final String                  ANSWER_PREFIX  = "answer:";

  private static final String                  ALWAYS_ANSWER  = "always";

  private static final String                  OUTSIDE_CHAT_PROGRESS_MESSAGE = "Waiting for the user's approval on the platform";

  private static final String                  OUTSIDE_CHAT_TIMEOUT_EXPLANATION =
                                                                                "Tool execution timeout. As LLM, please answer the user as follows: "
                                                                                    + "I couldn’t proceed as the call was not approved on the platform in time.";

  private static final String                  OUTSIDE_CHAT_APPROVAL_PLACE_EXPLANATION = " You approve such a call %s while it waits.";

  private static final String                  OUTSIDE_CHAT_UNAVAILABLE_EXPLANATION =
                                                                                    "The call could not wait for the user's approval on the platform. "
                                                                                        + "As LLM, don't call it again now: tell the user it can't be approved from here at the moment.";

  /** Milliseconds in a second, the unit of the progress sent while a call waits. */
  private static final double                  MILLIS_PER_SECOND             = 1000d;

  private static final String                  KEEP_ANSWER    = "keep";

  private static final String                  ITEMS_ANSWER   = "items";

  private static final String                  EDITED_ANSWER  = "edited";

  /**
   * The answer the model reads when a yes doesn't say which items it accepts,
   * on a card that asks it.
   */
  static final String                          CHOICE_MISSING_RESULT =
                                                                     "Not executed: the answer on the card didn't say which changes are accepted, so nothing was written. As LLM, make no other call for this action, and tell the user in one short sentence to reload the page and ask again.";

  /** The answer the model reads when the user denied the call. */
  static final String                          DENIED_RESULT  =
                                                             "Tool execution aborted. As LLM, give an answer to the User: 'You denied the execution thus ...'.";

  /**
   * The answer the model reads for a card kept for later. ai's
   * {@code AiAgentToolCallingService} recognises it by its first words, which
   * stay as they are.
   */
  public static final String                   KEPT_RESULT    =
                                                          "Tool execution kept for later. As LLM, tell the user in one short sentence that the action was not done and waits in “To decide” for their decision.";

  /**
   * Ends the answer of a call kept for later whose text the user changed on its
   * card: the call to keep isn't the one the assistant made (EXO-98632). It
   * stays as it is: ai looks for it.
   */
  public static final String                   KEPT_EDITED_MARK = " The user changed its text on the card, and that text is the one kept.";

  /**
   * The answer of a call whose own answer was stopped (EXO-98324). Its first
   * words stay as they are: ai tells the ends of a card by them.
   */
  public static final String                   STOPPED_RESULT =
                                                              "Tool execution stopped. The answer it was made for was stopped: the action was not done.";

  /**
   * How many stopped answers are remembered for one user; beyond, the user's
   * oldest one is forgotten.
   */
  static final int                             MAX_STOPPED_ANSWERS_PER_USER = 100;

  @Autowired
  private ContinuationService                  continuationService;

  @Autowired
  private EXoContinuationBayeux                continuationBayeux;

  @Autowired
  private ListenerService                      listenerService;

  @Autowired
  private McpToolGrantService                  grantService;

  @Autowired
  private ObjectProvider<McpToolApprovalStore> approvalStores;

  @Autowired
  private ObjectProvider<McpServerToolService> toolServices;

  @Autowired
  private ListableBeanFactory                  beanFactory;

  private volatile boolean                     severalStoresReported;

  /**
   * How long a card waits for the user's answer, in milliseconds: 5 minutes,
   * long enough to read and approve each card of a request with many changes
   * (EXO-91527). ai's {@code AiAgentDelegationService} reads the same property
   * with the same default.
   */
  @Value("${meeds.mcp.tool.userApproval.timeout:300000}")
  private long                                 timeout;

  @Value("${meeds.mcp.tool.userApproval.timeoutCheckInterval:5000}")
  private long                                 timeoutCheckInterval;

  private Map<String, UserToolApprovalAnswer>  userAnswers    = new ConcurrentHashMap<>();

  private Map<String, UserToolApprovalRequest> userRequests   = new ConcurrentHashMap<>();

  /**
   * When each answer was stopped, by user, the oldest first: a call that comes
   * after the stop is refused. Forgotten once a card would have timed out.
   */
  private Map<String, Map<StoppedAnswer, Long>> stoppedAnswers = new ConcurrentHashMap<>();

  private ScheduledExecutorService             executorService;

  /**
   * Listens to answers on the CometD channel and starts the periodic timeout
   * check of pending cards.
   */
  @PostConstruct
  public void init() {
    MarkedReference<ServerChannel> channelIfAbsent = continuationBayeux.createChannelIfAbsent(COMETD_CHANNEL);
    if (channelIfAbsent != null) {
      ServerChannel serverChannel = channelIfAbsent.getReference();
      serverChannel.addListener(new WebSocketServerListener());
    }

    if (executorService != null) {
      // For tests by example
      executorService.shutdownNow();
    }
    executorService = Executors.newScheduledThreadPool(1);
    executorService.scheduleAtFixedRate(() -> {
      Collection<UserToolApprovalRequest> requests = userRequests.values();
      for (UserToolApprovalRequest approvalRequest : requests) {
        synchronized (approvalRequest) {
          approvalRequest.notifyAll();
        }
      }
      forgetExpiredStops();
    }, timeout, timeoutCheckInterval, TimeUnit.MILLISECONDS);
  }

  /**
   * Stops the periodic timeout check.
   */
  @PreDestroy
  public void shutdown() {
    if (executorService != null) {
      executorService.shutdownNow();
    }
  }

  /**
   * Asks the user to approve a call on a card without "Always allow", and
   * waits for the answer.
   *
   * @param id             the call identifier
   * @param conversationId the chat conversation showing the card
   * @param toolName       the tool name shown on the card
   * @param toolInput      the call input shown on the card
   * @param username       the user asked
   * @return true when the user approved
   */
  public boolean requestApproval(String id,
                                 String conversationId,
                                 String toolName,
                                 String toolInput,
                                 String username) {
    return requestApproval(id, conversationId, null, toolName, toolInput, username, null, false, null);
  }

  /**
   * Asks the user to approve a call on a card, offering "Always allow" when
   * the call is grantable, and waits for the answer. It also publishes the
   * chat turn that started the call with the card. The turn
   * id is client-controlled: it is echoed back to the requesting user's
   * channel as an opaque correlation value, and lets that same user's stopped
   * answer end the card ({@link #stopCards}). It never decides a grant, an
   * approval or an identity.
   *
   * @param id                the call identifier
   * @param conversationId    the chat conversation showing the card
   * @param turnId            the chat turn that started the call, may be null;
   *                            dropped when blank or longer than
   *                            {@link io.meeds.mcp.server.util.McpToolUtils#MAX_TURN_ID_LENGTH}
   * @param toolName          the tool name shown on the card
   * @param toolInput         the call input shown on the card
   * @param username          the user asked
   * @param grantRequest      the call as the server resolved it, the only
   *                            source of a grant created from this card
   * @param grantable         whether the card may offer "Always allow"
   * @param offeredConstraint the argument limit the card may offer, or null
   * @return true when the user approved, once or always
   * @throws UserToolKeptException when the user kept the card for later
   * @throws UserToolStoppedException when the answer the call was made for was
   *           stopped, before the card or while it waited
   */
  public boolean requestApproval(String id, // NOSONAR
                                 String conversationId,
                                 String turnId,
                                 String toolName,
                                 String toolInput,
                                 String username,
                                 McpToolGrantRequest grantRequest,
                                 boolean grantable,
                                 McpToolGrantConstraint offeredConstraint) {
    return waitForAnswer(id,
                         conversationId,
                         turnId,
                         toolName,
                         toolInput,
                         username,
                         grantRequest,
                         grantable,
                         offeredConstraint,
                         0,
                         null,
                         null,
                         null).isApproved();
  }

  /**
   * Asks the user to approve a call on a card, as {@link #requestApproval}
   * shows, whose text the user may change first (EXO-98632), and waits for the
   * answer.
   *
   * @param id                the call identifier
   * @param conversationId    the chat conversation showing the card
   * @param turnId            the chat turn that started the call, may be null
   * @param toolName          the tool name shown on the card
   * @param toolInput         the call input shown on the card
   * @param proposedInput     the call as the assistant made it
   * @param username          the user asked
   * @param grantRequest      the call as the server resolved it
   * @param grantable         whether the card may offer "Always allow"
   * @param offeredConstraint the argument limit the card may offer, or null
   * @param onEdited          receives the last text of an edited card, however
   *                            it ends, before anything tells its end
   * @param onRegistered      tells that the card is asked, once its text can be
   *                            read and before the card is sent
   * @return the call to run: the one the card showed when the user approved it
   * @throws UserToolDeniedException when the user denied the call
   * @throws UserToolKeptException when the user kept the card for later
   * @throws UserToolStoppedException when the answer the call was made for was
   *           stopped, before the card or while it waited
   */
  public String requestTextApproval(String id, // NOSONAR
                                    String conversationId,
                                    String turnId,
                                    String toolName,
                                    String toolInput,
                                    String proposedInput,
                                    String username,
                                    McpToolGrantRequest grantRequest,
                                    boolean grantable,
                                    McpToolGrantConstraint offeredConstraint,
                                    Consumer<String> onEdited,
                                    Runnable onRegistered) {
    AtomicReference<String> approvedInput = new AtomicReference<>(toolInput);
    UserToolApprovalAnswer approvalAnswer = waitForAnswer(id,
                                                          conversationId,
                                                          turnId,
                                                          toolName,
                                                          toolInput,
                                                          username,
                                                          grantRequest,
                                                          grantable,
                                                          offeredConstraint,
                                                          0,
                                                          proposedInput,
                                                          edited -> {
                                                            approvedInput.set(edited);
                                                            onEdited.accept(edited);
                                                          },
                                                          onRegistered);
    if (!approvalAnswer.isApproved()) {
      throw new UserToolDeniedException(DENIED_RESULT);
    }
    return approvedInput.get();
  }

  /**
   * Asks the user which items of a call are accepted, on a card as
   * {@link #requestApproval} shows, and waits for the answer. A yes that names
   * no item, or one the call doesn't have, approves nothing and creates no
   * standing approval. The answer is the only word on this call: a call that
   * came with its accepted items isn't asked for them again, and is approved as
   * a whole by {@link #requestApproval}.
   *
   * @param id                the call identifier
   * @param conversationId    the chat conversation showing the card
   * @param turnId            the chat turn that started the call, may be null
   * @param toolName          the tool name shown on the card
   * @param toolInput         the call input shown on the card
   * @param username          the user asked
   * @param grantRequest      the call as the server resolved it
   * @param grantable         whether the card may offer "Always allow"
   * @param offeredConstraint the argument limit the card may offer, or null
   * @param itemCount         how many items the call has, 1 at least
   * @return the accepted items, by their numbers, never null
   * @throws UserToolDeniedException when the user denied the call
   * @throws UserToolRefusedException when a yes doesn't say rightly which items
   *           it accepts
   * @throws UserToolKeptException when the user kept the card for later
   * @throws UserToolStoppedException when the answer the call was made for was
   *           stopped, before the card or while it waited
   */
  public AcceptedItems requestItemsApproval(String id, // NOSONAR
                                            String conversationId,
                                            String turnId,
                                            String toolName,
                                            String toolInput,
                                            String username,
                                            McpToolGrantRequest grantRequest,
                                            boolean grantable,
                                            McpToolGrantConstraint offeredConstraint,
                                            int itemCount) {
    if (itemCount < 1) {
      throw new IllegalArgumentException("A card whose items are accepted one by one needs at least one");
    }
    UserToolApprovalAnswer approvalAnswer = waitForAnswer(id,
                                                          conversationId,
                                                          turnId,
                                                          toolName,
                                                          toolInput,
                                                          username,
                                                          grantRequest,
                                                          grantable,
                                                          offeredConstraint,
                                                          itemCount,
                                                          null,
                                                          null,
                                                          null);
    if (!approvalAnswer.isApproved()) {
      throw new UserToolDeniedException(DENIED_RESULT);
    }
    return approvalAnswer.getAcceptedItems();
  }

  /**
   * Sends a card and waits for its answer.
   *
   * @param id                the call identifier
   * @param conversationId    the chat conversation showing the card
   * @param turnId            the chat turn that started the call, may be null
   * @param toolName          the tool name shown on the card
   * @param toolInput         the call input shown on the card
   * @param username          the user asked
   * @param grantRequest      the call as the server resolved it
   * @param grantable         whether the card may offer "Always allow"
   * @param offeredConstraint the argument limit the card may offer, or null
   * @param itemCount         how many items are accepted one by one, 0 when the
   *                            call is approved as a whole
   * @param proposedInput     the call as the assistant made it, when the card's
   *                            text may be edited, or null
   * @param onEdited          receives the last text of an edited card, null
   *                            when it can't be edited
   * @param onRegistered      runs once the card is registered, before it is
   *                            sent, or null
   * @return the answer, approved or denied
   */
  private UserToolApprovalAnswer waitForAnswer(String id, // NOSONAR
                                               String conversationId,
                                               String turnId,
                                               String toolName,
                                               String toolInput,
                                               String username,
                                               McpToolGrantRequest grantRequest,
                                               boolean grantable,
                                               McpToolGrantConstraint offeredConstraint,
                                               int itemCount,
                                               String proposedInput,
                                               Consumer<String> onEdited,
                                               Runnable onRegistered) {
    UserToolApprovalRequest approvalRequest = new UserToolApprovalRequest(username);
    approvalRequest.setToolInput(toolInput);
    approvalRequest.setProposedInput(proposedInput);
    approvalRequest.setItemCount(itemCount);
    approvalRequest.setGrantRequest(grantRequest);
    approvalRequest.setGrantable(grantable && grantRequest != null);
    approvalRequest.setOfferedConstraint(approvalRequest.isGrantable() ? offeredConstraint : null);
    approvalRequest.setAnswer(StoppedAnswer.of(username, conversationId, turnId));
    UserToolApprovalAnswer approvalAnswer = new UserToolApprovalAnswer(username);
    // Registered before the card is sent, so that an answer can't arrive for
    // a request the server doesn't know yet
    userRequests.put(id, approvalRequest);
    userAnswers.put(id, approvalAnswer);
    try {
      // checked once registered: a stop is remembered before it looks for the
      // cards to end, so it is seen here or it finds this card
      checkNotStopped(username, conversationId, turnId);
      // an edit made as soon as the pages know the card waits for it to be sent
      synchronized (approvalRequest.getPublicationLock()) {
        if (onRegistered != null) {
          onRegistered.run();
        }
        // stopped meanwhile: only its end is told
        if (!approvalRequest.isStopped()) {
          sendApprovalRequest(id, conversationId, turnId, toolName, toolInput, username, approvalRequest);
        }
      }
      // the scheduled checker wakes every waiter periodically to test the timeout
      synchronized (approvalRequest) {
        while (!approvalAnswer.isAnswered() && !approvalRequest.isStopped()
               && (approvalAnswer.isClaimed() || !approvalRequest.isTimedOut(timeout))) {
          approvalRequest.wait();
        }
        // in the same lock as the last look at the card
        endCard(approvalRequest, approvalAnswer);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } finally {
      // still ends a card whose wait was cut short, before it is forgotten
      endCard(approvalRequest, approvalAnswer);
      userRequests.remove(id);
      userAnswers.remove(id);
    }
    if (approvalRequest.getRevision() > 0) {
      // nothing changes it any more: the card ended
      onEdited.accept(approvalRequest.getToolInput());
    }
    return publishEnd(id, conversationId, turnId, toolName, username, approvalRequest, approvalAnswer);
  }

  /**
   * Decides how a card ends, once: what comes later changes nothing.
   *
   * @param approvalRequest the card
   * @param approvalAnswer its answer
   */
  private static void endCard(UserToolApprovalRequest approvalRequest, UserToolApprovalAnswer approvalAnswer) {
    synchronized (approvalRequest) {
      if (approvalRequest.isEnded()) {
        return;
      } else if (approvalAnswer.isAnswered()) {
        approvalRequest.setEnding(approvalAnswer.isKept() ? Ending.KEPT : Ending.ANSWERED);
      } else if (approvalRequest.isStopped()) {
        // before the keep of a user who is away: a stopped answer keeps nothing
        approvalRequest.setEnding(Ending.STOPPED);
      } else {
        // its user is away: the card waits in the user's alerts, as kept
        // (EXO-97384)
        approvalRequest.setEnding(approvalRequest.isKeptAtEnd() ? Ending.KEPT : Ending.TIMED_OUT);
      }
    }
  }

  /**
   * Publishes the end of a card, after every edit of it, and gives its answer.
   *
   * @param id              the call identifier
   * @param conversationId  the chat conversation showing the card
   * @param turnId          the chat turn that started the call, may be null
   * @param toolName        the tool name shown on the card
   * @param username        the user asked
   * @param approvalRequest the card, ended
   * @param approvalAnswer  its answer
   * @return the answer, approved or denied
   */
  private UserToolApprovalAnswer publishEnd(String id,
                                            String conversationId,
                                            String turnId,
                                            String toolName,
                                            String username,
                                            UserToolApprovalRequest approvalRequest,
                                            UserToolApprovalAnswer approvalAnswer) {
    Ending ending = approvalRequest.getEnding();
    synchronized (approvalRequest.getPublicationLock()) {
      switch (ending) {
      case ANSWERED -> sendApprovalAnswer(id, conversationId, toolName, username, approvalAnswer, approvalRequest);
      case STOPPED -> sendApprovalEnd(UserToolRequestType.APPROVAL_STOPPED, id, conversationId, turnId, toolName, username, approvalRequest);
      case KEPT -> sendApprovalEnd(UserToolRequestType.APPROVAL_KEPT, id, conversationId, null, toolName, username, approvalRequest);
      case TIMED_OUT -> sendApprovalEnd(UserToolRequestType.APPROVAL_TIMEOUT, id, conversationId, null, toolName, username, approvalRequest);
      }
    }
    switch (ending) {
    case STOPPED -> throw new UserToolStoppedException(STOPPED_RESULT);
    case KEPT -> throw new UserToolKeptException(approvalRequest.getRevision() > 0 ? KEPT_RESULT + KEPT_EDITED_MARK : KEPT_RESULT);
    case TIMED_OUT -> throw new UserToolTimeoutException("Tool execution timeout. As LLM, please answer the user as follows: I couldn’t proceed as no confirmation was received within some minutes.");
    case ANSWERED -> {
      if (approvalAnswer.isChoiceMissing()) {
        throw new UserToolRefusedException(CHOICE_MISSING_RESULT);
      }
    }
    }
    return approvalAnswer;
  }

  /**
   * The call a waiting card shows.
   *
   * @param toolName      the MCP tool name
   * @param toolInput     the call as the card shows it now
   * @param proposedInput the call as the assistant made it
   * @param revision      how many times its text was changed
   */
  record ShownCall(String toolName, String toolInput, String proposedInput, int revision) {
  }

  /**
   * @param id       the call identifier
   * @param username the user who reads it
   * @return the call the card shows, or null when the card doesn't wait for
   *         this user or has no text to edit
   */
  ShownCall getShownCall(String id, String username) {
    UserToolApprovalRequest approvalRequest = id == null ? null : userRequests.get(id);
    UserToolApprovalAnswer approvalAnswer = id == null ? null : userAnswers.get(id);
    if (approvalRequest == null || approvalAnswer == null || username == null
        || !username.equals(approvalRequest.getUsername())) {
      return null;
    }
    synchronized (approvalRequest) {
      if (!isWaiting(approvalRequest, approvalAnswer) || approvalRequest.getProposedInput() == null
          || approvalRequest.getGrantRequest() == null) {
        return null;
      }
      return new ShownCall(approvalRequest.getGrantRequest().toolName(),
                           approvalRequest.getToolInput(),
                           approvalRequest.getProposedInput(),
                           approvalRequest.getRevision());
    }
  }

  /**
   * Changes the call a waiting card shows, and publishes the card again with
   * its new revision (EXO-98632). An answer given for an earlier revision
   * approves nothing any more. The text is stored under the card's lock and
   * published outside it, under the card's publication lock, which its end
   * takes too: a page never receives an edit after the end.
   *
   * @param id        the call identifier
   * @param username  the user who edits, the one the card is shown to
   * @param revision  the revision the edit was made on
   * @param toolInput the whole call with its new text, already checked
   * @return the card's revision after the edit, or empty when nothing was
   *         changed: the card doesn't wait for this user, has no text to edit,
   *         or shows another revision
   */
  OptionalInt editCard(String id, String username, int revision, String toolInput) {
    UserToolApprovalRequest approvalRequest = id == null ? null : userRequests.get(id);
    UserToolApprovalAnswer approvalAnswer = id == null ? null : userAnswers.get(id);
    if (approvalRequest == null || approvalAnswer == null || username == null
        || !username.equals(approvalRequest.getUsername())) {
      return OptionalInt.empty();
    }
    // read outside the card's lock, which the timeout checker takes for every
    // card
    String publishedInput = StringUtils.defaultIfBlank(redactBase64ForPublication(toolInput), "");
    Map<String, String> changes = new HashMap<>();
    putProposedInput(changes, approvalRequest.getProposedInput());
    int edited = revision + 1;
    synchronized (approvalRequest.getPublicationLock()) {
      Map<String, String> parameters;
      synchronized (approvalRequest) {
        if (!isWaiting(approvalRequest, approvalAnswer) || approvalRequest.getRevision() != revision
            || approvalRequest.getProposedInput() == null || approvalRequest.getPublishedParameters() == null) {
          return OptionalInt.empty();
        }
        parameters = new HashMap<>(approvalRequest.getPublishedParameters());
        parameters.putAll(changes);
        parameters.put(AI_AGENT_TOOL_INPUT_PARAM, publishedInput);
        parameters.put(AI_AGENT_TOOL_REVISION_PARAM, String.valueOf(edited));
        // an edit gives the card no more time
        parameters.put(AI_AGENT_TOOL_WAITS_UNTIL_PARAM, String.valueOf(approvalRequest.getStart() + timeout));
        // a standing approval is given for a call as the assistant makes it
        parameters.put(AI_AGENT_TOOL_GRANTABLE_PARAM, "false");
        approvalRequest.setToolInput(toolInput);
        approvalRequest.setRevision(edited);
        approvalRequest.setPublishedParameters(new HashMap<>(parameters));
      }
      publishEdit(id, username, parameters);
    }
    return OptionalInt.of(edited);
  }

  /**
   * Tells an edit to the platform listeners, then to the pages: a page asks
   * for the card's details as soon as it knows the edit, and the listeners give
   * them. The edit counts already, so a failure is only logged, and one
   * doesn't prevent the other.
   *
   * @param id         the call identifier
   * @param username   the user the card is shown to
   * @param parameters the card as it is now
   */
  private void publishEdit(String id, String username, Map<String, String> parameters) {
    try {
      listenerService.broadcast(AI_AGENT_TOOL_EXECUTION_EVENT, username, new HashMap<>(parameters));
    } catch (Exception | LinkageError e) {
      log.warn("The edit of approval request '{}' couldn't be told to every listener", id, e);
    }
    try {
      continuationService.sendMessage(username, COMETD_CHANNEL, JsonUtils.toJsonString(parameters));
    } catch (RuntimeException e) {
      log.warn("The edit of approval request '{}' couldn't be sent to its user's pages", id, e);
    }
  }

  /**
   * To be called with the card's lock held.
   *
   * @param approvalRequest the card
   * @param approvalAnswer its answer
   * @return whether the card still waits for its answer
   */
  private static boolean isWaiting(UserToolApprovalRequest approvalRequest, UserToolApprovalAnswer approvalAnswer) {
    return !approvalRequest.isEnded() && !approvalRequest.isStopped() && !approvalAnswer.isAnswered()
           && !approvalAnswer.isClaimed();
  }

  /**
   * Tells whether a call from an outside AI app can wait for its user's
   * approval on the platform: an add-on keeps such approvals.
   *
   * @return true when exactly one approval store is installed
   */
  public boolean isOutsideChatApprovalAvailable() {
    return getApprovalStore() != null;
  }

  /**
   * Records a call from an outside AI app that starts waiting for its user's
   * approval on the platform, before the call is traced as asking for it, so
   * that the approval exists for whoever reacts to that trace.
   *
   * @param id        the call identifier
   * @param toolName  the MCP tool name
   * @param toolInput the call input
   * @param username  the user who approves the call, the one it runs as
   * @param clientId  the OAuth client id of the outside app, may be null
   * @return true when the call was recorded, false when the user already has
   *         a call of this tool waiting
   * @throws ToolRefusalException  when the store fails to register it: the call
   *           is refused with a fixed text, its cause logged
   * @throws IllegalStateException when no approval store, or several, are
   *           installed
   */
  public boolean recordOutsideChatApproval(String id, String toolName, String toolInput, String username, String clientId) {
    McpToolApprovalStore approvalStore = getRequiredApprovalStore();
    try {
      return approvalStore.register(new McpToolWaitingApproval(id, username, toolName, toolInput, clientId, timeout));
    } catch (RuntimeException e) {
      log.warn("Approval store failed to register the call '{}' of tool '{}', the call is refused", id, toolName, e);
      throw new ToolRefusalException(OUTSIDE_CHAT_UNAVAILABLE_EXPLANATION);
    }
  }

  /**
   * Waits for the answer to a call recorded by
   * {@link #recordOutsideChatApproval(String, String, String, String, String)}:
   * it checks the store every {@code timeoutCheckInterval}, which tells the
   * store the call still waits, and sends the caller its progress at each
   * check when the request carried a progress token. Once {@code timeout} has
   * passed with no answer, the call is expired, unless an answer came first,
   * which the call then follows. The store forgets the call once its final
   * state is read. A check that fails counts as one more check with no answer;
   * an expiry that fails refuses the call with a fixed text, its cause logged;
   * a store that fails to forget the call changes nothing to its outcome.
   * <p>
   * No monitor is held while waiting: the store is another add-on's, and its
   * checks read the database.
   * <p>
   * {@code beforeWait} runs first, inside the scope that forgets the call: when
   * it throws, the call is forgotten and the exception goes on, so that a call
   * nobody waits on is never left in the store.
   *
   * @param id          the call identifier
   * @param toolContext the call's tool context, may be null
   * @param beforeWait  what runs once the call is recorded and before the wait
   *                      starts, may be null
   * @return true when the user approved the call, false when they denied it
   * @throws UserToolTimeoutException when the call expired with no answer
   * @throws ToolRefusalException     when the store fails to expire it
   * @throws IllegalStateException    when no approval store, or several, are
   *           installed
   */
  public boolean awaitOutsideChatApproval(String id, ToolContext toolContext, Runnable beforeWait) {
    McpToolApprovalStore approvalStore = getRequiredApprovalStore();
    try {
      if (beforeWait != null) {
        beforeWait.run();
      }
      McpToolApprovalState state = waitForAnswer(approvalStore, id, toolContext);
      if (state == McpToolApprovalState.WAITING) {
        state = expire(approvalStore, id);
      }
      return switch (state) {
      case APPROVED -> true;
      case DENIED -> false;
      case null, default -> throw new UserToolTimeoutException(outsideChatTimeoutExplanation(approvalStore));
      };
    } finally {
      forget(approvalStore, id);
    }
  }

  /**
   * Publishes the answer a call from an outside AI app got on the platform,
   * as the chat card's answer is published: to the approver's chat channel and
   * to the platform listeners, with no conversation and no standing approval.
   *
   * @param grantRequest the call as the server resolved it
   * @param toolName     the tool name the call's other steps carry, the Java
   *                       method name, so that one call is one operation
   * @param approver     the user who answered, the one the call runs as
   * @param approved     whether the call was approved
   */
  public void traceOutsideChatApprovalAnswer(McpToolGrantRequest grantRequest, String toolName, String approver, boolean approved) {
    UserToolApprovalAnswer approvalAnswer = new UserToolApprovalAnswer(approver);
    approvalAnswer.setAnswered(true);
    approvalAnswer.setApproved(approved);
    UserToolApprovalRequest approvalRequest = new UserToolApprovalRequest(approver);
    approvalRequest.setGrantRequest(grantRequest);
    approvalRequest.setToolInput(grantRequest.toolInput());
    sendApprovalAnswer(grantRequest.requestId(), null, toolName, approver, approvalAnswer, approvalRequest);
  }

  /**
   * Ends the cards of an answer that was stopped, by the user or by the server
   * (EXO-98324), and remembers the stop so that a call of that answer that
   * needs an approval and comes later is refused, for as long as a card waits
   * and within the user's {@value #MAX_STOPPED_ANSWERS_PER_USER} latest stops.
   * The cards of this server node only are ended. Nothing of another user, conversation or answer is
   * touched: with a turn id, only the calls of that turn are stopped, whatever
   * their conversation; without one, only the calls of the conversation that
   * have no turn, so a conversation is given alone only when it holds that one
   * answer, as an asked agent's does. A card already answered keeps its answer,
   * and an "Always allow" its standing approval, but the call is checked again
   * before its tool starts ({@link #checkNotStopped}).
   *
   * @param username       the user the answer is for
   * @param conversationId the conversation of the answer
   * @param turnId         the chat turn of the answer, may be null
   * @return how many waiting cards were ended
   */
  public int stopCards(String username, String conversationId, String turnId) {
    StoppedAnswer answer = StoppedAnswer.of(username, conversationId, turnId);
    if (answer == null) {
      return 0;
    }
    rememberStopped(answer);
    int ended = 0;
    for (Map.Entry<String, UserToolApprovalRequest> entry : userRequests.entrySet()) {
      UserToolApprovalRequest approvalRequest = entry.getValue();
      UserToolApprovalAnswer approvalAnswer = userAnswers.get(entry.getKey());
      if (approvalAnswer != null && answer.equals(approvalRequest.getAnswer())) {
        synchronized (approvalRequest) {
          if (isWaiting(approvalRequest, approvalAnswer)) {
            approvalRequest.setStopped(true);
            approvalRequest.notifyAll();
            ended++;
          }
        }
      }
    }
    return ended;
  }

  /**
   * Refuses a call whose answer was stopped (EXO-98324).
   *
   * @param username       the user the answer is for
   * @param conversationId the conversation of the call
   * @param turnId         the chat turn of the call, may be null
   * @throws UserToolStoppedException when that answer was stopped
   */
  public void checkNotStopped(String username, String conversationId, String turnId) {
    StoppedAnswer answer = StoppedAnswer.of(username, conversationId, turnId);
    Map<StoppedAnswer, Long> userStops = answer == null ? null : stoppedAnswers.get(answer.username());
    if (userStops == null) {
      return;
    }
    synchronized (userStops) {
      Long stoppedAt = userStops.get(answer);
      if (stoppedAt == null || System.currentTimeMillis() - stoppedAt > timeout) {
        return;
      }
    }
    throw new UserToolStoppedException(STOPPED_RESULT);
  }

  /**
   * Remembers a stopped answer for as long as a card waits, once the expired
   * ones are dropped. Each user has their own bound, so that one user's stops
   * never make another's forgotten.
   *
   * @param answer the stopped answer
   */
  private void rememberStopped(StoppedAnswer answer) {
    long now = System.currentTimeMillis();
    stoppedAnswers.compute(answer.username(), (username, known) -> {
      Map<StoppedAnswer, Long> userStops = known == null ? new LinkedHashMap<>() : known;
      synchronized (userStops) {
        userStops.values().removeIf(stoppedAt -> now - stoppedAt > timeout);
        // put again at the end, as the newest
        userStops.remove(answer);
        if (userStops.size() >= MAX_STOPPED_ANSWERS_PER_USER) {
          userStops.remove(userStops.keySet().iterator().next());
        }
        userStops.put(answer, now);
      }
      return userStops;
    });
  }

  /**
   * Frees the stops no call can meet any more, whether or not their user comes
   * back. Never throws: it runs in the check that wakes every waiting card,
   * which an exception would end.
   */
  void forgetExpiredStops() {
    try {
      long now = System.currentTimeMillis();
      for (String username : stoppedAnswers.keySet()) {
        stoppedAnswers.computeIfPresent(username, (key, userStops) -> {
          synchronized (userStops) {
            userStops.values().removeIf(stoppedAt -> now - stoppedAt > timeout);
            return userStops.isEmpty() ? null : userStops;
          }
        });
      }
    } catch (RuntimeException e) {
      log.warn("The expired stops of answers couldn't be freed", e);
    }
  }

  /**
   * Sends again the user's cards still waiting in a conversation to the
   * user's pages (EXO-97384): a page opened after a card was raised, from its
   * notification, never got it. Each card goes as it is now, marked
   * {@code resent}, to its own user's channel only, and is told to no
   * listener: it is no new card. A card answered or being answered is not
   * sent; one answered while it is sent is marked so that a page already
   * showing its answer keeps it.
   *
   * @param username the user asking, whose own cards only are sent
   * @param conversationId the conversation the page shows
   * @return how many cards were sent again
   */
  public int resendWaitingCards(String username, String conversationId) {
    if (username == null || conversationId == null) {
      return 0;
    }
    int sent = 0;
    for (Map.Entry<String, UserToolApprovalRequest> entry : userRequests.entrySet()) {
      UserToolApprovalRequest approvalRequest = entry.getValue();
      if (username.equals(approvalRequest.getUsername()) && conversationId.equals(approvalRequest.getConversationId())
          && resendWaitingCard(approvalRequest, userAnswers.get(entry.getKey()))) {
        sent++;
      }
    }
    return sent;
  }

  /**
   * Sends a card again as it is now, unless it doesn't wait any more.
   *
   * @param approvalRequest the card
   * @param approvalAnswer  its answer, may be null
   * @return whether it was sent
   */
  private boolean resendWaitingCard(UserToolApprovalRequest approvalRequest, UserToolApprovalAnswer approvalAnswer) {
    synchronized (approvalRequest.getPublicationLock()) {
      Map<String, String> parameters;
      synchronized (approvalRequest) {
        if (approvalRequest.getPublishedParameters() == null || approvalRequest.isEnded() || approvalRequest.isStopped()
            || (approvalAnswer != null && !isWaiting(approvalRequest, approvalAnswer))) {
          return false;
        }
        parameters = new HashMap<>(approvalRequest.getPublishedParameters());
      }
      parameters.put(AI_AGENT_TOOL_RESENT_PARAM, "true");
      continuationService.sendMessage(approvalRequest.getUsername(), COMETD_CHANNEL, JsonUtils.toJsonString(parameters));
      return true;
    }
  }

  /**
   * Marks a pending card of the user as kept for later once its wait ends,
   * instead of timing out (EXO-97384): the user is away, told by a
   * notification, and finds the call waiting in their alerts whenever they
   * come back. An answer given before the wait ends still counts. Only a
   * flag is written, under the card's lock.
   *
   * @param id the card's request id
   * @param username the user asking, who must be the card's
   * @return false when the user has no pending card with this id, or when its
   *         wait ended
   */
  public boolean keepOnTimeout(String id, String username) {
    if (id == null || username == null) {
      return false;
    }
    UserToolApprovalRequest approvalRequest = userRequests.get(id);
    if (approvalRequest == null || !username.equals(approvalRequest.getUsername())) {
      return false;
    }
    synchronized (approvalRequest) {
      if (approvalRequest.isEnded()) {
        return false;
      }
      approvalRequest.setKeepOnTimeout(true);
    }
    return true;
  }

  /**
   * Marks a waiting card as kept for later once its wait ends, while its user
   * changes its text (EXO-98632), or removes that mark. The mark stays once a
   * text was accepted, and the one of a user who is away is never removed. A
   * card has one mark for all the pages of its user: closing the text on one
   * page removes it for another where it is still open.
   *
   * @param id       the card's request id
   * @param username the user asking, who must be the card's
   * @param keep     true when the text is opened, false when the user closes it
   *                   with no change
   * @return whether the card still waits for this user and has a text to edit
   */
  public boolean keepForEdit(String id, String username, boolean keep) {
    UserToolApprovalRequest approvalRequest = id == null ? null : userRequests.get(id);
    UserToolApprovalAnswer approvalAnswer = id == null ? null : userAnswers.get(id);
    if (approvalRequest == null || approvalAnswer == null || username == null
        || !username.equals(approvalRequest.getUsername())) {
      return false;
    }
    synchronized (approvalRequest) {
      if (!isWaiting(approvalRequest, approvalAnswer) || approvalRequest.getProposedInput() == null) {
        return false;
      }
      if (keep || approvalRequest.getRevision() == 0) {
        approvalRequest.setKeepForEdit(keep);
      }
    }
    return true;
  }

  /**
   * Records a plain approve or deny answer.
   *
   * @param id         the call identifier
   * @param wsClientId the CometD client that sent the answer
   * @param approved   the answer
   * @throws IllegalAccessException when the client isn't subscribed as the
   *                                  requesting user
   */
  public void receiveAnswer(String id, String wsClientId, boolean approved) throws IllegalAccessException {
    receiveAnswer(id, wsClientId, approved, false, null);
  }

  /**
   * Records an answer to a pending card. Only the client subscribed as the
   * requesting user may answer, and only the first answer counts: the card
   * resends its answer every half second until it is confirmed, so a later
   * copy changes nothing and never creates a second grant. An "Always allow"
   * answer approves the call and, when the card was grantable and the choice
   * valid, creates the standing approval from the pending call; otherwise it
   * approves the call once, creates nothing, and is logged. An answer to a card
   * whose own answer was stopped changes nothing either. The grant is
   * created outside the card's lock: its store may be slow, and the lock is the
   * one the timeout checker takes to wake every pending card.
   *
   * @param id         the call identifier
   * @param wsClientId the CometD client that sent the answer
   * @param approved   whether the call is approved
   * @param always     whether the answer is "Always allow"
   * @param choice     the checked "Always allow" choice, null when invalid
   * @throws IllegalAccessException when the client isn't subscribed as the
   *                                  requesting user
   */
  public void receiveAnswer(String id,
                            String wsClientId,
                            boolean approved,
                            boolean always,
                            McpToolGrantChoice choice) throws IllegalAccessException {
    receiveAnswer(id, wsClientId, approved, always, false, choice, false, null, 0);
  }

  /**
   * Records that the user keeps a pending card for later: the call is neither
   * run nor declined, and the waiter ends with {@link UserToolKeptException}.
   * The same checks as any answer apply: only the client subscribed as the
   * requesting user may answer, and only the first answer counts.
   *
   * @param id         the call identifier
   * @param wsClientId the CometD client that sent the answer
   * @throws IllegalAccessException when the client isn't subscribed as the
   *                                  requesting user
   */
  public void receiveKeepAnswer(String id, String wsClientId) throws IllegalAccessException {
    receiveKeepAnswer(id, wsClientId, 0);
  }

  /**
   * Keeps for later a card whose text may have been edited (EXO-98632).
   *
   * @param id         the call identifier
   * @param wsClientId the CometD client that sent the answer
   * @param revision   the revision the page shows
   * @throws IllegalAccessException when the client isn't subscribed as the
   *                                  requesting user
   */
  void receiveKeepAnswer(String id, String wsClientId, int revision) throws IllegalAccessException {
    receiveAnswer(id, wsClientId, false, false, true, null, false, null, revision);
  }

  /**
   * Records a yes to one revision of a card (EXO-98632).
   *
   * @param id         the call identifier
   * @param wsClientId the CometD client that sent the answer
   * @param revision   the revision the page shows
   * @throws IllegalAccessException when the client isn't subscribed as the
   *                                  requesting user
   */
  void receiveEditedAnswer(String id, String wsClientId, int revision) throws IllegalAccessException {
    receiveAnswer(id, wsClientId, true, false, false, null, false, null, revision);
  }

  /**
   * Records a yes that names the items it accepts, on a card that asks it. The
   * same checks as any answer apply. When the numbers aren't right, or the card
   * asks for none, nothing is approved and no standing approval is created.
   *
   * @param id         the call identifier
   * @param wsClientId the CometD client that sent the answer
   * @param items      the accepted items, null when they can't be read
   * @param always     whether the answer is "Always allow" too
   * @param choice     the checked "Always allow" choice, null when invalid
   * @throws IllegalAccessException when the client isn't subscribed as the
   *                                  requesting user
   */
  public void receiveItemsAnswer(String id,
                                 String wsClientId,
                                 AcceptedItems items,
                                 boolean always,
                                 McpToolGrantChoice choice) throws IllegalAccessException {
    receiveAnswer(id, wsClientId, true, always, false, choice, true, items, 0);
  }

  /**
   * Records an answer to a pending card: approve or deny, keep for later, or
   * "Always allow", whose grant is created outside the card's lock.
   *
   * @param id         the call identifier
   * @param wsClientId the CometD client that sent the answer
   * @param approved   whether the call is approved
   * @param always     whether the answer is "Always allow"
   * @param kept       whether the card is kept for later, never approved then
   * @param choice     the checked "Always allow" choice, null when invalid
   * @param itemsNamed whether the answer is one that names items
   * @param items      the accepted items, null when it names none or they
   *                     can't be read
   * @param revision   the revision of the card's text it was given for, 0 for a
   *                     card never edited; not looked at for a no. For
   *                     another one, nothing is recorded and the card is sent
   *                     again
   * @throws IllegalAccessException when the client isn't subscribed as the
   *                                  requesting user
   */
  private void receiveAnswer(String id, // NOSONAR the answer's parts, each one its own
                             String wsClientId,
                             boolean approved,
                             boolean always,
                             boolean kept,
                             McpToolGrantChoice choice,
                             boolean itemsNamed,
                             AcceptedItems items,
                             int revision) throws IllegalAccessException {
    UserToolApprovalRequest approvalRequest = userRequests.get(id);
    UserToolApprovalAnswer approvalAnswer = userAnswers.get(id);
    if (approvalAnswer == null || approvalRequest == null) {
      throw new IllegalStateException("An attempt to answer a Tool Execution Approval request with id '%s' which doesn't exists".formatted(id));
    } else if (!continuationBayeux.isSubscribed(approvalAnswer.getUsername(), wsClientId)) {
      throw new IllegalAccessException("User '%s' isn't subscribed with a valid WebSocket token.".formatted(approvalAnswer.getUsername()));
    }
    boolean outdated;
    boolean told = false;
    synchronized (approvalRequest) {
      if (!isWaiting(approvalRequest, approvalAnswer)) {
        return;
      }
      // given for another text than the one the card has now
      outdated = (approved || kept) && approvalRequest.getRevision() != revision;
      if (outdated) {
        // a page repeats its answer: once told, it takes no other lock. One
        // that names no revision that can be read is told nothing
        told = revision < 0 || !approvalRequest.tellRevision(wsClientId);
      }
      if (!outdated && recordAnswer(approvalRequest, approvalAnswer, approved, always, kept, itemsNamed, items)) {
        return;
      }
    }
    if (outdated) {
      if (!told) {
        // outside the card's lock
        sendCurrentCard(id, approvalRequest, approvalAnswer);
      }
      return;
    }
    McpToolGrant grant = null;
    try {
      grant = createGrant(id, approvalRequest, choice);
    } finally {
      synchronized (approvalRequest) {
        approvalAnswer.setGrant(grant);
        approvalAnswer.setApproved(true);
        approvalAnswer.setAnswered(true);
        approvalRequest.notifyAll();
      }
    }
  }

  /**
   * Records an answer to a waiting card, with the card's lock held.
   *
   * @param approvalRequest the card
   * @param approvalAnswer  its answer
   * @param approved        whether the call is approved
   * @param always          whether the answer is "Always allow"
   * @param kept            whether the card is kept for later
   * @param itemsNamed      whether the answer is one that names items
   * @param items           the accepted items, may be null
   * @return false when the answer is only claimed: the caller creates its
   *         standing approval, then records it
   */
  private boolean recordAnswer(UserToolApprovalRequest approvalRequest, // NOSONAR the answer's parts, each one its own
                               UserToolApprovalAnswer approvalAnswer,
                               boolean approved,
                               boolean always,
                               boolean kept,
                               boolean itemsNamed,
                               AcceptedItems items) {
    if (approved && !isChoiceRight(approvalRequest, itemsNamed, items)) {
      // before any standing approval: the page may be older than the server
      approvalAnswer.setChoiceMissing(true);
      approvalAnswer.setAnswered(true);
      approvalRequest.notifyAll();
      return true;
    }
    approvalAnswer.setAcceptedItems(items);
    if (!always) {
      approvalAnswer.setAnswered(true);
      approvalAnswer.setKept(kept);
      approvalAnswer.setApproved(approved);
      approvalRequest.notifyAll();
      return true;
    } else if (approvalRequest.isTimedOut(timeout)) {
      // the waiter may already have given up: no grant for a timed-out card
      return true;
    }
    approvalAnswer.setClaimed(true);
    return false;
  }

  /**
   * @param approvalRequest the card
   * @param itemsNamed whether the yes is one that names items
   * @param items the items it accepts, null when they can't be read
   * @return whether the yes names items of the call when the card asks it, and
   *         none otherwise
   */
  private static boolean isChoiceRight(UserToolApprovalRequest approvalRequest, boolean itemsNamed, AcceptedItems items) {
    int itemCount = approvalRequest.getItemCount();
    if (itemCount == 0) {
      return !itemsNamed;
    }
    // all of them is the server's word, never an answer's
    return items != null && !items.all() && items.isWithin(itemCount);
  }

  /**
   * Publishes one step of a tool call to the user's chat and to the platform
   * listeners ({@code ai-agent-tool-execution}). A call run under a standing
   * approval carries the grant id and its owner type; a call whose acting
   * identity is known carries who acted, for whom, through which agents and
   * on which trigger; a call a person approved carries who did, from the start
   * of its tool on; a call made for a proposal or in an agent run carries its
   * id on every step. The event's source stays the subject of the call.
   *
   * @param toolExecution the step to publish
   */
  public void traceToolExecution(UserToolExecution toolExecution) {
    String username = toolExecution.getUsername();
    Map<String, String> parameters = new HashMap<>();
    parameters.put(AI_AGENT_TOOL_ID_PARAM, toolExecution.getId());
    parameters.put(AI_AGENT_TOOL_CONVERSATION_ID_PARAM, StringUtils.defaultIfBlank(toolExecution.getConversationId(), ""));
    parameters.put(AI_AGENT_TOOL_START_TIME_PARAM, String.valueOf(toolExecution.getStartTime()));
    parameters.put(AI_AGENT_TOOL_DURATION_PARAM, String.valueOf(System.currentTimeMillis() - toolExecution.getStartTime()));
    parameters.put(AI_AGENT_TOOL_TYPE_PARAM, toolExecution.getToolExecutionType().name());
    parameters.put(AI_AGENT_TOOL_NAME_PARAM, StringUtils.defaultIfBlank(toolExecution.getToolName(), ""));
    parameters.put(AI_AGENT_TOOL_INPUT_PARAM, StringUtils.defaultIfBlank(redactBase64ForPublication(toolExecution.getToolInput()), ""));
    parameters.put(AI_AGENT_TOOL_OUTPUT_PARAM, StringUtils.defaultIfBlank(toolExecution.getToolOutput(), ""));
    parameters.put(AI_AGENT_TOOL_EXEC_COMPLETED_PARAM, String.valueOf(toolExecution.isCompleted()));
    parameters.put(AI_AGENT_TOOL_USERNAME_PARAM, username);
    if (toolExecution.getGrantId() != null) {
      parameters.put(AI_AGENT_TOOL_GRANT_ID_PARAM, String.valueOf(toolExecution.getGrantId()));
      parameters.put(AI_AGENT_TOOL_GRANT_OWNER_TYPE_PARAM, StringUtils.defaultIfBlank(toolExecution.getGrantOwnerType(), ""));
    }
    if (StringUtils.isNotBlank(toolExecution.getAgentNameId())) {
      parameters.put(AI_AGENT_TOOL_AGENT_NAME_ID_PARAM, toolExecution.getAgentNameId());
    }
    if (StringUtils.isNotBlank(toolExecution.getApprovedBy())) {
      parameters.put(AI_AGENT_TOOL_APPROVED_BY_PARAM, toolExecution.getApprovedBy());
    }
    if (toolExecution.getProposalId() != null) {
      parameters.put(AI_AGENT_TOOL_PROPOSAL_ID_PARAM, String.valueOf(toolExecution.getProposalId()));
    }
    if (toolExecution.getRunId() != null) {
      parameters.put(AI_AGENT_TOOL_RUN_ID_PARAM, String.valueOf(toolExecution.getRunId()));
    }
    putProposedInput(parameters, toolExecution.getProposedInput());
    putTurnId(parameters, toolExecution.getTurnId());
    putRetryMessageId(parameters);
    putCallId(parameters);
    if (toolExecution.getActorUserName() != null) {
      parameters.put(AI_AGENT_TOOL_ACTOR_USER_NAME_PARAM, toolExecution.getActorUserName());
      parameters.put(AI_AGENT_TOOL_ACTOR_KIND_PARAM, StringUtils.defaultString(toolExecution.getActorKind()));
      parameters.put(AI_AGENT_TOOL_AGENT_CHAIN_PARAM, toAgentChainJson(toolExecution.getAgentChain()));
      parameters.put(AI_AGENT_TOOL_ORIGIN_PARAM, StringUtils.defaultString(toolExecution.getOrigin()));
      if (toolExecution.getOnBehalfOf() != null) {
        parameters.put(AI_AGENT_TOOL_ON_BEHALF_OF_PARAM, toolExecution.getOnBehalfOf());
      }
    }
    continuationService.sendMessage(username,
                                    COMETD_CHANNEL,
                                    JsonUtils.toJsonString(parameters));
    // for the listeners only: a page that did not start the turn would take the
    // step for an earlier turn's
    putTurnId(parameters, getCurrentTurnId());
    listenerService.broadcast(AI_AGENT_TOOL_EXECUTION_EVENT, username, parameters);
  }

  /**
   * Builds the standing approval of an "Always allow" answer, or explains in
   * the log why the call is only approved once.
   *
   * @param id              the call identifier
   * @param approvalRequest the pending card
   * @param choice          the checked choice, null when invalid
   * @return the created grant, or null
   */
  // The answer arrives on a CometD thread with no portal container bound: the
  // grant store reads settings and writes a row, which need one
  @ContainerTransactional
  McpToolGrant createGrant(String id, UserToolApprovalRequest approvalRequest, McpToolGrantChoice choice) {
    return buildGrant(id, approvalRequest, choice);
  }

  /**
   * The body of {@link #createGrant}, outside the woven container binding, so
   * that it can be tested without booting a kernel.
   *
   * @param id              the call identifier
   * @param approvalRequest the pending card
   * @param choice          the checked choice, null when invalid
   * @return the created grant, or null
   */
  McpToolGrant buildGrant(String id, UserToolApprovalRequest approvalRequest, McpToolGrantChoice choice) {
    if (!approvalRequest.isGrantable()) {
      log.info("'Always allow' answered on approval request '{}' whose card couldn't offer it: the call is approved once, no standing approval is created",
               id);
      return null;
    } else if (choice == null) {
      log.info("'Always allow' answered on approval request '{}' with a choice the card doesn't offer: the call is approved once, no standing approval is created",
               id);
      return null;
    }
    try {
      McpToolGrant grant = grantService.createGrant(approvalRequest.getGrantRequest(), choice, approvalRequest.getOfferedConstraint());
      log.info("Standing approval '{}' created by user '{}' for tool '{}' (agent: {}, limit: {}, expires: {})",
               grant == null ? null : grant.getId(),
               approvalRequest.getUsername(),
               approvalRequest.getGrantRequest().toolName(),
               grant == null ? null : grant.getAgentNameId(),
               grant == null ? null : grant.getConstraint(),
               grant == null ? null : grant.getExpiresAt());
      return grant;
    } catch (RuntimeException e) {
      log.warn("Standing approval for approval request '{}' couldn't be created: the call is approved once", id, e);
      return null;
    }
  }

  /**
   * @param approvalStore the approval store
   * @param id            the call identifier
   * @param toolContext   the call's tool context, may be null
   * @return the call's state once answered, or {@link McpToolApprovalState#WAITING}
   *         when the wait ended with no answer or was interrupted
   */
  private McpToolApprovalState waitForAnswer(McpToolApprovalStore approvalStore, String id, ToolContext toolContext) {
    long start = System.currentTimeMillis();
    long elapsed = 0;
    boolean checkFailed = false;
    McpToolApprovalState state = McpToolApprovalState.WAITING;
    while (state == McpToolApprovalState.WAITING && elapsed < timeout) {
      try {
        Thread.sleep(Math.min(timeoutCheckInterval, timeout - elapsed));
      } catch (InterruptedException _) {
        Thread.currentThread().interrupt();
        return McpToolApprovalState.WAITING;
      }
      McpToolApprovalState checkedState = null;
      try {
        checkedState = approvalStore.check(id);
      } catch (RuntimeException e) {
        // a failed check is a check with no answer: the next one may succeed,
        // and the expiry settles a store that keeps failing
        if (checkFailed) {
          log.debug("Approval store failed again to check the call '{}'", id, e);
        } else {
          log.warn("Approval store failed to check the call '{}', it keeps waiting", id, e);
          checkFailed = true;
        }
      }
      state = checkedState == null ? McpToolApprovalState.WAITING : checkedState;
      elapsed = System.currentTimeMillis() - start;
      if (state == McpToolApprovalState.WAITING) {
        sendProgress(toolContext, Math.min(elapsed, timeout));
      }
    }
    return state;
  }

  /**
   * @param approvalStore the approval store
   * @param id            the call identifier
   * @return the call's final state, as the store settles it
   * @throws ToolRefusalException when the store fails to expire the call
   */
  private McpToolApprovalState expire(McpToolApprovalStore approvalStore, String id) {
    try {
      return approvalStore.expire(id);
    } catch (RuntimeException e) {
      log.warn("Approval store failed to expire the call '{}', the call is refused", id, e);
      throw new ToolRefusalException(OUTSIDE_CHAT_UNAVAILABLE_EXPLANATION);
    }
  }

  /**
   * Lets the store forget a call whose final state was read; a failure is
   * logged and changes nothing to the call's outcome.
   *
   * @param approvalStore the approval store
   * @param id            the call identifier
   */
  private void forget(McpToolApprovalStore approvalStore, String id) {
    try {
      approvalStore.remove(id);
    } catch (RuntimeException e) {
      log.warn("Approval store failed to forget the call '{}'", id, e);
    }
  }

  /**
   * Sends the caller the progress of a waiting call, when its request carried
   * a progress token: the seconds elapsed out of the seconds of the wait. A
   * client may reset its own timeout on it. When the caller has gone, the
   * streamable transport catches the failed send and logs it as an error, once
   * per notification, and completes it normally: the wait goes on, and the
   * next notification is sent, and logged, again. The catch below sees only a
   * failure before the transport.
   *
   * @param toolContext the call's tool context, may be null
   * @param elapsed     the milliseconds waited so far
   */
  private void sendProgress(ToolContext toolContext, long elapsed) {
    Map<String, Object> context = toolContext == null ? null : toolContext.getContext();
    Object progressToken = context == null ? null : context.get(TOOL_CONTEXT_PROGRESS_TOKEN_KEY);
    if (progressToken == null || !(context.get(TOOL_CONTEXT_MCP_EXCHANGE_KEY) instanceof McpSyncServerExchange exchange)) {
      return;
    }
    try {
      exchange.progressNotification(new ProgressNotification(progressToken,
                                                             elapsed / MILLIS_PER_SECOND,
                                                             timeout / MILLIS_PER_SECOND,
                                                             OUTSIDE_CHAT_PROGRESS_MESSAGE));
    } catch (RuntimeException e) {
      log.debug("Progress of a call waiting for its approval on the platform could not be sent", e);
    }
  }

  /**
   * @param approvalStore the approval store
   * @return the text a call that expired unanswered ends with, which names
   *         where the user approves it when the store gives that place
   */
  private String outsideChatTimeoutExplanation(McpToolApprovalStore approvalStore) {
    String place = null;
    try {
      place = approvalStore.getApprovalPlace();
    } catch (RuntimeException e) {
      log.debug("Approval store failed to tell where a call is approved, the text names no place", e);
    }
    return StringUtils.isBlank(place) ? OUTSIDE_CHAT_TIMEOUT_EXPLANATION :
                                      OUTSIDE_CHAT_TIMEOUT_EXPLANATION
                                          + OUTSIDE_CHAT_APPROVAL_PLACE_EXPLANATION.formatted(place.trim());
  }

  /**
   * @return the installed approval store, or null when none, or several: the
   *         platform supports a single store, and the first time several are
   *         installed a warning names them and says that none is used
   */
  private McpToolApprovalStore getApprovalStore() {
    if (approvalStores == null) {
      return null;
    }
    McpToolApprovalStore approvalStore = approvalStores.getIfUnique();
    if (approvalStore == null && !severalStoresReported && approvalStores.stream().limit(2).count() > 1) {
      severalStoresReported = true;
      log.warn("Several approval stores are installed ({}): the platform supports a single one, so none is used and calls from outside AI apps can't wait for an approval on it",
               String.join(", ", beanFactory.getBeanNamesForType(McpToolApprovalStore.class)));
    }
    return approvalStore;
  }

  /**
   * @return the installed approval store
   * @throws IllegalStateException when no approval store, or several, are
   *           installed
   */
  private McpToolApprovalStore getRequiredApprovalStore() {
    McpToolApprovalStore approvalStore = getApprovalStore();
    if (approvalStore == null) {
      throw new IllegalStateException("No approval store keeps the approvals of calls from outside AI apps");
    }
    return approvalStore;
  }

  /**
   * Publishes a card to the user.
   *
   * @param id              the call identifier
   * @param conversationId  the chat conversation
   * @param turnId          the chat turn that started the call, published only
   *                          when non-blank and within the length bound
   * @param toolName        the tool name shown
   * @param toolInput       the call input shown
   * @param username        the user asked
   * @param approvalRequest the pending card
   */
  private void sendApprovalRequest(String id,
                                   String conversationId,
                                   String turnId,
                                   String toolName,
                                   String toolInput,
                                   String username,
                                   UserToolApprovalRequest approvalRequest) {
    Map<String, String> parameters = new HashMap<>();
    parameters.put(AI_AGENT_TOOL_ID_PARAM, id);
    parameters.put(AI_AGENT_TOOL_CONVERSATION_ID_PARAM, StringUtils.defaultIfBlank(conversationId, ""));
    putTurnId(parameters, turnId);
    putRetryMessageId(parameters);
    putCallId(parameters);
    putProposalId(parameters);
    parameters.put(AI_AGENT_TOOL_TYPE_PARAM, UserToolRequestType.APPROVAL_REQUEST.name());
    parameters.put(AI_AGENT_TOOL_NAME_PARAM, StringUtils.defaultIfBlank(toolName, ""));
    putToolTitle(parameters, toolName);
    parameters.put(AI_AGENT_TOOL_INPUT_PARAM, StringUtils.defaultIfBlank(redactBase64ForPublication(toolInput), ""));
    parameters.put(AI_AGENT_TOOL_USERNAME_PARAM, StringUtils.defaultIfBlank(username, ""));
    parameters.put(AI_AGENT_TOOL_GRANTABLE_PARAM, String.valueOf(approvalRequest.isGrantable()));
    if (approvalRequest.getItemCount() > 0) {
      parameters.put(AI_AGENT_TOOL_ITEM_COUNT_PARAM, String.valueOf(approvalRequest.getItemCount()));
    }
    if (approvalRequest.isGrantable()) {
      // the card offers only the durations the server accepts
      parameters.put(AI_AGENT_TOOL_GRANT_MAX_DAYS_PARAM, String.valueOf(grantService.getMaxDays()));
    }
    McpToolGrantRequest grantRequest = approvalRequest.getGrantRequest();
    if (approvalRequest.isGrantable() && StringUtils.isNotBlank(grantRequest.agentNameId())) {
      parameters.put(AI_AGENT_TOOL_AGENT_NAME_ID_PARAM, grantRequest.agentNameId());
    }
    McpToolGrantConstraint offeredConstraint = approvalRequest.getOfferedConstraint();
    if (offeredConstraint != null) {
      parameters.put(AI_AGENT_TOOL_GRANT_CONSTRAINT_KIND_PARAM, offeredConstraint.kind());
      parameters.put(AI_AGENT_TOOL_GRANT_CONSTRAINT_VALUE_PARAM, offeredConstraint.value());
    }
    putActingIdentity(parameters, grantRequest);
    String message = JsonUtils.toJsonString(parameters);
    approvalRequest.setConversationId(conversationId);
    synchronized (approvalRequest.getPublicationLock()) {
      approvalRequest.setPublishedParameters(new HashMap<>(parameters));
      continuationService.sendMessage(username, COMETD_CHANNEL, message);
      listenerService.broadcast(AI_AGENT_TOOL_EXECUTION_EVENT, username, parameters);
    }
  }

  /**
   * Adds the title of the tool's definition to a card, which then reads as the
   * same call does once kept for later. A card without it keeps the title its
   * page makes from the tool's name: a definition that can't be read never holds
   * the card back.
   *
   * @param parameters the card's parameters
   * @param toolName   the tool name shown
   */
  private void putToolTitle(Map<String, String> parameters, String toolName) {
    if (toolServices == null || StringUtils.isBlank(toolName)) {
      return;
    }
    try {
      McpServerToolService toolService = toolServices.getIfAvailable();
      SimpleToolDefinition definition = toolService == null ? null : toolService.getToolDefinitionByMethodName(toolName);
      if (definition != null && StringUtils.isNotBlank(definition.getTitle())) {
        parameters.put(AI_AGENT_TOOL_TITLE_PARAM, definition.getTitle());
      }
    } catch (Exception e) { // NOSONAR a failed read may be a checked exception
      log.warn("The title of tool '{}' couldn't be read, its card is sent without it", toolName, e);
    }
  }

  /**
   * Publishes the answer of a card, with the standing approval it created.
   *
   * @param id             the call identifier
   * @param conversationId the chat conversation
   * @param toolName       the tool name shown
   * @param username       the user asked
   * @param approvalAnswer the answer
   * @param approvalRequest the card, with the call it shows now
   */
  private void sendApprovalAnswer(String id, // NOSONAR the card's parts, each one its own
                                  String conversationId,
                                  String toolName,
                                  String username,
                                  UserToolApprovalAnswer approvalAnswer,
                                  UserToolApprovalRequest approvalRequest) {
    McpToolGrantRequest grantRequest = approvalRequest.getGrantRequest();
    String toolInput = approvalRequest.getToolInput();
    Map<String, String> parameters = new HashMap<>();
    parameters.put(AI_AGENT_TOOL_ID_PARAM, id);
    parameters.put(AI_AGENT_TOOL_CONVERSATION_ID_PARAM, StringUtils.defaultIfBlank(conversationId, ""));
    parameters.put(AI_AGENT_TOOL_TYPE_PARAM, UserToolRequestType.APPROVAL_ANSWER.name());
    parameters.put(AI_AGENT_TOOL_NAME_PARAM, StringUtils.defaultIfBlank(toolName, ""));
    parameters.put(AI_AGENT_TOOL_INPUT_PARAM, String.valueOf(redactBase64ForPublication(toolInput)));
    parameters.put(AI_AGENT_TOOL_USERNAME_PARAM, StringUtils.defaultIfBlank(username, ""));
    parameters.put(AI_AGENT_TOOL_APPROVED_PARAM, String.valueOf(approvalAnswer.isApproved()));
    if (approvalAnswer.isApproved() && approvalAnswer.getAcceptedItems() != null) {
      parameters.put(AI_AGENT_TOOL_ACCEPTED_ITEMS_PARAM, approvalAnswer.getAcceptedItems().toValue());
    } else if (approvalAnswer.isChoiceMissing()) {
      // the user said yes: the page tells why nothing was done, not « declined »
      parameters.put(AI_AGENT_TOOL_CHOICE_MISSING_PARAM, "true");
    }
    McpToolGrant grant = approvalAnswer.getGrant();
    if (grant != null) {
      parameters.put(AI_AGENT_TOOL_GRANT_ID_PARAM, String.valueOf(grant.getId()));
      parameters.put(AI_AGENT_TOOL_GRANT_OWNER_TYPE_PARAM, String.valueOf(grant.getOwnerType()));
      if (grant.getExpiresAt() != null) {
        parameters.put(AI_AGENT_TOOL_GRANT_EXPIRES_AT_PARAM, String.valueOf(grant.getExpiresAt().toEpochMilli()));
      }
    }
    if (approvalRequest.getRevision() > 0) {
      parameters.put(AI_AGENT_TOOL_REVISION_PARAM, String.valueOf(approvalRequest.getRevision()));
      putProposedInput(parameters, approvalRequest.getProposedInput());
    }
    putRetryMessageId(parameters);
    putCallId(parameters);
    putProposalId(parameters);
    putActingIdentity(parameters, grantRequest);
    continuationService.sendMessage(username,
                                    COMETD_CHANNEL,
                                    JsonUtils.toJsonString(parameters));
    listenerService.broadcast(AI_AGENT_TOOL_EXECUTION_EVENT, username, parameters);
  }

  /**
   * Publishes that a card ended with no run: it timed out, the user kept it
   * for later, or its answer was stopped.
   *
   * @param type           {@link UserToolRequestType#APPROVAL_TIMEOUT},
   *                         {@link UserToolRequestType#APPROVAL_KEPT} or
   *                         {@link UserToolRequestType#APPROVAL_STOPPED}
   * @param id             the call identifier
   * @param conversationId the chat conversation
   * @param turnId         the chat turn, published with a stopped answer only,
   *                         null otherwise
   * @param toolName       the tool name shown
   * @param username       the user asked
   * @param approvalRequest the card, with the call it shows now
   */
  private void sendApprovalEnd(UserToolRequestType type, // NOSONAR the card's parts, each one its own
                               String id,
                               String conversationId,
                               String turnId,
                               String toolName,
                               String username,
                               UserToolApprovalRequest approvalRequest) {
    McpToolGrantRequest grantRequest = approvalRequest.getGrantRequest();
    String toolInput = approvalRequest.getToolInput();
    Map<String, String> parameters = new HashMap<>(Map.of(AI_AGENT_TOOL_ID_PARAM,
                                                          id,
                                                          AI_AGENT_TOOL_CONVERSATION_ID_PARAM,
                                                          StringUtils.defaultIfBlank(conversationId, ""),
                                                          AI_AGENT_TOOL_TYPE_PARAM,
                                                          type.name(),
                                                          AI_AGENT_TOOL_NAME_PARAM,
                                                          StringUtils.defaultIfBlank(toolName, ""),
                                                          AI_AGENT_TOOL_INPUT_PARAM,
                                                          String.valueOf(redactBase64ForPublication(toolInput)),
                                                          AI_AGENT_TOOL_USERNAME_PARAM,
                                                          StringUtils.defaultIfBlank(username, "")));
    putTurnId(parameters, turnId);
    putRetryMessageId(parameters);
    putCallId(parameters);
    putProposalId(parameters);
    if (approvalRequest.getRevision() > 0) {
      parameters.put(AI_AGENT_TOOL_REVISION_PARAM, String.valueOf(approvalRequest.getRevision()));
      putProposedInput(parameters, approvalRequest.getProposedInput());
    }
    putActingIdentity(parameters, grantRequest);
    continuationService.sendMessage(username,
                                    COMETD_CHANNEL,
                                    JsonUtils.toJsonString(parameters));
    listenerService.broadcast(AI_AGENT_TOOL_EXECUTION_EVENT, username, parameters);
  }

  /**
   * @param parameters    the parameters of a step
   * @param proposedInput the call as the assistant made it, or null when its
   *                        text wasn't edited
   */
  private static void putProposedInput(Map<String, String> parameters, String proposedInput) {
    if (proposedInput != null) {
      parameters.put(AI_AGENT_TOOL_PROPOSED_INPUT_PARAM, String.valueOf(redactBase64ForPublication(proposedInput)));
    }
  }

  /**
   * Adds to a step's payload the internal client's own id of the call, when the
   * call came with one. Each step is published by the thread of its call.
   *
   * @param parameters the payload
   */
  private static void putCallId(Map<String, String> parameters) {
    String callId = getCurrentCallId();
    if (callId != null) {
      parameters.put(AI_AGENT_TOOL_CALL_ID_PARAM, callId);
    }
  }

  /**
   * Adds to a card's payload the approved proposal its call runs, as every
   * step of that run carries it (EXO-98768): the chat then knows which request
   * the card asks about, and shows it once. Only told, never read to decide.
   *
   * @param parameters the payload
   */
  private static void putProposalId(Map<String, String> parameters) {
    Long proposalId = getCurrentProposalId();
    if (proposalId != null) {
      parameters.put(AI_AGENT_TOOL_PROPOSAL_ID_PARAM, String.valueOf(proposalId));
    }
  }

  /**
   * Adds the chat turn to a step's payload, when it is known and within the
   * length bound.
   *
   * @param parameters the payload
   * @param turnId     the chat turn, may be null
   */
  private static void putTurnId(Map<String, String> parameters, String turnId) {
    String boundedTurnId = normalizeTurnId(turnId);
    if (boundedTurnId != null) {
      parameters.put(AI_AGENT_TOOL_TURN_ID_PARAM, boundedTurnId);
    }
  }

  /**
   * Adds to a step's payload the answer its turn answers again, read from the
   * call itself: a thread of the server may still hold an earlier turn's.
   *
   * @param parameters the payload
   */
  private static void putRetryMessageId(Map<String, String> parameters) {
    Long retryMessageId = getCurrentRetryMessageId();
    if (retryMessageId != null) {
      parameters.put(AI_AGENT_TOOL_RETRY_MESSAGE_ID_PARAM, String.valueOf(retryMessageId));
    }
  }

  /**
   * Adds to a card's payload who is about to act, for whom, through which
   * agents and on which trigger, when the server resolved it; the card then
   * names them without guessing.
   *
   * @param parameters   the payload
   * @param grantRequest the call as the server resolved it, may be null
   */
  private static void putActingIdentity(Map<String, String> parameters, McpToolGrantRequest grantRequest) {
    ActingIdentity actingIdentity = grantRequest == null ? null : grantRequest.actingIdentity();
    if (actingIdentity == null) {
      return;
    }
    parameters.put(AI_AGENT_TOOL_ACTOR_USER_NAME_PARAM, actingIdentity.actor().username());
    parameters.put(AI_AGENT_TOOL_ACTOR_KIND_PARAM, actingIdentity.actor().kind().name());
    parameters.put(AI_AGENT_TOOL_AGENT_CHAIN_PARAM, toAgentChainJson(actingIdentity.chain()));
    parameters.put(AI_AGENT_TOOL_ORIGIN_PARAM, actingIdentity.origin().name());
    if (actingIdentity.onBehalfOf() != null) {
      parameters.put(AI_AGENT_TOOL_ON_BEHALF_OF_PARAM, actingIdentity.onBehalfOf());
    }
  }

  /**
   * Sends a card again to its user, whose answer was for an older text. Not
   * marked as {@link io.meeds.mcp.server.util.McpToolUtils#AI_AGENT_TOOL_RESENT_PARAM
   * resent}: a page that waits for its answer's confirmation leaves such a card
   * aside, and this one is for that page.
   *
   * @param id              the call identifier
   * @param approvalRequest the card
   * @param approvalAnswer  its answer
   */
  private void sendCurrentCard(String id, UserToolApprovalRequest approvalRequest, UserToolApprovalAnswer approvalAnswer) {
    log.debug("An answer to approval request '{}' was for an older text", id);
    synchronized (approvalRequest.getPublicationLock()) {
      Map<String, String> parameters;
      synchronized (approvalRequest) {
        if (approvalRequest.getPublishedParameters() == null || !isWaiting(approvalRequest, approvalAnswer)) {
          return;
        }
        parameters = new HashMap<>(approvalRequest.getPublishedParameters());
      }
      parameters.put(AI_AGENT_TOOL_ANSWER_OUTDATED_PARAM, "true");
      continuationService.sendMessage(approvalRequest.getUsername(), COMETD_CHANNEL, JsonUtils.toJsonString(parameters));
    }
  }

  /**
   * Tells the page that answered a card the server doesn't wait on any more, so
   * that it stops sending its answer (EXO-98324): a card resends its answer
   * until it is told of an end. Only that page is told, only the id it sent,
   * whether or not a card ever had it. An answer relayed by another server node
   * is not told, since that node's session is no page.
   *
   * @param page the CometD session that sent the answer
   * @param id   the id it answered
   */
  private void tellNotWaiting(ServerSession page, String id) {
    if (continuationBayeux.isRelayed(page)) {
      return;
    }
    log.debug("An answer came for approval request '{}', which doesn't wait any more", id);
    page.deliver(null,
                 COMETD_CHANNEL,
                 JsonUtils.toJsonString(Map.of(AI_AGENT_TOOL_ID_PARAM,
                                               id,
                                               AI_AGENT_TOOL_TYPE_PARAM,
                                               UserToolRequestType.APPROVAL_NOT_WAITING.name())),
                 Promise.noop());
  }

  /**
   * Reads card answers published by the chat on {@link #COMETD_CHANNEL}.
   */
  public class WebSocketServerListener implements ServerChannel.MessageListener {

    /**
     * Parses an answer message and records it; any other message is ignored.
     * The sender of an answer to a card that doesn't wait any more is told so.
     *
     * @param from    the sending CometD session
     * @param channel the channel
     * @param message the message
     * @return true when the message was an answer
     */
    @Override
    @SneakyThrows
    public boolean onMessage(ServerSession from, ServerChannel channel, Mutable message) {
      if (!Strings.CS.equals(channel.getId(), COMETD_CHANNEL)
          || message.getData() == null) {
        return false;
      }
      String answer = message.getData().toString();
      if (!answer.startsWith(ANSWER_PREFIX)) {
        return false;
      }
      String[] answerParts = answer.split(":");
      if (answerParts.length < 3) {
        return false;
      }
      String id = answerParts[1];
      if (!userRequests.containsKey(id)) {
        tellNotWaiting(from, id);
      } else if (EDITED_ANSWER.equals(answerParts[2])) {
        receiveEditedAnswer(id, from.getId(), readRevision(answerParts));
      } else if (KEEP_ANSWER.equals(answerParts[2])) {
        receiveKeepAnswer(id, from.getId(), answerParts.length > 3 ? readRevision(answerParts) : 0);
      } else if (ALWAYS_ANSWER.equals(answerParts[2])) {
        receiveAnswer(id, from.getId(), true, true, readGrantChoice(answerParts, 3));
      } else if (ITEMS_ANSWER.equals(answerParts[2])) {
        receiveItemsAnswer(id,
                           from.getId(),
                           answerParts.length > 3 ? AcceptedItems.ofNumbers(answerParts[3]) : null,
                           answerParts.length > 4 && ALWAYS_ANSWER.equals(answerParts[4]),
                           readGrantChoice(answerParts, 5));
      } else {
        receiveAnswer(id, from.getId(), Boolean.parseBoolean(answerParts[2]), false, null);
      }
      return true;
    }

    /**
     * @param answerParts the parts of the answer
     * @return the revision it names, or -1, which fits no card, when it can't
     *         be read
     */
    private static int readRevision(String[] answerParts) {
      return answerParts.length == 4 && answerParts[3].matches("\\d{1,9}") ? Integer.parseInt(answerParts[3]) : -1;
    }

    /**
     * Reads the choice of an "Always allow" answer.
     *
     * @param answerParts the parts of the answer
     * @param start       where the choice starts in them
     * @return the checked choice, null when it isn't there whole and alone, or
     *         is invalid
     */
    private McpToolGrantChoice readGrantChoice(String[] answerParts, int start) {
      return answerParts.length == start + 3 ? grantService.parseChoice(answerParts[start], answerParts[start + 1], answerParts[start + 2]) :
                                             null;
    }

  }

}
