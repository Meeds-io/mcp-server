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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;

import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.api.settings.data.Scope;

/**
 * Builds the {@link PageTokenService} the tool tests wire in: a real one, over
 * a setting store kept in memory.
 */
public final class PageTokens {

  private PageTokens() {
  }

  /**
   * @return a service whose key a setting store held in memory keeps
   */
  public static PageTokenService create() {
    return create(new HashMap<>());
  }

  /**
   * @param store the values of the setting store, shared by the services
   *                built on it, as the nodes of a cluster share theirs
   * @return a service whose key {@code store} keeps
   */
  @SuppressWarnings({ "rawtypes", "unchecked" })
  public static PageTokenService create(Map<String, SettingValue> store) {
    SettingService settingService = mock(SettingService.class);
    when(settingService.get(any(Context.class), any(Scope.class), anyString())).thenAnswer(inv -> store.get(inv.<String>getArgument(2)));
    doAnswer(inv -> store.put(inv.getArgument(2), inv.getArgument(3))).when(settingService)
                                                                       .set(any(Context.class),
                                                                            any(Scope.class),
                                                                            anyString(),
                                                                            any(SettingValue.class));
    PageTokenService service = new PageTokenService();
    ReflectionTestUtils.setField(service, "settingService", settingService);
    return service;
  }

}
