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

import static io.meeds.mcp.server.util.McpToolUtils.getCurrentUserName;
import static io.meeds.mcp.server.util.McpToolUtils.getMethodToolFieldValue;
import static io.meeds.mcp.server.util.McpToolUtils.toCamelCase;
import static io.meeds.mcp.server.util.McpToolUtils.toSnakeCase;
import static io.meeds.mcp.server.util.McpServerUtils.getMimeType;
import static io.meeds.mcp.server.util.McpServerUtils.toAsyncToolSpecification;
import static io.meeds.mcp.server.util.McpServerUtils.toSyncToolSpecification;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;
import org.springframework.ai.tool.method.MethodToolCallback;
import org.springframework.ai.tool.support.ToolUtils;
import org.springframework.ai.util.json.JsonParser;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.MimeType;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.fasterxml.jackson.core.type.TypeReference;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;

import io.meeds.common.ContainerTransactional;
import io.meeds.mcp.server.constant.UserToolRequestType;
import io.meeds.mcp.server.model.UserToolDeniedException;
import io.meeds.mcp.server.model.UserToolExecution;
import io.meeds.mcp.server.model.UserToolExecution.UserToolExecutionBuilder;
import io.meeds.mcp.server.model.UserToolTimeoutException;
import io.meeds.mcp.server.plugin.McpToolPlugin;
import io.meeds.mcp.server.util.McpToolArgumentUtils;

import io.modelcontextprotocol.server.McpAsyncServer;
import io.modelcontextprotocol.server.McpServerFeatures.AsyncToolSpecification;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import jakarta.servlet.http.HttpServletRequest;
import lombok.AllArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;

@AllArgsConstructor
@Slf4j
public class McpToolCallbackProviderService implements ToolCallbackProvider {

  private ApplicationContext     applicationContext;

  private McpServerToolService   mcpServerToolService;

  private McpToolApprovalService mcpToolApprovalService;

  private UserACL                userAcl;

  private List<McpToolPlugin>    toolObjects;

  @Override
  public ToolCallback[] getToolCallbacks() {
    ToolCallback[] toolCallbacks = toolObjects.stream()
                                              .map(toolObject -> Stream.of(getToolClassMethods(toolObject))
                                                                       .filter(ReflectionUtils.USER_DECLARED_METHODS::matches)
                                                                       .filter(m -> Modifier.isPublic(m.getModifiers()))
                                                                       .map(m -> toToolCallback(toolObject, m))
                                                                       .filter(Objects::nonNull))
                                              .flatMap(Function.identity())
                                              .toArray(ToolCallback[]::new);
    log.info("Retrieved ToolCallbacks: {}", toolCallbacks.length);
    validateToolCallbacks(toolCallbacks);
    return toolCallbacks;
  }

  @SneakyThrows
  public void updateToolDefinition(String toolName) {
    ToolCallback toolCallback = buildToolCallback(toolName);
    if (toolCallback == null) {
      throw new ObjectNotFoundException("Tool with name '%s' not found".formatted(toolName));
    }
    MimeType mimeType = getMimeType(toolName);
    try {
      McpAsyncServer mcpAsyncServer = applicationContext.getBean(McpAsyncServer.class);
      AsyncToolSpecification asyncToolSpecification = toAsyncToolSpecification(toolCallback, mimeType);
      mcpAsyncServer.removeTool(toolName);
      mcpAsyncServer.addTool(asyncToolSpecification);
      mcpAsyncServer.notifyToolsListChanged();
    } catch (NoSuchBeanDefinitionException e) {
      McpSyncServer mcpSyncServer = applicationContext.getBean(McpSyncServer.class);
      SyncToolSpecification syncToolSpecification = toSyncToolSpecification(toolCallback, mimeType);
      mcpSyncServer.removeTool(toolName);
      mcpSyncServer.addTool(syncToolSpecification);
      mcpSyncServer.notifyToolsListChanged();
    }
    log.info("Tool '{}' Definition Updated on MCP Server", toolName);
  }

  private Method[] getToolClassMethods(McpToolPlugin toolObject) {
    return ReflectionUtils.getDeclaredMethods(AopUtils.isAopProxy(toolObject) ?
                                                                              AopUtils.getTargetClass(toolObject) :
                                                                              toolObject.getClass());
  }

