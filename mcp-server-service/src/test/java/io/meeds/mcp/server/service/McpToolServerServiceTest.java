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
import static io.meeds.mcp.server.util.McpToolUtils.MCP_SERVER_FEATURE;
import static io.meeds.mcp.server.service.McpServerToolService.READ_SCOPE_AUTHORITY;
import static io.meeds.mcp.server.service.McpServerToolService.WRITE_APPROVE_SCOPE_AUTHORITY;
import static io.meeds.mcp.server.service.McpServerToolService.WRITE_SCOPE_AUTHORITY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import java.time.Instant;

import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2TokenIntrospectionClaimNames;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.api.settings.ExoFeatureService;
import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.api.settings.data.Scope;
import org.exoplatform.container.PortalContainer;
import org.exoplatform.services.listener.ListenerService;

import io.meeds.mcp.server.listener.ToolListener;
import io.meeds.mcp.server.model.SpaceScopeDeclaration;
import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.model.ToolDefinitionMethods;
import io.meeds.mcp.server.util.McpToolUtils;
import io.meeds.social.util.JsonUtils;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;

import lombok.SneakyThrows;

@ExtendWith(MockitoExtension.class)
@SuppressWarnings({ "unchecked", "rawtypes" })
class McpToolServerServiceTest {

  private static final String           TOOL_NAME            = "myTool";

  private static final String           USERNAME             = "john";

  private static final String           NEW_TITLE            = "NewTitle";

  private static final String           NEW_DESCRIPTION      = "NewDesc";

  private static final String           FORCE_REIMPORT_PARAM = "forceReimport";

  private static final String           TYPE_OBJECT          = "{\"type\":\"object\"}";

  private static final String           BETA_TOOL            = "beta_tool";

  private static final String           ALPHA_TOOL           = "alpha_tool";

  private static final String           UPGRADES_FILE        = "ai-tool-definition-upgrades.json";

  private static final String           OLD_DESCRIPTION      = "OldDesc";

  private static final String           NEW_SCHEMA           = "{\"type\":\"object\",\"properties\":{\"q\":{\"type\":\"string\"}}}";

  /**
   * The digest of {@code {"description":"OldDesc","input_schema":{"type":"object"}}},
   * computed with {@code jq -jcS '{description, input_schema}' | shasum -a 256}.
   */
  private static final String           OLD_DIGEST           = "303dfa54d6812f883bcf81f9f290605acf25df946cd254764ce647052e545b73";

  @Mock
  private PortalContainer               container;

  @Mock
  private SettingService                settingService;

  @Mock
  private ListenerService               listenerService;

  @Mock
  private Authentication                authentication;

  @Mock
  private ExoFeatureService             featureService;

  @Mock
  private McpServerAudienceService      audienceService;

  @Spy
  @InjectMocks
  private McpServerToolService          mcpServerToolService;

  @BeforeEach
  void init() {
    lenient().when(featureService.isActiveFeature(any())).thenReturn(true);
    lenient().when(authentication.getName()).thenReturn(USERNAME);
  }

  /**
   * Only a tool known to read, and asking nothing, is no write: one that says
   * nothing, or that nobody knows, is answered as a write.
   */
  @Test
  void isWriteTool_anyToolNotKnownToRead() {
    assertTrue(isWriteTool(null));
    assertTrue(isWriteTool(toolWithReadOnlyHint(false, null)));
    assertTrue(isWriteTool(toolWithReadOnlyHint(false, false)));
    assertTrue(isWriteTool(toolWithReadOnlyHint(true, true)));
    assertFalse(isWriteTool(toolWithReadOnlyHint(false, true)));
    SimpleToolDefinition withoutAnnotations = new SimpleToolDefinition();
    withoutAnnotations.setName(ALPHA_TOOL);
    assertTrue(isWriteTool(withoutAnnotations));
  }

  private boolean isWriteTool(SimpleToolDefinition definition) {
    doReturn(definition).when(mcpServerToolService).getToolDefinitionByMethodName("alphaTool");
    return mcpServerToolService.isWriteTool("alphaTool");
  }

  private static SimpleToolDefinition toolWithReadOnlyHint(boolean requireApproval, Boolean readOnlyHint) {
    SimpleToolDefinition definition = new SimpleToolDefinition();
    definition.setName(ALPHA_TOOL);
    definition.setRequireApproval(requireApproval);
    definition.setAnnotations(new ToolAnnotations(null, readOnlyHint, null, null, null, null));
    return definition;
  }

  @Test
  void getToolDefinitions_whenEmpty_importsFromClasspathResources_andPersists(// NOSONAR
                                                                              @TempDir
                                                                              Path tmp) {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, true);

    SimpleToolDefinition t1 = tool(ALPHA_TOOL, "Alpha", TYPE_OBJECT, false, false);
    SimpleToolDefinition t2 = tool(BETA_TOOL, "Beta", TYPE_OBJECT, true, false);

    URL url = writeToolDefinitionsJson(tmp, List.of(t1, t2));
    mockContainerResources(url);

    Map<String, SimpleToolDefinition> defs = mcpServerToolService.getToolDefinitions();

    assertNotNull(defs); // NOSONAR
    assertEquals(2, defs.size());
    assertEquals("Alpha", defs.get(ALPHA_TOOL).getDescription());
    assertTrue(defs.get(BETA_TOOL).isRequireApproval());

    verify(settingService).set(any(), any(), any(), any());

