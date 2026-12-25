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

import java.util.Base64;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.api.settings.data.Scope;
import org.exoplatform.web.security.codec.AbstractCodec;
import org.exoplatform.web.security.codec.CodecInitializer;
import org.exoplatform.web.security.security.SecureRandomService;

import lombok.Synchronized;
import lombok.extern.slf4j.Slf4j;

/**
 * The secret of the two OAuth clients that the MCP server saves in the
 * authorization server, the built-in assistant's one (mcp-internal) and the
 * token introspector's one (mcp-introspection-client), and the identifier of the
 * assistant's one. The secret is one for the whole installation: the node that
 * first needs it draws it and stores it in the global settings, encrypted by the
 * platform codec, and every node reads it there. The database stores it once: a
 * node whose draw is not the stored one uses the stored one. It is read through
 * the settings store, never through its cache, which answers a failed read as an
 * absent value. A secret has 16 to 54 bytes, drawn or read. A stored value that
 * can't be read or decoded, or that is no such secret, is never replaced: the
 * call fails. Once resolved, the secret is kept in memory, and a failure is
 * tried again by the next call.
 */
@Service
@Slf4j
public class McpInternalOAuthClientService {

  static final Scope          SETTING_SCOPE    = Scope.APPLICATION.id("MCP_SERVER_INTERNAL_CLIENT");

  static final String         SETTING_KEY      = "clientSecret";

  /** The least bytes of a secret, drawn or read. */
  private static final int    MIN_SECRET_BYTES = 16;

  /**
   * The most bytes of a secret, drawn or read: written in base64url they make 72
   * characters, the most that the BCrypt encoder of the OAuth clients accepts.
   */
  private static final int    MAX_SECRET_BYTES = 54;

  @Value("${meeds.oauth2.client.registration-id:mcp-internal}")
  private String              registrationId;

  /** The size, in bytes, of a secret drawn now, brought within the bounds. */
  @Value("${meeds.oauth2.client.secret.length:48}")
  private int                 secretLength;

  @Autowired
  private SecureRandomService secureRandomService;

  @Autowired
  private SettingService      settingService;

  @Autowired
  private CodecInitializer    codecInitializer;

  private String              clientSecret;

  public String getClientRegistrationId() {
    return registrationId;
  }

  /**
   * @return the secret of the installation
   * @throws IllegalStateException when the stored value can't be used, or the
   *           secret can neither be stored nor read
   */
  @Synchronized
  public String getClientSecret() {
    if (clientSecret == null) {
      clientSecret = readOrCreateClientSecret();
    }
    return clientSecret;
  }

  private String readOrCreateClientSecret() {
    AbstractCodec codec = getCodec();
    String storedValue = readStoredValue();
    if (storedValue == null) {
      String secret = drawSecret();
      if (settingService.setIfAbsent(Context.GLOBAL,
                                     SETTING_SCOPE,
                                     SETTING_KEY,
                                     SettingValue.create(codec.encode(secret)))) {
        log.info("The secret of the MCP server's internal client is generated and stored");
        return secret;
      }
      // Another node stored its own first: every node uses that one
      storedValue = readStoredValue();
      if (storedValue == null) {
        throw new IllegalStateException("The secret of the MCP server's internal client can neither be stored nor read in the settings");
      }
    }
    return decode(codec, storedValue);
  }

  private String drawSecret() {
    int size = Math.clamp(secretLength, MIN_SECRET_BYTES, MAX_SECRET_BYTES);
    if (size != secretLength) {
      log.warn("meeds.oauth2.client.secret.length={} is out of the range {} to {}: the new secret has {} bytes",
               secretLength,
               MIN_SECRET_BYTES,
               MAX_SECRET_BYTES,
               size);
    }
    byte[] bytes = new byte[size];
    secureRandomService.getSecureRandom().nextBytes(bytes);
    return Base64.getUrlEncoder()
                 .withoutPadding()
                 .encodeToString(bytes);
  }

  private String readStoredValue() {
    SettingValue<?> settingValue = settingService.getFromStore(Context.GLOBAL, SETTING_SCOPE, SETTING_KEY);
    return settingValue == null || settingValue.getValue() == null ? null : settingValue.getValue().toString();
  }

  private String decode(AbstractCodec codec, String storedValue) {
    String secret;
    int size;
    try {
      secret = codec.decode(storedValue);
      size = Base64.getUrlDecoder().decode(secret).length;
    } catch (RuntimeException e) { // NOSONAR its message may hold parts of the value
      throw unusableStoredValue();
    }
    if (size < MIN_SECRET_BYTES || size > MAX_SECRET_BYTES) {
      throw unusableStoredValue();
    }
    return secret;
  }

  private IllegalStateException unusableStoredValue() {
    return new IllegalStateException(String.format("The secret of the MCP server's internal client can't be used: the global setting (scope %s %s, key %s) doesn't hold an encoded secret of %d to %d bytes. It is left as is. Delete this setting and restart every node to generate a new secret",
                                                   SETTING_SCOPE.getName(),
                                                   SETTING_SCOPE.getId(),
                                                   SETTING_KEY,
                                                   MIN_SECRET_BYTES,
                                                   MAX_SECRET_BYTES));
  }

  private AbstractCodec getCodec() {
    try {
      return codecInitializer.getCodec();
    } catch (Exception e) {
      throw new IllegalStateException("The platform codec isn't available", e);
    }
  }

}