  private ToolCallback buildToolCallback(String toolName) {
    return toolObjects.stream()
                      .map(toolObject -> Stream.of(getToolClassMethods(toolObject))
                                               .filter(m -> toolName.equals(toSnakeCase(m.getName())))
                                               .filter(ReflectionUtils.USER_DECLARED_METHODS::matches)
                                               .filter(m -> Modifier.isPublic(m.getModifiers()))
                                               .map(m -> toToolCallback(toolObject, m))
                                               .filter(Objects::nonNull))
                      .flatMap(Function.identity())
                      .filter(Objects::nonNull)
                      .findFirst()
                      .orElse(null);
  }

  private ToolCallback toToolCallback(McpToolPlugin toolObject, Method toolMethod) {
    ToolDefinition toolDefinition = mcpServerToolService.getToolDefinitionByMethodName(toolMethod.getName());
    if (toolDefinition == null) {
      return null;
    } else {
      MethodToolCallback toolCallback = MethodToolCallback.builder()
                                                          .toolDefinition(toolDefinition)
                                                          .toolMetadata(ToolMetadata.from(toolMethod))
                                                          .toolMethod(toolMethod)
                                                          .toolObject(toolObject)
                                                          .toolCallResultConverter(ToolUtils.getToolCallResultConverter(toolMethod))
                                                          .build();
      return new MethodToolCallbackWrapper(mcpServerToolService,
                                           mcpToolApprovalService,
                                           userAcl,
                                           toolCallback);
    }
  }

  private void validateToolCallbacks(ToolCallback[] toolCallbacks) {
    List<String> duplicateToolNames = ToolUtils.getDuplicateToolNames(toolCallbacks);
    if (!duplicateToolNames.isEmpty()) {
      throw new IllegalStateException("Multiple tools with the same name (%s) found in sources: %s".formatted(
                                                                                                              String.join(", ",
                                                                                                                          duplicateToolNames),
                                                                                                              this.toolObjects.stream()
                                                                                                                              .map(o -> o.getClass()
                                                                                                                                         .getName())
                                                                                                                              .collect(Collectors.joining(", "))));
    }
  }

  public static class MethodToolCallbackWrapper implements ToolCallback {

    private static final String          LLM_ERROR_EXPLANATION              =
                                                               "Error calling Tool '%s'. Please check the allowed Tool input types. The original input was: %s.";

    private static final String          TOOL_CONTEXT_CONVERSATION_ID_PARAM = "conversationId";

    private static final String          LLM_ARGUMENT_TWICE_EXPLANATION     =
                                                                        "Tool '%s' call refused: its argument '%s' is given twice, under two names. As LLM, call it again with each argument once, under the name the tool declares: %s.";

    private static final String          LLM_AMBIGUOUS_ARGUMENT_EXPLANATION =
                                                                            "Tool '%s' call refused: its argument '%s' matches more than one of its declared names. As LLM, call it again with each argument once, under the name the tool declares: %s.";

    private static final String          LLM_UNKNOWN_ARGUMENT_EXPLANATION   =
                                                                          "Tool '%s' call refused: it has no argument '%s'. Its arguments are %s. As LLM, call it again with these names only.";

    private final McpServerToolService   mcpServerToolService;

    private final McpToolApprovalService mcpToolApprovalService;

    private final UserACL                userAcl;

    private final MethodToolCallback     toolCallback;

    private final Object                 toolObject;

    private final Method                 toolMethod;

    @SneakyThrows
    public MethodToolCallbackWrapper(McpServerToolService mcpServerToolService,
                                     McpToolApprovalService mcpToolApprovalService,
                                     UserACL userAcl,
                                     MethodToolCallback toolCallback) {
      this.mcpServerToolService = mcpServerToolService;
      this.mcpToolApprovalService = mcpToolApprovalService;
      this.userAcl = userAcl;
      this.toolCallback = toolCallback;
      this.toolObject = getMethodToolFieldValue(toolCallback, "toolObject");
      this.toolMethod = (Method) getMethodToolFieldValue(toolCallback, "toolMethod");
    }

    @Override
    @SneakyThrows
    public String call(String toolInput, ToolContext toolContext) {
      try {
        String username = getCurrentUserName();
        Identity userIdentity = userAcl.getUserIdentity(username);
        return call(toolInput, toolContext, userIdentity);
      } catch (Exception e) {
        log.warn("Error while call Tool with input '{}'", toolInput, e);
        throw e;
      }
    }

    @Override
    public String call(String toolInput) {
      return call(toolInput, null);
    }

    @Override
    public ToolDefinition getToolDefinition() {
      return mcpServerToolService.getToolDefinitionByMethodName(toolMethod.getName());
    }

    @Override
    public ToolMetadata getToolMetadata() {
      return toolCallback.getToolMetadata();
    }

