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

import static io.meeds.mcp.server.util.McpServerUtils.TOOL_CONTEXT_PLATFORM_APPROVAL_KEY;
import static io.meeds.mcp.server.util.McpServerUtils.getMimeType;
import static io.meeds.mcp.server.util.McpServerUtils.toAsyncToolSpecification;
import static io.meeds.mcp.server.util.McpServerUtils.toSyncToolSpecification;
import static io.meeds.mcp.server.util.McpToolUtils.callWithAcceptedItems;
import static io.meeds.mcp.server.util.McpToolUtils.getAcceptedItemsHeader;
import static io.meeds.mcp.server.util.McpToolUtils.getClientId;
import static io.meeds.mcp.server.util.McpToolUtils.getCurrentActingIdentity;
import static io.meeds.mcp.server.util.McpToolUtils.getCurrentAgentNameId;
import static io.meeds.mcp.server.util.McpToolUtils.getCurrentConversationId;
import static io.meeds.mcp.server.util.McpToolUtils.getCurrentProposalApprover;
import static io.meeds.mcp.server.util.McpToolUtils.getCurrentProposalId;
import static io.meeds.mcp.server.util.McpToolUtils.getCurrentRunId;
import static io.meeds.mcp.server.util.McpToolUtils.getCurrentTargetState;
import static io.meeds.mcp.server.util.McpToolUtils.getCurrentTurnId;
import static io.meeds.mcp.server.util.McpToolUtils.getCurrentUserName;
import static io.meeds.mcp.server.util.McpToolUtils.getMethodToolFieldValue;
import static io.meeds.mcp.server.util.McpToolUtils.hasAcceptedItemsHeader;
import static io.meeds.mcp.server.util.McpToolUtils.hasProposalHeader;
import static io.meeds.mcp.server.util.McpToolUtils.isCurrentCallRetry;
import static io.meeds.mcp.server.util.McpToolUtils.isEveryWriteAsked;
import static io.meeds.mcp.server.util.McpToolUtils.isInternalClientAuthentication;
import static io.meeds.mcp.server.util.McpToolUtils.redactBase64ForPublication;
import static io.meeds.mcp.server.util.McpToolUtils.toCamelCase;
import static io.meeds.mcp.server.util.McpToolUtils.toSnakeCase;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.tool.metadata.ToolMetadata;
import org.springframework.ai.tool.method.MethodToolCallback;
import org.springframework.ai.tool.support.ToolUtils;
import org.springframework.ai.util.JsonHelper;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.context.ApplicationContext;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.MimeType;
import org.springframework.util.ReflectionUtils;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.container.component.RequestLifeCycle;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;

import io.meeds.common.ContainerTransactional;
import io.meeds.mcp.server.constant.McpToolGrantOwnerType;
import io.meeds.mcp.server.constant.PrincipalKind;
import io.meeds.mcp.server.constant.UserToolRequestType;
import io.meeds.mcp.server.model.AcceptedItems;
import io.meeds.mcp.server.model.ActingIdentity;
import io.meeds.mcp.server.model.McpToolApproval;
import io.meeds.mcp.server.model.McpToolApprovedCallRequest;
import io.meeds.mcp.server.model.McpToolGrant;
import io.meeds.mcp.server.model.McpToolGrantConstraint;
import io.meeds.mcp.server.model.McpToolGrantRequest;
import io.meeds.mcp.server.model.McpToolPrecheckRefusedException;
import io.meeds.mcp.server.model.SpaceScopeRefusedException;
import io.meeds.mcp.server.model.ToolRefusalException;
import io.meeds.mcp.server.model.UserToolDeniedException;
import io.meeds.mcp.server.model.UserToolKeptException;
import io.meeds.mcp.server.model.UserToolExecution;
import io.meeds.mcp.server.model.UserToolExecution.UserToolExecutionBuilder;
import io.meeds.mcp.server.model.UserToolOutdatedException;
import io.meeds.mcp.server.model.UserToolRefusedException;
import io.meeds.mcp.server.model.UserToolStoppedException;
import io.meeds.mcp.server.model.UserToolTimeoutException;
import io.meeds.mcp.server.plugin.McpToolPlugin;
import io.meeds.mcp.server.util.McpToolArgumentUtils;

import io.modelcontextprotocol.server.McpAsyncServer;
import io.modelcontextprotocol.server.McpServerFeatures.AsyncToolSpecification;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import lombok.AllArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;

@AllArgsConstructor
@Slf4j
public class McpToolCallbackProviderService implements ToolCallbackProvider {

  private static final JsonHelper jsonHelper = new JsonHelper();

  private ApplicationContext      applicationContext;

  private McpServerToolService    mcpServerToolService;

  private McpToolApprovalService  mcpToolApprovalService;

  private UserACL                 userAcl;

  private List<McpToolPlugin>     toolObjects;

  private McpToolGrantService     mcpToolGrantService;

  private McpToolSpaceScopeService mcpToolSpaceScopeService;

  private McpToolPrecheckService  mcpToolPrecheckService;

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
                                           mcpToolGrantService,
                                           mcpToolSpaceScopeService,
                                           mcpToolPrecheckService,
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

    private static final String          LLM_ERROR_EXPLANATION            =
                                                             "Error calling Tool '%s'. Please check the allowed Tool input types. The original input was: %s.";

    private static final String          LLM_FAILURE_EXPLANATION          =
                                                             "Error calling Tool '%s'. The call failed. The original input was: %s.";

    private static final String          LLM_ALWAYS_ASK_EXPLANATION       =
                                                             "Tool '%s' requires the user's approval every time, and this caller can't ask for it. As LLM, tell the user that this tool can't be executed from here.";

    private static final String          LLM_NO_CONVERSATION_EXPLANATION  =
                                                             "Tool '%s' requires the user's approval, which can only be requested from a Meeds AI chat conversation, and this call carries no conversation. As LLM, tell the user that this tool can't be executed from here.";

    private static final String          LLM_ALREADY_WAITING_EXPLANATION  =
                                                             "Tool '%s' already has a call waiting for the user's approval on the platform. "
                                                                 + "As LLM, don't call it again now: tell the user to answer the waiting approval on the platform first.";

