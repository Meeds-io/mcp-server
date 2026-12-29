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
package io.meeds.mcp.server.security;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import io.meeds.mcp.server.plugin.McpServerOauthOpaqueTokenIntrospector;
import io.meeds.mcp.server.service.McpToolApprovalService;
import io.meeds.mcp.server.test.McpServiceIntegrationTestSupport;
import io.meeds.oauth2.server.dao.OAuthClientAppDao;
import io.meeds.oauth2.server.service.OAuthClientService;
import io.meeds.oauth2.server.storage.OAuthClientStorage;
import io.meeds.oauth2.server.test.IntegrationTestBaseTestApplication;

/**
 * What the start of the MCP server relies on when two nodes save the same new
 * client: against the real client store, a save refused because the other node
 * inserted the client succeeds when tried again.
 */
// The declarations of McpServerOAuthIntegrationTest, repeated: on this line a
// second Spring context of the JVM gets no platform service
@AutoConfigureMockMvc
@Import({
  McpServerOAuthIntegrationTest.TestMcpToolConfiguration.class,
  IntegrationTestBaseTestApplication.class
})
@DisplayName("Saving a client that another node inserted meanwhile")
class McpClientSaveRaceIntegrationTest extends McpServiceIntegrationTestSupport {

  @MockitoBean
  private McpToolApprovalService                mcpToolApprovalService;

  @MockitoBean
  private McpServerOauthOpaqueTokenIntrospector opaqueTokenIntrospector;

  @Autowired
  private OAuthClientService oAuthClientService;

  @Autowired
  private OAuthClientStorage clientStorage;

  @Autowired
  private PasswordEncoder    passwordEncoder;

  @Test
  @DisplayName("The second try updates the client the other node inserted")
  void theSecondTryUpdatesTheInsertedClient() throws Exception {
    String clientId = "mcp-save-race-" + UUID.randomUUID();
    OAuthClientStorage storage = AopTestUtils.getUltimateTargetObject(clientStorage);
    OAuthClientAppDao dao = (OAuthClientAppDao) ReflectionTestUtils.getField(storage, "dao");
    // the other node's insert
    oAuthClientService.saveClient(client(clientId, "other node"));
    // the two lookups of this node's save happened before that insert
    AtomicInteger lookups = new AtomicInteger();
    OAuthClientAppDao lateDao = mock(OAuthClientAppDao.class, delegatesTo(dao));
    doAnswer(invocation -> lookups.getAndIncrement() < 2 ? Optional.empty() : dao.findByClientId(clientId))
                                                                                                         .when(lateDao)
                                                                                                         .findByClientId(clientId);
    ReflectionTestUtils.setField(storage, "dao", lateDao);
    try {
      RegisteredClient client = client(clientId, "this node");

      RuntimeException refusal = assertThrows(RuntimeException.class, () -> oAuthClientService.saveClient(client));
      assertNotNull(ExceptionUtils.throwableOfType(refusal, ConstraintViolationException.class));
      oAuthClientService.saveClient(client);

      assertTrue(passwordEncoder.matches("this node",
                                         oAuthClientService.getClient(clientId, true).getClientSecret()));
    } finally {
      ReflectionTestUtils.setField(storage, "dao", dao);
      clientStorage.delete(clientId);
    }
  }

  private RegisteredClient client(String clientId, String secret) {
    return RegisteredClient.withId(clientId)
                           .clientId(clientId)
                           .clientSecret(passwordEncoder.encode(secret))
                           .clientName(clientId)
                           .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                           .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                           .clientSettings(ClientSettings.builder().build())
                           .tokenSettings(TokenSettings.builder().build())
                           .build();
  }

}
