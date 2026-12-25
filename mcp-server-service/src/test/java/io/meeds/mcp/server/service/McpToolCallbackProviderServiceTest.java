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

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.context.ApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import org.exoplatform.container.ExoContainer;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;

import io.meeds.mcp.server.constant.UserToolRequestType;
import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.model.UserToolExecution;
import io.meeds.mcp.server.plugin.McpToolPlugin;

/**
 * Pins that {@code MethodToolCallbackWrapper} runs a Tool only when the
 * tool-level check allows it, asked before the approval flow and again after
 * it.
 */
@ExtendWith(MockitoExtension.class)
class McpToolCallbackProviderServiceTest {

  private static final String    USERNAME        = "john";

  private static final String    CONVERSATION_ID = "conv-1";

  private static final String    TOOL_METHOD     = "greet";

  private static final String    TOOL_INPUT      = "{\"name\":\"Bob\"}";

  @Mock
  private ApplicationContext     applicationContext;

  @Mock
  private McpServerToolService   mcpServerToolService;

  @Mock
  private McpToolApprovalService mcpToolApprovalService;

  @Mock
  private UserACL                userAcl;

  private ToolCallback           toolCallback;

  @BeforeEach
  void setUp() {
    when(mcpServerToolService.getToolDefinitionByMethodName(TOOL_METHOD)).thenReturn(new SimpleToolDefinition(TOOL_METHOD,
                                                                                                             "Greet",
                                                                                                             "Greets someone",
                                                                                                             "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}}}",
                                                                                                             true,
                                                                                                             false,
                                                                                                             null));
    toolCallback = new McpToolCallbackProviderService(applicationContext,
                                                      mcpServerToolService,
                                                      mcpToolApprovalService,
                                                      userAcl,
                                                      List.of(new GreetingToolPlugin())).getToolCallbacks()[0];
    // the woven transaction aspect runs on this container instead of booting one
    ExoContainerContext.setCurrentContainer(mock(ExoContainer.class));
    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
    lenient().when(userAcl.getUserIdentity(USERNAME)).thenReturn(new Identity(USERNAME));
    lenient().when(mcpServerToolService.isAllowedTool(eq(TOOL_METHOD), any())).thenReturn(true);
    lenient().when(mcpServerToolService.isRequireApproval(eq(TOOL_METHOD), any())).thenReturn(true);
  }

  @AfterEach
  void tearDown() {
    RequestContextHolder.resetRequestAttributes();
    ConversationState.setCurrent(null);
    ExoContainerContext.setCurrentContainer(null);
  }

  /**
   * An approval granted after the tool was switched off doesn't run the call,
   * and a call refused because the tool is switched off says so.
   */
  @Test
  void call_approvalGrantedAfterSwitchOff_isRefusedAndNotRun() {// NOSONAR
    bindRequest(CONVERSATION_ID);
    when(mcpServerToolService.isAllowedTool(eq(TOOL_METHOD), any())).thenReturn(true, false);
    when(mcpServerToolService.isToolDisabled(TOOL_METHOD)).thenReturn(true);
    when(mcpToolApprovalService.requestApproval(anyString(),
                                                eq(CONVERSATION_ID),
                                                eq(TOOL_METHOD),
                                                anyString(),
                                                eq(USERNAME))).thenReturn(true);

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

    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  private static UserToolExecution argThatIs(UserToolRequestType type) {
    return org.mockito.ArgumentMatchers.argThat(execution -> execution != null && execution.getToolExecutionType() == type);
  }

  /**
   * Binds a request carrying the conversation id header.
   *
   * @param conversationId the conversation id header
   */
  private static void bindRequest(String conversationId) {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader("conversationId", conversationId);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
  }

  public static class GreetingToolPlugin implements McpToolPlugin {

    public String greet(String name) {
      return "Hello " + name;
    }

  }

}
