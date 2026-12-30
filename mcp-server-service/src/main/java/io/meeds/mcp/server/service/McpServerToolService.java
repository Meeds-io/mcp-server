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
import static io.meeds.mcp.server.util.McpToolUtils.MCP_SERVER_FEATURE;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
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
import io.meeds.mcp.server.model.ToolDefinitionsConflictException;
import io.meeds.mcp.server.model.ToolDefinitionsSnapshot;
import io.meeds.mcp.server.util.McpServerUtils;
import io.meeds.mcp.server.util.McpToolUtils;

import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import lombok.Setter;
import lombok.SneakyThrows;
import lombok.Synchronized;
import lombok.extern.slf4j.Slf4j;

/**
 * The MCP server's tools and their settings. Each server keeps a copy of the
 * stored tool definitions. At each read it compares that copy with the stored
 * value, through the setting cache, and builds it again when another server of
 * the cluster stored a change, so that every server lists and applies the same
 * definitions. The read that builds it again also tells the listeners of the
 * change, on its own thread: it may wait there until the MCP clients are told.
 */
@Service
@Slf4j
public class McpServerToolService {

  public static final String                SCOPE_PATTERN                 = "SCOPE_%s";

  public static final String                READ_SCOPE_AUTHORITY          = SCOPE_PATTERN.formatted(TOOL_READ_SCOPE);

  public static final String                WRITE_SCOPE_AUTHORITY         = SCOPE_PATTERN.formatted(TOOL_WRITE_SCOPE);

  public static final String                WRITE_APPROVE_SCOPE_AUTHORITY = SCOPE_PATTERN.formatted(TOOL_WRITE_APPROVE_SCOPE);

  private static final String               AI_TOOLS_JSON_PATH            = "ai-tool-definitions.json";

  private static final Context              AI_AGENT_CONTEXT              = Context.GLOBAL.id("AI_AGENT");

  /**
   * Key of the persisted tool definitions. A new key makes the next boot
   * re-import every shipped definition, description and input schema
   * included, and leaves the previous row unread: administrator edits made in
   * the AI tools admin are reset once. The per-tool "always ask" flags live
   * under their own scope and are kept.
   */
  private static final String               TOOLS_KEY                     = "AI_AGENT_TOOL_DEFINITIONS_v27";

  private static final Scope                TOOLS_SCOPE                   = Scope.APPLICATION.id(TOOLS_KEY);

  /**
   * Scope of the per-tool "always ask" flags, kept apart from the tool
   * definition blob: each node holds a copy of the blob, which it compares with
   * the stored one through the setting cache, while these flags are read from
   * the setting store, past that cache, on every call, so that an
   * administrator's change holds on every node of a cluster at once.
   */
  private static final Scope                ALWAYS_ASK_SCOPE              = Scope.APPLICATION.id("AI_AGENT_TOOL_ALWAYS_ASK");

  /**
   * Scope of the per-tool "disabled" flags, kept apart from the tool
   * definition blob for the same reason as {@link #ALWAYS_ASK_SCOPE}: these
   * flags are read from the setting store on every call, so that a switch-off
   * holds on every node at once, whatever the node's copy of the blob says.
   * Keyed on the blob's own key, so that a new key starts with no flag; only a
   * forced reimport removes them with the blob.
   */
  private static final Scope                DISABLED_SCOPE                = Scope.APPLICATION.id("AI_AGENT_TOOL_DISABLED_"
                                                                                                 + TOOLS_KEY);

  /**
   * How many times a save, or a start's import, reads the stored definitions
   * and tries to replace them before it gives up.
   */
  private static final int                  STORE_ATTEMPTS                = 5;

  @Autowired
  private PortalContainer                   container;

  @Autowired
  private SettingService                    settingService;

  @Autowired
  private ExoFeatureService                 featureService;

  @Autowired
  private ListenerService                   listenerService;

  @Autowired
  private McpServerAudienceService          audienceService;

  @Value("${meeds.mcp.tools.forceReimport:false}")
  @Setter
  private boolean                           forceReimport;

  private Boolean                           mcpEnabled;

  private List<ToolListener>                toolListeners                 = new CopyOnWriteArrayList<>();

  /**
   * The listeners added first, which {@code notifyToolRegistered} runs
   * again.
   */
  private final List<ToolListener>          firstToolListeners            = new CopyOnWriteArrayList<>();

  private final AtomicReference<ToolDefinitionsSnapshot> snapshot         = new AtomicReference<>();

  /**
   * Held while the definitions are imported, built from a stored value or
   * stored. No listener is called while it's held.
   */
  private final Object                      registryLock                  = new Object();

  /**
   * Held while the listeners are told of changed tools, so that changes are
   * notified one at a time. They run on the thread that saved the change, or
   * on the one that read a definition another server changed, which can be any
   * thread, the one of the server's asynchronous listeners included, and may
   * wait there for the MCP clients. Never taken while this server's definitions
   * are imported, built or stored.
   */
  private final Object                      notificationLock              = new Object();

  /**
   * @param methodName the Java method name implementing the tool
   * @return the tool definition registered under that method's snake-case
   *         name, or null when no such tool exists
   */
  public SimpleToolDefinition getToolDefinitionByMethodName(String methodName) {
    return this.getToolDefinitions().get(toSnakeCase(methodName));
  }

