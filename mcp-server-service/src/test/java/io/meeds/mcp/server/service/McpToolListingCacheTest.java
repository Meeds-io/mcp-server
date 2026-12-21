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
package io.meeds.mcp.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2TokenIntrospectionClaimNames;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.api.settings.ExoFeatureService;
import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;

import org.exoplatform.services.listener.ListenerService;

import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.util.McpToolUtils;
import io.modelcontextprotocol.spec.McpSchema.Tool;

@ExtendWith(MockitoExtension.class)
class McpToolListingCacheTest {

  private static final String      ALPHA_TOOL = "alpha_tool";

  private static final String      BETA_TOOL  = "beta_tool";

  @Mock
  private SettingService           settingService;

  @Mock
  private ListenerService          listenerService;

  @Mock
  private ExoFeatureService        featureService;

  @Mock
  private McpServerAudienceService audienceService;

  @Spy
  @InjectMocks
  private McpServerToolService     toolService;

  private McpToolListingCache      cache;

  private AtomicInteger            builds     = new AtomicInteger();

  private Authentication           caller;

  @BeforeEach
  void init() {
    lenient().when(featureService.isActiveFeature(any())).thenReturn(true);
    ReflectionTestUtils.setField(toolService,
                                 "toolDefinitions",
                                 Map.of(ALPHA_TOOL, definition(ALPHA_TOOL), BETA_TOOL, definition(BETA_TOOL)));
    cache = new McpToolListingCache(toolService, () -> {
      builds.incrementAndGet();
      return List.of(tool(ALPHA_TOOL),
                     tool(BETA_TOOL));
    });
    caller = new TestingAuthenticationToken("caller",
                                                                                        "n/a",
                                                                                        List.of(new SimpleGrantedAuthority(McpServerToolService.READ_SCOPE_AUTHORITY)));
  }

  @Test
  @DisplayName("A tool switched off by another node is not listed")
  void aSwitchOffStoredByAnotherNodeIsNotListed() {
    assertEquals(List.of(ALPHA_TOOL, BETA_TOOL), listedNames());

    storedFlags(Map.of(ALPHA_TOOL, SettingValue.create("true")));

    assertEquals(List.of(BETA_TOOL), listedNames());
  }

  @Test
  @DisplayName("A tool switched on by another node is listed although the entry was built while it was off")
  void aSwitchOnStoredByAnotherNodeIsListedAfterAnEntryBuiltWhileItWasOff() {
    storedFlags(Map.of(ALPHA_TOOL, SettingValue.create("true")));
    assertEquals(List.of(BETA_TOOL), listedNames());

    storedFlags(Map.of(ALPHA_TOOL, SettingValue.create("false")));

    assertEquals(List.of(ALPHA_TOOL, BETA_TOOL), listedNames());
    assertEquals(1, builds.get(), "the entry is built once, the flag is asked at every read");
  }

  @Test
  @DisplayName("A failed read of the flags lists nothing, and the next listing after recovery lists the tools")
  void aFailedReadIsNotCachedAndTheNextListingAfterRecoveryListsTheTools() {
    when(settingService.getSettingsByContextAndScope(any(), any(), any(), any())).thenThrow(new RuntimeException("store down"))
                                                                                  .thenReturn(Map.of());

    assertEquals(List.of(), listedNames());
    assertEquals(List.of(ALPHA_TOOL, BETA_TOOL), listedNames());
  }

  /**
   * A tool a user set to « Never » is not listed for that user, while another
   * user with the same scopes still gets it from the same cached entry: the
   * user's choice is applied at every read, after the cache, whose key holds
   * no user (EXO-97382). Mutant: the per-user step left out, or applied inside
   * the cached entry, which lists the tool to john or drops it for mary.
   */
  @Test
  @DisplayName("A tool a user set to Never is not listed for that user, and still is for another user with the same scopes")
  void aToolTheUserSetToNeverIsNotListedForThatUserOnly() {
    lenient().when(settingService.getSettingsByContextAndScope(eq("GLOBAL"), any(), any(), any())).thenReturn(Map.of());
    neverFor("john", Map.of(ALPHA_TOOL, SettingValue.create("true")));
    neverFor("mary", Map.of());

    assertEquals(List.of(BETA_TOOL), listedNames("john"));
    assertEquals(List.of(ALPHA_TOOL, BETA_TOOL), listedNames("mary"));
    assertEquals(List.of(ALPHA_TOOL, BETA_TOOL), listedNames(null));
    assertEquals(1, builds.get(), "one entry for every caller with the same scopes");
  }