    assertFalse((boolean) ReflectionTestUtils.getField(mcpServerToolService, FORCE_REIMPORT_PARAM));
  }

  @Test
  void aStoreHoldingNoDefinitionsGetsTheShippedOnesAndKeepsTheSwitchedOffFlags(@TempDir
  Path tmp) {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);
    mockContainerResources(writeToolDefinitionsJson(tmp, List.of(tool(ALPHA_TOOL, "Alpha", TYPE_OBJECT, false, false))));

    assertEquals(List.of(ALPHA_TOOL), List.copyOf(mcpServerToolService.getToolDefinitions().keySet()));

    verify(settingService).remove(any(Context.class), argThat((Scope scope) -> isDefinitionsScope(scope)));
    verifySwitchedOffFlagsKept();
    verify(settingService).set(any(), argThat((Scope scope) -> isDefinitionsScope(scope)), any(), any());
  }

  @Test
  void aFailedReadOfTheStoredDefinitionsThrowsTouchesNothingAndIsReadAgain(@TempDir
  Path tmp) {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);
    SimpleToolDefinition saved = tool(ALPHA_TOOL, "SavedDesc", TYPE_OBJECT, true, false);
    when(settingService.getSettingsByContextAndScope(eq("GLOBAL"),
                                                     eq("AI_AGENT"),
                                                     eq("APPLICATION"),
                                                     startsWith("AI_AGENT_TOOL_DEFINITIONS_")))
                                                                                                .thenThrow(new IllegalStateException("db down"))
                                                                                                .thenReturn(Map.of(definitionsKey(),
                                                                                                                   SettingValue.create(McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(saved))))));
    mockContainerResources(writeToolDefinitionsJson(tmp, List.of(tool(ALPHA_TOOL, "Alpha", TYPE_OBJECT, false, false))));

    assertThrows(IllegalStateException.class, () -> mcpServerToolService.getToolDefinitions());
    verify(settingService, never()).remove(any(Context.class), any(Scope.class));
    verify(settingService, never()).set(any(), any(), any(), any());

    assertEquals("SavedDesc", mcpServerToolService.getToolDefinitions().get(ALPHA_TOOL).getDescription());
    verify(settingService, never()).remove(any(Context.class), any(Scope.class));
  }

  @Test
  void aForcedReimportRemovesTheSwitchedOffFlags(@TempDir
  Path tmp) {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, true);
    mockContainerResources(writeToolDefinitionsJson(tmp, List.of(tool(ALPHA_TOOL, "Alpha", TYPE_OBJECT, false, false))));

    mcpServerToolService.getToolDefinitions();

    verify(settingService).remove(any(Context.class), argThat((Scope scope) -> isDisabledScope(scope)));
  }

  @Test
  void aStoredBlankValueGetsTheShippedDefinitionsAndKeepsTheSwitchedOffFlags(@TempDir
  Path tmp) {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);
    storeDefinitions("");
    mockContainerResources(writeToolDefinitionsJson(tmp, List.of(tool(ALPHA_TOOL, "Alpha", TYPE_OBJECT, false, false))));

    assertEquals("Alpha", mcpServerToolService.getToolDefinitions().get(ALPHA_TOOL).getDescription());

    verify(settingService).remove(any(Context.class), argThat((Scope scope) -> isDefinitionsScope(scope)));
    verifySwitchedOffFlagsKept();
  }

  @Test
  void noAnswerFromTheStoreForTheStoredDefinitionsThrowsAndTouchesNothing() {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);
    when(settingService.getSettingsByContextAndScope(eq("GLOBAL"),
                                                     eq("AI_AGENT"),
                                                     eq("APPLICATION"),
                                                     startsWith("AI_AGENT_TOOL_DEFINITIONS_"))).thenReturn(null);

    assertThrows(IllegalStateException.class, () -> mcpServerToolService.getToolDefinitions());
    verify(settingService, never()).remove(any(Context.class), any(Scope.class));
    verify(settingService, never()).set(any(), any(), any(), any());
  }

  // every way the setting service removes settings: the whole scope, one key
  // of it, or the whole context
  private void verifySwitchedOffFlagsKept() {
    verify(settingService, never()).remove(any(Context.class), argThat((Scope scope) -> isDisabledScope(scope)));
    verify(settingService, never()).remove(any(Context.class), argThat((Scope scope) -> isDisabledScope(scope)), any());
    verify(settingService, never()).remove(any(Context.class));
  }

  private static boolean isDisabledScope(Scope scope) {
    return scope != null && scope.getId() != null && scope.getId().startsWith("AI_AGENT_TOOL_DISABLED_");
  }

  private static boolean isDefinitionsScope(Scope scope) {
    return scope != null && scope.getId() != null && scope.getId().startsWith("AI_AGENT_TOOL_DEFINITIONS_");
  }

  private static String definitionsKey() {
    return (String) ReflectionTestUtils.getField(McpServerToolService.class, "TOOLS_KEY");
  }

  private void storeDefinitions(String definitionsBase64) {
    when(settingService.getSettingsByContextAndScope(eq("GLOBAL"),
                                                     eq("AI_AGENT"),
                                                     eq("APPLICATION"),
                                                     startsWith("AI_AGENT_TOOL_DEFINITIONS_")))
                                                                                                .thenReturn(Map.of(definitionsKey(),
                                                                                                                   SettingValue.create(definitionsBase64)));
  }

  @Test
  void getToolDefinitions_mergesSavedDefinitions_whenNotForceReimport(// NOSONAR
                                                                      @TempDir
                                                                      Path tmp) {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);

    SimpleToolDefinition parsed = tool(ALPHA_TOOL, "ParsedDesc", TYPE_OBJECT, false, false);
    SimpleToolDefinition other = tool("gamma_tool", "Gamma", TYPE_OBJECT, false, false);

    SimpleToolDefinition savedOverride = tool(ALPHA_TOOL, "SavedDesc", "{\"type\":\"object\",\"saved\":true}", true, true);
    String savedBase64 = McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(savedOverride)));

    storeDefinitions(savedBase64);

    URL url = writeToolDefinitionsJson(tmp, List.of(parsed, other));
    mockContainerResources(url);

    Map<String, SimpleToolDefinition> defs = mcpServerToolService.getToolDefinitions();

    assertEquals(2, defs.size());

    SimpleToolDefinition alpha = defs.get(ALPHA_TOOL);
    assertNotNull(alpha);
    assertEquals("SavedDesc", alpha.getDescription());
    assertTrue(alpha.isRequireApproval());
    assertTrue(alpha.isDisabled());
    assertTrue(alpha.getInputSchema().contains("\"saved\":true"));

    assertEquals("Gamma", defs.get("gamma_tool").getDescription());

    verify(settingService).set(any(), any(), any(), any());
  }

  /**
   * The icon belongs to the add-on: a persisted definition takes the shipped
   * file's icon (added, changed or removed) while every administrator value
   * is kept, so a booted instance needs no TOOLS_KEY bump.
   *
   * @param tmp a temporary folder
   */
  @Test
  void getToolDefinitions_takesTheIconFromTheShippedFile_keepsSavedValues(// NOSONAR
                                                                         @TempDir
                                                                         Path tmp) {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);

    SimpleToolDefinition shippedAlpha = tool(ALPHA_TOOL, "ParsedDesc", TYPE_OBJECT, false, false);
    shippedAlpha.setIcon("fa-clipboard");
    SimpleToolDefinition shippedBeta = tool(BETA_TOOL, "ParsedBeta", TYPE_OBJECT, false, false);

    SimpleToolDefinition savedAlpha = tool(ALPHA_TOOL, "SavedDesc", TYPE_OBJECT, true, true);
    savedAlpha.setTitle("Saved title");
    SimpleToolDefinition savedBeta = tool(BETA_TOOL, "SavedBeta", TYPE_OBJECT, true, false);
    savedBeta.setIcon("fa-stale");
    String savedBase64 = McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(savedAlpha, savedBeta)));
    storeDefinitions(savedBase64);

    mockContainerResources(writeToolDefinitionsJson(tmp, List.of(shippedAlpha, shippedBeta)));

    Map<String, SimpleToolDefinition> defs = mcpServerToolService.getToolDefinitions();

    SimpleToolDefinition alpha = defs.get(ALPHA_TOOL);
    assertEquals("fa-clipboard", alpha.getIcon());
    assertEquals("SavedDesc", alpha.getDescription());
    assertEquals("Saved title", alpha.getTitle());
    assertTrue(alpha.isRequireApproval());
    assertTrue(alpha.isDisabled());

    SimpleToolDefinition beta = defs.get(BETA_TOOL);
    assertNull(beta.getIcon());
    assertEquals("SavedBeta", beta.getDescription());
    assertTrue(beta.isRequireApproval());
  }

  /**
   * A tool its file declares with a key this server does not know is left out
   * of the registry, and its saved definition is persisted back unchanged, at
   * the registry build and at an administrator's edit of another tool, so the
   * administrator's values return with the tool once the key is known.
   *
   * @param tmp a temporary folder
   */
  @Test
  void getToolDefinitions_toolLeftOutForAnUnknownKey_keepsItsSavedDefinition(// NOSONAR
                                                                            @TempDir
                                                                            Path tmp) throws Exception {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);

    SimpleToolDefinition savedAlpha = tool(ALPHA_TOOL, "SavedAlpha", TYPE_OBJECT, false, false);
    SimpleToolDefinition savedBeta = tool(BETA_TOOL, "SavedBeta", TYPE_OBJECT, true, true);
    SimpleToolDefinition savedRemoved = tool("removed_tool", "SavedRemoved", TYPE_OBJECT, true, false);
    String savedBase64 = McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(savedAlpha,
                                                                                            savedBeta,
                                                                                            savedRemoved)));
    storeDefinitions(savedBase64);

    Path file = tmp.resolve("ai-tool-definitions.json");
    Files.writeString(file, """
        { "tools": [ { "name": "alpha_tool", "description": "ShippedAlpha", "input_schema": {} },
                     { "name": "beta_tool", "description": "ShippedBeta", "future_tool_field": true, "input_schema": {} } ] }
        """, StandardCharsets.UTF_8);
    mockContainerResources(file.toUri().toURL());

    Map<String, SimpleToolDefinition> defs = mcpServerToolService.getToolDefinitions();
    assertEquals(List.of(ALPHA_TOOL), List.copyOf(defs.keySet()));

    mcpServerToolService.updateToolDefinition(ALPHA_TOOL, NEW_TITLE, NEW_DESCRIPTION, TYPE_OBJECT, false, false);

    ArgumentCaptor<SettingValue<?>> settingValueCaptor = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService, times(3)).set(any(), any(), any(), settingValueCaptor.capture());
    // the two whole-set saves, and the tool's disabled flag between them
    for (SettingValue<?> persisted : settingValueCaptor.getAllValues().stream().filter(v -> !"false".equals(v.getValue())).toList()) {
      List<SimpleToolDefinition> tools = McpToolUtils.fromJsonStringBase64(persisted.getValue().toString()).tools();
      assertEquals(List.of(ALPHA_TOOL, BETA_TOOL), tools.stream().map(SimpleToolDefinition::getName).toList());
      SimpleToolDefinition beta = tools.get(1);
      assertEquals("SavedBeta", beta.getDescription());
      assertTrue(beta.isRequireApproval());
      assertTrue(beta.isDisabled());
    }
  }

  /**
   * D-11: {@code approval_outside_chat} belongs to the add-on: a tool its
   * file declares with it stays in the registry and takes it from the shipped
   * file, whatever its saved copy holds, and stays approval-gated (its
   * {@code require_approval} forced on), even when its saved copy says
   * otherwise; a tool its file no longer declares it for loses it, even when
   * its saved copy holds it, and the approval it was forced to keep stays on
   * until an administrator switches it off. Mutant: the key not copied from
   * the shipped file, a saved key kept, or the approval not forced.
   *
   * @param tmp a temporary folder
   * @throws Exception when the file can't be written
   */
  @Test
  void getToolDefinitions_approvalOutsideChatTool_takesTheKeyAndStaysApprovalGated(// NOSONAR
                                                                                  @TempDir
                                                                                  Path tmp) throws Exception {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);
    SimpleToolDefinition savedAlpha = tool(ALPHA_TOOL, "SavedAlpha", TYPE_OBJECT, true, false);
    savedAlpha.setApprovalOutsideChat(true);
    storeDefinitions(McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(savedAlpha,
                                                                                        tool(BETA_TOOL, "SavedBeta", TYPE_OBJECT, false, false)))));
    mockContainerResources(approvalOutsideChatFile(tmp));

    Map<String, SimpleToolDefinition> defs = mcpServerToolService.getToolDefinitions();

    assertEquals(Set.of(ALPHA_TOOL, BETA_TOOL), defs.keySet());
    assertTrue(defs.get(BETA_TOOL).isApprovalOutsideChat());
    assertTrue(defs.get(BETA_TOOL).isRequireApproval());
    assertEquals("SavedBeta", defs.get(BETA_TOOL).getDescription());
    assertTrue(mcpServerToolService.isApprovalOutsideChatTool("betaTool"));
    assertFalse(defs.get(ALPHA_TOOL).isApprovalOutsideChat());
    assertTrue(defs.get(ALPHA_TOOL).isRequireApproval());
    assertFalse(mcpServerToolService.isApprovalOutsideChatTool("alphaTool"));
  }

  /**
   * D-11: an administrator can't switch the approval off for a tool that
   * waits for one outside the chat: the edit is refused before anything is
   * changed or saved, and an edit that keeps the approval goes through.
   * Mutant: the refusal left out, or made after the change.
   *
   * @param tmp a temporary folder
   * @throws Exception when the file can't be written
   */
  @Test
  void updateToolDefinition_approvalOffForAnApprovalOutsideChatTool_refused(// NOSONAR
                                                                            @TempDir
                                                                            Path tmp) throws Exception {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);
    storeDefinitions(McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(tool(ALPHA_TOOL, "SavedAlpha", TYPE_OBJECT, false, false),
                                                                                        tool(BETA_TOOL, "SavedBeta", TYPE_OBJECT, true, false)))));
    mockContainerResources(approvalOutsideChatFile(tmp));
    mcpServerToolService.getToolDefinitions();
    clearInvocations(settingService);

    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                                              () -> mcpServerToolService.updateToolDefinition(BETA_TOOL,
                                                                                              NEW_TITLE,
                                                                                              NEW_DESCRIPTION,
                                                                                              TYPE_OBJECT,
                                                                                              false,
                                                                                              false));

    assertTrue(e.getMessage().contains(BETA_TOOL), e.getMessage());
    SimpleToolDefinition beta = mcpServerToolService.getToolDefinition(BETA_TOOL);
    assertNotEquals(NEW_TITLE, beta.getTitle());
    assertEquals("SavedBeta", beta.getDescription());
    assertTrue(beta.isRequireApproval());
    verify(settingService, never()).set(any(), any(), any(), any());

    mcpServerToolService.updateToolDefinition(BETA_TOOL, NEW_TITLE, NEW_DESCRIPTION, TYPE_OBJECT, true, false);
    assertEquals(NEW_DESCRIPTION, mcpServerToolService.getToolDefinition(BETA_TOOL).getDescription());
  }

  /**
   * @param tmp a temporary folder
   * @return a shipped file declaring {@link #BETA_TOOL} with
   *         {@code approval_outside_chat} and {@link #ALPHA_TOOL} without it
   * @throws Exception when the file can't be written
   */
  private static URL approvalOutsideChatFile(Path tmp) throws Exception {
    Path file = tmp.resolve("ai-tool-definitions.json");
    Files.writeString(file, """
        { "tools": [ { "name": "alpha_tool", "description": "ShippedAlpha", "input_schema": {} },
                     { "name": "beta_tool", "description": "ShippedBeta", "approval_outside_chat": true, "input_schema": {} } ] }
        """, StandardCharsets.UTF_8);
    return file.toUri().toURL();
  }

  /**
   * The space scope belongs to the add-on: a persisted definition takes the
   * shipped file's space scope (added, changed or removed), so neither a stale
   * copy nor an administrator's edit can widen what a call limited to a space
   * may reach. Mutant: the space scope not copied from the shipped file.
   *
   * @param tmp a temporary folder
   */
  @Test
  void getToolDefinitions_takesTheSpaceScopeFromTheShippedFile(// NOSONAR
                                                              @TempDir
                                                              Path tmp) {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);
    SpaceScopeDeclaration shippedScope = new SpaceScopeDeclaration("space_id", "use_scope", null, null, false, List.of("limit"), null, false, null, null);
    SimpleToolDefinition shippedAlpha = tool(ALPHA_TOOL, "ParsedDesc", TYPE_OBJECT, false, false);
    shippedAlpha.setSpaceScope(shippedScope);
    SimpleToolDefinition shippedBeta = tool(BETA_TOOL, "ParsedBeta", TYPE_OBJECT, false, false);

    SimpleToolDefinition savedAlpha = tool(ALPHA_TOOL, "SavedDesc", TYPE_OBJECT, false, false);
    savedAlpha.setSpaceScope(new SpaceScopeDeclaration(null, null, null, null, true, List.of("space_id", "limit"), null, false, null, null));
    SimpleToolDefinition savedBeta = tool(BETA_TOOL, "SavedBeta", TYPE_OBJECT, false, false);
    savedBeta.setSpaceScope(new SpaceScopeDeclaration(null, null, null, null, true, null, null, false, null, null));
    String savedBase64 = McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(savedAlpha, savedBeta)));
    storeDefinitions(savedBase64);

    mockContainerResources(writeToolDefinitionsJson(tmp, List.of(shippedAlpha, shippedBeta)));

    Map<String, SimpleToolDefinition> defs = mcpServerToolService.getToolDefinitions();

    assertEquals(shippedScope, defs.get(ALPHA_TOOL).getSpaceScope());
    assertEquals("SavedDesc", defs.get(ALPHA_TOOL).getDescription());
    assertNull(defs.get(BETA_TOOL).getSpaceScope());
  }

  /**
   * The read/write bit of a call limited to a space comes from the shipped
   * file, as its space scope does: a tool persisted as read-only and shipped
   * as a write is a write, and the opposite a read; the administrator's title
   * stays. Mutant: the hint not copied from the shipped file.
   *
   * @param tmp a temporary folder
   */
  @Test
  void getToolDefinitions_takesTheReadOnlyHintFromTheShippedFile(// NOSONAR
                                                                @TempDir
                                                                Path tmp) {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);
    SimpleToolDefinition shippedAlpha = tool(ALPHA_TOOL, "ParsedDesc", TYPE_OBJECT, true, false);
    shippedAlpha.setAnnotations(new ToolAnnotations("Alpha", false, true, null, false, null));
    SimpleToolDefinition shippedBeta = tool(BETA_TOOL, "ParsedBeta", TYPE_OBJECT, false, false);
    shippedBeta.setAnnotations(new ToolAnnotations("Beta", true, null, null, null, null));

    SimpleToolDefinition savedAlpha = tool(ALPHA_TOOL, "SavedDesc", TYPE_OBJECT, true, false);
    savedAlpha.setAnnotations(new ToolAnnotations("Admin title", true, null, null, null, null));
    SimpleToolDefinition savedBeta = tool(BETA_TOOL, "SavedBeta", TYPE_OBJECT, false, false);
    savedBeta.setAnnotations(new ToolAnnotations("Beta", false, null, null, null, null));
    String savedBase64 = McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(savedAlpha, savedBeta)));
    storeDefinitions(savedBase64);

    mockContainerResources(writeToolDefinitionsJson(tmp, List.of(shippedAlpha, shippedBeta)));

    Map<String, SimpleToolDefinition> defs = mcpServerToolService.getToolDefinitions();

    assertFalse(McpToolSpaceScopeService.isReadTool(defs.get(ALPHA_TOOL)));
    assertEquals("Admin title", defs.get(ALPHA_TOOL).getAnnotations().title());
    assertEquals("SavedDesc", defs.get(ALPHA_TOOL).getDescription());
    assertTrue(McpToolSpaceScopeService.isReadTool(defs.get(BETA_TOOL)));
  }

  /**
   * A saved definition whose text its add-on lists as shipped before takes
   * the shipped description and input schema, and keeps every other saved
   * value: title, approval, disabled flag and annotations, but for the
   * read-only hint, which a persisted definition always takes from its shipped
   * file (EXO-91197: it tells a space-scoped read from a write). The persisted
   * copy carries the new text. Mutants: the replacement removed; the
   * membership check inverted.
   *
   * @param tmp a temporary folder
   */
  @Test
  void getToolDefinitions_replacesAnUneditedSavedText_keepsEveryOtherSavedValue(// NOSONAR
                                                                               @TempDir
                                                                               Path tmp) {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);
    SimpleToolDefinition shippedAlpha = tool(ALPHA_TOOL, NEW_DESCRIPTION, NEW_SCHEMA, false, false);
    shippedAlpha.setAnnotations(new ToolAnnotations(null, true, null, null, null, null));
    SimpleToolDefinition savedAlpha = tool(ALPHA_TOOL, OLD_DESCRIPTION, TYPE_OBJECT, true, true);
    savedAlpha.setTitle("Saved title");
    ToolAnnotations savedAnnotations = new ToolAnnotations("Saved title", false, true, null, null, null);
    ToolAnnotations savedAnnotationsWithShippedHint = new ToolAnnotations("Saved title", true, true, null, null, null);
    savedAlpha.setAnnotations(savedAnnotations);
    String savedBase64 = McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(savedAlpha)));
    storeDefinitions(savedBase64);
    mockContainerResources(writeShippedDefinitions(tmp, shippedAlpha),
                           writeUpgradesJson(tmp, """
                               { "tools": [ { "name": "alpha_tool", "replaced_definitions": [ "%s" ] } ] }
                               """.formatted(OLD_DIGEST.toUpperCase())));

    SimpleToolDefinition alpha = mcpServerToolService.getToolDefinitions().get(ALPHA_TOOL);

    assertEquals(NEW_DESCRIPTION, alpha.getDescription());
    assertEquals(McpToolUtils.definitionDigest(NEW_DESCRIPTION, NEW_SCHEMA),
                 McpToolUtils.definitionDigest(alpha.getDescription(), alpha.getInputSchema()));
    assertEquals("Saved title", alpha.getTitle());
    assertTrue(alpha.isRequireApproval());
    assertTrue(alpha.isDisabled());
    assertEquals(savedAnnotationsWithShippedHint, alpha.getAnnotations());

    ArgumentCaptor<SettingValue<?>> persisted = ArgumentCaptor.forClass(SettingValue.class);
    verify(settingService).set(any(), any(), any(), persisted.capture());
    SimpleToolDefinition persistedAlpha = McpToolUtils.fromJsonStringBase64(persisted.getValue().getValue().toString())
                                                      .tools()
                                                      .get(0);
    assertEquals(NEW_DESCRIPTION, persistedAlpha.getDescription());
    assertTrue(persistedAlpha.getInputSchema().contains("\"q\""));
    assertTrue(persistedAlpha.isRequireApproval());
  }

  /**
   * A saved text its add-on does not list is an administrator's edit: kept,
   * description and input schema alike, though the add-on ships a new one.
   * Mutant: the membership check inverted, or the shipped text applied
   * whatever the saved one.
   *
   * @param tmp a temporary folder
   */
  @Test
  void getToolDefinitions_keepsAnAdministratorsEdit(// NOSONAR
                                                   @TempDir
                                                   Path tmp) {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);
    SimpleToolDefinition shippedAlpha = tool(ALPHA_TOOL, NEW_DESCRIPTION, NEW_SCHEMA, false, false);
    SimpleToolDefinition savedAlpha = tool(ALPHA_TOOL, "Edited by the administrator", TYPE_OBJECT, false, false);
    String savedBase64 = McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(savedAlpha)));
    storeDefinitions(savedBase64);
    mockContainerResources(writeShippedDefinitions(tmp, shippedAlpha),
                           writeUpgradesJson(tmp, """
                               { "tools": [ { "name": "alpha_tool", "replaced_definitions": [ "%s" ] } ] }
                               """.formatted(OLD_DIGEST)));

    List<String> warnings = new ArrayList<>();
    SimpleToolDefinition alpha = withWarnings(warnings, () -> mcpServerToolService.getToolDefinitions().get(ALPHA_TOOL));

    assertEquals("Edited by the administrator", alpha.getDescription());
    assertEquals(TYPE_OBJECT, alpha.getInputSchema());
    assertEquals(1, warnings.stream().filter(w -> w.contains("'alpha_tool'")).count());
  }

  /**
   * A digest replaces the text of the tool it is listed for only: another
   * tool, of another add-on, holding the same text keeps it, and is not
   * reported as edited, since its add-on ships no upgrade for it. Mutants:
   * the digests looked up across every tool; the WARN given to every tool
   * whose saved text differs from the shipped one.
   *
   * @param tmp a temporary folder
   */
  @Test
  void getToolDefinitions_upgradesOnlyTheToolTheDigestIsListedFor(// NOSONAR
                                                                 @TempDir
                                                                 Path tmp) {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);
    SimpleToolDefinition shippedBeta = tool(BETA_TOOL, NEW_DESCRIPTION, NEW_SCHEMA, false, false);
    SimpleToolDefinition savedBeta = tool(BETA_TOOL, OLD_DESCRIPTION, TYPE_OBJECT, false, false);
    String savedBase64 = McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(savedBeta)));
    storeDefinitions(savedBase64);
    mockContainerResources(writeShippedDefinitions(tmp, shippedBeta),
                           writeUpgradesJson(tmp, """
                               { "tools": [ { "name": "alpha_tool", "replaced_definitions": [ "%s" ] } ] }
                               """.formatted(OLD_DIGEST)));

    List<String> warnings = new ArrayList<>();
    SimpleToolDefinition beta = withWarnings(warnings, () -> mcpServerToolService.getToolDefinitions().get(BETA_TOOL));

    assertEquals(OLD_DESCRIPTION, beta.getDescription());
    assertEquals(TYPE_OBJECT, beta.getInputSchema());
    assertTrue(warnings.isEmpty(), "A tool no upgrade file lists is not reported: " + warnings);
  }

  /**
   * A saved text equal to the shipped one, whatever its layout, is left as it
   * is, silently; a saved schema that is not JSON is kept as an
   * administrator's edit, with a WARN, and does not fail the registry build.
   * Mutant: the equality branch removed, which reports the equal text as an
   * edit.
   *
   * @param tmp a temporary folder
   */
  @Test
  void getToolDefinitions_keepsAnEqualOrUnreadableSavedText(// NOSONAR
                                                           @TempDir
                                                           Path tmp) {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);
    SimpleToolDefinition shippedAlpha = tool(ALPHA_TOOL, NEW_DESCRIPTION, NEW_SCHEMA, false, false);
    SimpleToolDefinition shippedBeta = tool(BETA_TOOL, NEW_DESCRIPTION, NEW_SCHEMA, false, false);
    String sameSchemaOtherLayout = "{ \"properties\": {\"q\": {\"type\": \"string\"}}, \"type\": \"object\" }";
    SimpleToolDefinition savedAlpha = tool(ALPHA_TOOL, NEW_DESCRIPTION, sameSchemaOtherLayout, false, false);
    SimpleToolDefinition savedBeta = tool(BETA_TOOL, OLD_DESCRIPTION, "{not json", false, false);
    String savedBase64 = McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(savedAlpha, savedBeta)));
    storeDefinitions(savedBase64);
    mockContainerResources(writeShippedDefinitions(tmp, shippedAlpha, shippedBeta),
                           writeUpgradesJson(tmp, """
                               { "tools": [ { "name": "alpha_tool", "replaced_definitions": [ "%1$s" ] },
                                            { "name": "beta_tool", "replaced_definitions": [ "%1$s" ] } ] }
                               """.formatted(OLD_DIGEST)));

    List<String> warnings = new ArrayList<>();
    Map<String, SimpleToolDefinition> defs = withWarnings(warnings, mcpServerToolService::getToolDefinitions);

    assertEquals(sameSchemaOtherLayout, defs.get(ALPHA_TOOL).getInputSchema());
    assertTrue(warnings.stream().noneMatch(w -> w.contains("'alpha_tool'")), "An equal text is left silently: " + warnings);
    assertEquals(1, warnings.stream().filter(w -> w.contains("'beta_tool'")).count());
    assertEquals(OLD_DESCRIPTION, defs.get(BETA_TOOL).getDescription());
    assertEquals("{not json", defs.get(BETA_TOOL).getInputSchema());
  }

  /**
   * An upgrade file that can't be parsed is ignored: the registry builds, and
   * the saved definitions are kept.
   *
   * @param tmp a temporary folder
   */
  @Test
  void getToolDefinitions_ignoresABrokenUpgradeFile(// NOSONAR
                                                   @TempDir
                                                   Path tmp) {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);
    SimpleToolDefinition shippedAlpha = tool(ALPHA_TOOL, NEW_DESCRIPTION, NEW_SCHEMA, false, false);
    SimpleToolDefinition savedAlpha = tool(ALPHA_TOOL, OLD_DESCRIPTION, TYPE_OBJECT, false, false);
    String savedBase64 = McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(savedAlpha)));
    storeDefinitions(savedBase64);
    mockContainerResources(writeShippedDefinitions(tmp, shippedAlpha), writeUpgradesJson(tmp, "{ \"tools\": ["));

    assertEquals(OLD_DESCRIPTION, mcpServerToolService.getToolDefinitions().get(ALPHA_TOOL).getDescription());
  }

  /**
   * A {@code null} entry of an upgrade file is skipped: the registry builds,
   * which the server's start depends on, and the file's other entries apply.
   * Mutant: the {@code null} entries kept, which fails the build with a
   * NullPointerException.
   *
   * @param tmp a temporary folder
   */
  @Test
  void getToolDefinitions_skipsANullUpgradeEntry(// NOSONAR
                                                @TempDir
                                                Path tmp) {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);
    SimpleToolDefinition shippedAlpha = tool(ALPHA_TOOL, NEW_DESCRIPTION, NEW_SCHEMA, false, false);
    SimpleToolDefinition savedAlpha = tool(ALPHA_TOOL, OLD_DESCRIPTION, TYPE_OBJECT, false, false);
    String savedBase64 = McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(savedAlpha)));
    storeDefinitions(savedBase64);
    mockContainerResources(writeShippedDefinitions(tmp, shippedAlpha),
                           writeUpgradesJson(tmp, """
                               { "tools": [ null, { "name": "alpha_tool", "replaced_definitions": [ "%s" ] } ] }
                               """.formatted(OLD_DIGEST)));

    assertEquals(NEW_DESCRIPTION, mcpServerToolService.getToolDefinitions().get(ALPHA_TOOL).getDescription());
  }

  /**
   * A {@code null} entry of an add-on's tool definitions file is skipped, and
   * so is an entry with no name or no {@code input_schema}: the registry
   * builds, which the server's start depends on, and the file's other tools
   * load. A nameless definition an earlier build saved matches no shipped
   * tool. Mutants: the {@code null} entries kept; the entries without an
   * input schema kept; the saved definition's name dereferenced in the
   * match. Each fails the build with a NullPointerException.
   *
   * @param tmp a temporary folder
   */
  @Test
  void getToolDefinitions_skipsANullOrIncompleteToolEntry(// NOSONAR
                                             @TempDir
                                             Path tmp) throws Exception {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);
    Path file = tmp.resolve("ai-tool-definitions.json");
    Files.writeString(file, """
        { "tools": [ null,
                     { "name": "alpha_tool", "description": "ShippedAlpha", "input_schema": {} },
                     { "name": "beta_tool", "description": "No schema" },
                     { "name": "gamma_tool", "description": "Null schema", "input_schema": null },
                     { "description": "No name", "input_schema": {} } ] }
        """, StandardCharsets.UTF_8);
    mockContainerResources(file.toUri().toURL());
    SimpleToolDefinition savedNameless = tool(null, "Saved by an earlier build", TYPE_OBJECT, false, false);
    SimpleToolDefinition savedAlpha = tool(ALPHA_TOOL, "SavedAlpha", TYPE_OBJECT, true, false);
    String savedBase64 = McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(savedNameless, savedAlpha)));
    storeDefinitions(savedBase64);

    Map<String, SimpleToolDefinition> defs = mcpServerToolService.getToolDefinitions();

    assertEquals(List.of(ALPHA_TOOL), List.copyOf(defs.keySet()));
    assertEquals("SavedAlpha", defs.get(ALPHA_TOOL).getDescription());
  }

  @Test
  void isRequireApproval_usesSnakeCaseMethodNameLookup() {// NOSONAR
    SimpleToolDefinition tool = tool("my_tool", "desc", "{}", true, false);
    ReflectionTestUtils.setField(mcpServerToolService, "toolDefinitions", Map.of("my_tool", tool));

    assertFalse(mcpServerToolService.isRequireApproval(TOOL_NAME, authentication));
    when(authentication.getAuthorities()).thenAnswer(invocation -> Collections.singleton(new SimpleGrantedAuthority(WRITE_APPROVE_SCOPE_AUTHORITY)));
    assertTrue(mcpServerToolService.isRequireApproval(TOOL_NAME, authentication));
    assertFalse(mcpServerToolService.isRequireApproval("unknownTool", null));
  }

  @Test
  void shouldReturnFalseWhenToolNotFound() {
    doReturn(null).when(mcpServerToolService).getToolDefinitionByMethodName(TOOL_NAME);
    doReturn(null).when(mcpServerToolService).getToolDefinition(TOOL_NAME);

    boolean result = mcpServerToolService.isAllowedTool(TOOL_NAME, authentication);

    assertFalse(result);
    verify(mcpServerToolService).getToolDefinitionByMethodName(TOOL_NAME);
    verify(mcpServerToolService).getToolDefinition(TOOL_NAME);
  }

  /**
   * A tool is approval-gated by its definition's require_approval flag alone,
   * with no token at hand, while the scope-aware form still needs the
   * approval scope; an unknown tool is not gated, as in the scope-aware form.
   * Mutants: the flag ignored; the scope read into the definition check.
   */
  @Test
  void aToolIsApprovalGatedByItsDefinitionAlone() {
    SimpleToolDefinition gated = mock(SimpleToolDefinition.class);
    when(gated.isRequireApproval()).thenReturn(true);
    SimpleToolDefinition ungated = mock(SimpleToolDefinition.class);
    when(ungated.isRequireApproval()).thenReturn(false);
    doReturn(gated).when(mcpServerToolService).getToolDefinitionByMethodName("gated");
    doReturn(ungated).when(mcpServerToolService).getToolDefinitionByMethodName("ungated");
    doReturn(null).when(mcpServerToolService).getToolDefinitionByMethodName("unknown");
    when(authentication.getAuthorities()).thenAnswer(invocation -> List.of(new SimpleGrantedAuthority(WRITE_SCOPE_AUTHORITY)));

    assertTrue(mcpServerToolService.isApprovalGatedTool("gated"));
    assertFalse(mcpServerToolService.isApprovalGatedTool("ungated"));
    assertFalse(mcpServerToolService.isApprovalGatedTool("unknown"));
    assertFalse(mcpServerToolService.isRequireApproval("gated", authentication), "a plain write token skips the approval branch");
  }

  @Test
  void shouldAllowWhenToolRequiresApprovalAndUserHasWriteScope() {
    SimpleToolDefinition toolDefinition = mock(SimpleToolDefinition.class);
    when(toolDefinition.isRequireApproval()).thenReturn(true);

    doReturn(toolDefinition).when(mcpServerToolService).getToolDefinitionByMethodName(TOOL_NAME);
    when(authentication.getAuthorities()).thenAnswer(invocation -> List.of(new SimpleGrantedAuthority(WRITE_SCOPE_AUTHORITY)));

    boolean result = mcpServerToolService.isAllowedTool(TOOL_NAME, authentication);

    assertTrue(result);
  }

  @Test
  void shouldNotAllowWhenMcpServerIsDisabled() {
    SimpleToolDefinition toolDefinition = mock(SimpleToolDefinition.class);

    doReturn(toolDefinition).when(mcpServerToolService).getToolDefinitionByMethodName(TOOL_NAME);
    // The tool level reads the global flag: a globally disabled MCP server
    // answers false here for every external caller
    when(featureService.isActiveFeature(any())).thenReturn(false);

    boolean result = mcpServerToolService.isAllowedTool(TOOL_NAME, authentication);

    assertFalse(result);
  }

  @Test
  void shouldNotAllowWhenAuthenticationIsNull() {
    SimpleToolDefinition toolDefinition = mock(SimpleToolDefinition.class);

    doReturn(toolDefinition).when(mcpServerToolService).getToolDefinitionByMethodName(TOOL_NAME);

    // No authentication is not the internal client either, so the guard must
    // refuse before isAllowedTool dereferences it for its scope authorities
    assertFalse(mcpServerToolService.isAllowedTool(TOOL_NAME, null));
  }

  @Test
  @DisplayName("The tool level never asks the audience: the door has already answered it")
  void shouldNotAskTheAudienceAtTheToolLevel() {
    SimpleToolDefinition toolDefinition = mock(SimpleToolDefinition.class);
    when(toolDefinition.isRequireApproval()).thenReturn(false);

    doReturn(toolDefinition).when(mcpServerToolService).getToolDefinitionByMethodName(TOOL_NAME);
    when(authentication.getAuthorities()).thenAnswer(invocation -> List.of(new SimpleGrantedAuthority(READ_SCOPE_AUTHORITY)));
    // An audience that excludes this very user. A caller who reached the tool
    // has crossed the door, which is where the audience refuses, so it is not
    // asked again here - and must not be, or tools/list becomes per user
    lenient().when(audienceService.isUserInAudience(any())).thenReturn(false);

    assertTrue(mcpServerToolService.isAllowedTool(TOOL_NAME, authentication));
    verify(audienceService, never()).isUserInAudience(any());
    verify(featureService, never()).isFeatureActiveForUser(any(), any());
  }

  @Test
  @DisplayName("The per-user question is answered by the flag and the audience service, never by the feature registry")
  void isMcpServerEnabledForUser_asksItsOwnCollaborators() {
    when(audienceService.isUserInAudience(USERNAME)).thenReturn(true);

    assertTrue(mcpServerToolService.isMcpServerEnabledForUser(USERNAME));
    // ExoFeatureServiceImpl.isFeatureActiveForUser answers "everybody" when no
    // FeaturePlugin is registered under the feature name: an enforcement point
    // cannot ride on a lookup that fails open
    verify(featureService, never()).isFeatureActiveForUser(any(), any());
    verify(featureService).isActiveFeature(MCP_SERVER_FEATURE);
    verify(audienceService).isUserInAudience(USERNAME);
  }

  @Test
  @DisplayName("A user outside the audience is refused while MCP is globally on")
  void isMcpServerEnabledForUser_refusesAUserOutsideTheAudience() {
    when(audienceService.isUserInAudience(USERNAME)).thenReturn(false);

    assertFalse(mcpServerToolService.isMcpServerEnabledForUser(USERNAME));
  }

  @Test
  @DisplayName("A globally disabled MCP server refuses every user whatever the audience says")
  void isMcpServerEnabledForUser_refusesEveryoneWhenMcpServerIsDisabled() {
    when(featureService.isActiveFeature(any())).thenReturn(false);
    lenient().when(audienceService.isUserInAudience(USERNAME)).thenReturn(true);

    assertFalse(mcpServerToolService.isMcpServerEnabledForUser(USERNAME));
  }

  @Test
  @DisplayName("A blank login is refused without asking the flag or the audience")
  void isMcpServerEnabledForUser_refusesABlankUsername() {
    assertFalse(mcpServerToolService.isMcpServerEnabledForUser(""));
    assertFalse(mcpServerToolService.isMcpServerEnabledForUser(null));

    verify(featureService, never()).isActiveFeature(any());
    verify(audienceService, never()).isUserInAudience(any());
  }

  @Test
  void shouldAllowWhenMcpServerInternalToolInvocation() {
    SimpleToolDefinition toolDefinition = mock(SimpleToolDefinition.class);

    // EVA's tool calling rides the internal client and must keep working while
    // MCP is globally off, as it always has
    Authentication internalAuthentication =
                                          internalClientAuthentication(MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                                                                       READ_SCOPE_AUTHORITY);

    boolean result = mcpServerToolService.isAllowedTool(toolDefinition, internalAuthentication);

    assertTrue(result);
    // The global flag is not consulted for the internal client: the exemption
    // is decided before it is asked
    verify(featureService, never()).isActiveFeature(any());
  }

  @Test
  @DisplayName("The internal client keeps its tools while MCP is globally off; a user token does not")
  void shouldAllowInternalClientAndRefuseAUserWhenMcpServerIsGloballyOff() {
    SimpleToolDefinition toolDefinition = mock(SimpleToolDefinition.class);

    // The flag off means no external client may connect; EVA's tool calling
    // rides the internal client, which is not an external client
    Authentication internalAuthentication =
                                          internalClientAuthentication(MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                                                                       READ_SCOPE_AUTHORITY);
    when(featureService.isActiveFeature(any())).thenReturn(false);

    assertTrue(mcpServerToolService.isAllowedTool(toolDefinition, internalAuthentication));
    assertFalse(mcpServerToolService.isAllowedTool(toolDefinition, authentication));
  }

  @Test
  @DisplayName("A user token whose subject is the internal client id is not exempt from the global flag")
  void shouldNotExemptAUserTokenWhoseSubjectIsTheInternalClientId() {
    SimpleToolDefinition toolDefinition = mock(SimpleToolDefinition.class);

    // The subject is the user login on a user grant and nothing reserves the
    // login 'mcp-internal'. The exemption binds to the OAuth client that owns
    // the token, which here is an ordinary external one.
    Authentication userAuthentication = internalClientAuthentication("some-external-client",
                                                                      READ_SCOPE_AUTHORITY,
                                                                      MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);
    when(featureService.isActiveFeature(any())).thenReturn(false);

    boolean result = mcpServerToolService.isAllowedTool(toolDefinition, userAuthentication);

    assertFalse(result);
  }

  @Test
  void shouldAllowWhenToolRequiresApprovalAndUserHasWriteApproveScope() {
    SimpleToolDefinition toolDefinition = mock(SimpleToolDefinition.class);
    when(toolDefinition.isRequireApproval()).thenReturn(true);

    doReturn(toolDefinition).when(mcpServerToolService).getToolDefinitionByMethodName(TOOL_NAME);
    when(authentication.getAuthorities()).thenAnswer(invocation -> List.of(new SimpleGrantedAuthority(WRITE_APPROVE_SCOPE_AUTHORITY)));

    boolean result = mcpServerToolService.isAllowedTool(TOOL_NAME, authentication);

    assertTrue(result);
  }

  @Test
  void shouldDenyWhenToolRequiresApprovalAndUserHasOnlyReadScope() {
    SimpleToolDefinition toolDefinition = mock(SimpleToolDefinition.class);
    when(toolDefinition.isRequireApproval()).thenReturn(true);

    doReturn(toolDefinition).when(mcpServerToolService).getToolDefinitionByMethodName(TOOL_NAME);
    when(authentication.getAuthorities()).thenAnswer(invocation -> List.of(new SimpleGrantedAuthority(READ_SCOPE_AUTHORITY)));

    boolean result = mcpServerToolService.isAllowedTool(TOOL_NAME, authentication);

    assertFalse(result);
  }

  @Test
  void shouldAllowWhenToolDoesNotRequireApprovalAndUserHasReadScope() {
    SimpleToolDefinition toolDefinition = mock(SimpleToolDefinition.class);
    when(toolDefinition.isRequireApproval()).thenReturn(false);

    doReturn(toolDefinition).when(mcpServerToolService).getToolDefinitionByMethodName(TOOL_NAME);
    when(authentication.getAuthorities()).thenAnswer(invocation -> List.of(new SimpleGrantedAuthority(READ_SCOPE_AUTHORITY)));

    boolean result = mcpServerToolService.isAllowedTool(TOOL_NAME, authentication);

    assertTrue(result);
  }

  @Test
  void shouldDenyWhenToolDoesNotRequireApprovalAndUserHasOnlyWriteScope() {
    SimpleToolDefinition toolDefinition = mock(SimpleToolDefinition.class);
    when(toolDefinition.isRequireApproval()).thenReturn(false);

    doReturn(toolDefinition).when(mcpServerToolService).getToolDefinitionByMethodName(TOOL_NAME);
    when(authentication.getAuthorities()).thenAnswer(invocation -> List.of(new SimpleGrantedAuthority(WRITE_SCOPE_AUTHORITY)));

    boolean result = mcpServerToolService.isAllowedTool(TOOL_NAME, authentication);

    assertFalse(result);
  }

  @Test
  void shouldFallbackToGetToolDefinitionWhenMethodNameLookupReturnsNull() {
    SimpleToolDefinition toolDefinition = mock(SimpleToolDefinition.class);
    when(toolDefinition.isRequireApproval()).thenReturn(false);

    doReturn(null).when(mcpServerToolService).getToolDefinitionByMethodName(TOOL_NAME);
    doReturn(toolDefinition).when(mcpServerToolService).getToolDefinition(TOOL_NAME);
    when(authentication.getAuthorities()).thenAnswer(invocation -> List.of(new SimpleGrantedAuthority(READ_SCOPE_AUTHORITY)));

    boolean result = mcpServerToolService.isAllowedTool(TOOL_NAME, authentication);

    assertTrue(result);
    verify(mcpServerToolService).getToolDefinitionByMethodName(TOOL_NAME);
    verify(mcpServerToolService).getToolDefinition(TOOL_NAME);
  }

  @Test
  void shouldDenyWhenAuthoritiesAreNull() {
    SimpleToolDefinition toolDefinition = mock(SimpleToolDefinition.class);
    when(toolDefinition.isRequireApproval()).thenReturn(false);

    doReturn(toolDefinition).when(mcpServerToolService).getToolDefinitionByMethodName(TOOL_NAME);
    when(authentication.getAuthorities()).thenReturn(null);

    boolean result = mcpServerToolService.isAllowedTool(TOOL_NAME, authentication);

    assertFalse(result);
  }

  @Test
  void shouldDenyWhenAuthoritiesAreEmpty() {
    SimpleToolDefinition toolDefinition = mock(SimpleToolDefinition.class);
    when(toolDefinition.isRequireApproval()).thenReturn(false);

    doReturn(toolDefinition).when(mcpServerToolService).getToolDefinitionByMethodName(TOOL_NAME);
    when(authentication.getAuthorities()).thenReturn(List.of());

    boolean result = mcpServerToolService.isAllowedTool(TOOL_NAME, authentication);

    assertFalse(result);
  }

  /**
   * An administrator who edits a tool its add-on marks "always ask", its
   * approval switched off included, leaves the mark, in the running server and
   * in what is stored. Mutant: the mark cleared by the edit.
   */
  @Test
  void updateToolDefinition_keepsTheAlwaysAskMarkOfTheAddon() { // NOSONAR
    SimpleToolDefinition marked = tool(ALPHA_TOOL, "Old", TYPE_OBJECT, true, false);
    marked.setAlwaysAsk(true);
    marked.setItemsArgument("changes");
    marked.setTextArguments(Map.of("message", "plain"));
    mcpServerToolService.setToolDefinitions(Map.of(ALPHA_TOOL, marked));
    ArgumentCaptor<SettingValue<?>> stored = ArgumentCaptor.forClass(SettingValue.class);

    mcpServerToolService.updateToolDefinition(ALPHA_TOOL, NEW_TITLE, NEW_DESCRIPTION, TYPE_OBJECT, false, false);

    assertTrue(mcpServerToolService.isAlwaysAsk(ALPHA_TOOL));
    verify(settingService, times(2)).set(any(), any(), any(), stored.capture());
    SimpleToolDefinition saved = McpToolUtils.fromJsonStringBase64(stored.getAllValues().get(1).getValue().toString()).tools().get(0);
    assertFalse(saved.isRequireApproval());
    assertTrue(saved.isAlwaysAsk());
    assertEquals("changes", mcpServerToolService.getItemsArgument(ALPHA_TOOL));
    assertNull(mcpServerToolService.getItemsArgument("unknown_tool"));
    assertNull(mcpServerToolService.getItemsArgument(" "));
    assertEquals(Map.of("message", "plain"), mcpServerToolService.getTextArguments(ALPHA_TOOL));
    assertEquals(Map.of(), mcpServerToolService.getTextArguments("unknown_tool"));
    assertEquals(Map.of(), mcpServerToolService.getTextArguments(" "));
  }

  @Test
  void updateToolDefinition_updatesFields_persistsBase64_andNotifiesListeners() { // NOSONAR
    SimpleToolDefinition existing = tool(ALPHA_TOOL, "Old", "{\"a\":1}", false, false);
    ReflectionTestUtils.setField(mcpServerToolService, "toolDefinitions", Map.of(ALPHA_TOOL, existing));

    ToolListener listener = mock(ToolListener.class);
    mcpServerToolService.addToolUpdateListener(listener);

    ArgumentCaptor<SettingValue<?>> settingValueCaptor = ArgumentCaptor.forClass(SettingValue.class);

    SimpleToolDefinition updated = (SimpleToolDefinition) mcpServerToolService.updateToolDefinition(ALPHA_TOOL,
                                                                                                    NEW_TITLE,
                                                                                                    NEW_DESCRIPTION,
                                                                                                    "{\"type\":\"object\",\"new\":true}",
                                                                                                    true,
                                                                                                    true);

    assertSame(existing, updated);
    assertEquals(NEW_TITLE, updated.title());
    assertEquals(NEW_DESCRIPTION, updated.description());
    assertEquals("{\"type\":\"object\",\"new\":true}", updated.inputSchema());
    assertTrue(updated.isRequireApproval());
    assertTrue(updated.isDisabled());

    verify(settingService, times(2)).set(any(), any(), any(), settingValueCaptor.capture());
    // the disabled flag is stored first, then the whole set
    assertEquals("true", settingValueCaptor.getAllValues().get(0).getValue());
    Object persistedValue = settingValueCaptor.getAllValues().get(1).getValue();
    assertNotNull(persistedValue);

    ToolDefinitionMethods decoded = McpToolUtils.fromJsonStringBase64(persistedValue.toString());
    assertNotNull(decoded);
    assertEquals(1, decoded.tools().size());
    assertEquals(ALPHA_TOOL, decoded.tools().get(0).getName());
    assertEquals(NEW_DESCRIPTION, decoded.tools().get(0).getDescription());
    assertTrue(decoded.tools().get(0).isRequireApproval());
    assertTrue(decoded.tools().get(0).isDisabled());

    verify(listener).handleToolUpdate(ALPHA_TOOL);
  }

  @SneakyThrows
  private void mockContainerResources(URL url) {
    mockContainerResources(url, null);
  }

  /**
   * @param url         the {@code ai-tool-definitions.json} the classpath holds
   * @param upgradesUrl the {@code ai-tool-definition-upgrades.json} it holds,
   *                      or null for none
   */
  @SneakyThrows
  private void mockContainerResources(URL url, URL upgradesUrl) {
    ClassLoader cl = mock(ClassLoader.class);
    Enumeration<URL> enumeration = Collections.enumeration(List.of(url));

    lenient().when(container.getPortalClassLoader()).thenReturn(cl);
    when(cl.getResources("ai-tool-definitions.json")).thenReturn(enumeration);
    lenient().when(cl.getResources(UPGRADES_FILE))
             .thenReturn(Collections.enumeration(upgradesUrl == null ? List.of() : List.of(upgradesUrl)));
  }

  /**
   * Runs an action and collects the WARN messages {@link McpServerToolService}
   * logs meanwhile.
   *
   * @param warnings receives the formatted WARN messages
   * @param action   the action to run
   * @param <T>      the action's result type
   * @return the action's result
   */
  private <T> T withWarnings(List<String> warnings, Supplier<T> action) {
    Logger logger = (Logger) LoggerFactory.getLogger(McpServerToolService.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      return action.get();
    } finally {
      logger.detachAppender(appender);
      appender.list.stream()
                   .filter(event -> event.getLevel() == Level.WARN)
                   .map(ILoggingEvent::getFormattedMessage)
                   .forEach(warnings::add);
    }
  }

  /**
   * Writes an {@code ai-tool-definitions.json} as an add-on ships it, each
   * input schema a JSON object, not a string, and a tool's read-only hint in
   * its {@code annotations} object when it has one.
   *
   * @param tmp   a temporary folder
   * @param tools the tools, with plain ASCII descriptions
   * @return the file's URL
   */
  @SneakyThrows
  private URL writeShippedDefinitions(Path tmp, SimpleToolDefinition... tools) {
    String entries = Arrays.stream(tools)
                                     .map(t -> "{\"name\":\"%s\",\"description\":\"%s\",\"input_schema\":%s%s}".formatted(t.getName(),
                                                                                                                       t.getDescription(),
                                                                                                                       t.getInputSchema(),
                                                                                                                       shippedReadOnlyHint(t)))
                                     .collect(Collectors.joining(","));
    Path file = tmp.resolve("ai-tool-definitions.json");
    Files.writeString(file, "{\"tools\":[" + entries + "]}", StandardCharsets.UTF_8);
    return file.toUri().toURL();
  }

  @SneakyThrows
  private URL writeUpgradesJson(Path tmp, String json) {
    Path file = tmp.resolve(UPGRADES_FILE);
    Files.writeString(file, json, StandardCharsets.UTF_8);
    return file.toUri().toURL();
  }

  @SneakyThrows
  private URL writeToolDefinitionsJson(Path tmp, List<SimpleToolDefinition> tools) {
    String json = JsonUtils.toJsonString(new ToolDefinitionMethods(tools));
    Path file = tmp.resolve("ai-tool-definitions.json");
    Files.writeString(file, json, StandardCharsets.UTF_8);
    return file.toUri().toURL();
  }

  /**
   * @param tool a shipped test tool
   * @return its {@code annotations} member carrying its read-only hint, as an
   *         add-on's file declares it, or nothing when it has no hint
   */
  private static String shippedReadOnlyHint(SimpleToolDefinition tool) {
    if (tool.getAnnotations() == null || tool.getAnnotations().readOnlyHint() == null) {
      return "";
    }
    return ",\"annotations\":{\"readOnlyHint\":%s}".formatted(tool.getAnnotations().readOnlyHint());
  }

  private static SimpleToolDefinition tool(String name,
                                           String description,
                                           String inputSchema,
                                           boolean requireApproval,
                                           boolean disabled) {
    SimpleToolDefinition t = new SimpleToolDefinition();
    t.setName(name);
    t.setDescription(description);
    t.setInputSchema(inputSchema);
    t.setRequireApproval(requireApproval);
    t.setDisabled(disabled);
    return t;
  }

  /**
   * Builds a bearer authentication as the resource server produces it, whose
   * subject is the owning client id — the shape of a client-credentials token.
   *
   * @param clientId  the OAuth client the token was issued to
   * @param authority the scope authority the token carries
   * @return the authentication
   */
  private Authentication internalClientAuthentication(String clientId, String authority) {
    return internalClientAuthentication(clientId, authority, clientId);
  }

  /**
   * The "always ask" flag is read from the store on every call, never
   * memoised, so an administrator's change holds on every node at once; an
   * absent flag means "not always ask".
   */
  @Test
  void isAlwaysAsk_readsTheStoreOnEveryCall() {// NOSONAR
    mcpServerToolService.setToolDefinitions(Map.of(TOOL_NAME, tool(TOOL_NAME, "T", TYPE_OBJECT, true, false)));
    when(settingService.getSettingsByContextAndScope("GLOBAL", "AI_AGENT", "APPLICATION", "AI_AGENT_TOOL_ALWAYS_ASK"))
                                                                                                                   .thenReturn(Map.of(TOOL_NAME,
                                                                                                                                      SettingValue.create("true")),
                                                                                                                               Map.of());

    assertTrue(mcpServerToolService.isAlwaysAsk(TOOL_NAME));
    assertFalse(mcpServerToolService.isAlwaysAsk(TOOL_NAME));
    assertFalse(mcpServerToolService.isAlwaysAsk(" "));
    verify(settingService, times(2)).getSettingsByContextAndScope(any(), any(), any(), any());
  }

  /**
   * A flag that can't be read fails closed: the tool is treated as always ask,
   * so no standing approval covers it.
   */
  @Test
  void isAlwaysAsk_failsClosedWhenTheFlagCantBeRead() {// NOSONAR
    mcpServerToolService.setToolDefinitions(Map.of(TOOL_NAME, tool(TOOL_NAME, "T", TYPE_OBJECT, true, false)));
    when(settingService.getSettingsByContextAndScope(any(), any(), any(), any())).thenThrow(new IllegalStateException("db down"))
                                                                                .thenReturn(null);

    assertTrue(mcpServerToolService.isAlwaysAsk(TOOL_NAME));
    assertTrue(mcpServerToolService.isAlwaysAsk(TOOL_NAME));
  }

  /**
   * The administration lists the flagged tools, sorted, and an unreadable
   * store is an error there, not an empty list.
   */
  @Test
  void getAlwaysAskToolNames_listsTheFlaggedTools() {// NOSONAR
    mcpServerToolService.setToolDefinitions(Map.of(TOOL_NAME, tool(TOOL_NAME, "T", TYPE_OBJECT, true, false)));
    when(settingService.getSettingsByContextAndScope(any(), any(), any(), any())).thenReturn(Map.of("b_tool",
                                                                                                    SettingValue.create("true"),
                                                                                                    "a_tool",
                                                                                                    SettingValue.create("true"),
                                                                                                    "c_tool",
                                                                                                    SettingValue.create("false")))
                                                                                .thenReturn(null);

    assertEquals(List.of("a_tool", "b_tool"), mcpServerToolService.getAlwaysAskToolNames());
    assertThrows(IllegalStateException.class, () -> mcpServerToolService.getAlwaysAskToolNames());
  }

  /**
   * Setting the flag stores it, clearing it removes it, and an unknown tool is
   * refused.
   */
  @Test
  void setAlwaysAsk_storesOrRemovesTheFlag() {// NOSONAR
    mcpServerToolService.setToolDefinitions(Map.of(TOOL_NAME, tool(TOOL_NAME, "T", TYPE_OBJECT, true, false)));

    mcpServerToolService.setAlwaysAsk(TOOL_NAME, true);
    verify(settingService).set(any(), any(), eq(TOOL_NAME), argThat(value -> "true".equals(value.getValue())));

    mcpServerToolService.setAlwaysAsk(TOOL_NAME, false);
    verify(settingService).remove(any(), any(), eq(TOOL_NAME));

    assertThrows(IllegalArgumentException.class, () -> mcpServerToolService.setAlwaysAsk("unknown_tool", true));
  }

  /**
   * A tool its add-on marks "always ask" always asks, with no flag in the
   * store, is listed with the flagged ones, and no administrator removes the
   * mark. Mutants: the shipped mark not read; the refusal removed.
   */
  @Test
  void isAlwaysAsk_holdsForAToolItsAddonMarks() {// NOSONAR
    SimpleToolDefinition marked = tool(BETA_TOOL, "B", TYPE_OBJECT, true, false);
    marked.setAlwaysAsk(true);
    mcpServerToolService.setToolDefinitions(Map.of(TOOL_NAME,
                                                   tool(TOOL_NAME, "T", TYPE_OBJECT, true, false),
                                                   BETA_TOOL,
                                                   marked));
    when(settingService.getSettingsByContextAndScope(any(), any(), any(), any())).thenReturn(Map.of(ALPHA_TOOL,
                                                                                                    SettingValue.create("true")));

    assertTrue(mcpServerToolService.isAlwaysAsk(BETA_TOOL));
    assertTrue(mcpServerToolService.isShippedAlwaysAsk(BETA_TOOL));
    assertFalse(mcpServerToolService.isAlwaysAsk(TOOL_NAME));
    assertFalse(mcpServerToolService.isShippedAlwaysAsk("unknown_tool"));
    assertFalse(mcpServerToolService.isShippedAlwaysAsk(" "));
    assertEquals(List.of(ALPHA_TOOL, BETA_TOOL), mcpServerToolService.getAlwaysAskToolNames());
    assertThrows(IllegalStateException.class, () -> mcpServerToolService.setAlwaysAsk(BETA_TOOL, false));
    verify(settingService, never()).remove(any(), any(), eq(BETA_TOOL));
  }

  /**
   * The "always ask" mark belongs to the add-on: a persisted definition takes
   * the shipped file's, whether the persisted copy lacks it or still carries
   * one the file dropped. Mutant: the mark not copied from the shipped file.
   *
   * @param tmp a temporary folder
   */
  @Test
  void getToolDefinitions_takesTheAlwaysAskMarkFromTheShippedFile(// NOSONAR
                                                                 @TempDir
                                                                 Path tmp) {
    ReflectionTestUtils.setField(mcpServerToolService, FORCE_REIMPORT_PARAM, false);
    SimpleToolDefinition shippedAlpha = tool(ALPHA_TOOL, "ParsedDesc", TYPE_OBJECT, true, false);
    shippedAlpha.setAlwaysAsk(true);
    shippedAlpha.setItemsArgument("changes");
    shippedAlpha.setTextArguments(Map.of("message", "plain"));
    SimpleToolDefinition shippedBeta = tool(BETA_TOOL, "ParsedBeta", TYPE_OBJECT, true, false);
    SimpleToolDefinition savedAlpha = tool(ALPHA_TOOL, "SavedDesc", TYPE_OBJECT, false, false);
    SimpleToolDefinition savedBeta = tool(BETA_TOOL, "SavedBeta", TYPE_OBJECT, true, false);
    savedBeta.setAlwaysAsk(true);
    savedBeta.setItemsArgument("changes");
    savedBeta.setTextArguments(Map.of("message", "plain"));
    storeDefinitions(McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(savedAlpha, savedBeta))));
    mockContainerResources(writeToolDefinitionsJson(tmp, List.of(shippedAlpha, shippedBeta)));

    Map<String, SimpleToolDefinition> defs = mcpServerToolService.getToolDefinitions();

    assertTrue(defs.get(ALPHA_TOOL).isAlwaysAsk());
    assertEquals("SavedDesc", defs.get(ALPHA_TOOL).getDescription());
    assertTrue(new SimpleToolDefinition(defs.get(ALPHA_TOOL)).isAlwaysAsk());
    assertFalse(defs.get(BETA_TOOL).isAlwaysAsk());
    assertEquals("changes", defs.get(ALPHA_TOOL).getItemsArgument());
    assertEquals("changes", new SimpleToolDefinition(defs.get(ALPHA_TOOL)).getItemsArgument());
    assertNull(defs.get(BETA_TOOL).getItemsArgument());
    assertEquals(Map.of("message", "plain"), defs.get(ALPHA_TOOL).getTextArguments());
    assertEquals(Map.of("message", "plain"), new SimpleToolDefinition(defs.get(ALPHA_TOOL)).getTextArguments());
    assertNull(defs.get(BETA_TOOL).getTextArguments());
  }

  /**
   * A user's « Never » is read from that user's own settings on every call, so
   * another user's choice never applies, and an absent entry means the tool is
   * not off (EXO-97382).
   */
  @Test
  void isToolNeverFor_readsTheUsersOwnSettingsOnEveryCall() {// NOSONAR
    when(settingService.getSettingsByContextAndScope("USER", USERNAME, "APPLICATION", "AI_AGENT_TOOL_NEVER"))
                                                                                                          .thenReturn(Map.of(TOOL_NAME,
                                                                                                                             SettingValue.create("true")),
                                                                                                                      Map.of());
    lenient().when(settingService.getSettingsByContextAndScope("USER", "mary", "APPLICATION", "AI_AGENT_TOOL_NEVER"))
             .thenReturn(Map.of());

    assertTrue(mcpServerToolService.isToolNeverFor(USERNAME, TOOL_NAME));
    assertFalse(mcpServerToolService.isToolNeverFor("mary", TOOL_NAME));
    assertFalse(mcpServerToolService.isToolNeverFor(USERNAME, TOOL_NAME));
    assertFalse(mcpServerToolService.isToolNeverFor(" ", TOOL_NAME));
    assertFalse(mcpServerToolService.isToolNeverFor(USERNAME, " "));
  }

  /**
   * A « Never » that can't be read fails closed: the tool is treated as off for
   * that user, as an unreadable « always ask » counts as set.
   */
  @Test
  void isToolNeverFor_failsClosedWhenTheEntryCantBeRead() {// NOSONAR
    when(settingService.getSettingsByContextAndScope(any(), any(), any(), any())).thenThrow(new IllegalStateException("db down"))
                                                                                .thenReturn(null);

    assertTrue(mcpServerToolService.isToolNeverFor(USERNAME, TOOL_NAME));
    assertTrue(mcpServerToolService.isToolNeverFor(USERNAME, TOOL_NAME));
  }

  /**
   * The names a user set to « Never », and every known tool when they can't be
   * read, so that a listing fails closed; no user means no entry.
   */
  @Test
  void getNeverToolNames_listsTheUsersOffToolsAndFailsClosed() {// NOSONAR
    mcpServerToolService.setToolDefinitions(Map.of(ALPHA_TOOL,
                                                   tool(ALPHA_TOOL, "A", TYPE_OBJECT, true, false),
                                                   BETA_TOOL,
                                                   tool(BETA_TOOL, "B", TYPE_OBJECT, true, false)));
    when(settingService.getSettingsByContextAndScope("USER", USERNAME, "APPLICATION", "AI_AGENT_TOOL_NEVER"))
                                                                                                          .thenReturn(Map.of(ALPHA_TOOL,
                                                                                                                             SettingValue.create("true"),
                                                                                                                             BETA_TOOL,
                                                                                                                             SettingValue.create("false")))
                                                                                                          .thenReturn(null);

    assertEquals(Set.of(ALPHA_TOOL), mcpServerToolService.getNeverToolNames(USERNAME));
    assertEquals(Set.of(ALPHA_TOOL, BETA_TOOL), mcpServerToolService.getNeverToolNames(USERNAME));
    assertEquals(Set.of(), mcpServerToolService.getNeverToolNames(null));
  }

  /**
   * The throwing read lists the same names, and throws where the failing-closed
   * one answers every tool, so that no caller shows a failed read as the user's
   * choice (EXO-97382). Mutant: readNeverToolNames failing closed too.
   */
  @Test
  void readNeverToolNames_throwsWhenTheEntriesCantBeRead() {// NOSONAR
    when(settingService.getSettingsByContextAndScope("USER", USERNAME, "APPLICATION", "AI_AGENT_TOOL_NEVER"))
                                                                                                          .thenReturn(Map.of(ALPHA_TOOL,
                                                                                                                             SettingValue.create("true")))
                                                                                                          .thenReturn(null);

    assertEquals(Set.of(ALPHA_TOOL), mcpServerToolService.readNeverToolNames(USERNAME));
    assertThrows(IllegalStateException.class, () -> mcpServerToolService.readNeverToolNames(USERNAME));
    assertEquals(Set.of(), mcpServerToolService.readNeverToolNames(" "));
  }

  /**
   * Setting « Never » stores it in the user's own settings, clearing it
   * removes it, and an unknown tool or a missing user is refused.
   */
  @Test
  void setToolNever_storesOrRemovesTheUsersEntry() {// NOSONAR
    mcpServerToolService.setToolDefinitions(Map.of(TOOL_NAME, tool(TOOL_NAME, "T", TYPE_OBJECT, true, false)));

    mcpServerToolService.setToolNever(USERNAME, TOOL_NAME, true);
    verify(settingService).set(argThat(context -> "USER".equals(context.getName()) && USERNAME.equals(context.getId())),
                               argThat(scope -> "AI_AGENT_TOOL_NEVER".equals(scope.getId())),
                               eq(TOOL_NAME),
                               argThat(value -> "true".equals(value.getValue())));

    mcpServerToolService.setToolNever(USERNAME, TOOL_NAME, false);
    verify(settingService).remove(argThat(context -> "USER".equals(context.getName()) && USERNAME.equals(context.getId())),
                                  argThat(scope -> "AI_AGENT_TOOL_NEVER".equals(scope.getId())),
                                  eq(TOOL_NAME));

    assertThrows(IllegalArgumentException.class, () -> mcpServerToolService.setToolNever(USERNAME, "unknown_tool", true));
    assertThrows(IllegalArgumentException.class, () -> mcpServerToolService.setToolNever(" ", TOOL_NAME, true));
  }

  /**
   * Only the approval scope counts as "can be asked".
   */
  @Test
  void hasApprovalScope_onlyForTheApprovalScope() {// NOSONAR
    assertTrue(mcpServerToolService.hasApprovalScope(internalClientAuthentication("c", WRITE_APPROVE_SCOPE_AUTHORITY, "c")));
    assertFalse(mcpServerToolService.hasApprovalScope(internalClientAuthentication("c", WRITE_SCOPE_AUTHORITY, "c")));
    assertFalse(mcpServerToolService.hasApprovalScope(null));
  }

  @Test
  @DisplayName("A tool switched off is refused to a client holding every scope, the internal client included, and allowed again once switched on")
  void aSwitchedOffToolIsRefusedToEveryClientUntilSwitchedOnAgain() {
    SimpleToolDefinition toolDefinition = new SimpleToolDefinition();
    toolDefinition.setName(TOOL_NAME);
    Authentication externalAuthentication = bearerWithAuthorities("some-external-client",
                                                                  READ_SCOPE_AUTHORITY,
                                                                  WRITE_SCOPE_AUTHORITY,
                                                                  WRITE_APPROVE_SCOPE_AUTHORITY);
    Authentication internalAuthentication = bearerWithAuthorities(MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                                                                  READ_SCOPE_AUTHORITY,
                                                                  WRITE_SCOPE_AUTHORITY,
                                                                  WRITE_APPROVE_SCOPE_AUTHORITY);
    assertTrue(mcpServerToolService.isAllowedTool(toolDefinition, externalAuthentication));
    assertTrue(mcpServerToolService.isAllowedTool(toolDefinition, internalAuthentication));

    toolDefinition.setDisabled(true);

    assertFalse(mcpServerToolService.isAllowedTool(toolDefinition, externalAuthentication));
    assertFalse(mcpServerToolService.isAllowedTool(toolDefinition, internalAuthentication));

    toolDefinition.setDisabled(false);

    assertTrue(mcpServerToolService.isAllowedTool(toolDefinition, externalAuthentication));
    assertTrue(mcpServerToolService.isAllowedTool(toolDefinition, internalAuthentication));
  }

  @Test
  @DisplayName("A switch-off stored by another node refuses the tool although this node's definition says enabled, and lists it nowhere")
  void aSwitchOffStoredByAnotherNodeRefusesTheTool() {
    SimpleToolDefinition toolDefinition = tool(ALPHA_TOOL, "Alpha", TYPE_OBJECT, false, false);
    ReflectionTestUtils.setField(mcpServerToolService, "toolDefinitions", Map.of(ALPHA_TOOL, toolDefinition));
    Authentication client = bearerWithAuthorities("some-external-client", READ_SCOPE_AUTHORITY, WRITE_SCOPE_AUTHORITY);
    assertTrue(mcpServerToolService.isAllowedTool(toolDefinition, client));
    assertTrue(mcpServerToolService.getDisabledToolNames().isEmpty());

    storedDisabledFlags(Map.of(ALPHA_TOOL, SettingValue.create("true")));

    assertFalse(mcpServerToolService.isAllowedTool(toolDefinition, client));
    assertFalse(mcpServerToolService.isAllowedTool(ALPHA_TOOL, client));
    assertTrue(mcpServerToolService.isToolDisabled(ALPHA_TOOL));
    assertEquals(Set.of(ALPHA_TOOL), mcpServerToolService.getDisabledToolNames());
  }

  @Test
  @DisplayName("A switch-on stored by another node allows the tool although this node's definition says switched off")
  void aSwitchOnStoredByAnotherNodeAllowsTheTool() {
    SimpleToolDefinition toolDefinition = tool(ALPHA_TOOL, "Alpha", TYPE_OBJECT, false, true);
    ReflectionTestUtils.setField(mcpServerToolService, "toolDefinitions", Map.of(ALPHA_TOOL, toolDefinition));
    Authentication client = bearerWithAuthorities("some-external-client", READ_SCOPE_AUTHORITY);

    storedDisabledFlags(Map.of(ALPHA_TOOL, SettingValue.create("false")));

    assertTrue(mcpServerToolService.isAllowedTool(toolDefinition, client));
    assertTrue(mcpServerToolService.getDisabledToolNames().isEmpty());
  }

  @Test
  @DisplayName("A tool with no stored flag takes the value of its definition")
  void aToolWithNoStoredFlagTakesItsDefinitionValue() {
    SimpleToolDefinition switchedOff = tool(ALPHA_TOOL, "Alpha", TYPE_OBJECT, false, true);
    SimpleToolDefinition enabled = tool(BETA_TOOL, "Beta", TYPE_OBJECT, false, false);
    ReflectionTestUtils.setField(mcpServerToolService, "toolDefinitions", Map.of(ALPHA_TOOL, switchedOff, BETA_TOOL, enabled));
    Authentication client = bearerWithAuthorities("some-external-client", READ_SCOPE_AUTHORITY);

    assertFalse(mcpServerToolService.isAllowedTool(switchedOff, client));
    assertTrue(mcpServerToolService.isAllowedTool(enabled, client));
    assertEquals(Set.of(ALPHA_TOOL), mcpServerToolService.getDisabledToolNames());
  }

  @Test
  @DisplayName("A flag that cannot be read counts as switched off")
  void aFlagThatCannotBeReadCountsAsSwitchedOff() {
    SimpleToolDefinition toolDefinition = tool(ALPHA_TOOL, "Alpha", TYPE_OBJECT, false, false);
    ReflectionTestUtils.setField(mcpServerToolService, "toolDefinitions", Map.of(ALPHA_TOOL, toolDefinition));
    Authentication client = bearerWithAuthorities("some-external-client", READ_SCOPE_AUTHORITY);
    when(settingService.getSettingsByContextAndScope(any(), any(), any(), any())).thenThrow(new RuntimeException("store down"));

    assertFalse(mcpServerToolService.isAllowedTool(toolDefinition, client));
    assertEquals(Set.of(ALPHA_TOOL), mcpServerToolService.getDisabledToolNames());
  }

  @Test
  @DisplayName("Flags that cannot be read make the strict read fail rather than list every tool as switched off")
  void flagsThatCannotBeReadMakeTheStrictReadFail() {
    SimpleToolDefinition toolDefinition = tool(ALPHA_TOOL, "Alpha", TYPE_OBJECT, false, false);
    ReflectionTestUtils.setField(mcpServerToolService, "toolDefinitions", Map.of(ALPHA_TOOL, toolDefinition));
    when(settingService.getSettingsByContextAndScope(any(), any(), any(), any())).thenThrow(new RuntimeException("store down"));

    assertThrows(IllegalStateException.class, () -> mcpServerToolService.readDisabledToolNames());
  }

  @Test
  @DisplayName("The strict read lists the same switched-off tools as the fail-closed one when the flags are read")
  void theStrictReadListsTheStoredSwitchOffs() {
    SimpleToolDefinition switchedOff = tool(ALPHA_TOOL, "Alpha", TYPE_OBJECT, false, true);
    SimpleToolDefinition enabled = tool(BETA_TOOL, "Beta", TYPE_OBJECT, false, false);
    ReflectionTestUtils.setField(mcpServerToolService, "toolDefinitions", Map.of(ALPHA_TOOL, switchedOff, BETA_TOOL, enabled));

    storedDisabledFlags(Map.of(BETA_TOOL, SettingValue.create("true"), ALPHA_TOOL, SettingValue.create("false")));

    assertEquals(Set.of(BETA_TOOL), mcpServerToolService.readDisabledToolNames());
    assertEquals(mcpServerToolService.getDisabledToolNames(), mcpServerToolService.readDisabledToolNames());
  }

  @Test
  void aNullToolDefinitionIsRefused() {
    assertFalse(mcpServerToolService.isAllowedTool((SimpleToolDefinition) null,
                                                   bearerWithAuthorities("some-external-client", READ_SCOPE_AUTHORITY)));
  }

  @Test
  @DisplayName("A listener registered first is notified before the others, whatever the registration order")
  void aListenerRegisteredFirstIsNotifiedFirst() {
    SimpleToolDefinition existing = tool(ALPHA_TOOL, "Alpha", TYPE_OBJECT, false, false);
    ReflectionTestUtils.setField(mcpServerToolService, "toolDefinitions", Map.of(ALPHA_TOOL, existing));
    List<String> notified = new ArrayList<>();
    mcpServerToolService.addToolUpdateListener(n -> notified.add("other"));
    mcpServerToolService.addToolUpdateListenerFirst(n -> notified.add("first"));

    mcpServerToolService.updateToolDefinition(ALPHA_TOOL, "Alpha", "Desc", TYPE_OBJECT, false, true);

    assertEquals(List.of("first", "other"), notified);
  }

  @Test
  @DisplayName("A listener registered while the listeners are being notified does not fail the update")
  void aListenerRegisteredDuringANotificationDoesNotFailTheUpdate() {
    SimpleToolDefinition existing = tool(ALPHA_TOOL, "Alpha", TYPE_OBJECT, false, false);
    ReflectionTestUtils.setField(mcpServerToolService, "toolDefinitions", Map.of(ALPHA_TOOL, existing));
    List<String> notified = new ArrayList<>();
    // the first tools/list on a node registers its listener at any time,
    // here while an update notifies the listeners already registered
    mcpServerToolService.addToolUpdateListener(n -> {
      notified.add("other");
      mcpServerToolService.addToolUpdateListenerFirst(m -> notified.add("late"));
    });

    mcpServerToolService.updateToolDefinition(ALPHA_TOOL, "Alpha", "Desc", TYPE_OBJECT, false, true);

    assertEquals(List.of("other"), notified);
  }

  private void storedDisabledFlags(Map<String, SettingValue<?>> flags) {
    when(settingService.getSettingsByContextAndScope(eq("GLOBAL"),
                                                     eq("AI_AGENT"),
                                                     eq("APPLICATION"),
                                                     startsWith("AI_AGENT_TOOL_DISABLED"))).thenReturn((Map) flags);
  }

  private Authentication bearerWithAuthorities(String clientId, String... authorities) {
    DefaultOAuth2AuthenticatedPrincipal principal =
                                                  new DefaultOAuth2AuthenticatedPrincipal(clientId,
                                                                                          Map.of(OAuth2TokenIntrospectionClaimNames.CLIENT_ID,
                                                                                                 clientId,
                                                                                                 OAuth2TokenIntrospectionClaimNames.SUB,
                                                                                                 clientId),
                                                                                          List.of());
    OAuth2AccessToken accessToken = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER,
                                                          "token",
                                                          Instant.now(),
                                                          Instant.now().plusSeconds(60));
    List<SimpleGrantedAuthority> granted = java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList();
    return new BearerTokenAuthentication(principal, accessToken, granted);
  }

  /**
   * Builds a bearer authentication whose owning client and subject are chosen
   * independently, which is how a user token differs from the internal
   * client's: the subject is a user login and the {@code client_id} claim
   * names the client the token was actually issued to.
   *
   * @param clientId  the OAuth client the token was issued to
   * @param authority the scope authority the token carries
   * @param subject   the token subject
   * @return the authentication
   */
  private Authentication internalClientAuthentication(String clientId, String authority, String subject) {
    DefaultOAuth2AuthenticatedPrincipal principal =
                                                  new DefaultOAuth2AuthenticatedPrincipal(subject,
                                                                                          Map.of(OAuth2TokenIntrospectionClaimNames.CLIENT_ID,
                                                                                                 clientId,
                                                                                                 OAuth2TokenIntrospectionClaimNames.SUB,
                                                                                                 subject),
                                                                                          List.of(new SimpleGrantedAuthority(authority)));
    OAuth2AccessToken accessToken = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER,
                                                          "token",
                                                          Instant.now(),
                                                          Instant.now().plusSeconds(60));
    return new BearerTokenAuthentication(principal, accessToken, List.of(new SimpleGrantedAuthority(authority)));
  }

}