  /**
   * @param toolName the MCP tool name
   * @return the tool definition registered under that name, or null when no
   *         such tool exists
   */
  public SimpleToolDefinition getToolDefinition(String toolName) {
    return this.getToolDefinitions().get(toolName);
  }

  /**
   * Tells whether a tool call must be confirmed by the end user before it
   * runs. A tool marked as requiring approval only actually asks for one when
   * the caller holds the approval scope.
   *
   * @param methodName     the Java method name implementing the tool
   * @param authentication the current OAuth authentication
   * @return true when the call must be approved by the user first
   */
  public boolean isRequireApproval(String methodName, Authentication authentication) {
    return isApprovalGatedTool(methodName)
           && authentication.getAuthorities()
                            .stream()
                            .anyMatch(a -> WRITE_APPROVE_SCOPE_AUTHORITY.equals(a.getAuthority()));
  }

  /**
   * Tells whether a tool's definition asks for approval
   * ({@code require_approval}), whatever the caller's token holds: the flag
   * {@link #isRequireApproval(String, Authentication)} reads before it looks
   * at the token's scope.
   *
   * @param methodName the tool's Java method name
   * @return true when the tool is known and its definition asks for approval
   */
  public boolean isApprovalGatedTool(String methodName) {
    SimpleToolDefinition toolDefinition = getToolDefinitionByMethodName(methodName);
    return toolDefinition != null && toolDefinition.isRequireApproval();
  }

  /**
   * Tells whether the caller's token carries the scope under which the user is
   * asked to approve write tools.
   *
   * @param authentication the current OAuth authentication, may be null
   * @return true when the token holds {@code mcp.tools.writeWithApproval}
   */
  public boolean hasApprovalScope(Authentication authentication) {
    return authentication != null
           && CollectionUtils.isNotEmpty(authentication.getAuthorities())
           && authentication.getAuthorities()
                            .stream()
                            .anyMatch(a -> WRITE_APPROVE_SCOPE_AUTHORITY.equals(a.getAuthority()));
  }

  /**
   * Tells whether an administrator marked a tool "always ask": every call
   * needs the user's approval on a card, no standing approval ever covers it,
   * and a caller that can't be asked (a token without the approval scope, such
   * as an external MCP client's) is refused.
   * <p>
   * Read from the database on every call, never from a node-local memo nor
   * from the setting cache, whose {@code get} answers null on a read failure
   * exactly as for an absent flag. An absent flag means "not always ask"; a
   * read that fails means "always ask": no standing approval applies to a
   * tool whose policy can't be read.
   *
   * @param toolName the MCP tool name
   * @return true when the tool is marked "always ask", or when its flag can't
   *         be read
   */
  public boolean isAlwaysAsk(String toolName) {
    if (StringUtils.isBlank(toolName)) {
      return false;
    }
    Map<String, SettingValue> flags;
    try {
      flags = readAlwaysAskFlags();
    } catch (RuntimeException e) {
      log.warn("The 'always ask' flag of tool '{}' couldn't be read ({}): the tool is treated as always ask",
               toolName,
               e.getMessage());
      log.debug("Always ask flag read failure", e);
      return true;
    }
    SettingValue<?> settingValue = flags.get(toolName);
    return settingValue != null && settingValue.getValue() != null && Boolean.parseBoolean(settingValue.getValue().toString());
  }

  /**
   * @return the names of the tools marked "always ask", sorted
   * @throws IllegalStateException when the flags can't be read
   */
  public List<String> getAlwaysAskToolNames() {
    return readAlwaysAskFlags().entrySet()
                               .stream()
                               .filter(e -> e.getValue() != null
                                            && e.getValue().getValue() != null
                                            && Boolean.parseBoolean(e.getValue().getValue().toString()))
                               .map(Map.Entry::getKey)
                               .sorted()
                               .toList();
  }

  /**
   * Marks or unmarks a tool "always ask", see {@link #isAlwaysAsk(String)}.
   *
   * @param toolName  the MCP tool name, which must exist
   * @param alwaysAsk the new flag
   * @throws IllegalArgumentException when the tool doesn't exist
   */
  public void setAlwaysAsk(String toolName, boolean alwaysAsk) {
    if (getToolDefinition(toolName) == null) {
      throw new IllegalArgumentException("Tool with name '%s' not found".formatted(toolName));
    }
    log.info("Set AI Agent Tool '{}' always ask: {}", toolName, alwaysAsk);
    if (alwaysAsk) {
      settingService.set(AI_AGENT_CONTEXT, ALWAYS_ASK_SCOPE, toolName, SettingValue.create(Boolean.TRUE.toString()));
    } else {
      settingService.remove(AI_AGENT_CONTEXT, ALWAYS_ASK_SCOPE, toolName);
    }
  }

