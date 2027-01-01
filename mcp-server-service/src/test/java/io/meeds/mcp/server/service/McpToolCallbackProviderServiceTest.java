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

import static io.meeds.mcp.server.util.McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ACTOR_AGENT_NAME_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ACTOR_KIND_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ACTOR_USER_NAME_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_AGENT_CHAIN_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_AGENT_NAME_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_APPROVED_BY_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_CONVERSATION_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ID;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ON_BEHALF_OF_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ORIGIN_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_PROPOSAL_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_RUN_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_SPACE_SCOPE_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_EVERY_WRITE_ASKS_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_RETRY_MESSAGE_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_TARGET_STATE_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_TURN_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_USER_NAME_PARAM;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static io.meeds.mcp.server.util.McpServerUtils.TOOL_CONTEXT_PLATFORM_APPROVAL_KEY;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.aop.framework.ProxyFactory;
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

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.container.component.RequestLifeCycle;
import org.exoplatform.portal.config.UserACL;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;

import io.meeds.mcp.server.model.UserToolOutdatedException;
import io.meeds.mcp.server.model.UserToolStoppedException;
import io.meeds.mcp.server.constant.McpToolGrantOwnerType;
import io.meeds.mcp.server.constant.Origin;
import io.meeds.mcp.server.constant.UserToolRequestType;
import io.meeds.mcp.server.model.ActingIdentity;
import io.meeds.mcp.server.model.McpToolApprovedCallRequest;
import io.meeds.mcp.server.model.McpToolGrant;
import io.meeds.mcp.server.model.McpToolGrantConstraint;
import io.meeds.mcp.server.model.McpToolGrantRequest;
import io.meeds.mcp.server.model.SpaceScopeDeclaration;
import io.meeds.mcp.server.model.SpaceScopeRefusedException;
import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.model.UserToolExecution;
import io.meeds.mcp.server.model.UserToolRefusedException;
import io.meeds.mcp.server.model.UserToolDeniedException;
import io.meeds.mcp.server.model.UserToolTimeoutException;
import io.meeds.mcp.server.model.UserToolKeptException;
import io.meeds.mcp.server.plugin.McpToolCallPrecheck;
import io.meeds.mcp.server.plugin.McpToolPlugin;
import io.meeds.mcp.server.plugin.SpaceScopeResolver;

import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import lombok.SneakyThrows;
import tools.jackson.core.JacksonException;

/**
 * Pins how {@code MethodToolCallbackWrapper} resolves the chat conversation
 * of a Tool call: from the internal client's request header only, behind the
 * same contextId gate as the user name, and never from anything the MCP
 * client can choose. Approval-gated Tools fail fast without a conversation
 * instead of waiting for an answer nobody can give.
 */
@ExtendWith(MockitoExtension.class)
class McpToolCallbackProviderServiceTest {

  private static final String           USERNAME        = "john";

  private static final String           CONVERSATION_ID = "conv-1";

  private static final String           TOOL_METHOD     = "greet";

  private static final String           TOOL_INPUT      = "{\"name\":\"Bob\"}";

  private static final String           OUTSIDE_APP     = "outside-app";

  private static final String           REFUSAL         = "A target isn't one of the space's own targets";

  @Mock
  private ApplicationContext            applicationContext;

  @Mock
  private McpServerToolService          mcpServerToolService;

  @Mock
  private McpToolApprovalService        mcpToolApprovalService;

  @Mock
  private UserACL                       userAcl;

  @Mock
  private McpToolGrantService           mcpToolGrantService;

  @Mock
  private ObjectProvider<SpaceScopeResolver> spaceScopeResolvers;

  @Mock
  private ObjectProvider<McpToolCallPrecheck> prechecks;

  private McpToolCallbackProviderService service;

  private ToolCallback                  toolCallback;

  @BeforeEach
  void setUp() {
    when(mcpServerToolService.getToolDefinitionByMethodName(TOOL_METHOD)).thenReturn(new SimpleToolDefinition(TOOL_METHOD,
                                                                                                             "Greet",
                                                                                                             "Greets someone",
                                                                                                             "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}}}",
                                                                                                             true,
                                                                                                             false,
                                                                                                             null));
    service = new McpToolCallbackProviderService(applicationContext,
                                                 mcpServerToolService,
                                                 mcpToolApprovalService,
                                                 userAcl,
                                                 List.of(new GreetingToolPlugin()),
                                                 mcpToolGrantService,
                                                 new McpToolSpaceScopeService(spaceScopeResolvers),
                                                 new McpToolPrecheckService(prechecks));
    lenient().when(spaceScopeResolvers.orderedStream()).thenAnswer(invocation -> Stream.empty());
    lenient().when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.empty());
    toolCallback = service.getToolCallbacks()[0];

