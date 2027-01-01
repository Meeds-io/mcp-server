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
package io.meeds.mcp.server.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static io.meeds.mcp.server.util.McpToolUtils.ARGUMENTS_NOT_READABLE_NOTE;
import static io.meeds.mcp.server.util.McpToolUtils.ARGUMENTS_TOO_LARGE_NOTE;
import static io.meeds.mcp.server.util.McpToolUtils.MAX_PUBLISHED_INPUT_LENGTH;
import static io.meeds.mcp.server.util.McpToolUtils.redactBase64ForPublication;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.Duration;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.util.JsonHelper;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2TokenIntrospectionClaimNames;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.services.organization.OrganizationService;
import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;

import io.meeds.mcp.server.model.AcceptedItems;
import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.model.ToolDefinitionUpgrade;
import io.meeds.mcp.server.model.ToolDefinitionMethods;

class McpToolUtilsTest {

  private static final String TOOL_NAME       = "alpha_tool";

  private static final String CONVERSATION_ID = "conv-42";

  private static final String USERNAME        = "john";

  private static final String EXTERNAL_CLIENT_ID = "claude-desktop";

  @AfterEach
  void tearDown() {
    RequestContextHolder.resetRequestAttributes();
    SecurityContextHolder.clearContext();
    ConversationState.setCurrent(null);
  }

  @Test
  void getCurrentConversationId_internalClientWithContextId_returnsHeader() {// NOSONAR
    authenticateAsInternalClient();
    bindRequest(McpToolUtils.TOOL_CONTEXT_ID, CONVERSATION_ID, USERNAME);

    assertEquals(CONVERSATION_ID, McpToolUtils.getCurrentConversationId());
  }

  @Test
  void getCurrentConversationId_wrongContextId_returnsNull() {// NOSONAR
    authenticateAsInternalClient();
    bindRequest("forged-context-id", CONVERSATION_ID, USERNAME);

    assertNull(McpToolUtils.getCurrentConversationId());
  }

  @Test
  void getCurrentConversationId_externalOauthUser_returnsNullEvenWithHeaders() {// NOSONAR
    // An external MCP client authenticates as the end user, not as the
    // internal client-credentials registration: its headers are never trusted
    authenticateAs(USERNAME);
    bindRequest(McpToolUtils.TOOL_CONTEXT_ID, CONVERSATION_ID, USERNAME);

    assertNull(McpToolUtils.getCurrentConversationId());
  }

  @Test
  void getCurrentConversationId_blankHeaderOrNoRequest_returnsNull() {// NOSONAR
    authenticateAsInternalClient();
    assertNull(McpToolUtils.getCurrentConversationId());

    bindRequest(McpToolUtils.TOOL_CONTEXT_ID, "   ", USERNAME);
    assertNull(McpToolUtils.getCurrentConversationId());
  }

  @Test
  void getCurrentUserName_internalClientWithContextId_returnsHeader() {// NOSONAR
    authenticateAsInternalClient();
    bindRequest(McpToolUtils.TOOL_CONTEXT_ID, CONVERSATION_ID, USERNAME);

    assertEquals(USERNAME, McpToolUtils.getCurrentUserName());
  }

  @Test
  void getCurrentUserName_wrongContextId_returnsNull() {// NOSONAR
    authenticateAsInternalClient();
    bindRequest("forged-context-id", CONVERSATION_ID, USERNAME);

    assertNull(McpToolUtils.getCurrentUserName());
  }

  @Test
  void getCurrentUserName_externalOauthUser_returnsPrincipal() {// NOSONAR
    authenticateAs(USERNAME);
    bindRequest(McpToolUtils.TOOL_CONTEXT_ID, CONVERSATION_ID, "someone-else");

    assertEquals(USERNAME, McpToolUtils.getCurrentUserName());
  }

  @Test
  void getCurrentConversationId_userTokenWhoseLoginIsTheInternalClientId_returnsNull() {// NOSONAR
    // The token subject is the user login, and nothing reserves the login
    // 'mcp-internal': only the OAuth client that owns the token identifies the
    // internal call. Even with the real contextId, this is not that client.
    authenticateAsBearer(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID, EXTERNAL_CLIENT_ID);
    bindRequest(McpToolUtils.TOOL_CONTEXT_ID, CONVERSATION_ID, "someone-else");

    assertNull(McpToolUtils.getCurrentConversationId());
  }

  @Test
  void getCurrentUserName_userTokenWhoseLoginIsTheInternalClientId_isThatUserNotTheHeader() {// NOSONAR
    authenticateAsBearer(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID, EXTERNAL_CLIENT_ID);
    bindRequest(McpToolUtils.TOOL_CONTEXT_ID, CONVERSATION_ID, "someone-else");

    assertEquals(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID, McpToolUtils.getCurrentUserName());
  }

  @Test
  void getCurrentConversationId_nonBearerAuthenticationNamedLikeInternalClient_returnsNull() {// NOSONAR
    // No token attributes at all: there is no client to bind the call to, so
    // this is an ordinary principal that happens to bear that name
    authenticateAs(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);
    bindRequest(McpToolUtils.TOOL_CONTEXT_ID, CONVERSATION_ID, USERNAME);

    assertNull(McpToolUtils.getCurrentConversationId());
    assertEquals(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID, McpToolUtils.getCurrentUserName());
  }

  @Test
  void getCurrentConversationId_missingContextIdHeader_returnsNull() {// NOSONAR
    authenticateAsInternalClient();
    bindRequest(null, CONVERSATION_ID, USERNAME);

    assertNull(McpToolUtils.getCurrentConversationId());
    assertNull(McpToolUtils.getCurrentUserName());
  }

  private static void authenticateAs(String principal) {
    SecurityContextHolder.getContext()
                         .setAuthentication(new UsernamePasswordAuthenticationToken(principal, "N/A", List.of()));
  }

  /**
   * Authenticates as the internal client-credentials call: a bearer token
   * whose subject and owning client are both the internal registration id, as
   * the authorization server issues it for that grant.
   */
  private static void authenticateAsInternalClient() {
    authenticateAsBearer(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                         McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);
  }

