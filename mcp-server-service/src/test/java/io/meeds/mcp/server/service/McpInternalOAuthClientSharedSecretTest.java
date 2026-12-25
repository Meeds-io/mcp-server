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
package io.meeds.mcp.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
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
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.invocation.InvocationOnMock;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.web.security.codec.AbstractCodec;
import org.exoplatform.web.security.codec.CodecInitializer;
import org.exoplatform.web.security.security.SecureRandomService;

import io.meeds.oauth2.server.security.OAuthPasswordEncoder;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Nodes of one installation: several instances of the service on one settings
 * store.
 */
class McpInternalOAuthClientSharedSecretTest {

  private final Map<String, Object>   store          = new ConcurrentHashMap<>();

  private final AbstractCodec         codec          = new ReversingCodec();

  private final SecureRandomService   randomService  = mock(SecureRandomService.class);

  private final SettingService        settingService = sharedStore();

  private final ListAppender<ILoggingEvent> logs     = new ListAppender<>();

  private Level                             previousLevel;

  @BeforeEach
  void setUp() {
    when(randomService.getSecureRandom()).thenReturn(new SecureRandom());
    logs.start();
    previousLevel = serviceLogger().getLevel();
    serviceLogger().setLevel(Level.INFO);
    serviceLogger().addAppender(logs);
  }

  @AfterEach
  void tearDown() {
    serviceLogger().detachAppender(logs);
    serviceLogger().setLevel(previousLevel);
  }

  @Test
  void everyNodeUsesTheSecretTheFirstOneStored() {
    String secret = node(48).getClientSecret();

    assertSameValue(secret, node(48).getClientSecret());
    // a node that starts again after the others reads it too
    assertSameValue(secret, node(48).getClientSecret());
    verify(settingService, times(1)).setIfAbsent(any(), any(), any(), any());
    verify(randomService, times(1)).getSecureRandom();
  }

  @Test
  void theNodeThatLosesTheStorageRaceUsesTheStoredSecret() {
    String winner = encodedSecret(48);
    // nothing is stored when the node reads, the other node stores before it does
    when(settingService.getFromStore(Context.GLOBAL,
                                     McpInternalOAuthClientService.SETTING_SCOPE,
                                     McpInternalOAuthClientService.SETTING_KEY)).thenAnswer(invocation -> null)
                                                                               .thenAnswer(invocation -> stored());
    store.put(McpInternalOAuthClientService.SETTING_KEY, codec.encode(winner));

    assertSameValue(winner, node(48).getClientSecret());
    verify(settingService).setIfAbsent(any(), any(), any(), any());
    assertSameValue(codec.encode(winner), store.get(McpInternalOAuthClientService.SETTING_KEY));
  }

  @Test
  void theSecretIsReadOncePerNode() {
    McpInternalOAuthClientService node = node(48);

    assertSameValue(node.getClientSecret(), node.getClientSecret());
    verify(settingService, times(1)).getFromStore(any(), any(), any());
  }

  @ParameterizedTest
  @ValueSource(ints = { 16, 40, 54 })
  void aNewSecretHasTheConfiguredSize(int configured) {
    assertEquals(configured, size(node(configured).getClientSecret()));
    assertTrue(warnings().isEmpty());
  }

  @ParameterizedTest
  @CsvSource({ "-1, 16", "0, 16", "8, 16", "15, 16", "55, 54", "86, 54" })
  void aConfiguredSizeOutOfTheBoundsIsBroughtToTheNearestOneWithAWarning(int configured, int drawn) {
    String secret = node(configured).getClientSecret();

    assertEquals(drawn, size(secret));
    assertSameValue(secret, node(configured).getClientSecret());
    assertEquals(1, warnings().size());
    assertTrue(warnings().get(0).getFormattedMessage().contains("meeds.oauth2.client.secret.length=" + configured));
  }

  @Test
  void theLargestSecretFitsTheOAuthEncoder() {
    PasswordEncoder encoder = new OAuthPasswordEncoder();

    String secret = node(54).getClientSecret();

    assertEquals(54, size(secret));
    assertTrue(encoder.matches(secret, encoder.encode(secret)), "the encoder refuses the secret");
  }

  @ParameterizedTest
  @CsvSource({ "16, 54", "32, 48", "54, 16" })
  void aStoredSecretWithinTheBoundsStaysValidWhateverSizeIsConfigured(int storedSize, int configured) {
    String stored = encodedSecret(storedSize);
    store.put(McpInternalOAuthClientService.SETTING_KEY, codec.encode(stored));

    assertSameValue(stored, node(configured).getClientSecret());
    verify(settingService, never()).setIfAbsent(any(), any(), any(), any());
  }

  @Test
  void theStoredValueIsTheSecretEncodedByThePlatformCodec() {
    String secret = node(48).getClientSecret();

    Object storedValue = store.get(McpInternalOAuthClientService.SETTING_KEY);
    assertSameValue(codec.encode(secret), storedValue);
    assertFalse(secret.equals(storedValue), "the secret is stored in clear");
  }

