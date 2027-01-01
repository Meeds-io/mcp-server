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
package io.meeds.mcp.server.util;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.ArrayUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.apache.commons.lang3.Strings;
import org.commonmark.node.Node;
import org.commonmark.node.Paragraph;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.springframework.ai.tool.method.MethodToolCallback;
import org.springframework.ai.util.JacksonUtils;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.OAuth2TokenIntrospectionClaimNames;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.util.HtmlUtils;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.introspect.VisibilityChecker;

import org.exoplatform.commons.utils.ISO8601;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.services.organization.OrganizationService;
import org.exoplatform.services.organization.UserProfile;
import org.exoplatform.services.security.ConversationState;

import io.meeds.mcp.server.constant.AnswerAudience;
import io.meeds.mcp.server.constant.Origin;
import io.meeds.mcp.server.constant.PrincipalKind;
import io.meeds.mcp.server.model.AcceptedItems;
import io.meeds.mcp.server.model.ActingIdentity;
import io.meeds.mcp.server.model.PrincipalRef;
import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.model.ToolDefinitionMethods;
import io.meeds.mcp.server.model.ToolDefinitionUpgrade;
import io.meeds.mcp.server.model.ToolDefinitionUpgrades;

import jakarta.servlet.http.HttpServletRequest;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Slf4j
public class McpToolUtils {

  public static final String        AI_AGENT_TOOL_EXECUTION_EVENT                 = "ai-agent-tool-execution";

  public static final String        MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID = "mcp-internal";

  /**
   * Name of the {@code ExoFeatureService} feature carrying the MCP server's
   * global on/off flag. The per-user audience is not a feature plugin: it is
   * resolved by {@code McpServerAudienceService} alone.
   */
  public static final String        MCP_SERVER_FEATURE                            = "mcp.server";

  public static final String        EVENT_MCP_SERVER_AUDIENCE_UPDATED             = "mcp-server-audience-updated";

  public static final String        TOOL_CONTEXT_USER_NAME_PARAM                  = "userName";

  public static final String        TOOL_CONTEXT_ID_PARAM                         = "contextId";

  public static final String        TOOL_CONTEXT_CONVERSATION_ID_PARAM            = "conversationId";

  /**
   * Request header of the internal MCP client carrying the chat turn that
   * started the call. It is client-controlled and only an opaque correlation
   * value: see {@link #getCurrentTurnId()}.
   */
  public static final String        TOOL_CONTEXT_TURN_ID_PARAM                    = "turnId";

  /**
   * Header of the internal client: which items of the call are accepted, as
   * {@link AcceptedItems#toValue()} writes them, for a tool whose items are
   * accepted one by one. Never an argument of the call, which the model
   * writes.
   */
  public static final String        TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM             = "acceptedItems";

  /** Longest turn id echoed back to the chat; a longer one is dropped. */
  public static final int           MAX_TURN_ID_LENGTH                            = 200;

  /**
   * Suffix of the bound name ({@link #toCamelCase(String)} of the argument
   * name) of an argument that carries a base64 image: {@code image_base64},
   * {@code imageBase64} and {@code image_Base64} all bind to
   * {@code imageBase64}.
   */
  public static final String        BASE64_IMAGE_BOUND_NAME_SUFFIX                = "Base64";

  /** The bound name of an argument that carries a password, whatever its case. */
  private static final String       PASSWORD_BOUND_NAME                           = "password";

  /** What is published in place of a password: that there is one, never its value nor its length. */
  public static final String        HIDDEN_PASSWORD                               = "[password]";

  /** The class of the link a mention is displayed as. */
  private static final String       MENTION_LINK_CLASS                            = "user-suggester";

  /** The roles of a space a text can mention. */
  private static final Set<String>  MENTIONED_ROLES                               =
                                                    Set.of("member", "manager", "redactor", "publisher");

  /** The attributes of a tag; bounded, and stopped by the next tag, so that a broken text is read in one pass. */
  private static final String       TAG_ATTRIBUTES                                =
                                                   "((?:[^<>\"']++|\"[^\"]*+\"|'[^']*+'){0,100}+)>";

  /** A code fence of Markdown, or the opening tag of code (group 1) or of a link (its attributes are group 2). */
  private static final Pattern      CODE_OR_LINK                                  =
                                                 Pattern.compile("(?:^ {0,3}```)|<(pre|code)\\b[^<>]*+>|<a\\b" + TAG_ATTRIBUTES,
                                                                 Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);

  /** A code fence of Markdown, the opening tag of code (group 1), or a tag of another HTML block. */
  private static final Pattern      CODE_OR_BLOCK                                 =
                                                  Pattern.compile("(?:^ {0,3}```)|<(pre|code)\\b[^<>]*+>|"
                                                      + "</?(?:p|div|ul|ol|li|h[1-6]|hr|br|blockquote|table|thead|tbody|tfoot|tr|td|th)\\b[^<>]*+>",
                                                                  Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);

  private static final Pattern      CODE_FENCE                                    = Pattern.compile("^ {0,3}```", Pattern.MULTILINE);

  private static final Pattern      PRE_END                                       =
                                            Pattern.compile("</pre\\s*+>", Pattern.CASE_INSENSITIVE);

  private static final Pattern      CODE_END                                      =
                                             Pattern.compile("</code\\s*+>", Pattern.CASE_INSENSITIVE);

  private static final Pattern      LINK_END                                      =
                                             Pattern.compile("</a\\s*+>", Pattern.CASE_INSENSITIVE);

  /**
   * An attribute of a tag: its name, then its value between double quotes,
   * between single ones or without. A quote may be written {@code \"}, as a
   * model that escapes its arguments twice does.
   */
  private static final Pattern      ATTRIBUTE                                     =
                                              Pattern.compile("(?<![\\w:-])([\\w:-]++)\\s*+=\\s*+\\\\*+(?:\"([^\"]*+)\"|'([^']*+)'|([^\\s\"'>]++))");

  /** The address of a user's profile, its query or fragment left out of the username. */
  private static final Pattern      PROFILE_PATH                                  =
                                                 Pattern.compile("^[^?#]*/profile/([^/?#\\s%'\"=<>]+)/?(?:[?#].*)?$");

  /**
   * Bound name of the argument that carries a base64 file, as the document
   * tools name it.
   */
  public static final String        BASE64_FILE_BOUND_NAME                        = "base64";

  /**
   * Longest call input replaced by {@link #ARGUMENTS_NOT_READABLE_NOTE} when it
   * can't be read as a JSON object; a longer one is replaced by
   * {@link #ARGUMENTS_TOO_LARGE_NOTE}.
   */
  public static final int           MAX_PUBLISHED_INPUT_LENGTH                    = 65_536;

  /** What a published call input becomes when it is too large to be shown. */
  public static final String        ARGUMENTS_TOO_LARGE_NOTE                      = "{\"_note\":\"[arguments too large to show]\"}";

  /**
   * What a published call input becomes when it can't be read as a JSON
   * object: it is never published as is, since its content can't be checked.
   */
  public static final String        ARGUMENTS_NOT_READABLE_NOTE                   = "{\"_note\":\"[arguments not readable]\"}";

  /**
   * Header naming the agent on whose behalf the internal client calls a tool,
   * trusted under the same gate as {@link #TOOL_CONTEXT_USER_NAME_PARAM}.
   */
  public static final String        TOOL_CONTEXT_AGENT_NAME_ID_PARAM              = "agentNameId";

  /**
   * Header carried by the internal client when the call belongs to a retried
   * answer, trusted under the same gate as {@link #TOOL_CONTEXT_USER_NAME_PARAM}.
   */
  public static final String        TOOL_CONTEXT_RETRY_MESSAGE_ID_PARAM           = "retryMessageId";

  /**
   * Header of the internal client naming the login of the account that
   * executes the call; it and the other acting-identity headers are trusted
   * under the same gate as {@link #TOOL_CONTEXT_USER_NAME_PARAM}.
   */
  public static final String        TOOL_CONTEXT_ACTOR_USER_NAME_PARAM            = "actorUserName";

  /** Header of the internal client: the {@link PrincipalKind} of the actor. */
  public static final String        TOOL_CONTEXT_ACTOR_KIND_PARAM                 = "actorKind";

  /** Header of the internal client: the agent an agent account belongs to. */
  public static final String        TOOL_CONTEXT_ACTOR_AGENT_NAME_ID_PARAM        = "actorAgentNameId";

  /** Header of the internal client: the person the call is for, if any. */
  public static final String        TOOL_CONTEXT_ON_BEHALF_OF_PARAM               = "onBehalfOf";

  /**
   * Header of the internal client: the agent chain, a JSON array of agent name
   * ids ({@link #toAgentChainJson(List)}).
   */
  public static final String        TOOL_CONTEXT_AGENT_CHAIN_PARAM                = "agentChain";

  /** Header of the internal client: the {@link Origin} of the call. */
  public static final String        TOOL_CONTEXT_ORIGIN_PARAM                     = "origin";

  /**
   * Header of the internal client: the id of the only space the call may reach
   * ({@link ActingIdentity#spaceScope()}), absent when the call isn't limited.
   * Read with the other acting-identity headers only, and refused on a call
   * that sends the legacy headers alone.
   */
  public static final String        TOOL_CONTEXT_SPACE_SCOPE_PARAM                 = "spaceScope";

  /**
   * Header of the internal client: who reads the answer the call is made for
   * ({@link ActingIdentity#audience()}), absent when it isn't known. Read with
   * the other acting-identity headers only.
   */
  public static final String        TOOL_CONTEXT_AUDIENCE_PARAM                    = "audience";

  /**
   * Header of the internal client: the id of the approved proposal the call
   * runs, absent for any other call. Trusted under the same gate as
   * {@link #TOOL_CONTEXT_USER_NAME_PARAM}, copied into the trace of the call,
   * and compared with the approval the store of approvals holds for that
   * proposal: without one, it never lets a call run.
   */
  public static final String        TOOL_CONTEXT_PROPOSAL_ID_PARAM                = "proposalId";

