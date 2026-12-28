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
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ID;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_PROPOSAL_ID_PARAM;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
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
import io.meeds.mcp.server.model.McpToolPrecheckRefusedException;
import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.model.UserToolDeniedException;
import io.meeds.mcp.server.model.UserToolRefusedException;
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
    toolCallback = new McpToolCallbackProviderService(applicationContext,
                                                      mcpServerToolService,
                                                      mcpToolApprovalService,
                                                      userAcl,
                                                      List.of(new ItemsToolPlugin()),
                                                      mcpToolGrantService,
                                                      new McpToolSpaceScopeService(spaceScopeResolvers),
                                                      new McpToolPrecheckService(prechecks)).getToolCallbacks()[0];
    authenticate(MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);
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
    request.addHeader(TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM, "all");
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);
    String output = toolCallback.call(TOOL_INPUT);
    assertTrue(output.contains("nothing"), output);
    verifyNoItemsCard();
    lifeCycle.verifyNoInteractions();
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

  private void coverByGrant() {
    when(mcpToolGrantService.findApplicableGrant(any(), any())).thenReturn(grant());
  }

  private static McpToolGrant grant() {
    return McpToolGrant.builder().id(7L).ownerType(McpToolGrantOwnerType.USER).build();
  }

  private void verifyNotRun() {
    lifeCycle.verifyNoInteractions();
  }

  private void verifyNoItemsCard() {
    verify(mcpToolApprovalService, never())
      .requestItemsApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any(), anyInt());
  }

  private void verifyNoWholeCard() {
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any());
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

}