  static Stream<String> unusableValues() {
    ReversingCodec codec = new ReversingCodec();
    return Stream.of("not-encoded-by-this-codec",
                     codec.encode("not base64url !"),
                     codec.encode(""),
                     codec.encode(Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[15])),
                     codec.encode(Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[55])),
                     "");
  }

  @ParameterizedTest
  @MethodSource("unusableValues")
  void anUnusableStoredValueIsKeptAndTheCallFails(String storedValue) {
    store.put(McpInternalOAuthClientService.SETTING_KEY, storedValue);
    McpInternalOAuthClientService node = node(48);

    IllegalStateException failure = assertThrows(IllegalStateException.class, node::getClientSecret);

    assertSameValue(storedValue, store.get(McpInternalOAuthClientService.SETTING_KEY));
    verify(settingService, never()).setIfAbsent(any(), any(), any(), any());
    assertNull(failure.getCause(), "the causes may hold parts of the value");
    // the setting to delete is named, so that the administrator can
    assertTrue(failure.getMessage().contains("APPLICATION MCP_SERVER_INTERNAL_CLIENT"));
    assertTrue(failure.getMessage().contains("key clientSecret"));
    if (!storedValue.isEmpty()) {
      assertFalse(failure.getMessage().contains(storedValue));
    }
  }

  @Test
  void aFailedReadStoresNothingAndTheNextCallTriesAgain() {
    when(settingService.getFromStore(any(), any(), any())).thenThrow(new IllegalStateException("database down"))
                                                          .thenAnswer(invocation -> stored());
    McpInternalOAuthClientService node = node(48);

    assertThrows(IllegalStateException.class, node::getClientSecret);
    verify(settingService, never()).setIfAbsent(any(), any(), any(), any());
    assertEquals(48, size(node.getClientSecret()));
  }

  @Test
  void aFailedStorageKeepsNoSecretAndTheNextCallTriesAgain() {
    doThrow(new IllegalStateException("database down")).doAnswer(this::storeIfAbsent)
                                                       .when(settingService)
                                                       .setIfAbsent(any(), any(), any(), any());
    McpInternalOAuthClientService node = node(48);

    assertThrows(IllegalStateException.class, node::getClientSecret);
    assertTrue(store.isEmpty());
    String secret = node.getClientSecret();

    assertSameValue(codec.encode(secret), store.get(McpInternalOAuthClientService.SETTING_KEY));
  }

  @Test
  void aSecretThatCanNeitherBeStoredNorReadFailsTheCall() {
    doReturn(false).when(settingService).setIfAbsent(any(), any(), any(), any());
    McpInternalOAuthClientService node = node(48);

    assertThrows(IllegalStateException.class, node::getClientSecret);
  }

  @Test
  void theSecretIsNotLoggedNorItsStoredForm() {
    McpInternalOAuthClientService node = node(48);
    String secret = node.getClientSecret();
    String storedValue = store.get(McpInternalOAuthClientService.SETTING_KEY).toString();

    assertFalse(logs.list.isEmpty(), "the generation is logged");
    for (ILoggingEvent event : logs.list) {
      String logged = event.getFormattedMessage();
      assertFalse(logged.contains(secret), "the secret is in the log");
      assertFalse(logged.contains(storedValue), "the stored value is in the log");
    }
  }

  /** Compares without printing the values, which are secrets. */
  private static void assertSameValue(Object expected, Object actual) {
    assertTrue(expected.equals(actual), "not the same value");
  }

  private McpInternalOAuthClientService node(int secretLength) {
    CodecInitializer codecInitializer = mock(CodecInitializer.class);
    try {
      lenient().when(codecInitializer.getCodec()).thenReturn(codec);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
    McpInternalOAuthClientService service = new McpInternalOAuthClientService();
    ReflectionTestUtils.setField(service, "secretLength", secretLength);
    ReflectionTestUtils.setField(service, "secureRandomService", randomService);
    ReflectionTestUtils.setField(service, "settingService", settingService);
    ReflectionTestUtils.setField(service, "codecInitializer", codecInitializer);
    return service;
  }

  private SettingService sharedStore() {
    SettingService service = mock(SettingService.class);
    lenient().when(service.getFromStore(Context.GLOBAL,
                                        McpInternalOAuthClientService.SETTING_SCOPE,
                                        McpInternalOAuthClientService.SETTING_KEY))
             .thenAnswer(invocation -> stored());
    lenient().when(service.setIfAbsent(any(), any(), any(), any())).thenAnswer(this::storeIfAbsent);
    return service;
  }

  private boolean storeIfAbsent(InvocationOnMock invocation) {
    return store.putIfAbsent(invocation.getArgument(2), invocation.<SettingValue<?>> getArgument(3).getValue()) == null;
  }

  private List<ILoggingEvent> warnings() {
    return logs.list.stream().filter(event -> event.getLevel() == Level.WARN).toList();
  }

  private SettingValue<?> stored() {
    Object value = store.get(McpInternalOAuthClientService.SETTING_KEY);
    return value == null ? null : SettingValue.create(value.toString());
  }

  private static String encodedSecret(int size) {
    byte[] bytes = new byte[size];
    new SecureRandom().nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private static int size(String secret) {
    return Base64.getUrlDecoder().decode(secret).length;
  }

  private static Logger serviceLogger() {
    return (Logger) LoggerFactory.getLogger(McpInternalOAuthClientService.class);
  }

  /** A codec that refuses what it did not encode, naming it. */
  private static final class ReversingCodec extends AbstractCodec {

    private static final String PREFIX = "enc:";

    @Override
    public String encode(String plainInput) {
      return PREFIX + new StringBuilder(plainInput).reverse();
    }

    @Override
    public String decode(String encodedInput) {
      if (!encodedInput.startsWith(PREFIX)) {
        throw new IllegalStateException("Not encoded by this codec: " + encodedInput);
      }
      return new StringBuilder(encodedInput.substring(PREFIX.length())).reverse().toString();
    }

  }

}