  /**
   * Header of the internal client: the login of the person who approved the
   * proposal {@link #TOOL_CONTEXT_PROPOSAL_ID_PARAM} names, who may not be the
   * user of the call. Trusted as that header is, ignored without it, and only
   * copied into the trace of the call.
   */
  public static final String        TOOL_CONTEXT_APPROVED_BY_PARAM                = "approvedBy";

  /**
   * Header of the internal client: the id of the agent run the call was made
   * in, absent when it was made in none. Trusted as
   * {@link #TOOL_CONTEXT_PROPOSAL_ID_PARAM} is, and only copied into the trace
   * of the call.
   */
  public static final String        TOOL_CONTEXT_RUN_ID_PARAM                     = "runId";

  /**
   * Header of the internal client: the state, as the client's add-on wrote it,
   * of what the call replaces when the client read it. It can only have the
   * call refused.
   */
  public static final String        TOOL_CONTEXT_TARGET_STATE_PARAM               = "targetState";

  /**
   * Header of the internal client: its own id of the call, sent back with each
   * step of it, so that the client tells two identical calls apart. It decides
   * nothing here. See {@link #getCurrentCallId()}.
   */
  public static final String        TOOL_CONTEXT_CALL_ID_PARAM                    = "callId";

  /**
   * Header of the internal client: {@code true} when the user started the turn
   * by tapping a choice the assistant wrote, so that every call of the turn
   * that changes something asks for their approval. It can only make the
   * approval gate stricter.
   */
  public static final String        TOOL_CONTEXT_EVERY_WRITE_ASKS_PARAM           = "everyWriteAsks";

  public static final String        TOOL_CONTEXT_ID                               = UUID.randomUUID().toString();

  public static final String        TOOL_READ_SCOPE                               = "mcp.tools.read";

  public static final String        TOOL_WRITE_SCOPE                              = "mcp.tools.write";

  public static final String        TOOL_WRITE_APPROVE_SCOPE                      = "mcp.tools.writeWithApproval";

  public static final String        EVENT_TOOL_UPDATED                            = "ai-agent-tool-updated";

  public static final String        AI_AGENT_TOOL_APPROVED_PARAM                  = "approved";

  public static final String        AI_AGENT_TOOL_USERNAME_PARAM                  = "username";

  public static final String        AI_AGENT_TOOL_CONVERSATION_ID_PARAM           = "conversationId";

  /**
   * Parameter of an approval request carrying the chat turn id of the call, so
   * that the page can match the card to the call it started.
   */
  public static final String        AI_AGENT_TOOL_TURN_ID_PARAM                   = "turnId";

  /**
   * The event parameter naming the answer a retried turn answers again, which
   * the steps of that turn belong to; absent for any other call.
   */
  public static final String        AI_AGENT_TOOL_RETRY_MESSAGE_ID_PARAM          = "retryMessageId";

  /** The internal client's own id of the call, on each step of a call it named. */
  public static final String        AI_AGENT_TOOL_CALL_ID_PARAM                   = "callId";

  /**
   * Marks an approval card sent again to a page opened after it was raised
   * (EXO-97384): a page already showing its answer keeps the answer.
   */
  public static final String        AI_AGENT_TOOL_RESENT_PARAM                    = "resent";

  public static final String        AI_AGENT_TOOL_INPUT_PARAM                     = "toolInput";

  public static final String        AI_AGENT_TOOL_OUTPUT_PARAM                    = "toolOutput";

  public static final String        AI_AGENT_TOOL_TYPE_PARAM                      = "type";

  public static final String        AI_AGENT_TOOL_DURATION_PARAM                  = "duration";

  public static final String        AI_AGENT_TOOL_START_TIME_PARAM                = "startTime";

  public static final String        AI_AGENT_TOOL_ID_PARAM                        = "id";

  public static final String        AI_AGENT_TOOL_NAME_PARAM                      = "toolName";

  public static final String        AI_AGENT_TOOL_EXEC_COMPLETED_PARAM            = "completed";

  /**
   * Parameter of an approval request: how many items the user accepts one by
   * one, absent when the call is approved as a whole.
   */
  public static final String        AI_AGENT_TOOL_ITEM_COUNT_PARAM                = "itemCount";

  /** Parameter of an approval answer: the numbers of the accepted items. */
  public static final String        AI_AGENT_TOOL_ACCEPTED_ITEMS_PARAM            = "acceptedItems";

  /**
   * Parameter of an approval answer: the user said yes, without saying rightly
   * which items, so that nothing was approved.
   */
  public static final String        AI_AGENT_TOOL_CHOICE_MISSING_PARAM            = "choiceMissing";

  /**
   * Parameter of a card whose text was edited, and of its end: how many times
   * the text changed. Absent on a card never edited, which reads as 0.
   */
  public static final String        AI_AGENT_TOOL_REVISION_PARAM                  = "revision";

  /**
   * Parameter of a card whose text was edited: when its wait ends, in
   * milliseconds since the epoch, which an edit doesn't change.
   */
  public static final String        AI_AGENT_TOOL_WAITS_UNTIL_PARAM               = "waitsUntil";

  /**
   * Parameter of a card sent again because its user's answer was for an older
   * text: nothing was approved nor kept.
   */
  public static final String        AI_AGENT_TOOL_ANSWER_OUTDATED_PARAM          = "answerOutdated";

  /**
   * Parameter of each step of a call whose text was edited: the call as the
   * assistant made it, by which it recognizes it.
   */
  public static final String        AI_AGENT_TOOL_PROPOSED_INPUT_PARAM            = "proposedInput";

  /**
   * What {@link #inlineMarkdownToHtml(String)} keeps as typed: a backslash, an
   * underscore, and the stars between two letters or figures (« 10*20*30 »). An
   * HTML tag is matched first, so that nothing changes in it.
   */
  private static final Pattern      KEPT_AS_TYPED                                 =
                                                  Pattern.compile("</?[a-zA-Z][^<>]*>|\\\\|_|(?<=[\\p{L}\\p{N}])\\*++(?=[\\p{L}\\p{N}])");

  /** Tags of the blocks a text of several paragraphs may already hold. */
  private static final Pattern      BLOCK_TAG                                     =
                                              Pattern.compile("(?i)<(?:p|div|ul|ol|li|table|blockquote|pre|h[1-6])\\b");

  /** The accepted items of the call that runs in this thread. */
  private static final ThreadLocal<AcceptedItems> CURRENT_ACCEPTED_ITEMS          = new ThreadLocal<>();

  /** Characters no text holds, which Markdown gives no meaning. */
  private static final String       KEPT_BACKSLASH                                = "\uFDD0";

  private static final String       KEPT_UNDERSCORE                               = "\uFDD1";

  private static final String       KEPT_STAR                                     = "\uFDD2";

  /** Event parameter: the standing approval a call ran under, or created. */
  public static final String        AI_AGENT_TOOL_GRANT_ID_PARAM                  = "grantId";

  /** Event parameter: the owner type of the standing approval. */
  public static final String        AI_AGENT_TOOL_GRANT_OWNER_TYPE_PARAM          = "grantOwnerType";

  /** Event parameter: when the created standing approval expires (epoch ms). */
  public static final String        AI_AGENT_TOOL_GRANT_EXPIRES_AT_PARAM          = "grantExpiresAt";

  /** Event parameter: whether the approval card may offer "Always allow". */
  public static final String        AI_AGENT_TOOL_GRANTABLE_PARAM                 = "grantable";

  /** Event parameter: the longest validity, in days, the card may offer. */
  public static final String        AI_AGENT_TOOL_GRANT_MAX_DAYS_PARAM            = "grantMaxDays";

  /** Event parameter: the tool's own title, when its definition has one. */
  public static final String        AI_AGENT_TOOL_TITLE_PARAM                     = "toolTitle";

  /** Event parameter: the agent the call is made for, when known. */
  public static final String        AI_AGENT_TOOL_AGENT_NAME_ID_PARAM             = "agentNameId";

  /** Event parameter: the login of the account that executed the call. */
  public static final String        AI_AGENT_TOOL_ACTOR_USER_NAME_PARAM           = "actorUserName";

  /** Event parameter: whether that account is a person's or an agent's. */
  public static final String        AI_AGENT_TOOL_ACTOR_KIND_PARAM                = "actorKind";

  /** Event parameter: the person the call is for, absent for nobody. */
  public static final String        AI_AGENT_TOOL_ON_BEHALF_OF_PARAM              = "onBehalfOf";

  /** Event parameter: the agent chain, a JSON array of agent name ids. */
  public static final String        AI_AGENT_TOOL_AGENT_CHAIN_PARAM               = "agentChain";

  /** Event parameter: what triggered the call. */
  public static final String        AI_AGENT_TOOL_ORIGIN_PARAM                    = "origin";

  /**
   * Event parameter: the login of the person who approved this very call, on
   * its card or by approving the proposal it runs. Told from the start of the
   * tool on: absent when nobody approved the call, on its earlier steps, and
   * for a call approved, then refused before it ran. Not
   * {@link #AI_AGENT_TOOL_APPROVED_PARAM}, which is the answer to a card.
   */
  public static final String        AI_AGENT_TOOL_APPROVED_BY_PARAM               = "approvedBy";

  /**
   * Event parameter: the approved proposal the call was made for, on every step
   * traced for the call, a refusal included; absent for none, and from the
   * events the approval service itself sends for a card's request, answer and
   * end. It doesn't say that the call was
   * approved or ran: {@link #AI_AGENT_TOOL_APPROVED_BY_PARAM} does.
   */
  public static final String        AI_AGENT_TOOL_PROPOSAL_ID_PARAM               = "proposalId";

  /**
   * Event parameter: the agent run the call was made in, told on the same steps
   * as {@link #AI_AGENT_TOOL_PROPOSAL_ID_PARAM}, with or without a proposal.
   */
  public static final String        AI_AGENT_TOOL_RUN_ID_PARAM                    = "runId";

