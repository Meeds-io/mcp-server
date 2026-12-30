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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.api.settings.ExoFeatureService;
import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;
import org.exoplatform.commons.api.settings.data.Context;
import org.exoplatform.commons.api.settings.data.Scope;
import org.exoplatform.container.PortalContainer;
import org.exoplatform.services.listener.ListenerService;

import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.util.McpToolUtils;

import lombok.SneakyThrows;

/**
 * Tool services that share one setting store, as the servers of a cluster do,
 * each reading it through a cache of its own that every write drops. All of them
 * ship the same two tools, {@value #ALPHA_TOOL} and {@value #BETA_TOOL}.
 */
class ToolServiceCluster {

  static final String                                        ALPHA_TOOL = "alpha_tool";

  static final String                                        BETA_TOOL  = "beta_tool";

  static final String                                        SCHEMA     = "{\"type\":\"object\"}";

  private final Map<String, String>                          rows       = new HashMap<>();

  private final List<Map<String, Optional<SettingValue<?>>>> caches     = new ArrayList<>();

  private final List<String>                                 writes     = new ArrayList<>();

  private final List<URL>                                    shippedDefinitions = new ArrayList<>();

  private Runnable                                           beforeConditionalWrite;

  private boolean                                            refusingReplace;

  private boolean                                            failingConditionalWrite;

  private int                                                replaceCalls;

  @SneakyThrows
  ToolServiceCluster(Path folder) {
    Path file = folder.resolve("ai-tool-definitions.json");
    Files.writeString(file, """
        { "tools": [ { "name": "alpha_tool", "title": "Alpha", "description": "Shipped alpha", "input_schema": { "type": "object" } },
                     { "name": "beta_tool", "title": "Beta", "description": "Shipped beta", "input_schema": { "type": "object" } } ] }
        """, StandardCharsets.UTF_8);
    this.shippedDefinitions.add(file.toUri().toURL());
  }

  /**
   * Makes a second add-on declare the same two tools, for the servers started
   * from then on.
   */
  void shipEveryToolTwice() {
    shippedDefinitions.add(shippedDefinitions.get(0));
  }

  /**
   * @return one more server of the cluster
   */
  @SneakyThrows
  McpServerToolService newServer() {
    PortalContainer container = mock(PortalContainer.class, withSettings().strictness(Strictness.LENIENT));
    ClassLoader classLoader = mock(ClassLoader.class, withSettings().strictness(Strictness.LENIENT));
    doAnswer(invocation -> classLoader).when(container).getPortalClassLoader();
    doAnswer(invocation -> Collections.enumeration(shippedDefinitions))
        .when(classLoader)
        .getResources("ai-tool-definitions.json");
    ExoFeatureService featureService = mock(ExoFeatureService.class, withSettings().strictness(Strictness.LENIENT));
    doAnswer(invocation -> true).when(featureService).isActiveFeature(anyString());

    McpServerToolService server = new McpServerToolService();
    ReflectionTestUtils.setField(server, "container", container);
    ReflectionTestUtils.setField(server, "settingService", newSettingService());
    ReflectionTestUtils.setField(server, "featureService", featureService);
    ReflectionTestUtils.setField(server, "listenerService", mock(ListenerService.class));
    ReflectionTestUtils.setField(server, "audienceService", mock(McpServerAudienceService.class));
    return server;
  }

