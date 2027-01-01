/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2026 Meeds Association contact@meeds.io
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

import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ACTOR_AGENT_NAME_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ACTOR_KIND_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ACTOR_USER_NAME_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_AGENT_CHAIN_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_AGENT_NAME_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ID;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ID_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ON_BEHALF_OF_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_ORIGIN_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_SPACE_SCOPE_PARAM;
import static io.meeds.mcp.server.util.McpToolUtils.TOOL_CONTEXT_USER_NAME_PARAM;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2TokenIntrospectionClaimNames;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import io.meeds.mcp.server.constant.AnswerAudience;
import io.meeds.mcp.server.constant.Origin;
import io.meeds.mcp.server.constant.PrincipalKind;
import io.meeds.mcp.server.model.ActingIdentity;
import io.meeds.mcp.server.model.PrincipalRef;

/**
 * Pins how the MCP server resolves the acting identity of a tool call
 * (EXO-91056): from the internal client's headers only, behind the gate of
 * the user header, with the legacy headers read the way today's calls mean
 * them, and never from what any other caller sends.
 */
class McpToolUtilsActingIdentityTest {

  private static final String USERNAME = "john";

  /**
   * Clears the request and the security context.
   */
  @AfterEach
  void tearDown() {
    RequestContextHolder.resetRequestAttributes();
    SecurityContextHolder.clearContext();
  }

  /**
   * The internal client's acting-identity headers are read as sent: actor,
   * person, chain (a JSON array), origin and grant scope.
   */
  @Test
  void internalClientHeadersAreRead() {
    authenticateAsBearer(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                         McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, USERNAME);
    addIdentityHeaders(request, PrincipalKind.USER.name(), USERNAME, null, USERNAME, "[\"COMPLETION\",\"A,B\"]", "CHAT", "A,B");

    ActingIdentity identity = McpToolUtils.getCurrentActingIdentity();

    assertThat(identity).isEqualTo(ActingIdentity.person(USERNAME, Origin.CHAT).withHop("COMPLETION").withHop("A,B"));
    assertThat(identity.chain()).containsExactly("COMPLETION", "A,B");
  }

  /**
   * An internal client that sends only the legacy headers gets today's
   * meaning: a chat turn with the agent appended, or a source scope (a value
   * holding ':'), which is never an agent hop.
   */
  @Test
  void legacyHeadersAreReadAsToday() {
    authenticateAsBearer(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                         McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);

    bindRequest(TOOL_CONTEXT_ID, USERNAME);
    assertThat(McpToolUtils.getCurrentActingIdentity()).isEqualTo(ActingIdentity.person(USERNAME, Origin.CHAT));

    bindRequest(TOOL_CONTEXT_ID, USERNAME).addHeader(TOOL_CONTEXT_AGENT_NAME_ID_PARAM, "COMPLETION");
    assertThat(McpToolUtils.getCurrentActingIdentity()).isEqualTo(ActingIdentity.person(USERNAME, Origin.CHAT).withHop("COMPLETION"));

    bindRequest(TOOL_CONTEXT_ID, USERNAME).addHeader(TOOL_CONTEXT_AGENT_NAME_ID_PARAM, "schedule:12");
    ActingIdentity schedule = McpToolUtils.getCurrentActingIdentity();
    assertThat(schedule.chain()).isEmpty();
    assertThat(schedule.grantScope()).isEqualTo("schedule:12");
    assertThat(schedule.origin()).isEqualTo(Origin.SCHEDULE);

    bindRequest(TOOL_CONTEXT_ID, USERNAME).addHeader(TOOL_CONTEXT_AGENT_NAME_ID_PARAM, "email-filter:42");
    ActingIdentity emailFilter = McpToolUtils.getCurrentActingIdentity();
    assertThat(emailFilter.chain()).isEmpty();
    assertThat(emailFilter.grantScope()).isEqualTo("email-filter:42");
    assertThat(emailFilter.origin()).isEqualTo(Origin.SOURCE);
  }