  /** Event parameter: the argument limit kind the card may offer. */
  public static final String        AI_AGENT_TOOL_GRANT_CONSTRAINT_KIND_PARAM     = "grantConstraintKind";

  /** Event parameter: the argument limit value the card may offer. */
  public static final String        AI_AGENT_TOOL_GRANT_CONSTRAINT_VALUE_PARAM    = "grantConstraintValue";

  private static final ObjectMapper OBJECT_MAPPER                                 = new ObjectMapper();

  private static final JsonMapper   CHAIN_MAPPER                                  = JsonMapper.builder().build();

  /**
   * The mapper a tool's arguments are bound with: Spring AI's
   * {@code JsonHelper}, which {@code McpToolCallbackProviderService} uses to
   * read a call input, wraps this instance. It accepts inputs the strict
   * {@link #CHAIN_MAPPER} refuses, such as trailing tokens after the object.
   */
  private static final JsonMapper   TOOL_ARGUMENTS_MAPPER                         = JacksonUtils.getDefaultJsonMapper();

  /** The request attribute holding the acting identity resolved for a call. */
  private static final String       ACTING_IDENTITY_ATTRIBUTE                     = ActingIdentity.class.getName();

  private static final String       PROFILE_TIMEZONE                              = "user.timeZone";

  static {
    // Workaround when Jackson is defined in shared library with different
    // version and without artifact jackson-datatype-jsr310
    OBJECT_MAPPER.setVisibility(VisibilityChecker.Std.defaultInstance().withFieldVisibility(JsonAutoDetect.Visibility.ANY));
  }

  /**
   * Utility class: every member is static, so it is never instantiated.
   */
  private McpToolUtils() {
  }

  /**
   * Parses one {@code ai-tool-definitions.json} resource. A {@code null} entry
   * of its {@code tools} list, or an entry with no name or no
   * {@code input_schema}, is skipped, with a WARN, and the file's other tools
   * load. A tool that declares
   * no icon takes the file's default icon, when the file declares one. A key
   * the file declares at its root and this server does not know is ignored. A
   * tool entry carrying a key this server does not know is left out, with a
   * WARN, and the file's other tools load: loaded, the tool would run with the
   * default of whatever field the key misspells, a misspelled
   * {@code require_approval} or {@code annotations} key included. The keys
   * inside {@code annotations} are read by the MCP SDK's
   * {@code ToolAnnotations}, which ignores the ones it does not know.
   *
   * @param url the resource to read
   * @return the tool definitions it declares, empty when it cannot be read
   */
  public static List<SimpleToolDefinition> parseToolDefinitions(URL url) {
    return parseToolDefinitions(url, new ArrayList<>());
  }

  /**
   * Same as {@link #parseToolDefinitions(URL)}, and adds the name of each tool
   * left out for a key this server does not know to the given collection.
   *
   * @param url              the resource to read
   * @param leftOutToolNames receives the names of the tools left out
   * @return the tool definitions it declares, empty when it cannot be read
   */
  public static List<SimpleToolDefinition> parseToolDefinitions(URL url, Collection<String> leftOutToolNames) {
    try (InputStream inputStream = url.openStream()) {
      String content = IOUtils.toString(inputStream, StandardCharsets.UTF_8);
      ToolDefinitionMethods definitionMethods = fromJsonString(content);
      if (definitionMethods == null || definitionMethods.tools() == null) {
        return Collections.emptyList();
      }
      List<SimpleToolDefinition> tools = definitionMethods.tools()
                                                          .stream()
                                                          .filter(tool -> isToolEntry(url, tool))
                                                          .filter(tool -> hasOnlyKnownProperties(url, tool, leftOutToolNames))
                                                          .toList();
      if (StringUtils.isNotBlank(definitionMethods.icon())) {
        tools.stream()
             .filter(tool -> StringUtils.isBlank(tool.getIcon()))
             .forEach(tool -> tool.setIcon(definitionMethods.icon()));
      }
      return tools;
    } catch (IOException e) {
      log.warn("An error occurred while parsing Tool Definitions from url {}", url, e);
      return Collections.emptyList();
    }
  }

  /**
   * @param value the tool definitions as a JSON string
   * @return the parsed definitions, or null when the string is blank
   */
  @SneakyThrows
  public static final ToolDefinitionMethods fromJsonString(String value) {
    if (StringUtils.isBlank(value)) {
      return null;
    }
    return OBJECT_MAPPER.readValue(value, ToolDefinitionMethods.class);
  }

  /**
   * Same as {@link #fromJsonString(String)} for the persisted form, whose
   * input schemas are base64 encoded. A saved tool carrying a key this server
   * does not know is kept, with a WARN: the persisted form is written by
   * {@link #toJsonStringBase64(ToolDefinitionMethods)} alone, so such a key
   * comes from a newer server, not from a misspelling, and dropping the tool
   * would replace the administrator's {@code require_approval} and
   * {@code disabled} with the shipped values.
   *
   * @param value the persisted tool definitions
   * @return the parsed definitions with decoded schemas, or null when blank
   */
  @SneakyThrows
  public static ToolDefinitionMethods fromJsonStringBase64(String value) {
    if (StringUtils.isBlank(value)) {
      return null;
    }
    ToolDefinitionMethods toolDefinitions = OBJECT_MAPPER.readValue(value, ToolDefinitionMethods.class);
    toolDefinitions.tools()
                   .forEach(t -> t.setInputSchema(new String(Base64.getDecoder()
                                                                   .decode(t.getInputSchema()
                                                                            .replace("\"", "")
                                                                            .getBytes()))));
    toolDefinitions.tools()
                   .stream()
                   .filter(t -> !t.unknownPropertyNames().isEmpty())
                   .forEach(t -> log.warn("The saved definition of tool '{}' carries keys this server does not know {}: "
                       + "the tool keeps its saved values and the keys are ignored", t.getName(), t.unknownPropertyNames()));
    return toolDefinitions;
  }

  /**
   * Serializes tool definitions to their persisted form, base64 encoding each
   * input schema.
   *
   * @param toolDefinitions the definitions to serialize
   * @return the JSON string to persist
   */
  @SneakyThrows
  public static String toJsonStringBase64(ToolDefinitionMethods toolDefinitions) {
    List<SimpleToolDefinition> tools = toolDefinitions.tools()
                                                      .stream()
                                                      .map(SimpleToolDefinition::new)
                                                      .toList();
    tools.forEach(t -> t.setInputSchema(new String(Base64.getEncoder().encode(t.getInputSchema().getBytes()))));
    return OBJECT_MAPPER.writeValueAsString(new ToolDefinitionMethods(tools));
  }

  /**
   * Parses one {@code ai-tool-definition-upgrades.json} resource. A file that
   * cannot be read or parsed is ignored with a WARN, so a broken upgrade list
   * never keeps the server from starting: the saved definitions are then kept,
   * as on a server that does not read these files. A {@code null} entry of
   * its {@code tools} list is skipped.
   *
   * @param url the resource to read
   * @return the upgrade entries it declares, never null, empty when it cannot
   *         be read or declares none
   */
  public static List<ToolDefinitionUpgrade> parseToolDefinitionUpgrades(URL url) {
    try (InputStream inputStream = url.openStream()) {
      ToolDefinitionUpgrades upgrades = CHAIN_MAPPER.readValue(inputStream, ToolDefinitionUpgrades.class);
      return upgrades == null || upgrades.tools() == null ? Collections.emptyList() :
                                                          upgrades.tools().stream().filter(Objects::nonNull).toList();
    } catch (IOException | JacksonException e) {
      log.warn("The tool definition upgrades of {} are ignored: the file can't be read ({})", url, e.getMessage());
      log.debug("Tool definition upgrades read failure", e);
      return Collections.emptyList();
    }
  }

  /**
   * Computes the digest that identifies a tool definition's text in an
   * {@code ai-tool-definition-upgrades.json} file: the lowercase hexadecimal
   * SHA-256 of the UTF-8 bytes of the compact JSON object
   * {@code {"description": <description>, "input_schema": <input schema>}},
   * with the keys of every object, at every level, in sorted order. Whitespace
   * and the order of keys in the add-on's file therefore don't change it. It
   * is the digest of what {@code jq -jcS '{description, input_schema}'} prints
   * for the tool's entry of an {@code ai-tool-definitions.json} file, for
   * schemas made of strings, integers, booleans, nulls, arrays and objects;
   * any number other than an integer (a decimal, an exponent), a control
   * character other than {@code \b \f \n \r \t}, or U+007F may be written
   * differently by the two. A digest that does not match leaves the saved
   * definition as it is.
   *
   * @param description the tool's description, may be null
   * @param inputSchema the tool's input schema as a JSON string, may be null
   * @return the digest, 64 lowercase hexadecimal characters
   * @throws IllegalArgumentException when the input schema is not JSON
   */
  public static String definitionDigest(String description, String inputSchema) {
    JsonNode schemaNode;
    try {
      schemaNode = inputSchema == null ? CHAIN_MAPPER.nullNode() : CHAIN_MAPPER.readTree(inputSchema);
    } catch (JacksonException e) {
      throw new IllegalArgumentException("The input schema is not JSON", e);
    }
    ObjectNode definition = CHAIN_MAPPER.createObjectNode();
    definition.put("description", description);
    definition.set("input_schema", schemaNode == null ? CHAIN_MAPPER.nullNode() : schemaNode);
    String canonicalJson = CHAIN_MAPPER.writeValueAsString(withSortedKeys(definition));
    try {
      byte[] hash = MessageDigest.getInstance("SHA-256").digest(canonicalJson.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hash);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available", e);
    }
  }

