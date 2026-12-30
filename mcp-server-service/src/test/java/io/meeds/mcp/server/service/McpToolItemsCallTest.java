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

import static io.meeds.mcp.server.util.McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_CONVERSATION_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ACTOR_AGENT_NAME_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ACTOR_KIND_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ACTOR_USER_NAME_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_AGENT_CHAIN_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_AGENT_NAME_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_EVERY_WRITE_ASKS_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ORIGIN_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_RETRY_MESSAGE_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_USER_NAME_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ID;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_PROPOSAL_ID_PARAM;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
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
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import org.exoplatform.container.component.RequestLifeCycle;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;

import io.meeds.mcp.server.constant.McpToolGrantOwnerType;
import io.meeds.mcp.server.model.AcceptedItems;
import io.meeds.mcp.server.model.McpToolGrant;
import io.meeds.mcp.server.model.McpToolGrantRequest;
import io.meeds.mcp.server.model.McpToolPrecheckRefusedException;
import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.model.ToolRefusalException;
import io.meeds.mcp.server.model.UserToolDeniedException;
import io.meeds.mcp.server.model.UserToolExecution;
import io.meeds.mcp.server.model.UserToolKeptException;
import io.meeds.mcp.server.model.UserToolRefusedException;
import io.meeds.mcp.server.model.UserToolTimeoutException;
import io.meeds.mcp.server.plugin.McpToolCallPrecheck;
import io.meeds.mcp.server.plugin.SpaceScopeResolver;
import io.meeds.mcp.server.util.McpToolUtils;

/**
 * Pins which items a tool whose items are accepted one by one is told to write,
 * for each way its call is let through (EXO-98465): a choice that got lost
 * never lets it write.
 */
@ExtendWith(MockitoExtension.class)
class McpToolItemsCallTest {

  private static final String                 USERNAME    = "john";

  private static final String                 AGENT       = "agent-mail";

  private static final String                 TOOL_METHOD = "applyChanges";

  private static final String                 TOOL_NAME   = "apply_changes";

  private static final String                 TOOL_INPUT  = "{\"note_changes\":[\"a\",\"b\",\"c\"]}";

  @Mock
  private ApplicationContext                  applicationContext;

  @Mock
  private McpServerToolService                mcpServerToolService;

  @Mock
  private McpToolApprovalService              mcpToolApprovalService;

  @Mock
  private UserACL                             userAcl;

  @Mock
  private McpToolGrantService                 mcpToolGrantService;

  @Mock
  private ObjectProvider<SpaceScopeResolver>  spaceScopeResolvers;

  @Mock
  private ObjectProvider<McpToolCallPrecheck> prechecks;

  @Mock
  private McpToolCallPrecheck                 precheck;

  private MockedStatic<RequestLifeCycle>      lifeCycle;

  private ToolCallback                        toolCallback;

  private MockHttpServletRequest              request;

  private boolean                             ran;

  /** The session is started again before the tool reads, never after. */
  private Runnable                            onRun       = () -> {
    ran = true;
    lifeCycle.verify(() -> RequestLifeCycle.restartTransaction());
  };

