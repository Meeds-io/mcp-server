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
package io.meeds.mcp.server.tool.service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.api.settings.data.Scope;

/**
 * Turns the position a page of a user list ends at into the opaque value the
 * tool answers as {@code next_offset}, and back. The value can be neither read
 * nor forged: the position, written on a fixed width so that the value's
 * length does not tell its size, is encrypted with AES-GCM under a key kept in
 * the setting store, so every node of a cluster shares it, and the caller and
 * the list are its associated data, so a value opens only for the caller and
 * the list it was given for. A caller reaches every user of the list that way,
 * page after page, without learning where in the list a page starts, nor so
 * how many users they may not see sit before, between or after the ones a
 * page holds (EXO-95671).
 */
@Component
public class PageTokenService {

  /** The answer to an offset that is not a value this list gave this caller. */
  public static final String   OFFSET_NOT_GIVEN = "The offset isn't a next_offset this list gave you: pass the next_offset of the previous page as it is, or leave offset out to read the first page.";

  private static final Context CONTEXT          = Context.GLOBAL.id("MCP_SERVER");

  private static final Scope   SCOPE            = Scope.APPLICATION.id("MCP_SERVER_PAGE_TOKEN");

  private static final String  KEY_NAME         = "key";

  private static final String  CIPHER           = "AES/GCM/NoPadding";

  private static final int     KEY_LENGTH       = 32;

  private static final int     IV_LENGTH        = 12;

  private static final int     TAG_BITS         = 128;

  private static final int     POSITION_LENGTH  = Integer.BYTES;

  private final SecureRandom   random           = new SecureRandom();

  @Autowired
  private SettingService       settingService;

  /**
   * Returns the value a caller sends back to read the page that starts at a
   * position of a list.
   *
   * @param position the position the next page starts at, null when the list
   *                   has ended
   * @param caller   the username of the caller
   * @param list     what names the list: the tool and its arguments
   * @return the opaque value, null when the position is null
   */
  public String tokenOf(Integer position, String caller, String list) {
    if (position == null) {
      return null;
    }
    try {
      byte[] iv = new byte[IV_LENGTH];
      random.nextBytes(iv);
      Cipher cipher = cipher(Cipher.ENCRYPT_MODE, getKey(), iv, caller, list);
      byte[] sealed = cipher.doFinal(ByteBuffer.allocate(POSITION_LENGTH).putInt(position).array());
      return Base64.getUrlEncoder()
                   .withoutPadding()
                   .encodeToString(ByteBuffer.allocate(IV_LENGTH + sealed.length).put(iv).put(sealed).array());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("The page position couldn't be sealed", e);
    }
  }

  /**
   * Returns the position of the list a value this service gave starts at.
   * No value, an empty one or "0" is the first page. A value that this
   * service did not give, gave another caller or gave for another list is
   * refused. The key is the one the setting store holds when the value comes
   * back, whichever node gave it.
   *
   * @param token  the value the caller sent back
   * @param caller the username of the caller
   * @param list   what names the list: the tool and its arguments
   * @return the position, 0 for the first page
   * @throws IllegalArgumentException with {@link #OFFSET_NOT_GIVEN} when the
   *           value is not one this service gave this caller for this list
   */
  public int positionOf(String token, String caller, String list) {
    if (StringUtils.isBlank(token) || "0".equals(token.trim())) {
      return 0;
    }
    byte[] bytes;
    try {
      bytes = Base64.getUrlDecoder().decode(token.trim());
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(OFFSET_NOT_GIVEN);
    }
    if (bytes.length <= IV_LENGTH) {
      throw new IllegalArgumentException(OFFSET_NOT_GIVEN);
    }
    Integer position = open(bytes, getKey(), caller, list);
    if (position == null || position < 0) {
      throw new IllegalArgumentException(OFFSET_NOT_GIVEN);
    }
    return position;
  }

  private Integer open(byte[] bytes, byte[] secret, String caller, String list) {
    try {
      byte[] iv = new byte[IV_LENGTH];
      System.arraycopy(bytes, 0, iv, 0, IV_LENGTH);
      Cipher cipher = cipher(Cipher.DECRYPT_MODE, secret, iv, caller, list);
      byte[] opened = cipher.doFinal(bytes, IV_LENGTH, bytes.length - IV_LENGTH);
      return opened.length == POSITION_LENGTH ? ByteBuffer.wrap(opened).getInt() : null;
    } catch (GeneralSecurityException e) {
      return null;
    }
  }

  private Cipher cipher(int mode, byte[] secret, byte[] iv, String caller, String list) throws GeneralSecurityException {
    Cipher cipher = Cipher.getInstance(CIPHER);
    cipher.init(mode, new SecretKeySpec(secret, "AES"), new GCMParameterSpec(TAG_BITS, iv));
    cipher.updateAAD((StringUtils.defaultString(caller) + '\n' + StringUtils.defaultString(list)).getBytes(StandardCharsets.UTF_8));
    return cipher;
  }

  /**
   * Returns the key the setting store holds, read on each call rather than
   * kept, and creates it there when it holds none. Two nodes that create it at
   * once each read back their own from their setting cache until the cluster
   * invalidates it, then both read the one the database kept: until then, a
   * value one gives the other refuses, and the caller reads the list again
   * from its first page. A reading of the store that fails reads as no key,
   * so the key is then created anew and every value given before is refused
   * the same way: paging starts over, and nothing opens a value or forges
   * one.
   */
  private byte[] getKey() {
    byte[] stored = readKey();
    if (stored != null) {
      return stored;
    }
    synchronized (this) {
      stored = readKey();
      if (stored == null) {
        byte[] created = new byte[KEY_LENGTH];
        random.nextBytes(created);
        settingService.set(CONTEXT, SCOPE, KEY_NAME, SettingValue.create(Base64.getEncoder().encodeToString(created)));
        stored = readKey();
        if (stored == null) {
          stored = created;
        }
      }
      return stored;
    }
  }

  private byte[] readKey() {
    SettingValue<?> value = settingService.get(CONTEXT, SCOPE, KEY_NAME);
    if (value == null || value.getValue() == null) {
      return null;
    }
    byte[] stored = Base64.getDecoder().decode(value.getValue().toString());
    return stored.length == KEY_LENGTH ? stored : null;
  }

}