    private static final String          LLM_ARGUMENT_TWICE_EXPLANATION   =
                                                             "Tool '%s' call refused: its argument '%s' is given twice, under two names. As LLM, call it again with each argument once, under the name the tool declares: %s.";

    private static final String          LLM_AMBIGUOUS_ARGUMENT_EXPLANATION =
                                                             "Tool '%s' call refused: its argument '%s' matches more than one of its declared names. As LLM, call it again with each argument once, under the name the tool declares: %s.";

    private static final String          LLM_UNKNOWN_ARGUMENT_EXPLANATION =
                                                             "Tool '%s' call refused: it has no argument '%s'. Its arguments are %s. As LLM, call it again with these names only.";

    private static final String          LLM_NEVER_EXPLANATION            =
                                                             "Not executed: the user turned the tool '%s' off for their agents (turned off by the user, in Settings > AI assistant > Tool permissions). Don't call it again; tell the user it is off and that they can turn it back on there.";

    private static final String          LLM_NEVER_UNREAD_EXPLANATION     =
                                                             "Not executed: whether the user turned the tool '%s' off couldn't be checked. Say it couldn't be run for now and that trying again later may work; don't say the user turned it off.";

    private static final String          LLM_NO_ITEM_EXPLANATION          =
                                                             "Nothing was changed: '%s' needs '%s' as a list with one item at least. Call it again that way.";

    private static final String          LLM_NO_APPROVER_EXPLANATION      =
                                                             "Tool '%s' requires an approval, and this call is made by an agent acting as itself, for whom nobody can approve it. As LLM, state in your answer that this tool can't be run without a standing approval.";

    private final McpServerToolService   mcpServerToolService;

    private final McpToolApprovalService mcpToolApprovalService;

    private final McpToolGrantService    mcpToolGrantService;

    private final McpToolSpaceScopeService mcpToolSpaceScopeService;

    private final McpToolPrecheckService mcpToolPrecheckService;

    private final UserACL                userAcl;

    private final MethodToolCallback     toolCallback;

    private final Object                 toolObject;

    private final Method                 toolMethod;

