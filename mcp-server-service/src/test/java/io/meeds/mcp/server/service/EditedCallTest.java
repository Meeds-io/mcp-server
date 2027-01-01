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
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ACTOR_KIND_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ACTOR_USER_NAME_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_AGENT_CHAIN_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_CONVERSATION_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ID;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ON_BEHALF_OF_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ORIGIN_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_SPACE_SCOPE_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_USER_NAME_PARAM;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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

import io.meeds.mcp.server.constant.UserToolRequestType;
import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.model.SpaceScopeDeclaration;
import io.meeds.mcp.server.model.SpaceScopeRefusedException;
import io.meeds.mcp.server.model.UserToolDeniedException;
import io.meeds.mcp.server.model.UserToolExecution;
import io.meeds.mcp.server.model.UserToolKeptException;
import io.meeds.mcp.server.model.UserToolStoppedException;
import io.meeds.mcp.server.plugin.McpToolCallPrecheck;
import io.meeds.mcp.server.plugin.McpToolPlugin;
import io.meeds.mcp.server.plugin.SpaceScopeResolver;

/**
 * Pins which text a tool receives when the user changed it on the card
 * (EXO-98632): the one approved, and no other.
 */
@ExtendWith(MockitoExtension.class)
class EditedCallTest {

  private static final String                 USERNAME    = "john";

  private static final String                 TOOL_METHOD = "sendThing";

  private static final String                 TOOL_NAME   = "send_thing";

  private static final String                 SCHEMA      =
                                                     "{\"type\":\"object\",\"properties\":{\"message\":{\"type\":\"string\"},\"space_id\":{\"type\":\"integer\"}}}";

  private static final String                 PROPOSED    = "{\"message\":\"proposed\"}";

  private static final String                 EDITED      = "{\"message\":\"edited\"}";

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

  private final SendToolPlugin                plugin      = new SendToolPlugin();

  private MockedStatic<RequestLifeCycle>      lifeCycle;

  private ToolCallback                        toolCallback;