  /**
   * The internal client's space scope header, {@code spaceScope}, is part of
   * the identity it sends: read as the space id, kept with the rest, and
   * required by an origin that answers in a space. Mutants: the header not
   * read; the header read under another name than the one the ai add-on
   * sends.
   */
  @Test
  void internalClientSpaceScopeIsRead() {
    authenticateAsBearer(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                         McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, USERNAME);
    addIdentityHeaders(request, PrincipalKind.USER.name(), USERNAME, null, USERNAME, "[\"COMPLETION\"]", "MENTION", "COMPLETION");
    request.addHeader("spaceScope", "42");

    ActingIdentity identity = McpToolUtils.getCurrentActingIdentity();

    assertThat(identity).isEqualTo(ActingIdentity.person(USERNAME, Origin.MENTION, 42L).withHop("COMPLETION"));
    assertThat(identity.spaceScope()).isEqualTo(42L);
  }

  /**
   * An origin that answers in a space without the space scope header, a space
   * scope that isn't a plain space id, and a space scope sent with the legacy
   * headers alone are all refused, never read as "no limit". Mutants: the
   * legacy-path check removed; the header's format check relaxed.
   */
  @Test
  void refusedSpaceScopeHeadersThrow() {
    authenticateAsBearer(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                         McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);

    addIdentityHeaders(bindRequest(TOOL_CONTEXT_ID, USERNAME), "USER", USERNAME, null, USERNAME, "[]", "MENTION", null);
    assertThatThrownBy(McpToolUtils::getCurrentActingIdentity).isInstanceOf(IllegalStateException.class);

    for (String value : new String[] { "abc", "0", "-4", "012", "4 ", "", "99999999999999999999" }) {
      MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, USERNAME);
      addIdentityHeaders(request, "USER", USERNAME, null, USERNAME, "[]", "CHAT", null);
      request.addHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM, value);
      assertThatThrownBy(McpToolUtils::getCurrentActingIdentity).as(value).isInstanceOf(IllegalStateException.class);
    }

    bindRequest(TOOL_CONTEXT_ID, USERNAME).addHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM, "42");
    assertThatThrownBy(McpToolUtils::getCurrentActingIdentity).isInstanceOf(IllegalStateException.class);
  }

  /**
   * An external client can't set a space scope, nor lift one: its call is its
   * token's user, unlimited, whatever headers it sends. Mutant: the header
   * read outside the internal client's gate.
   */
  @Test
  void externalClientCannotSetASpaceScope() {
    authenticateAsBearer("mary", "claude-desktop");
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, USERNAME);
    addIdentityHeaders(request, PrincipalKind.USER.name(), "mary", null, "mary", "[]", "MENTION", null);
    request.addHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM, "42");

    ActingIdentity identity = McpToolUtils.getCurrentActingIdentity();

    assertThat(identity).isEqualTo(ActingIdentity.external("mary"));
    assertThat(identity.spaceScope()).isNull();
  }

  /**
   * The internal client's {@code audience} header is part of the identity it
   * sends; without it the readers are unknown, a chat's included, and so are
   * they with the legacy headers alone. Mutants: the header not read; an
   * audience guessed from the origin.
   */
  @Test
  void internalClientAudienceIsRead() {
    authenticateAsBearer(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                         McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);

    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, USERNAME);
    addIdentityHeaders(request, "USER", USERNAME, null, USERNAME, "[]", "CHAT", null);
    request.addHeader("audience", "ASKER");
    assertThat(McpToolUtils.getCurrentActingIdentity().audience()).isEqualTo(AnswerAudience.ASKER);

    addIdentityHeaders(bindRequest(TOOL_CONTEXT_ID, USERNAME), "USER", USERNAME, null, USERNAME, "[]", "CHAT", null);
    assertThat(McpToolUtils.getCurrentActingIdentity().audience()).isNull();

    bindRequest(TOOL_CONTEXT_ID, USERNAME).addHeader("audience", "ASKER");
    assertThat(McpToolUtils.getCurrentActingIdentity().audience()).isNull();
  }

  /**
   * An audience that names none, or that an answer of the origin doesn't have,
   * is refused, never read as unknown nor as the wider one.
   */
  @Test
  void refusedAudienceHeadersThrow() {
    authenticateAsBearer(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                         McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);

    for (String value : new String[] { "", "EVERYONE", "SPACE_MEMBERS" }) {
      MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, USERNAME);
      addIdentityHeaders(request, "USER", USERNAME, null, USERNAME, "[]", "CHAT", null);
      request.addHeader("audience", value);
      assertThatThrownBy(McpToolUtils::getCurrentActingIdentity).as(value).isInstanceOf(IllegalStateException.class);
    }
  }

  /**
   * An external client is read by its token's user alone, whatever audience it
   * sends. Mutant: the header read outside the internal client's gate.
   */
  @Test
  void externalClientCannotSetItsAudience() {
    authenticateAsBearer("mary", "claude-desktop");
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, USERNAME);
    addIdentityHeaders(request, "USER", "mary", null, "mary", "[]", "SCHEDULE", null);
    request.addHeader("audience", "SPACE_MEMBERS");

    assertThat(McpToolUtils.getCurrentActingIdentity().audience()).isEqualTo(AnswerAudience.ASKER);
  }

  /**
   * T13: a caller other than the internal client gets its token's user, an
   * empty chain and the external origin, whatever headers it sends, the
   * context id included.
   */
  @Test
  void forgedHeadersOfAUserTokenAreIgnored() {
    authenticateAsBearer("mary", "claude-desktop");
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, USERNAME);
    request.addHeader(TOOL_CONTEXT_AGENT_NAME_ID_PARAM, "EMAIL_ASSISTANT");
    addIdentityHeaders(request, PrincipalKind.AGENT.name(), "agent-mail", "EMAIL_ASSISTANT", null, "[\"EMAIL_ASSISTANT\"]", "MENTION",
                       "agent-user:EMAIL_ASSISTANT");

    ActingIdentity identity = McpToolUtils.getCurrentActingIdentity();

    assertThat(identity).isEqualTo(ActingIdentity.external("mary"));
    assertThat(identity.subject()).isEqualTo("mary");
    assertThat(identity.chain()).isEmpty();
    assertThat(identity.grantScope()).isNull();
    assertThat(identity.origin()).isEqualTo(Origin.EXTERNAL_MCP);
  }

  /**
   * The internal client's headers are trusted under the user header's gate
   * only: a wrong context id, or no user, resolves no identity.
   */
  @Test
  void internalClientWithoutTheGateResolvesNothing() {
    authenticateAsBearer(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                         McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);
    MockHttpServletRequest request = bindRequest("forged-context-id", USERNAME);
    addIdentityHeaders(request, PrincipalKind.USER.name(), USERNAME, null, USERNAME, "[]", "CHAT", null);
    assertThat(McpToolUtils.getCurrentActingIdentity()).isNull();

    bindRequest(TOOL_CONTEXT_ID, null);
    assertThat(McpToolUtils.getCurrentActingIdentity()).isNull();

    SecurityContextHolder.clearContext();
    assertThat(McpToolUtils.getCurrentActingIdentity()).isNull();
  }

  /**
   * R3 on the server, and malformed headers: an agent account acting for a
   * person or announcing a grant scope other than its own, an unknown kind or
   * origin, a missing or comma-joined chain are refused with an
   * {@link IllegalStateException}.
   */
  @Test
  void refusedIdentityHeadersThrow() {
    authenticateAsBearer(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                         McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);

    addIdentityHeaders(bindRequest(TOOL_CONTEXT_ID, USERNAME), "AGENT", "agent-mail", "EMAIL_ASSISTANT", USERNAME, "[\"EMAIL_ASSISTANT\"]",
                       "SCHEDULE", null);
    assertThatThrownBy(McpToolUtils::getCurrentActingIdentity).isInstanceOf(IllegalStateException.class);

    addIdentityHeaders(bindRequest(TOOL_CONTEXT_ID, USERNAME), "AGENT", "agent-mail", "EMAIL_ASSISTANT", null, "[\"EMAIL_ASSISTANT\"]",
                       "SCHEDULE", "agent-user:COMPLETION");
    assertThatThrownBy(McpToolUtils::getCurrentActingIdentity).isInstanceOf(IllegalStateException.class);

    addIdentityHeaders(bindRequest(TOOL_CONTEXT_ID, USERNAME), "AGENT", "agent-mail", "EMAIL_ASSISTANT", null, "[\"EMAIL_ASSISTANT\"]",
                       "SCHEDULE", "EMAIL_ASSISTANT");
    assertThatThrownBy(McpToolUtils::getCurrentActingIdentity).isInstanceOf(IllegalStateException.class);

    addIdentityHeaders(bindRequest(TOOL_CONTEXT_ID, USERNAME), "AGENT", "agent-mail", "EMAIL_ASSISTANT", null, "[\"EMAIL_ASSISTANT\"]",
                       "SCHEDULE", "agent-user:EMAIL_ASSISTANT");
    assertThatThrownBy(McpToolUtils::getCurrentActingIdentity).as("the agent's name id is not the account's login")
                                                              .isInstanceOf(IllegalStateException.class);

    addIdentityHeaders(bindRequest(TOOL_CONTEXT_ID, USERNAME), "AGENT", "agent-mail", "EMAIL_ASSISTANT", null, "[\"EMAIL_ASSISTANT\"]",
                       "SCHEDULE", "agent-user:agent-mail");
    assertThat(McpToolUtils.getCurrentActingIdentity().grantScope()).isEqualTo("agent-user:agent-mail");

    addIdentityHeaders(bindRequest(TOOL_CONTEXT_ID, USERNAME), "ROBOT", USERNAME, null, USERNAME, "[]", "CHAT", null);
    assertThatThrownBy(McpToolUtils::getCurrentActingIdentity).isInstanceOf(IllegalStateException.class);

    addIdentityHeaders(bindRequest(TOOL_CONTEXT_ID, USERNAME), "USER", USERNAME, null, USERNAME, "[]", "TELEPATHY", null);
    assertThatThrownBy(McpToolUtils::getCurrentActingIdentity).isInstanceOf(IllegalStateException.class);

    addIdentityHeaders(bindRequest(TOOL_CONTEXT_ID, USERNAME), "USER", USERNAME, null, USERNAME, null, "CHAT", null);
    assertThatThrownBy(McpToolUtils::getCurrentActingIdentity).isInstanceOf(IllegalStateException.class);

    addIdentityHeaders(bindRequest(TOOL_CONTEXT_ID, USERNAME), "USER", USERNAME, null, USERNAME, "COMPLETION,EMAIL_ASSISTANT", "CHAT", null);
    assertThatThrownBy(McpToolUtils::getCurrentActingIdentity).isInstanceOf(IllegalStateException.class);
  }

  /**
   * The scope a digital worker's write in its space announces,
   * {@code agent-user:<login>:space:<id>} (ai's
   * {@code AiToolGrantService#getDigitalWorkerAgentScope}), is its own when
   * the id is the call's space scope; with another space, without a space
   * scope, or with another account's login, it is refused. Mutants: the check
   * that accepts the agent's name id only, which refuses the accepted cases;
   * one that ignores the space id or the space scope, or reads the name id
   * instead of the login, which accepts a refused case.
   */
  @Test
  void agentAccountGrantScopeOfItsSpaceIsItsOwnInThatSpaceOnly() {
    authenticateAsBearer(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                         McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);

    MockHttpServletRequest inItsSpace = bindRequest(TOOL_CONTEXT_ID, "eva-bot");
    addIdentityHeaders(inItsSpace, "AGENT", "eva-bot", "SALES_ASSISTANT", null, "[\"SALES_ASSISTANT\"]", "PROPOSAL",
                       "agent-user:eva-bot:space:7");
    inItsSpace.addHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM, "7");
    ActingIdentity identity = McpToolUtils.getCurrentActingIdentity();
    assertThat(identity.grantScope()).isEqualTo("agent-user:eva-bot:space:7");
    assertThat(identity.spaceScope()).isEqualTo(7L);
    assertThat(identity.actor()).isEqualTo(PrincipalRef.agent("eva-bot", "SALES_ASSISTANT"));

    MockHttpServletRequest accountScope = bindRequest(TOOL_CONTEXT_ID, "eva-bot");
    addIdentityHeaders(accountScope, "AGENT", "eva-bot", "SALES_ASSISTANT", null, "[\"SALES_ASSISTANT\"]", "PROPOSAL",
                       "agent-user:eva-bot");
    accountScope.addHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM, "7");
    assertThat(McpToolUtils.getCurrentActingIdentity().grantScope()).isEqualTo("agent-user:eva-bot");

    MockHttpServletRequest otherSpace = bindRequest(TOOL_CONTEXT_ID, "eva-bot");
    addIdentityHeaders(otherSpace, "AGENT", "eva-bot", "SALES_ASSISTANT", null, "[\"SALES_ASSISTANT\"]", "PROPOSAL",
                       "agent-user:eva-bot:space:8");
    otherSpace.addHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM, "7");
    assertThatThrownBy(McpToolUtils::getCurrentActingIdentity).as("another space").isInstanceOf(IllegalStateException.class);

    addIdentityHeaders(bindRequest(TOOL_CONTEXT_ID, "eva-bot"), "AGENT", "eva-bot", "SALES_ASSISTANT", null, "[\"SALES_ASSISTANT\"]",
                       "PROPOSAL", "agent-user:eva-bot:space:7");
    assertThatThrownBy(McpToolUtils::getCurrentActingIdentity).as("no space scope").isInstanceOf(IllegalStateException.class);

    MockHttpServletRequest otherAccount = bindRequest(TOOL_CONTEXT_ID, "eva-bot");
    addIdentityHeaders(otherAccount, "AGENT", "eva-bot", "SALES_ASSISTANT", null, "[\"SALES_ASSISTANT\"]", "PROPOSAL",
                       "agent-user:support-desk:space:7");
    otherAccount.addHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM, "7");
    assertThatThrownBy(McpToolUtils::getCurrentActingIdentity).as("another account").isInstanceOf(IllegalStateException.class);

    MockHttpServletRequest nameId = bindRequest(TOOL_CONTEXT_ID, "eva-bot");
    addIdentityHeaders(nameId, "AGENT", "eva-bot", "SALES_ASSISTANT", null, "[\"SALES_ASSISTANT\"]", "PROPOSAL",
                       "agent-user:SALES_ASSISTANT:space:7");
    nameId.addHeader(TOOL_CONTEXT_SPACE_SCOPE_PARAM, "7");
    assertThatThrownBy(McpToolUtils::getCurrentActingIdentity).as("the agent's name id").isInstanceOf(IllegalStateException.class);
  }

  /**
   * The identity is resolved once per request: a tool reading it during the
   * call sees the one the server checked, even if the request changes.
   */
  @Test
  void identityIsResolvedOncePerRequest() {
    authenticateAsBearer(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                         McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);
    MockHttpServletRequest request = bindRequest(TOOL_CONTEXT_ID, USERNAME);
    ActingIdentity first = McpToolUtils.getCurrentActingIdentity();

    request.addHeader(TOOL_CONTEXT_AGENT_NAME_ID_PARAM, "COMPLETION");

    assertThat(McpToolUtils.getCurrentActingIdentity()).isSameAs(first);
  }

  /**
   * Adds the acting-identity headers, each one only when given.
   *
   * @param request       the request
   * @param kind          the actor kind
   * @param actorUserName the actor login
   * @param actorAgent    the actor agent
   * @param onBehalfOf    the person
   * @param chain         the chain
   * @param origin        the origin
   * @param grantScope    the grant scope, sent as the agent header
   */
  private static void addIdentityHeaders(MockHttpServletRequest request, // NOSONAR the headers, each one its own
                                         String kind,
                                         String actorUserName,
                                         String actorAgent,
                                         String onBehalfOf,
                                         String chain,
                                         String origin,
                                         String grantScope) {
    Map<String, String> headers = new java.util.HashMap<>();
    headers.put(TOOL_CONTEXT_ACTOR_KIND_PARAM, kind);
    headers.put(TOOL_CONTEXT_ACTOR_USER_NAME_PARAM, actorUserName);
    headers.put(TOOL_CONTEXT_ACTOR_AGENT_NAME_ID_PARAM, actorAgent);
    headers.put(TOOL_CONTEXT_ON_BEHALF_OF_PARAM, onBehalfOf);
    headers.put(TOOL_CONTEXT_AGENT_CHAIN_PARAM, chain);
    headers.put(TOOL_CONTEXT_ORIGIN_PARAM, origin);
    headers.put(TOOL_CONTEXT_AGENT_NAME_ID_PARAM, grantScope);
    headers.forEach((name, value) -> {
      if (value != null) {
        request.addHeader(name, value);
      }
    });
  }

  /**
   * Authenticates with an introspected bearer token.
   *
   * @param principalName the token subject
   * @param clientId      the owning OAuth client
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

  /**
   * Binds a fresh request with the context id and user headers.
   *
   * @param contextId the context id header
   * @param userName  the user header, null for none
   * @return the request, to add headers to
   */
  private static MockHttpServletRequest bindRequest(String contextId, String userName) {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(TOOL_CONTEXT_ID_PARAM, contextId);
    if (userName != null) {
      request.addHeader(TOOL_CONTEXT_USER_NAME_PARAM, userName);
    }
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    return request;
  }

  /**
   * The answer a retried turn answers again is read from the internal client's
   * call only, and only when it is a number. Mutants: the header read whoever
   * calls; a zero or a word kept.
   */
  @Test
  void theRetriedAnswerIsReadFromTheInternalClientsCallOnly() {
    assertThat(McpToolUtils.getCurrentRetryMessageId()).isNull();

    authenticateAsBearer(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                         McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID);
    bindRequest(TOOL_CONTEXT_ID, USERNAME);
    assertThat(McpToolUtils.getCurrentRetryMessageId()).isNull();
    bindRequest(TOOL_CONTEXT_ID, USERNAME).addHeader(McpToolUtils.TOOL_CONTEXT_RETRY_MESSAGE_ID_PARAM, "0");
    assertThat(McpToolUtils.getCurrentRetryMessageId()).isNull();
    bindRequest(TOOL_CONTEXT_ID, USERNAME).addHeader(McpToolUtils.TOOL_CONTEXT_RETRY_MESSAGE_ID_PARAM, "twelve");
    assertThat(McpToolUtils.getCurrentRetryMessageId()).isNull();
    bindRequest(TOOL_CONTEXT_ID, USERNAME).addHeader(McpToolUtils.TOOL_CONTEXT_RETRY_MESSAGE_ID_PARAM, "12");
    assertThat(McpToolUtils.getCurrentRetryMessageId()).isEqualTo(12L);

    authenticateAsBearer(USERNAME, "external-client");
    assertThat(McpToolUtils.getCurrentRetryMessageId()).isNull();
  }

}