  /**
   * @param node a JSON tree
   * @return a copy of the tree whose objects, at every level, list their keys
   *         in sorted order
   */
  private static JsonNode withSortedKeys(JsonNode node) {
    if (node.isObject()) {
      ObjectNode sorted = CHAIN_MAPPER.createObjectNode();
      List<Map.Entry<String, JsonNode>> properties = new ArrayList<>(node.properties());
      properties.sort(Map.Entry.comparingByKey());
      properties.forEach(property -> sorted.set(property.getKey(), withSortedKeys(property.getValue())));
      return sorted;
    } else if (node.isArray()) {
      ArrayNode array = CHAIN_MAPPER.createArrayNode();
      node.values().forEach(value -> array.add(withSortedKeys(value)));
      return array;
    } else {
      return node;
    }
  }

  /**
   * @param url  the file the entry is declared in
   * @param tool an entry of that file's {@code tools} list
   * @return true when the entry is a tool, with a name and an input schema;
   *         false when it is {@code null} or lacks either, after a WARN naming
   *         the file and, when it has one, the tool
   */
  private static boolean isToolEntry(URL url, SimpleToolDefinition tool) {
    if (tool == null) {
      log.warn("A null tool entry of {} is skipped: the file's other tools are loaded", url);
      return false;
    } else if (StringUtils.isBlank(tool.getName()) || tool.getInputSchema() == null) {
      log.warn("Tool entry '{}' of {} is skipped: it declares no name or no input_schema. The file's other tools are loaded",
               tool.getName(),
               url);
      return false;
    } else {
      return true;
    }
  }

  /**
   * @param url              the file the tool is declared in
   * @param tool             a tool entry of that file
   * @param leftOutToolNames receives the tool's name when it is left out
   * @return true when the entry carries only keys this server knows, else
   *         false, after a WARN naming the file, the tool and the keys
   */
  private static boolean hasOnlyKnownProperties(URL url, SimpleToolDefinition tool, Collection<String> leftOutToolNames) {
    if (tool.unknownPropertyNames().isEmpty()) {
      return true;
    }
    log.warn("Tool '{}' of {} is not loaded: its definition carries keys this server does not know {}. "
        + "The file's other tools are loaded, and its saved values are kept", tool.getName(), url, tool.unknownPropertyNames());
    leftOutToolNames.add(tool.getName());
    return false;
  }

  /**
   * @param name a Java method name
   * @return its snake-case form, which is the MCP tool name
   */
  public static String toSnakeCase(String name) {
    if (name == null || name.isEmpty()) {
      return name;
    }
    StringBuilder snakeCaseBuilder = new StringBuilder();
    snakeCaseBuilder.append(Character.toLowerCase(name.charAt(0)));
    for (int i = 1; i < name.length(); i++) {
      char currentChar = name.charAt(i);
      if (Character.isUpperCase(currentChar)) {
        snakeCaseBuilder.append('_');
        snakeCaseBuilder.append(Character.toLowerCase(currentChar));
      } else {
        snakeCaseBuilder.append(currentChar);
      }
    }
    return snakeCaseBuilder.toString();
  }

  /**
   * @param name a snake-case name
   * @return its camel-case form
   */
  public static String toCamelCase(String name) {
    if (name == null || name.isEmpty()) {
      return name;
    }
    StringBuilder camelCaseBuilder = new StringBuilder();
    boolean capitalizeNext = false;

    for (int i = 0; i < name.length(); i++) {
      char currentChar = name.charAt(i);
      if (currentChar == '_') {
        capitalizeNext = true;
      } else {
        if (capitalizeNext) {
          camelCaseBuilder.append(Character.toUpperCase(currentChar));
          capitalizeNext = false;
        } else {
          camelCaseBuilder.append(currentChar);
        }
      }
    }
    return camelCaseBuilder.toString();
  }

  /**
   * Reads a private field of a Spring AI {@link MethodToolCallback}, which
   * exposes no accessor for the tool object and method it wraps.
   *
   * @param toolCallback the callback to introspect
   * @param fieldName    the field to read
   * @return the field value
   * @throws NoSuchFieldException   when the field does not exist
   * @throws IllegalAccessException when it cannot be read
   */
  public static Object getMethodToolFieldValue(MethodToolCallback toolCallback, String fieldName) throws NoSuchFieldException,
                                                                                                  IllegalAccessException {
    Field field = MethodToolCallback.class.getDeclaredField(fieldName);
    field.setAccessible(true); // NOSONAR
    return field.get(toolCallback);
  }

