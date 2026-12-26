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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.context.ApplicationContext;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import org.exoplatform.commons.api.settings.ExoFeatureService;
import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.api.settings.SettingValue;

import org.exoplatform.portal.config.UserACL;
import org.exoplatform.services.listener.ListenerService;

import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.plugin.McpToolPlugin;
import io.modelcontextprotocol.server.McpAsyncServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.Tool;

@ExtendWith(MockitoExtension.class)
class McpToolListingCacheTest {

  private static final String      ALPHA_TOOL = "alpha_tool";

  private static final String      BETA_TOOL  = "beta_tool";

  private static final String      EDITED     = "Edited";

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
    toolService.setToolDefinitions(Map.of(ALPHA_TOOL, definition(ALPHA_TOOL), BETA_TOOL, definition(BETA_TOOL)));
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

  @Test
  @DisplayName("A change another server stored holds in the very first listing that follows it")
  void aChangeStoredByAnotherServerHoldsInTheFirstListing(@TempDir
  Path folder) {
    ToolServiceCluster cluster = new ToolServiceCluster(folder);
    McpServerToolService serverA = cluster.newServer();
    McpServerToolService serverB = cluster.newServer();
    // What the MCP server of server B exposes, registered again at each change
    Map<String, Tool> exposed = new LinkedHashMap<>();
    serverB.getToolDefinitions().values().forEach(d -> exposed.put(d.getName(), tool(d)));
    McpToolListingCache cacheB = new McpToolListingCache(serverB, () -> List.copyOf(exposed.values()));
    // Wired as the web application wires it
    serverB.addToolUpdateListener(name -> exposed.put(name, tool(serverB.getToolDefinition(name))));
    serverB.addToolUpdateListenerFirst(name -> cacheB.clear());
    assertEquals(List.of(ALPHA_TOOL, BETA_TOOL), names(cacheB.list(caller).block()));

    serverA.updateToolDefinition(ALPHA_TOOL, "Alpha", "Asks first", ToolServiceCluster.SCHEMA, true, false);

    assertEquals(List.of(BETA_TOOL), names(cacheB.list(caller).block()));
    SimpleGrantedAuthority write = new SimpleGrantedAuthority(McpServerToolService.WRITE_SCOPE_AUTHORITY);
    Authentication writer = new TestingAuthenticationToken("writer", "n/a", List.of(write));
    assertEquals("Asks first", cacheB.list(writer).block().tools().get(0).description());
  }

  @Test
  @DisplayName("A listing built while a changed tool is registered again isn't served afterwards")
  void aListingBuiltWhileAToolIsRegisteredAgainIsNotServedAfterwards(@TempDir
  Path folder) {
    ToolServiceCluster cluster = new ToolServiceCluster(folder);
    McpServerToolService server = cluster.newServer();
    Map<String, Tool> exposed = new LinkedHashMap<>();
    server.getToolDefinitions().values().forEach(d -> exposed.put(d.getName(), tool(d)));
    McpToolListingCache listing = new McpToolListingCache(server, () -> List.copyOf(exposed.values()));
    server.addToolUpdateListenerFirst(name -> listing.clear());
    McpSyncServer mcpServer = mock(McpSyncServer.class);
    ApplicationContext applicationContext = mock(ApplicationContext.class);
    when(applicationContext.getBean(McpAsyncServer.class)).thenThrow(new NoSuchBeanDefinitionException(McpAsyncServer.class));
    when(applicationContext.getBean(McpSyncServer.class)).thenReturn(mcpServer);
    McpToolCallbackProviderService provider = new McpToolCallbackProviderService(applicationContext,
                                                                                 server,
                                                                                 mock(McpToolApprovalService.class),
                                                                                 mock(UserACL.class),
                                                                                 List.of(new ClusterToolPlugin()),
                                                                                 mock(McpToolGrantService.class),
                                                                                 mock(McpToolSpaceScopeService.class));
    server.addToolUpdateListener(provider::updateToolDefinition);
    doAnswer(invocation -> {
      SyncToolSpecification specification = invocation.getArgument(0);
      // a listing asked while the server still exposes the former tool
      listing.list(caller).block();
      exposed.put(specification.tool().name(), specification.tool());
      return null;
    }).when(mcpServer).addTool(any());
    List<String> listedByTheToldClient = new ArrayList<>();
    doAnswer(invocation -> {
      listedByTheToldClient.add(listing.list(caller).block().tools().get(0).description());
      return null;
    }).when(mcpServer).notifyToolsListChanged();

    server.updateToolDefinition(ALPHA_TOOL, "Alpha", EDITED, ToolServiceCluster.SCHEMA, false, false);

    assertEquals(List.of(EDITED), listedByTheToldClient);
    assertEquals(EDITED, listing.list(caller).block().tools().get(0).description());
    verify(mcpServer, never()).removeTool(any());
  }

  private List<String> listedNames() {
    return names(cache.list(caller).block());
  }

  private static List<String> names(McpSchema.ListToolsResult result) {
    return result.tools().stream().map(Tool::name).toList();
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

  private static Tool tool(SimpleToolDefinition definition) {
    return new Tool(definition.getName(), null, definition.getDescription(), Map.of("type", "object"), null, null, null, null);
  }

  private static SimpleToolDefinition definition(String name) {
    SimpleToolDefinition definition = new SimpleToolDefinition();
    definition.setName(name);
    return definition;
  }

  public static class ClusterToolPlugin implements McpToolPlugin {

    public String alphaTool() {
      return ALPHA_TOOL;
    }

    public String betaTool() {
      return BETA_TOOL;
    }

  }

}
