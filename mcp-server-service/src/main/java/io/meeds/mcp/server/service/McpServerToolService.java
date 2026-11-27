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

import static io.meeds.mcp.server.util.McpToolUtils.EVENT_TOOL_UPDATED;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_READ_SCOPE;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_WRITE_APPROVE_SCOPE;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_WRITE_SCOPE;
import static io.meeds.mcp.server.util.McpToolUtils.toSnakeCase;

import java.net.URL;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.collections4.MapUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import org.exoplatform.commons.api.settings.ExoFeatureService;
import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.api.settings.data.Scope;
import org.exoplatform.container.PortalContainer;
import org.exoplatform.services.listener.ListenerService;

import io.meeds.mcp.server.listener.ToolListener;
import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.model.ToolDefinitionMethods;
import io.meeds.mcp.server.util.McpToolUtils;

import lombok.Setter;
import lombok.SneakyThrows;
import lombok.Synchronized;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class McpServerToolService {

  public static final String                SCOPE_PATTERN                 = "SCOPE_%s";

  public static final String                READ_SCOPE_AUTHORITY          = SCOPE_PATTERN.formatted(TOOL_READ_SCOPE);

  public static final String                WRITE_SCOPE_AUTHORITY         = SCOPE_PATTERN.formatted(TOOL_WRITE_SCOPE);

  public static final String                WRITE_APPROVE_SCOPE_AUTHORITY = SCOPE_PATTERN.formatted(TOOL_WRITE_APPROVE_SCOPE);

  private static final String               AI_TOOLS_JSON_PATH            = "ai-tool-definitions.json";

  private static final Context              AI_AGENT_CONTEXT              = Context.GLOBAL.id("AI_AGENT");

  private static final String               TOOLS_KEY                     = "AI_AGENT_TOOL_DEFINITIONS_v13";

  private static final Scope                TOOLS_SCOPE                   = Scope.APPLICATION.id(TOOLS_KEY);

  private static final String               MCP_SERVER_FEATURE            = "mcp.server";

  /**
   * Scope of the per-tool "disabled" flags, kept apart from the tool
   * definition blob: the blob is memoised per node, while these flags are read
   * from the setting store on every call, so that a switch-off holds on every
   * node at once. Keyed on the blob's own key, so that a new key starts with no
   * flag; only a forced reimport removes them with the blob.
   */
  private static final Scope                DISABLED_SCOPE                = Scope.APPLICATION.id("AI_AGENT_TOOL_DISABLED_"
                                                                                                 + TOOLS_KEY);

  @Autowired
  private PortalContainer                   container;

  @Autowired
  private SettingService                    settingService;

  @Autowired
  private ExoFeatureService                 featureService;

  @Autowired
  private McpInternalOAuthClientService     oAuthService;

  @Autowired
  private ListenerService                   listenerService;

  @Value("${meeds.mcp.tools.forceReimport:false}")
  @Setter
  private boolean                           forceReimport;

  private Boolean                           mcpEnabled;

  private List<ToolListener>                toolListeners                 = new CopyOnWriteArrayList<>();

  @Setter
  private Map<String, SimpleToolDefinition> toolDefinitions;

  public SimpleToolDefinition getToolDefinitionByMethodName(String methodName) {
    return this.getToolDefinitions().get(toSnakeCase(methodName));
  }

  public SimpleToolDefinition getToolDefinition(String toolName) {
    return this.getToolDefinitions().get(toolName);
  }

  public boolean isRequireApproval(String methodName, Authentication authentication) {
    SimpleToolDefinition toolDefinition = getToolDefinitionByMethodName(methodName);
    return toolDefinition != null
           && toolDefinition.isRequireApproval()
           && authentication.getAuthorities()
                            .stream()
                            .anyMatch(a -> WRITE_APPROVE_SCOPE_AUTHORITY.equals(a.getAuthority()));
  }

  /**
   * Tells whether an administrator switched a tool off. The flag is read from
   * the setting store on every call, past the node's memoised definitions, so
   * a switch-off or a switch-on made on another node holds here at once; a
   * tool with no stored flag takes the value of its definition. A flag that
   * can't be read counts as switched off.
   *
   * @param toolDefinition the tool definition
   * @return true when the tool is switched off, or when its flag can't be read
   */
  public boolean isToolDisabled(SimpleToolDefinition toolDefinition) {
    if (toolDefinition == null) {
      return false;
    }
    if (StringUtils.isBlank(toolDefinition.getName())) {
      return toolDefinition.isDisabled();
    }
    try {
      SettingValue<?> flag = readDisabledFlags().get(toolDefinition.getName());
      if (flag != null && flag.getValue() != null) {
        return Boolean.parseBoolean(flag.getValue().toString());
      }
      return toolDefinition.isDisabled();
    } catch (RuntimeException e) {
      log.warn("The 'disabled' flag of tool '{}' couldn't be read ({}): the tool is treated as switched off",
               toolDefinition.getName(),
               e.getMessage());
      log.debug("Disabled flag read failure", e);
      return true;
    }
  }

  /**
   * The names of every tool switched off, with the same rule as
   * {@link #isToolDisabled(SimpleToolDefinition)} and one read of the flags.
   *
   * @return the switched-off tool names, every known tool when the flags
   *         can't be read
   */
  @SuppressWarnings("rawtypes")
  public Set<String> getDisabledToolNames() {
    Map<String, SettingValue> flags;
    try {
      flags = readDisabledFlags();
    } catch (RuntimeException e) {
      log.warn("The 'disabled' flags couldn't be read ({}): every tool is treated as switched off", e.getMessage());
      return new HashSet<>(getToolDefinitions().keySet());
    }
    return getDisabledToolNames(flags);
  }

  /**
   * The names of every tool switched off, as {@link #getDisabledToolNames()}
   * reads them, for a caller that must not take a failed read for a switch-off,
   * such as an administration listing whose answer is sent back on a save.
   *
   * @return the switched-off tool names
   * @throws IllegalStateException when the flags can't be read
   */
  @SuppressWarnings("rawtypes")
  public Set<String> readDisabledToolNames() {
    Map<String, SettingValue> flags;
    try {
      flags = readDisabledFlags();
    } catch (RuntimeException e) {
      throw new IllegalStateException("The 'disabled' flags of the tools couldn't be read", e);
    }
    return getDisabledToolNames(flags);
  }

  @SuppressWarnings("rawtypes")
  private Set<String> getDisabledToolNames(Map<String, SettingValue> flags) {
    return getToolDefinitions().values().stream().filter(d -> {
      SettingValue flag = flags.get(d.getName());
      return flag != null && flag.getValue() != null ? Boolean.parseBoolean(flag.getValue().toString()) : d.isDisabled();
    }).map(SimpleToolDefinition::getName).collect(Collectors.toSet());
  }

  /**
   * Same check as {@link #isToolDisabled(SimpleToolDefinition)}, for a caller
   * holding only a name: an MCP tool name or the Java method name behind it,
   * tried in that order.
   *
   * @param toolOrMethodName the MCP tool name or its Java method name
   * @return true when the tool is known and switched off, false otherwise
   */
  public boolean isToolDisabled(String toolOrMethodName) {
    SimpleToolDefinition toolDefinition = getToolDefinitionByMethodName(toolOrMethodName);
    if (toolDefinition == null) {
      toolDefinition = getToolDefinition(toolOrMethodName);
    }
    return isToolDisabled(toolDefinition);
  }

  public boolean isAllowedTool(String toolOrMethodName, Authentication authentication) { // NOSONAR
    SimpleToolDefinition toolDefinition = getToolDefinitionByMethodName(toolOrMethodName);
    if (toolDefinition == null) {
      toolDefinition = getToolDefinition(toolOrMethodName);
    }
    if (toolDefinition == null) {
      log.warn("Tool with name '{}' wasn't found", toolOrMethodName);
      return false;
    } else {
      return isAllowedTool(toolDefinition, authentication);
    }
  }

  /**
   * Tells whether the authenticated caller may use one given tool. A tool an
   * administrator switched off is refused to every caller, the internal client
   * included.
   *
   * @param toolDefinition the tool being listed or called
   * @param authentication the current OAuth authentication
   * @return true when the caller may use the tool
   */
  public boolean isAllowedTool(SimpleToolDefinition toolDefinition, Authentication authentication) {
    return toolDefinition != null && !isToolDisabled(toolDefinition) && isScopeAllowedTool(toolDefinition, authentication);
  }

  /**
   * The scope half of {@link #isAllowedTool(SimpleToolDefinition, Authentication)}:
   * everything but the switched-off flag, so that a listing can memoise it
   * without freezing a flag another node may change.
   *
   * @param toolOrMethodName the MCP tool name or its Java method name
   * @param authentication   the current OAuth authentication
   * @return true when the caller's scopes allow the tool, false when the tool
   *         is unknown
   */
  boolean isScopeAllowedTool(String toolOrMethodName, Authentication authentication) {
    SimpleToolDefinition toolDefinition = getToolDefinitionByMethodName(toolOrMethodName);
    if (toolDefinition == null) {
      toolDefinition = getToolDefinition(toolOrMethodName);
    }
    return toolDefinition != null && isScopeAllowedTool(toolDefinition, authentication);
  }

  private boolean isScopeAllowedTool(SimpleToolDefinition toolDefinition, Authentication authentication) {
    // Verify that the call is internal call, else return Not Allowed
    if (!isMcpServerEnabled() && !oAuthService.getClientRegistrationId().equals(authentication.getName())) {
      return false;
    }
    boolean canRead = CollectionUtils.isNotEmpty(authentication.getAuthorities())
                      && authentication.getAuthorities()
                                       .stream()
                                       .anyMatch(a -> READ_SCOPE_AUTHORITY.equals(a.getAuthority()));
    boolean canWrite = CollectionUtils.isNotEmpty(authentication.getAuthorities())
                       && authentication.getAuthorities()
                                        .stream()
                                        .anyMatch(a -> WRITE_SCOPE_AUTHORITY.equals(a.getAuthority())
                                                       || WRITE_APPROVE_SCOPE_AUTHORITY.equals(a.getAuthority()));
    Boolean readOnlyTool = toolDefinition.getAnnotations() == null ? null : toolDefinition.getAnnotations().readOnlyHint();
    if (readOnlyTool == null) {
      readOnlyTool = !toolDefinition.isRequireApproval();
    }
    return (readOnlyTool && canRead) || (!readOnlyTool && canWrite);
  }

  public Map<String, SimpleToolDefinition> getToolDefinitions() {
    if (MapUtils.isEmpty(toolDefinitions)) {
      this.retrieveToolDefinitions();
    }
    return toolDefinitions;
  }

  @Synchronized
  public ToolDefinition updateToolDefinition(String toolName,
                                             String title,
                                             String description,
                                             String inputSchema,
                                             boolean requireApproval,
                                             boolean disabled) {
    log.info("Update AI Agent Tool '{}'", toolName);
    SimpleToolDefinition existingToolDefinition = this.getToolDefinition(toolName);
    existingToolDefinition.setTitle(title);
    existingToolDefinition.setDescription(description);
    existingToolDefinition.setInputSchema(inputSchema);
    existingToolDefinition.setRequireApproval(requireApproval);
    existingToolDefinition.setDisabled(disabled);
    settingService.set(AI_AGENT_CONTEXT, DISABLED_SCOPE, toolName, SettingValue.create(Boolean.toString(disabled)));
    this.saveToolsContent(McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(new ArrayList<>(toolDefinitions.values()))));
    toolListeners.forEach(l -> l.handleToolUpdate(toolName));
    listenerService.broadcast(EVENT_TOOL_UPDATED, toolName, existingToolDefinition);
    return existingToolDefinition;
  }

  public void addToolUpdateListener(ToolListener listener) {
    toolListeners.add(listener);
  }

  /**
   * Registers a listener that is notified before every other one, whatever
   * the order of registration: a cache that must be dropped before any
   * listener tells a client to read again.
   *
   * @param listener the listener to add
   */
  public void addToolUpdateListenerFirst(ToolListener listener) {
    toolListeners.add(0, listener);
  }

  public boolean isMcpServerEnabled() {
    if (mcpEnabled == null) {
      mcpEnabled = featureService.isActiveFeature(MCP_SERVER_FEATURE);
    }
    return mcpEnabled;
  }

  public void enableMcpServer() {
    featureService.saveActiveFeature(MCP_SERVER_FEATURE, true);
    mcpEnabled = null;
  }

  public void disableMcpServer() {
    featureService.saveActiveFeature(MCP_SERVER_FEATURE, false);
    mcpEnabled = null;
  }

  /**
   * Reads every "disabled" flag from the database, past the setting cache.
   *
   * @return the flags by tool name, empty when none is set
   * @throws IllegalStateException when the store answers nothing at all, which
   *                                 it never does: the guard is defensive
   */
  @SuppressWarnings("rawtypes")
  private Map<String, SettingValue> readDisabledFlags() {
    Map<String, SettingValue> flags = settingService.getSettingsByContextAndScope(AI_AGENT_CONTEXT.getName(),
                                                                                  AI_AGENT_CONTEXT.getId(),
                                                                                  DISABLED_SCOPE.getName(),
                                                                                  DISABLED_SCOPE.getId());
    if (flags == null) {
      throw new IllegalStateException("No answer from the setting store");
    }
    return flags;
  }

  @SneakyThrows
  private void retrieveToolDefinitions() {
    String toolsContent = getToolsContent();
    List<SimpleToolDefinition> savedDefinitions;
    if (!forceReimport && StringUtils.isNotBlank(toolsContent)) {
      savedDefinitions = McpToolUtils.fromJsonStringBase64(toolsContent)
                                     .tools()
                                     .stream()
                                     .toList();
    } else {
      savedDefinitions = Collections.emptyList();
      settingService.remove(AI_AGENT_CONTEXT, TOOLS_SCOPE);
      if (forceReimport) {
        settingService.remove(AI_AGENT_CONTEXT, DISABLED_SCOPE);
      }
      forceReimport = false;
    }
    Enumeration<URL> toolDefinitionResources = container.getPortalClassLoader().getResources(AI_TOOLS_JSON_PATH);
    List<SimpleToolDefinition> toolDefinitionList = Collections.list(toolDefinitionResources)
                                                               .stream()
                                                               .map(McpToolUtils::parseToolDefinitions)
                                                               .flatMap(Collection::stream)
                                                               .map(toolDefinition -> savedDefinitions.stream()
                                                                                                      .filter(t -> t.getName()
                                                                                                                    .equals(toolDefinition.getName()))
                                                                                                      .findFirst()
                                                                                                      .orElse(toolDefinition))
                                                               .toList();
    saveToolsContent(McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(toolDefinitionList)));
    toolDefinitions = toolDefinitionList.stream() // NOSONAR
                                        .collect(Collectors.toMap(ToolDefinition::name,
                                                                  Function.identity(),
                                                                  ObjectUtils::firstNonNull));
  }

  /**
   * Reads the persisted tool definitions from the database, past the setting
   * cache, which answers null on a failed read: a failure must not pass for
   * an absence, which removes the stored definitions and rewrites them from
   * the shipped files, administrator edits lost, on every node.
   *
   * @return the persisted tool definitions as a base64 JSON string, or null
   *         when none were persisted yet
   * @throws IllegalStateException when the store answers nothing at all,
   *                                 which it never does: the guard is
   *                                 defensive; a store failure passes
   *                                 through, and the next access to the
   *                                 definitions reads again
   */
  @SuppressWarnings("rawtypes")
  private String getToolsContent() {
    Map<String, SettingValue> settings = settingService.getSettingsByContextAndScope(AI_AGENT_CONTEXT.getName(),
                                                                                     AI_AGENT_CONTEXT.getId(),
                                                                                     TOOLS_SCOPE.getName(),
                                                                                     TOOLS_SCOPE.getId());
    if (settings == null) {
      throw new IllegalStateException("No answer from the setting store");
    }
    SettingValue settingValue = settings.get(TOOLS_KEY);
    return settingValue == null || settingValue.getValue() == null ? null : settingValue.getValue().toString();
  }

  private void saveToolsContent(String content) {
    settingService.set(AI_AGENT_CONTEXT,
                       TOOLS_SCOPE,
                       TOOLS_KEY,
                       SettingValue.create(content));
  }

}
