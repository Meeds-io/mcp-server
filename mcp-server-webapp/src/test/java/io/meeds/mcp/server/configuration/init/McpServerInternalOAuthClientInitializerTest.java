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
package io.meeds.mcp.server.configuration.init;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.boot.security.oauth2.server.authorization.autoconfigure.servlet.OAuth2AuthorizationServerProperties.Client;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.web.security.codec.AbstractCodec;
import org.exoplatform.web.security.codec.CodecInitializer;
import org.exoplatform.web.security.security.SecureRandomService;

import io.meeds.mcp.server.model.McpServerOAuthClientProperties;
import io.meeds.mcp.server.service.McpInternalOAuthClientService;
import io.meeds.oauth2.server.security.OAuthPasswordEncoder;
import io.meeds.oauth2.server.service.OAuthClientService;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

class McpServerInternalOAuthClientInitializerTest {

  private static final String                  INTERNAL_CLIENT_ID      = "mcp-internal";

  private static final String                  INTROSPECTION_CLIENT_ID = "mcp-introspection-client";

  private final Map<String, Object>            store                   = new ConcurrentHashMap<>();

  private final McpServerOAuthClientProperties properties              = new McpServerOAuthClientProperties();

  private final OAuthClientService             oAuthClientService      = mock(OAuthClientService.class);

  private final PasswordEncoder                passwordEncoder         = new OAuthPasswordEncoder();

  @BeforeEach
  void setUp() {
    configure(properties.getInternalClient(), INTERNAL_CLIENT_ID);
    configure(properties.getIntrospectionClient(), INTROSPECTION_CLIENT_ID);
  }

  @Test
  void theClientsOfEveryNodeHoldTheHashOfOneSharedSecret() throws Exception {
    McpInternalOAuthClientService firstNode = node();
    McpInternalOAuthClientService secondNode = node();

    initializer(firstNode).init();
    initializer(secondNode).init();

    assertTrue(firstNode.getClientSecret().equals(secondNode.getClientSecret()), "the nodes use different secrets");
    ArgumentCaptor<RegisteredClient> saved = ArgumentCaptor.forClass(RegisteredClient.class);
    verify(oAuthClientService, times(4)).saveClient(saved.capture());
    assertEquals(List.of(INTERNAL_CLIENT_ID, INTROSPECTION_CLIENT_ID, INTERNAL_CLIENT_ID, INTROSPECTION_CLIENT_ID),
                 saved.getAllValues().stream().map(RegisteredClient::getClientId).toList());
    saved.getAllValues()
         .forEach(client -> assertTrue(passwordEncoder.matches(secondNode.getClientSecret(), client.getClientSecret()),
                                       "the hash saved for " + client.getClientId() + " isn't the one of the shared secret"));
  }

  @Test
  void aClientThatCantBeSavedIsTriedOnceMore() throws Exception {
    // another node inserted the client between the lookup and the insert
    doThrow(new IllegalStateException("duplicate client")).doNothing().when(oAuthClientService).saveClient(any());

    initializer(node()).init();

    ArgumentCaptor<RegisteredClient> saved = ArgumentCaptor.forClass(RegisteredClient.class);
    verify(oAuthClientService, times(3)).saveClient(saved.capture());
    assertEquals(List.of(INTERNAL_CLIENT_ID, INTERNAL_CLIENT_ID, INTROSPECTION_CLIENT_ID),
                 saved.getAllValues().stream().map(RegisteredClient::getClientId).toList());
  }

  @Test
  void aClientThatStillCantBeSavedFailsTheStart() throws Exception {
    IllegalStateException failure = new IllegalStateException("the database is down");
    doThrow(new IllegalStateException("first failure")).doThrow(failure).doNothing().when(oAuthClientService).saveClient(any());
    McpServerInternalOAuthClientInitializer initializer = initializer(node());

    assertSame(failure, assertThrows(IllegalStateException.class, initializer::init));

    verify(oAuthClientService, times(2)).saveClient(any());
  }

