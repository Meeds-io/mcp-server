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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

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
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.api.event.EventManager;
import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.api.settings.data.Scope;
import org.exoplatform.commons.event.impl.EventManagerImpl;
import org.exoplatform.commons.persistence.impl.EntityManagerService;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.services.cache.CacheService;
import org.exoplatform.settings.cache.CacheSettingServiceImpl;
import org.exoplatform.settings.jpa.JPASettingServiceImpl;
import org.exoplatform.settings.jpa.dao.SettingContextDAO;
import org.exoplatform.settings.jpa.dao.SettingScopeDAO;
import org.exoplatform.settings.jpa.dao.SettingsDAO;
import org.exoplatform.web.security.codec.CodecInitializer;
import org.exoplatform.web.security.security.SecureRandomService;

import io.meeds.mcp.server.plugin.McpServerOauthOpaqueTokenIntrospector;
import io.meeds.mcp.server.service.McpInternalOAuthClientService;
import io.meeds.mcp.server.service.McpToolApprovalService;
import io.meeds.mcp.server.test.McpServiceIntegrationTestSupport;
import io.meeds.oauth2.server.service.OAuthClientService;
import io.meeds.oauth2.server.storage.OAuthClientStorage;
import io.meeds.oauth2.server.test.IntegrationTestBaseTestApplication;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityTransaction;

/**
 * The secret of the internal clients in the settings store of a running kernel.
 * <p>
 * Real: the platform's settings service (its cache over its JPA service), built
 * on the JPA DAOs and on the database schema with the unique key on a setting
 * (UK_STG_SETTING_01), on HSQLDB; the platform codec and random source; the
 * entity manager and its transactions; the store of the OAuth clients and their
 * password encoder.
 * <p>
 * Not real: a server is an instance of the secret service in one JVM, sharing
 * its settings cache with the others, where each node of a cluster has its own;
 * the database is not a production one; this module's kernel registers an
 * in-memory DAO for the settings, which is why the test builds the settings
 * service itself; the initializer that saves the clients when a server starts is
 * in the web application, so the test saves a client the way it does.
 */
// The declarations of McpServerOAuthIntegrationTest, repeated: on this line a
// second Spring context of the JVM gets no platform service
@AutoConfigureMockMvc
@Import({
  McpServerOAuthIntegrationTest.TestMcpToolConfiguration.class,
  IntegrationTestBaseTestApplication.class
})
@DisplayName("One internal client secret for the installation")
class McpInternalClientSecretIntegrationTest extends McpServiceIntegrationTestSupport {

  @MockitoBean
  private McpToolApprovalService                mcpToolApprovalService;

  @MockitoBean
  private McpServerOauthOpaqueTokenIntrospector opaqueTokenIntrospector;

  private static final Scope  SCOPE = Scope.APPLICATION.id("MCP_SERVER_INTERNAL_CLIENT");

  private static final String KEY   = "clientSecret";

  @Autowired
  private CacheService        cacheService;

  @Autowired
  private CodecInitializer    codecInitializer;

  @Autowired
  private SecureRandomService secureRandomService;

  @Autowired
  private OAuthClientService  oAuthClientService;

  @Autowired
  private OAuthClientStorage  clientStorage;

  @Autowired
  private PasswordEncoder     passwordEncoder;

  private SettingService      settingService;

  @Override
  @SuppressWarnings("unchecked")
  protected void setUp() {
    settingService =
                   new CacheSettingServiceImpl(new JPASettingServiceImpl(new SettingsDAO(),
                                                                         new SettingContextDAO(),
                                                                         new SettingScopeDAO(),
                                                                         (EventManagerImpl) ExoContainerContext.getService(EventManager.class),
                                                                         null),
                                               cacheService);
    settingService.remove(Context.GLOBAL, SCOPE, KEY);
  }

  @Override
  protected void tearDown() {
    settingService.remove(Context.GLOBAL, SCOPE, KEY);
  }