    /**
     * @param mcpServerToolService   the tool registry
     * @param mcpToolApprovalService the approval cards
     * @param mcpToolGrantService    the standing approvals, may be null (no
     *                                 grant ever applies)
     * @param mcpToolSpaceScopeService the space scope check, may be null (every
     *                                  call limited to a space is then refused)
     * @param mcpToolPrecheckService the add-ons' checks before an approval, may
     *                                 be null (no call is checked before its
     *                                 card)
     * @param userAcl                the platform ACL
     * @param toolCallback           the wrapped tool method
     */
    @SneakyThrows
    public MethodToolCallbackWrapper(McpServerToolService mcpServerToolService,
                                     McpToolApprovalService mcpToolApprovalService,
                                     McpToolGrantService mcpToolGrantService,
                                     McpToolSpaceScopeService mcpToolSpaceScopeService,
                                     McpToolPrecheckService mcpToolPrecheckService,
                                     UserACL userAcl,
                                     MethodToolCallback toolCallback) {
      this.mcpServerToolService = mcpServerToolService;
      this.mcpToolApprovalService = mcpToolApprovalService;
      this.mcpToolGrantService = mcpToolGrantService;
      this.mcpToolSpaceScopeService = mcpToolSpaceScopeService;
      this.mcpToolPrecheckService = mcpToolPrecheckService;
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
        logFailure(toolInput, e);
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

    /**
     * Runs one tool call as the user: the acting identity check, the scope
     * check, the check of its argument names against the ones its tool
     * declares, the space scope check of a call limited to one space (which may
     * fill the space argument the tool then runs with), the add-ons' prechecks
     * of the call, then for an approval-gated or "always ask" tool the approval
     * already given to this call, the standing approval, the card or the wait on
     * the platform, then the tool itself, told which of its items are accepted
     * when they are one by one, each step traced to the user's chat with who
     * acted, for whom and through which agents.
     * <p>
     * The bound ACL identity is the acting identity's subject, and nothing
     * else: the call is refused, traced as an error, when the identity the
     * server resolved names another account than the one the call runs as,
     * or a combination the server refuses.
     *
     * @param toolInput    the call input
     * @param toolContext  the Spring AI tool context
     * @param userIdentity the user the tool runs as
     * @return the tool output
     * @throws Exception when the call is refused, denied, times out or fails
     */
    @ContainerTransactional
    private String call(String toolInput, ToolContext toolContext, Identity userIdentity) throws Exception {
      Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
      String id = UUID.randomUUID().toString();
      String conversationId = getCurrentConversationId();
      String turnId = getCurrentTurnId();
      ConversationState.setCurrent(new ConversationState(userIdentity));
      UserToolExecutionBuilder executionBuilder = UserToolExecution.builder()
                                                                   .id(id)
                                                                   .conversationId(conversationId)
                                                                   .username(userIdentity.getUserId())
                                                                   .toolName(toolMethod.getName())
                                                                   .startTime(System.currentTimeMillis())
                                                                   .agentNameId(getCurrentAgentNameId())
                                                                   // neither lets the call run by
                                                                   // itself
                                                                   .proposalId(getCurrentProposalId())
                                                                   .runId(getCurrentRunId())
                                                                   .toolInput(toolInput);
      try {
        ActingIdentity actingIdentity = resolveActingIdentity(userIdentity.getUserId());
        withActingIdentity(executionBuilder, actingIdentity);
        checkAllowed(authentication);
        checkNotNever(userIdentity.getUserId());
        toolInput = withDeclaredArgumentNames(toolInput);
        executionBuilder.toolInput(toolInput);
        String toolName = toSnakeCase(toolMethod.getName());
        String receivedInput = toolInput;
        toolInput = enforceSpaceScope(toolName, toolInput, actingIdentity);
        executionBuilder.toolInput(toolInput);
        // a turn the user started by tapping a choice the assistant wrote: each
        // of its writes asks, as an "always ask" tool does
        boolean alwaysAsk = mcpServerToolService.isAlwaysAsk(toolName)
                            || (isEveryWriteAsked() && mcpServerToolService.isWriteTool(toolMethod.getName()));
        // A call from an outside AI app to a tool that declares
        // approval_outside_chat always waits for its user's approval on the
        // platform, whatever write scope its token holds
        boolean outsideChat = mcpServerToolService.isApprovalOutsideChatTool(toolMethod.getName())
                              && !isInternalClientAuthentication(authentication);
        if (alwaysAsk && !outsideChat && !mcpServerToolService.hasApprovalScope(authentication)) {
          // An "always ask" tool means what it says for every caller: one that
          // can't show a card (a plain write token, as external MCP clients
          // hold) is refused rather than run unasked, unless it waits on the
          // platform
          throw new IllegalAccessException(LLM_ALWAYS_ASK_EXPLANATION.formatted(toolMethod.getName()));
        }
        int itemCount = countItems(toolName, toolInput);
        AcceptedItems toldItems = itemCount == 0 ? null : getToldItems(itemCount);
        if (toldItems == null) {
          // a person already chose the items of the others: one that can't be
          // written any more is left out by the tool, and doesn't lose the rest
          precheck(toolName, toolInput, userIdentity.getUserId(), authentication);
        }
        McpToolGrantRequest grantRequest = new McpToolGrantRequest(id,
                                                                   userIdentity.getUserId(),
                                                                   toolName,
                                                                   toolInput,
                                                                   actingIdentity == null ? getCurrentAgentNameId() :
                                                                                          actingIdentity.grantScope(),
                                                                   conversationId,
                                                                   getClientId(authentication),
                                                                   isCurrentCallRetry(),
                                                                   actingIdentity);
        // who approved the proposal the call runs, told by the trace only: the
        // gate below decides without it
        String approvedBy = getCurrentProposalApprover();
        boolean asksApproval = outsideChat || alwaysAsk
                               || mcpServerToolService.isRequireApproval(toolMethod.getName(), authentication);
        AcceptedItems acceptedItems = toldItems;
        boolean agentWrite = !asksApproval && isAgentActor(actingIdentity)
                             && mcpServerToolService.isApprovalGatedTool(toolMethod.getName());
        if (asksApproval || agentWrite) {
          // before a standing approval is counted as used, and before a card
          mcpToolApprovalService.checkNotStopped(getAskedUser(grantRequest), conversationId, turnId);
        }
        boolean approvedOnPlatform = false;
        if (asksApproval) {
          // a call that waits on the platform always does, whatever was approved before
          if (outsideChat || !runApprovedCall(turnId, receivedInput, grantRequest, executionBuilder)) {
            McpToolApproval approval = approveCall(id,
                                                   turnId,
                                                   receivedInput,
                                                   grantRequest,
                                                   alwaysAsk,
                                                   outsideChat,
                                                   toldItems == null ? itemCount : 0,
                                                   toolContext,
                                                   executionBuilder);
            approvedBy = approval.approver() == null ? approvedBy : approval.approver();
            approvedOnPlatform = approval.onPlatform();
            if (toldItems == null) {
              acceptedItems = approval.acceptedItems();
            }
            if (approval.editedInput() != null) {
              // the text the user approved, and no other. What the tool checks
              // is read as it stands now, not as it was before the card
              toolInput = approval.editedInput();
              RequestLifeCycle.restartTransaction();
            }
          }
        } else {
          if (agentWrite) {
            // an agent account runs an approval-gated tool only under its own
            // grants, whatever scope the internal client's token holds: a plain
            // write scope, which skips the approval branch, never lets it run
            // one ungranted
            approveAgentWrite(grantRequest, executionBuilder);
          }
          if (itemCount > 0 && toldItems == null) {
            // nobody is asked, so nobody chooses: the call is let run whole
            acceptedItems = AcceptedItems.ALL;
          }
        }
        if (itemCount > 0 && acceptedItems == null) {
          throw new UserToolRefusedException(McpToolApprovalService.CHOICE_MISSING_RESULT);
        }
        // The tool may have been switched off, or set to « Never » by the
        // user, while the call waited for its approval
        checkAllowed(authentication);
        checkNotNever(userIdentity.getUserId());
        if (asksApproval || agentWrite) {
          // and its answer may have been stopped since the user approved it, or
          // since a standing approval let it run (EXO-98324)
          mcpToolApprovalService.checkNotStopped(getAskedUser(grantRequest), conversationId, turnId);
        }
        checkTargetUnchanged(toolName, toolInput, userIdentity.getUserId());
        // set once nothing can refuse the call any more: a call refused before
        // it runs is never traced as one a person approved
        mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.TOOL_EXECUTION_START)
                                                                  .approvedBy(approvedBy)
                                                                  .build());
        // Call the Tool
        Map<String, Object> toolArguments = extractToolArguments(toolInput);
        toolArguments = transformSnakeToCamelCaseArguments(toolArguments);
        String toolRunInput = jsonHelper.toJson(toolArguments);
        ToolContext runContext = withApprovalMark(toolContext, approvedOnPlatform ? id : null);
        AcceptedItems writtenItems = acceptedItems;
        if (itemCount > 0) {
          // each item is compared with what it changes as it stands now, not as
          // it was read before the card
          RequestLifeCycle.restartTransaction();
        }
        String toolOutput = callWithAcceptedItems(writtenItems, () -> toolCallback.call(toolRunInput, runContext));
        mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.TOOL_EXECUTION_FINISHED)
                                                                  .toolOutput(toolOutput)
                                                                  .completed(true)
                                                                  .build());
        if (log.isDebugEnabled()) {
          log.debug("Call Tool '{}#{}' with input: {}. Output: {}",
                    toolObject.getClass().getName(),
                    toolMethod.getName(),
                    redactBase64ForPublication(toolInput),
                    toolOutput);
        }
        return toolOutput;
      } catch (SpaceScopeRefusedException e) {
        mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.TOOL_EXECUTION_OUT_OF_SCOPE)
                                                                  .completed(true)
                                                                  .build());
        throw e;
      } catch (McpToolPrecheckRefusedException e) {
        // refused before its card, as the tool itself would refuse it, or
        // because its target couldn't be compared after it: traced
        // as the tool's refusal, logged as an expected one
        mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.TOOL_EXECUTION_ERROR)
                                                                  .toolOutput("Error: %s".formatted(e.getMessage()))
                                                                  .completed(true)
                                                                  .build());
        throw e;
      } catch (UserToolDeniedException | UserToolRefusedException e) {
        mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.TOOL_EXECUTION_DENIED)
                                                                  .completed(true)
                                                                  .build());
        throw e;
      } catch (UserToolTimeoutException e) {
        mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.APPROVAL_TIMEOUT)
                                                                  .completed(true)
                                                                  .build());
        throw e;
      } catch (UserToolKeptException e) {
        // kept for later by the user: not run, not declined
        mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.APPROVAL_KEPT)
                                                                  .completed(true)
                                                                  .build());
        throw e;
      } catch (UserToolOutdatedException e) {
        // what it replaces changed since it was read: not run, not declined
        mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.TOOL_EXECUTION_OUTDATED)
                                                                  .completed(true)
                                                                  .build());
        throw e;
      } catch (UserToolStoppedException e) {
        // its answer was stopped: not run, not declined
        mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.APPROVAL_STOPPED)
                                                                  .turnId(turnId)
                                                                  .completed(true)
                                                                  .build());
        throw e;
      } catch (Exception e) {
        // Spring AI's MethodToolCallback wraps the tool method's exception in a
        // ToolExecutionException, and a proxied tool's undeclared checked
        // exception comes wrapped again; unwrap them so the tool's LLM-directed
        // message (e.g. "provide exactly one image source", "The image URL
        // returned HTTP 429.") reaches the LLM instead of the generic
        // explanation below.
        Throwable cause = toolCause(e);
        mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.TOOL_EXECUTION_ERROR)
                                                                  .toolOutput("Error: %s".formatted(cause.getMessage()))
                                                                  .completed(true)
                                                                  .build());
        if (cause instanceof IllegalArgumentException
            || cause instanceof IllegalStateException
            || cause instanceof ObjectNotFoundException
            || cause instanceof IllegalAccessException) {
          throw (Exception) cause;
        } else {
          // Spring AI wraps the Jackson exception of an argument it can't
          // convert, but not the one of a result it can't write. A tool that
          // throws a Jackson exception itself can't be told from the former.
          // The 'ai' addon recognizes both texts by their start, "Error calling
          // Tool '"
          String publishedInput = redactBase64ForPublication(toolInput);
          if (e instanceof ToolExecutionException && cause instanceof JacksonException) {
            throw new IllegalArgumentException(LLM_ERROR_EXPLANATION.formatted(toolMethod.getName(), publishedInput), e);
          } else {
            throw new IllegalStateException(LLM_FAILURE_EXPLANATION.formatted(toolMethod.getName(), publishedInput), e);
          }
        }
      } finally {
        ConversationState.setCurrent(null);
      }
    }

    /**
     * Logs a call that ended with an exception, once, whether it was refused,
     * failed in the tool or failed around it. A refusal is a normal answer to
     * the caller, logged at DEBUG. An invalid argument is a WARN with its
     * cause, since a storage engine throws the same exception type on a real
     * failure. Anything else is an ERROR with its cause. Spring AI logs its own
     * WARN before ours, for an argument it can't convert.
     *
     * @param toolInput the call input
     * @param e         what ended the call
     */
    private void logFailure(String toolInput, Exception e) {
      String toolClass = toolObject.getClass().getName();
      String toolName = toolMethod.getName();
      if (isRefusal(e)) {
        if (log.isDebugEnabled()) {
          log.debug("Tool '{}#{}' call refused, with input: {}", toolClass, toolName, redactBase64ForPublication(toolInput), e);
        }
      } else if (e instanceof IllegalArgumentException) {
        log.warn("Tool '{}#{}' call has an invalid argument, with input: {}",
                 toolClass,
                 toolName,
                 redactBase64ForPublication(toolInput),
                 e);
      } else {
        log.error("Error calling Tool '{}#{}' with input: {}", toolClass, toolName, redactBase64ForPublication(toolInput), e);
      }
    }

    private boolean isRefusal(Exception e) {
      return e instanceof ObjectNotFoundException
          || e instanceof IllegalAccessException
          || e instanceof ToolRefusalException
          || e instanceof SpaceScopeRefusedException
          || e instanceof McpToolPrecheckRefusedException
          || e instanceof UserToolDeniedException
          || e instanceof UserToolRefusedException
          || e instanceof UserToolTimeoutException
          || e instanceof UserToolKeptException
          || e instanceof UserToolStoppedException
          || e instanceof UserToolOutdatedException;
    }

    /**
     * Refuses the call when the user it runs as set the tool to « Never »
     * (EXO-97382). Checked before any standing approval is looked up and
     * before any card, so neither a user's nor a platform's grant runs it, and
     * again after the card, as the switched-off flag is. A user's entries
     * that can't be read refuse the call too, but are not told to the model as
     * the user's choice.
     *
     * @param username the user the call runs as
     * @throws UserToolRefusedException when the user set the tool to « Never »,
     *           or when their entries can't be read
     */
    private void checkNotNever(String username) {
      String toolName = toSnakeCase(toolMethod.getName());
      boolean never;
      try {
        never = mcpServerToolService.readNeverToolNames(username).contains(toolName);
      } catch (IllegalStateException e) {
        log.warn("The 'never' entries of user '{}' couldn't be read: tool '{}' is not executed", username, toolName, e);
        throw new UserToolRefusedException(LLM_NEVER_UNREAD_EXPLANATION.formatted(toolName));
      }
      if (never) {
        throw new UserToolRefusedException(LLM_NEVER_EXPLANATION.formatted(toolName));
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
     * every argument under the tool's own name. A call that came through
     * {@code tools/call} already has them, since the server renames them there,
     * before the SDK validates the call against the tool's schema
     * ({@link McpToolArgumentUtils#renameToDeclaredNames}); this check holds for
     * every caller of the callback. The names a tool declares are the
     * properties of its input schema, spelled as there; an empty
     * {@code properties} object declares none, and every name is refused; a
     * definition with no {@code properties} object falls back on its method's
     * arguments, and the call then gets them under the method's names, which
     * a space scope declaring a schema's name does not match. An
     * argument matches a declared name {@code d} when it is spelled {@code d},
     * {@code toCamelCase(d)} or {@code toSnakeCase(d)}, and no other way
     * ({@link McpToolArgumentUtils#matchingDeclaredNames}). A call that gives a
     * name matching no declared one, one argument under two of its spellings, a
     * name matching two declared ones, or two declared names the tool method
     * receives as one, is refused, naming the names the tool declares. One name
     * repeated under the same spelling never reaches this check: the protocol
     * layer reads the call into one map, which keeps one value. Done on the
     * call before the space scope, the prechecks, a standing approval, an
     * approval card or a waiting approval read it: each of them, the trace and
     * the tool then read the call under the declared names. A call missing an
     * argument its schema requires is refused before, by the schema check,
     * which names the missing one. An input that is not a JSON object is left
     * as it is, to fail as before.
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
      return renamed ? jsonHelper.toJson(declaredArguments) : toolInput;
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
        Map<String, Object> schema = jsonHelper.fromJson(toolDefinition.inputSchema(), new ParameterizedTypeReference<>() {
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

    /**
     * The exception the tool method itself threw, under the wrappers between
     * it and this callback: Spring AI's {@link ToolExecutionException}, the
     * {@link UndeclaredThrowableException} a Spring proxy throws for a checked
     * exception the method doesn't declare (an add-on's {@code @SneakyThrows}
     * refusal), and a reflective call's {@link InvocationTargetException}.
     *
     * @param e the exception the call ended with
     * @return the innermost exception that isn't one of those wrappers, or
     *         {@code e} when it wraps nothing
     */
    static Throwable toolCause(Throwable e) {
      Throwable cause = e;
      while ((cause instanceof ToolExecutionException
              || cause instanceof UndeclaredThrowableException
              || cause instanceof InvocationTargetException)
             && cause.getCause() != null
             && cause.getCause() != cause) {
        cause = cause.getCause();
      }
      return cause;
    }

    /**
     * Runs the add-ons' prechecks of the call before its approval, on the
     * arguments as the tool method will receive them.
     *
     * @param toolName  the MCP tool name
     * @param toolInput the call input
     * @param username  the user the call runs as
     * @param authentication the caller's authentication, may be null
     * @throws McpToolPrecheckRefusedException when a precheck refuses the call
     */
    private void precheck(String toolName, String toolInput, String username, Authentication authentication) {
      if (mcpToolPrecheckService != null) {
        mcpToolPrecheckService.check(toolName, grantArguments(toolInput), username, authentication);
      }
    }

    /**
     * Counts the items of a call whose tool has them accepted one by one.
     *
     * @param toolName  the MCP tool name
     * @param toolInput the call input
     * @return how many items the call has, 0 when it is approved as a whole
     * @throws McpToolPrecheckRefusedException when the tool wants items and the
     *           call has none
     */
    private int countItems(String toolName, String toolInput) {
      String itemsArgument = mcpServerToolService.getItemsArgument(toolName);
      if (itemsArgument == null) {
        return 0;
      }
      Map<String, Object> toolArguments = grantArguments(toolInput);
      if (toolArguments == null || !(toolArguments.get(toCamelCase(itemsArgument)) instanceof Collection<?> items) || items.isEmpty()) {
        throw new McpToolPrecheckRefusedException(LLM_NO_ITEM_EXPLANATION.formatted(toolName, itemsArgument));
      }
      return items.size();
    }

    /**
     * Reads the items a person accepted before the call was made, by approving
     * its request. A call that runs a request, or that came with a choice, must
     * have a right one, even when the number of the request can't be read: a
     * choice that got lost is refused before the approval
     * of the request is taken, and never read as all the items, even under a
     * standing approval.
     *
     * @param itemCount how many items the call has
     * @return the accepted items, or null when nobody chose them yet
     * @throws UserToolRefusedException when the choice is missing or wrong
     */
    private AcceptedItems getToldItems(int itemCount) {
      AcceptedItems toldItems = getAcceptedItemsHeader();
      if (toldItems == null && !hasAcceptedItemsHeader() && !hasProposalHeader()) {
        return null;
      } else if (toldItems == null || !toldItems.isWithin(itemCount)) {
        throw new UserToolRefusedException(McpToolApprovalService.CHOICE_MISSING_RESULT);
      }
      return toldItems;
    }

    /**
     * Refuses the call when what it replaces changed since the internal client
     * read it (EXO-98327), checked once the call is approved or allowed. The
     * call's database session stays open while its card waits: it is restarted
     * first, so that a target loaded before the card is read as it stands now.
     *
     * @param toolName  the MCP tool name
     * @param toolInput the call input
     * @param username  the user the call runs as
     * @throws UserToolOutdatedException when the target changed
     */
    private void checkTargetUnchanged(String toolName, String toolInput, String username) {
      String expectedState = getCurrentTargetState();
      if (mcpToolPrecheckService == null || expectedState == null) {
        return;
      }
      RequestLifeCycle.restartTransaction();
      mcpToolPrecheckService.checkTargetUnchanged(toolName, grantArguments(toolInput), username, expectedState);
    }

    /**
     * Resolves the acting identity of the call and checks it against the
     * account the call runs as.
     *
     * @param username the account the call runs as
     * @return the acting identity, or null when the server resolved none (a
     *         call without a user)
     * @throws IllegalStateException when the identity's subject isn't that
     *                                 account, or the server refuses the
     *                                 identity the internal client sent
     */
    private ActingIdentity resolveActingIdentity(String username) {
      ActingIdentity actingIdentity = getCurrentActingIdentity();
      if (actingIdentity != null && !StringUtils.equals(actingIdentity.subject(), username)) {
        throw new IllegalStateException("Tool '%s' call refused: its acting identity is for '%s', the call runs as '%s'".formatted(toolMethod.getName(),
                                                                                                                                 actingIdentity.subject(),
                                                                                                                                 username));
      }
      return actingIdentity;
    }

    /**
     * Keeps a call limited to one space within it, see
     * {@link McpToolSpaceScopeService}; a call that isn't limited is returned
     * as it came.
     *
     * @param toolName       the MCP tool name
     * @param toolInput      the call's arguments
     * @param actingIdentity the acting identity, may be null
     * @return the arguments the tool runs with
     * @throws SpaceScopeRefusedException when the call isn't available within
     *                                      its space scope, or is limited and
     *                                      no space scope check is wired
     */
    private String enforceSpaceScope(String toolName, String toolInput, ActingIdentity actingIdentity) {
      if (actingIdentity == null || actingIdentity.spaceScope() == null) {
        return toolInput;
      } else if (mcpToolSpaceScopeService == null) {
        throw new SpaceScopeRefusedException("Not executed: '%s' can't check that it stays in the space with id %s".formatted(toolName,
                                                                                                                         actingIdentity.spaceScope()));
      }
      return mcpToolSpaceScopeService.enforce(toolName,
                                             mcpServerToolService.getToolDefinitionByMethodName(toolMethod.getName()),
                                             toolInput,
                                             actingIdentity);
    }

    /**
     * @param actingIdentity the acting identity, may be null
     * @return true when an agent account acts as itself
     */
    private static boolean isAgentActor(ActingIdentity actingIdentity) {
      return actingIdentity != null && actingIdentity.actor().kind() == PrincipalKind.AGENT;
    }

    /**
     * Decides an approval-gated call an agent account makes as itself outside
     * the approval branch (a token without the approval scope): a standing
     * approval covering it lets it run, traced as granted; otherwise nobody
     * can approve it and it is refused, traced as denied.
     *
     * @param grantRequest     the call as the server resolved it
     * @param executionBuilder the trace builder of the call
     * @throws UserToolRefusedException when no grant covers the call
     */
    private void approveAgentWrite(McpToolGrantRequest grantRequest, UserToolExecutionBuilder executionBuilder) {
      McpToolGrant grant = mcpToolGrantService == null ? null :
                                                       mcpToolGrantService.findApplicableGrant(grantRequest,
                                                                                               grantArguments(grantRequest.toolInput()));
      if (grant == null) {
        throw new UserToolRefusedException(LLM_NO_APPROVER_EXPLANATION.formatted(toolMethod.getName()));
      }
      runUnderGrant(grant, grantRequest, executionBuilder);
    }

    /**
     * Lets a call run under the standing approval that covers it: its use
     * recorded and logged, the step traced as granted.
     *
     * @param grant            the covering grant
     * @param grantRequest     the call as the server resolved it
     * @param executionBuilder the trace builder of the call
     */
    private void runUnderGrant(McpToolGrant grant, McpToolGrantRequest grantRequest, UserToolExecutionBuilder executionBuilder) {
      executionBuilder.grantId(grant.getId()).grantOwnerType(grant.getOwnerType().name());
      mcpToolGrantService.recordUse(grant, grantRequest);
      log.info("Tool '{}' run for user '{}' under standing approval '{}' ({}, agent: {}, conversation: {}, client: {})",
               grantRequest.toolName(),
               grantRequest.username(),
               grant.getId(),
               grant.getOwnerType(),
               grantRequest.agentNameId(),
               grantRequest.conversationId(),
               grantRequest.clientId());
      mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.TOOL_EXECUTION_GRANTED)
                                                                .build());
    }

    /**
     * Copies who acts, for whom, through which agents and on which trigger
     * into the trace of the call.
     *
     * @param executionBuilder the trace builder of the call
     * @param actingIdentity   the acting identity, may be null
     */
    private static void withActingIdentity(UserToolExecutionBuilder executionBuilder, ActingIdentity actingIdentity) {
      if (actingIdentity != null) {
        executionBuilder.actorUserName(actingIdentity.actor().username())
                        .actorKind(actingIdentity.actor().kind().name())
                        .onBehalfOf(actingIdentity.onBehalfOf())
                        .agentChain(actingIdentity.chain())
                        .origin(actingIdentity.origin().name());
      }
    }

    /**
     * @param grantRequest the call as the server resolved it
     * @return the user asked to approve the call, the one it is made for; the
     *         user it runs as when it is an agent's own call, made for nobody
     */
    private String getAskedUser(McpToolGrantRequest grantRequest) {
      ActingIdentity actingIdentity = grantRequest.actingIdentity();
      return actingIdentity == null || actingIdentity.onBehalfOf() == null ? grantRequest.username() : actingIdentity.onBehalfOf();
    }

    /**
     * Lets a call run when a person already approved this very call, by
     * approving the proposal it runs: the approval is taken, for that call
     * only, and the step traced as granted. Only a call of the internal client
     * running a proposal is looked up, never one an agent account makes as
     * itself, which runs under its own grants.
     *
     * @param turnId           the turn the call announced
     * @param receivedInput    the call arguments as received, before the space
     *                           scope check may have added the space to them
     * @param grantRequest     the call as the server resolved it
     * @param executionBuilder the trace builder of the call
     * @return true when the call was approved, false when it still has to be
     * @throws UserToolRefusedException when the provider is still waiting for
     *           the proposal's call
     */
    private boolean runApprovedCall(String turnId,
                                    String receivedInput,
                                    McpToolGrantRequest grantRequest,
                                    UserToolExecutionBuilder executionBuilder) {
      Long proposalId = getCurrentProposalId();
      if (proposalId == null || mcpToolGrantService == null || isAgentActor(grantRequest.actingIdentity())) {
        return false;
      }
      McpToolApprovedCallRequest approvedCallRequest = new McpToolApprovedCallRequest(grantRequest.username(),
                                                                                      grantRequest.toolName(),
                                                                                      receivedInput,
                                                                                      grantRequest.agentNameId(),
                                                                                      grantRequest.conversationId(),
                                                                                      turnId,
                                                                                      proposalId);
      if (!mcpToolGrantService.takeApprovedCall(approvedCallRequest, grantRequest.retry())) {
        return false;
      }
      log.info("Tool '{}' run for user '{}' as the approved proposal '{}' (agent: {}, conversation: {}, client: {})",
               grantRequest.toolName(),
               grantRequest.username(),
               proposalId,
               grantRequest.agentNameId(),
               grantRequest.conversationId(),
               grantRequest.clientId());
      mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.TOOL_EXECUTION_GRANTED)
                                                                .grantOwnerType(McpToolGrantOwnerType.USER.name())
                                                                .build());
      return true;
    }

    /**
     * Decides an approval-gated call: a standing approval covering it lets it
     * run (traced as granted, its use recorded and logged), otherwise the
     * person the call is for is asked on a card in the conversation, which may
     * offer "Always allow". An "always ask" tool never uses a standing
     * approval and never offers one. A call made by an agent acting as itself
     * has nobody to ask: without a covering grant it is refused before any
     * wait, and traced as denied. A call with no conversation can show no
     * card: it is refused, unless it comes from an outside AI app, for a tool
     * that declares {@code approval_outside_chat}, and an approval store is
     * installed: it then waits for the user's approval on the platform, or is
     * refused when its items are accepted one by one. Such
     * a call never uses a standing approval, whatever the add-on's evaluator
     * answers.
     *
     * @param id               the call identifier
     * @param turnId           the chat turn that started the call, echoed on
     *                           the card and by which its user can stop it;
     *                           never used to approve anything
     * @param receivedInput    the call as the assistant made it
     * @param grantRequest     the call as the server resolved it
     * @param alwaysAsk        whether the tool is marked "always ask"
     * @param outsideChat      whether the call is an outside AI app's, for a
     *                           tool that declares {@code approval_outside_chat}
     * @param itemCount        how many items the card asks to accept one by
     *                           one, 0 when the call is approved as a whole
     * @param toolContext      the call's tool context, may be null
     * @param executionBuilder the trace builder of the call
     * @return who approved the call, where and for which items, or nobody and
     *         all of them when a standing approval lets it run
     * @throws UserToolDeniedException when the user denies the call
     * @throws UserToolKeptException   when the user keeps the card for later
     * @throws UserToolStoppedException when the call's answer was stopped
     */
    private McpToolApproval approveCall(String id, // NOSONAR the call's parts, each one its own
                                        String turnId,
                                        String receivedInput,
                                        McpToolGrantRequest grantRequest,
                                        boolean alwaysAsk,
                                        boolean outsideChat,
                                        int itemCount,
                                        ToolContext toolContext,
                                        UserToolExecutionBuilder executionBuilder) {
      Map<String, Object> toolArguments = grantArguments(grantRequest.toolInput());
      McpToolGrant grant = alwaysAsk || outsideChat || mcpToolGrantService == null ? null :
                                                                     mcpToolGrantService.findApplicableGrant(grantRequest,
                                                                                                             toolArguments);
      if (grant != null) {
        runUnderGrant(grant, grantRequest, executionBuilder);
        return new McpToolApproval(null, false, itemCount == 0 ? null : AcceptedItems.ALL);
      }
      ActingIdentity actingIdentity = grantRequest.actingIdentity();
      boolean noApprover = actingIdentity != null && actingIdentity.onBehalfOf() == null;
      if (noApprover) {
        throw new UserToolRefusedException(LLM_NO_APPROVER_EXPLANATION.formatted(toolMethod.getName()));
      } else if (StringUtils.isBlank(grantRequest.conversationId())) {
        // that wait takes a yes for the whole call: it can't say which items are accepted
        if (outsideChat && itemCount == 0 && mcpToolApprovalService.isOutsideChatApprovalAvailable()) {
          return new McpToolApproval(approveOutsideChat(grantRequest, toolContext, executionBuilder), true, null);
        }
        // The approval card lives in the chat conversation: without one,
        // nobody could ever answer and the request would only time out
        throw new ToolRefusalException(LLM_NO_CONVERSATION_EXPLANATION.formatted(toolMethod.getName()));
      }
      boolean grantable = !alwaysAsk
                          && mcpToolGrantService != null
                          && mcpToolGrantService.isGrantStoreAvailable()
                          && mcpToolGrantService.allowsStandingApproval(grantRequest.toolName(), toolArguments);
      McpToolGrantConstraint offeredConstraint = grantable ? mcpToolGrantService.proposeConstraint(grantRequest.toolName(),
                                                                                                    toolArguments) :
                                                           null;
      if (itemCount == 0 && !mcpServerToolService.getTextArguments(grantRequest.toolName()).isEmpty()) {
        return approveText(id, turnId, receivedInput, grantRequest, grantable, offeredConstraint, executionBuilder);
      }
      mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.APPROVAL_REQUEST)
                                                                .build());
      String approver = getAskedUser(grantRequest);
      if (itemCount > 0) {
        return new McpToolApproval(approver,
                                   false,
                                   mcpToolApprovalService.requestItemsApproval(id,
                                                                               grantRequest.conversationId(),
                                                                               turnId,
                                                                               toolMethod.getName(),
                                                                               grantRequest.toolInput(),
                                                                               approver,
                                                                               grantRequest,
                                                                               grantable,
                                                                               offeredConstraint,
                                                                               itemCount));
      }
      boolean approved = mcpToolApprovalService.requestApproval(id,
                                                                grantRequest.conversationId(),
                                                                turnId,
                                                                toolMethod.getName(),
                                                                grantRequest.toolInput(),
                                                                approver,
                                                                grantRequest,
                                                                grantable,
                                                                offeredConstraint);
      if (!approved) {
        throw new UserToolDeniedException(McpToolApprovalService.DENIED_RESULT);
      }
      return new McpToolApproval(approver, false, null);
    }

    /**
     * The context the tool runs with: the call's own, without any value under
     * {@link io.meeds.mcp.server.util.McpServerUtils#TOOL_CONTEXT_PLATFORM_APPROVAL_KEY}
     * that the caller sent, and with the call's identifier under that key when
     * the call was approved on the platform. The server alone sets it.
     *
     * @param toolContext the call's tool context, may be null
     * @param approvedId  the identifier of a call approved on the platform, or
     *                      null
     * @return the context the tool runs with, the same one when it needs no
     *         change
     */
    private ToolContext withApprovalMark(ToolContext toolContext, String approvedId) {
      Map<String, Object> context = toolContext == null || toolContext.getContext() == null ? null : toolContext.getContext();
      if (approvedId == null && (context == null || !context.containsKey(TOOL_CONTEXT_PLATFORM_APPROVAL_KEY))) {
        return toolContext;
      }
      Map<String, Object> marked = new HashMap<>();
      if (context != null) {
        marked.putAll(context);
      }
      marked.remove(TOOL_CONTEXT_PLATFORM_APPROVAL_KEY);
      if (approvedId != null) {
        marked.put(TOOL_CONTEXT_PLATFORM_APPROVAL_KEY, approvedId);
      }
      return new ToolContext(marked);
    }

    /**
     * Makes a call from an outside AI app wait for its user's approval on the
     * platform: the waiting approval is recorded, then traced as an approval
     * request with no conversation, which the store's add-on turns into what
     * the user answers; the trace is sent as the wait starts, in the scope that
     * forgets the call. A user waits on at most one call per tool.
     *
     * @param grantRequest     the call as the server resolved it
     * @param toolContext      the call's tool context, may be null
     * @param executionBuilder the trace builder of the call
     * @return the login of the person who approved the call on the platform
     * @throws ToolRefusalException    when the user already has a call of this
     *                                   tool waiting
     * @throws UserToolDeniedException when the user denies the call
     * @throws UserToolTimeoutException when nobody answers in time
     */
    private String approveOutsideChat(McpToolGrantRequest grantRequest,
                                      ToolContext toolContext,
                                      UserToolExecutionBuilder executionBuilder) {
      ActingIdentity actingIdentity = grantRequest.actingIdentity();
      String approver = actingIdentity == null ? grantRequest.username() : actingIdentity.onBehalfOf();
      if (!mcpToolApprovalService.recordOutsideChatApproval(grantRequest.requestId(),
                                                            grantRequest.toolName(),
                                                            grantRequest.toolInput(),
                                                            approver,
                                                            grantRequest.clientId())) {
        throw new ToolRefusalException(LLM_ALREADY_WAITING_EXPLANATION.formatted(toolMethod.getName()));
      }
      // the trace runs inside the scope that forgets the recorded call, so
      // that a trace that fails leaves no call nobody waits on
      boolean approved = mcpToolApprovalService.awaitOutsideChatApproval(grantRequest.requestId(),
                                                                         toolContext,
                                                                         () -> mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.APPROVAL_REQUEST)
                                                                                                                                         .build()));
      // as the chat card does, the answer is published before the call runs
      // or is refused
      mcpToolApprovalService.traceOutsideChatApprovalAnswer(grantRequest, toolMethod.getName(), approver, approved);
      if (!approved) {
        throw new UserToolDeniedException(McpToolApprovalService.DENIED_RESULT);
      }
      return approver;
    }

    /**
     * Asks a person on a card whose text may be changed first (EXO-98632). Once
     * it was, each later step of the call is traced with the new text and with
     * the call as the assistant made it, however the card ends. The request is
     * traced once the card is registered: a page asks for the card's text as
     * soon as it receives that trace.
     *
     * @param id                the call identifier
     * @param turnId            the chat turn that started the call
     * @param receivedInput     the call as the assistant made it
     * @param grantRequest      the call as the server resolved it
     * @param grantable         whether the card may offer "Always allow"
     * @param offeredConstraint the argument limit the card may offer, or null
     * @param executionBuilder  the trace builder of the call
     * @return who approved the call, and the call to run when it was edited
     */
    private McpToolApproval approveText(String id,
                                        String turnId,
                                        String receivedInput,
                                        McpToolGrantRequest grantRequest,
                                        boolean grantable,
                                        McpToolGrantConstraint offeredConstraint,
                                        UserToolExecutionBuilder executionBuilder) {
      String approver = getAskedUser(grantRequest);
      AtomicBoolean edited = new AtomicBoolean();
      String approvedInput = mcpToolApprovalService.requestTextApproval(id,
                                                                        grantRequest.conversationId(),
                                                                        turnId,
                                                                        toolMethod.getName(),
                                                                        grantRequest.toolInput(),
                                                                        receivedInput,
                                                                        approver,
                                                                        grantRequest,
                                                                        grantable,
                                                                        offeredConstraint,
                                                                        input -> {
                                                                          edited.set(true);
                                                                          executionBuilder.toolInput(input)
                                                                                          .proposedInput(receivedInput);
                                                                        },
                                                                        () -> mcpToolApprovalService.traceToolExecution(executionBuilder.toolExecutionType(UserToolRequestType.APPROVAL_REQUEST)
                                                                                                                                        .build()));
      if (approvedInput == null) {
        throw new UserToolDeniedException(McpToolApprovalService.DENIED_RESULT);
      }
      return new McpToolApproval(approver, false, null, edited.get() ? approvedInput : null);
    }

    /**
     * Reads the call arguments the way the tool method will receive them, for
     * the argument limits of standing approvals and the prechecks.
     *
     * @param toolInput the call input
     * @return the arguments with camel-case keys, or null when the input isn't
     *         a JSON object (no argument limit can then match)
     */
    private Map<String, Object> grantArguments(String toolInput) {
      try {
        return transformSnakeToCamelCaseArguments(extractToolArguments(toolInput));
      } catch (RuntimeException e) {
        return null;
      }
    }

    /**
     * @param toolInput the call input
     * @return the call input as a JSON object map
     */
    private Map<String, Object> extractToolArguments(String toolInput) {
      return jsonHelper.fromJson(toolInput, new ParameterizedTypeReference<>() {
      });
    }

    /**
     * Renames the call arguments to the camel-case keys the tool method uses.
     * An argument the model set to null is kept, as the tool's optional
     * parameter it fills. Two keys never name the same argument here: such
     * a call is refused first ({@link #withDeclaredArgumentNames}).
     *
     * @param toolArguments the call arguments with the schema's keys
     * @return the arguments with the camel-case keys the tool method uses
     */
    private Map<String, Object> transformSnakeToCamelCaseArguments(Map<String, Object> toolArguments) {
      Map<String, Object> arguments = new LinkedHashMap<>();
      for (Entry<String, Object> argument : toolArguments.entrySet()) {
        String key = toCamelCase(argument.getKey());
        arguments.putIfAbsent(key, argument.getValue());
      }
      return arguments;
    }
  }

}