  @BeforeEach
  void setUp() {
    when(mcpServerToolService.getToolDefinitionByMethodName(TOOL_METHOD)).thenReturn(new SimpleToolDefinition(TOOL_NAME,
                                                                                                             "Apply",
                                                                                                             "Applies changes",
                                                                                                             "{\"type\":\"object\"}",
                                                                                                             true,
                                                                                                             false,
                                                                                                             null));
    lenient().when(mcpServerToolService.getItemsArgument(TOOL_NAME)).thenReturn("note_changes");
    lenient().when(mcpServerToolService.isAllowedTool(eq(TOOL_METHOD), any())).thenReturn(true);
    lenient().when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(true);
    lenient().when(userAcl.getUserIdentity(USERNAME)).thenReturn(new Identity(USERNAME));
    lenient().when(spaceScopeResolvers.orderedStream()).thenAnswer(invocation -> Stream.empty());
    lenient().when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(precheck));
    lenient().when(precheck.supports(TOOL_NAME)).thenReturn(true);
    // the server gives the caller too, which the default leaves out
    lenient().doCallRealMethod().when(precheck).check(any(), any(), any(), any());
    toolCallback = new McpToolCallbackProviderService(applicationContext,
                                                      mcpServerToolService,
                                                      mcpToolApprovalService,
                                                      userAcl,
                                                      List.of(new ItemsToolPlugin(() -> onRun.run())),
                                                      mcpToolGrantService,
                                                      new McpToolSpaceScopeService(spaceScopeResolvers),
                                                      new McpToolPrecheckService(prechecks)).getToolCallbacks()[0];
    authenticate(MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID, MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);
    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
    request = new MockHttpServletRequest();
    request.addHeader(TOOL_CONTEXT_ID_PARAM, TOOL_CONTEXT_ID);
    request.addHeader(TOOL_CONTEXT_CONVERSATION_ID_PARAM, "conv-1");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    lifeCycle = mockStatic(RequestLifeCycle.class);
  }

  @AfterEach
  void tearDown() {
    lifeCycle.close();
    RequestContextHolder.resetRequestAttributes();
    SecurityContextHolder.clearContext();
    ConversationState.setCurrent(null);
    assertNull(McpToolUtils.getCurrentAcceptedItems());
  }

  /**
   * The items chosen on the card are the ones written, once the note is read
   * again.
   */
  @Test
  void aCardAsksWhichItems() {
    when(mcpToolApprovalService.requestItemsApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any(), eq(3)))
      .thenReturn(AcceptedItems.ofNumbers("1,3"));

    assertWritten("[1, 3]");

    InOrder order = inOrder(precheck, mcpToolApprovalService, RequestLifeCycle.class);
    order.verify(precheck).check(eq(TOOL_NAME), any(), eq(USERNAME));
    order.verify(mcpToolApprovalService)
         .requestItemsApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any(), eq(3));
    order.verify(lifeCycle, () -> RequestLifeCycle.restartTransaction());
    verifyNoWholeCard();
  }

  /**
   * The person who chose on the card is the one the trace names.
   */
  @Test
  void aCardNamesWhoChose() {
    answerItemsCard(AcceptedItems.ofNumbers("1"));
    assertWritten("[1]");
    ArgumentCaptor<UserToolExecution> traces = ArgumentCaptor.forClass(UserToolExecution.class);
    verify(mcpToolApprovalService, atLeastOnce()).traceToolExecution(traces.capture());
    assertEquals(USERNAME, traces.getValue().getApprovedBy());
  }

  /**
   * A card that tells no choice is refused, never read as all the items.
   */
  @Test
  void aCardThatTellsNoChoiceIsRefused() {
    answerItemsCard(null);
    assertThrows(UserToolRefusedException.class, () -> toolCallback.call(TOOL_INPUT));
    verifyNotRun();
  }

  /**
   * A tool that always asks, a write that follows a tapped choice and a retried
   * answer show the card that asks which items, a permission or not.
   *
   * @param why what makes the call ask
   */
  @ParameterizedTest
  @ValueSource(strings = { "always ask", "tapped", "retried" })
  void aCallThatAlwaysAsksShowsItsItems(String why) {
    lenient().when(mcpServerToolService.hasApprovalScope(any())).thenReturn(true);
    lenient().when(mcpToolGrantService.findApplicableGrant(any(), any())).thenAnswer(invocation -> {
      McpToolGrantRequest call = invocation.getArgument(0);
      return call.retry() ? null : grant();
    });
    if ("always ask".equals(why)) {
      when(mcpServerToolService.isAlwaysAsk(TOOL_NAME)).thenReturn(true);
    } else if ("tapped".equals(why)) {
      when(mcpServerToolService.isWriteTool(TOOL_METHOD)).thenReturn(true);
      request.addHeader(TOOL_CONTEXT_EVERY_WRITE_ASKS_PARAM, "true");
    } else {
      request.addHeader(TOOL_CONTEXT_RETRY_MESSAGE_ID_PARAM, "12");
    }
    answerItemsCard(AcceptedItems.ofNumbers("2"));
    assertWritten("[2]");
  }

  /**
   * A card kept for later, or that nobody answered, writes nothing.
   *
   * @param kept whether the card was kept, not left unanswered
   */
  @ParameterizedTest
  @ValueSource(booleans = { true, false })
  void aCardWithoutAnAnswerRunsNothing(boolean kept) {
    RuntimeException answer = kept ? new UserToolKeptException("kept") : new UserToolTimeoutException("late");
    doThrow(answer).when(mcpToolApprovalService)
                   .requestItemsApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any(), anyInt());
    assertThrows(answer.getClass(), () -> toolCallback.call(TOOL_INPUT));
    verifyNotRun();
  }

  /**
   * The accepted items don't outlive a tool that fails, see {@link #tearDown()}.
   */
  @Test
  void aToolThatFailsLeavesNoItems() {
    coverByGrant();
    onRun = () -> {
      ran = true;
      throw new IllegalStateException("failed");
    };
    assertThrows(Exception.class, () -> toolCallback.call(TOOL_INPUT));
    assertTrue(ran);
  }

  /**
   * An agent acting as itself writes all under its own permission, asked or
   * not, and the choice of its request when it runs one.
   *
   * @param asksApproval whether its scope has the server ask
   */
  @ParameterizedTest
  @ValueSource(booleans = { true, false })
  void anAgentActingAsItselfNeedsTheChoiceOfItsRequest(boolean asksApproval) {
    actAsAgent();
    lenient().when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(asksApproval);
    lenient().when(mcpServerToolService.isApprovalGatedTool(TOOL_METHOD)).thenReturn(true);
    coverByGrant();
    assertTrue(toolCallback.call(TOOL_INPUT).contains("written [1, 2, 3]"));

    ran = false;
    lifeCycle.clearInvocations();
    request.addHeader(TOOL_CONTEXT_PROPOSAL_ID_PARAM, "42");
    clearInvocations(mcpToolGrantService);
    assertThrows(UserToolRefusedException.class, () -> toolCallback.call(TOOL_INPUT));
    verify(mcpToolGrantService, never()).recordUse(any(), any());
    verifyNotRun();

    request.addHeader(TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM, "3");
    assertWritten("[3]");
  }

  /**
   * An approval on the platform is a yes for the whole call, which can't say
   * the accepted items: an outside app's call is refused before its user is
   * asked. Mutants: the user asked, then the call refused; the call run whole.
   */
  @Test
  void anOutsideAppsCallIsRefusedBeforeItsUserIsAsked() {
    authenticate(USERNAME, "outside-app");
    request.removeHeader(TOOL_CONTEXT_CONVERSATION_ID_PARAM);
    when(mcpServerToolService.isApprovalOutsideChatTool(TOOL_METHOD)).thenReturn(true);
    lenient().when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(true);
    lenient().when(mcpToolApprovalService.recordOutsideChatApproval(any(), any(), any(), any(), any())).thenReturn(true);
    lenient().when(mcpToolApprovalService.awaitOutsideChatApproval(any(), any(), any())).thenReturn(true);

    assertThrows(ToolRefusalException.class, () -> toolCallback.call(TOOL_INPUT));

    verifyNotRun();
    verify(mcpToolApprovalService, never()).recordOutsideChatApproval(any(), any(), any(), any(), any());
  }

  /**
   * What an outside caller sends beside its call chooses nothing.
   */
  @Test
  void anOutsideCallerChoosesNothing() {
    request.removeHeader(TOOL_CONTEXT_ID_PARAM);
    request.addHeader(TOOL_CONTEXT_ID_PARAM, "forged-context-id");
    request.addHeader(TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM, "2");
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    assertWritten("[1, 2, 3]");
  }

  @Test
  void aCardAnsweredNoRunsNothing() {
    when(mcpToolApprovalService.requestItemsApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any(), anyInt()))
      .thenThrow(new UserToolDeniedException("no"));

    assertThrows(UserToolDeniedException.class, () -> toolCallback.call(TOOL_INPUT));
    verifyNotRun();
  }

  /**
   * A standing approval, and a call the server doesn't ask about, write all of
   * them, still compared with the note as it stands.
   */
  @Test
  void aStandingApprovalWritesAll() {
    coverByGrant();
    assertWritten("[1, 2, 3]");
    verifyNoItemsCard();
    lifeCycle.verify(() -> RequestLifeCycle.restartTransaction());
    verify(precheck).check(eq(TOOL_NAME), any(), eq(USERNAME));
  }

  @Test
  void aCallThatAsksNothingWritesAll() {
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    assertWritten("[1, 2, 3]");
    verifyNoItemsCard();
  }

  /**
   * An approved request writes the items its approver chose, and isn't checked
   * before: one item that changed meanwhile doesn't lose the others.
   */
  @Test
  void anApprovedRequestWritesItsChoice() {
    request.addHeader(TOOL_CONTEXT_PROPOSAL_ID_PARAM, "42");
    request.addHeader(TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM, "2");
    when(mcpToolGrantService.takeApprovedCall(any(), eq(false))).thenReturn(true);

    assertWritten("[2]");
    verify(precheck, never()).check(any(), any(), any());
    verifyNoItemsCard();
  }

  /**
   * A worker's request runs under an approval made for it, which looks like a
   * standing one: its choice still counts.
   */
  @Test
  void aRequestUnderAGrantWritesItsChoice() {
    request.addHeader(TOOL_CONTEXT_PROPOSAL_ID_PARAM, "42");
    request.addHeader(TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM, "1,2");
    coverByGrant();
    assertWritten("[1, 2]");
  }

  @Test
  void aRequestApprovedWithOthersWritesAll() {
    request.addHeader(TOOL_CONTEXT_PROPOSAL_ID_PARAM, "42");
    request.addHeader(TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM, "all");
    coverByGrant();
    assertWritten("[1, 2, 3]");
  }

  /**
   * An approved request that ends up on a card after all is approved as a
   * whole there, and still writes no more than what was chosen.
   */
  @Test
  void aRequestShownAgainKeepsItsChoice() {
    request.addHeader(TOOL_CONTEXT_PROPOSAL_ID_PARAM, "42");
    request.addHeader(TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM, "3");
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);
    assertWritten("[3]");
    verifyNoItemsCard();
  }

  /**
   * A choice that got lost is refused before the approval is taken, whatever
   * would have let the call run.
   *
   * @param value the header, empty for none
   */
  @ParameterizedTest
  @ValueSource(strings = { "", "none", "0", "4", "1,1", "true" })
  void aRequestWithoutARightChoiceIsRefused(String value) {
    request.addHeader(TOOL_CONTEXT_PROPOSAL_ID_PARAM, "42");
    if (!value.isEmpty()) {
      request.addHeader(TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM, value);
    }
    lenient().when(mcpToolGrantService.takeApprovedCall(any(), anyBoolean())).thenReturn(true);
    lenient().when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant());

    assertThrows(UserToolRefusedException.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolGrantService, never()).takeApprovedCall(any(), anyBoolean());
    verify(mcpToolGrantService, never()).recordUse(any(), any());
    verifyNotRun();
  }

  /**
   * A choice that can't be read is lost too when the request's number is.
   */
  @Test
  void anUnreadableChoiceAloneIsRefused() {
    request.addHeader(TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM, "x");
    lenient().when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant());
    assertThrows(UserToolRefusedException.class, () -> toolCallback.call(TOOL_INPUT));
    verifyNotRun();
  }

  /**
   * A request whose number can't be read is still one: its choice is missing.
   */
  @Test
  void aRequestWithAnUnreadableNumberIsRefused() {
    request.addHeader(TOOL_CONTEXT_PROPOSAL_ID_PARAM, "x");
    lenient().when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant());
    assertThrows(UserToolRefusedException.class, () -> toolCallback.call(TOOL_INPUT));
    verifyNotRun();
  }

  /**
   * What the model writes in the arguments chooses nothing.
   */
  @Test
  void theArgumentsChooseNothing() {
    when(mcpToolApprovalService.requestItemsApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any(), anyInt()))
      .thenReturn(AcceptedItems.ofNumbers("1"));
    String output = toolCallback.call("{\"note_changes\":[\"a\",\"b\"],\"acceptedItems\":\"all\",\"accepted_items\":\"1,2\"}");
    assertTrue(output.contains("written [1]"), output);
  }

  @ParameterizedTest
  @ValueSource(strings = { "{}", "{\"note_changes\":[]}", "{\"note_changes\":\"a\"}", "{\"note_changes\":null}" })
  void aCallWithoutItemsIsRefusedBeforeItsCard(String input) {
    McpToolPrecheckRefusedException e = assertThrows(McpToolPrecheckRefusedException.class, () -> toolCallback.call(input));
    assertTrue(e.getMessage().contains("'note_changes'"), e.getMessage());
    verifyNoItemsCard();
    verifyNotRun();
  }

  /**
   * A tool approved as a whole is asked and run as before, and is told no item.
   */
  @Test
  void aToolApprovedAsAWholeIsUnchanged() {
    when(mcpServerToolService.getItemsArgument(TOOL_NAME)).thenReturn(null);
    onRun = () -> ran = true;
    request.addHeader(TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM, "all");
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);
    String output = toolCallback.call(TOOL_INPUT);
    assertTrue(output.contains("nothing"), output);
    verifyNoItemsCard();
    lifeCycle.verify(() -> RequestLifeCycle.restartTransaction(), never());
  }

  /**
   * A call made within another one never reads the other's items.
   */
  @Test
  void aCallWithinAnotherReadsItsOwnItems() {
    String output = McpToolUtils.callWithAcceptedItems(AcceptedItems.ALL, () -> {
      String inner = McpToolUtils.callWithAcceptedItems(null, () -> String.valueOf(McpToolUtils.getCurrentAcceptedItems()));
      return inner + McpToolUtils.getCurrentAcceptedItems().toValue();
    });
    assertTrue("nullall".equals(output), output);
  }

  private void assertWritten(String numbers) {
    String output = toolCallback.call(TOOL_INPUT);
    assertTrue(output.contains("written " + numbers), output);
  }

  private void answerItemsCard(AcceptedItems acceptedItems) {
    when(mcpToolApprovalService.requestItemsApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any(), eq(3)))
      .thenReturn(acceptedItems);
  }

  /**
   * Makes the call an agent account's, acting as itself.
   */
  private void actAsAgent() {
    ConversationState.setCurrent(new ConversationState(new Identity(AGENT)));
    when(userAcl.getUserIdentity(AGENT)).thenReturn(new Identity(AGENT));
    request.addHeader(TOOL_CONTEXT_USER_NAME_PARAM, AGENT);
    request.addHeader(TOOL_CONTEXT_ACTOR_KIND_PARAM, "AGENT");
    request.addHeader(TOOL_CONTEXT_ACTOR_USER_NAME_PARAM, AGENT);
    request.addHeader(TOOL_CONTEXT_ACTOR_AGENT_NAME_ID_PARAM, "EMAIL_ASSISTANT");
    request.addHeader(TOOL_CONTEXT_AGENT_CHAIN_PARAM, "[\"EMAIL_ASSISTANT\"]");
    request.addHeader(TOOL_CONTEXT_ORIGIN_PARAM, "PROPOSAL");
    request.addHeader(TOOL_CONTEXT_AGENT_NAME_ID_PARAM, "agent-user:" + AGENT);
  }

  private void coverByGrant() {
    when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant());
  }

  private static McpToolGrant grant() {
    return McpToolGrant.builder().id(7L).ownerType(McpToolGrantOwnerType.USER).build();
  }

  private void verifyNotRun() {
    assertFalse(ran);
    lifeCycle.verify(() -> RequestLifeCycle.restartTransaction(), never());
  }

  private void verifyNoItemsCard() {
    verify(mcpToolApprovalService, never())
      .requestItemsApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any(), anyInt());
  }

  private void verifyNoWholeCard() {
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
  }

  private static void authenticate(String username, String clientId) {
    List<GrantedAuthority> authorities = List.of(new SimpleGrantedAuthority("SCOPE_mcp.tools.writeWithApproval"));
    DefaultOAuth2AuthenticatedPrincipal principal =
                                                  new DefaultOAuth2AuthenticatedPrincipal(username,
                                                                                          Map.of(OAuth2TokenIntrospectionClaimNames.SUB,
                                                                                                 username,
                                                                                                 OAuth2TokenIntrospectionClaimNames.CLIENT_ID,
                                                                                                 clientId),
                                                                                          authorities);
    OAuth2AccessToken accessToken = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER,
                                                          "token",
                                                          Instant.now(),
                                                          Instant.now().plusSeconds(60));
    SecurityContextHolder.getContext().setAuthentication(new BearerTokenAuthentication(principal, accessToken, authorities));
  }

}