  @Test
  @DisplayName("The first node stores it encrypted and the others read it")
  void theFirstNodeStoresItEncryptedAndTheOthersReadIt() throws Exception {
    assertEquals(1,
                 count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS WHERE CONSTRAINT_NAME = 'UK_STG_SETTING_01'"));

    String secret = node(settingService).getClientSecret();

    String storedValue = storedValue();
    assertFalse(secret.equals(storedValue), "the secret is stored in clear");
    assertSameValue(secret, codecInitializer.getCodec().decode(storedValue));
    assertSameValue(secret, node(settingService).getClientSecret());
    assertSameValue(storedValue, storedValue());
    assertEquals(1, storedRows());
  }

  @Test
  @DisplayName("Two servers starting at once share one secret")
  void twoServersStartingAtOnceShareOneSecret() throws Exception {
    String clientId = "mcp-two-starts-" + UUID.randomUUID();
    CountDownLatch bothFoundNone = new CountDownLatch(2);
    SettingService firstStore = storeWaitingForBothToFindNone(bothFoundNone);
    SettingService secondStore = storeWaitingForBothToFindNone(bothFoundNone);
    ExecutorService servers = Executors.newFixedThreadPool(2);
    try {
      Future<String> first = servers.submit(() -> start(clientId, firstStore));
      Future<String> second = servers.submit(() -> start(clientId, secondStore));
      String secret = first.get(60, TimeUnit.SECONDS);

      assertSameValue(secret, second.get(60, TimeUnit.SECONDS));
      assertEquals(1, storedRows());
      assertTrue(passwordEncoder.matches(secret, oAuthClientService.getClient(clientId, true).getClientSecret()),
                 "the hash saved for the client isn't the one of the secret");
    } finally {
      servers.shutdownNow();
      clientStorage.delete(clientId);
    }
  }

  @Test
  @DisplayName("The node whose secret is not stored uses the stored one")
  void theNodeWhoseSecretIsNotStoredUsesTheStoredOne() {
    String winner = node(settingService).getClientSecret();
    // the other node read the store before the winner wrote it
    SettingService lateReader = mock(SettingService.class, delegatesTo(settingService));
    AtomicBoolean firstRead = new AtomicBoolean(true);
    doAnswer(invocation -> firstRead.getAndSet(false) ? null : settingService.getFromStore(Context.GLOBAL, SCOPE, KEY))
                                                                                                                      .when(lateReader)
                                                                                                                      .getFromStore(any(),
                                                                                                                                    any(),
                                                                                                                                    any());

    assertSameValue(winner, node(lateReader).getClientSecret());
  }

  @Test
  @DisplayName("A thread with no request lifecycle resolves it")
  void aThreadWithNoRequestLifecycleResolvesIt() {
    String secret = CompletableFuture.supplyAsync(() -> node(settingService).getClientSecret(),
                                                  runnable -> new Thread(runnable).start())
                                     .join();

    assertSameValue(secret, node(settingService).getClientSecret());
  }

  @Test
  @DisplayName("A call inside a transaction fails and the next one succeeds")
  void aCallInsideATransactionFailsAndTheNextOneSucceeds() {
    McpInternalOAuthClientService node = node(settingService);
    EntityTransaction transaction = entityManager().getTransaction();
    transaction.begin();
    try {
      assertThrows(IllegalStateException.class, node::getClientSecret);
    } finally {
      transaction.rollback();
    }
    assertEquals(0, storedRows());

    String secret = node.getClientSecret();

    assertSameValue(secret, node(settingService).getClientSecret());
  }

  @Test
  @DisplayName("A stored value that can't be used is kept")
  void aStoredValueThatCantBeUsedIsKept() {
    settingService.set(Context.GLOBAL, SCOPE, KEY, SettingValue.create("not-encrypted-by-the-codec"));
    McpInternalOAuthClientService node = node(settingService);

    assertThrows(IllegalStateException.class, node::getClientSecret);

    assertSameValue("not-encrypted-by-the-codec", storedValue());
  }

  /** What the start of a server does with the secret and a client. */
  private String start(String clientId, SettingService settings) {
    String secret = node(settings).getClientSecret();
    RegisteredClient client = RegisteredClient.withId(clientId)
                                              .clientId(clientId)
                                              .clientSecret(passwordEncoder.encode(secret))
                                              .clientName(clientId)
                                              .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                                              .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                                              .clientSettings(ClientSettings.builder().build())
                                              .tokenSettings(TokenSettings.builder().build())
                                              .build();
    try {
      oAuthClientService.saveClient(client);
    } catch (RuntimeException e) {
      // the other server inserted the client meanwhile
      oAuthClientService.saveClient(client);
    }
    return secret;
  }

  /**
   * A server's store whose first read returns only once both servers have read:
   * both find no value before either stores one.
   */
  private SettingService storeWaitingForBothToFindNone(CountDownLatch bothFoundNone) {
    SettingService store = mock(SettingService.class, delegatesTo(settingService));
    AtomicBoolean firstRead = new AtomicBoolean(true);
    doAnswer(invocation -> {
      SettingValue<?> value = settingService.getFromStore(Context.GLOBAL, SCOPE, KEY);
      if (firstRead.getAndSet(false)) {
        bothFoundNone.countDown();
        assertTrue(bothFoundNone.await(30, TimeUnit.SECONDS));
      }
      return value;
    }).when(store).getFromStore(any(), any(), any());
    return store;
  }

  /** Compares without printing the values, which are secrets. */
  private static void assertSameValue(Object expected, Object actual) {
    assertTrue(expected.equals(actual), "not the same value");
  }

  private String storedValue() {
    SettingValue<?> value = settingService.getFromStore(Context.GLOBAL, SCOPE, KEY);
    return value == null ? null : value.getValue().toString();
  }

  private long storedRows() {
    return count("SELECT COUNT(*) FROM STG_SETTINGS WHERE NAME = '" + KEY + "'");
  }

  private long count(String query) {
    return ((Number) entityManager().createNativeQuery(query).getSingleResult()).longValue();
  }

  private EntityManager entityManager() {
    return ExoContainerContext.getService(EntityManagerService.class).getEntityManager();
  }

  private McpInternalOAuthClientService node(SettingService settings) {
    McpInternalOAuthClientService node = new McpInternalOAuthClientService();
    ReflectionTestUtils.setField(node, "secretLength", 48);
    ReflectionTestUtils.setField(node, "secureRandomService", secureRandomService);
    ReflectionTestUtils.setField(node, "settingService", settings);
    ReflectionTestUtils.setField(node, "codecInitializer", codecInitializer);
    return node;
  }

}