  @BeforeEach
  void setUp() {
    when(mcpServerToolService.getToolDefinitionByMethodName(TOOL_METHOD)).thenReturn(new SimpleToolDefinition(TOOL_NAME,
                                                                                                             "Send",
                                                                                                             "Sends a thing",
                                                                                                             SCHEMA,
                                                                                                             true,
                                                                                                             false,
                                                                                                             null));
    lenient().when(mcpServerToolService.getTextArguments(TOOL_NAME)).thenReturn(Map.of("message", "plain"));
    lenient().when(mcpServerToolService.isAllowedTool(eq(TOOL_METHOD), any())).thenReturn(true);
    lenient().when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(true);
    lenient().when(userAcl.getUserIdentity(USERNAME)).thenReturn(new Identity(USERNAME));
    lenient().when(spaceScopeResolvers.orderedStream()).thenAnswer(invocation -> Stream.empty());
    lenient().when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.empty());
    toolCallback = new McpToolCallbackProviderService(applicationContext,
                                                      mcpServerToolService,
                                                      mcpToolApprovalService,
                                                      userAcl,
                                                      List.of(plugin),
                                                      mcpToolGrantService,
                                                      new McpToolSpaceScopeService(spaceScopeResolvers),
                                                      new McpToolPrecheckService(prechecks)).getToolCallbacks()[0];
    authenticate(MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);
    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
    MockHttpServletRequest request = new MockHttpServletRequest();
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
  }

  @Test
  void theApprovedTextIsTheOneTheToolReceives() {
    answerCard(EDITED, null);
    toolCallback.call(PROPOSED);
    assertEquals("edited", plugin.received);
    lifeCycle.verify(() -> RequestLifeCycle.restartTransaction());
    assertSteps(UserToolRequestType.TOOL_EXECUTION_START, UserToolRequestType.TOOL_EXECUTION_FINISHED);
  }

  @Test
  void aTextNobodyChangedRunsAsBefore() {
    when(mcpToolApprovalService.requestTextApproval(any(), any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any(), any(), any()))
      .thenReturn(PROPOSED);
    toolCallback.call(PROPOSED);
    assertEquals("proposed", plugin.received);
    lifeCycle.verify(() -> RequestLifeCycle.restartTransaction(), never());
    assertNull(lastStep().getProposedInput());
    assertEquals(PROPOSED, lastStep().getToolInput());
  }

  @Test
  void anEditedCardKeptForLaterTellsItsText() {
    answerCard(EDITED, new UserToolKeptException("kept"));
    assertThrows(UserToolKeptException.class, () -> toolCallback.call(PROPOSED));
    assertNull(plugin.received);
    assertSteps(UserToolRequestType.APPROVAL_KEPT);
  }

  @Test
  void anEditedCardDeniedRunsNothing() {
    answerCard(EDITED, new UserToolDeniedException("denied"));
    assertThrows(UserToolDeniedException.class, () -> toolCallback.call(PROPOSED));
    assertNull(plugin.received);
    assertSteps(UserToolRequestType.TOOL_EXECUTION_DENIED);
  }

  @Test
  void anEditedCallWhoseAnswerIsStoppedAfterTheYesRunsNothing() {
    answerCard(EDITED, null);
    doNothing().doThrow(new UserToolStoppedException("stopped"))
               .when(mcpToolApprovalService)
               .checkNotStopped(any(), any(), any());
    assertThrows(UserToolStoppedException.class, () -> toolCallback.call(PROPOSED));
    assertNull(plugin.received);
  }

  /**
   * The time a post is planned for passes while its user writes: the tool
   * refuses after the yes, nothing is sent, the assistant reads why, and the
   * step keeps both texts. Mutants: the reason hidden; the step told as done;
   * the step told with the assistant's text alone.
   */
  @Test
  void anEditedCallWhoseTimePassedWhileItsUserWroteSendsNothing() {
    answerCard(EDITED, null);
    plugin.refusal = "The scheduled publication time must be in the future";
    IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> toolCallback.call(PROPOSED));
    assertEquals(plugin.refusal, refused.getMessage());
    assertNull(plugin.received);
    assertSteps(UserToolRequestType.TOOL_EXECUTION_START, UserToolRequestType.TOOL_EXECUTION_ERROR);
    assertEquals("Error: " + plugin.refusal, lastStep().getToolOutput());
  }

  /**
   * A call limited to a space shows its card and sends the edited text; one in
   * another space is refused before any card. Mutants: the space not checked;
   * the assistant's text sent.
   */
  @Test
  void anEditedCallLimitedToASpaceStaysInIt() {
    SimpleToolDefinition definition = mcpServerToolService.getToolDefinitionByMethodName(TOOL_METHOD);
    definition.setSpaceScope(new SpaceScopeDeclaration("space_id", null, null, null, false, List.of("message"), null, false, null, null));
    MockHttpServletRequest request = (MockHttpServletRequest) ((ServletRequestAttributes) RequestContextHolder.getRequestAttributes()).getRequest();
    Map.of(TOOL_CONTEXT_USER_NAME_PARAM, USERNAME,
           TOOL_CONTEXT_ACTOR_KIND_PARAM, "USER",
           TOOL_CONTEXT_ACTOR_USER_NAME_PARAM, USERNAME,
           TOOL_CONTEXT_ON_BEHALF_OF_PARAM, USERNAME,
           TOOL_CONTEXT_AGENT_CHAIN_PARAM, "[]",
           TOOL_CONTEXT_ORIGIN_PARAM, "PROPOSAL",
           TOOL_CONTEXT_SPACE_SCOPE_PARAM, "12").forEach(request::addHeader);
    when(mcpToolApprovalService.requestTextApproval(any(), any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any(), any(), any()))
      .thenAnswer(invocation -> {
        String edited = "{\"space_id\":12,\"message\":\"edited\"}";
        Consumer<String> onEdited = invocation.getArgument(10);
        onEdited.accept(edited);
        return edited;
      });

    assertThrows(SpaceScopeRefusedException.class, () -> toolCallback.call("{\"space_id\":13,\"message\":\"proposed\"}"));
    verify(mcpToolApprovalService, never())
      .requestTextApproval(any(), any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any(), any(), any());
    assertNull(plugin.received);

    toolCallback.call("{\"space_id\":12,\"message\":\"proposed\"}");
    assertEquals("edited", plugin.received);
  }

  /**
   * The pages receive the trace of the request: one sent before the card is
   * registered makes them ask for a text the server doesn't know yet. Mutant:
   * the trace sent before the wait.
   */
  @Test
  void theRequestIsTracedByTheWaitOnly() {
    assertThrows(UserToolDeniedException.class, () -> toolCallback.call(PROPOSED));
    verify(mcpToolApprovalService, never()).traceToolExecution(argThat(step -> step.getToolExecutionType() == UserToolRequestType.APPROVAL_REQUEST));
  }

  @Test
  void aCardThatTellsNoTextIsRefused() {
    assertThrows(UserToolDeniedException.class, () -> toolCallback.call(PROPOSED));
    assertNull(plugin.received);
  }

  @Test
  void aToolThatDeclaresNoTextShowsThePlainCard() {
    when(mcpServerToolService.getTextArguments(TOOL_NAME)).thenReturn(Map.of());
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);
    toolCallback.call(PROPOSED);
    assertEquals("proposed", plugin.received);
    verify(mcpToolApprovalService, never())
      .requestTextApproval(any(), any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any(), any(), any());
  }

  /**
   * @param text the text the user gave the card
   * @param end how the card ends, null for a yes
   */
  private void answerCard(String text, RuntimeException end) {
    lenient().when(mcpToolApprovalService.requestTextApproval(any(), any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any(), any(), any()))
             .thenAnswer(invocation -> {
               assertEquals(PROPOSED, invocation.getArgument(4));
               assertEquals(PROPOSED, invocation.getArgument(5));
               ((Runnable) invocation.getArgument(11)).run();
               Consumer<String> onEdited = invocation.getArgument(10);
               onEdited.accept(text);
               if (end != null) {
                 throw end;
               }
               return text;
             });
  }

  /** The builder makes a new step each time: what was traced stays as it was. */
  private void assertSteps(UserToolRequestType... types) {
    ArgumentCaptor<UserToolExecution> traces = ArgumentCaptor.forClass(UserToolExecution.class);
    verify(mcpToolApprovalService, atLeastOnce()).traceToolExecution(traces.capture());
    List<UserToolExecution> steps = traces.getAllValues();
    assertEquals(UserToolRequestType.APPROVAL_REQUEST, steps.getFirst().getToolExecutionType());
    assertNull(steps.getFirst().getProposedInput());
    List<UserToolExecution> after = steps.subList(1, steps.size());
    assertEquals(List.of(types), after.stream().map(UserToolExecution::getToolExecutionType).toList());
    after.forEach(step -> {
      assertEquals(EDITED, step.getToolInput());
      assertEquals(PROPOSED, step.getProposedInput());
    });
  }

  private UserToolExecution lastStep() {
    ArgumentCaptor<UserToolExecution> traces = ArgumentCaptor.forClass(UserToolExecution.class);
    verify(mcpToolApprovalService, atLeastOnce()).traceToolExecution(traces.capture());
    return traces.getValue();
  }

  private static void authenticate(String clientId) {
    List<GrantedAuthority> authorities = List.of(new SimpleGrantedAuthority("SCOPE_mcp.tools.writeWithApproval"));
    DefaultOAuth2AuthenticatedPrincipal principal =
                                                  new DefaultOAuth2AuthenticatedPrincipal(clientId,
                                                                                          Map.of(OAuth2TokenIntrospectionClaimNames.SUB,
                                                                                                 clientId,
                                                                                                 OAuth2TokenIntrospectionClaimNames.CLIENT_ID,
                                                                                                 clientId),
                                                                                          authorities);
    OAuth2AccessToken accessToken = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER,
                                                          "token",
                                                          Instant.now(),
                                                          Instant.now().plusSeconds(60));
    SecurityContextHolder.getContext().setAuthentication(new BearerTokenAuthentication(principal, accessToken, authorities));
  }

  /** A tool that sends a text. */
  public static class SendToolPlugin implements McpToolPlugin {

    private String received;

    private String refusal;

    /**
     * @param message the text to send
     * @return what was sent
     */
    public String sendThing(String message) {
      if (refusal != null) {
        throw new IllegalArgumentException(refusal);
      }
      received = message;
      return "sent " + message;
    }

  }

}