  /**
   * Resolves the user on behalf of whom the current Tool is executed: the
   * kernel {@link ConversationState} identity when set, else, for the internal
   * client-credentials call only, the {@link #TOOL_CONTEXT_USER_NAME_PARAM}
   * request header, else the authenticated principal. The header is trusted
   * under the gate of {@link #getInternalToolCallRequest()} and nowhere else;
   * the internal call is recognized by the OAuth client that owns the token
   * ({@link #isInternalClientAuthentication(Authentication)}), never by the
   * token subject, so a user whose login happens to be the internal client id
   * is just that user.
   *
   * @return the user name, or null when no user can be resolved
   */
  public static String getCurrentUserName() {
    if (ConversationState.getCurrent() != null
        && ConversationState.getCurrent().getIdentity() != null) {
      return ConversationState.getCurrent().getIdentity().getUserId();
    }
    // SecurityContextHolder.getContext() never returns null: every strategy
    // creates an empty context when none is bound to the thread
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication == null) {
      return null;
    } else if (isInternalClientAuthentication(authentication)) {
      // Coming from internally authenticated call using 'client_credentials'
      // OAuth mechanism: the end user is carried in the request header
      HttpServletRequest request = getInternalToolCallRequest();
      String userName = request == null ? null : request.getHeader(TOOL_CONTEXT_USER_NAME_PARAM);
      return StringUtils.isBlank(userName) ? null : userName;
    } else {
      return authentication.getName();
    }
  }

  /**
   * Resolves who executes the current Tool call, for whom, through which
   * agents and on which trigger. For the internal client-credentials call
   * only (the gate of {@link #getInternalToolCallRequest()}), the identity is
   * read from its headers: the acting-identity headers when it sends them,
   * else the legacy {@link #TOOL_CONTEXT_USER_NAME_PARAM} and
   * {@link #TOOL_CONTEXT_AGENT_NAME_ID_PARAM} ones, the person in a chat with
   * the named agent appended, or with the named source scope (a value holding
   * {@value ActingIdentity#SOURCE_SCOPE_SEPARATOR}, never an agent hop). For
   * any other caller the identity is the token's user acting for themself
   * through an external client, whatever headers it sends. The identity is
   * resolved once per request and kept as a request attribute, so a tool
   * reading it during the call sees the one the server checked. The space
   * scope ({@link #TOOL_CONTEXT_SPACE_SCOPE_PARAM}) is part of the identity the
   * internal client sends, so an external client can neither set nor lift it.
   *
   * @return the acting identity, or null when no user can be resolved
   * @throws IllegalStateException when the internal client sends an identity
   *                                 the server refuses: an incomplete or
   *                                 malformed one, an agent account acting
   *                                 for a person, a space scope that isn't a
   *                                 space id, or a space scope with the legacy
   *                                 headers alone
   */
  public static ActingIdentity getCurrentActingIdentity() {
    RequestAttributes requestAttributes = RequestContextHolder.getRequestAttributes();
    Object cached = requestAttributes == null ? null :
                                              requestAttributes.getAttribute(ACTING_IDENTITY_ATTRIBUTE,
                                                                             RequestAttributes.SCOPE_REQUEST);
    if (cached instanceof ActingIdentity actingIdentity) {
      return actingIdentity;
    }
    ActingIdentity actingIdentity = resolveActingIdentity();
    if (requestAttributes != null && actingIdentity != null) {
      requestAttributes.setAttribute(ACTING_IDENTITY_ATTRIBUTE, actingIdentity, RequestAttributes.SCOPE_REQUEST);
    }
    return actingIdentity;
  }

  /**
   * Serializes an agent chain the way the acting-identity header and the
   * execution events carry it: a JSON array, since an agent name id may hold
   * a comma.
   *
   * @param chain the agent name ids, may be null
   * @return the JSON array, {@code []} for a null chain
   */
  @SneakyThrows
  public static String toAgentChainJson(List<String> chain) {
    return CHAIN_MAPPER.writeValueAsString(chain == null ? List.of() : chain);
  }

  /**
   * Parses an agent chain serialized by {@link #toAgentChainJson(List)}.
   *
   * @param value the JSON array
   * @return the agent name ids, in order
   * @throws IllegalArgumentException when the value isn't a JSON array of
   *                                    agent name ids: blank, not an array,
   *                                    an element that isn't a string, or one
   *                                    that is blank or holds
   *                                    {@value ActingIdentity#SOURCE_SCOPE_SEPARATOR}
   */
  public static List<String> parseAgentChain(String value) {
    if (StringUtils.isBlank(value)) {
      throw new IllegalArgumentException("No agent chain");
    }
    JsonNode node;
    try {
      node = CHAIN_MAPPER.readTree(value);
    } catch (JacksonException e) {
      throw new IllegalArgumentException("The agent chain isn't JSON", e);
    }
    if (node == null || !node.isArray()) {
      throw new IllegalArgumentException("The agent chain isn't a JSON array");
    }
    List<String> chain = new ArrayList<>();
    for (JsonNode element : node) {
      if (!element.isString()
          || StringUtils.isBlank(element.stringValue())
          || element.stringValue().contains(ActingIdentity.SOURCE_SCOPE_SEPARATOR)) {
        throw new IllegalArgumentException("The agent chain holds an element that isn't an agent name id");
      }
      chain.add(element.stringValue());
    }
    return chain;
  }

  /**
   * Resolves the acting identity of the current call without the request
   * attribute, see {@link #getCurrentActingIdentity()}.
   *
   * @return the acting identity, or null when no user can be resolved
   */
  private static ActingIdentity resolveActingIdentity() {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication == null) {
      return null;
    } else if (isInternalClientAuthentication(authentication)) {
      HttpServletRequest request = getInternalToolCallRequest();
      String userName = request == null ? null : StringUtils.trimToNull(request.getHeader(TOOL_CONTEXT_USER_NAME_PARAM));
      if (userName == null) {
        return null;
      } else if (request.getHeader(TOOL_CONTEXT_ACTOR_KIND_PARAM) == null) {
        if (request.getHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM) != null) {
          // a limit the legacy identity can't carry is refused, never dropped
          throw new IllegalStateException("The acting identity of the call is refused: a space scope comes only with the acting identity headers");
        }
        return legacyActingIdentity(userName, StringUtils.trimToNull(request.getHeader(TOOL_CONTEXT_AGENT_NAME_ID_PARAM)));
      } else {
        return headerActingIdentity(request);
      }
    } else {
      return StringUtils.isBlank(authentication.getName()) ? null : ActingIdentity.external(authentication.getName());
    }
  }

  /**
   * Builds the acting identity of an internal client that sends only the
   * legacy headers: the person in a chat, with the named agent appended, or
   * with the named source scope, which is never an agent hop.
   *
   * @param userName    the user header
   * @param agentNameId the agent header, may be null
   * @return the acting identity
   */
  private static ActingIdentity legacyActingIdentity(String userName, String agentNameId) {
    ActingIdentity person = ActingIdentity.person(userName, Origin.CHAT);
    if (agentNameId == null) {
      return person;
    } else if (agentNameId.contains(ActingIdentity.SOURCE_SCOPE_SEPARATOR)) {
      return person.withGrantScope(agentNameId);
    } else {
      return person.withHop(agentNameId);
    }
  }

  /**
   * Builds the acting identity the internal client sends in its headers.
   *
   * @param request the internal client's request
   * @return the acting identity
   * @throws IllegalStateException when the headers are incomplete or
   *                                 malformed, or name a combination the model
   *                                 refuses
   */
  private static ActingIdentity headerActingIdentity(HttpServletRequest request) {
    try {
      PrincipalRef actor = new PrincipalRef(toEnum(PrincipalKind.class, request.getHeader(TOOL_CONTEXT_ACTOR_KIND_PARAM)),
                                            StringUtils.trimToNull(request.getHeader(TOOL_CONTEXT_ACTOR_USER_NAME_PARAM)),
                                            StringUtils.trimToNull(request.getHeader(TOOL_CONTEXT_ACTOR_AGENT_NAME_ID_PARAM)));
      ActingIdentity identity = new ActingIdentity(actor,
                                                   StringUtils.trimToNull(request.getHeader(TOOL_CONTEXT_ON_BEHALF_OF_PARAM)),
                                                   parseAgentChain(request.getHeader(TOOL_CONTEXT_AGENT_CHAIN_PARAM)),
                                                   toEnum(Origin.class, request.getHeader(TOOL_CONTEXT_ORIGIN_PARAM)),
                                                   request.getHeader(TOOL_CONTEXT_AGENT_NAME_ID_PARAM),
                                                   parseSpaceScope(request.getHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM)),
                                                   parseAudience(request.getHeader(TOOL_CONTEXT_AUDIENCE_PARAM)));
      if (actor.kind() == PrincipalKind.AGENT && !announcesItsOwnAgentUserScope(identity)) {
        throw new IllegalArgumentException("agent account '%s' announces the grant scope '%s' instead of its own".formatted(actor.username(),
                                                                                                                           identity.grantScope()));
      }
      return identity;
    } catch (IllegalArgumentException e) {
      throw new IllegalStateException("The acting identity of the call is refused: %s".formatted(e.getMessage()), e);
    }
  }

  /**
   * Tells whether an agent account announces the grant scope of its own
   * account: {@value ActingIdentity#AGENT_USER_SCOPE_PREFIX} and its login,
   * or, for a call limited to one space, that scope followed by
   * {@value ActingIdentity#AGENT_USER_SPACE_SEPARATOR} and the id of that
   * same space, the scope of the grants given to the account in that space.
   * Any other scope, another account's or another space's, would make the
   * call run under grants that aren't the account's own there.
   *
   * @param identity an agent account's acting identity
   * @return true when its grant scope is one of the two forms of its own
   */
  private static boolean announcesItsOwnAgentUserScope(ActingIdentity identity) {
    String accountScope = ActingIdentity.AGENT_USER_SCOPE_PREFIX + identity.actor().username();
    String grantScope = identity.grantScope();
    return accountScope.equals(grantScope)
           || identity.spaceScope() != null
              && (accountScope + ActingIdentity.AGENT_USER_SPACE_SEPARATOR + identity.spaceScope()).equals(grantScope);
  }

  /**
   * Parses the space scope header: absent means no limit, anything else must be
   * a space id written in plain decimal digits.
   *
   * @param value the header value, may be null
   * @return the space id, or null when the header is absent
   * @throws IllegalArgumentException when the header is present and isn't a
   *                                    positive decimal number
   */
  private static Long parseSpaceScope(String value) {
    if (value == null) {
      return null;
    } else if (!value.matches("[1-9]\\d{0,18}")) {
      throw new IllegalArgumentException("The space scope '%s' isn't a space id".formatted(value));
    }
    try {
      return Long.valueOf(value);
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("The space scope '%s' isn't a space id".formatted(value), e);
    }
  }

  /**
   * @param value the audience header, may be null
   * @return who reads the answer, null when the header is absent
   * @throws IllegalArgumentException when the header is present and names none
   */
  private static AnswerAudience parseAudience(String value) {
    return value == null ? null : toEnum(AnswerAudience.class, value);
  }

  /**
   * @param <E>       the enum type
   * @param enumClass the enum class
   * @param value     the header value
   * @return the constant the value names
   * @throws IllegalArgumentException when the value is missing or names none
   */
  private static <E extends Enum<E>> E toEnum(Class<E> enumClass, String value) {
    if (StringUtils.isBlank(value)) {
      throw new IllegalArgumentException("No %s".formatted(enumClass.getSimpleName()));
    }
    return Enum.valueOf(enumClass, value.trim());
  }

  /**
   * Resolves the AI chat conversation in which the current Tool is executed.
   * The id travels in the {@link #TOOL_CONTEXT_CONVERSATION_ID_PARAM} request
   * header set by the internal MCP client and is trusted under exactly the
   * same gate as the user name ({@link #getInternalToolCallRequest()}): any
   * other caller, an external OAuth MCP client for instance, gets null
   * whatever it sends, so it can never choose the conversation its Tool
   * executions are recorded in.
   *
   * @return the conversation id, or null when the call isn't the internal
   *         client's or carries no conversation
   */
  public static String getCurrentConversationId() {
    HttpServletRequest request = getInternalToolCallRequest();
    return request == null ? null : StringUtils.trimToNull(request.getHeader(TOOL_CONTEXT_CONVERSATION_ID_PARAM));
  }

  /**
   * Resolves the chat turn that started the current Tool call, from the
   * {@link #TOOL_CONTEXT_TURN_ID_PARAM} header of the internal client only
   * ({@link #getInternalToolCallRequest()}). The value is client-controlled:
   * it is only echoed back, as an opaque correlation value, to the channel of
   * the requesting user and on the {@code ai-agent-tool-execution} event, and
   * lets that user's stopped answer end its own calls. It also narrows the one
   * call the approval of a proposal covers, and by itself never decides a
   * grant, an approval or an identity.
   *
   * @return the turn id, or null when the call isn't the internal client's,
   *         carries none or one longer than {@link #MAX_TURN_ID_LENGTH}
   */
  public static String getCurrentTurnId() {
    HttpServletRequest request = getInternalToolCallRequest();
    return request == null ? null : normalizeTurnId(request.getHeader(TOOL_CONTEXT_TURN_ID_PARAM));
  }

  /**
   * Bounds a client-supplied turn id.
   *
   * @param turnId the raw value, may be null
   * @return the trimmed value, or null when blank or longer than
   *         {@link #MAX_TURN_ID_LENGTH}
   */
  public static String normalizeTurnId(String turnId) {
    String trimmed = StringUtils.trimToNull(turnId);
    return trimmed != null && trimmed.length() <= MAX_TURN_ID_LENGTH ? trimmed : null;
  }

  /**
   * Prepares a call input for publication to the chat, to the platform
   * listeners and to the logs: an argument is matched on the name the tool
   * binds it to, {@link #toCamelCase(String)} of its name, so that every
   * spelling a tool accepts is caught. Each top-level string argument whose
   * bound name ends with {@value #BASE64_IMAGE_BOUND_NAME_SUFFIX} is replaced
   * by {@code [image, <size>]}, and the one whose bound name is exactly
   * {@value #BASE64_FILE_BOUND_NAME} by {@code [file, <size>]}, the size being
   * the decoded one (KB below 1 MB, otherwise MB with one decimal). A password
   * ({@link #isPassword(String)}) that isn't empty is replaced by
   * {@value #HIDDEN_PASSWORD}. Every
   * input is parsed, whatever its length, with the mapper the tool's arguments
   * are bound with (Spring AI's default mapper), so an input the tool
   * accepts is read the same way here, and argument names are read once
   * parsed: a name written with a JSON escape, in another case or with
   * underscores the binding drops is found too. An input without such an
   * argument is returned as is, never re-serialised, when it is exactly one
   * JSON object; one the tool reads with something after the object is
   * returned as the object it reads, re-serialised, so the rest is never
   * published. The publication fails closed: an input that can't be read as a
   * JSON object is never returned as is, but replaced by
   * {@link #ARGUMENTS_NOT_READABLE_NOTE}, or by
   * {@link #ARGUMENTS_TOO_LARGE_NOTE} when longer than
   * {@value #MAX_PUBLISHED_INPUT_LENGTH} characters. It is meant for what is
   * published only: the input a tool runs on, or a grant is matched on, must
   * not go through it.
   *
   * @param toolInput the call input, may be null
   * @return the input to publish
   */
  public static String redactBase64ForPublication(String toolInput) {
    if (toolInput == null) {
      return null;
    }
    JsonNode node;
    try {
      node = TOOL_ARGUMENTS_MAPPER.readTree(toolInput);
    } catch (JacksonException e) {
      node = null;
    }
    if (node == null || !node.isObject()) {
      return toolInput.length() > MAX_PUBLISHED_INPUT_LENGTH ? ARGUMENTS_TOO_LARGE_NOTE : ARGUMENTS_NOT_READABLE_NOTE;
    }
    ObjectNode object = (ObjectNode) node;
    List<String> redacted = new ArrayList<>();
    for (String name : object.propertyNames()) {
      if (base64Kind(name) != null && object.get(name).isString() || isPassword(name) && !isEmpty(object.get(name))) {
        redacted.add(name);
      }
    }
    if (redacted.isEmpty() && isSingleJsonValue(toolInput)) {
      return toolInput;
    }
    for (String name : redacted) {
      object.put(name,
                 isPassword(name) ? HIDDEN_PASSWORD :
                                  "[%s, %s]".formatted(base64Kind(name), formatDecodedSize(object.get(name).stringValue())));
    }
    return CHAIN_MAPPER.writeValueAsString(object);
  }

  /**
   * Tells whether an argument carries a password, from the name the tool binds
   * it to ({@link #toCamelCase(String)} of the argument name).
   *
   * @param name the argument name, as the caller sent it
   * @return true when its value must never be shown
   */
  public static boolean isPassword(String name) {
    return PASSWORD_BOUND_NAME.equalsIgnoreCase(toCamelCase(name));
  }

  /**
   * @param value an argument's value
   * @return true when it gives none: null or a blank text
   */
  private static boolean isEmpty(JsonNode value) {
    return value.isNull() || value.isString() && StringUtils.isBlank(value.stringValue());
  }

  /**
   * Tells whether a text is exactly one JSON value, with nothing after it, as
   * the strict {@link #CHAIN_MAPPER} reads it.
   *
   * @param text the text to check
   * @return true when the whole text is one JSON value
   */
  private static boolean isSingleJsonValue(String text) {
    try {
      CHAIN_MAPPER.readTree(text);
      return true;
    } catch (JacksonException e) {
      return false;
    }
  }


  /**
   * Tells what base64 content an argument carries, from the name the tool
   * binds it to ({@link #toCamelCase(String)} of the argument name).
   *
   * @param name the argument name, as the caller sent it
   * @return {@code file} for the bound name {@value #BASE64_FILE_BOUND_NAME},
   *         {@code image} for a bound name ending with
   *         {@value #BASE64_IMAGE_BOUND_NAME_SUFFIX}, null otherwise
   */
  private static String base64Kind(String name) {
    String boundName = toCamelCase(name);
    if (BASE64_FILE_BOUND_NAME.equals(boundName)) {
      return "file";
    }
    return boundName != null && boundName.endsWith(BASE64_IMAGE_BOUND_NAME_SUFFIX) ? "image" : null;
  }

  /**
   * Approximates the decoded size of a base64 value, ignoring a {@code data:}
   * prefix and whitespace, and renders it as {@code 12 KB} below 1 MB or as
   * {@code 2.0 MB}.
   *
   * @param base64 the base64 value, a data URI accepted
   * @return the rendered size
   */
  private static String formatDecodedSize(String base64) {
    int start = base64.startsWith("data:") ? base64.indexOf(',') + 1 : 0;
    long length = 0;
    int padding = 0;
    for (int i = start; i < base64.length(); i++) {
      char c = base64.charAt(i);
      if (!Character.isWhitespace(c)) {
        length++;
        padding = c == '=' ? padding + 1 : 0;
      }
    }
    long bytes = Math.max(0, length * 3 / 4 - padding);
    if (bytes < 1024L * 1024L) {
      return "%d KB".formatted(Math.max(1, (bytes + 1023) / 1024));
    }
    return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
  }

  /**
   * Resolves the agent on whose behalf the current Tool is executed, from the
   * {@link #TOOL_CONTEXT_AGENT_NAME_ID_PARAM} header of the internal client
   * only ({@link #getInternalToolCallRequest()}): any other caller gets null,
   * so an external client can never claim the agent a standing approval names.
   *
   * @return the agent name id, or null when unknown
   */
  public static String getCurrentAgentNameId() {
    HttpServletRequest request = getInternalToolCallRequest();
    return request == null ? null : StringUtils.trimToNull(request.getHeader(TOOL_CONTEXT_AGENT_NAME_ID_PARAM));
  }

  /**
   * Tells whether the current Tool call belongs to a retried answer, from the
   * {@link #TOOL_CONTEXT_RETRY_MESSAGE_ID_PARAM} header of the internal client
   * only. The answer can only make the approval gate stricter (no standing
   * approval applies to a retried answer), so no caller gains anything by
   * sending it, and an external client's header is ignored like the others.
   *
   * @return true when the internal client marked the call as a retry
   */
  public static boolean isCurrentCallRetry() {
    HttpServletRequest request = getInternalToolCallRequest();
    return request != null && StringUtils.isNotBlank(request.getHeader(TOOL_CONTEXT_RETRY_MESSAGE_ID_PARAM));
  }

  /**
   * Resolves the answer the turn of the current Tool call answers again, from
   * the {@link #TOOL_CONTEXT_RETRY_MESSAGE_ID_PARAM} header of the internal
   * client only. It is only echoed on the {@code ai-agent-tool-execution}
   * event and to the channel of the requesting user, and decides no right.
   *
   * @return the id of the retried answer, or null when the call isn't the
   *         internal client's or belongs to no retried answer
   */
  public static Long getCurrentRetryMessageId() {
    HttpServletRequest request = getInternalToolCallRequest();
    long retryMessageId = request == null ? 0 : NumberUtils.toLong(request.getHeader(TOOL_CONTEXT_RETRY_MESSAGE_ID_PARAM));
    return retryMessageId > 0 ? retryMessageId : null;
  }

  /**
   * Tells whether every write of the turn the current Tool call belongs to
   * must be approved on a card, from the
   * {@link #TOOL_CONTEXT_EVERY_WRITE_ASKS_PARAM} header of the internal client
   * only ({@link #getInternalToolCallRequest()}).
   *
   * @return true when the internal client asked for it
   */
  public static boolean isEveryWriteAsked() {
    HttpServletRequest request = getInternalToolCallRequest();
    return request != null && Boolean.parseBoolean(StringUtils.trim(request.getHeader(TOOL_CONTEXT_EVERY_WRITE_ASKS_PARAM)));
  }

  /**
   * Resolves the approved proposal the current Tool call runs, from the
   * {@link #TOOL_CONTEXT_PROPOSAL_ID_PARAM} header of the internal client only
   * ({@link #getInternalToolCallRequest()}). It is told on the
   * {@code ai-agent-tool-execution} event, and names the approval the call
   * claims: the call runs without a card only when the store of approvals
   * holds that approval for this very call. By itself it never decides a
   * grant, an approval or an identity.
   *
   * @return the proposal id, or null when the call isn't the internal
   *         client's, runs no proposal or names an invalid one
   */
  public static Long getCurrentProposalId() {
    return getInternalIdHeader(TOOL_CONTEXT_PROPOSAL_ID_PARAM);
  }

  /**
   * Resolves who approved the proposal the current Tool call runs, from the
   * {@link #TOOL_CONTEXT_APPROVED_BY_PARAM} header, read as
   * {@link #getCurrentProposalId()} is and only told on the event.
   *
   * @return the login of the approver, or null when unknown or when the call
   *         names no proposal
   */
  public static String getCurrentProposalApprover() {
    if (getCurrentProposalId() == null) {
      return null;
    }
    HttpServletRequest request = getInternalToolCallRequest();
    return request == null ? null : StringUtils.trimToNull(request.getHeader(TOOL_CONTEXT_APPROVED_BY_PARAM));
  }

  /**
   * Resolves which items of the current Tool call are accepted, from the
   * {@link #TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM} header of the internal client
   * only ({@link #getInternalToolCallRequest()}).
   *
   * @return the accepted items, or null when the call came with none or with
   *         a value that can't be read: never read as all of them, nor used
   *         for a call whose user chooses them on a card
   */
  public static AcceptedItems getAcceptedItemsHeader() {
    HttpServletRequest request = getInternalToolCallRequest();
    return request == null ? null : AcceptedItems.ofValue(request.getHeader(TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM));
  }

  /**
   * Tells whether the internal client named the accepted items beside the
   * current Tool call, rightly or not: a value that can't be read is a choice
   * that got lost, not the absence of one.
   *
   * @return true when the call came with the
   *         {@link #TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM} header
   */
  public static boolean hasAcceptedItemsHeader() {
    return hasInternalHeader(TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM);
  }

  /**
   * Tells whether the internal client says the current Tool call runs a
   * request, whether or not {@link #getCurrentProposalId()} can read its
   * number.
   *
   * @return true when the call came with the
   *         {@link #TOOL_CONTEXT_PROPOSAL_ID_PARAM} header
   */
  public static boolean hasProposalHeader() {
    return hasInternalHeader(TOOL_CONTEXT_PROPOSAL_ID_PARAM);
  }

  /**
   * @param name a header's name
   * @return whether the internal client sent it, whatever its value
   */
  private static boolean hasInternalHeader(String name) {
    HttpServletRequest request = getInternalToolCallRequest();
    return request != null && request.getHeader(name) != null;
  }

  /**
   * Tells a tool whose items are accepted one by one which ones it may write.
   * Read from the tool method only, in the thread that called it.
   *
   * @return the accepted items of the call that runs, or null when nobody said
   *         which: the tool then writes nothing
   */
  public static AcceptedItems getCurrentAcceptedItems() {
    return CURRENT_ACCEPTED_ITEMS.get();
  }

  /**
   * Runs a tool with the accepted items of its call, and with those only: a
   * call made within another one never reads the other's.
   *
   * @param acceptedItems the accepted items, null when the call has none
   * @param toolCall the run of the tool
   * @return the tool output
   */
  public static String callWithAcceptedItems(AcceptedItems acceptedItems, Supplier<String> toolCall) {
    AcceptedItems outerItems = CURRENT_ACCEPTED_ITEMS.get();
    setCurrentAcceptedItems(acceptedItems);
    try {
      return toolCall.get();
    } finally {
      setCurrentAcceptedItems(outerItems);
    }
  }

  /**
   * @param acceptedItems the accepted items of the call that runs from now on
   *          in this thread, null for none
   */
  private static void setCurrentAcceptedItems(AcceptedItems acceptedItems) {
    if (acceptedItems == null) {
      CURRENT_ACCEPTED_ITEMS.remove();
    } else {
      CURRENT_ACCEPTED_ITEMS.set(acceptedItems);
    }
  }

  /**
   * Resolves the agent run the current Tool call is made in, from the
   * {@link #TOOL_CONTEXT_RUN_ID_PARAM} header, read as
   * {@link #getCurrentProposalId()} is and only told on the event.
   *
   * @return the run id, or null when unknown
   */
  public static Long getCurrentRunId() {
    return getInternalIdHeader(TOOL_CONTEXT_RUN_ID_PARAM);
  }

  /**
   * Resolves the internal client's own id of the current Tool call, from the
   * {@link #TOOL_CONTEXT_CALL_ID_PARAM} header of that client only.
   *
   * @return the id, or null when the call came with none or with one longer
   *         than {@link #MAX_TURN_ID_LENGTH}
   */
  public static String getCurrentCallId() {
    HttpServletRequest request = getInternalToolCallRequest();
    return request == null ? null : normalizeTurnId(request.getHeader(TOOL_CONTEXT_CALL_ID_PARAM));
  }

  /**
   * Resolves the state of what the current Tool call replaces, as the internal
   * client read it, from the {@link #TOOL_CONTEXT_TARGET_STATE_PARAM} header
   * of that client only ({@link #getInternalToolCallRequest()}). It can only
   * make the call refused, when the target has another state by now.
   *
   * @return the state, or null when the call came with none
   */
  public static String getCurrentTargetState() {
    HttpServletRequest request = getInternalToolCallRequest();
    return request == null ? null : StringUtils.trimToNull(request.getHeader(TOOL_CONTEXT_TARGET_STATE_PARAM));
  }

  /**
   * @param name a header of the internal client holding a technical id
   * @return the id, or null when the call isn't the internal client's or the
   *         header is missing or isn't a positive number
   */
  private static Long getInternalIdHeader(String name) {
    HttpServletRequest request = getInternalToolCallRequest();
    String value = request == null ? null : StringUtils.trimToNull(request.getHeader(name));
    if (value == null) {
      return null;
    }
    try {
      long id = Long.parseLong(value);
      return id > 0 ? id : null;
    } catch (NumberFormatException e) {
      return null;
    }
  }

  /**
   * Reads the OAuth client that owns the bearer token of a call.
   *
   * @param authentication the current {@link Authentication}, may be null
   * @return the client id, or null when the call isn't a bearer-token call
   */
  public static String getClientId(Authentication authentication) {
    if (!(authentication instanceof BearerTokenAuthentication bearerTokenAuthentication)) {
      return null;
    }
    Object clientId = bearerTokenAuthentication.getTokenAttributes().get(OAuth2TokenIntrospectionClaimNames.CLIENT_ID);
    return clientId == null ? null : clientId.toString();
  }

  /**
   * Returns the current servlet request only when it is the internal
   * client-credentials call (a bearer token owned by the OAuth client
   * {@link #MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID}, see
   * {@link #isInternalClientAuthentication(Authentication)}) carrying a
   * {@link #TOOL_CONTEXT_ID_PARAM} header equal to the JVM-private
   * {@link #TOOL_CONTEXT_ID}. That is the only caller whose context headers
   * (user name, conversation id) are trusted.
   *
   * @return the request, or null for any other caller or outside a request
   */
  private static HttpServletRequest getInternalToolCallRequest() {
    if (!isInternalClientAuthentication(SecurityContextHolder.getContext().getAuthentication())) {
      return null;
    } else if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes servletRequestAttributes) {
      HttpServletRequest request = servletRequestAttributes.getRequest();
      return isInternalToolContextId(request.getHeader(TOOL_CONTEXT_ID_PARAM)) ? request : null;
    } else {
      return null;
    }
  }

  /**
   * Tells whether the authentication is the internal client-credentials call:
   * a bearer token whose introspection attributes name
   * {@link #MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID} as the owning OAuth
   * client ({@link OAuth2TokenIntrospectionClaimNames#CLIENT_ID}, set by the
   * authorization server from the registered client the token was issued to).
   * The token subject is deliberately not consulted: it is the client id for a
   * client-credentials grant but the user login for a user grant, so a user
   * whose login is the internal client id would otherwise enter the internal
   * path with an ordinary user token.
   *
   * @param authentication the current {@link Authentication}, may be null
   * @return true when the token belongs to the internal client, else false
   */
  public static boolean isInternalClientAuthentication(Authentication authentication) {
    if (!(authentication instanceof BearerTokenAuthentication bearerTokenAuthentication)) {
      return false;
    }
    // getTokenAttributes() is never null: an unmodifiable copy of the
    // principal attributes, built by every constructor
    return isInternalClientId(bearerTokenAuthentication.getTokenAttributes().get(OAuth2TokenIntrospectionClaimNames.CLIENT_ID));
  }

  /**
   * Same question as {@link #isInternalClientAuthentication(Authentication)},
   * asked one step earlier: at token introspection time there is no
   * {@link Authentication} yet, only the introspected principal. Both
   * enforcement points of the MCP access gate must recognize the internal
   * client the same way or the exemption means two different things, so both
   * go through {@link #isInternalClientId(Object)} and neither consults the
   * token subject.
   *
   * @param tokenAttributes the introspected token attributes, may be null
   * @return true when the token belongs to the internal client, else false
   */
  public static boolean isInternalClientPrincipal(Map<String, Object> tokenAttributes) {
    return tokenAttributes != null && isInternalClientId(tokenAttributes.get(OAuth2TokenIntrospectionClaimNames.CLIENT_ID));
  }

  /**
   * Compares an introspected {@code client_id} claim with the internal MCP
   * client's registration id. The claim is authoritative: the authorization
   * server overwrites it from the registered client the token was actually
   * issued to, so unlike the subject it cannot be chosen by the token holder.
   *
   * @param clientIdClaim the {@code client_id} claim value, may be null or of
   *                      any type
   * @return true when the claim names the internal MCP client
   */
  private static boolean isInternalClientId(Object clientIdClaim) {
    return clientIdClaim instanceof String clientIdValue
           && Strings.CS.equals(MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID, clientIdValue);
  }

  /**
   * Compares the received {@link #TOOL_CONTEXT_ID_PARAM} header with the
   * JVM-private {@link #TOOL_CONTEXT_ID} in constant time: the id is the
   * trust anchor of the internal call, so its comparison must not leak, byte
   * by byte, how much of it a caller got right.
   *
   * @param contextId the header value, may be null
   * @return true when it equals {@link #TOOL_CONTEXT_ID}, else false
   */
  private static boolean isInternalToolContextId(String contextId) {
    return contextId != null
           && MessageDigest.isEqual(contextId.getBytes(StandardCharsets.UTF_8),
                                    TOOL_CONTEXT_ID.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * Renders Markdown a tool produced into the HTML the platform's content
   * fields expect, and leaves it untouched when it already carries HTML — a
   * tool's output is not always Markdown, and rendering HTML twice mangles it.
   *
   * @param markdown the tool output, may be null or blank
   * @return the rendered HTML, or the input unchanged when it is blank, when
   *         it already looks like HTML, or when rendering failed
   */
  public static String markdownToHtml(String markdown) {
    if (StringUtils.isBlank(markdown)
        || Strings.CS.containsAny(markdown,
                                  "<ul>",
                                  "<li>",
                                  "<div>",
                                  "<p>",
                                  "<img ")) {
      return markdown;
    }
    try {
      Parser parser = Parser.builder().build();
      Node document = parser.parse(markdown);
      return HtmlRenderer.builder().build().render(document);
    } catch (Exception e) {
      log.warn("Error transforming content to markdown (use original content): {}", markdown, e);
      return markdown;
    }
  }

  /**
   * Renders the Markdown written within a line (stars for bold and italic,
   * code, links) into HTML, HTML tags kept, for a text that takes the place of
   * a part of a paragraph. What may be a part of the text stays as typed: a
   * list's or a title's mark (« 2. Cost » would lose its number), a backslash,
   * an underscore, and a star between two letters or figures.
   *
   * @param text the text, in HTML or Markdown, may be null or blank
   * @return the HTML, with no paragraph around a single one; the text unchanged
   *         when a part of it would not be shown, or when it holds several
   *         paragraphs in HTML
   */
  public static String inlineMarkdownToHtml(String text) {
    if (StringUtils.isBlank(text) || Strings.CS.containsAny(text, KEPT_BACKSLASH, KEPT_UNDERSCORE, KEPT_STAR)) {
      return text;
    }
    String kept = KEPT_AS_TYPED.matcher(text).replaceAll(match -> Matcher.quoteReplacement(toKept(match.group())));
    Node document = Parser.builder().enabledBlockTypes(Set.of()).build().parse(kept);
    for (Node block = document.getFirstChild(); block != null; block = block.getNext()) {
      // « [Note]: see » is read as the target of a link, and shows nothing
      if (!(block instanceof Paragraph)) {
        return text;
      }
    }
    boolean single = document.getFirstChild() == document.getLastChild();
    if (!single && BLOCK_TAG.matcher(text).find()) {
      return text;
    }
    String html = HtmlRenderer.builder().build().render(document).trim();
    return (single ? Strings.CS.removeEnd(Strings.CS.removeStart(html, "<p>"), "</p>") : html).replace(KEPT_BACKSLASH, "\\")
                                                                                              .replace(KEPT_UNDERSCORE, "_")
                                                                                              .replace(KEPT_STAR, "*");
  }

  /**
   * @param typed an HTML tag, a backslash, an underscore or stars
   * @return the tag itself, or what stands for the others while Markdown is
   *         read
   */
  private static String toKept(String typed) {
    return typed.startsWith("<") ? typed
                                 : typed.replace("\\", KEPT_BACKSLASH).replace("_", KEPT_UNDERSCORE).replace("*", KEPT_STAR);
  }

  /**
   * Renders the text an agent writes into the HTML the platform stores: a
   * mention written as its link is stored as the mention, without which nobody
   * is mentioned, and a line break written as the two characters {@code \n}
   * between two HTML blocks isn't shown. Code, in HTML or in a fence of
   * backticks, is left as it is. The rest is rendered by
   * {@link #markdownToHtml(String)}.
   *
   * @param content the text, in HTML or Markdown, may be null or blank
   * @return the HTML to store
   */
  public static String contentToHtml(String content) {
    return markdownToHtml(linksToMentions(removeEscapedLineBreaks(content), username -> true, true, true));
  }

  /**
   * Turns the links of the mentions of a text read from the platform back into
   * the mentions, {@code @username} or {@code @role:spaceIdentityId}.
   *
   * @param content the text, may be null
   * @return the same text with its mentions
   */
  public static String linksToMentions(String content) {
    return linksToMentions(content, username -> true, true, false);
  }

  /**
   * Turns the links of the mentions of some users, and of roles, back into the
   * mentions, to store again a text that was read with its links. The links of
   * other users were stored as links, and stay so.
   *
   * @param content   the text, may be null
   * @param mentioned tells the usernames of the users who are mentioned
   * @return the same text with these mentions
   */
  public static String linksToMentions(String content, Predicate<String> mentioned) {
    return linksToMentions(content, mentioned, true, false);
  }

  /**
   * Turns the links of users into {@code @username}, for a text an agent
   * reads: it is the form a write takes, and has no quotes to escape. The link
   * of a role stays, since {@code @role:spaceIdentityId} names nothing a
   * reader knows.
   *
   * @param content the text, may be null
   * @return the same text with its users as {@code @username}
   */
  public static String userLinksToMentions(String content) {
    return linksToMentions(content, username -> true, false, false);
  }

  /**
   * Turns links of mentions back into the mentions. A link that tells neither
   * a user nor a role is left as it is.
   *
   * @param content   the text, may be null
   * @param mentioned tells the usernames whose links are turned back
   * @param roles     whether the links of roles are turned back
   * @param skipCode  whether code is left as it is: true for a text an agent
   *                  writes, false for one read from the platform, which
   *                  displays the mentions of code as links too
   * @return the text with these links written as mentions
   */
  private static String linksToMentions(String content, Predicate<String> mentioned, boolean roles, boolean skipCode) {
    if (StringUtils.isBlank(content)) {
      return content;
    }
    StringBuilder text = new StringBuilder();
    Set<Pattern> missingEnds = new HashSet<>();
    Matcher tag = CODE_OR_LINK.matcher(content);
    int copied = 0;
    int from = 0;
    while (from <= content.length() && tag.find(from)) {
      from = tag.end();
      if (tag.group(2) == null) {
        from = skipCode ? codeEnd(content, tag, missingEnds) : from;
        continue;
      }
      String mention = toMention(tag.group(2), mentioned, roles);
      int linkEnd = mention == null ? -1 : endOf(LINK_END, content, from, missingEnds);
      if (linkEnd >= 0) {
        text.append(content, copied, tag.start()).append(mention);
        // a mention ends at a space or at a tag: any other character would be read as part of the name
        if (linkEnd < content.length() && content.charAt(linkEnd) != '<' && !Character.isWhitespace(content.charAt(linkEnd))) {
          text.append(' ');
        }
        copied = linkEnd;
        from = linkEnd;
      }
    }
    return text.append(content, copied, content.length()).toString();
  }

  /**
   * @param linkAttributes the attributes of a link
   * @param mentioned      tells the usernames whose links are turned back
   * @param roles          whether the links of roles are turned back
   * @return the mention the link displays, null when it displays none or one
   *         that isn't to be turned back
   */
  private static String toMention(String linkAttributes, Predicate<String> mentioned, boolean roles) {
    Map<String, String> attributes = new HashMap<>();
    Matcher attribute = ATTRIBUTE.matcher(linkAttributes);
    while (attribute.find()) {
      String value = ObjectUtils.firstNonNull(attribute.group(2), attribute.group(3), attribute.group(4));
      attributes.putIfAbsent(attribute.group(1).toLowerCase(Locale.ROOT),
                             HtmlUtils.htmlUnescape(StringUtils.stripEnd(value, "\\")));
    }
    if (!ArrayUtils.contains(StringUtils.split(attributes.get("class")), MENTION_LINK_CLASS)) {
      return null;
    }
    String role = attributes.get("data-role");
    if (StringUtils.isNotBlank(role)) {
      String identityId = attributes.get("data-identity-id");
      return roles && MENTIONED_ROLES.contains(role) && StringUtils.isNumeric(identityId) ? "@" + role + ":" + identityId : null;
    }
    Matcher profile = PROFILE_PATH.matcher(StringUtils.defaultString(attributes.get("href")));
    return profile.find() && mentioned.test(profile.group(1)) ? "@" + profile.group(1) : null;
  }

  /**
   * @param content the text, may be null
   * @return the text without the line breaks written as the two characters
   *         {@code \n} or {@code \r} between the tag of an HTML block and the
   *         next tag or the end, code left as it is
   */
  private static String removeEscapedLineBreaks(String content) {
    if (!Strings.CS.containsAny(content, "\\n", "\\r")) {
      return content;
    }
    StringBuilder text = new StringBuilder();
    Set<Pattern> missingEnds = new HashSet<>();
    Matcher tag = CODE_OR_BLOCK.matcher(content);
    int copied = 0;
    int from = 0;
    while (from <= content.length() && tag.find(from)) {
      from = content.charAt(tag.end() - 1) == '>' && tag.group(1) == null ? tag.end() : codeEnd(content, tag, missingEnds);
      int next = from;
      boolean escaped = false;
      while (next < content.length()) {
        if (content.startsWith("\\n", next) || content.startsWith("\\r", next)) {
          escaped = true;
          next += 2;
        } else if (Character.isWhitespace(content.charAt(next))) {
          next++;
        } else {
          break;
        }
      }
      if (escaped && content.charAt(from - 1) == '>' && (next == content.length() || content.charAt(next) == '<')) {
        text.append(content, copied, from).append('\n');
        copied = next;
        from = next;
      }
    }
    return text.append(content, copied, content.length()).toString();
  }

  /**
   * @param content     a text
   * @param codeStart   the match of a code fence, or of the opening tag of code
   *                    in group 1
   * @param missingEnds the ends already known not to be in the rest of the text
   * @return the index after the code, or after its start when it has no end
   */
  private static int codeEnd(String content, Matcher codeStart, Set<Pattern> missingEnds) {
    Pattern end = CODE_FENCE;
    if (codeStart.group(1) != null) {
      end = "pre".equalsIgnoreCase(codeStart.group(1)) ? PRE_END : CODE_END;
    }
    int codeEnd = endOf(end, content, codeStart.end(), missingEnds);
    return codeEnd < 0 ? codeStart.end() : codeEnd;
  }

  /**
   * @param end         what to look for
   * @param content     a text
   * @param from        where to start
   * @param missingEnds the ends already known not to be in the rest of the
   *                    text, so that it is read once for each
   * @return the index after the next match, -1 when there is none
   */
  private static int endOf(Pattern end, String content, int from, Set<Pattern> missingEnds) {
    if (missingEnds.contains(end)) {
      return -1;
    }
    Matcher matcher = end.matcher(content);
    if (matcher.find(from)) {
      return matcher.end();
    }
    missingEnds.add(end);
    return -1;
  }

  /**
   * @param date an ISO-8601 date as a tool argument carries it, may be null or
   *             blank
   * @return the parsed date, or null when nothing was given
   */
  public static Date toDate(String date) {
    if (StringUtils.isBlank(date)) {
      return null;
    }
    return ISO8601.parse(date).getTime();
  }

  /**
   * @param time an epoch timestamp in milliseconds, may be null or
   *             non-positive
   * @return the ISO-8601 representation in the current user's time zone, or
   *         null when no usable timestamp was given
   */
  public static String formatDate(Long time) {
    if (time == null || time <= 0) {
      return null;
    }
    return formatDate(new Date(time));
  }

  /**
   * @param date the date to render, may be null
   * @return the ISO-8601 representation in the current user's time zone, or
   *         null when no date was given
   */
  public static String formatDate(Date date) {
    if (date == null) {
      return null;
    }
    TimeZone tz = getUserTimeZone();
    Calendar calendar = tz != null ? Calendar.getInstance(tz) : Calendar.getInstance();
    calendar.setTime(date);
    return ISO8601.format(calendar);
  }

  /**
   * Reads the acting user's time zone from their platform profile, so that a
   * date a tool returns reads the same as the one the web UI shows them.
   *
   * @return the user's time zone, or null when the profile carries none — the
   *         caller then falls back to the server's default
   */
  @SneakyThrows
  public static TimeZone getUserTimeZone() {
    OrganizationService orgService = ExoContainerContext.getService(OrganizationService.class);
    UserProfile userProfile = orgService.getUserProfileHandler().findUserProfileByName(getCurrentUserName());
    String timeZone = userProfile == null ? null : userProfile.getAttribute(PROFILE_TIMEZONE);
    if (StringUtils.isBlank(timeZone)) {
      return null;
    } else {
      return TimeZone.getTimeZone(timeZone);
    }
  }

}
