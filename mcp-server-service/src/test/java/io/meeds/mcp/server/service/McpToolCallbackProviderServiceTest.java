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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.model.ToolContext;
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

  /**
   * A call that gives one argument twice, once under each of its spellings,
   * is refused before anything reads it: no card, and the tool doesn't run; a
   * null under either spelling changes nothing. Mutants: the check left out,
   * which ran the tool with one of the values; the check made after the card.
   */
  @Test
  void call_sameArgumentTwice_isRefusedBeforeAnything() {// NOSONAR
    ToolCallback upload = uploadCallback("{\"type\":\"object\",\"properties\":{\"image_base64\":{\"type\":\"string\"}}}");
    lenient().when(mcpServerToolService.isRequireApproval(eq("upload"), any())).thenReturn(true);
    bindRequest(CONVERSATION_ID);

    for (String input : List.of("{\"image_base64\":\"QQ\",\"imageBase64\":\"QUJD\"}",
                                "{\"imageBase64\":\"QUJD\",\"image_base64\":\"QQ\"}",
                                "{\"image_base64\":\"QQ\",\"imageBase64\":null}",
                                "{\"image_base64\":null,\"imageBase64\":\"QUJD\"}")) {
      ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
      IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> upload.call(input), input);
      assertTrue(e.getMessage().contains("given twice") && e.getMessage().contains("[image_base64]"), e.getMessage());
    }

    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any());
    verify(mcpToolApprovalService, never()).traceToolExecution(argThatIs(UserToolRequestType.TOOL_EXECUTION_START));
  }

  /**
   * A call that names an argument its tool doesn't have is refused before
   * anything reads it, as the tool would never receive it. Mutant: the
   * check of the tool's arguments left out.
   */
  @Test
  void call_unknownArgument_isRefusedBeforeAnything() {// NOSONAR
    bindRequest(CONVERSATION_ID);

    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                                              () -> toolCallback.call("{\"name\":\"Bob\",\"title\":\"Sir\"}"));

    assertTrue(e.getMessage().contains("has no argument 'title'"), e.getMessage());
    verify(mcpToolApprovalService, never()).requestApproval(any(), any(), any(), any(), any());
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
    bindRequest(CONVERSATION_ID);
    when(mcpToolApprovalService.requestApproval(any(), any(), any(), any(), any())).thenReturn(true);

    assertEquals("\"received 4\"", upload.call("{\"imageBase64\":\"QUJD\"}"));

    ArgumentCaptor<String> cardInput = ArgumentCaptor.forClass(String.class);
    verify(mcpToolApprovalService).requestApproval(any(), any(), any(), cardInput.capture(), any());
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
      // the null fails afterwards, before the tool runs: only the traced name is pinned here
    }
    verify(mcpToolApprovalService).traceToolExecution(org.mockito.ArgumentMatchers.argThat(execution -> execution != null
        && execution.getToolExecutionType() == UserToolRequestType.TOOL_EXECUTION_START
        && "{\"imageBase64\":null}".equals(execution.getToolInput())));
  }

  /**
   * The fallback reads the method's arguments as the tool binds them: any
   * type but the tool context, an {@code Object} included. Mutants: the tool
   * context filtered the other way round, refusing {@code value}; no filter,
   * accepting {@code tool_context}. Spring AI 1.1 gives an {@code Object}
   * parameter the tool context, so only that the tool runs is asserted.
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
                                                           List.of(new ValueToolPlugin())).getToolCallbacks()[0];
    ToolContext toolContext = new ToolContext(Map.of("progressToken", "p-1"));

    String output = echo.call("{\"value\":\"A\"}", toolContext);
    assertTrue(output.startsWith("\"echo="), output);
    ConversationState.setCurrent(new ConversationState(new Identity(USERNAME)));
    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                                              () -> echo.call("{\"value\":\"A\",\"tool_context\":\"B\"}", toolContext));
    assertTrue(e.getMessage().contains("has no argument 'tool_context'") && e.getMessage().contains("[value]"), e.getMessage());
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
                                              List.of(plugin)).getToolCallbacks()[0];
  }

  private ToolCallback uploadCallback(McpToolPlugin plugin) {
    return uploadCallback(plugin, "{\"type\":\"object\",\"properties\":{\"image_base64\":{\"type\":\"string\"}}}");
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
   * Binds a request carrying the conversation id header.
   *
   * @param conversationId the conversation id header
   */
  private static void bindRequest(String conversationId) {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader("conversationId", conversationId);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
  }

  public static class UploadToolPlugin implements McpToolPlugin {

    public String upload(String imageBase64) {
      return "received " + imageBase64.length();
    }

  }

  public static class ValueToolPlugin implements McpToolPlugin {

    public String echoValue(Object value, ToolContext toolContext) {
      return "echo=" + value;
    }

  }

  public static class GreetingToolPlugin implements McpToolPlugin {

    public String greet(String name) {
      return "Hello " + name;
    }

  }

}
