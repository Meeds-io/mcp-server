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

import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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

import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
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

  /**
   * The file an add-on ships beside its {@code ai-tool-definitions.json} to
   * list, per tool, the digests of the definitions its shipped one replaces.
   */
  private static final String               AI_TOOL_UPGRADES_JSON_PATH    = "ai-tool-definition-upgrades.json";

  private static final String               REQUIRED_APPROVAL_MESSAGE     =
                                                                    "The approval of tool '%s' can't be switched off: its add-on keeps the tool approval-gated";

  private static final Context              AI_AGENT_CONTEXT              = Context.GLOBAL.id("AI_AGENT");

  /**
   * Key of the persisted tool definitions. A new key makes the next boot
   * re-import every shipped definition, description and input schema
   * included, and leaves the previous row unread: administrator edits made in
   * the AI tools admin are reset once. The per-tool "always ask" flags live
   * under their own scope and are kept.
   */
  private static final String               TOOLS_KEY                     = "AI_AGENT_TOOL_DEFINITIONS_v26";

  private static final Scope                TOOLS_SCOPE                   = Scope.APPLICATION.id(TOOLS_KEY);

  /**
   * Scope of the per-tool "always ask" flags, kept apart from the tool
   * definition blob: the blob is memoised per node, while these flags are read
   * from the setting store on every call so that an administrator's change
   * holds on every node of a cluster at once.
   */
  private static final Scope                ALWAYS_ASK_SCOPE              = Scope.APPLICATION.id("AI_AGENT_TOOL_ALWAYS_ASK");

  /**
   * Scope of the per-tool "disabled" flags, kept apart from the tool
   * definition blob for the same reason as {@link #ALWAYS_ASK_SCOPE}: the blob
   * is memoised per node, while these flags are read from the setting store on
   * every call, so that a switch-off holds on every node at once. Keyed on the
   * blob's own key, so that a new key starts with no flag; only a forced
   * reimport removes them with the blob.
   */
  private static final Scope                DISABLED_SCOPE                = Scope.APPLICATION.id("AI_AGENT_TOOL_DISABLED_"
                                                                                                 + TOOLS_KEY);

  /**
   * Scope of a user's per-tool « Never » entries, stored in that user's own
   * settings ({@code Context.USER}). Not keyed on {@link #TOOLS_KEY}: a new
   * definitions key resets the administrators' edits, never a user's choice.
   */
  private static final Scope                NEVER_SCOPE                   = Scope.APPLICATION.id("AI_AGENT_TOOL_NEVER");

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

  @Setter
  private Map<String, SimpleToolDefinition> toolDefinitions;

  private List<SimpleToolDefinition>        leftOutSavedDefinitions       = Collections.emptyList();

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
   * the caller holds the approval scope. Apart from this method, a call from
   * an outside AI app to a tool that declares {@code approval_outside_chat}
   * waits for an approval whatever its write scope (see
   * {@link #isApprovalOutsideChatTool(String)}).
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
   * Tells whether a call of the tool from an outside AI app, which carries no
   * chat conversation, waits for its user's approval on the platform
   * ({@code approval_outside_chat}, owned by the tool's add-on).
   *
   * @param methodName the tool's Java method name
   * @return true when the tool is known and its definition declares it
   */
  public boolean isApprovalOutsideChatTool(String methodName) {
    SimpleToolDefinition toolDefinition = getToolDefinitionByMethodName(methodName);
    return toolDefinition != null && toolDefinition.isApprovalOutsideChat();
  }

  /**
   * Tells whether a tool may change something: any tool but one whose
   * definition says it only reads and asks for no approval. A tool that is
   * unknown, or that doesn't say, is answered as one that writes.
   *
   * @param methodName the tool's Java method name
   * @return false only when the tool is known to read
   */
  public boolean isWriteTool(String methodName) {
    SimpleToolDefinition toolDefinition = getToolDefinitionByMethodName(methodName);
    return toolDefinition == null
           || toolDefinition.isRequireApproval()
           || toolDefinition.getAnnotations() == null
           || !Boolean.TRUE.equals(toolDefinition.getAnnotations().readOnlyHint());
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
   * Tells whether a tool is marked "always ask", by the add-on that ships it
   * ({@link #isShippedAlwaysAsk(String)}) or by an administrator: every call
   * needs the user's approval on a card, no standing approval ever covers it,
   * and a caller that can't be asked (a token without the approval scope, such
   * as an external MCP client's) is refused, unless the call waits for its
   * approval on the platform (see {@link #isApprovalOutsideChatTool(String)}).
   * <p>
   * The administrator's flag is read from the database on every call, never from a node-local memo nor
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
    if (isShippedAlwaysAsk(toolName)) {
      return true;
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
   * Tells whether the add-on that ships a tool marks it "always ask" in its
   * definition ({@code always_ask}): no administrator removes that mark.
   *
   * @param toolName the MCP tool name
   * @return true when the tool is known and its shipped definition marks it
   */
  public boolean isShippedAlwaysAsk(String toolName) {
    SimpleToolDefinition toolDefinition = StringUtils.isBlank(toolName) ? null : getToolDefinition(toolName);
    return toolDefinition != null && toolDefinition.isAlwaysAsk();
  }

  /**
   * Tells which list argument of a tool holds the items the user accepts one by
   * one, as the add-on that ships it says in its definition
   * ({@code items_argument}).
   *
   * @param toolName the MCP tool name
   * @return the argument name, or null when a call is approved as a whole
   */
  public String getItemsArgument(String toolName) {
    SimpleToolDefinition toolDefinition = StringUtils.isBlank(toolName) ? null : getToolDefinition(toolName);
    return toolDefinition == null ? null : StringUtils.trimToNull(toolDefinition.getItemsArgument());
  }

  /**
   * Tells which arguments of a tool are texts the user may change on the card,
   * as the add-on that ships it says in its definition
   * ({@code text_arguments}).
   *
   * @param toolName the MCP tool name
   * @return the format of each argument by its name, empty when the card is
   *         approved as it is
   */
  public Map<String, String> getTextArguments(String toolName) {
    SimpleToolDefinition toolDefinition = StringUtils.isBlank(toolName) ? null : getToolDefinition(toolName);
    return toolDefinition == null || toolDefinition.getTextArguments() == null ? Map.of() : toolDefinition.getTextArguments();
  }

  /**
   * @return the names of the tools marked "always ask", by the add-on that
   *         ships them or by an administrator, sorted
   * @throws IllegalStateException when the flags can't be read
   */
  public List<String> getAlwaysAskToolNames() {
    Stream<String> flaggedNames = readAlwaysAskFlags().entrySet()
                                                      .stream()
                                                      .filter(e -> e.getValue() != null
                                                                   && e.getValue().getValue() != null
                                                                   && Boolean.parseBoolean(e.getValue().getValue().toString()))
                                                      .map(Map.Entry::getKey);
    Stream<String> shippedNames = getToolDefinitions().values()
                                                      .stream()
                                                      .filter(SimpleToolDefinition::isAlwaysAsk)
                                                      .map(SimpleToolDefinition::getName);
    return Stream.concat(flaggedNames, shippedNames).distinct().sorted().toList();
  }

  /**
   * Marks or unmarks a tool "always ask", see {@link #isAlwaysAsk(String)}.
   *
   * @param toolName  the MCP tool name, which must exist
   * @param alwaysAsk the new flag
   * @throws IllegalArgumentException when the tool doesn't exist
   * @throws IllegalStateException    when the mark to remove is the add-on's
   *                                    own
   */
  public void setAlwaysAsk(String toolName, boolean alwaysAsk) {
    if (getToolDefinition(toolName) == null) {
      throw new IllegalArgumentException("Tool with name '%s' not found".formatted(toolName));
    }
    if (!alwaysAsk && isShippedAlwaysAsk(toolName)) {
      throw new IllegalStateException("Tool '%s' always asks: its add-on requires it".formatted(toolName));
    }
    log.info("Set AI Agent Tool '{}' always ask: {}", toolName, alwaysAsk);
    if (alwaysAsk) {
      settingService.set(AI_AGENT_CONTEXT, ALWAYS_ASK_SCOPE, toolName, SettingValue.create(Boolean.TRUE.toString()));
    } else {
      settingService.remove(AI_AGENT_CONTEXT, ALWAYS_ASK_SCOPE, toolName);
    }
  }

  /**
   * Tells whether a user set a tool to « Never »: the tool is offered to none
   * of that user's agents and every call made as that user is refused, before
   * any standing approval is looked up. Read from the user's settings on every
   * call, past the setting cache, so a choice made on another node holds here
   * at once. An absent entry means the tool is not off; an entry that can't be
   * read counts as « Never ».
   *
   * @param username the user the call runs as
   * @param toolName the MCP tool name
   * @return true when the user set the tool to « Never », or when the entry
   *         can't be read; false for a blank user or tool name
   */
  public boolean isToolNeverFor(String username, String toolName) {
    if (StringUtils.isBlank(username) || StringUtils.isBlank(toolName)) {
      return false;
    }
    try {
      SettingValue<?> entry = readNeverEntries(username).get(toolName);
      return isTrue(entry);
    } catch (RuntimeException e) {
      log.warn("The 'never' entry of tool '{}' for user '{}' couldn't be read ({}): the tool is treated as off",
               toolName,
               username,
               e.getMessage());
      log.debug("Never entry read failure", e);
      return true;
    }
  }

  /**
   * The names of the tools a user set to « Never », with one read of the
   * user's entries.
   *
   * @param username the user, may be null
   * @return the tool names, empty for no user, every known tool when the
   *         entries can't be read
   */
  @SuppressWarnings("rawtypes")
  public Set<String> getNeverToolNames(String username) {
    if (StringUtils.isBlank(username)) {
      return Collections.emptySet();
    }
    Map<String, SettingValue> entries;
    try {
      entries = readNeverEntries(username);
    } catch (RuntimeException e) {
      log.warn("The 'never' entries of user '{}' couldn't be read ({}): every tool is treated as off",
               username,
               e.getMessage());
      return new HashSet<>(getToolDefinitions().keySet());
    }
    return entries.entrySet()
                  .stream()
                  .filter(e -> isTrue(e.getValue()))
                  .map(Map.Entry::getKey)
                  .collect(Collectors.toSet());
  }

  /**
   * The names of the tools a user set to « Never », as
   * {@link #getNeverToolNames(String)} reads them, for a caller that must not
   * present a failed read as the user's choice (EXO-97382): the settings list,
   * the line telling the model what the user turned off, and the call gates,
   * which refuse the call on its exception with a reply that names no choice.
   * The offer fails closed through {@link #getNeverToolNames(String)} and
   * {@link #isToolNeverFor(String, String)}.
   *
   * @param username the user, may be null
   * @return the tool names, empty for no user
   * @throws IllegalStateException when the entries can't be read
   */
  @SuppressWarnings("rawtypes")
  public Set<String> readNeverToolNames(String username) {
    if (StringUtils.isBlank(username)) {
      return Collections.emptySet();
    }
    Map<String, SettingValue> entries;
    try {
      entries = readNeverEntries(username);
    } catch (RuntimeException e) {
      throw new IllegalStateException("The 'never' entries of a user couldn't be read", e);
    }
    return entries.entrySet()
                  .stream()
                  .filter(e -> isTrue(e.getValue()))
                  .map(Map.Entry::getKey)
                  .collect(Collectors.toSet());
  }

  /**
   * Sets or clears a user's « Never » on a tool, see
   * {@link #isToolNeverFor(String, String)}. The caller passes the
   * authenticated user, never a name read from a request body.
   *
   * @param username the user, which must not be blank
   * @param toolName the MCP tool name, which must exist
   * @param never    true to set « Never », false to clear it
   * @throws IllegalArgumentException when the user is blank or the tool
   *           doesn't exist
   */
  public void setToolNever(String username, String toolName, boolean never) {
    if (StringUtils.isBlank(username)) {
      throw new IllegalArgumentException("A user is required");
    }
    if (getToolDefinition(toolName) == null) {
      throw new IllegalArgumentException("Tool with name '%s' not found".formatted(toolName));
    }
    log.info("Set AI Agent Tool '{}' never for user '{}': {}", toolName, username, never);
    if (never) {
      settingService.set(Context.USER.id(username), NEVER_SCOPE, toolName, SettingValue.create(Boolean.TRUE.toString()));
    } else {
      settingService.remove(Context.USER.id(username), NEVER_SCOPE, toolName);
    }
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
   * without freezing a flag another node may change.
   *
   * @param toolOrMethodName the MCP tool name or its Java method name
   * @param authentication   the current OAuth authentication, may be null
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
   * @return every known tool definition by name, importing them from the
   *         classpath on first access
   */
  public Map<String, SimpleToolDefinition> getToolDefinitions() {
    if (MapUtils.isEmpty(toolDefinitions)) {
      this.retrieveToolDefinitions();
    }
    return toolDefinitions;
  }

  /**
   * Updates an administrable tool definition, persists the whole set and
   * notifies listeners so that a running instance picks the change up without
   * a restart.
   *
   * @param toolName        the MCP tool name
   * @param title           the new title
   * @param description     the new description shown to the LLM
   * @param inputSchema     the new JSON input schema
   * @param requireApproval whether calls must be approved by the end user
   * @param disabled        whether the tool is withdrawn from the server
   * @return the updated tool definition
   * @throws IllegalArgumentException when the approval is switched off for a
   *           tool that waits for one outside the chat, before anything is
   *           changed
   */
  @Synchronized
  public ToolDefinition updateToolDefinition(String toolName,
                                             String title,
                                             String description,
                                             String inputSchema,
                                             boolean requireApproval,
                                             boolean disabled) {
    log.info("Update AI Agent Tool '{}'", toolName);
    SimpleToolDefinition existingToolDefinition = this.getToolDefinition(toolName);
    if (!requireApproval && existingToolDefinition.isApprovalOutsideChat()) {
      throw new IllegalArgumentException(REQUIRED_APPROVAL_MESSAGE.formatted(toolName));
    }
    existingToolDefinition.setTitle(title);
    existingToolDefinition.setDescription(description);
    existingToolDefinition.setInputSchema(inputSchema);
    existingToolDefinition.setRequireApproval(requireApproval);
    existingToolDefinition.setDisabled(disabled);
    settingService.set(AI_AGENT_CONTEXT, DISABLED_SCOPE, toolName, SettingValue.create(Boolean.toString(disabled)));
    if (existingToolDefinition.getAnnotations() == null) {
      existingToolDefinition.setAnnotations(new ToolAnnotations(title,
                                                                null,
                                                                null,
                                                                null,
                                                                null,
                                                                null));
    } else {
      existingToolDefinition.setAnnotations(new ToolAnnotations(title,
                                                                existingToolDefinition.getAnnotations().readOnlyHint(),
                                                                existingToolDefinition.getAnnotations().destructiveHint(),
                                                                existingToolDefinition.getAnnotations().idempotentHint(),
                                                                existingToolDefinition.getAnnotations().openWorldHint(),
                                                                existingToolDefinition.getAnnotations().returnDirect()));
    }
    this.saveToolsContent(McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(withLeftOutSavedDefinitions(toolDefinitions.values()))));
    toolListeners.forEach(l -> l.handleToolUpdate(toolName));
    listenerService.broadcast(EVENT_TOOL_UPDATED, toolName, existingToolDefinition);
    return existingToolDefinition;
  }

  /**
   * Registers a listener notified whenever a tool definition changes.
   *
   * @param listener the listener to add
   */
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
   * Reads every « Never » entry of a user from the database, past the setting
   * cache.
   *
   * @param username the user
   * @return the entries by tool name, empty when none is set
   * @throws IllegalStateException when the store answers nothing at all, which
   *           only a failure does
   */
  @SuppressWarnings("rawtypes")
  private Map<String, SettingValue> readNeverEntries(String username) {
    Context context = Context.USER.id(username);
    Map<String, SettingValue> entries = settingService.getSettingsByContextAndScope(context.getName(),
                                                                                    context.getId(),
                                                                                    NEVER_SCOPE.getName(),
                                                                                    NEVER_SCOPE.getId());
    if (entries == null) {
      throw new IllegalStateException("No answer from the setting store");
    }
    return entries;
  }

  /**
   * @param value a stored flag, may be null
   * @return true when the flag holds {@code "true"}
   */
  private static boolean isTrue(SettingValue<?> value) {
    return value != null && value.getValue() != null && Boolean.parseBoolean(value.getValue().toString());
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
   * Builds the tool registry: every {@code ai-tool-definitions.json} on the
   * portal classpath, each entry overridden by its persisted version when one
   * exists, then persisted back as the new reference set. The icon, the space
   * scope and {@code approval_outside_chat} are the add-on's, not the
   * administrator's: they are always taken from the shipped file, so a booted
   * instance applies a changed one at its next restart, and a tool that
   * declares {@code approval_outside_chat} has its {@code require_approval}
   * forced on after the merge. A tool its file declares with a key this server does not
   * know is left out of the registry, and its saved definition is persisted
   * back unchanged, so the administrator's values return with the tool once
   * the key is known. A persisted description and input schema are replaced by
   * the shipped ones only when the add-on lists the persisted text as one it
   * shipped before, in an {@code ai-tool-definition-upgrades.json} file: an
   * administrator's edit is kept.
   */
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
    Map<String, Set<String>> replacedDefinitions = readReplacedDefinitions();
    Set<String> leftOutToolNames = new HashSet<>();
    List<SimpleToolDefinition> toolDefinitionList = Collections.list(toolDefinitionResources)
                                                               .stream()
                                                               .map(url -> McpToolUtils.parseToolDefinitions(url, leftOutToolNames))
                                                               .flatMap(Collection::stream)
                                                               .map(toolDefinition -> savedDefinitions.stream()
                                                                                                      .filter(t -> toolDefinition.getName()
                                                                                                                    .equals(t.getName()))
                                                                                                      .findFirst()
                                                                                                      .map(saved -> withShippedAddonFields(saved,
                                                                                                                                           toolDefinition))
                                                                                                      .map(saved -> withUpgradedText(saved,
                                                                                                                                     toolDefinition,
                                                                                                                                     replacedDefinitions))
                                                                                                      .orElse(toolDefinition))
                                                               .map(McpServerToolService::withApprovalOutsideChatGated)
                                                               .toList();
    Set<String> loadedToolNames = toolDefinitionList.stream().map(SimpleToolDefinition::getName).collect(Collectors.toSet());
    leftOutSavedDefinitions = savedDefinitions.stream()
                                              .filter(saved -> leftOutToolNames.contains(saved.getName())
                                                  && !loadedToolNames.contains(saved.getName()))
                                              .toList();
    saveToolsContent(McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(withLeftOutSavedDefinitions(toolDefinitionList))));
    toolDefinitions = toolDefinitionList.stream() // NOSONAR
                                        .collect(Collectors.toMap(ToolDefinition::name,
                                                                  Function.identity(),
                                                                  ObjectUtils::firstNonNull));
  }

  /**
   * @param registeredDefinitions the definitions of the registry
   * @return the definitions to persist: the registry's, followed by the saved
   *         definitions of the tools left out of it for a key this server does
   *         not know
   */
  private List<SimpleToolDefinition> withLeftOutSavedDefinitions(Collection<SimpleToolDefinition> registeredDefinitions) {
    List<SimpleToolDefinition> definitions = new ArrayList<>(registeredDefinitions);
    definitions.addAll(leftOutSavedDefinitions);
    return definitions;
  }

  /**
   * Gives a persisted definition the icon, the space scope, the "always ask"
   * mark, the {@code readOnlyHint}, {@code approval_outside_chat} and the
   * {@code items_argument} of its
   * shipped file, keeping every value the administrator may have edited. The
   * hint tells a read from a write for a
   * call limited to a space, which is checked against the shipped space scope,
   * so both come from the same file. A space scope or a hint the file no
   * longer declares is dropped from the persisted copy too.
   *
   * @param savedDefinition   the persisted definition
   * @param shippedDefinition the definition read from the add-on's file
   * @return the persisted definition, with the shipped icon, space scope,
   *         "always ask" mark, read-only hint, {@code approval_outside_chat}
   *         and {@code items_argument}
   */
  private SimpleToolDefinition withShippedAddonFields(SimpleToolDefinition savedDefinition,
                                                      SimpleToolDefinition shippedDefinition) {
    savedDefinition.setIcon(shippedDefinition.getIcon());
    savedDefinition.setSpaceScope(shippedDefinition.getSpaceScope());
    savedDefinition.setApprovalOutsideChat(shippedDefinition.isApprovalOutsideChat());
    savedDefinition.setAlwaysAsk(shippedDefinition.isAlwaysAsk());
    savedDefinition.setItemsArgument(shippedDefinition.getItemsArgument());
    savedDefinition.setTextArguments(shippedDefinition.getTextArguments());
    savedDefinition.setAnnotations(withReadOnlyHint(savedDefinition.getAnnotations(),
                                                    shippedDefinition.getAnnotations() == null ? null :
                                                                                               shippedDefinition.getAnnotations()
                                                                                                                .readOnlyHint()));
    return savedDefinition;
  }

  /**
   * Keeps a tool that waits for an approval outside the chat approval-gated,
   * over the persisted copy: every reader of {@code require_approval} then
   * sees it gated, and an administrator's edit can't switch off the approval
   * an outside AI app's own call to it waits for (see the
   * {@code approval_outside_chat} field of {@link SimpleToolDefinition}).
   *
   * @param definition a definition of the registry
   * @return the definition, requiring an approval when it declares
   *         {@code approval_outside_chat}
   */
  private static SimpleToolDefinition withApprovalOutsideChatGated(SimpleToolDefinition definition) {
    if (definition.isApprovalOutsideChat()) {
      definition.setRequireApproval(true);
    }
    return definition;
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
   * Reads every {@code ai-tool-definition-upgrades.json} on the portal
   * classpath.
   *
   * @return by tool name, the digests of the definitions that its shipped
   *         definition replaces, merged across files
   * @throws IOException when the classpath can't be listed
   */
  private Map<String, Set<String>> readReplacedDefinitions() throws IOException {
    Map<String, Set<String>> replacedDefinitions = new HashMap<>();
    Collections.list(container.getPortalClassLoader().getResources(AI_TOOL_UPGRADES_JSON_PATH))
               .stream()
               .map(McpToolUtils::parseToolDefinitionUpgrades)
               .flatMap(Collection::stream)
               .filter(upgrade -> StringUtils.isNotBlank(upgrade.name()) && upgrade.replacedDefinitions() != null)
               .forEach(upgrade -> upgrade.replacedDefinitions()
                                          .stream()
                                          .filter(StringUtils::isNotBlank)
                                          .map(digest -> digest.trim().toLowerCase(Locale.ROOT))
                                          .forEach(digest -> replacedDefinitions.computeIfAbsent(upgrade.name(),
                                                                                                 name -> new HashSet<>())
                                                                                .add(digest)));
    return replacedDefinitions;
  }

  /**
   * Gives a persisted definition the shipped description and input schema
   * when its own text is one that an earlier version of the add-on shipped,
   * as listed in the add-on's {@code ai-tool-definition-upgrades.json}: nobody
   * edited it, so the add-on's newer text replaces it. Every other value is
   * kept: title, approval, disabled flag and annotations. A text listed
   * nowhere is an administrator's edit, kept, with a WARN naming the tool. A
   * tool that no upgrade file lists keeps its persisted definition, silently.
   *
   * @param savedDefinition     the persisted definition
   * @param shippedDefinition   the definition read from the add-on's file
   * @param replacedDefinitions by tool name, the digests of the replaced
   *                              definitions
   * @return the persisted definition, with the shipped text when it replaces
   *         the persisted one
   */
  private SimpleToolDefinition withUpgradedText(SimpleToolDefinition savedDefinition,
                                                SimpleToolDefinition shippedDefinition,
                                                Map<String, Set<String>> replacedDefinitions) {
    Set<String> replacedDigests = replacedDefinitions.get(savedDefinition.getName());
    if (replacedDigests == null) {
      return savedDefinition;
    }
    String savedDigest;
    try {
      savedDigest = McpToolUtils.definitionDigest(savedDefinition.getDescription(), savedDefinition.getInputSchema());
    } catch (IllegalArgumentException e) {
      savedDigest = null;
    }
    if (savedDigest != null
        && savedDigest.equals(McpToolUtils.definitionDigest(shippedDefinition.getDescription(),
                                                            shippedDefinition.getInputSchema()))) {
      return savedDefinition;
    } else if (savedDigest != null && replacedDigests.contains(savedDigest)) {
      log.info("The definition of tool '{}' takes the description and input schema its add-on ships", savedDefinition.getName());
      savedDefinition.setDescription(shippedDefinition.getDescription());
      savedDefinition.setInputSchema(shippedDefinition.getInputSchema());
    } else {
      log.warn("The definition of tool '{}' was edited by an administrator: it is kept, and the description and input schema "
          + "its add-on ships are not applied", savedDefinition.getName());
    }
    return savedDefinition;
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

  /**
   * Persists the tool definitions.
   *
   * @param content the whole set as a base64 JSON string
   */
  private void saveToolsContent(String content) {
    settingService.set(AI_AGENT_CONTEXT,
                       TOOLS_SCOPE,
                       TOOLS_KEY,
                       SettingValue.create(content));
  }

}