  /**
   * Authenticates with an introspected bearer token, the shape the resource
   * server builds from the introspection response: the subject is the
   * principal name, the owning OAuth client is the 'client_id' attribute.
   */
  private static void authenticateAsBearer(String principalName, String clientId) {
    List<GrantedAuthority> authorities = List.of(new SimpleGrantedAuthority("SCOPE_" + McpToolUtils.TOOL_WRITE_APPROVE_SCOPE));
    DefaultOAuth2AuthenticatedPrincipal principal =
                                                  new DefaultOAuth2AuthenticatedPrincipal(principalName,
                                                                                          Map.of(OAuth2TokenIntrospectionClaimNames.SUB,
                                                                                                 principalName,
                                                                                                 OAuth2TokenIntrospectionClaimNames.CLIENT_ID,
                                                                                                 clientId),
                                                                                          authorities);
    OAuth2AccessToken accessToken = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER,
                                                          "token-" + principalName,
                                                          Instant.now(),
                                                          Instant.now().plusSeconds(60));
    SecurityContextHolder.getContext().setAuthentication(new BearerTokenAuthentication(principal, accessToken, authorities));
  }

  @Test
  void getCurrentTurnId_internalClient_returnsTrimmedHeader() {// NOSONAR
    authenticateAsInternalClient();
    MockHttpServletRequest request = bindRequestWithTurnId("  turn-7  ");

    assertEquals("turn-7", McpToolUtils.getCurrentTurnId());
    assertNotNull(request);
  }

  @Test
  void getCurrentTurnId_missingBlankOrTooLong_returnsNull() {// NOSONAR
    authenticateAsInternalClient();
    bindRequestWithTurnId(null);
    assertNull(McpToolUtils.getCurrentTurnId());

    bindRequestWithTurnId("   ");
    assertNull(McpToolUtils.getCurrentTurnId());

    bindRequestWithTurnId("t".repeat(McpToolUtils.MAX_TURN_ID_LENGTH + 1));
    assertNull(McpToolUtils.getCurrentTurnId());

    String longest = "t".repeat(McpToolUtils.MAX_TURN_ID_LENGTH);
    bindRequestWithTurnId(longest);
    assertEquals(longest, McpToolUtils.getCurrentTurnId());
  }

  @Test
  void getCurrentTurnId_externalOauthUser_returnsNullEvenWithHeader() {// NOSONAR
    authenticateAs(USERNAME);
    bindRequestWithTurnId("turn-7");

    assertNull(McpToolUtils.getCurrentTurnId());
  }

  /**
   * The proposal, its approver and the run come from the internal client's
   * headers only (EXO-98145); an approver without a proposal is ignored.
   */
  @Test
  void approvalHeaders_internalClient_areRead() {// NOSONAR
    authenticateAsInternalClient();
    bindRequestWithApproval(" 42 ", " mary ", " 9 ");
    assertEquals(42L, McpToolUtils.getCurrentProposalId());
    assertEquals("mary", McpToolUtils.getCurrentProposalApprover());
    assertEquals(9L, McpToolUtils.getCurrentRunId());

    bindRequestWithApproval(null, "mary", null);
    assertNull(McpToolUtils.getCurrentProposalId());
    assertNull(McpToolUtils.getCurrentProposalApprover());
    assertNull(McpToolUtils.getCurrentRunId());
  }

  @Test
  void approvalHeaders_invalid_areIgnored() {// NOSONAR
    authenticateAsInternalClient();
    for (String invalid : List.of(" ", "abc", "0", "-3", "99999999999999999999")) {
      bindRequestWithApproval(invalid, "mary", invalid);
      assertNull(McpToolUtils.getCurrentProposalId(), invalid);
      assertNull(McpToolUtils.getCurrentProposalApprover(), invalid);
      assertNull(McpToolUtils.getCurrentRunId(), invalid);
    }
    bindRequestWithApproval("42", " ", "9");
    assertNull(McpToolUtils.getCurrentProposalApprover());
  }

  @Test
  void approvalHeaders_externalClients_areIgnored() {// NOSONAR
    authenticateAs(USERNAME);
    bindRequestWithApproval("42", "mary", "9");
    assertNull(McpToolUtils.getCurrentProposalId());
    assertNull(McpToolUtils.getCurrentProposalApprover());
    assertNull(McpToolUtils.getCurrentRunId());

    authenticateAsBearer(USERNAME, "an-external-app");
    assertNull(McpToolUtils.getCurrentProposalId());
    assertNull(McpToolUtils.getCurrentProposalApprover());
    assertNull(McpToolUtils.getCurrentRunId());
  }

  /**
   * Which items are accepted comes from the internal client only, and a value
   * that can't be read is never all of them (EXO-98465).
   */
  @Test
  void acceptedItemsHeader_isReadFromTheInternalClientOnly() {// NOSONAR
    authenticateAsInternalClient();
    MockHttpServletRequest request = bindRequestWithTurnId(null);
    assertNull(McpToolUtils.getAcceptedItemsHeader());
    request.addHeader(McpToolUtils.TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM, " 3,1 ");
    assertEquals(List.of(1, 3), McpToolUtils.getAcceptedItemsHeader().numbers());

    authenticateAsBearer(USERNAME, "an-external-app");
    assertNull(McpToolUtils.getAcceptedItemsHeader());
    authenticateAs(USERNAME);
    assertNull(McpToolUtils.getAcceptedItemsHeader());

    authenticateAsInternalClient();
    bindRequestWithTurnId(null).addHeader(McpToolUtils.TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM, "all");
    assertEquals(AcceptedItems.ALL, McpToolUtils.getAcceptedItemsHeader());
    bindRequestWithTurnId(null).addHeader(McpToolUtils.TOOL_CONTEXT_ACCEPTED_ITEMS_PARAM, "true");
    assertNull(McpToolUtils.getAcceptedItemsHeader());
  }

  private static void bindRequestWithApproval(String proposalId, String approvedBy, String runId) {
    MockHttpServletRequest request = bindRequestWithTurnId(null);
    if (proposalId != null) {
      request.addHeader(McpToolUtils.TOOL_CONTEXT_PROPOSAL_ID_PARAM, proposalId);
    }
    if (approvedBy != null) {
      request.addHeader(McpToolUtils.TOOL_CONTEXT_APPROVED_BY_PARAM, approvedBy);
    }
    if (runId != null) {
      request.addHeader(McpToolUtils.TOOL_CONTEXT_RUN_ID_PARAM, runId);
    }
  }

  private static MockHttpServletRequest bindRequestWithTurnId(String turnId) {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(McpToolUtils.TOOL_CONTEXT_ID_PARAM, McpToolUtils.TOOL_CONTEXT_ID);
    request.addHeader(McpToolUtils.TOOL_CONTEXT_CONVERSATION_ID_PARAM, CONVERSATION_ID);
    request.addHeader(McpToolUtils.TOOL_CONTEXT_USER_NAME_PARAM, USERNAME);
    if (turnId != null) {
      request.addHeader(McpToolUtils.TOOL_CONTEXT_TURN_ID_PARAM, turnId);
    }
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    return request;
  }

  private static void bindRequest(String contextId, String conversationId, String userName) {
    MockHttpServletRequest request = new MockHttpServletRequest();
    if (contextId != null) {
      request.addHeader(McpToolUtils.TOOL_CONTEXT_ID_PARAM, contextId);
    }
    request.addHeader(McpToolUtils.TOOL_CONTEXT_CONVERSATION_ID_PARAM, conversationId);
    request.addHeader(McpToolUtils.TOOL_CONTEXT_USER_NAME_PARAM, userName);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
  }

  @Test
  void fromJsonString_blank_returnsNull() {// NOSONAR
    assertNull(McpToolUtils.fromJsonString(null));
    assertNull(McpToolUtils.fromJsonString(""));
    assertNull(McpToolUtils.fromJsonString("   "));
  }

  @Test
  void toJsonStringBase64_encodesInputSchema_andFromJsonStringBase64_decodesBack() {// NOSONAR
    SimpleToolDefinition tool = new SimpleToolDefinition();
    tool.setName(TOOL_NAME);
    tool.setDescription("Alpha");
    tool.setInputSchema("{\"type\":\"object\",\"x\":1}");
    tool.setRequireApproval(true);
    tool.setDisabled(false);

    ToolDefinitionMethods original = new ToolDefinitionMethods(List.of(tool));

    String encodedJson = McpToolUtils.toJsonStringBase64(original);
    assertNotNull(encodedJson);
    assertTrue(encodedJson.contains(TOOL_NAME));

    assertFalse(encodedJson.contains("\"type\":\"object\""));

    ToolDefinitionMethods decoded = McpToolUtils.fromJsonStringBase64(encodedJson);
    assertNotNull(decoded);
    assertEquals(1, decoded.tools().size());

    SimpleToolDefinition decodedTool = decoded.tools().get(0);
    assertEquals(TOOL_NAME, decodedTool.getName());
    assertEquals("Alpha", decodedTool.getDescription());
    assertEquals("{\"type\":\"object\",\"x\":1}", decodedTool.getInputSchema());
    assertTrue(decodedTool.isRequireApproval());
    assertFalse(decodedTool.isDisabled());
  }

  /**
   * A tool with no icon takes the file's default; a tool's own icon wins.
   *
   * @param tmp a temporary folder
   */
  @Test
  void parseToolDefinitions_fileDefaultIcon_appliesToToolsWithoutTheirOwn(@TempDir Path tmp) throws Exception {// NOSONAR
    Path file = tmp.resolve("ai-tool-definitions.json");
    Files.writeString(file, """
        { "icon": "fa-tasks",
          "tools": [ { "name": "plain_tool", "input_schema": {} },
                     { "name": "own_icon_tool", "icon": "fa-clipboard", "input_schema": {} } ] }
        """, StandardCharsets.UTF_8);

    List<SimpleToolDefinition> tools = McpToolUtils.parseToolDefinitions(file.toUri().toURL());

    assertEquals(2, tools.size());
    assertEquals("fa-tasks", tools.get(0).getIcon());
    assertEquals("fa-clipboard", tools.get(1).getIcon());
  }

  /**
   * A key this server does not know at the root of the file does not drop its
   * tools.
   *
   * @param tmp a temporary folder
   */
  @Test
  void parseToolDefinitions_unknownFileLevelKey_keepsTheTools(@TempDir Path tmp) throws Exception {// NOSONAR
    Path file = tmp.resolve("ai-tool-definitions.json");
    Files.writeString(file, """
        { "future_file_field": 1,
          "tools": [ { "name": "plain_tool", "input_schema": {} },
                     { "name": "other_tool", "require_approval": true, "input_schema": {} } ] }
        """, StandardCharsets.UTF_8);

    List<SimpleToolDefinition> tools = McpToolUtils.parseToolDefinitions(file.toUri().toURL());

    assertEquals(List.of("plain_tool", "other_tool"), tools.stream().map(SimpleToolDefinition::getName).toList());
    assertTrue(tools.get(1).isRequireApproval());
  }

  /**
   * A tool entry carrying a key this server does not know is left out, so a
   * misspelled {@code require_approval} or {@code annotations} never loads the
   * tool with the permissive default, a key given a {@code null} value
   * included; the file's other tools still load.
   *
   * @param tmp a temporary folder
   */
  @Test
  void parseToolDefinitions_unknownToolLevelKey_dropsThatToolAndKeepsItsSiblings(@TempDir Path tmp) throws Exception {// NOSONAR
    Path file = tmp.resolve("ai-tool-definitions.json");
    Files.writeString(file, """
        { "icon": "fa-tasks",
          "tools": [ { "name": "first_tool", "input_schema": {} },
                     { "name": "misspelled_approval_tool", "require_aproval": true, "input_schema": {} },
                     { "name": "misspelled_annotations_tool", "anotations": { "readOnlyHint": false }, "input_schema": {} },
                     { "name": "null_valued_key_tool", "require_aproval": null, "input_schema": {} },
                     { "name": "last_tool", "require_approval": true, "input_schema": {} } ] }
        """, StandardCharsets.UTF_8);

    List<SimpleToolDefinition> tools = McpToolUtils.parseToolDefinitions(file.toUri().toURL());

    assertEquals(List.of("first_tool", "last_tool"), tools.stream().map(SimpleToolDefinition::getName).toList());
    assertTrue(tools.get(1).isRequireApproval());
    assertEquals("fa-tasks", tools.get(0).getIcon());
  }

  /**
   * A saved tool carrying a key this server does not know keeps its saved
   * values, and the key is not persisted again.
   */
  @Test
  void fromJsonStringBase64_unknownKeyOnASavedTool_keepsTheToolAndDoesNotPersistTheKey() {// NOSONAR
    String schema = Base64.getEncoder().encodeToString("{}".getBytes(StandardCharsets.UTF_8));
    String saved = """
        { "tools": [ { "name": "saved_tool", "require_approval": true, "disabled": true,
                       "future_tool_field": "x", "input_schema": "%s" } ] }
        """.formatted(schema);

    ToolDefinitionMethods decoded = McpToolUtils.fromJsonStringBase64(saved);

    assertEquals(1, decoded.tools().size());
    SimpleToolDefinition tool = decoded.tools().get(0);
    assertEquals("saved_tool", tool.getName());
    assertTrue(tool.isRequireApproval());
    assertTrue(tool.isDisabled());
    assertEquals(Set.of("future_tool_field"), tool.unknownPropertyNames());
    String persisted = McpToolUtils.toJsonStringBase64(decoded);
    assertFalse(persisted.contains("future_tool_field"), persisted);
    assertFalse(persisted.contains("unknownProperties"), persisted);
  }

  /**
   * The persisted copy keeps the icon through the base64 round trip.
   */
  @Test
  void toJsonStringBase64_keepsTheIcon() {// NOSONAR
    SimpleToolDefinition tool = new SimpleToolDefinition();
    tool.setName(TOOL_NAME);
    tool.setInputSchema("{}");
    tool.setIcon("fa-clipboard");

    ToolDefinitionMethods decoded = McpToolUtils.fromJsonStringBase64(McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(tool))));

    assertEquals("fa-clipboard", decoded.tools().get(0).getIcon());
  }

  /**
   * A copy is the same definition: its icon and its unknown keys included,
   * the copy's keys independent of the original's.
   */
  @Test
  void copy_keepsTheIconAndTheUnknownKeys() {// NOSONAR
    SimpleToolDefinition tool = new SimpleToolDefinition();
    tool.setName(TOOL_NAME);
    tool.setIcon("fa-clipboard");
    tool.addUnknownProperty("require_aproval", true);

    SimpleToolDefinition copy = new SimpleToolDefinition(tool);
    tool.addUnknownProperty("other_key", 1);

    assertEquals("fa-clipboard", copy.getIcon());
    assertEquals(Set.of("require_aproval"), copy.unknownPropertyNames());
    assertTrue(new SimpleToolDefinition(new SimpleToolDefinition()).unknownPropertyNames().isEmpty());
  }

  @Test
  void fromJsonStringBase64_blank_returnsNull() {// NOSONAR
    assertNull(McpToolUtils.fromJsonStringBase64(null));
    assertNull(McpToolUtils.fromJsonStringBase64(""));
    assertNull(McpToolUtils.fromJsonStringBase64("   "));
  }

  @Test
  void toSnakeCase_nullOrEmpty_passthrough() {// NOSONAR
    assertNull(McpToolUtils.toSnakeCase(null));
    assertEquals("", McpToolUtils.toSnakeCase(""));
  }

  @Test
  void toSnakeCase_convertsCamelToSnake() {// NOSONAR
    assertEquals("my_tool", McpToolUtils.toSnakeCase("myTool"));
    assertEquals("my_tool_name", McpToolUtils.toSnakeCase("myToolName"));
    assertEquals("a", McpToolUtils.toSnakeCase("A"));
  }

  @Test
  void toCamelCase_nullOrEmpty_passthrough() {// NOSONAR
    assertNull(McpToolUtils.toCamelCase(null));
    assertEquals("", McpToolUtils.toCamelCase(""));
  }

  @Test
  void toCamelCase_convertsSnakeToCamel() {// NOSONAR
    assertEquals("myTool", McpToolUtils.toCamelCase("my_tool"));
    assertEquals("myToolName", McpToolUtils.toCamelCase("my_tool_name"));
    assertEquals("alreadyCamel", McpToolUtils.toCamelCase("alreadyCamel"));
  }

  @Test
  void markdownToHtml_rendersBasicMarkdown() {// NOSONAR
    String html = McpToolUtils.markdownToHtml("**bold**");
    assertNotNull(html);
    assertTrue(html.contains("<strong>bold</strong>"), "Expected strong tag in HTML output");
  }

  @Test
  void markdownToHtml_nullInput_returnsOriginalViaCatch() {// NOSONAR
    assertNull(McpToolUtils.markdownToHtml(null));
  }

  @Test
  void inlineMarkdownToHtml_rendersWhatIsWithinALine() {// NOSONAR
    assertEquals("<strong>One</strong> <em>two</em> <code>three</code>", McpToolUtils.inlineMarkdownToHtml("**One** *two* `three`"));
    assertEquals("See <a href=\"/n/1\">the note</a>.", McpToolUtils.inlineMarkdownToHtml("See [the note](/n/1)."));
    assertEquals("<b>One</b><br>two &amp; <a href=\"/n/1\">three</a>",
                 McpToolUtils.inlineMarkdownToHtml("<b>One</b><br>two & <a href=\"/n/1\">three</a>"));
    assertEquals("<p>One</p>\n<p>Two</p>", McpToolUtils.inlineMarkdownToHtml("One\n\nTwo"));
    assertEquals("<code>a*b_c</code> <a href=\"/a_b\">x</a>", McpToolUtils.inlineMarkdownToHtml("`a*b_c` [x](/a_b)"));
    assertEquals("<strong>10*20</strong>", McpToolUtils.inlineMarkdownToHtml("**10*20**"));
    assertNull(McpToolUtils.inlineMarkdownToHtml(null));
  }

  /**
   * A mark that starts a line is a part of the text there: read as a list or a
   * title, « 2. Cost » would lose its number unsaid.
   */
  @Test
  void inlineMarkdownToHtml_losesNoWord() {// NOSONAR
    for (String text : List.of("2. Cost", "- Cost", "# Cost", "    Cost: 5 * 3 * 2", "snake_case_name", "---", "[Note]: see", "[Note]: see\nthe plan",
                               "Size 10*20*30 cm", "a*b and c*d", "C:\\_build", "\\\\srv\\docs", "__init__.py", "_draft_", "2*(3+4)*5",
                               "<code>a*b*c</code>", "<img data_x=\"a_b*c*d\">", "<p>One</p>\n\n<p>Two</p>")) {
      assertEquals(text.trim(), McpToolUtils.inlineMarkdownToHtml(text).trim(), text);
    }
    assertEquals("2. <strong>Cost</strong>", McpToolUtils.inlineMarkdownToHtml("2. **Cost**"), "the number stays, the stars are read");
  }

  @Test
  void toDate_blank_returnsNull() {// NOSONAR
    assertNull(McpToolUtils.toDate(null));
    assertNull(McpToolUtils.toDate(""));
    assertNull(McpToolUtils.toDate("   "));
  }

  @Test
  void formatDate_long_nullOrNonPositive_returnsNull() {// NOSONAR
    assertNull(McpToolUtils.formatDate((Long) null));
    assertNull(McpToolUtils.formatDate(0L));
    assertNull(McpToolUtils.formatDate(-1L));
  }

  @Test
  void formatDate_date_null_returnsNull() {// NOSONAR
    assertNull(McpToolUtils.formatDate((Date) null));
  }

  @Test
  void formatDate_and_toDate_roundTrip() throws Exception { // NOSONAR
    String username = "root";
    Identity userIdentity = new Identity(username);
    ConversationState state = new ConversationState(userIdentity);
    ConversationState.setCurrent(state);

    CommonsUtils.getService(OrganizationService.class)
                .getUserProfileHandler()
                .findUserProfileByName(username)
                .setAttribute("exo.timezone", "UTC");

    Date now = new Date();
    String formatted = McpToolUtils.formatDate(now);

    assertNotNull(formatted);

    Date parsed = McpToolUtils.toDate(formatted);
    assertNotNull(parsed);

    long deltaMs = Math.abs(parsed.getTime() - now.getTime());
    assertTrue(deltaMs < 2000, "Expected roundtrip date to be within 2s, got delta=" + deltaMs + "ms");
  }

  /**
   * A top-level {@code _base64} string becomes its decoded size, a data URI
   * prefix and whitespace not counted, and the other arguments stay.
   */
  @Test
  void redactBase64ReplacesTheImageWithItsDecodedSize() {
    String twoMb = "data:image/png;base64," + "AAAA\n".repeat(699_051);
    String redacted = redactBase64ForPublication("{\"name\":\"x\",\"image_base64\":\"" + twoMb.replace("\n", "\\n") + "\"}");

    assertEquals("{\"name\":\"x\",\"image_base64\":\"[image, 2.0 MB]\"}", redacted);
    assertEquals("{\"image_base64\":\"[image, 1 KB]\"}", redactBase64ForPublication("{\"image_base64\":\"" + "A".repeat(1_000) + "\"}"));
    assertEquals("{\"image_base64\":\"[image, 3 KB]\"}", redactBase64ForPublication("{\"image_base64\":\"" + "A".repeat(4_000) + "\"}"));
  }

  /**
   * Every top-level argument whose name ends with {@code _base64} is
   * redacted, and none that is nested or that isn't a string.
   */
  @Test
  void redactBase64OnlyTouchesTopLevelStringsWithTheSuffix() {
    String redacted = redactBase64ForPublication("{\"a_base64\":\"AAAA\",\"b_base64\":\"BBBBBBBB\",\"n_base64\":5,"
                                                 + "\"nested\":{\"c_base64\":\"CCCC\"},\"base64x\":\"DDDD\"}");

    assertEquals("{\"a_base64\":\"[image, 1 KB]\",\"b_base64\":\"[image, 1 KB]\",\"n_base64\":5,"
                 + "\"nested\":{\"c_base64\":\"CCCC\"},\"base64x\":\"DDDD\"}",
                 redacted);
  }

  /**
   * An input without a {@code _base64} argument is published byte for byte,
   * whatever its length, its spacing or its escapes.
   */
  @Test
  void redactBase64LeavesAnInputWithoutTheSuffixUntouched() {
    String spaced = "{ \"message\" : \"h\\u00e9llo\",  \"n\":1 }";
    String large = "{\"html\":\"" + "x".repeat(MAX_PUBLISHED_INPUT_LENGTH * 2) + "\"}";
    String suffixInsideKey = "{ \"image_base64_x\" : \"AAAA\" }";

    assertEquals(spaced, redactBase64ForPublication(spaced));
    assertEquals(large, redactBase64ForPublication(large));
    assertEquals(suffixInsideKey, redactBase64ForPublication(suffixInsideKey));
    assertNull(redactBase64ForPublication(null));
  }

  /**
   * An argument whose name is written with a unicode escape is still found
   * on a long input, and redacted.
   */
  @Test
  void redactBase64FindsAnEscapedKeyOnALongInput() {
    String input = "{\"image\\u005fbase64\":\"" + "A".repeat(MAX_PUBLISHED_INPUT_LENGTH * 2) + "\"}";

    String published = redactBase64ForPublication(input);

    assertTrue(published.length() < 100, published);
    assertTrue(published.contains("[image, "), published);
    assertFalse(published.contains("AAAA"), published);
  }

  /**
   * A short input whose argument name is written with a unicode escape, so
   * that its text holds no {@code base64}, is redacted too. Mutant: a text
   * pre-check that skips parsing a short input without {@code base64}.
   */
  @Test
  void redactBase64FindsAnEscapedKeyOnAShortInput() {
    String input = "{\"image_b\\u0061se64\":\"" + "A".repeat(4_000) + "\"}";

    assertEquals("{\"image_base64\":\"[image, 3 KB]\"}", redactBase64ForPublication(input));
  }

  /**
   * An image argument spelled as the tool binds it, {@code imageBase64}, or
   * as {@code image_Base64}, is redacted on a short input too: both bind to
   * the tool's {@code imageBase64}. Mutants: a case-sensitive text pre-check
   * that skips parsing a short input; the raw name matched instead of the
   * bound one.
   */
  @Test
  void redactBase64FindsACamelCaseImageArgument() {
    String camelCase = "{\"imageBase64\":\"" + "A".repeat(4_000) + "\"}";
    String mixed = "{\"image_Base64\":\"" + "A".repeat(4_000) + "\"}";

    assertEquals("{\"imageBase64\":\"[image, 3 KB]\"}", redactBase64ForPublication(camelCase));
    assertEquals("{\"image_Base64\":\"[image, 3 KB]\"}", redactBase64ForPublication(mixed));
  }

  /**
   * A short input whose argument name binds to {@code imageBase64} or
   * {@code base64} only once the binding drops an underscore before a digit
   * ({@code image_base_64}, {@code base_64}) is redacted too, since every input
   * is parsed. Mutant: a text pre-check that skips parsing a short input whose
   * lower-cased text holds no {@code base64}.
   */
  @Test
  void redactBase64FindsANameThatBindsThroughAnUnderscoreBeforeADigit() {
    String image = "{\"image_base_64\":\"" + "A".repeat(4_000) + "\"}";
    String file = "{\"base_64\":\"" + "A".repeat(4_000) + "\"}";

    assertEquals("{\"image_base_64\":\"[image, 3 KB]\"}", redactBase64ForPublication(image));
    assertEquals("{\"base_64\":\"[file, 3 KB]\"}", redactBase64ForPublication(file));
  }

  /**
   * A short input with no base64 argument is returned as the caller wrote it,
   * never re-serialised.
   */
  @Test
  void redactBase64LeavesAShortInputWithoutBase64ArgumentUnchanged() {
    String input = "{ \"title\" : \"Weekly\",  \"ratio\": 1.10 }";

    assertSame(input, redactBase64ForPublication(input));
  }

  /**
   * An input the tool reads although something follows the object (Spring
   * AI's mapper ignores trailing tokens) is read the same way here: its image
   * is redacted, and what follows the object is never published, even when
   * the object carries no image. Mutants: the strict mapper used to read the
   * input; the input returned as is when no argument is redacted.
   */
  @Test
  void redactBase64ReadsAnInputWithTrailingTokensAsTheToolDoes() {
    String image = "{\"image_base64\":\"" + "A".repeat(4_000) + "\"} x";
    String trailingImage = "{\"title\":\"t\"} {\"image_base64\":\"" + "A".repeat(4_000) + "\"}";

    assertEquals("{\"image_base64\":\"[image, 3 KB]\"}", redactBase64ForPublication(image));
    assertEquals("{\"title\":\"t\"}", redactBase64ForPublication(trailingImage));
  }

  /**
   * The redaction reads every input the tool's argument binding reads: what
   * Spring AI's {@code JsonHelper} binds to a map is read as the same object
   * here, so no input the tool accepts falls back to the not-readable note.
   */
  @Test
  void redactBase64ReadsWhatTheToolBindingReads() {
    JsonHelper toolBinding = new JsonHelper();
    for (String input : List.of("{\"a\":1} x", "{\"a\":1}  ", "{\"a\":\"b\"}\n{\"c\":2}")) {
      Map<String, Object> bound = toolBinding.fromJson(input, new ParameterizedTypeReference<Map<String, Object>>() {
      });
      String published = redactBase64ForPublication(input);
      assertEquals(bound, toolBinding.fromJson(published, new ParameterizedTypeReference<Map<String, Object>>() {
      }), input);
    }
  }

  /**
   * An input that can't be read as a JSON object, however short, is never
   * published as is: it becomes the not-readable note. Mutant: a short
   * unreadable input returned as is.
   */
  @Test
  void redactBase64NeverPublishesAnUnreadableInputAsIs() {
    assertEquals(ARGUMENTS_NOT_READABLE_NOTE, redactBase64ForPublication("not a json { input"));
    assertEquals(ARGUMENTS_NOT_READABLE_NOTE, redactBase64ForPublication("[\"image_base64\",\"AAAA\"]"));
    assertEquals(ARGUMENTS_NOT_READABLE_NOTE, redactBase64ForPublication("\"AAAA\""));
    assertEquals(ARGUMENTS_NOT_READABLE_NOTE, redactBase64ForPublication(""));
    assertEquals("{\"_note\":\"[arguments not readable]\"}", ARGUMENTS_NOT_READABLE_NOTE);
  }

  /**
   * A top-level string argument named exactly {@code base64}, as the document
   * tools name their file, becomes a file placeholder, short or long, while a
   * nested one or a longer name containing it stays. Mutants: the exact name
   * not matched; a text pre-check keyed on the image suffix only.
   */
  @Test
  void redactBase64ReplacesTheFileArgumentWithItsDecodedSize() {
    String shortFile = "{\"title\":\"report.pdf\",\"base64\":\"" + "A".repeat(4_000) + "\"}";
    String longFile = "{\"base64\":\"" + "A".repeat(MAX_PUBLISHED_INPUT_LENGTH * 2) + "\"}";
    String others = "{\"nested\":{\"base64\":\"CCCC\"},\"base64x\":\"DDDD\"}";

    assertEquals("{\"title\":\"report.pdf\",\"base64\":\"[file, 3 KB]\"}", redactBase64ForPublication(shortFile));
    assertEquals("{\"base64\":\"[file, 96 KB]\"}", redactBase64ForPublication(longFile));
    assertEquals(others, redactBase64ForPublication(others));
  }

  /**
   * An input that isn't a JSON object is never published as is: a short one
   * becomes the not-readable note, a long one the too-large note.
   */
  @Test
  void redactBase64BoundsAnInputThatIsNotAJsonObject() {
    String shortBroken = "{\"image_base64\":\"AAAA";
    String longBroken = "{\"image_base64\":\"" + "A".repeat(MAX_PUBLISHED_INPUT_LENGTH + 1);
    String longArray = "[\"image_base64\"," + "\"A\",".repeat(MAX_PUBLISHED_INPUT_LENGTH) + "1]";

    assertEquals(ARGUMENTS_NOT_READABLE_NOTE, redactBase64ForPublication(shortBroken));
    assertEquals(ARGUMENTS_TOO_LARGE_NOTE, redactBase64ForPublication(longBroken));
    assertEquals(ARGUMENTS_TOO_LARGE_NOTE, redactBase64ForPublication(longArray));
    assertEquals("{\"_note\":\"[arguments too large to show]\"}", ARGUMENTS_TOO_LARGE_NOTE);
  }

  /**
   * The digest of a definition is the one the forms author computes from git
   * history with {@code jq -jcS '{description, input_schema}' | shasum -a 256}:
   * the literal was computed that way (jq 1.7.1), on an entry whose schema
   * lists its keys out of order, nested, with a non-ASCII description holding
   * quotes and a line break. Mutant: the keys left in the file's order.
   */
  @Test
  void definitionDigest_isTheDigestOfTheSortedCompactJsonJqPrints() {// NOSONAR
    String schema = "{\"type\":\"object\",\"properties\":{\"b\":{\"type\":\"string\"},"
        + "\"a\":{\"enum\":[\"x\",\"y\"],\"type\":\"integer\",\"minimum\":1}},\"required\":[\"b\"]}";
    assertEquals("3c7ee9a085496241bb866c0a22f899e9c4b0417fca4c2ffcf65a4e213aaba215",
                 McpToolUtils.definitionDigest("Finds the files \u2014 \u00e9 \"quoted\"\nline two", schema));
    assertEquals("303dfa54d6812f883bcf81f9f290605acf25df946cd254764ce647052e545b73",
                 McpToolUtils.definitionDigest("OldDesc", "{ \"type\" : \"object\" }"));
  }

  /**
   * Whitespace and key order don't change the digest; the description and
   * the schema do. A schema that is not JSON is refused.
   */
  @Test
  void definitionDigest_ignoresLayoutButNotContent() {// NOSONAR
    String digest = McpToolUtils.definitionDigest("Desc", "{\"type\":\"object\",\"required\":[\"a\",\"b\"]}");
    assertEquals(digest, McpToolUtils.definitionDigest("Desc", "{ \"required\" : [\"a\", \"b\"],\n  \"type\":\"object\"}"));
    assertFalse(digest.equals(McpToolUtils.definitionDigest("Desc ", "{\"type\":\"object\",\"required\":[\"a\",\"b\"]}")));
    assertFalse(digest.equals(McpToolUtils.definitionDigest("Desc", "{\"type\":\"object\",\"required\":[\"b\",\"a\"]}")));
    assertThrows(IllegalArgumentException.class, () -> McpToolUtils.definitionDigest("Desc", "{not json"));
  }

  /**
   * An upgrades file is read with its unknown keys ignored; a file that can't
   * be parsed gives no entry rather than an error.
   *
   * @param tmp a temporary folder
   */
  @Test
  void parseToolDefinitionUpgrades_readsTheEntries_ignoresABrokenFile(@TempDir Path tmp) throws Exception {// NOSONAR
    Path file = tmp.resolve("ai-tool-definition-upgrades.json");
    Files.writeString(file, """
        { "version": 2, "tools": [ { "name": "alpha_tool", "replaced_definitions": ["aa", "bb"], "note": "x" } ] }
        """, StandardCharsets.UTF_8);
    List<ToolDefinitionUpgrade> upgrades = McpToolUtils.parseToolDefinitionUpgrades(file.toUri().toURL());
    assertEquals(List.of(new ToolDefinitionUpgrade(TOOL_NAME, List.of("aa", "bb"))), upgrades);

    Path broken = tmp.resolve("broken.json");
    Files.writeString(broken, "{ \"tools\": [", StandardCharsets.UTF_8);
    assertTrue(McpToolUtils.parseToolDefinitionUpgrades(broken.toUri().toURL()).isEmpty());
  }

  private static final String USER_LINK  =
                                        "<a class=\"user-suggester\" href=\"http://localhost/portal/dw/profile/mary\" v-identity-popover=\"{id: '4',username: 'mary',}\" target=\"_self\">Mary <span>(Guest)</span></a>";

  private static final String ROLE_LINK  =
                                        "<a class=\"user-suggester\" href=\"/portal/s/12\" data-identity-id=\"40\" data-role=\"member\">Members</a>";

  /** The text EVA sent on 24 Dec, its quotes and its line break escaped twice. */
  @Test
  void contentToHtml_keepsTheMentionOfALinkCopiedWithEscapedQuotes() {// NOSONAR
    String copied = "<p>Opens at 8:30.</p>\\n<p>" + USER_LINK.replace("\"", "\\\"") + " keeps the badges.</p>";

    assertEquals("<p>Opens at 8:30.</p>\n<p>@mary keeps the badges.</p>", McpToolUtils.contentToHtml(copied));
  }

  @Test
  void contentToHtml_readsMentionLinksInMarkdown() {// NOSONAR
    assertEquals("<p><strong>Ask</strong> @mary , then @member:40</p>\n",
                 McpToolUtils.contentToHtml("**Ask** " + USER_LINK + ", then " + ROLE_LINK));
    assertNull(McpToolUtils.contentToHtml(null));
  }

  @Test
  void contentToHtml_leavesOtherLinksAndCodeAsTheyAre() {// NOSONAR
    for (String text : new String[] { "<p><a href=\"http://localhost/portal/dw/profile/mary\">Mary</a></p>",
                                      "<p>See</p><pre>" + USER_LINK + "</pre>",
                                      "<p>See</p><code>" + USER_LINK + "</code>",
                                      "<p>See</p>\n```\n" + USER_LINK + "\n```" }) {
      assertEquals(text, McpToolUtils.contentToHtml(text));
    }
  }

  @Test
  void contentToHtml_removesOnlyTheEscapedLineBreaksBetweenBlocks() {// NOSONAR
    assertEquals("<p>a</p>\n<ul><li>b</li>\n</ul>\n", McpToolUtils.contentToHtml("<p>a</p>\\n\\n<ul><li>b</li> \\n </ul>\\n"));
    assertEquals("<ul>\n<li>a</li>\n</ul>\n<hr>\n<p>b</p>", McpToolUtils.contentToHtml("<ul>\\n<li>a</li>\\r\\n</ul>\\n<hr>\\n<p>b</p>"));
    assertEquals("<p>a</p><table>\n<tr>\n<td>b</td>\n</tr>\n</table>",
                 McpToolUtils.contentToHtml("<p>a</p><table>\\n<tr>\\n<td>b</td>\\n</tr>\\n</table>"));
    assertEquals("<pre>a\\n<b>b</b></pre>\n<p>c</p>", McpToolUtils.contentToHtml("<pre>a\\n<b>b</b></pre>\\n<p>c</p>"));
    for (String text : new String[] { "<p>C:\\new and \\n too</p>", "<pre><p>a</p>\\n<p>b</p></pre>", "<p>a</p>\\nb" }) {
      assertEquals(text, McpToolUtils.contentToHtml(text));
    }
  }

  /** However its attributes are quoted, a link that would display a mention is one, and only a known role is. */
  @Test
  void contentToHtml_readsEveryWayToWriteAMentionLink() {// NOSONAR
    for (String attributes : new String[] { "class='user-suggester' href='/portal/dw/profile/mary'",
                                            "href=/portal/dw/profile/mary class=user-suggester",
                                            "title=\"a > b\" CLASS=\"x user-suggester\" href=\"/portal/dw/profile/mary?tab=1\"",
                                            "class=\"user&#45;suggester\" href=\"/portal/dw/profile&#47;mary\"",
                                            "class=\"user-suggester\" title=\"href='/profile/paul'\" href=\"/portal/dw/profile/mary\"" }) {
      assertEquals("<p>@mary</p>", McpToolUtils.contentToHtml("<p><a " + attributes + ">Mary</a></p>"), attributes);
    }
    String forged = "<p>" + ROLE_LINK.replace("\"member\"", "\"john x\"") + "</p>";
    assertEquals(forged, McpToolUtils.contentToHtml(forged));
    assertEquals(forged, McpToolUtils.linksToMentions(forged));
  }

  /** The platform writes the {@code @} and the {@code +} of a login as entities in its link. */
  @Test
  void linksToMentions_readsALoginWrittenWithEntities() {// NOSONAR
    assertEquals("@john+x@acme.com ",
                 McpToolUtils.linksToMentions(USER_LINK.replace("profile/mary", "profile/john&#43;x&#64;acme.com") + " "));
  }

  /** The platform displays the mentions of code as links: they are mentions as the others. */
  @Test
  void linksToMentions_readsTheMentionsOfCode() {// NOSONAR
    assertEquals("<pre><code>@mary</code></pre>", McpToolUtils.linksToMentions("<pre><code>" + USER_LINK + "</code></pre>"));
  }

  /** A long broken text is read in one pass, without exhausting the stack. */
  @Test
  void contentToHtml_readsLongBrokenTextsQuickly() {// NOSONAR
    for (String part : new String[] { "<a ", "<a class=\"", "<a class='", "<a class=\"user-suggester\" href=\"/profile/mary\">", "<code>",
                                      "<pre>", "<p>\\n", "\\n", "\n```\n<a ", "\"'" }) {
      String text = "<p>user-suggester</p>\\n" + part.repeat(100_000 / part.length());
      assertTimeoutPreemptively(Duration.ofSeconds(5), () -> McpToolUtils.contentToHtml(text), part);
    }
    String longName = "<a " + "a".repeat(100_000) + ">";
    assertTimeoutPreemptively(Duration.ofSeconds(5), () -> McpToolUtils.contentToHtml(longName), "a long attribute name");
  }

  @Test
  void linksToMentions_turnsBackOnlyTheMentionedUsers() {// NOSONAR
    String paul = USER_LINK.replace("mary", "paul");

    assertEquals("@mary " + paul + " @member:40",
                 McpToolUtils.linksToMentions(USER_LINK + " " + paul + " " + ROLE_LINK, "mary"::equals));
  }

  @Test
  void userLinksToMentions_keepsTheLinkOfARole() {// NOSONAR
    assertEquals("@mary " + ROLE_LINK, McpToolUtils.userLinksToMentions(USER_LINK + " " + ROLE_LINK));
  }

  /** A password is told, never shown, whatever its spelling or its type; an empty one is none (EXO-98516). Mutants: the value kept; only its exact spelling. */
  @Test
  void aPasswordIsNeverPublished() {
    assertEquals("{\"document_id\":\"d\",\"password\":\"[password]\"}", redactBase64ForPublication("{\"document_id\":\"d\",\"password\":\"Hunter2222\"}"));
    assertEquals("{\"Password\":\"[password]\"}", redactBase64ForPublication("{\"Password\":123456789}"));
    assertEquals("{\"password_\":\"[password]\"}", redactBase64ForPublication("{\"password_\":\"Hunter2222\"}"));
    for (String none : new String[] { "{\"password\":\" \"}", "{\"password\":null}", "{\"title\":\"password\"}" }) {
      assertSame(none, redactBase64ForPublication(none));
    }
  }

}