  /**
   * @return the setting service of one server: the shared store, read by
   *         {@code get} through a cache of this server
   */
  SettingService newSettingService() {
    Map<String, Optional<SettingValue<?>>> cache = new HashMap<>();
    caches.add(cache);
    SettingService service = mock(SettingService.class, withSettings().strictness(Strictness.LENIENT));
    doAnswer(invocation -> cache.computeIfAbsent(key(invocation.getArgument(0),
                                                     invocation.getArgument(1),
                                                     invocation.getArgument(2)),
                                                 this::loadFromStore)
                                .orElse(null)).when(service).get(any(), any(), anyString());
    doAnswer(invocation -> {
      String prefix = String.join("/",
                                  invocation.getArgument(0),
                                  invocation.getArgument(1),
                                  invocation.getArgument(2),
                                  invocation.getArgument(3))
          + "/";
      return rows.entrySet()
                 .stream()
                 .filter(row -> row.getKey().startsWith(prefix))
                 .collect(Collectors.toMap(row -> row.getKey().substring(prefix.length()),
                                           row -> SettingValue.create(new String(row.getValue()))));
    }).when(service).getSettingsByContextAndScope(anyString(), anyString(), anyString(), anyString());
    doAnswer(invocation -> {
      store(key(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2)),
            value(invocation.getArgument(3)));
      return null;
    }).when(service).set(any(), any(), anyString(), any());
    doAnswer(invocation -> {
      runBeforeConditionalWrite();
      failIfAsked();
      String key = key(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2));
      if (rows.containsKey(key)) {
        return false;
      }
      store(key, value(invocation.getArgument(3)));
      return true;
    }).when(service).setIfAbsent(any(), any(), anyString(), any());
    doAnswer(invocation -> {
      replaceCalls++;
      runBeforeConditionalWrite();
      failIfAsked();
      String key = key(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2));
      if (refusingReplace || !value(invocation.getArgument(3)).equals(rows.get(key))) {
        return false;
      }
      store(key, value(invocation.getArgument(4)));
      return true;
    }).when(service).replace(any(), any(), anyString(), any(), any());
    doAnswer(invocation -> {
      removeByPrefix(key(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2)));
      return null;
    }).when(service).remove(any(Context.class), any(Scope.class), anyString());
    doAnswer(invocation -> {
      Context context = invocation.getArgument(0);
      Scope scope = invocation.getArgument(1);
      removeByPrefix(String.join("/", context.getName(), context.getId(), scope.getName(), scope.getId()) + "/");
      return null;
    }).when(service).remove(any(Context.class), any(Scope.class));
    return service;
  }

  /**
   * @param action run once, just before the next conditional write of any
   *          server looks at the store
   */
  void beforeNextConditionalWrite(Runnable action) {
    this.beforeConditionalWrite = action;
  }

  void refuseEveryReplace() {
    this.refusingReplace = true;
  }

  void failEveryConditionalWrite() {
    this.failingConditionalWrite = true;
  }

  int replaceCalls() {
    return replaceCalls;
  }

  /**
   * @return how many writes changed the store, removals aside
   */
  int writes() {
    return writes.size();
  }

  /**
   * @return how many writes changed the stored definitions
   */
  int definitionsWrites() {
    return (int) writes.stream().filter(definitionsRow()::equals).count();
  }

  /**
   * @param toolName a tool
   * @return how many writes changed the tool's "disabled" flag
   */
  int disabledFlagWrites(String toolName) {
    return (int) writes.stream()
                       .filter(row -> row.startsWith("GLOBAL/AI_AGENT/APPLICATION/AI_AGENT_TOOL_DISABLED_")
                           && row.endsWith("/" + toolName))
                       .count();
  }

  String storedDefinitionsValue() {
    return rows.get(definitionsRow());
  }

  /**
   * @param toolName a tool
   * @return its stored definition
   */
  SimpleToolDefinition storedDefinition(String toolName) {
    return McpToolUtils.fromJsonStringBase64(storedDefinitionsValue())
                       .tools()
                       .stream()
                       .filter(definition -> toolName.equals(definition.getName()))
                       .findFirst()
                       .orElse(null);
  }

  /**
   * @return the names of the stored definitions, in their stored order
   */
  List<String> storedDefinitionNames() {
    return McpToolUtils.fromJsonStringBase64(storedDefinitionsValue())
                       .tools()
                       .stream()
                       .map(SimpleToolDefinition::getName)
                       .toList();
  }

  /**
   * Stores a value as the definitions, as a write of another server would.
   *
   * @param value the value
   */
  void storeDefinitionsValue(String value) {
    store(definitionsRow(), value);
  }

  void removeStoredDefinitions() {
    removeByPrefix(definitionsRow());
  }

  private static String definitionsRow() {
    String toolsKey = (String) ReflectionTestUtils.getField(McpServerToolService.class, "TOOLS_KEY");
    return "GLOBAL/AI_AGENT/APPLICATION/" + toolsKey + "/" + toolsKey;
  }

  private static String key(Context context, Scope scope, String key) {
    return String.join("/", context.getName(), context.getId(), scope.getName(), scope.getId(), key);
  }

  private static String value(SettingValue<?> value) {
    return value.getValue().toString();
  }

  private Optional<SettingValue<?>> loadFromStore(String key) {
    // A load answers a new instance of the stored text
    return Optional.ofNullable(rows.get(key)).<SettingValue<?>> map(text -> SettingValue.create(new String(text)));
  }

  private void store(String key, String value) {
    rows.put(key, value);
    writes.add(key);
    dropCaches();
  }

  private void removeByPrefix(String prefix) {
    rows.keySet().removeIf(row -> row.startsWith(prefix));
    dropCaches();
  }

  private void dropCaches() {
    caches.forEach(Map::clear);
  }

  private void failIfAsked() {
    if (failingConditionalWrite) {
      throw new IllegalStateException("the store can't write");
    }
  }

  private void runBeforeConditionalWrite() {
    Runnable action = beforeConditionalWrite;
    beforeConditionalWrite = null;
    if (action != null) {
      action.run();
    }
  }

}