  /**
   * Tells whether an administrator switched a tool off. The flag is read from
   * the setting store on every call, past the node's copy of the definitions,
   * so a switch-off or a switch-on made on another node holds here at once; a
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

  /**
   * Same check as {@link #isAllowedTool(SimpleToolDefinition, Authentication)},
   * for a caller holding only a name: an MCP tool name or the Java method name
   * behind it, tried in that order.
   *
   * @param toolOrMethodName the MCP tool name or its Java method name
   * @param authentication   the current OAuth authentication
   * @return true when the caller may use the tool, false when the tool is
   *         unknown
   */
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
   * Tells whether the authenticated caller may execute, or even see, one given
   * tool: the MCP server must be globally on, and the token must carry a scope
   * matching the tool's read or write nature.
   * <p>
   * The per-user <em>audience</em> is deliberately not asked here. It is
   * enforced at the door — {@code McpServerOauthOpaqueTokenIntrospector}
   * refuses an out-of-audience subject — and only there, which is sufficient:
   * one filter chain covers every path under {@code /mcp}, every bearer token
   * is introspected on every request (nothing persists an authentication in
   * the HTTP session, and the introspector does not cache), and every MCP verb
   * — {@code initialize}, {@code tools/list}, {@code tools/call}, the SSE
   * stream, {@code DELETE} — is a handler that runs after that chain. There is
   * no in-JVM path to a tool callback that skips it, so a second audience check
   * here could only repeat a verdict already given, and asking it per user had
   * made the {@code tools/list} cache per user too.
   * <p>
   * A null authentication is refused first: it is not the internal client, and
   * the scope checks below dereference it.
   * <p>
   * A tool whose definition an administrator switched off is refused to every
   * caller, the internal client included.
   * <p>
   * The internal client is exempt from the global flag, as it has always been:
   * EVA calls its tools through the internal client-credentials grant, and
   * that must keep working while MCP is globally off — the flag says no
   * <em>external</em> client may connect, not that the in-product assistant
   * loses its tools. The exemption is recognized by the OAuth client that owns
   * the token
   * ({@link McpToolUtils#isInternalClientAuthentication(Authentication)}) and
   * not by the token subject, which is the user login on a user grant: a user
   * whose login happened to equal the internal client id used to be exempt
   * here, and is not any more.
   *
   * @param toolDefinition the tool being listed or called
   * @param authentication the current OAuth authentication, may be null
   * @return true when the caller may use the tool
   */
  public boolean isAllowedTool(SimpleToolDefinition toolDefinition, Authentication authentication) {
    return toolDefinition != null && !isToolDisabled(toolDefinition) && isScopeAllowedTool(toolDefinition, authentication);
  }

  /**
   * The scope half of {@link #isAllowedTool(SimpleToolDefinition, Authentication)}:
   * everything but the switched-off flag, so that a listing can memoise it
   * without freezing a flag another node may change. It reads this server's
   * copy of the definitions without comparing it with the stored one: the
   * listing compares it before this is asked, and a copy built again while the
   * listing is computed would drop the cached answers from under it.
   *
   * @param toolOrMethodName the MCP tool name or its Java method name
   * @param authentication   the current OAuth authentication, may be null
   * @return true when the caller's scopes allow the tool, false when the tool
   *         is unknown
   */
  boolean isScopeAllowedTool(String toolOrMethodName, Authentication authentication) {
    Map<String, SimpleToolDefinition> definitions = getLoadedSnapshot().definitions();
    SimpleToolDefinition toolDefinition = definitions.get(toSnakeCase(toolOrMethodName));
    if (toolDefinition == null) {
      toolDefinition = definitions.get(toolOrMethodName);
    }
    return toolDefinition != null && isScopeAllowedTool(toolDefinition, authentication);
  }

  private boolean isScopeAllowedTool(SimpleToolDefinition toolDefinition, Authentication authentication) {
    if (authentication == null) {
      return false;
    }
    // Verify that the call is internal call, else return Not Allowed
    if (!McpToolUtils.isInternalClientAuthentication(authentication) && !isMcpServerEnabled()) {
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

  /**
   * The definitions this server holds, built again from the stored value when
   * another server changed it. A change of a tool's title, description, input
   * schema, approval setting, switched-off state or annotations is notified to
   * the listeners, as a save on this server is.
   *
   * @return every known tool definition by name, importing them from the
   *         classpath on first access
   */
  public Map<String, SimpleToolDefinition> getToolDefinitions() {
    return getUpToDateSnapshot().definitions();
  }

  /**
   * Sets the definitions this server holds. The next read that finds a stored
   * value builds them again from it.
   *
   * @param definitions the definitions by tool name, null to import them again
   *          at the next read
   */
  public void setToolDefinitions(Map<String, SimpleToolDefinition> definitions) {
    snapshot.set(definitions == null ? null : new ToolDefinitionsSnapshot(definitions, Collections.emptyList(), null));
  }

  /**
   * Stores new values for one tool and notifies listeners so that a running
   * instance picks the change up without a restart. The values are applied to
   * the stored definitions, read past the setting cache, and the result is
   * stored only while these are unchanged, so that a save changes only the tool
   * saved, whichever server of a cluster saved the others: the stored
   * definitions of the tools this server doesn't have are stored back. A
   * stored value that can't be read is replaced by this server's definitions
   * with the change. The listeners are also told of the tools that another
   * server changed since this one last read them.
   * <p>
   * An input schema the MCP server can't register is refused before anything is
   * written. The switched-off flag is written before the definition for a
   * switch-off, and after it for a switch-on.
   * <p>
   * No transaction may be active on the calling thread, see
   * {@link SettingService#replace}.
   *
   * @param toolName        the MCP tool name
   * @param title           the new title
   * @param description     the new description shown to the LLM
   * @param inputSchema     the new JSON input schema
   * @param requireApproval whether calls must be approved by the end user
   * @param disabled        whether the tool is withdrawn from the server
   * @return the updated tool definition
   * @throws NullPointerException when no tool has that name
   * @throws IllegalArgumentException when the MCP server can't register a tool
   *           with that input schema: null, not a JSON object or not a valid
   *           JSON Schema. Nothing is written.
   * @throws ToolDefinitionsConflictException when the stored definitions
   *           changed at every attempt to store them. As after any failure to
   *           store them, a switch-off is already written: the tool stays
   *           switched off.
   */
  @Synchronized
  public ToolDefinition updateToolDefinition(String toolName,
                                             String title,
                                             String description,
                                             String inputSchema,
                                             boolean requireApproval,
                                             boolean disabled) {
    log.info("Update AI Agent Tool '{}'", toolName);
    ToolDefinitionsSnapshot previous;
    ToolDefinitionsSnapshot updated;
    synchronized (registryLock) {
      previous = getLoadedSnapshot();
      Objects.requireNonNull(previous.definitions().get(toolName), () -> "Tool with name '%s' not found".formatted(toolName));
      McpServerUtils.checkInputSchema(toolName, inputSchema);
      if (disabled) {
        saveDisabledFlag(toolName, true);
      }
      Consumer<SimpleToolDefinition> update =
                                            definition -> applyUpdate(definition,
                                                                      title,
                                                                      description,
                                                                      inputSchema,
                                                                      requireApproval,
                                                                      disabled);
      updated = storeToolUpdate(previous, toolName, update);
      if (!disabled) {
        saveDisabledFlag(toolName, false);
      }
      snapshot.set(updated);
    }
    List<String> toolNames = new ArrayList<>(getChangedToolNames(previous, updated));
    toolNames.remove(toolName);
    toolNames.add(toolName);
    notifyToolUpdates(toolNames);
    return updated.definitions().get(toolName);
  }

  /**
   * Registers a listener notified whenever a tool definition changes. It runs
   * on the thread that saved the change, or on the one that read a definition
   * another server changed, which can be any thread, the one of the server's
   * asynchronous listeners included. It is told of one change at a time, and
   * may wait there for the MCP clients. A listener must not save a tool: it
   * would wait for the lock of a save, which can itself wait for the running
   * notifications.
   *
   * @param listener the listener to add
   */
  public void addToolUpdateListener(ToolListener listener) {
    toolListeners.add(listener);
  }

  /**
   * Registers a listener that is notified before every other one, whatever
   * the order of registration: a cache that must be dropped before any
   * listener tells a client to read again. {@code notifyToolRegistered}
   * runs it a second time. As any listener, it must not save a tool.
   *
   * @param listener the listener to add
   */
  public void addToolUpdateListenerFirst(ToolListener listener) {
    toolListeners.add(0, listener);
    firstToolListeners.add(listener);
  }

  /**
   * Runs again the listeners added with
   * {@link #addToolUpdateListenerFirst(ToolListener)}, for the listener that
   * registers a changed tool on the MCP server: once it is registered and
   * before the clients are told, since what was cached while it was being
   * registered may still hold the former tool.
   *
   * @param toolName the registered tool
   */
  void notifyToolRegistered(String toolName) {
    firstToolListeners.forEach(listener -> listener.handleToolUpdate(toolName));
  }

  /**
   * @return true when the MCP server is globally switched on. This is the
   *         instance-wide on/off flag only: it says nothing about whether a
   *         given user belongs to the MCP audience — ask
   *         {@link #isMcpServerEnabledForUser(String)} for that.
   */
  public boolean isMcpServerEnabled() {
    if (mcpEnabled == null) {
      mcpEnabled = featureService.isActiveFeature(MCP_SERVER_FEATURE);
    }
    return mcpEnabled;
  }

  /**
   * Answers the per-user MCP question — is MCP globally on <em>and</em> is
   * this user in its audience? — for the places that ask it: the door
   * ({@code McpServerOauthOpaqueTokenIntrospector}) and the token endpoint
   * ({@code McpServerOAuthAccessTokenAudienceProvider}). Both ask this one
   * method so that they cannot drift apart.
   * <p>
   * Both halves are asked of this service's own collaborators, deliberately
   * not of {@code ExoFeatureService.isFeatureActiveForUser}. That API resolves
   * the audience through whatever {@code FeaturePlugin} is registered under
   * the feature name, and on a registry miss {@code ExoFeatureServiceImpl}
   * falls back to the {@code exo.feature.mcp.server.permissions} property,
   * which is unset on nearly every deployment and then reads as
   * <em>everybody</em>. A miss would open the gate rather than close it, and
   * an enforcement point must not fail open.
   * <p>
   * No {@code FeaturePlugin} is registered for {@code mcp.server} at all: the
   * one this addon once shipped answered a question nobody asked and was
   * removed. The consequence to know is that a future caller of
   * {@code ExoFeatureService.isFeatureActiveForUser("mcp.server", user)} would
   * get that property fallback — <em>everybody</em> on a deployment that never
   * set the property, whatever audience an administrator saved. Nothing calls
   * it today; do not reintroduce it as a shortcut for this method.
   * <p>
   * The global flag is read through {@code ExoFeatureService.isActiveFeature}
   * and not through {@link #isMcpServerEnabled()}, whose node-local memo would
   * make the gate staler than the audience across a cluster. Neither half is
   * memoised: the answer depends on the user and on an audience an
   * administrator may change at any moment, and on a security input a stale
   * <em>wide</em> answer is a hole rather than an inconvenience.
   *
   * @param username the platform login of the end user, may be null or blank
   * @return true when that user may use the MCP server; false when the flag is
   *         off, when the user is outside the audience, or when no user was
   *         given
   */
  public boolean isMcpServerEnabledForUser(String username) {
    return StringUtils.isNotBlank(username)
           && featureService.isActiveFeature(MCP_SERVER_FEATURE)
           && audienceService.isUserInAudience(username);
  }

  /**
   * Switches the MCP server on instance-wide and drops the memoised flag so
   * the change is visible on the next request.
   */
  public void enableMcpServer() {
    featureService.saveActiveFeature(MCP_SERVER_FEATURE, true);
    mcpEnabled = null;
  }

  /**
   * Switches the MCP server off instance-wide and drops the memoised flag so
   * the change is visible on the next request.
   */
  public void disableMcpServer() {
    featureService.saveActiveFeature(MCP_SERVER_FEATURE, false);
    mcpEnabled = null;
  }

  /**
   * Reads every "always ask" flag from the database, past the setting cache,
   * so that a failure is an exception rather than an absent value.
   *
   * @return the flags by tool name, empty when none is set
   * @throws IllegalStateException when the store answers nothing at all
   */
  @SuppressWarnings("rawtypes")
  private Map<String, SettingValue> readAlwaysAskFlags() {
    Map<String, SettingValue> flags = settingService.getSettingsByContextAndScope(AI_AGENT_CONTEXT.getName(),
                                                                                  AI_AGENT_CONTEXT.getId(),
                                                                                  ALWAYS_ASK_SCOPE.getName(),
                                                                                  ALWAYS_ASK_SCOPE.getId());
    if (flags == null) {
      throw new IllegalStateException("No answer from the setting store");
    }
    return flags;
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

  /**
   * @return this server's definitions, imported from the classpath on first
   *         access
   */
  private ToolDefinitionsSnapshot getLoadedSnapshot() {
    ToolDefinitionsSnapshot current = snapshot.get();
    if (current == null || MapUtils.isEmpty(current.definitions())) {
      synchronized (registryLock) {
        current = snapshot.get();
        if (current == null || MapUtils.isEmpty(current.definitions())) {
          retrieveToolDefinitions();
          current = snapshot.get();
        }
      }
    }
    return current;
  }

  /**
   * @return this server's definitions, built again when the stored value is no
   *         longer the one they were built from. They are kept when no value is
   *         stored or when it can't be read.
   */
  private ToolDefinitionsSnapshot getUpToDateSnapshot() {
    ToolDefinitionsSnapshot current = getLoadedSnapshot();
    String content = readCachedToolsContent();
    if (content == current.storedContent() || StringUtils.isBlank(content)) { // NOSONAR the cache answers the same instance
      return current;
    }
    if (content.equals(current.storedContent())) {
      // The next read finds this same instance and compares no text
      snapshot.compareAndSet(current, current.withStoredContent(content));
      return current;
    }
    return reloadToolDefinitions();
  }

  /**
   * Builds this server's definitions again from the stored value, one thread at
   * a time, stores nothing, then notifies the listeners of the tools that
   * changed, once the new definitions are the ones any reader gets.
   *
   * @return this server's definitions
   */
  private ToolDefinitionsSnapshot reloadToolDefinitions() {
    ToolDefinitionsSnapshot previous;
    ToolDefinitionsSnapshot reloaded;
    synchronized (registryLock) {
      previous = getLoadedSnapshot();
      // Read again: another thread may have built them while this one waited
      String content = readCachedToolsContent();
      if (StringUtils.isBlank(content) || content.equals(previous.storedContent())) {
        return previous;
      }
      try {
        reloaded = buildSnapshot(previous, content);
      } catch (Exception e) { // NOSONAR the parser throws checked exceptions it doesn't declare
        log.warn("The stored tool definitions can't be read ({}): this server keeps its own until the stored value changes",
                 e.getClass().getSimpleName());
        log.debug("Stored tool definitions read failure", e);
        reloaded = previous.withStoredContent(content);
      }
      snapshot.set(reloaded);
    }
    notifyToolUpdates(getChangedToolNames(previous, reloaded));
    return reloaded;
  }

  /**
   * Applies a change of one tool to the stored definitions and stores the
   * result while these are unchanged, reading them again when another server
   * stored meanwhile.
   *
   * @param current this server's definitions
   * @param toolName a tool of these definitions
   * @param update the change of that tool's definition
   * @return the definitions stored
   */
  private ToolDefinitionsSnapshot storeToolUpdate(ToolDefinitionsSnapshot current,
                                                  String toolName,
                                                  Consumer<SimpleToolDefinition> update) {
    for (int attempt = 0; attempt < STORE_ATTEMPTS; attempt++) {
      String storedContent = getToolsContent();
      ToolDefinitionsSnapshot stored = buildSnapshotToSave(current, storedContent);
      update.accept(stored.definitions().get(toolName));
      String content = toToolsContent(stored.definitions().values(), stored.leftOutSavedDefinitions());
      if (replaceToolsContent(storedContent, content)) {
        return stored.withStoredContent(content);
      }
    }
    String message = "The tool definitions kept changing while tool '%s' was saved, save it again";
    throw new ToolDefinitionsConflictException(message.formatted(toolName));
  }

  /**
   * @return the definitions a save applies its change to: the stored ones, or
   *         this server's when the stored value can't be read, which the save
   *         then replaces
   */
  private ToolDefinitionsSnapshot buildSnapshotToSave(ToolDefinitionsSnapshot current, String content) {
    try {
      return buildSnapshot(current, content);
    } catch (Exception e) { // NOSONAR the parser throws checked exceptions it doesn't declare
      log.warn("The stored tool definitions can't be read ({}): the save replaces them with this server's",
               e.getClass().getSimpleName());
      return buildSnapshot(current, null);
    }
  }

  /**
   * @param current this server's definitions, which give the tools of the
   *          registry and their shipped fields
   * @param content the stored value, or null when none is stored
   * @return new definitions, of new objects, for the tools of the current ones,
   *         each with its stored values; a tool the value lacks keeps its
   *         current ones. The stored definitions of other tools are held beside
   *         them, to be stored back.
   */
  private ToolDefinitionsSnapshot buildSnapshot(ToolDefinitionsSnapshot current, String content) {
    boolean hasContent = StringUtils.isNotBlank(content);
    List<SimpleToolDefinition> savedDefinitions = parseSavedDefinitions(content);
    Map<String, SimpleToolDefinition> savedByName = savedDefinitions.stream()
                                                                    .collect(Collectors.toMap(SimpleToolDefinition::getName,
                                                                                              Function.identity(),
                                                                                              ObjectUtils::firstNonNull));
    Map<String, SimpleToolDefinition> definitions = new LinkedHashMap<>();
    current.definitions().forEach((name, definition) -> {
      SimpleToolDefinition saved = savedByName.get(name);
      definitions.put(name, saved == null ? new SimpleToolDefinition(definition) : withShippedAddonFields(saved, definition));
    });
    List<SimpleToolDefinition> leftOutSavedDefinitions = current.leftOutSavedDefinitions();
    if (hasContent) {
      leftOutSavedDefinitions = savedDefinitions.stream()
                                                .filter(saved -> !definitions.containsKey(saved.getName()))
                                                .toList();
    }
    return new ToolDefinitionsSnapshot(definitions, leftOutSavedDefinitions, content);
  }

  /**
   * Applies an administrator's values to a definition no reader holds yet.
   */
  private void applyUpdate(SimpleToolDefinition toolDefinition,
                           String title,
                           String description,
                           String inputSchema,
                           boolean requireApproval,
                           boolean disabled) {
    toolDefinition.setTitle(title);
    toolDefinition.setDescription(description);
    toolDefinition.setInputSchema(inputSchema);
    toolDefinition.setRequireApproval(requireApproval);
    toolDefinition.setDisabled(disabled);
    ToolAnnotations annotations = toolDefinition.getAnnotations();
    if (annotations == null) {
      toolDefinition.setAnnotations(new ToolAnnotations(title, null, null, null, null, null));
    } else {
      toolDefinition.setAnnotations(new ToolAnnotations(title,
                                                        annotations.readOnlyHint(),
                                                        annotations.destructiveHint(),
                                                        annotations.idempotentHint(),
                                                        annotations.openWorldHint(),
                                                        annotations.returnDirect()));
    }
  }

  /**
   * @return the tools of the updated definitions whose title, description,
   *         input schema, approval setting, switched-off state or annotations
   *         differ from the previous ones
   */
  private static List<String> getChangedToolNames(ToolDefinitionsSnapshot previous, ToolDefinitionsSnapshot updated) {
    return updated.definitions()
                  .entrySet()
                  .stream()
                  .filter(entry -> isChanged(previous.definitions().get(entry.getKey()), entry.getValue()))
                  .map(Map.Entry::getKey)
                  .toList();
  }

  private static boolean isChanged(SimpleToolDefinition previous, SimpleToolDefinition updated) {
    return !Objects.equals(previous.getTitle(), updated.getTitle())
           || !Objects.equals(previous.getDescription(), updated.getDescription())
           || !Objects.equals(previous.getInputSchema(), updated.getInputSchema())
           || previous.isRequireApproval() != updated.isRequireApproval()
           || previous.isDisabled() != updated.isDisabled()
           || !Objects.equals(previous.getAnnotations(), updated.getAnnotations());
  }

  /**
   * Tells the listeners that tools changed, one change at a time: the
   * definition is the one this server holds when its turn comes, so that the
   * last notification of a tool gives its newest definition. A listener that
   * fails is logged and the others are told.
   *
   * @param toolNames the changed tools
   */
  private void notifyToolUpdates(List<String> toolNames) {
    if (toolNames.isEmpty()) {
      return;
    }
    synchronized (notificationLock) {
      toolNames.forEach(toolName -> {
        toolListeners.forEach(listener -> runLogged(toolName, () -> listener.handleToolUpdate(toolName)));
        SimpleToolDefinition definition = snapshot.get().definitions().get(toolName);
        runLogged(toolName, () -> listenerService.broadcast(EVENT_TOOL_UPDATED, toolName, definition));
      });
    }
  }

  private void runLogged(String toolName, Runnable notification) {
    try {
      notification.run();
    } catch (Exception e) { // NOSONAR a tool listener may throw a checked exception it doesn't declare
      log.warn("The change of tool '{}' couldn't be applied by a listener", toolName, e);
    }
  }

  /**
   * Builds the tool registry: every {@code ai-tool-definitions.json} on the
   * portal classpath, each entry overridden by its persisted version when one
   * exists, then stored back as the new reference set when it differs from the
   * stored one. It is stored only while the stored value is the one read: a
   * server that stored meanwhile is never overwritten, its value is read again
   * and taken. A tool its file declares with a key this server does not know is
   * left out of the registry, and its saved definition is persisted back
   * unchanged, so the administrator's values return with the tool once the key
   * is known; the saved definitions of the other tools this server doesn't have
   * are dropped. A stored value that can't be read stops the import, so that no
   * tool is served without its administrator's values: a server can't start on
   * such a value; it starts once a running server has replaced it, or with a
   * forced reimport.
   */
  @SneakyThrows
  private void retrieveToolDefinitions() {
    String storedContent = getToolsContent();
    boolean reimport = forceReimport;
    if (reimport) {
      settingService.remove(AI_AGENT_CONTEXT, DISABLED_SCOPE);
      forceReimport = false;
    }
    Enumeration<URL> toolDefinitionResources = container.getPortalClassLoader().getResources(AI_TOOLS_JSON_PATH);
    Set<String> unknownKeyToolNames = new HashSet<>();
    List<SimpleToolDefinition> shippedDefinitions = Collections.list(toolDefinitionResources)
                                                               .stream()
                                                               .map(url -> McpToolUtils.parseToolDefinitions(url,
                                                                                                             unknownKeyToolNames))
                                                               .flatMap(Collection::stream)
                                                               .toList();
    ToolDefinitionsSnapshot imported = importToolDefinitions(shippedDefinitions,
                                                             unknownKeyToolNames,
                                                             reimport ? null : storedContent);
    try {
      boolean stored = false;
      for (int attempt = 0; !stored && attempt < STORE_ATTEMPTS; attempt++) {
        if (attempt > 0) {
          storedContent = getToolsContent();
          imported = importToolDefinitions(shippedDefinitions, unknownKeyToolNames, reimport ? null : storedContent);
        }
        stored = imported.storedContent().equals(storedContent)
                 || replaceToolsContent(storedContent, imported.storedContent());
      }
      if (!stored) {
        if (reimport) {
          log.warn("The tool definitions aren't reimported: other servers changed the stored ones at each of the {} tries, so they're merged with them",
                   STORE_ATTEMPTS);
        }
        storedContent = getToolsContent();
        imported = importToolDefinitions(shippedDefinitions, unknownKeyToolNames, storedContent);
        imported = imported.withStoredContent(storedContent);
      }
    } catch (RuntimeException e) {
      log.warn("The tool definitions couldn't be stored at their import: they're used as imported", e);
      imported = imported.withStoredContent(storedContent);
    }
    snapshot.set(imported);
  }

  /**
   * @param shippedDefinitions the definitions of the add-ons' files. The icon
   *          and the space scope are the add-on's, not the administrator's: they
   *          are always taken from these, so a booted instance applies a changed
   *          one at its next restart.
   * @param leftOutToolNames the tools left out of the registry for a key this
   *          server does not know, whose saved definitions are kept
   * @param storedContent the stored value, or null to take the shipped
   *          definitions alone
   * @return the registry's definitions, each with its stored values, and the
   *         value to store for them
   */
  private ToolDefinitionsSnapshot importToolDefinitions(List<SimpleToolDefinition> shippedDefinitions,
                                                        Set<String> leftOutToolNames,
                                                        String storedContent) {
    List<SimpleToolDefinition> savedDefinitions = parseSavedDefinitions(storedContent);
    List<SimpleToolDefinition> toolDefinitionList = shippedDefinitions.stream()
                                                                      .map(shipped -> withSavedValues(shipped, savedDefinitions))
                                                                      .toList();
    Set<String> loadedToolNames = toolDefinitionList.stream().map(SimpleToolDefinition::getName).collect(Collectors.toSet());
    List<SimpleToolDefinition> leftOutSavedDefinitions = savedDefinitions.stream()
                                                                         .filter(saved -> leftOutToolNames.contains(saved.getName())
                                                                             && !loadedToolNames.contains(saved.getName()))
                                                                         .toList();
    Map<String, SimpleToolDefinition> definitions = toolDefinitionList.stream()
                                                                      .collect(Collectors.toMap(ToolDefinition::name,
                                                                                                Function.identity(),
                                                                                                ObjectUtils::firstNonNull,
                                                                                                LinkedHashMap::new));
    return new ToolDefinitionsSnapshot(definitions,
                                       leftOutSavedDefinitions,
                                       toToolsContent(definitions.values(), leftOutSavedDefinitions));
  }

  /**
   * @param content the stored value, or null when none is stored
   * @return the definitions it holds, none when it is blank
   */
  private static List<SimpleToolDefinition> parseSavedDefinitions(String content) {
    ToolDefinitionMethods saved = McpToolUtils.fromJsonStringBase64(content);
    return saved == null ? Collections.emptyList() : saved.tools();
  }

  private SimpleToolDefinition withSavedValues(SimpleToolDefinition shippedDefinition,
                                               List<SimpleToolDefinition> savedDefinitions) {
    return savedDefinitions.stream()
                           .filter(saved -> saved.getName().equals(shippedDefinition.getName()))
                           .findFirst()
                           .map(saved -> withShippedAddonFields(saved, shippedDefinition))
                           .orElse(shippedDefinition);
  }

  /**
   * @param registeredDefinitions the definitions of the registry
   * @param leftOutSavedDefinitions the saved definitions of tools that aren't
   *          in it, kept as they are
   * @return the value to persist: the registry's definitions, followed by the
   *         left-out ones, as a base64 JSON string
   */
  private static String toToolsContent(Collection<SimpleToolDefinition> registeredDefinitions,
                                       List<SimpleToolDefinition> leftOutSavedDefinitions) {
    List<SimpleToolDefinition> definitions = new ArrayList<>(registeredDefinitions);
    definitions.addAll(leftOutSavedDefinitions);
    return McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(definitions));
  }

  /**
   * Gives a persisted definition the icon, the space scope and the
   * {@code readOnlyHint} of its shipped file, keeping every value the
   * administrator may have edited. The hint tells a read from a write for a
   * call limited to a space, which is checked against the shipped space scope,
   * so both come from the same file. A space scope or a hint the file no
   * longer declares is dropped from the persisted copy too.
   *
   * @param savedDefinition   the persisted definition
   * @param shippedDefinition the definition read from the add-on's file
   * @return the persisted definition, with the shipped icon, space scope and
   *         read-only hint
   */
  private SimpleToolDefinition withShippedAddonFields(SimpleToolDefinition savedDefinition,
                                                      SimpleToolDefinition shippedDefinition) {
    savedDefinition.setIcon(shippedDefinition.getIcon());
    savedDefinition.setSpaceScope(shippedDefinition.getSpaceScope());
    savedDefinition.setAnnotations(withReadOnlyHint(savedDefinition.getAnnotations(),
                                                    shippedDefinition.getAnnotations() == null ? null :
                                                                                               shippedDefinition.getAnnotations()
                                                                                                                .readOnlyHint()));
    return savedDefinition;
  }

  /**
   * @param annotations  the persisted annotations, may be null
   * @param readOnlyHint the shipped read-only hint, may be null
   * @return the annotations with that hint, the others kept; null when there
   *         are none and the hint is null
   */
  private static ToolAnnotations withReadOnlyHint(ToolAnnotations annotations, Boolean readOnlyHint) {
    if (annotations == null) {
      return readOnlyHint == null ? null : new ToolAnnotations(null, readOnlyHint, null, null, null, null);
    }
    return new ToolAnnotations(annotations.title(),
                               readOnlyHint,
                               annotations.destructiveHint(),
                               annotations.idempotentHint(),
                               annotations.openWorldHint(),
                               annotations.returnDirect());
  }

  /**
   * Reads the persisted tool definitions from the database, past the setting
   * cache, which answers null on a failed read: a failure must not pass for
   * an absence, which would give this server the shipped definitions instead
   * of the administrator's.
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

  /**
   * @return the persisted tool definitions as the setting cache holds them, as
   *         a base64 JSON string, or null when none is stored or the read
   *         failed
   */
  private String readCachedToolsContent() {
    SettingValue<?> settingValue = settingService.get(AI_AGENT_CONTEXT, TOOLS_SCOPE, TOOLS_KEY);
    return settingValue == null || settingValue.getValue() == null ? null : settingValue.getValue().toString();
  }

  /**
   * Persists the tool definitions only while the stored value is the expected
   * one.
   *
   * @param expectedContent the value read, or null when none was stored
   * @param content the whole set as a base64 JSON string
   * @return true when the set was stored
   */
  private boolean replaceToolsContent(String expectedContent, String content) {
    SettingValue<String> value = SettingValue.create(content);
    if (expectedContent == null) {
      return settingService.setIfAbsent(AI_AGENT_CONTEXT, TOOLS_SCOPE, TOOLS_KEY, value);
    }
    return settingService.replace(AI_AGENT_CONTEXT, TOOLS_SCOPE, TOOLS_KEY, SettingValue.create(expectedContent), value);
  }

  private void saveDisabledFlag(String toolName, boolean disabled) {
    settingService.set(AI_AGENT_CONTEXT, DISABLED_SCOPE, toolName, SettingValue.create(Boolean.toString(disabled)));
  }

}