    @ContainerTransactional
    private String call(String toolInput, ToolContext toolContext, Identity userIdentity) throws Exception {
      Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
      String id = UUID.randomUUID().toString();
      String conversationId = getConversationId();
      ConversationState.setCurrent(new ConversationState(userIdentity));
      UserToolExecutionBuilder executionBuilder = UserToolExecution.builder()
                                                                   .id(id)
                                                                   .conversationId(conversationId)
                                                                   .username(userIdentity.getUserId())
                                                                   .toolName(toolMethod.getName())
                                                                   .startTime(System.currentTimeMillis())
                                                                   .toolInput(toolInput);
      try {
        checkAllowed(authentication);
        toolInput = withDeclaredArgumentNames(toolInput);
        executionBuilder.toolInput(toolInput);
        if (mcpServerToolService.isRequireApproval(toolMethod.getName(), authentication)) {
          mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.APPROVAL_REQUEST)
                                                                    .build());
          boolean approved = mcpToolApprovalService.requestApproval(id,
                                                                    conversationId,
                                                                    toolMethod.getName(),
                                                                    toolInput,
                                                                    userIdentity.getUserId());
          if (!approved) {
            throw new UserToolDeniedException("Tool execution aborted. As LLM, give an answer to the User: 'You denied the execution thus ...'.");
          }
        }
        // The tool may have been switched off while the call waited for its
        // approval
        checkAllowed(authentication);
        mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.TOOL_EXECUTION_START)
                                                                  .build());
        // Call the Tool
        Map<String, Object> toolArguments = extractToolArguments(toolInput);
        toolArguments = transformSnakeToCamelCaseArguments(toolArguments);
        toolInput = JsonParser.toJson(toolArguments);
        String toolOutput = toolCallback.call(toolInput, toolContext);
        mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.TOOL_EXECUTION_FINISHED)
                                                                  .toolOutput(toolOutput)
                                                                  .completed(true)
                                                                  .build());
        log.debug("Call Tool '{}#{}' with input: {}. Output: {}",
                  toolObject.getClass().getName(),
                  toolMethod.getName(),
                  toolInput,
                  toolOutput);
        return toolOutput;
      } catch (UserToolDeniedException e) {
        mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.TOOL_EXECUTION_DENIED)
                                                                  .completed(true)
                                                                  .build());
        throw e;
      } catch (UserToolTimeoutException e) {
        mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.APPROVAL_TIMEOUT)
                                                                  .completed(true)
                                                                  .build());
        throw e;
      } catch (Exception e) {
        mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.TOOL_EXECUTION_ERROR)
                                                                  .toolOutput("Error: %s".formatted(e.getMessage()))
                                                                  .completed(true)
                                                                  .build());
        log.error("Error calling Tool '{}#{}' with input: {}",
                  toolObject.getClass().getName(),
                  toolMethod.getName(),
                  toolInput,
                  e);
        if (e instanceof IllegalArgumentException
            || e instanceof IllegalStateException
            || e instanceof ObjectNotFoundException
            || e instanceof IllegalAccessException) {
          throw e;
        } else {
          throw new IllegalStateException(LLM_ERROR_EXPLANATION.formatted(toolMethod.getName(),
                                                                          toolInput),
                                          e);
        }
      } finally {
        ConversationState.setCurrent(null);
      }
    }

    private void checkAllowed(Authentication authentication) throws IllegalAccessException {
      if (!mcpServerToolService.isAllowedTool(toolMethod.getName(), authentication)) {
        throw new IllegalAccessException((mcpServerToolService.isToolDisabled(toolMethod.getName()) ?
                                                                                                    "Tool '%s' execution isn't allowed: the tool is switched off" :
                                                                                                    "Tool '%s' execution isn't allowed switch selected scopes").formatted(toolMethod.getName()));
      }
    }

    /**
     * Checks the call's argument names against its tool's, and gives the call
     * every argument under the tool's own name, for every caller of the
     * callback. The names a tool declares are the properties of its input
     * schema, spelled as there; an empty {@code properties} object declares
     * none, and every name is refused; a definition with no {@code properties}
     * object falls back on its method's arguments, and the call then gets them
     * under the method's names. An argument matches a declared name {@code d}
     * when it is spelled {@code d}, {@code toCamelCase(d)} or
     * {@code toSnakeCase(d)}, and no other way
     * ({@link McpToolArgumentUtils#matchingDeclaredNames}). A call that gives a
     * name matching no declared one, one argument under two of its spellings, a
     * name matching two declared ones, or two declared names the tool method
     * receives as one, is refused, naming the names the tool declares. One name
     * repeated under the same spelling never reaches this check: the protocol
     * layer reads the call into one map, which keeps one value. Done on the
     * call before an approval card reads it: the card, the trace and the tool
     * then read the call under the declared names. An input that is not a JSON
     * object is left as it is, to fail as before.
     *
     * @param toolInput the call input, as the callback received it
     * @return the call input with every argument under its declared name: the
     *         input itself when it already is, or isn't a JSON object
     * @throws IllegalArgumentException naming the argument given twice, or
     *           the one the tool doesn't declare, and the names it declares
     */
    private String withDeclaredArgumentNames(String toolInput) {
      Map<String, Object> arguments;
      try {
        arguments = extractToolArguments(toolInput);
      } catch (RuntimeException e) {
        return toolInput;
      }
      if (arguments == null) {
        return toolInput;
      }
      String toolName = toSnakeCase(toolMethod.getName());
      Set<String> schemaNames = schemaArgumentNames();
      Set<String> declaredNames = schemaNames == null ? parameterNames() : schemaNames;
      Map<String, Object> declaredArguments = new LinkedHashMap<>();
      Set<String> boundNames = new TreeSet<>();
      boolean renamed = false;
      for (Entry<String, Object> argument : arguments.entrySet()) {
        String name = argument.getKey();
        List<String> matches = McpToolArgumentUtils.matchingDeclaredNames(name, declaredNames);
        if (matches.isEmpty()) {
          throw new IllegalArgumentException(LLM_UNKNOWN_ARGUMENT_EXPLANATION.formatted(toolName, name, sorted(declaredNames)));
        }
        if (matches.size() > 1) {
          throw new IllegalArgumentException(LLM_AMBIGUOUS_ARGUMENT_EXPLANATION.formatted(toolName, name, sorted(declaredNames)));
        }
        if (!boundNames.add(toCamelCase(matches.get(0)))) {
          throw new IllegalArgumentException(LLM_ARGUMENT_TWICE_EXPLANATION.formatted(toolName, name, sorted(declaredNames)));
        }
        declaredArguments.put(matches.get(0), argument.getValue());
        renamed |= !matches.get(0).equals(name);
      }
      return renamed ? JsonParser.toJson(declaredArguments) : toolInput;
    }

    /**
     * @return the property names of the tool's input schema, as spelled
     *         there; null when its definition has none to compare with
     */
    private Set<String> schemaArgumentNames() {
      ToolDefinition toolDefinition = mcpServerToolService.getToolDefinitionByMethodName(toolMethod.getName());
      if (toolDefinition == null || StringUtils.isBlank(toolDefinition.inputSchema())) {
        return null;
      }
      try {
        Map<String, Object> schema = JsonParser.fromJson(toolDefinition.inputSchema(), new TypeReference<>() {
        });
        return schema != null && schema.get("properties") instanceof Map<?, ?> properties ?
                                                                                          properties.keySet()
                                                                                                    .stream()
                                                                                                    .map(String::valueOf)
                                                                                                    .collect(Collectors.toSet()) :
                                                                                          null;
      } catch (RuntimeException e) {
        return null;
      }
    }

    /**
     * @return the tool method's argument names, the tool context aside, as the
     *         tool binds them
     */
    private Set<String> parameterNames() {
      return Arrays.stream(toolMethod.getParameters())
                   .filter(parameter -> !ToolContext.class.isAssignableFrom(parameter.getType()))
                   .map(Parameter::getName)
                   .collect(Collectors.toSet());
    }

    private static String sorted(Set<String> names) {
      return new TreeSet<>(names).toString();
    }

    private String getConversationId() {
      if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes servletRequestAttributes) {
        // Workaround until the ToolContext attributes are mapped as well
        // (for now, only 'exchange' value)
        HttpServletRequest request = servletRequestAttributes.getRequest();
        return request.getHeader(TOOL_CONTEXT_CONVERSATION_ID_PARAM);
      } else {
        return null;
      }
    }

    private Map<String, Object> extractToolArguments(String toolInput) {
      return JsonParser.fromJson(toolInput, new TypeReference<>() {
      });
    }

    private Map<String, Object> transformSnakeToCamelCaseArguments(Map<String, Object> toolArguments) {
      return toolArguments.entrySet()
                          .stream()
                          .collect(Collectors.toMap(e -> toCamelCase(e.getKey()),
                                                    Entry::getValue,
                                                    ObjectUtils::firstNonNull));
    }

  }

}