  /**
   * The internal client's listing keeps a user's « Never » tools, whatever
   * user its request carries: ai keeps one tool list per node for every user
   * and drops each user's Never tools per turn (EXO-97382). Mutant: the
   * per-user step applied to the internal client too.
   */
  @Test
  @DisplayName("The internal client's listing keeps a user's Never tools")
  void theInternalClientsListingKeepsTheUsersNeverTools() {
    lenient().when(settingService.getSettingsByContextAndScope(eq("GLOBAL"), any(), any(), any())).thenReturn(Map.of());
    lenient().when(settingService.getSettingsByContextAndScope(eq("USER"), eq("john"), any(), any()))
             .thenReturn(Map.of(ALPHA_TOOL, SettingValue.create("true")));
    List<GrantedAuthority> authorities = List.of(new SimpleGrantedAuthority(McpServerToolService.READ_SCOPE_AUTHORITY));
    DefaultOAuth2AuthenticatedPrincipal principal =
                                                  new DefaultOAuth2AuthenticatedPrincipal(McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID,
                                                                                          Map.of(OAuth2TokenIntrospectionClaimNames.CLIENT_ID,
                                                                                                 McpToolUtils.MCP_OAUTH2_CLIENT_CREDENTIALS_REGISTRATION_ID),
                                                                                          authorities);
    OAuth2AccessToken token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER,
                                                    "internal",
                                                    Instant.now(),
                                                    Instant.now().plusSeconds(60));
    Authentication internal = new BearerTokenAuthentication(principal, token, authorities);

    assertEquals(List.of(ALPHA_TOOL, BETA_TOOL), cache.list(internal, "john").block().tools().stream().map(Tool::name).toList());
    assertEquals(List.of(BETA_TOOL), listedNames("john"));
  }

  /**
   * A user's « Never » entries that can't be read list nothing to that user,
   * as unreadable switched-off flags list nothing to anyone.
   */
  @Test
  @DisplayName("A user's Never entries that can't be read list nothing to that user")
  void aFailedReadOfTheUsersNeverEntriesListsNothing() {
    lenient().when(settingService.getSettingsByContextAndScope(eq("GLOBAL"), any(), any(), any())).thenReturn(Map.of());
    when(settingService.getSettingsByContextAndScope(eq("USER"), eq("john"), any(), any())).thenThrow(new RuntimeException("store down"));

    assertEquals(List.of(), listedNames("john"));
  }

  private List<String> listedNames() {
    return cache.list(caller).block().tools().stream().map(Tool::name).toList();
  }

  private List<String> listedNames(String username) {
    return cache.list(caller, username).block().tools().stream().map(Tool::name).toList();
  }

  @SuppressWarnings({ "rawtypes", "unchecked" })
  private void neverFor(String username, Map<String, SettingValue<?>> entries) {
    when(settingService.getSettingsByContextAndScope(eq("USER"),
                                                     eq(username),
                                                     eq("APPLICATION"),
                                                     eq("AI_AGENT_TOOL_NEVER"))).thenReturn((Map) entries);
  }

  @SuppressWarnings({ "rawtypes", "unchecked" })
  private void storedFlags(Map<String, SettingValue<?>> flags) {
    when(settingService.getSettingsByContextAndScope(eq("GLOBAL"),
                                                     eq("AI_AGENT"),
                                                     eq("APPLICATION"),
                                                     startsWith("AI_AGENT_TOOL_DISABLED"))).thenReturn((Map) flags);
  }

  private static Tool tool(String name) {
    return new Tool(name, null, null, Map.of("type", "object"), null, null, null, null);
  }

  private static SimpleToolDefinition definition(String name) {
    SimpleToolDefinition definition = new SimpleToolDefinition();
    definition.setName(name);
    return definition;
  }

}