    // The internal call is a bearer token OWNED by the internal client: the
    // gate reads the introspected 'client_id', not the token subject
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
    SecurityContextHolder.getContext().setAuthentication(new BearerTokenAuthentication(principal, accessToken, authorities));
    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
    lenient().when(userAcl.getUserIdentity(USERNAME)).thenReturn(new Identity(USERNAME));
    lenient().when(mcpServerToolService.isAllowedTool(eq(TOOL_METHOD), any())).thenReturn(true);
    lenient().when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(true);
  }

  @AfterEach
  void tearDown() {
    RequestContextHolder.resetRequestAttributes();
    SecurityContextHolder.clearContext();
    ConversationState.setCurrent(null);
  }

  @Test
  void call_approvalGatedTool_takesConversationFromInternalClientHeader() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpToolApprovalService.requestApproval(anyString(),
                                                eq(CONVERSATION_ID), any(),
                                                eq(TOOL_METHOD),
                                                anyString(),
                                                eq(USERNAME),
                                                any(),
                                                anyBoolean(),
                                                any())).thenReturn(true);

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    verify(mcpToolApprovalService).requestApproval(anyString(),
                                                   eq(CONVERSATION_ID), any(),
                                                   eq(TOOL_METHOD),
                                                   anyString(),
                                                   eq(USERNAME),
                                                   any(),
                                                   anyBoolean(),
                                                   any());
  }

  @Test
  void call_approvalGatedTool_ignoresConversationHeaderWhenContextIdIsNotTheInternalOne() {// NOSONAR
    bindRequest("forged-context-id", CONVERSATION_ID);

    IllegalStateException e = assertThrows(IllegalStateException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(e.getMessage().contains("conversation"), e.getMessage());
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
  }

  /**
   * No conversation to ask in is a refusal, logged at DEBUG only and still
   * traced as an error. Mutant: logged at ERROR.
   */
  @Test
  void call_approvalGatedTool_failsFastWithoutConversation() {// NOSONAR
    ListAppender<ILoggingEvent> logged = captureLogs();
    IllegalStateException e;
    try {
      e = assertThrows(IllegalStateException.class, () -> toolCallback.call(TOOL_INPUT));
    } finally {
      releaseLogs(logged);
    }
    assertEquals(List.of(Level.DEBUG), levels(logged));

    assertTrue(e.getMessage().contains(TOOL_METHOD), e.getMessage());
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.APPROVAL_REQUEST));
    verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_ERROR));
  }

  @Test
  void call_readTool_executesWithoutConversation() {// NOSONAR
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
  }

  /**
   * D-11: a call from an outside AI app, which carries no conversation, of a
   * tool that declares {@code approval_outside_chat}, waits for its user's
   * approval on the platform: the waiting approval is recorded before the
   * call is traced as asking for it, the wait gets the call's tool context, no
   * card is requested, and the tool runs once approved. Mutant: the outside
   * branch left out (the call fails fast), or the trace sent before the record
   * (the wait is entered with it, after the record).
   */
  @Test
  void call_outsideChatTool_fromOutsideApp_waitsForThePlatformApprovalAndRuns() {// NOSONAR
    bindOutsideApp();
    when(mcpServerToolService.isApprovalOutsideChatTool(TOOL_METHOD)).thenReturn(true);
    when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(true);
    when(mcpToolApprovalService.recordOutsideChatApproval(anyString(),
                                                          eq(TOOL_METHOD),
                                                          eq(TOOL_INPUT),
                                                          eq(USERNAME),
                                                          eq(OUTSIDE_APP))).thenReturn(true);
    ToolContext toolContext = new ToolContext(Map.of("progressToken", "p-1"));
    when(mcpToolApprovalService.awaitOutsideChatApproval(anyString(), same(toolContext), any())).thenAnswer(invocation -> {
      ((Runnable) invocation.getArgument(2)).run();
      return true;
    });

    String output = toolCallback.call(TOOL_INPUT, toolContext);

    assertTrue(output.contains("Hello Bob"), output);
    ArgumentCaptor<String> id = ArgumentCaptor.forClass(String.class);
    InOrder order = inOrder(mcpToolApprovalService);
    order.verify(mcpToolApprovalService)
         .recordOutsideChatApproval(id.capture(), eq(TOOL_METHOD), eq(TOOL_INPUT), eq(USERNAME), eq(OUTSIDE_APP));
    order.verify(mcpToolApprovalService).awaitOutsideChatApproval(eq(id.getValue()), same(toolContext), any());
    order.verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.APPROVAL_REQUEST));
    order.verify(mcpToolApprovalService).traceOutsideChatApprovalAnswer(any(), eq(TOOL_METHOD), eq(USERNAME), eq(true));
    order.verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
  }

  /**
   * D-11: the waiting approval names the tool by its MCP name, the one the
   * add-on keys its approvals on ({@code save_skill}), never by its Java
   * method name. Mutant: the method name recorded.
   */
  @Test
  void call_outsideChatTool_recordsTheMcpToolName() {// NOSONAR
    when(mcpServerToolService.getToolDefinitionByMethodName("saveSkill")).thenReturn(new SimpleToolDefinition("save_skill",
                                                                                                             "Save skill",
                                                                                                             "Saves a skill",
                                                                                                             "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}}}",
                                                                                                             true,
                                                                                                             false,
                                                                                                             null));
    when(mcpServerToolService.isAllowedTool(eq("saveSkill"), any())).thenReturn(true);
    lenient().when(mcpServerToolService.isRequireApproval(eq("saveSkill"), any())).thenReturn(true);
    when(mcpServerToolService.isApprovalOutsideChatTool("saveSkill")).thenReturn(true);
    ToolCallback skillCallback = new McpToolCallbackProviderService(applicationContext,
                                                                    mcpServerToolService,
                                                                    mcpToolApprovalService,
                                                                    userAcl,
                                                                    List.of(new SkillToolPlugin()),
                                                                    mcpToolGrantService,
                                                                    new McpToolSpaceScopeService(spaceScopeResolvers),
                                                                    new McpToolPrecheckService(prechecks)).getToolCallbacks()[0];
    bindOutsideApp();
    when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(true);
    when(mcpToolApprovalService.recordOutsideChatApproval(anyString(), any(), any(), any(), any())).thenReturn(true);
    when(mcpToolApprovalService.awaitOutsideChatApproval(anyString(), any(), any())).thenAnswer(invocation -> {
      ((Runnable) invocation.getArgument(2)).run();
      return true;
    });

    String output = skillCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Saved Bob"), output);
    // the answer carries the tool name the call's other steps carry, the
    // method name, never the MCP name the store keys its approvals on
    ArgumentCaptor<UserToolExecution> steps = ArgumentCaptor.forClass(UserToolExecution.class);
    verify(mcpToolApprovalService, atLeastOnce()).traceToolExecution(steps.capture());
    String requestToolName = steps.getAllValues()
                                  .stream()
                                  .filter(step -> step.getToolExecutionType() == UserToolRequestType.APPROVAL_REQUEST)
                                  .map(UserToolExecution::getToolName)
                                  .findFirst()
                                  .orElseThrow();
    assertEquals("saveSkill", requestToolName);
    verify(mcpToolApprovalService).traceOutsideChatApprovalAnswer(any(), eq(requestToolName), eq(USERNAME), eq(true));
    verify(mcpToolApprovalService).recordOutsideChatApproval(anyString(), eq("save_skill"), eq(TOOL_INPUT), eq(USERNAME), eq(OUTSIDE_APP));
  }

  /**
   * D-11: the approval request is traced inside the wait, in the scope that
   * forgets the recorded call, and never before it, so that a trace that fails
   * leaves no call nobody waits on: the wait is entered with the trace to send
   * once the call is recorded. Mutant: the trace sent before the wait.
   */
  @Test
  void call_outsideChatTool_tracesTheApprovalRequestInsideTheWait() {// NOSONAR
    bindOutsideApp();
    when(mcpServerToolService.isApprovalOutsideChatTool(TOOL_METHOD)).thenReturn(true);
    when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(true);
    when(mcpToolApprovalService.recordOutsideChatApproval(anyString(), any(), any(), any(), any())).thenReturn(true);
    List<String> steps = new ArrayList<>();
    doAnswer(invocation -> {
      steps.add("trace");
      return null;
    }).when(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.APPROVAL_REQUEST));
    when(mcpToolApprovalService.awaitOutsideChatApproval(anyString(), any(), any())).thenAnswer(invocation -> {
      steps.add("wait");
      ((Runnable) invocation.getArgument(2)).run();
      return true;
    });

    toolCallback.call(TOOL_INPUT);

    assertEquals(List.of("wait", "trace"), steps);
  }

  /**
   * D-11: an "always ask" tool that also declares {@code approval_outside_chat},
   * called from an outside AI app with the approval scope, waits for the
   * platform approval and never uses a standing approval, even one that would
   * cover the call. Mutant: the standing approval consulted with both guards
   * of its lookup dropped ({@code alwaysAsk} and {@code outsideChat}); each
   * guard alone is killed by {@code call_alwaysAskTool_neverUsesNorOffersAGrant}
   * and {@code call_outsideChatTool_standingApprovalDoesNotSkipTheWait}.
   */
  @Test
  void call_alwaysAskOutsideChatTool_fromOutsideApp_waitsAndUsesNoStandingApproval() {// NOSONAR
    bindOutsideApp();
    when(mcpServerToolService.isApprovalOutsideChatTool(TOOL_METHOD)).thenReturn(true);
    when(mcpServerToolService.isAlwaysAsk(TOOL_METHOD)).thenReturn(true);
    lenient().when(mcpServerToolService.hasApprovalScope(any())).thenReturn(true);
    lenient().when(mcpToolGrantService.isGrantStoreAvailable()).thenReturn(true);
    lenient().when(mcpToolGrantService.findApplicableGrant(any(), any()))
             .thenReturn(McpToolGrant.builder().id(1L).ownerType(McpToolGrantOwnerType.USER).build());
    when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(true);
    when(mcpToolApprovalService.recordOutsideChatApproval(anyString(), any(), any(), any(), any())).thenReturn(true);
    when(mcpToolApprovalService.awaitOutsideChatApproval(anyString(), any(), any())).thenReturn(true);

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
    verify(mcpToolApprovalService).recordOutsideChatApproval(anyString(), eq(TOOL_METHOD), eq(TOOL_INPUT), eq(USERNAME), eq(OUTSIDE_APP));
    verify(mcpToolApprovalService).awaitOutsideChatApproval(anyString(), any(), any());
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
  }

  /**
   * D-11: a call from an outside AI app whose token holds a plain write scope,
   * not the approval scope, to a tool that declares
   * {@code approval_outside_chat}, waits for the user's approval on the
   * platform and runs once approved. Mutant: the wait entered only for a token
   * with the approval scope.
   */
  @Test
  void call_outsideChatTool_withPlainWriteToken_waitsAndRunsOnceApproved() {// NOSONAR
    bindOutsideApp("SCOPE_mcp.tools.write");
    when(mcpServerToolService.isApprovalOutsideChatTool(TOOL_METHOD)).thenReturn(true);
    lenient().when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(true);
    when(mcpToolApprovalService.recordOutsideChatApproval(anyString(), any(), any(), any(), any())).thenReturn(true);
    when(mcpToolApprovalService.awaitOutsideChatApproval(anyString(), any(), any())).thenReturn(true);

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    InOrder order = inOrder(mcpToolApprovalService);
    order.verify(mcpToolApprovalService).recordOutsideChatApproval(anyString(), eq(TOOL_METHOD), eq(TOOL_INPUT), eq(USERNAME), eq(OUTSIDE_APP));
    order.verify(mcpToolApprovalService).awaitOutsideChatApproval(anyString(), any(), any());
    order.verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * D-11: a standing approval that covers the call never skips the wait of an
   * outside AI app's call to such a tool, whatever the add-on's evaluator
   * answers: none is looked up. Mutant: the standing approval looked up for
   * such a call.
   */
  @Test
  void call_outsideChatTool_standingApprovalDoesNotSkipTheWait() {// NOSONAR
    bindOutsideApp("SCOPE_mcp.tools.write");
    when(mcpServerToolService.isApprovalOutsideChatTool(TOOL_METHOD)).thenReturn(true);
    lenient().when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    lenient().when(mcpToolGrantService.findApplicableGrant(any(), any()))
             .thenReturn(McpToolGrant.builder().id(1L).ownerType(McpToolGrantOwnerType.USER).build());
    when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(true);
    when(mcpToolApprovalService.recordOutsideChatApproval(anyString(), any(), any(), any(), any())).thenReturn(true);
    when(mcpToolApprovalService.awaitOutsideChatApproval(anyString(), any(), any())).thenReturn(true);

    toolCallback.call(TOOL_INPUT);

    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
    verify(mcpToolApprovalService).awaitOutsideChatApproval(anyString(), any(), any());
  }

  /**
   * D-11: an "always ask" tool that declares {@code approval_outside_chat},
   * called from outside with a plain write token, waits for the platform
   * approval instead of being refused for want of the approval scope. Mutant:
   * the early refusal kept for such a tool.
   */
  @Test
  void call_alwaysAskOutsideChatTool_withPlainWriteToken_waitsInsteadOfBeingRefused() {// NOSONAR
    bindOutsideApp("SCOPE_mcp.tools.write");
    when(mcpServerToolService.isApprovalOutsideChatTool(TOOL_METHOD)).thenReturn(true);
    when(mcpServerToolService.isAlwaysAsk(TOOL_METHOD)).thenReturn(true);
    lenient().when(mcpServerToolService.hasApprovalScope(any())).thenReturn(false);
    when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(true);
    when(mcpToolApprovalService.recordOutsideChatApproval(anyString(), any(), any(), any(), any())).thenReturn(true);
    when(mcpToolApprovalService.awaitOutsideChatApproval(anyString(), any(), any())).thenReturn(true);

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    verify(mcpToolApprovalService).awaitOutsideChatApproval(anyString(), any(), any());
  }

  /**
   * D-11: with no approval store installed, an outside AI app's call to such a
   * tool is refused, and no standing approval runs it instead. Mutant: the
   * standing approval looked up for such a call.
   */
  @Test
  void call_outsideChatTool_noStore_refusedEvenWithAStandingApproval() {// NOSONAR
    bindOutsideApp("SCOPE_mcp.tools.write");
    when(mcpServerToolService.isApprovalOutsideChatTool(TOOL_METHOD)).thenReturn(true);
    lenient().when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    lenient().when(mcpToolGrantService.findApplicableGrant(any(), any()))
             .thenReturn(McpToolGrant.builder().id(1L).ownerType(McpToolGrantOwnerType.USER).build());
    when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(false);

    IllegalStateException e = assertThrows(IllegalStateException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(e.getMessage().contains("conversation"), e.getMessage());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * D-11: a read-only token is refused before anything is recorded, as before.
   * Mutant: the scope check left out.
   */
  @Test
  void call_outsideChatTool_withReadOnlyToken_refused() {// NOSONAR
    bindOutsideApp("SCOPE_mcp.tools.read");
    lenient().when(mcpServerToolService.isApprovalOutsideChatTool(TOOL_METHOD)).thenReturn(true);
    when(mcpServerToolService.isAllowedTool(eq(TOOL_METHOD), any())).thenReturn(false);

    assertThrows(IllegalAccessException.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolApprovalService, never()).recordOutsideChatApproval(any(), any(), any(), any(), any());
    verify(mcpToolApprovalService, never()).awaitOutsideChatApproval(any(), any(), any());
  }

  /**
   * D-11: a tool without the key called from outside with a plain write token
   * behaves as before: no approval, no wait. Mutant: every outside call to a
   * write tool waiting.
   */
  @Test
  void call_toolWithoutTheKey_withPlainWriteToken_runsWithoutWaiting() {// NOSONAR
    bindOutsideApp("SCOPE_mcp.tools.write");
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    lenient().when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(true);

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    verify(mcpToolApprovalService, never()).recordOutsideChatApproval(any(), any(), any(), any(), any());
    verify(mcpToolApprovalService, never()).awaitOutsideChatApproval(any(), any(), any());
  }

  /**
   * D-11: the server alone marks a call approved on the platform, in the
   * context the tool runs with, under
   * {@code TOOL_CONTEXT_PLATFORM_APPROVAL_KEY}: the call's identifier. A value
   * the caller sent under that key never reaches the tool as the mark, for a
   * call approved on the platform (it is replaced) and for a call that wasn't
   * (it is removed). Mutant: the sent value kept, or no mark set.
   */
  @Test
  void call_platformApprovedCall_getsTheServersMarkNeverTheCallers() {// NOSONAR
    ToolCallback markCallback = markToolCallback();
    ToolContext forged = new ToolContext(Map.of(TOOL_CONTEXT_PLATFORM_APPROVAL_KEY, "forged", "progressToken", "p-1"));
    bindOutsideApp("SCOPE_mcp.tools.write");
    when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(true);
    when(mcpToolApprovalService.recordOutsideChatApproval(anyString(), any(), any(), any(), any())).thenReturn(true);
    when(mcpToolApprovalService.awaitOutsideChatApproval(anyString(), any(), any())).thenReturn(true);

    String approvedOutput = markCallback.call("{}", forged);

    ArgumentCaptor<String> id = ArgumentCaptor.forClass(String.class);
    verify(mcpToolApprovalService).recordOutsideChatApproval(id.capture(), any(), any(), any(), any());
    assertTrue(approvedOutput.contains("mark=" + id.getValue()), approvedOutput);

    // a call that wasn't approved on the platform carries no mark at all
    when(mcpServerToolService.isApprovalOutsideChatTool("echoMark")).thenReturn(false);
    when(mcpServerToolService.isRequireApproval(eq("echoMark"), any())).thenReturn(false);
    assertTrue(markCallback.call("{}", forged).contains("mark=null"));
  }

  /**
   * D-11: a call approved on its chat card, and one that runs under a standing
   * approval, carry no mark: the mark says the platform's own wait approved
   * the call from an outside AI app, which neither is. Mutant: either answer
   * of the approval returning true.
   */
  @Test
  void call_approvedOnItsCardOrUnderAGrant_carriesNoMark() {// NOSONAR
    ToolCallback markCallback = markToolCallback();
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpServerToolService.isRequireApproval(eq("echoMark"), any())).thenReturn(true);
    when(mcpToolApprovalService.requestApproval(anyString(),
                                                eq(CONVERSATION_ID), any(),
                                                eq("echoMark"),
                                                anyString(),
                                                eq(USERNAME),
                                                any(),
                                                anyBoolean(),
                                                any())).thenReturn(true);

    assertTrue(markCallback.call("{}", new ToolContext(Map.of("progressToken", "p-1"))).contains("mark=null"));
    verify(mcpToolApprovalService).requestApproval(anyString(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());

    // the first call ended its own conversation state
    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
    McpToolGrant grant = McpToolGrant.builder().id(7L).ownerType(McpToolGrantOwnerType.PLATFORM).build();
    when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant);

    assertTrue(markCallback.call("{}", new ToolContext(Map.of("progressToken", "p-1"))).contains("mark=null"));
    verify(mcpToolGrantService).recordUse(eq(grant), any());
  }

  private ToolCallback markToolCallback() {
    when(mcpServerToolService.getToolDefinitionByMethodName("echoMark")).thenReturn(new SimpleToolDefinition("echo_mark",
                                                                                                             "Echo mark",
                                                                                                             "Echoes the mark",
                                                                                                             "{\"type\":\"object\",\"properties\":{}}",
                                                                                                             true,
                                                                                                             false,
                                                                                                             null));
    when(mcpServerToolService.isAllowedTool(eq("echoMark"), any())).thenReturn(true);
    when(mcpServerToolService.isApprovalOutsideChatTool("echoMark")).thenReturn(true);
    return new McpToolCallbackProviderService(applicationContext,
                                              mcpServerToolService,
                                              mcpToolApprovalService,
                                              userAcl,
                                              List.of(new MarkToolPlugin()),
                                              mcpToolGrantService,
                                              new McpToolSpaceScopeService(spaceScopeResolvers),
                                              new McpToolPrecheckService(prechecks)).getToolCallbacks()[0];
  }

  /**
   * D-11: a call from an outside AI app whose wait ends with no approval on
   * the platform doesn't run, and is traced as timed out. Mutant: the wait's
   * end ignored.
   */
  @Test
  void call_outsideChatTool_expiredOnThePlatform_doesNotRun() {// NOSONAR
    bindOutsideApp();
    when(mcpServerToolService.isApprovalOutsideChatTool(TOOL_METHOD)).thenReturn(true);
    when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(true);
    when(mcpToolApprovalService.recordOutsideChatApproval(anyString(), any(), any(), any(), any())).thenReturn(true);
    when(mcpToolApprovalService.awaitOutsideChatApproval(anyString(), any(), any())).thenThrow(new UserToolTimeoutException("not approved in time"));

    UserToolTimeoutException e = assertThrows(UserToolTimeoutException.class, () -> toolCallback.call(TOOL_INPUT));

    assertEquals("not approved in time", e.getMessage());
    verify(mcpToolApprovalService, never()).traceOutsideChatApprovalAnswer(any(), any(), any(), anyBoolean());
    verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.APPROVAL_TIMEOUT));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * D-11: a call from an outside AI app denied on the platform doesn't run.
   * Mutant: the denial read as an approval.
   */
  @Test
  void call_outsideChatTool_deniedOnThePlatform_doesNotRun() {// NOSONAR
    bindOutsideApp();
    when(mcpServerToolService.isApprovalOutsideChatTool(TOOL_METHOD)).thenReturn(true);
    when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(true);
    when(mcpToolApprovalService.recordOutsideChatApproval(anyString(), any(), any(), any(), any())).thenReturn(true);
    when(mcpToolApprovalService.awaitOutsideChatApproval(anyString(), any(), any())).thenReturn(false);

    assertThrows(UserToolDeniedException.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolApprovalService).traceOutsideChatApprovalAnswer(any(), eq(TOOL_METHOD), eq(USERNAME), eq(false));
    verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_DENIED));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * D-11: a user waits on at most one call per tool: a call while another of
   * the same tool waits is refused at once, with no wait and no approval
   * request traced. Mutant: the record's answer ignored.
   */
  @Test
  void call_outsideChatTool_oneAlreadyWaiting_refusedWithoutWaiting() {// NOSONAR
    bindOutsideApp();
    when(mcpServerToolService.isApprovalOutsideChatTool(TOOL_METHOD)).thenReturn(true);
    when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(true);
    when(mcpToolApprovalService.recordOutsideChatApproval(anyString(), any(), any(), any(), any())).thenReturn(false);

    IllegalStateException e = assertThrows(IllegalStateException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(e.getMessage().contains("already has a call waiting"), e.getMessage());
    verify(mcpToolApprovalService, never()).awaitOutsideChatApproval(any(), any(), any());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.APPROVAL_REQUEST));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * D-11: a tool without {@code approval_outside_chat} keeps failing fast from
   * an outside AI app, whose call carries no conversation, even with an
   * approval store installed. Mutant: the key's check left out.
   */
  @Test
  void call_toolWithoutTheKey_fromOutsideApp_stillFailsFast() {// NOSONAR
    bindOutsideApp();
    lenient().when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(true);

    IllegalStateException e = assertThrows(IllegalStateException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(e.getMessage().contains("conversation"), e.getMessage());
    verify(mcpToolApprovalService, never()).recordOutsideChatApproval(any(), any(), any(), any(), any());
    verify(mcpToolApprovalService, never()).awaitOutsideChatApproval(any(), any(), any());
  }

  /**
   * D-11: with no approval store installed, a call of a tool that declares
   * {@code approval_outside_chat} fails fast from an outside AI app, as
   * before. Mutant: the store's presence not checked.
   */
  @Test
  void call_outsideChatTool_noStoreInstalled_failsFast() {// NOSONAR
    bindOutsideApp();
    when(mcpServerToolService.isApprovalOutsideChatTool(TOOL_METHOD)).thenReturn(true);
    when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(false);

    IllegalStateException e = assertThrows(IllegalStateException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(e.getMessage().contains("conversation"), e.getMessage());
    verify(mcpToolApprovalService, never()).recordOutsideChatApproval(any(), any(), any(), any(), any());
  }

  /**
   * D-11: the platform's own client never waits outside the chat: its call
   * with no conversation fails fast, whatever the tool declares. Mutant: the
   * internal client's check left out.
   */
  @Test
  void call_outsideChatTool_fromInternalClientWithoutConversation_failsFast() {// NOSONAR
    when(mcpServerToolService.isApprovalOutsideChatTool(TOOL_METHOD)).thenReturn(true);
    lenient().when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(true);

    IllegalStateException e = assertThrows(IllegalStateException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(e.getMessage().contains("conversation"), e.getMessage());
    verify(mcpToolApprovalService, never()).recordOutsideChatApproval(any(), any(), any(), any(), any());
  }

  /**
   * A call its add-on's precheck refuses shows no card and doesn't run: the
   * model reads the precheck's own message, and the call is traced as the
   * tool's refusal, never as an approval request (EXO-93796), and logged as one
   * DEBUG entry. Mutant: the precheck's refusal left out of the refusals.
   */
  @Test
  void call_precheckRefusal_showsNoCardAndDoesNotRun() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    McpToolCallPrecheck precheck = mock(McpToolCallPrecheck.class);
    when(precheck.supports(TOOL_METHOD)).thenReturn(true);
    doThrow(new IllegalArgumentException("forms.plan.mismatch: preview it first")).when(precheck)
                                                                                 .check(eq(TOOL_METHOD), any(), eq(USERNAME), any());
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(precheck));
    ListAppender<ILoggingEvent> logged = captureLogs();

    IllegalArgumentException e;
    try {
      e = assertThrows(IllegalArgumentException.class, () -> toolCallback.call(TOOL_INPUT));
    } finally {
      releaseLogs(logged);
    }

    assertEquals("forms.plan.mismatch: preview it first", e.getMessage());
    assertEquals(List.of(Level.DEBUG), levels(logged));
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.APPROVAL_REQUEST));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
    verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_ERROR));
  }

  /**
   * A call its precheck lets through is asked for approval as before, and the
   * precheck reads the arguments as the tool method receives them, with the
   * caller's authentication (D-11). Mutant: no authentication passed.
   */
  @Test
  void call_precheckPassing_stillAsksApproval() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    McpToolCallPrecheck precheck = mock(McpToolCallPrecheck.class);
    when(precheck.supports(TOOL_METHOD)).thenReturn(true);
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(precheck));
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    verify(precheck).check(eq(TOOL_METHOD),
                           eq(Map.of("name", "Bob")),
                           eq(USERNAME),
                           same(SecurityContextHolder.getContext().getAuthentication()));
    verify(mcpToolApprovalService).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
  }

  /**
   * A precheck that fails refuses the call rather than letting it reach its
   * card.
   */
  @Test
  void call_precheckFailure_refusesTheCall() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    McpToolCallPrecheck precheck = mock(McpToolCallPrecheck.class);
    when(precheck.supports(TOOL_METHOD)).thenReturn(true);
    doThrow(new IllegalStateException("database down")).when(precheck).check(any(), any(), any(), any());
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(precheck));

    IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(e.getMessage().contains("could not be checked"), e.getMessage());
    assertFalse(e.getMessage().contains("database down"), e.getMessage());
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
  }

  /**
   * A standing approval covering the call lets it run without a card: the run
   * is traced as granted with the grant id and owner type, and its use is
   * recorded.
   */
  @Test
  void call_coveredByGrant_runsWithoutCardAndTracesTheGrant() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    McpToolGrant grant = McpToolGrant.builder().id(7L).ownerType(McpToolGrantOwnerType.PLATFORM).build();
    when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant);

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    verify(mcpToolGrantService).recordUse(eq(grant), any());
    verify(mcpToolApprovalService).traceToolExecution(org.mockito.ArgumentMatchers.argThat(execution -> execution != null
        && execution.getToolExecutionType() == UserToolRequestType.TOOL_EXECUTION_GRANTED
        && Long.valueOf(7L).equals(execution.getGrantId())
        && "PLATFORM".equals(execution.getGrantOwnerType())));
  }

  /**
   * A call run under a standing approval is traced with the agent the internal
   * client named, so that EVA's Activity view names it (EXO-97383).
   */
  @Test
  void call_coveredByGrant_tracesTheAgent() {// NOSONAR
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    request.addHeader(TOOL_CONTEXT_AGENT_NAME_ID_PARAM, "agent-1");
    McpToolGrant grant = McpToolGrant.builder().id(7L).ownerType(McpToolGrantOwnerType.USER).build();
    when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant);

    toolCallback.call(TOOL_INPUT);

    verify(mcpToolApprovalService).traceToolExecution(org.mockito.ArgumentMatchers.argThat(execution -> execution != null
        && execution.getToolExecutionType() == UserToolRequestType.TOOL_EXECUTION_FINISHED
        && Long.valueOf(7L).equals(execution.getGrantId())
        && "agent-1".equals(execution.getAgentNameId())));
  }

  /**
   * A call a standing approval would cover is still prechecked first: a
   * refusing precheck stops it before any grant is looked up or used, and the
   * tool never starts (EXO-93796). Mutant: the precheck moved into the card
   * branch, after the grant lookup, which ran the call under the grant.
   */
  @Test
  void call_coveredByGrant_precheckRefusesBeforeTheGrant() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    McpToolGrant grant = McpToolGrant.builder().id(7L).ownerType(McpToolGrantOwnerType.PLATFORM).build();
    lenient().when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant);
    refusingPrecheck();

    IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> toolCallback.call(TOOL_INPUT));

    assertEquals("forms.plan.mismatch", e.getMessage());
    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
    verify(mcpToolGrantService, never()).recordUse(any(), any());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_GRANTED));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * A note changed while its card waited is not replaced once approved
   * (EXO-98327): the comparison comes after the answer, on a database session
   * restarted since, the model reads why, and the call is traced as outdated,
   * never as started nor declined. Mutants: no comparison; compared before the
   * card; the session kept; traced as an error.
   */
  @Test
  void call_targetChangedWhileTheCardWaited_doesNotRun() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID).addHeader(TOOL_CONTEXT_TARGET_STATE_PARAM, "s1");
    McpToolCallPrecheck precheck = changedTarget();
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);
    ListAppender<ILoggingEvent> logged = captureLogs();

    try (MockedStatic<RequestLifeCycle> lifeCycle = mockStatic(RequestLifeCycle.class)) {
      UserToolOutdatedException e = assertThrows(UserToolOutdatedException.class, () -> toolCallback.call(TOOL_INPUT));

      assertEquals("Tool execution outdated. Read it again.", e.getMessage());
      InOrder order = inOrder(mcpToolApprovalService, RequestLifeCycle.class, precheck);
      order.verify(mcpToolApprovalService).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
      order.verify(lifeCycle, () -> RequestLifeCycle.restartTransaction());
      order.verify(precheck).checkTargetUnchanged(TOOL_METHOD, Map.of("name", "Bob"), USERNAME, "s1");
    } finally {
      releaseLogs(logged);
    }
    assertEquals(List.of(Level.DEBUG), levels(logged));
    verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_OUTDATED));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_DENIED));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_ERROR));
  }

  /**
   * A standing approval doesn't let a call replace what changed since either.
   * Mutant: only a card's call compared.
   */
  @Test
  void call_coveredByGrant_targetChanged_doesNotRun() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID).addHeader(TOOL_CONTEXT_TARGET_STATE_PARAM, "s1");
    when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(McpToolGrant.builder()
                                                                                       .id(7L)
                                                                                       .ownerType(McpToolGrantOwnerType.USER)
                                                                                       .build());
    changedTarget();

    try (MockedStatic<RequestLifeCycle> lifeCycle = mockStatic(RequestLifeCycle.class)) {
      assertThrows(UserToolOutdatedException.class, () -> toolCallback.call(TOOL_INPUT));
    }
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * An unchanged target, or a call that came with no state, runs as before; a
   * state sent by any other client is not read.
   */
  @Test
  void call_targetUnchangedOrNoState_runs() {// NOSONAR
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    McpToolCallPrecheck precheck = changedTarget();

    try (MockedStatic<RequestLifeCycle> lifeCycle = mockStatic(RequestLifeCycle.class)) {
      bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
      assertTrue(toolCallback.call(TOOL_INPUT).contains("Hello Bob"));
      ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
      bindRequest("forged-context-id", CONVERSATION_ID).addHeader(TOOL_CONTEXT_TARGET_STATE_PARAM, "s1");
      assertTrue(toolCallback.call(TOOL_INPUT).contains("Hello Bob"));
      verify(precheck, never()).checkTargetUnchanged(any(), any(), any(), any());
      lifeCycle.verify(() -> RequestLifeCycle.restartTransaction(), never());

      ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
      bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID).addHeader(TOOL_CONTEXT_TARGET_STATE_PARAM, "s2");
      assertTrue(toolCallback.call(TOOL_INPUT).contains("Hello Bob"));
      verify(precheck).checkTargetUnchanged(any(), any(), any(), eq("s2"));
    }
  }

  /**
   * @return a precheck of the tool whose target is no longer in state « s1 »
   */
  private McpToolCallPrecheck changedTarget() {
    McpToolCallPrecheck precheck = mock(McpToolCallPrecheck.class);
    when(precheck.supports(TOOL_METHOD)).thenReturn(true);
    lenient().doThrow(new IllegalArgumentException("Read it again."))
             .when(precheck)
             .checkTargetUnchanged(any(), any(), any(), eq("s1"));
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(precheck));
    return precheck;
  }

  /**
   * A tool the user set to « Never » is refused before any standing approval
   * is looked up and before any card: no grant, a platform policy included,
   * runs it, the user is never asked, and the refusal tells the model where the
   * user turns it back on (EXO-97382). Mutant: the check moved after
   * {@code findApplicableGrant}, which ran the call under the grant.
   */
  @Test
  void call_toolTheUserSetToNever_refusedBeforeAnyGrantOrCard() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    McpToolGrant grant = McpToolGrant.builder().id(7L).ownerType(McpToolGrantOwnerType.PLATFORM).build();
    lenient().when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant);
    when(mcpServerToolService.readNeverToolNames(USERNAME)).thenReturn(Set.of(TOOL_METHOD));

    UserToolRefusedException e = assertThrows(UserToolRefusedException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(e.getMessage().contains("turned off by the user"), e.getMessage());
    assertTrue(e.getMessage().contains("Tool permissions"), e.getMessage());
    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
    verify(mcpToolGrantService, never()).recordUse(any(), any());
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_DENIED));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * A tool without approval, a read, is refused too once the user set it to
   * « Never »: the choice is about the tool, not about its card.
   */
  @Test
  void call_readToolTheUserSetToNever_refused() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpServerToolService.readNeverToolNames(USERNAME)).thenReturn(Set.of(TOOL_METHOD));

    assertThrows(UserToolRefusedException.class, () -> toolCallback.call(TOOL_INPUT));

    // refused before the approval branch, whatever the tool's requirement
    verify(mcpServerToolService, never()).isRequireApproval(any(), any());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * A user's « Never » entries that can't be read refuse the call, and the
   * model is not told the user turned the tool off. Mutant: the failed read
   * answered as the user's Never.
   */
  @Test
  void call_unreadableNeverEntries_refusedWithoutNamingTheUsersChoice() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpServerToolService.readNeverToolNames(USERNAME)).thenThrow(new IllegalStateException("store down"));

    UserToolRefusedException e = assertThrows(UserToolRefusedException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(e.getMessage().contains("couldn't be checked"), e.getMessage());
    assertFalse(e.getMessage().contains("turned the tool '" + TOOL_METHOD + "' off for"), e.getMessage());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * A « Never » set while the card waits holds: the approved call is refused
   * after the answer, as a switch-off made meanwhile is. Mutant: the check
   * made only before the card, which ran the call.
   */
  @Test
  void call_neverSetWhileTheCardWaits_refusedAfterTheApproval() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpServerToolService.readNeverToolNames(USERNAME)).thenReturn(Set.of(), Set.of(TOOL_METHOD));
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);

    assertThrows(UserToolRefusedException.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * Another user's « Never » is not asked: the call's own user is.
   */
  @Test
  void call_neverIsAskedForTheUserTheCallRunsAs() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    verify(mcpServerToolService, times(2)).readNeverToolNames(USERNAME);
  }

  /**
   * The grant decision gets the call as the server resolved it: user, snake
   * case tool name, trusted agent and conversation headers, the client, the
   * retry flag, and the arguments as the tool receives them.
   */
  @Test
  void call_grantDecisionGetsTheServerResolvedCall() {// NOSONAR
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    request.addHeader(TOOL_CONTEXT_AGENT_NAME_ID_PARAM, "agent-1");
    request.addHeader(TOOL_CONTEXT_RETRY_MESSAGE_ID_PARAM, "12");
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);

    toolCallback.call(TOOL_INPUT);

    ArgumentCaptor<McpToolGrantRequest> grantRequest = ArgumentCaptor.forClass(McpToolGrantRequest.class);
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, Object>> arguments = ArgumentCaptor.forClass(Map.class);
    verify(mcpToolGrantService).findApplicableGrant(grantRequest.capture(), arguments.capture());
    McpToolGrantRequest call = grantRequest.getValue();
    assertEquals(USERNAME, call.username());
    assertEquals(TOOL_METHOD, call.toolName());
    assertEquals("agent-1", call.agentNameId());
    assertEquals(CONVERSATION_ID, call.conversationId());
    assertEquals(MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID, call.clientId());
    assertTrue(call.retry());
    assertEquals(Map.of("name", "Bob"), arguments.getValue());
  }

  /**
   * A call carrying a 2 MB image runs the tool, and is decided on, with the
   * full input: only what is published or logged is shortened. Mutant: the
   * success log written with the input the tool runs on.
   */
  @Test
  void call_imageArgumentReachesTheToolAndTheGrantDecisionWhole() {// NOSONAR
    String image = "data:image/png;base64," + "A".repeat(2_796_203);
    String input = "{\"image_base64\":\"" + image + "\"}";
    when(mcpServerToolService.getToolDefinitionByMethodName("upload")).thenReturn(new SimpleToolDefinition("upload",
                                                                                                          "Upload",
                                                                                                          "Uploads an image",
                                                                                                          "{\"type\":\"object\",\"properties\":{\"image_base64\":{\"type\":\"string\"}}}",
                                                                                                          true,
                                                                                                          false,
                                                                                                          null));
    lenient().when(mcpServerToolService.isAllowedTool(eq("upload"), any())).thenReturn(true);
    lenient().when(mcpServerToolService.isRequireApproval(eq("upload"), any())).thenReturn(true);
    ToolCallback uploadCallback = new McpToolCallbackProviderService(applicationContext,
                                                                     mcpServerToolService,
                                                                     mcpToolApprovalService,
                                                                     userAcl,
                                                                     List.of(new UploadToolPlugin()),
                                                                     mcpToolGrantService,
                                                                     new McpToolSpaceScopeService(spaceScopeResolvers),
                                                                     new McpToolPrecheckService(prechecks)).getToolCallbacks()[0];
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);

    ListAppender<ILoggingEvent> logged = captureLogs();
    String output;
    try {
      output = uploadCallback.call(input);
    } finally {
      releaseLogs(logged);
    }

    assertEquals("\"received " + image.length() + "\"", output);
    assertTrue(logged.list.stream().anyMatch(event -> event.getFormattedMessage().contains("[image, ")), logged.list::toString);
    assertTrue(logged.list.stream().noneMatch(event -> event.getFormattedMessage().contains("AAAA")), "image logged");
    ArgumentCaptor<McpToolGrantRequest> grantRequest = ArgumentCaptor.forClass(McpToolGrantRequest.class);
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, Object>> arguments = ArgumentCaptor.forClass(Map.class);
    verify(mcpToolGrantService).findApplicableGrant(grantRequest.capture(), arguments.capture());
    assertEquals(input, grantRequest.getValue().toolInput());
    assertEquals(Map.of("imageBase64", image), arguments.getValue());
    verify(mcpToolApprovalService).requestApproval(any(), any(), any(), eq("upload"), eq(input), any(), any(), anyBoolean(), any());
  }

  /**
   * A call whose model set an argument to null runs, and the tool receives
   * the null. Mutant: the arguments merged with a collector that rejects a
   * null value, which fails the call.
   */
  @Test
  void call_argumentSetToNull_runsWithTheNull() {// NOSONAR
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);

    String output = toolCallback.call("{\"name\":null}");

    assertTrue(output.contains("Hello null"), output);
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_ERROR));
  }

  /**
   * The standing-approval decision of a call carrying a null argument gets
   * its arguments, the null kept, so an argument limit can still apply.
   * Mutant: the arguments lost (null), so no standing approval ever applies.
   */
  @Test
  void call_argumentSetToNull_grantDecisionGetsTheArguments() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);

    toolCallback.call("{\"name\":null}");

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, Object>> arguments = ArgumentCaptor.forClass(Map.class);
    verify(mcpToolGrantService).findApplicableGrant(any(), arguments.capture());
    Map<String, Object> expected = new HashMap<>();
    expected.put("name", null);
    assertEquals(expected, arguments.getValue());
  }

  /**
   * A call that gives one argument twice, once under each of its spellings,
   * is refused before anything reads it: no precheck, no standing approval,
   * no card and no waiting approval, and the tool doesn't run; a null under
   * either spelling changes nothing, as the server's front step leaves such a
   * call as it is. Mutants: the check left out, which ran the tool with one of
   * the values; the check made after the prechecks.
   */
  @Test
  void call_sameArgumentTwice_isRefusedBeforeAnything() {// NOSONAR
    ToolCallback upload = uploadCallback("{\"type\":\"object\",\"properties\":{\"image_base64\":{\"type\":\"string\"}}}");
    lenient().when(mcpServerToolService.isRequireApproval(eq("upload"), any())).thenReturn(true);
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    McpToolCallPrecheck precheck = mock(McpToolCallPrecheck.class);
    lenient().when(precheck.supports("upload")).thenReturn(true);
    lenient().when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(precheck));

    for (String input : List.of("{\"image_base64\":\"QQ\",\"imageBase64\":\"QUJD\"}",
                                "{\"imageBase64\":\"QUJD\",\"image_base64\":\"QQ\"}",
                                "{\"image_base64\":\"QQ\",\"imageBase64\":null}",
                                "{\"image_base64\":null,\"imageBase64\":\"QUJD\"}")) {
      ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
      IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> upload.call(input), input);
      assertTrue(e.getMessage().contains("given twice") && e.getMessage().contains("[image_base64]"), e.getMessage());
    }

    verify(precheck, never()).supports(any());
    verify(precheck, never()).check(any(), any(), any(), any());
    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    verify(mcpToolApprovalService, never()).recordOutsideChatApproval(any(), any(), any(), any(), any());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * A call that names an argument its tool doesn't have is refused before
   * anything reads it, as the tool would never receive it. Mutant: the
   * check of the tool's arguments left out.
   */
  @Test
  void call_unknownArgument_isRefusedBeforeAnything() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);

    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                                              () -> toolCallback.call("{\"name\":\"Bob\",\"title\":\"Sir\"}"));

    assertTrue(e.getMessage().contains("has no argument 'title'"), e.getMessage());
    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * A call that gives an argument under its other spelling ({@code imageBase64}
   * for the schema's {@code image_base64}) runs, and the card and the trace
   * read the call under the schema's name, as the tool gets it. Mutant: the
   * call kept as it was sent, so the card reads a name the schema doesn't
   * have.
   */
  @Test
  void call_anotherSpellingOfADeclaredName_runsUnderTheDeclaredName() {// NOSONAR
    ToolCallback upload = uploadCallback(new UploadToolPlugin());
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);

    assertEquals("\"received 4\"", upload.call("{\"imageBase64\":\"QUJD\"}"));

    ArgumentCaptor<String> cardInput = ArgumentCaptor.forClass(String.class);
    verify(mcpToolApprovalService).requestApproval(any(), any(), any(), any(), cardInput.capture(), any(), any(), anyBoolean(), any());
    assertEquals("{\"image_base64\":\"QUJD\"}", cardInput.getValue());
    verify(mcpToolApprovalService).traceToolExecution(org.mockito.ArgumentMatchers.argThat(execution -> execution != null
        && execution.getToolExecutionType() == UserToolRequestType.TOOL_EXECUTION_START
        && "{\"image_base64\":\"QUJD\"}".equals(execution.getToolInput())));
  }

  /**
   * An argument spelled neither as the schema declares it nor as its camel or
   * snake case is refused, naming the schema's names. Mutant: the names
   * compared once both are renamed to camel case, which reads
   * {@code image_base_64} as {@code image_base64}.
   */
  @Test
  void call_aWiderSpellingOfADeclaredName_isRefused() {// NOSONAR
    ToolCallback upload = uploadCallback("{\"type\":\"object\",\"properties\":{\"image_base64\":{\"type\":\"string\"}}}");

    IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> upload.call("{\"image_base_64\":\"QUJD\"}"));

    assertTrue(e.getMessage().contains("has no argument 'image_base_64'") && e.getMessage().contains("[image_base64]"), e.getMessage());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * Two declared names the tool method receives as one, given together, are
   * one argument given twice; so are two spellings of a declared name that do
   * not share a camel case; and a name that matches two declared ones is
   * refused, saying so. Mutants: the duplicates keyed on the
   * declared name only, which lets {@code content} and {@code content_}
   * through; keyed on the camel case of the name sent, which lets
   * {@code Name} and {@code name} through; a name matching two declared ones
   * taken as the first of them.
   */
  @Test
  void call_oneArgumentUnderTwoNamesThatDoNotShareACamelCase_isRefused() {// NOSONAR
    ToolCallback folded = uploadCallback("{\"type\":\"object\",\"properties\":{\"content\":{},\"content_\":{}}}");
    IllegalArgumentException foldedRefusal = assertThrows(IllegalArgumentException.class,
                                                          () -> folded.call("{\"content\":\"a\",\"content_\":\"b\"}"));

    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
    ToolCallback named = uploadCallback("{\"type\":\"object\",\"properties\":{\"Name\":{}}}");
    IllegalArgumentException namedRefusal = assertThrows(IllegalArgumentException.class,
                                                         () -> named.call("{\"Name\":\"a\",\"name\":\"b\"}"));

    assertTrue(foldedRefusal.getMessage().contains("given twice"), foldedRefusal.getMessage());
    assertTrue(namedRefusal.getMessage().contains("given twice") && namedRefusal.getMessage().contains("[Name]"),
               namedRefusal.getMessage());
    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
    ToolCallback ambiguous = uploadCallback("{\"type\":\"object\",\"properties\":{\"note_id\":{},\"noteId_\":{}}}");
    IllegalArgumentException ambiguousRefusal = assertThrows(IllegalArgumentException.class,
                                                             () -> ambiguous.call("{\"noteId\":\"a\"}"));
    assertTrue(ambiguousRefusal.getMessage().contains("matches more than one of its declared names"), ambiguousRefusal.getMessage());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * An input that is not a JSON object is left to the path it took before:
   * the check renames nothing in it, and the tool is never run with an empty
   * object in its place. Mutant: an empty object returned for it, which
   * traced and ran the call as {@code {}}.
   */
  @Test
  void call_inputThatIsNotAnObject_isLeftAsItIs() {// NOSONAR
    ToolCallback upload = uploadCallback("{\"type\":\"object\",\"properties\":{\"image_base64\":{\"type\":\"string\"}}}");

    for (String input : List.of("null", "[]", "not json")) {
      ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
      try {
        upload.call(input);
      } catch (RuntimeException e) {
        // the path it took before decides what happens to it
      }
    }

    verify(mcpToolApprovalService, never()).traceToolExecution(org.mockito.ArgumentMatchers.argThat(execution -> execution != null
        && "{}".equals(execution.getToolInput())));
  }

  /**
   * A call that gives its arguments under the schema's names runs, the tool
   * getting them renamed to its method's. Mutant: the schema's names taken
   * as unknown.
   */
  @Test
  void call_theSchemasExactNames_run() {// NOSONAR
    ToolCallback upload = uploadCallback("{\"type\":\"object\",\"properties\":{\"image_base64\":{\"type\":\"string\"}}}");

    assertEquals("\"received 4\"", upload.call("{\"image_base64\":\"QUJD\"}"));
  }

  /**
   * An empty {@code properties} object declares no argument: every name is
   * refused, the method's included. Mutant: an empty object taken as no
   * properties object, falling back on the method's names.
   */
  @Test
  void call_emptySchemaProperties_refuseEveryName() {// NOSONAR
    ToolCallback upload = uploadCallback("{\"type\":\"object\",\"properties\":{}}");

    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                                              () -> upload.call("{\"imageBase64\":\"QUJD\"}"));
    assertTrue(e.getMessage().contains("has no argument 'imageBase64'") && e.getMessage().contains("[]"), e.getMessage());
  }

  /**
   * A call that repeats one name runs with the name's last value. Through
   * {@code tools/call} the protocol layer reads the call into one map before
   * the server does, so every reader sees that value; this test pins the
   * callback's own parse of such a text, not a check of this class.
   */
  @Test
  void call_sameNameRepeated_runsWithItsLastValue() {// NOSONAR
    ToolCallback upload = uploadCallback("{\"type\":\"object\",\"properties\":{\"image_base64\":{\"type\":\"string\"}}}");

    assertEquals("\"received 4\"", upload.call("{\"image_base64\":\"QQ\",\"image_base64\":\"QUJD\"}"));
  }

  /**
   * A tool whose definition declares no properties has its arguments checked
   * against its method's, in either spelling: they run, read under the
   * method's names, and another name is refused. Mutants: no fallback, every
   * name accepted; the fallback taken as the schema, refusing the method's
   * names.
   */
  @Test
  void call_toolWithoutSchemaProperties_fallsBackOnItsMethodsArguments() {// NOSONAR
    ToolCallback upload = uploadCallback("{\"type\":\"object\"}");

    assertEquals("\"received 4\"", upload.call("{\"imageBase64\":\"QUJD\"}"));
    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
    assertEquals("\"received 4\"", upload.call("{\"image_base64\":\"QUJD\"}"));
    verify(mcpToolApprovalService, times(2)).traceToolExecution(org.mockito.ArgumentMatchers.argThat(execution -> execution != null
        && execution.getToolExecutionType() == UserToolRequestType.TOOL_EXECUTION_START
        && "{\"imageBase64\":\"QUJD\"}".equals(execution.getToolInput())));
    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
    IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> upload.call("{\"image\":\"QUJD\"}"));
    assertTrue(e.getMessage().contains("has no argument 'image'") && e.getMessage().contains("[imageBase64]"), e.getMessage());
    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
    try {
      upload.call("{\"image_base64\":null}");
    } catch (RuntimeException runFailure) {
      // the tool itself decides what a missing image gives
    }
    verify(mcpToolApprovalService).traceToolExecution(org.mockito.ArgumentMatchers.argThat(execution -> execution != null
        && execution.getToolExecutionType() == UserToolRequestType.TOOL_EXECUTION_START
        && "{\"imageBase64\":null}".equals(execution.getToolInput())));
  }

  /**
   * The fallback reads the method's arguments as the tool binds them: any
   * type but the tool context, an {@code Object} included. Mutants: the tool
   * context filtered the other way round, refusing {@code value}; no filter,
   * accepting {@code tool_context}.
   */
  @Test
  void call_fallbackOnTheMethod_keepsEveryArgumentButTheToolContext() {// NOSONAR
    when(mcpServerToolService.getToolDefinitionByMethodName("echoValue")).thenReturn(new SimpleToolDefinition("echo_value",
                                                                                                              "Echo value",
                                                                                                              "Echoes a value",
                                                                                                              "{\"type\":\"object\"}",
                                                                                                              true,
                                                                                                              false,
                                                                                                              null));
    when(mcpServerToolService.isAllowedTool(eq("echoValue"), any())).thenReturn(true);
    ToolCallback echo = new McpToolCallbackProviderService(applicationContext,
                                                           mcpServerToolService,
                                                           mcpToolApprovalService,
                                                           userAcl,
                                                           List.of(new ValueToolPlugin()),
                                                           mcpToolGrantService,
                                                           new McpToolSpaceScopeService(spaceScopeResolvers),
                                                           new McpToolPrecheckService(prechecks)).getToolCallbacks()[0];
    ToolContext toolContext = new ToolContext(Map.of("progressToken", "p-1"));

    assertEquals("\"echo=A\"", echo.call("{\"value\":\"A\"}", toolContext));
    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                                              () -> echo.call("{\"value\":\"A\",\"tool_context\":\"B\"}", toolContext));
    assertTrue(e.getMessage().contains("has no argument 'tool_context'") && e.getMessage().contains("[value]"), e.getMessage());
  }

  /**
   * D-11: an outside app's call that names one argument twice waits for no
   * approval: it is refused before its waiting approval is recorded, so the
   * platform never shows it. Mutant: the check made after the record.
   */
  @Test
  void call_outsideChatTool_sameArgumentTwice_recordsNoWait() {// NOSONAR
    ToolCallback upload = uploadCallback("{\"type\":\"object\",\"properties\":{\"image_base64\":{\"type\":\"string\"}}}");
    bindOutsideApp();
    lenient().when(mcpServerToolService.isApprovalOutsideChatTool("upload")).thenReturn(true);
    lenient().when(mcpToolApprovalService.isOutsideChatApprovalAvailable()).thenReturn(true);
    lenient().when(mcpToolApprovalService.recordOutsideChatApproval(any(), any(), any(), any(), any())).thenReturn(true);

    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                                              () -> upload.call("{\"image_base64\":\"QQ\",\"imageBase64\":\"QUJD\"}",
                                                                new ToolContext(Map.of())));
    assertTrue(e.getMessage().contains("given twice"), e.getMessage());

    verify(mcpToolApprovalService, never()).recordOutsideChatApproval(any(), any(), any(), any(), any());
    verify(mcpToolApprovalService, never()).awaitOutsideChatApproval(any(), any(), any());
  }

  /**
   * The agent and retry headers of a caller that isn't the internal client
   * are ignored.
   */
  @Test
  void call_agentAndRetryHeadersIgnoredOutsideTheInternalGate() {// NOSONAR
    MockHttpServletRequest request = bindRequest("forged-context-id", CONVERSATION_ID);
    request.addHeader(TOOL_CONTEXT_AGENT_NAME_ID_PARAM, "agent-1");
    request.addHeader(TOOL_CONTEXT_RETRY_MESSAGE_ID_PARAM, "12");

    assertThrows(IllegalStateException.class, () -> toolCallback.call(TOOL_INPUT));

    ArgumentCaptor<McpToolGrantRequest> grantRequest = ArgumentCaptor.forClass(McpToolGrantRequest.class);
    verify(mcpToolGrantService).findApplicableGrant(grantRequest.capture(), any());
    assertNull(grantRequest.getValue().agentNameId());
    assertNull(grantRequest.getValue().conversationId());
    assertFalse(grantRequest.getValue().retry());
  }

  /**
   * The chat turn of the internal client's request reaches the card; the call
   * runs the same way, the turn id deciding nothing.
   */
  @Test
  void call_approvalGatedTool_passesTheTurnIdFromTheInternalClientHeaderToTheCard() {// NOSONAR
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    request.addHeader(TOOL_CONTEXT_TURN_ID_PARAM, "turn-7");
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    verify(mcpToolApprovalService).requestApproval(anyString(),
                                                   eq(CONVERSATION_ID),
                                                   eq("turn-7"),
                                                   eq(TOOL_METHOD),
                                                   anyString(),
                                                   eq(USERNAME),
                                                   any(),
                                                   anyBoolean(),
                                                   any());
  }

  @Test
  void call_approvalGatedTool_withoutTurnIdHeader_asksWithNoTurnId() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    verify(mcpToolApprovalService).requestApproval(anyString(),
                                                   eq(CONVERSATION_ID),
                                                   isNull(),
                                                   eq(TOOL_METHOD),
                                                   anyString(),
                                                   eq(USERNAME),
                                                   any(),
                                                   anyBoolean(),
                                                   any());
  }

  /**
   * Without a grant, the card offers "Always allow" when a grant store is
   * installed, with the limit the tool's evaluator proposes.
   */
  @Test
  void call_withoutGrant_cardOffersAlwaysAllow() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    McpToolGrantConstraint constraint = new McpToolGrantConstraint(McpToolGrantConstraint.EMAIL_DOMAIN_KIND, "example.com");
    when(mcpToolGrantService.isGrantStoreAvailable()).thenReturn(true);
    when(mcpToolGrantService.allowsStandingApproval(eq(TOOL_METHOD), any())).thenReturn(true);
    when(mcpToolGrantService.proposeConstraint(eq(TOOL_METHOD), any())).thenReturn(constraint);
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);

    toolCallback.call(TOOL_INPUT);

    verify(mcpToolApprovalService).requestApproval(anyString(),
                                                   eq(CONVERSATION_ID), any(),
                                                   eq(TOOL_METHOD),
                                                   anyString(),
                                                   eq(USERNAME),
                                                   any(McpToolGrantRequest.class),
                                                   eq(true),
                                                   eq(constraint));
  }

  /**
   * A call the tool never lets run unasked shows a card without "Always
   * allow".
   */
  @Test
  void call_callTheToolForbidsGrantsFor_cardDoesntOfferAlwaysAllow() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpToolGrantService.isGrantStoreAvailable()).thenReturn(true);
    when(mcpToolGrantService.allowsStandingApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);

    toolCallback.call(TOOL_INPUT);

    verify(mcpToolApprovalService).requestApproval(anyString(),
                                                   eq(CONVERSATION_ID), any(),
                                                   eq(TOOL_METHOD),
                                                   anyString(),
                                                   eq(USERNAME),
                                                   any(),
                                                   eq(false),
                                                   eq(null));
  }

  /**
   * An "always ask" tool shows its card even when a grant would cover it, and
   * the card never offers "Always allow".
   */
  @Test
  void call_alwaysAskTool_neverUsesNorOffersAGrant() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpServerToolService.isAlwaysAsk(TOOL_METHOD)).thenReturn(true);
    when(mcpServerToolService.hasApprovalScope(any())).thenReturn(true);
    lenient().when(mcpToolGrantService.isGrantStoreAvailable()).thenReturn(true);
    lenient().when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(McpToolGrant.builder().id(1L).ownerType(McpToolGrantOwnerType.USER).build());
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);

    toolCallback.call(TOOL_INPUT);

    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
    verify(mcpToolApprovalService).requestApproval(anyString(),
                                                   eq(CONVERSATION_ID), any(),
                                                   eq(TOOL_METHOD),
                                                   anyString(),
                                                   eq(USERNAME),
                                                   any(),
                                                   eq(false),
                                                   eq(null));
  }

  /**
   * An "always ask" tool is asked even when its definition doesn't require
   * approval.
   */
  @Test
  void call_alwaysAskTool_asksEvenWithoutRequireApproval() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    lenient().when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    when(mcpServerToolService.isAlwaysAsk(TOOL_METHOD)).thenReturn(true);
    when(mcpServerToolService.hasApprovalScope(any())).thenReturn(true);
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(false);

    assertThrows(io.meeds.mcp.server.model.UserToolDeniedException.class, () -> toolCallback.call(TOOL_INPUT));
  }

  /**
   * In a turn started by a tapped choice, a tool that writes shows its card,
   * without « Always allow » and whatever grant covers it, even when it asks
   * nothing otherwise. Mutant: the header not read.
   *
   * @param approved the card's answer
   */
  @ParameterizedTest
  @ValueSource(booleans = { true, false })
  void call_writeOfATappedTurn_asksWhateverTheTool(boolean approved) {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID).addHeader(TOOL_CONTEXT_EVERY_WRITE_ASKS_PARAM, "true");
    lenient().when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    when(mcpServerToolService.isWriteTool(TOOL_METHOD)).thenReturn(true);
    when(mcpServerToolService.hasApprovalScope(any())).thenReturn(true);
    answerCard(approved);

    if (approved) {
      assertTrue(toolCallback.call(TOOL_INPUT).contains("Hello Bob"));
    } else {
      assertThrows(UserToolDeniedException.class, () -> toolCallback.call(TOOL_INPUT));
    }

    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
    verify(mcpToolApprovalService).requestApproval(anyString(),
                                                   eq(CONVERSATION_ID), any(),
                                                   eq(TOOL_METHOD),
                                                   anyString(),
                                                   eq(USERNAME),
                                                   any(),
                                                   eq(false),
                                                   eq(null));
  }

  /** A tool that only reads shows no card in such a turn. Mutant: every tool asked. */
  @Test
  void call_readOfATappedTurn_asksNothing() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID).addHeader(TOOL_CONTEXT_EVERY_WRITE_ASKS_PARAM, "true");
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    when(mcpServerToolService.isWriteTool(TOOL_METHOD)).thenReturn(false);

    assertTrue(toolCallback.call(TOOL_INPUT).contains("Hello Bob"));

    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
  }

  /** A write of such a turn is refused, not run, when no card can be shown. */
  @Test
  void call_writeOfATappedTurn_refusedWithoutApprovalScope() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID).addHeader(TOOL_CONTEXT_EVERY_WRITE_ASKS_PARAM, "true");
    when(mcpServerToolService.isWriteTool(TOOL_METHOD)).thenReturn(true);
    when(mcpServerToolService.hasApprovalScope(any())).thenReturn(false);

    assertThrows(IllegalAccessException.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /** The header of a caller that isn't the platform's own client is ignored. */
  @Test
  void call_everyWriteAsksHeaderOfAnotherCaller_isIgnored() {// NOSONAR
    bindRequest("forged-context-id", CONVERSATION_ID).addHeader(TOOL_CONTEXT_EVERY_WRITE_ASKS_PARAM, "true");
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);

    assertTrue(toolCallback.call(TOOL_INPUT).contains("Hello Bob"));

    verify(mcpServerToolService, never()).isWriteTool(any());
  }

  /**
   * An "always ask" tool its user approves runs once; one they decline never
   * runs, and is traced as declined. Mutant: the answer of the card of an
   * "always ask" tool not read.
   *
   * @param approved the card's answer
   */
  @ParameterizedTest
  @ValueSource(booleans = { true, false })
  void call_alwaysAskTool_runsOnlyOnceApproved(boolean approved) {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpServerToolService.isAlwaysAsk(TOOL_METHOD)).thenReturn(true);
    when(mcpServerToolService.hasApprovalScope(any())).thenReturn(true);
    answerCard(approved);

    if (approved) {
      assertTrue(toolCallback.call(TOOL_INPUT).contains("Hello Bob"));
    } else {
      assertThrows(UserToolDeniedException.class, () -> toolCallback.call(TOOL_INPUT));
    }

    List<UserToolRequestType> steps = traces().stream().map(UserToolExecution::getToolExecutionType).toList();
    assertEquals(approved, steps.contains(UserToolRequestType.TOOL_EXECUTION_START), steps.toString());
    assertEquals(!approved, steps.contains(UserToolRequestType.TOOL_EXECUTION_DENIED), steps.toString());
  }

  /**
   * A card kept for later ends the call with {@link UserToolKeptException}:
   * the tool never runs, and the call is traced as kept, never as denied or
   * timed out, so the chat does not read it as the user's refusal. It is one
   * DEBUG entry. Mutant: the kept card left out of the refusals.
   */
  @Test
  void call_cardKeptForLater_isTracedAsKeptAndNotRun() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any()))
                                                                                                                  .thenThrow(new UserToolKeptException(McpToolApprovalService.KEPT_RESULT));

    ListAppender<ILoggingEvent> logged = captureLogs();

    UserToolKeptException e;
    try {
      e = assertThrows(UserToolKeptException.class, () -> toolCallback.call(TOOL_INPUT));
    } finally {
      releaseLogs(logged);
    }

    assertEquals(McpToolApprovalService.KEPT_RESULT, e.getMessage());
    assertEquals(List.of(Level.DEBUG), levels(logged));
    verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.APPROVAL_KEPT));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_DENIED));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.APPROVAL_TIMEOUT));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * An approval granted after the tool was switched off doesn't run the call,
   * and a call refused because the tool is switched off says so.
   */
  @Test
  void call_approvalGrantedAfterSwitchOff_isRefusedAndNotRun() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpServerToolService.isAllowedTool(eq(TOOL_METHOD), any())).thenReturn(true, false);
    when(mcpServerToolService.isToolDisabled(TOOL_METHOD)).thenReturn(true);
    when(mcpToolApprovalService.requestApproval(anyString(),
                                                eq(CONVERSATION_ID), any(),
                                                eq(TOOL_METHOD),
                                                anyString(),
                                                eq(USERNAME),
                                                any(),
                                                anyBoolean(),
                                                any())).thenReturn(true);

    IllegalAccessException e = assertThrows(IllegalAccessException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(e.getMessage().contains("execution isn't allowed"), e.getMessage());
    assertTrue(e.getMessage().contains("switched off"), e.getMessage());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * A call the tool-level check refuses, as it does for a tool an
   * administrator switched off, never reaches the tool nor the approval flow.
   */
  @Test
  void call_toolRefusedByTheToolLevelCheck_isNotRun() {// NOSONAR
    when(mcpServerToolService.isAllowedTool(eq(TOOL_METHOD), any())).thenReturn(false);

    assertThrows(IllegalAccessException.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * An "always ask" tool is refused to a caller that can't be asked (no
   * approval scope, as external MCP clients' plain write tokens), even though
   * such a caller runs other write tools without a card.
   */
  @Test
  void call_alwaysAskTool_refusedWithoutApprovalScope() {// NOSONAR
    when(mcpServerToolService.isAlwaysAsk(TOOL_METHOD)).thenReturn(true);
    when(mcpServerToolService.hasApprovalScope(any())).thenReturn(false);

    IllegalAccessException e = assertThrows(IllegalAccessException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(e.getMessage().contains("every time"), e.getMessage());
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * A plain write caller of a tool that isn't "always ask" keeps running it
   * without a card, as before standing approvals.
   */
  @Test
  void call_plainWriteCaller_runsUnaskedWhenNotAlwaysAsk() {// NOSONAR
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
  }

  /**
   * R3 on the server: an internal client sending an agent account acting for
   * a person is refused before anything runs, and traced as an error.
   */
  @Test
  void call_agentAccountActingForAPerson_refusedAndTracedAsError() {// NOSONAR
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    addIdentityHeaders(request, USERNAME, "AGENT", "agent-mail", "EMAIL_ASSISTANT", USERNAME, "[\"EMAIL_ASSISTANT\"]", "MENTION", null);

    assertThrows(IllegalStateException.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_ERROR));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * R1: the call runs as the acting identity's subject and nothing else; an
   * identity naming another account than the one the call runs as is
   * refused, traced as an error.
   */
  @Test
  void call_actingIdentityForAnotherAccount_refusedAndTracedAsError() {// NOSONAR
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    addIdentityHeaders(request, "mary", "USER", "mary", null, "mary", "[]", "CHAT", null);

    IllegalStateException e = assertThrows(IllegalStateException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(e.getMessage().contains("mary"), e.getMessage());
    verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_ERROR));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * The acting identity the server resolved reaches the grant decision (its
   * grant scope as the agent), the card (pushed to the person the call is
   * for) and every step of the trace.
   */
  @Test
  void call_actingIdentityReachesGrantCardAndTrace() {// NOSONAR
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    addIdentityHeaders(request, USERNAME, "USER", USERNAME, null, USERNAME, "[\"COMPLETION\",\"EMAIL_ASSISTANT\"]", "CHAT", "EMAIL_ASSISTANT");
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);

    toolCallback.call(TOOL_INPUT);

    ActingIdentity expected = ActingIdentity.person(USERNAME, Origin.CHAT).withHop("COMPLETION").withHop("EMAIL_ASSISTANT");
    ArgumentCaptor<McpToolGrantRequest> grantRequest = ArgumentCaptor.forClass(McpToolGrantRequest.class);
    verify(mcpToolGrantService).findApplicableGrant(grantRequest.capture(), any());
    assertEquals(expected, grantRequest.getValue().actingIdentity());
    assertEquals("EMAIL_ASSISTANT", grantRequest.getValue().agentNameId());
    assertEquals(USERNAME, grantRequest.getValue().username());
    verify(mcpToolApprovalService).requestApproval(anyString(),
                                                   eq(CONVERSATION_ID), any(),
                                                   eq(TOOL_METHOD),
                                                   anyString(),
                                                   eq(USERNAME),
                                                   eq(grantRequest.getValue()),
                                                   anyBoolean(),
                                                   any());
    verify(mcpToolApprovalService).traceToolExecution(org.mockito.ArgumentMatchers.argThat(execution -> execution != null
        && execution.getToolExecutionType() == UserToolRequestType.TOOL_EXECUTION_FINISHED
        && USERNAME.equals(execution.getUsername())
        && USERNAME.equals(execution.getActorUserName())
        && "USER".equals(execution.getActorKind())
        && USERNAME.equals(execution.getOnBehalfOf())
        && List.of("COMPLETION", "EMAIL_ASSISTANT").equals(execution.getAgentChain())
        && "CHAT".equals(execution.getOrigin())));
  }

  /**
   * T3: an agent account acting as itself has nobody to approve its write;
   * the grant lookup comes first, then the call is refused before any card or
   * wait, traced as denied.
   */
  @Test
  void call_agentActingAsItselfWithoutGrant_refusedAsDeniedWithoutCard() {// NOSONAR
    bindAgentAccount();
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    addAgentAccountHeaders(request);

    ListAppender<ILoggingEvent> logged = captureLogs();
    UserToolRefusedException e;
    try {
      e = assertThrows(UserToolRefusedException.class, () -> toolCallback.call(TOOL_INPUT));
    } finally {
      releaseLogs(logged);
    }
    assertEquals(List.of(Level.DEBUG), levels(logged));

    assertTrue(e.getMessage().contains("nobody"), e.getMessage());
    verify(mcpToolGrantService).findApplicableGrant(any(), any());
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_DENIED));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_ERROR));
  }

  /**
   * An unattended agent-account run carries no conversation: it gets the
   * refusal written for an agent acting as itself, not the one asking the LLM
   * to tell a user, and is traced as denied.
   */
  @Test
  void call_agentActingAsItselfWithoutConversation_refusedAsDenied() {// NOSONAR
    bindAgentAccount();
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(TOOL_CONTEXT_ID_PARAM, TOOL_CONTEXT_ID);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    addAgentAccountHeaders(request);

    UserToolRefusedException e = assertThrows(UserToolRefusedException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(e.getMessage().contains("nobody"), e.getMessage());
    assertFalse(e.getMessage().contains("tell the user"), e.getMessage());
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_DENIED));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_ERROR));
  }

  /**
   * An agent account acting as itself writes under its own grant: the grant
   * lookup decides before any refusal.
   */
  @Test
  void call_agentActingAsItselfUnderItsGrant_runs() {// NOSONAR
    bindAgentAccount();
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(TOOL_CONTEXT_ID_PARAM, TOOL_CONTEXT_ID);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    addAgentAccountHeaders(request);
    McpToolGrant grant = McpToolGrant.builder().id(8L).ownerType(McpToolGrantOwnerType.USER).build();
    when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant);

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    ArgumentCaptor<McpToolGrantRequest> grantRequest = ArgumentCaptor.forClass(McpToolGrantRequest.class);
    verify(mcpToolGrantService).findApplicableGrant(grantRequest.capture(), any());
    assertEquals("agent-user:agent-mail", grantRequest.getValue().agentNameId());
    assertEquals("agent-mail", grantRequest.getValue().username());
  }

  /**
   * An agent account's call to a require_approval tool needs its own grant
   * whatever the internal client's scope: under a plain write scope, which
   * skips the approval branch, an ungranted call is refused before it runs,
   * traced as denied, with the no-approver explanation. Mutant: the agent
   * check removed, which ran it ungranted.
   */
  @Test
  void call_agentGatedToolUnderPlainWriteScopeWithoutGrant_refusedAsDenied() {// NOSONAR
    bindAgentAccount();
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    when(mcpServerToolService.isApprovalGatedTool(TOOL_METHOD)).thenReturn(true);
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(TOOL_CONTEXT_ID_PARAM, TOOL_CONTEXT_ID);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    addAgentAccountHeaders(request);

    UserToolRefusedException e = assertThrows(UserToolRefusedException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(e.getMessage().contains("nobody can approve it"), e.getMessage());
    ArgumentCaptor<McpToolGrantRequest> grantRequest = ArgumentCaptor.forClass(McpToolGrantRequest.class);
    verify(mcpToolGrantService).findApplicableGrant(grantRequest.capture(), any());
    assertEquals("agent-user:agent-mail", grantRequest.getValue().agentNameId());
    verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_DENIED));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
  }

  /**
   * An agent account's call to a require_approval tool under a plain write
   * scope runs under its own grant, traced as granted, its use recorded.
   * Mutant: the grant ignored, which refused every such call.
   */
  @Test
  void call_agentGatedToolUnderPlainWriteScopeWithGrant_runs() {// NOSONAR
    bindAgentAccount();
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    when(mcpServerToolService.isApprovalGatedTool(TOOL_METHOD)).thenReturn(true);
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(TOOL_CONTEXT_ID_PARAM, TOOL_CONTEXT_ID);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    addAgentAccountHeaders(request);
    McpToolGrant grant = McpToolGrant.builder().id(9L).ownerType(McpToolGrantOwnerType.USER).build();
    when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant);

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    verify(mcpToolGrantService).recordUse(eq(grant), any());
    verify(mcpToolApprovalService).traceToolExecution(org.mockito.ArgumentMatchers.argThat(execution -> execution != null
        && execution.getToolExecutionType() == UserToolRequestType.TOOL_EXECUTION_GRANTED
        && Long.valueOf(9L).equals(execution.getGrantId())));
  }

  /**
   * An agent account's write that its own grant would cover is prechecked
   * first too: a refusing precheck stops it before the agent's grant is looked
   * up, and the tool never starts (EXO-93796). Mutant: the precheck only on
   * the approval branch, which ran the agent's write under its grant.
   */
  @Test
  void call_agentGatedToolWithGrant_precheckRefusesBeforeTheGrant() {// NOSONAR
    bindAgentAccount();
    // the agent path's setup, which a refused call never reads
    lenient().when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    lenient().when(mcpServerToolService.isApprovalGatedTool(TOOL_METHOD)).thenReturn(true);
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(TOOL_CONTEXT_ID_PARAM, TOOL_CONTEXT_ID);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    addAgentAccountHeaders(request);
    McpToolGrant grant = McpToolGrant.builder().id(9L).ownerType(McpToolGrantOwnerType.USER).build();
    lenient().when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant);
    refusingPrecheck();

    IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> toolCallback.call(TOOL_INPUT));

    assertEquals("forms.plan.mismatch", e.getMessage());
    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
    verify(mcpToolGrantService, never()).recordUse(any(), any());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * An agent account's own write whose answer was stopped doesn't run, though
   * its grant would cover it: refused before the grant is looked up, or, when
   * the stop comes later, before the tool starts (EXO-98324). Mutants: either
   * check left to the calls that ask for an approval.
   */
  @Test
  void call_agentGatedToolOfAStoppedAnswer_neverRuns() {// NOSONAR
    bindAgentAccount();
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    when(mcpServerToolService.isApprovalGatedTool(TOOL_METHOD)).thenReturn(true);
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(TOOL_CONTEXT_ID_PARAM, TOOL_CONTEXT_ID);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    addAgentAccountHeaders(request);
    McpToolGrant grant = McpToolGrant.builder().id(9L).ownerType(McpToolGrantOwnerType.USER).build();
    lenient().when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant);
    UserToolStoppedException stopped = new UserToolStoppedException("stopped");

    org.mockito.Mockito.doThrow(stopped).when(mcpToolApprovalService).checkNotStopped(any(), any(), any());
    assertThrows(UserToolStoppedException.class, () -> toolCallback.call(TOOL_INPUT));
    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());

    org.mockito.Mockito.doNothing().doThrow(stopped).when(mcpToolApprovalService).checkNotStopped(any(), any(), any());
    assertThrows(UserToolStoppedException.class, () -> toolCallback.call(TOOL_INPUT));
    verify(mcpToolGrantService).findApplicableGrant(any(), any());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * An agent account's call to a tool that asks for no approval, an ungated
   * write such as setting a category, runs as a person's would: no grant is
   * looked up. Mutant: every agent call gated.
   */
  @Test
  void call_agentUngatedWriteUnderPlainWriteScope_runsWithoutGrantLookup() {// NOSONAR
    bindAgentAccount();
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    when(mcpServerToolService.isApprovalGatedTool(TOOL_METHOD)).thenReturn(false);
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(TOOL_CONTEXT_ID_PARAM, TOOL_CONTEXT_ID);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    addAgentAccountHeaders(request);

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
  }

  /**
   * A person's call to a require_approval tool under a plain write scope
   * keeps today's behaviour exactly: it runs unasked, with no grant lookup.
   * Mutant: the agent check applied to every actor.
   */
  @Test
  void call_personGatedToolUnderPlainWriteScope_unchanged() {// NOSONAR
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    lenient().when(mcpServerToolService.isApprovalGatedTool(TOOL_METHOD)).thenReturn(true);
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    addIdentityHeaders(request, USERNAME, "USER", USERNAME, null, USERNAME, "[\"COMPLETION\"]", "CHAT", "COMPLETION");

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_DENIED));
    verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_FINISHED));
  }

  /**
   * Binds the agent account as the user the call runs as.
   */
  private void bindAgentAccount() {
    ConversationState.setCurrent(new ConversationState(new Identity("agent-mail")));
    when(userAcl.getUserIdentity("agent-mail")).thenReturn(new Identity("agent-mail"));
  }

  /**
   * Adds the headers of the agent account acting as itself, running a
   * proposal its owner approved: a run that reads for a mention is limited to
   * a space, where no write runs.
   *
   * @param request the request
   */
  private static void addAgentAccountHeaders(MockHttpServletRequest request) {
    addIdentityHeaders(request,
                       "agent-mail",
                       "AGENT",
                       "agent-mail",
                       "EMAIL_ASSISTANT",
                       null,
                       "[\"EMAIL_ASSISTANT\"]",
                       "PROPOSAL",
                       "agent-user:agent-mail");
  }

  /**
   * Adds the internal client's user and acting-identity headers, each one
   * only when given.
   *
   * @param request       the request
   * @param userName      the user header
   * @param kind          the actor kind
   * @param actorUserName the actor login
   * @param actorAgent    the actor agent
   * @param onBehalfOf    the person
   * @param chain         the chain
   * @param origin        the origin
   * @param grantScope    the grant scope, sent as the agent header
   */
  private static void addIdentityHeaders(MockHttpServletRequest request, // NOSONAR the headers, each one its own
                                         String userName,
                                         String kind,
                                         String actorUserName,
                                         String actorAgent,
                                         String onBehalfOf,
                                         String chain,
                                         String origin,
                                         String grantScope) {
    Map<String, String> headers = new java.util.HashMap<>();
    headers.put(TOOL_CONTEXT_USER_NAME_PARAM, userName);
    headers.put(TOOL_CONTEXT_ACTOR_KIND_PARAM, kind);
    headers.put(TOOL_CONTEXT_ACTOR_USER_NAME_PARAM, actorUserName);
    headers.put(TOOL_CONTEXT_ACTOR_AGENT_NAME_ID_PARAM, actorAgent);
    headers.put(TOOL_CONTEXT_ON_BEHALF_OF_PARAM, onBehalfOf);
    headers.put(TOOL_CONTEXT_AGENT_CHAIN_PARAM, chain);
    headers.put(TOOL_CONTEXT_ORIGIN_PARAM, origin);
    headers.put(TOOL_CONTEXT_AGENT_NAME_ID_PARAM, grantScope);
    headers.forEach((name, value) -> {
      if (value != null) {
        request.addHeader(name, value);
      }
    });
  }

  /**
   * A denied call carrying a 2 MB image writes no image to the log, and the
   * user's denial is one DEBUG entry. Mutants: the input logged
   * as received; the denial logged at WARN.
   */
  @Test
  void call_deniedImageCall_logsNoImageAndNoWarning() {// NOSONAR
    String image = "B".repeat(2_796_203);
    ToolCallback uploadCallback = uploadCallback(new UploadToolPlugin());
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(false);
    ListAppender<ILoggingEvent> logged = captureLogs();

    try {
      assertThrows(UserToolDeniedException.class, () -> uploadCallback.call("{\"image_base64\":\"" + image + "\"}"));
    } finally {
      releaseLogs(logged);
    }

    assertEquals(List.of(Level.DEBUG), levels(logged));
    assertTrue(logged.list.stream().noneMatch(event -> event.getFormattedMessage().contains("BBBB")), "image logged");
    assertTrue(logged.list.stream().anyMatch(event -> event.getFormattedMessage().contains("[image, ")), logged.list::toString);
  }

  /**
   * A failing call carrying a 2 MB image is one ERROR that logs no image, and
   * the explanation sent to the model carries the placeholder instead of it,
   * and blames no input type. Mutants: the input unredacted in the
   * explanation; in the ERROR; the failure logged twice; the input types
   * blamed for a tool that ran.
   */
  @Test
  void call_failingImageCall_explainsAndLogsWithoutTheImage() {// NOSONAR
    String image = "C".repeat(2_796_203);
    ToolCallback uploadCallback = uploadCallback(new FailingUploadToolPlugin());
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);
    ListAppender<ILoggingEvent> logged = captureLogs();

    IllegalStateException e;
    try {
      e = assertThrows(IllegalStateException.class, () -> uploadCallback.call("{\"image_base64\":\"" + image + "\"}"));
    } finally {
      releaseLogs(logged);
    }

    assertTrue(e.getMessage().contains("[image, "), e.getMessage());
    assertFalse(e.getMessage().contains("CCCC"), "image in the explanation");
    assertFalse(e.getMessage().contains("input types"), e.getMessage());
    assertTrue(e.getMessage().startsWith("Error calling Tool '"), e.getMessage());
    assertEquals(List.of(Level.ERROR), levels(logged));
    assertTrue(logged.list.stream().noneMatch(event -> event.getFormattedMessage().contains("CCCC")), "image logged");
  }

  /**
   * What is not found or not allowed is a normal answer, logged at DEBUG only,
   * and the model reads the tool's own message. Mutants: logged at WARN or
   * ERROR; one of the two types left out.
   */
  @Test
  void call_notFoundOrNotAllowed_isNotLoggedAsAnIncident() {// NOSONAR
    for (Exception refusal : List.of(new ObjectNotFoundException("Note 5 not found"),
                                     new IllegalAccessException("Note 5 is not yours"))) {
      ListAppender<ILoggingEvent> logged = new ListAppender<>();

      Exception e = callFailingWith(refusal, logged);

      assertSame(refusal, e);
      assertEquals(List.of(Level.DEBUG), levels(logged));
    }
  }

  /**
   * A tool behind a class proxy, as the ones of the other addons, that throws
   * a refusal it doesn't declare: the caller gets the refusal itself, the trace
   * its message, and it is one DEBUG entry. Mutant: the proxy's wrapper kept.
   */
  @Test
  void call_undeclaredRefusalOfAProxiedTool_isReadAsTheRefusal() {// NOSONAR
    ObjectNotFoundException refusal = new ObjectNotFoundException("Article 5 not found");
    ProxyFactory proxyFactory = new ProxyFactory(new UndeclaringUploadToolPlugin(refusal));
    proxyFactory.setProxyTargetClass(true);
    ListAppender<ILoggingEvent> logged = new ListAppender<>();

    Exception e = callFailing((McpToolPlugin) proxyFactory.getProxy(), logged);

    assertSame(refusal, e);
    assertEquals(List.of(Level.DEBUG), levels(logged));
    verify(mcpToolApprovalService).traceToolExecution(argThat(execution -> execution != null
                                                                           && "Error: Article 5 not found".equals(execution.getToolOutput())));
  }

  /**
   * An approval nobody answered in time is one DEBUG entry. Mutant: the
   * timeout left out of the refusals.
   */
  @Test
  void call_approvalTimedOut_isNotLoggedAsAnIncident() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    UserToolTimeoutException timeout = new UserToolTimeoutException("No answer in time");
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenThrow(timeout);
    ListAppender<ILoggingEvent> logged = captureLogs();

    try {
      assertSame(timeout, assertThrows(UserToolTimeoutException.class, () -> toolCallback.call(TOOL_INPUT)));
    } finally {
      releaseLogs(logged);
    }

    assertEquals(List.of(Level.DEBUG), levels(logged));
  }

  /**
   * An invalid argument is one WARN with its cause. Mutants: logged at ERROR;
   * logged at DEBUG; the cause left out.
   */
  @Test
  void call_invalidArgument_isOneWarningWithItsCause() {// NOSONAR
    ListAppender<ILoggingEvent> logged = new ListAppender<>();

    Exception e = callFailingWith(new IllegalArgumentException("Task 7 is not assigned to bob"), logged);

    assertEquals("Task 7 is not assigned to bob", e.getMessage());
    assertEquals(List.of(Level.WARN), levels(logged));
    assertEquals("Task 7 is not assigned to bob", logged.list.getFirst().getThrowableProxy().getMessage());
  }

  /**
   * A failure the tool reports is one ERROR with its cause. Mutants: logged
   * twice; logged at WARN.
   */
  @Test
  void call_toolFailure_isOneErrorWithItsCause() {// NOSONAR
    ListAppender<ILoggingEvent> logged = new ListAppender<>();

    callFailingWith(new IllegalStateException("Mail server unreachable"), logged);

    assertEquals(List.of(Level.ERROR), levels(logged));
    assertEquals("Mail server unreachable", logged.list.getFirst().getThrowableProxy().getMessage());
  }

  /**
   * A failure around the tool run, as reading the user's identity, is logged
   * too. Mutant: only the failures of the tool run logged.
   */
  @Test
  void call_failureOutOfTheToolRun_isOneError() {// NOSONAR
    when(userAcl.getUserIdentity(USERNAME)).thenThrow(new UnsupportedOperationException("identity unavailable"));
    ListAppender<ILoggingEvent> logged = captureLogs();

    try {
      assertThrows(UnsupportedOperationException.class, () -> toolCallback.call(TOOL_INPUT));
    } finally {
      releaseLogs(logged);
    }

    assertEquals(List.of(Level.ERROR), levels(logged));
  }

  /**
   * An argument the tool can't be called with keeps the hint on the input
   * types, and is one WARN. Mutants: the hint dropped for every failure; the
   * call logged as a failure.
   */
  @Test
  void call_argumentOfAnotherType_explainsTheInputTypes() {// NOSONAR
    ToolCallback uploadCallback = uploadCallback(new TypedUploadToolPlugin());
    when(mcpServerToolService.isRequireApproval(eq("upload"), any())).thenReturn(false);

    ListAppender<ILoggingEvent> logged = captureLogs();

    IllegalArgumentException e;
    try {
      e = assertThrows(IllegalArgumentException.class, () -> uploadCallback.call("{\"image\":\"not an object\"}"));
    } finally {
      releaseLogs(logged);
    }

    assertEquals(List.of(Level.WARN), levels(logged));
    assertTrue(e.getMessage().contains("Please check the allowed Tool input types"), e.getMessage());
  }

  /**
   * A tool that ran and whose result can't be written blames no input type.
   * Mutant: the hint kept for every Jackson exception.
   */
  @Test
  void call_resultThatCannotBeWritten_blamesNoInputType() {// NOSONAR
    ToolCallback uploadCallback = uploadCallback(new UnwritableResultToolPlugin());
    when(mcpServerToolService.isRequireApproval(eq("upload"), any())).thenReturn(false);

    IllegalStateException e = assertThrows(IllegalStateException.class, () -> uploadCallback.call("{\"image_base64\":\"AA\"}"));

    assertFalse(e.getMessage().contains("input types"), e.getMessage());
    assertInstanceOf(JacksonException.class, e.getCause());
  }

  /**
   * Calls a tool that fails.
   *
   * @param failure what the tool throws
   * @param logged  receives what the service logs
   * @return what the caller gets
   */
  private Exception callFailingWith(Exception failure, ListAppender<ILoggingEvent> logged) {
    return callFailing(new ThrowingUploadToolPlugin(failure), logged);
  }

  private Exception callFailing(McpToolPlugin plugin, ListAppender<ILoggingEvent> logged) {
    ToolCallback uploadCallback = uploadCallback(plugin);
    when(mcpServerToolService.isRequireApproval(eq("upload"), any())).thenReturn(false);
    // A call clears the current user when it ends
    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
    ListAppender<ILoggingEvent> captured = captureLogs();
    try {
      return assertThrows(Exception.class, () -> uploadCallback.call("{\"image_base64\":\"AA\"}"));
    } finally {
      releaseLogs(captured);
      logged.list.addAll(captured.list);
    }
  }

  private List<Level> levels(ListAppender<ILoggingEvent> logged) {
    return logged.list.stream().map(ILoggingEvent::getLevel).toList();
  }

  /**
   * A tool's refusal that a Spring proxy wrapped, because the method threw a
   * checked exception it doesn't declare, reaches the model as the refusal
   * itself, with its own text, and is traced with it: never as the generic
   * « check the allowed Tool input types » explanation (EXO-96257, night run
   * 3 Dec, a content refusal).
   * Mutant: the undeclared-exception wrapper left wrapped.
   */
  @Test
  void call_undeclaredRefusalOfAProxiedTool_reachesTheModelAsItself() {// NOSONAR
    ToolCallback uploadCallback = uploadCallback(new ProxyWrappedRefusalToolPlugin());
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);

    IllegalAccessException e = assertThrows(IllegalAccessException.class, () -> uploadCallback.call("{\"image_base64\":\"QQ==\"}"));

    assertEquals(REFUSAL, e.getMessage());
    verify(mcpToolApprovalService).traceToolExecution(org.mockito.ArgumentMatchers.argThat(execution -> execution != null
        && execution.getToolExecutionType() == UserToolRequestType.TOOL_EXECUTION_ERROR
        && ("Error: " + REFUSAL).equals(execution.getToolOutput())));
  }

  /**
   * Every wrapper between the tool method and the callback is removed, nested
   * in any order, and an exception that wraps nothing is kept.
   * Mutants: one of the three wrappers not unwrapped; the loop stopping after
   * one level.
   */
  @Test
  void toolCause_unwrapsEveryWrapperToTheToolsOwnException() {// NOSONAR
    IllegalAccessException refusal = new IllegalAccessException(REFUSAL);
    Throwable wrapped = new org.springframework.ai.tool.execution.ToolExecutionException(null,
                                                                                        new java.lang.reflect.InvocationTargetException(new java.lang.reflect.UndeclaredThrowableException(refusal)));

    assertSame(refusal, McpToolCallbackProviderService.MethodToolCallbackWrapper.toolCause(wrapped));
    assertSame(refusal, McpToolCallbackProviderService.MethodToolCallbackWrapper.toolCause(refusal));
    java.lang.reflect.UndeclaredThrowableException empty = new java.lang.reflect.UndeclaredThrowableException(null);
    assertSame(empty, McpToolCallbackProviderService.MethodToolCallbackWrapper.toolCause(empty));
  }

  /**
   * Builds the callback of an upload tool that requires approval.
   *
   * @param plugin the upload tool
   * @return its callback
   */
  private ToolCallback uploadCallback(McpToolPlugin plugin) {
    return uploadCallback(plugin,
                          plugin instanceof TypedUploadToolPlugin ? "{\"type\":\"object\",\"properties\":{\"image\":{\"type\":\"object\"}}}"
                                                                  : "{\"type\":\"object\",\"properties\":{\"image_base64\":{\"type\":\"string\"}}}");
  }

  /**
   * Builds the callback of an upload tool that requires approval.
   *
   * @param plugin      the upload tool
   * @param inputSchema its input schema
   * @return its callback
   */
  private ToolCallback uploadCallback(McpToolPlugin plugin, String inputSchema) {
    when(mcpServerToolService.getToolDefinitionByMethodName("upload")).thenReturn(new SimpleToolDefinition("upload",
                                                                                                          "Upload",
                                                                                                          "Uploads an image",
                                                                                                          inputSchema,
                                                                                                          true,
                                                                                                          false,
                                                                                                          null));
    lenient().when(mcpServerToolService.isAllowedTool(eq("upload"), any())).thenReturn(true);
    lenient().when(mcpServerToolService.isRequireApproval(eq("upload"), any())).thenReturn(true);
    return new McpToolCallbackProviderService(applicationContext,
                                              mcpServerToolService,
                                              mcpToolApprovalService,
                                              userAcl,
                                              List.of(plugin),
                                              mcpToolGrantService,
                                              new McpToolSpaceScopeService(spaceScopeResolvers),
                                              new McpToolPrecheckService(prechecks)).getToolCallbacks()[0];
  }

  /**
   * Starts capturing what the service logs, down to DEBUG.
   *
   * @return the capture
   */
  private ListAppender<ILoggingEvent> captureLogs() {
    Logger logger = (Logger) LoggerFactory.getLogger(McpToolCallbackProviderService.class);
    ListAppender<ILoggingEvent> logged = new ListAppender<>();
    logged.start();
    logger.setLevel(Level.DEBUG);
    logger.addAppender(logged);
    return logged;
  }

  /**
   * Stops a capture started by {@link #captureLogs()}.
   *
   * @param logged the capture
   */
  private void releaseLogs(ListAppender<ILoggingEvent> logged) {
    Logger logger = (Logger) LoggerFactory.getLogger(McpToolCallbackProviderService.class);
    logger.detachAppender(logged);
    logger.setLevel(null);
  }

  /**
   * A call limited to a space, to a tool that declares no space scope, is
   * refused before any card or grant lookup and before the tool runs, traced
   * as out of scope (never as denied, which reads as the user's refusal) and
   * not logged as an incident, and the model reads which space it may reach.
   * Mutants: the space scope check not called from the wrapper; the refusal
   * logged at WARN or ERROR; the refusal traced as denied.
   */
  @Test
  void call_spaceScopedCallToAnUndeclaredTool_refusedAsOutOfScope() {// NOSONAR
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    addIdentityHeaders(request, USERNAME, "USER", USERNAME, null, USERNAME, "[\"COMPLETION\"]", "MENTION", "COMPLETION");
    request.addHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM, "12");
    ListAppender<ILoggingEvent> logged = captureLogs();

    SpaceScopeRefusedException e;
    try {
      e = assertThrows(SpaceScopeRefusedException.class, () -> toolCallback.call(TOOL_INPUT));
    } finally {
      releaseLogs(logged);
    }

    assertEquals(List.of(Level.DEBUG), levels(logged));
    assertTrue(e.getMessage().contains("space with id 12"), e.getMessage());
    verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_OUT_OF_SCOPE));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_DENIED));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_ERROR));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
  }

  /**
   * A call limited to a space, to a read tool whose space argument is absent,
   * runs with the call's space filled in, and the trace records the arguments
   * it ran with. Mutant: the wrapper keeps the arguments as sent.
   */
  @Test
  void call_spaceScopedCallWithoutItsSpace_runsWithTheSpaceFilledIn() {// NOSONAR
    SimpleToolDefinition read = new SimpleToolDefinition(TOOL_METHOD,
                                                         "Greet",
                                                         "Greets someone",
                                                         "{}",
                                                         false,
                                                         false,
                                                         new ToolAnnotations("Greet", true, false, true, false, null));
    read.setSpaceScope(new SpaceScopeDeclaration("name", "use_scope", null, null, false, null, null, false, null, null));
    when(mcpServerToolService.getToolDefinitionByMethodName(TOOL_METHOD)).thenReturn(read);
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    addIdentityHeaders(request, USERNAME, "USER", USERNAME, null, USERNAME, "[\"COMPLETION\"]", "MENTION", "COMPLETION");
    request.addHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM, "12");

    String output = toolCallback.call("{}");

    assertTrue(output.contains("Hello 12"), output);
    verify(mcpToolApprovalService).traceToolExecution(org.mockito.ArgumentMatchers.argThat(execution -> execution != null
        && execution.getToolExecutionType() == UserToolRequestType.TOOL_EXECUTION_START
        && "{\"name\":12}".equals(execution.getToolInput())));
  }

  /**
   * A call limited to a space that gives the tool's space argument under its
   * other spelling runs: the space scope check reads the call under the
   * declared name. Mutant: the names given back after the space scope check,
   * which refuses the other spelling.
   */
  @Test
  void call_spaceScopedCall_readsTheSpaceArgumentUnderItsDeclaredName() {// NOSONAR
    SimpleToolDefinition read = new SimpleToolDefinition("upload",
                                                         "Upload",
                                                         "Uploads an image",
                                                         "{\"type\":\"object\",\"properties\":{\"image_base64\":{\"type\":\"string\"}}}",
                                                         false,
                                                         false,
                                                         new ToolAnnotations("Upload", true, false, true, false, null));
    read.setSpaceScope(new SpaceScopeDeclaration("image_base64", "use_scope", null, null, false, null, null, false, null, null));
    when(mcpServerToolService.getToolDefinitionByMethodName("upload")).thenReturn(read);
    when(mcpServerToolService.isAllowedTool(eq("upload"), any())).thenReturn(true);
    when(mcpServerToolService.isRequireApproval(eq("upload"), any())).thenReturn(false);
    ToolCallback upload = new McpToolCallbackProviderService(applicationContext,
                                                             mcpServerToolService,
                                                             mcpToolApprovalService,
                                                             userAcl,
                                                             List.of(new UploadToolPlugin()),
                                                             mcpToolGrantService,
                                                             new McpToolSpaceScopeService(spaceScopeResolvers),
                                                             new McpToolPrecheckService(prechecks)).getToolCallbacks()[0];
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    addIdentityHeaders(request, USERNAME, "USER", USERNAME, null, USERNAME, "[\"COMPLETION\"]", "MENTION", "COMPLETION");
    request.addHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM, "12");

    assertEquals("\"received 2\"", upload.call("{\"imageBase64\":12}"));
  }

  /**
   * A call refused by its space scope is traced as rewritten, under the
   * declared names the check read. Mutant: the trace given the rewritten call
   * only after the space scope check, which traced the call as sent.
   */
  @Test
  void call_outOfScopeCall_isTracedUnderTheDeclaredNames() {// NOSONAR
    SimpleToolDefinition read = new SimpleToolDefinition("upload",
                                                         "Upload",
                                                         "Uploads an image",
                                                         "{\"type\":\"object\",\"properties\":{\"image_base64\":{\"type\":\"string\"}}}",
                                                         false,
                                                         false,
                                                         new ToolAnnotations("Upload", true, false, true, false, null));
    read.setSpaceScope(new SpaceScopeDeclaration("image_base64", "use_scope", null, null, false, null, null, false, null, null));
    when(mcpServerToolService.getToolDefinitionByMethodName("upload")).thenReturn(read);
    when(mcpServerToolService.isAllowedTool(eq("upload"), any())).thenReturn(true);
    ToolCallback upload = new McpToolCallbackProviderService(applicationContext,
                                                             mcpServerToolService,
                                                             mcpToolApprovalService,
                                                             userAcl,
                                                             List.of(new UploadToolPlugin()),
                                                             mcpToolGrantService,
                                                             new McpToolSpaceScopeService(spaceScopeResolvers),
                                                             new McpToolPrecheckService(prechecks)).getToolCallbacks()[0];
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    addIdentityHeaders(request, USERNAME, "USER", USERNAME, null, USERNAME, "[\"COMPLETION\"]", "MENTION", "COMPLETION");
    request.addHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM, "12");

    assertThrows(SpaceScopeRefusedException.class, () -> upload.call("{\"imageBase64\":13}"));

    verify(mcpToolApprovalService).traceToolExecution(org.mockito.ArgumentMatchers.argThat(execution -> execution != null
        && execution.getToolExecutionType() == UserToolRequestType.TOOL_EXECUTION_OUT_OF_SCOPE
        && "{\"image_base64\":13}".equals(execution.getToolInput())));
  }

  /**
   * An approved proposal limited to a space runs a write declared in that
   * space only after the space scope check, and still through the standing
   * approvals and the card; the same write in another space is refused
   * before either. Mutants: the space scope check moved after the approval;
   * every write refused under a space scope.
   */
  @Test
  void call_spaceScopedProposalWrite_checkedThenStillAsked() {// NOSONAR
    SimpleToolDefinition write = new SimpleToolDefinition(TOOL_METHOD,
                                                          "Greet",
                                                          "Greets someone",
                                                          "{}",
                                                          true,
                                                          false,
                                                          new ToolAnnotations("Greet", false, false, false, false, null));
    write.setSpaceScope(new SpaceScopeDeclaration("name", null, null, null, false, null, null, false, null, null));
    when(mcpServerToolService.getToolDefinitionByMethodName(TOOL_METHOD)).thenReturn(write);
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    addIdentityHeaders(request, USERNAME, "USER", USERNAME, null, USERNAME, "[]", "PROPOSAL", null);
    request.addHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM, "12");

    assertThrows(SpaceScopeRefusedException.class, () -> toolCallback.call("{\"name\":13}"));
    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());

    String output = toolCallback.call("{\"name\":12}");

    assertTrue(output.contains("Hello 12"), output);
    verify(mcpToolGrantService).findApplicableGrant(any(), any());
    verify(mcpToolApprovalService).requestApproval(anyString(),
                                                   eq(CONVERSATION_ID), any(),
                                                   eq(TOOL_METHOD),
                                                   anyString(),
                                                   eq(USERNAME),
                                                   any(),
                                                   anyBoolean(),
                                                   any());
  }

  /**
   * An agent account's approved proposal, limited to a space, to a write that
   * declares no space scope is refused although a grant covers it: the space
   * scope check runs before any grant lookup, the tool never runs, and
   * nothing is traced as started. Mutants: the space scope check moved after
   * the grant lookup; a covering grant letting an undeclared write run.
   */
  @Test
  void call_spaceScopedAgentWriteUndeclaredWithCoveringGrant_refusedBeforeTheGrant() {// NOSONAR
    bindAgentAccount();
    // lenient: the refusal comes before the approval and grant steps these set up, which is what is pinned
    lenient().when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    lenient().when(mcpServerToolService.isApprovalGatedTool(TOOL_METHOD)).thenReturn(true);
    McpToolGrant grant = McpToolGrant.builder().id(9L).ownerType(McpToolGrantOwnerType.USER).build();
    lenient().when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant);
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    addAgentAccountHeaders(request);
    request.addHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM, "12");

    SpaceScopeRefusedException e = assertThrows(SpaceScopeRefusedException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(e.getMessage().contains("space with id 12"), e.getMessage());
    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
    verify(mcpToolGrantService, never()).recordUse(any(), any());
    verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_OUT_OF_SCOPE));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_GRANTED));
  }

  /**
   * The right to make a kept call was taken away between the request and its
   * approval (EXO-98516): the call is refused, the approval isn't taken, no
   * card is shown and nothing runs. Mutant: an approved proposal not
   * prechecked.
   */
  @Test
  void call_rightTakenAwayBeforeTheApproval_doesNotRun() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID).addHeader(TOOL_CONTEXT_PROPOSAL_ID_PARAM, "41");
    lenient().when(mcpToolGrantService.takeApprovedCall(any(), anyBoolean())).thenReturn(true);
    refusingPrecheck();

    IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> toolCallback.call(TOOL_INPUT));

    assertEquals("forms.plan.mismatch", e.getMessage());
    verify(mcpToolGrantService, never()).takeApprovedCall(any(), anyBoolean());
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * Installs a precheck that refuses every call of the test tool with
   * {@code forms.plan.mismatch}.
   */
  private void refusingPrecheck() {
    McpToolCallPrecheck precheck = mock(McpToolCallPrecheck.class);
    when(precheck.supports(TOOL_METHOD)).thenReturn(true);
    doThrow(new IllegalArgumentException("forms.plan.mismatch")).when(precheck).check(eq(TOOL_METHOD), any(), any(), any());
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(precheck));
  }

  /**
   * A call that isn't limited runs as before: an undeclared tool, its
   * arguments as sent, traced as sent. Mutant: the space scope check applied
   * to every call, which refuses it.
   */
  @Test
  void call_callWithoutSpaceScope_runsAsBefore() {// NOSONAR
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    addIdentityHeaders(request, USERNAME, "USER", USERNAME, null, USERNAME, "[\"COMPLETION\"]", "CHAT", "COMPLETION");

    String output = toolCallback.call(TOOL_INPUT);

    assertTrue(output.contains("Hello Bob"), output);
    verify(mcpToolApprovalService).traceToolExecution(org.mockito.ArgumentMatchers.argThat(execution -> execution != null
        && execution.getToolExecutionType() == UserToolRequestType.TOOL_EXECUTION_START
        && TOOL_INPUT.equals(execution.getToolInput())));
    verify(spaceScopeResolvers, never()).orderedStream();
  }

  @Test
  void getToolCallbacks_wrapsPublicPluginMethods() {// NOSONAR
    assertEquals(1, service.getToolCallbacks().length);
    assertEquals(TOOL_METHOD, toolCallback.getToolDefinition().name());
  }

  private ToolCallback uploadCallback(String inputSchema) {
    ToolCallback upload = uploadCallback(new UploadToolPlugin(), inputSchema);
    lenient().when(mcpServerToolService.isRequireApproval(eq("upload"), any())).thenReturn(false);
    return upload;
  }

  private static UserToolExecution argThatIs(UserToolRequestType type) {
    return org.mockito.ArgumentMatchers.argThat(execution -> execution != null && execution.getToolExecutionType() == type);
  }

  /**
   * Authenticates the call as an outside AI app's token for the user, with
   * the approval scope.
   */
  private static void bindOutsideApp() {
    bindOutsideApp("SCOPE_mcp.tools.writeWithApproval");
  }

  /**
   * Authenticates the call as an outside AI app's token for the user, with
   * the given scope authority.
   *
   * @param scope the scope authority the token holds
   */
  private static void bindOutsideApp(String scope) {
    List<GrantedAuthority> authorities = List.of(new SimpleGrantedAuthority(scope));
    DefaultOAuth2AuthenticatedPrincipal principal = new DefaultOAuth2AuthenticatedPrincipal(USERNAME,
                                                                                            Map.of(OAuth2TokenIntrospectionClaimNames.SUB,
                                                                                                   USERNAME,
                                                                                                   OAuth2TokenIntrospectionClaimNames.CLIENT_ID,
                                                                                                   OUTSIDE_APP),
                                                                                            authorities);
    OAuth2AccessToken accessToken = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER,
                                                          "outside-token",
                                                          Instant.now(),
                                                          Instant.now().plusSeconds(60));
    SecurityContextHolder.getContext().setAuthentication(new BearerTokenAuthentication(principal, accessToken, authorities));
  }

  /**
   * A call its user approved on the card is traced with who approved it, from
   * its start on (EXO-98145); the card's own step carries nobody. « Always »
   * answers the card the same way as « once ». Mutant: the approver of the card
   * not kept.
   */
  @Test
  void call_approvedOnItsCard_tracesTheApprover() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    answerCard(true);

    toolCallback.call(TOOL_INPUT);

    List<UserToolExecution> traces = traces();
    assertEquals(List.of(UserToolRequestType.APPROVAL_REQUEST,
                         UserToolRequestType.TOOL_EXECUTION_START,
                         UserToolRequestType.TOOL_EXECUTION_FINISHED),
                 traces.stream().map(UserToolExecution::getToolExecutionType).toList());
    assertNull(traces.get(0).getApprovedBy());
    assertEquals(USERNAME, traces.get(1).getApprovedBy());
    assertEquals(USERNAME, traces.get(2).getApprovedBy());
    assertNull(traces.get(2).getProposalId());
    assertNull(traces.get(2).getRunId());
  }

  /**
   * An approved call whose tool then fails still says who approved it.
   */
  @Test
  void call_approvedThenFailed_tracesTheApprover() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    ToolCallback failing = uploadCallback(new ThrowingUploadToolPlugin(new IllegalStateException("Mail server unreachable")));
    answerCard(true);

    assertThrows(IllegalStateException.class, () -> failing.call("{\"image_base64\":\"AA\"}"));

    UserToolExecution last = traces().getLast();
    assertEquals(UserToolRequestType.TOOL_EXECUTION_ERROR, last.getToolExecutionType());
    assertEquals(USERNAME, last.getApprovedBy());
  }

  /**
   * A card its user declined names no approver, whatever the headers say.
   */
  @Test
  void call_declinedOnItsCard_tracesNoApprover() {// NOSONAR
    addApprovalHeaders(bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID));
    answerCard(false);

    assertThrows(UserToolDeniedException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(traces().stream().allMatch(trace -> trace.getApprovedBy() == null));
  }

  /**
   * A call approved on its card, then refused because the tool was switched
   * off meanwhile, never ran: no step names an approver. Mutant: the approver
   * set on the trace as soon as the card is answered.
   */
  @Test
  void call_approvedThenSwitchedOff_tracesNoApprover() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    when(mcpServerToolService.isAllowedTool(eq(TOOL_METHOD), any())).thenReturn(true, false);
    answerCard(true);

    assertThrows(IllegalAccessException.class, () -> toolCallback.call(TOOL_INPUT));

    assertTrue(traces().stream().allMatch(trace -> trace.getApprovedBy() == null));
  }

  /**
   * An approved proposal its precheck refuses never ran either: the refusal
   * names no approver.
   */
  @Test
  void call_approvedProposalRefusedByItsPrecheck_tracesNoApprover() {// NOSONAR
    addApprovalHeaders(bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID));
    refusingPrecheck();

    IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> toolCallback.call(TOOL_INPUT));

    assertEquals("forms.plan.mismatch", e.getMessage());
    UserToolExecution last = traces().getLast();
    assertEquals(UserToolRequestType.TOOL_EXECUTION_ERROR, last.getToolExecutionType());
    assertNull(last.getApprovedBy());
  }

  /**
   * An approved proposal that a standing approval also covers is traced with
   * both: the approval that let it run, and the person who approved it, who
   * isn't the user of the call.
   */
  @Test
  void call_approvedProposalUnderAGrant_tracesTheGrantAndTheApprover() {// NOSONAR
    addApprovalHeaders(bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID));
    McpToolGrant grant = McpToolGrant.builder().id(7L).ownerType(McpToolGrantOwnerType.USER).build();
    when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant);

    toolCallback.call(TOOL_INPUT);

    UserToolExecution last = traces().getLast();
    assertEquals(UserToolRequestType.TOOL_EXECUTION_FINISHED, last.getToolExecutionType());
    assertEquals(USERNAME, last.getUsername());
    assertEquals("mary", last.getApprovedBy());
    assertEquals(42L, last.getProposalId());
    assertEquals(9L, last.getRunId());
    assertEquals(7L, last.getGrantId());
  }

  /**
   * A call run under a standing approval alone names no approver.
   */
  @Test
  void call_coveredByGrantAlone_tracesNoApprover() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    McpToolGrant grant = McpToolGrant.builder().id(7L).ownerType(McpToolGrantOwnerType.USER).build();
    when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant);

    toolCallback.call(TOOL_INPUT);

    assertNull(traces().getLast().getApprovedBy());
  }

  /**
   * None of the three headers lets a call run, alone or together, the approver
   * being the user of the call or somebody else: without a grant the user is
   * still asked, and their « no » stops it. Mutant: the card skipped when a
   * header is there.
   *
   * @param proposalId the proposal header, null for none
   * @param approvedBy the approver header, null for none
   * @param runId the run header, null for none
   */
  @ParameterizedTest
  @CsvSource({ "42,,", ",john,", ",mary,", ",,9", "42,john,", "42,mary,", "42,john,9", "42,mary,9" })
  void call_approvalHeaders_neverLetACallRun(String proposalId, String approvedBy, String runId) {// NOSONAR
    addApprovalHeaders(bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID), proposalId, approvedBy, runId);
    answerCard(false);

    assertThrows(UserToolDeniedException.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolApprovalService).requestApproval(any(),
                                                   any(),
                                                   any(),
                                                   any(),
                                                   any(),
                                                   eq(USERNAME),
                                                   any(),
                                                   anyBoolean(),
                                                   any());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * Nor do they let an agent account write without its own grant.
   *
   * @param proposalId the proposal header, null for none
   * @param approvedBy the approver header, null for none
   * @param runId the run header, null for none
   */
  @ParameterizedTest
  @CsvSource({ "42,,", ",mary,", ",,9", "42,mary,9", "42,agent-mail,9" })
  void call_approvalHeaders_neverLetAnAgentWriteUngranted(String proposalId, String approvedBy, String runId) {// NOSONAR
    bindAgentAccount();
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    addAgentAccountHeaders(request);
    addApprovalHeaders(request, proposalId, approvedBy, runId);

    assertThrows(UserToolRefusedException.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
    assertTrue(traces().stream().allMatch(trace -> trace.getApprovedBy() == null));
  }

  /**
   * Nor do they for a tool that requires approval when the client's token holds
   * the plain write scope, which skips the approval branch: the agent account
   * still needs its own grant. Mutant: that check skipped when an approver is
   * named.
   */
  @Test
  void call_approvalHeaders_neverLetAnAgentWriteUnderAPlainWriteScope() {// NOSONAR
    bindAgentAccount();
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    when(mcpServerToolService.isApprovalGatedTool(TOOL_METHOD)).thenReturn(true);
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    addAgentAccountHeaders(request);
    addApprovalHeaders(request);

    assertThrows(UserToolRefusedException.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * Nor for a tool set to always ask, whose definition requires no approval:
   * the card is shown. Mutant: that setting ignored when an approver is named.
   */
  @Test
  void call_approvalHeaders_neverReplaceTheCardOfAnAlwaysAskTool() {// NOSONAR
    addApprovalHeaders(bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID));
    lenient().when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);
    when(mcpServerToolService.isAlwaysAsk(TOOL_METHOD)).thenReturn(true);
    when(mcpServerToolService.hasApprovalScope(any())).thenReturn(true);
    answerCard(false);

    assertThrows(UserToolDeniedException.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * The call of an approved proposal runs without a card, for an "always ask"
   * tool too, and is traced as granted under no stored grant, with who approved
   * it; no standing approval is looked for, nor counted as used when one covers
   * the call too. Mutants: the approval not looked for when the tool always
   * asks; the card asked although it was taken; the step not traced as granted.
   *
   * @param alwaysAsk whether the tool always asks
   */
  @ParameterizedTest
  @ValueSource(booleans = { true, false })
  void call_approvedProposal_runsWithoutCardWhateverTheTool(boolean alwaysAsk) {// NOSONAR
    bindApprovedProposal();
    when(mcpServerToolService.isAlwaysAsk(TOOL_METHOD)).thenReturn(alwaysAsk);
    lenient().when(mcpServerToolService.hasApprovalScope(any())).thenReturn(true);
    lenient().when(mcpToolGrantService.findApplicableGrant(any(), any()))
             .thenReturn(McpToolGrant.builder().id(7L).ownerType(McpToolGrantOwnerType.USER).build());
    when(mcpToolGrantService.takeApprovedCall(any(), eq(false))).thenReturn(true);

    assertTrue(toolCallback.call(TOOL_INPUT).contains("Hello Bob"));

    verifyNoCard();
    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
    verify(mcpToolGrantService, never()).recordUse(any(), any());
    UserToolExecution last = traces().getLast();
    assertEquals(UserToolRequestType.TOOL_EXECUTION_FINISHED, last.getToolExecutionType());
    assertEquals("mary", last.getApprovedBy());
    assertEquals(42L, last.getProposalId());
    assertNull(last.getGrantId());
    assertEquals(McpToolGrantOwnerType.USER.name(), last.getGrantOwnerType());
    verify(mcpToolApprovalService).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_GRANTED));
  }

  /**
   * The approval is looked for with the call as the server resolved it, and
   * the arguments as they were received, not completed with the space the call
   * is limited to, which the tool still runs with: a read that asks for
   * approval, since no write is completed. Mutant: the completed arguments
   * given.
   */
  @Test
  void call_approvedProposalLimitedToASpace_isComparedAsReceived() {// NOSONAR
    SimpleToolDefinition read = new SimpleToolDefinition(TOOL_METHOD,
                                                          "Greet",
                                                          "Greets someone",
                                                          "{}",
                                                          true,
                                                          false,
                                                          new ToolAnnotations("Greet", true, false, true, false, null));
    read.setSpaceScope(new SpaceScopeDeclaration("name", "use_scope", null, null, false, null, null, false, null, null));
    when(mcpServerToolService.getToolDefinitionByMethodName(TOOL_METHOD)).thenReturn(read);
    MockHttpServletRequest request = bindApprovedProposal();
    addIdentityHeaders(request, USERNAME, "USER", USERNAME, null, USERNAME, "[\"eva\"]", "PROPOSAL", "eva");
    request.addHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM, "12");
    when(mcpToolGrantService.takeApprovedCall(any(), eq(false))).thenReturn(true);

    String output = toolCallback.call("{}");

    assertTrue(output.contains("Hello 12"), output);
    verify(mcpToolGrantService).takeApprovedCall(new McpToolApprovedCallRequest(USERNAME,
                                                                               TOOL_METHOD,
                                                                               "{}",
                                                                               "eva",
                                                                               CONVERSATION_ID,
                                                                               "proposal:42",
                                                                               42L),
                                                 false);
    verifyNoCard();
  }

  /**
   * A proposal's call nobody approved is asked on its card, which offers no
   * "Always allow" for an "always ask" tool, and a « no » stops it. Mutants:
   * the answer of the store ignored; a standing approval used instead.
   */
  @Test
  void call_proposalNotApproved_alwaysAskToolStillAsks() {// NOSONAR
    bindApprovedProposal();
    when(mcpServerToolService.isAlwaysAsk(TOOL_METHOD)).thenReturn(true);
    when(mcpServerToolService.hasApprovalScope(any())).thenReturn(true);
    lenient().when(mcpToolGrantService.isGrantStoreAvailable()).thenReturn(true);
    lenient().when(mcpToolGrantService.allowsStandingApproval(any(), any())).thenReturn(true);
    answerCard(false);

    assertThrows(UserToolDeniedException.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolGrantService).takeApprovedCall(any(), eq(false));
    verify(mcpToolGrantService, never()).findApplicableGrant(any(), any());
    verify(mcpToolApprovalService).requestApproval(any(), any(), any(), any(), any(), any(), any(), eq(false), eq(null));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * The call of a proposal sent again while it runs is refused, with no card
   * a page could answer. Mutant: the card asked.
   */
  @Test
  void call_approvedProposalSentTwice_isRefusedWithoutACard() {// NOSONAR
    bindApprovedProposal();
    when(mcpToolGrantService.takeApprovedCall(any(), eq(false))).thenThrow(new UserToolRefusedException("already started"));

    assertThrows(UserToolRefusedException.class, () -> toolCallback.call(TOOL_INPUT));

    verifyNoCard();
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * A chat call, which names no proposal, is never looked up as approved, even
   * when it announces the turn of one. Mutant: the turn alone enough.
   */
  @Test
  void call_chatCallAnnouncingAProposalsTurn_isNotLookedUp() {// NOSONAR
    bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID).addHeader(TOOL_CONTEXT_TURN_ID_PARAM, "proposal:42");
    lenient().when(mcpToolGrantService.takeApprovedCall(any(), anyBoolean())).thenReturn(true);
    answerCard(false);

    assertThrows(UserToolDeniedException.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolGrantService, never()).takeApprovedCall(any(), anyBoolean());
  }

  /**
   * An outside app sending every header of an approved proposal is never
   * looked up as approved: its call is refused as before. Mutant: the headers
   * read without the internal client's check.
   */
  @Test
  void call_approvedProposalHeadersOfAnOutsideApp_areNotLookedUp() {// NOSONAR
    MockHttpServletRequest request = bindRequest("forged-context-id", CONVERSATION_ID);
    addApprovalHeaders(request);
    request.addHeader(TOOL_CONTEXT_TURN_ID_PARAM, "proposal:42");
    lenient().when(mcpToolGrantService.takeApprovedCall(any(), anyBoolean())).thenReturn(true);

    assertThrows(IllegalStateException.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolGrantService, never()).takeApprovedCall(any(), anyBoolean());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * An agent account's call is never looked up as approved: it runs under its
   * own grants only. Mutant: the actor's check removed.
   */
  @Test
  void call_agentAccountsProposal_isNotLookedUp() {// NOSONAR
    bindAgentAccount();
    MockHttpServletRequest request = bindApprovedProposal();
    addAgentAccountHeaders(request);
    lenient().when(mcpToolGrantService.takeApprovedCall(any(), anyBoolean())).thenReturn(true);

    assertThrows(UserToolRefusedException.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolGrantService, never()).takeApprovedCall(any(), anyBoolean());
  }

  /**
   * The retry mark of the call reaches the decision, which refuses it. Mutant:
   * the mark not passed.
   */
  @Test
  void call_approvedProposalOfARetriedAnswer_passesTheRetry() {// NOSONAR
    bindApprovedProposal().addHeader(TOOL_CONTEXT_RETRY_MESSAGE_ID_PARAM, "12");
    answerCard(false);

    assertThrows(UserToolDeniedException.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolGrantService).takeApprovedCall(any(), eq(true));
  }

  /**
   * An approved call is still refused when its answer was stopped, or when its
   * tool was switched off or set to « Never » since. Mutant: the approved call
   * run before these checks.
   *
   * @param refusal what happened since the approval
   */
  @ParameterizedTest
  @ValueSource(strings = { "stopped", "switchedOff", "never" })
  void call_approvedProposal_isStillRefusedByTheLaterChecks(String refusal) {// NOSONAR
    bindApprovedProposal();
    when(mcpToolGrantService.takeApprovedCall(any(), eq(false))).thenAnswer(invocation -> {
      switch (refusal) {
      case "stopped" -> doThrow(new UserToolStoppedException("stopped")).when(mcpToolApprovalService).checkNotStopped(any(), any(), any());
      case "switchedOff" -> when(mcpServerToolService.isAllowedTool(eq(TOOL_METHOD), any())).thenReturn(false);
      default -> when(mcpServerToolService.readNeverToolNames(USERNAME)).thenReturn(Set.of(TOOL_METHOD));
      }
      return true;
    });

    assertThrows(Exception.class, () -> toolCallback.call(TOOL_INPUT));

    verify(mcpToolGrantService).takeApprovedCall(any(), eq(false));
    verifyNoCard();
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * Nor does an approved call replace what changed since. Mutant: an approved
   * call not compared.
   */
  @Test
  void call_approvedProposal_targetChanged_doesNotRun() {// NOSONAR
    bindApprovedProposal().addHeader(TOOL_CONTEXT_TARGET_STATE_PARAM, "s1");
    when(mcpToolGrantService.takeApprovedCall(any(), eq(false))).thenReturn(true);
    changedTarget();

    try (MockedStatic<RequestLifeCycle> lifeCycle = mockStatic(RequestLifeCycle.class)) {
      assertThrows(UserToolOutdatedException.class, () -> toolCallback.call(TOOL_INPUT));
    }
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * A card kept for later, or left unanswered, names no approver, whatever the
   * headers say.
   */
  @Test
  void call_cardKeptOrExpired_tracesNoApprover() {// NOSONAR
    addApprovalHeaders(bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID));
    when(mcpToolApprovalService.requestApproval(any(),
                                                any(),
                                                any(),
                                                any(),
                                                any(),
                                                any(),
                                                any(),
                                                anyBoolean(),
                                                any())).thenThrow(new UserToolKeptException(McpToolApprovalService.KEPT_RESULT))
                                                       .thenThrow(new UserToolTimeoutException("No answer in time"));

    assertThrows(UserToolKeptException.class, () -> toolCallback.call(TOOL_INPUT));
    // a call clears the current user when it ends
    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
    assertThrows(UserToolTimeoutException.class, () -> toolCallback.call(TOOL_INPUT));

    List<UserToolExecution> traces = traces();
    assertTrue(traces.stream().anyMatch(trace -> trace.getToolExecutionType() == UserToolRequestType.APPROVAL_KEPT));
    assertTrue(traces.stream().anyMatch(trace -> trace.getToolExecutionType() == UserToolRequestType.APPROVAL_TIMEOUT));
    assertTrue(traces.stream().allMatch(trace -> trace.getApprovedBy() == null));
  }

  /**
   * The person who approves the call on its card is the one traced, not the
   * one a header names.
   */
  @Test
  void call_approvedOnItsCard_winsOverTheHeader() {// NOSONAR
    addApprovalHeaders(bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID));
    answerCard(true);

    toolCallback.call(TOOL_INPUT);

    assertEquals(USERNAME, traces().getLast().getApprovedBy());
  }

  /**
   * The three headers of a caller that isn't the internal client are ignored.
   */
  @Test
  void call_approvalHeadersIgnoredOutsideTheInternalGate() {// NOSONAR
    addApprovalHeaders(bindRequest("forged-context-id", CONVERSATION_ID));
    when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(false);

    toolCallback.call(TOOL_INPUT);

    UserToolExecution last = traces().getLast();
    assertEquals(UserToolRequestType.TOOL_EXECUTION_FINISHED, last.getToolExecutionType());
    assertNull(last.getApprovedBy());
    assertNull(last.getProposalId());
    assertNull(last.getRunId());
  }

  /**
   * Binds the internal client's call of the approved proposal 42, on that
   * proposal's turn, approved by somebody else than the user of the call.
   *
   * @return the bound request, to add headers to
   */
  private static MockHttpServletRequest bindApprovedProposal() {
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, CONVERSATION_ID);
    addApprovalHeaders(request);
    request.addHeader(TOOL_CONTEXT_TURN_ID_PARAM, "proposal:42");
    return request;
  }

  /**
   * Checks that no card was shown.
   */
  private void verifyNoCard() {
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
  }

  /**
   * Answers the card of the next call.
   *
   * @param approved the answer
   */
  private void answerCard(boolean approved) {
    when(mcpToolApprovalService.requestApproval(any(),
                                                any(),
                                                any(),
                                                any(),
                                                any(),
                                                any(),
                                                any(),
                                                anyBoolean(),
                                                any())).thenReturn(approved);
  }

  /**
   * @return every step traced so far, in order
   */
  private List<UserToolExecution> traces() {
    ArgumentCaptor<UserToolExecution> traces = ArgumentCaptor.forClass(UserToolExecution.class);
    verify(mcpToolApprovalService, atLeastOnce()).traceToolExecution(traces.capture());
    return traces.getAllValues();
  }

  /**
   * Adds the headers of an approved proposal, approved by somebody else than
   * the user of the call.
   *
   * @param request the request
   */
  private static void addApprovalHeaders(MockHttpServletRequest request) {
    addApprovalHeaders(request, "42", "mary", "9");
  }

  private static void addApprovalHeaders(MockHttpServletRequest request, String proposalId, String approvedBy, String runId) {
    Map<String, String> headers = new HashMap<>();
    headers.put(TOOL_CONTEXT_PROPOSAL_ID_PARAM, proposalId);
    headers.put(TOOL_CONTEXT_APPROVED_BY_PARAM, approvedBy);
    headers.put(TOOL_CONTEXT_RUN_ID_PARAM, runId);
    headers.forEach((name, value) -> {
      if (value != null) {
        request.addHeader(name, value);
      }
    });
  }

  /**
   * Binds a request carrying the internal client's context headers.
   *
   * @param contextId      the context id header
   * @param conversationId the conversation id header
   * @return the bound request, to add headers to
   */
  private static MockHttpServletRequest bindRequest(String contextId, String conversationId) {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(TOOL_CONTEXT_ID_PARAM, contextId);
    request.addHeader(TOOL_CONTEXT_CONVERSATION_ID_PARAM, conversationId);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    return request;
  }

  public static class UploadToolPlugin implements McpToolPlugin {

    public String upload(String imageBase64) {
      return "received " + imageBase64.length();
    }

  }

  public static class FailingUploadToolPlugin implements McpToolPlugin {

    public String upload(String imageBase64) {
      throw new UnsupportedOperationException("upload failed");
    }

  }

  public static class ThrowingUploadToolPlugin implements McpToolPlugin {

    private final Exception failure;

    public ThrowingUploadToolPlugin(Exception failure) {
      this.failure = failure;
    }

    public String upload(String imageBase64) throws Exception {
      throw failure;
    }

  }

  public static class UndeclaringUploadToolPlugin implements McpToolPlugin {

    private final Exception failure;

    public UndeclaringUploadToolPlugin(Exception failure) {
      this.failure = failure;
    }

    @SneakyThrows
    public String upload(String imageBase64) {
      throw failure;
    }

  }

  public static class UnwritableResultToolPlugin implements McpToolPlugin {

    public Result upload(String imageBase64) {
      return new Result();
    }

    public static class Result {

      public String getName() {
        throw new UnsupportedOperationException("not readable");
      }

    }

  }

  public static class TypedUploadToolPlugin implements McpToolPlugin {

    public String upload(Image image) {
      return image.name();
    }

    public record Image(String name) {
    }

  }

  public static class SkillToolPlugin implements McpToolPlugin {

    public String saveSkill(String name) {
      return "Saved " + name;
    }

  }

  public static class MarkToolPlugin implements McpToolPlugin {

    public String echoMark(ToolContext toolContext) {
      return "mark=" + toolContext.getContext().get(TOOL_CONTEXT_PLATFORM_APPROVAL_KEY);
    }

  }

  public static class ValueToolPlugin implements McpToolPlugin {

    public String echoValue(Object value, ToolContext toolContext) {
      return "echo=" + value;
    }

  }

  public static class ProxyWrappedRefusalToolPlugin implements McpToolPlugin {

    /**
     * Throws a refusal as a Spring proxy delivers an undeclared checked one.
     *
     * @param imageBase64 ignored
     * @return never
     */
    public String upload(String imageBase64) {
      throw new java.lang.reflect.UndeclaredThrowableException(new IllegalAccessException(REFUSAL));
    }

  }

  public static class GreetingToolPlugin implements McpToolPlugin {

    public String greet(String name) {
      return "Hello " + name;
    }

  }

}