  @Test
  void anUnusableStoredSecretSavesNoClientAndSaysWhichSettingToDelete() throws Exception {
    // one byte more than the largest secret
    String stored = "enc:" + Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[55]);
    store.put("clientSecret", stored);
    McpServerInternalOAuthClientInitializer initializer = initializer(node());
    Logger logger = (Logger) LoggerFactory.getLogger(McpServerInternalOAuthClientInitializer.class);
    ListAppender<ILoggingEvent> logs = new ListAppender<>();
    logs.start();
    logger.addAppender(logs);
    try {
      assertDoesNotThrow(initializer::init);
    } finally {
      logger.detachAppender(logs);
    }

    verify(oAuthClientService, never()).saveClient(any());
    assertEquals(1, logs.list.size());
    ILoggingEvent error = logs.list.get(0);
    String cause = error.getThrowableProxy().getMessage();
    assertTrue(cause.contains("MCP_SERVER_INTERNAL_CLIENT") && cause.contains("key clientSecret"), cause);
    assertFalse(cause.contains(stored.substring(4)) || error.getFormattedMessage().contains(stored.substring(4)),
                "the stored value is in the log");
    assertEquals(stored, store.get("clientSecret"));
  }

  @Test
  void anUnavailableSecretSavesNoClientAndLetsTheStartGoOn() {
    McpInternalOAuthClientService unavailable = mock(McpInternalOAuthClientService.class);
    when(unavailable.getClientSecret()).thenThrow(new IllegalStateException("the settings can't be read"));

    assertDoesNotThrow(initializer(unavailable)::init);

    verify(oAuthClientService, never()).saveClient(any());
  }

  private McpServerInternalOAuthClientInitializer initializer(McpInternalOAuthClientService clientService) {
    McpServerInternalOAuthClientInitializer initializer = new McpServerInternalOAuthClientInitializer();
    ReflectionTestUtils.setField(initializer, "oAuthClientProperties", properties);
    ReflectionTestUtils.setField(initializer, "oAuthClientService", oAuthClientService);
    ReflectionTestUtils.setField(initializer, "aiOAuthService", clientService);
    ReflectionTestUtils.setField(initializer, "passwordEncoder", passwordEncoder);
    return initializer;
  }

  /** A node of the installation: its own service on the shared settings. */
  private McpInternalOAuthClientService node() throws Exception {
    SettingService settingService = mock(SettingService.class);
    when(settingService.getFromStore(any(), any(), anyString()))
                                                                .thenAnswer(invocation -> {
                                                                  Object value = store.get(invocation.getArgument(2));
                                                                  return value == null ? null
                                                                                       : SettingValue.create(value.toString());
                                                                });
    when(settingService.setIfAbsent(any(), any(), anyString(), any()))
                                                                      .thenAnswer(invocation -> store.putIfAbsent(invocation.getArgument(2),
                                                                                                                  invocation.<SettingValue<?>> getArgument(3)
                                                                                                                            .getValue()) == null);
    AbstractCodec codec = mock(AbstractCodec.class);
    when(codec.encode(anyString())).thenAnswer(invocation -> "enc:" + invocation.getArgument(0));
    when(codec.decode(anyString())).thenAnswer(invocation -> invocation.<String> getArgument(0).substring(4));
    CodecInitializer codecInitializer = mock(CodecInitializer.class);
    when(codecInitializer.getCodec()).thenReturn(codec);
    SecureRandomService secureRandomService = mock(SecureRandomService.class);
    when(secureRandomService.getSecureRandom()).thenReturn(new SecureRandom());

    McpInternalOAuthClientService service = new McpInternalOAuthClientService();
    ReflectionTestUtils.setField(service, "secretLength", 48);
    ReflectionTestUtils.setField(service, "secureRandomService", secureRandomService);
    ReflectionTestUtils.setField(service, "settingService", settingService);
    ReflectionTestUtils.setField(service, "codecInitializer", codecInitializer);
    return service;
  }

  private static void configure(Client client, String clientId) {
    client.getRegistration().setClientId(clientId);
    client.getRegistration().getClientAuthenticationMethods().add("client_secret_basic");
    client.getRegistration().getAuthorizationGrantTypes().add("client_credentials");
  }

}
