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
package io.meeds.mcp.server.configuration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerStreamableHttpProperties;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import org.exoplatform.commons.cluster.ClusterNodeName;

import io.meeds.mcp.server.configuration.McpServerToolListingHandlerConfiguration.CustomMcpStreamableServerTransportProvider;

import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import tools.jackson.databind.json.JsonMapper;

/**
 * The ids of the sessions the MCP server opens, through its real transport and
 * session factory.
 */
class McpServerToolListingHandlerConfigurationTest {

  private static final String SESSION_HEADER = "Mcp-Session-Id";

  private static final String INITIALIZE     = """
      {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},\
      "clientInfo":{"name":"an app","version":"1.0"}}}""";

  private static final String INITIALIZED    = """
      {"jsonrpc":"2.0","method":"notifications/initialized"}""";

  private static final String PING           = """
      {"jsonrpc":"2.0","id":2,"method":"ping"}""";

  @ParameterizedTest
  @ValueSource(strings = { "node01", " node01 ", "PLF-Node01", "server-1.example_com",
                           "0123456789012345678901234567890123456789012345678901234567890123" })
  void theIdOfASessionOpenedInAClusterEndsWithTheServersName(String nodeName) throws Exception {
    String id = openSession(server(nodeName));

    assertIdIsUuidFollowedBy("." + nodeName.trim(), id);
  }

  /** Outside a cluster, the platform registers no node name component. */
  @Test
  void theIdOfASessionOpenedOutsideAClusterIsPlain() throws Exception {
    assertIdIsUuidFollowedBy("", openSession(server(null)));
  }

  @ParameterizedTest
  @ValueSource(strings = { "", " ", "node 01", "node;01", "nœud01",
                           "01234567890123456789012345678901234567890123456789012345678901234" })
  void aNameALoadBalancerCantRouteOnIsLeftOutOfTheId(String nodeName) throws Exception {
    assertIdIsUuidFollowedBy("", openSession(server(nodeName)));
  }

  @Test
  void everySessionHasAnIdOfItsOwn() throws Exception {
    MockMvc server = server("node01");

    assertNotEquals(openSession(server), openSession(server));
  }

  @Test
  void theCallsOfASessionFindItByItsId() throws Exception {
    MockMvc server = server("node01");
    String id = openSession(server);

    server.perform(message(INITIALIZED).header(SESSION_HEADER, id)).andExpect(status().isAccepted());
    String answer = server.perform(message(PING).header(SESSION_HEADER, id))
                          .andExpect(status().isOk())
                          .andReturn()
                          .getResponse()
                          .getContentAsString();
    assertTrue(answer.contains("\"result\""), answer);

    // a session of another server stays unknown here
    server.perform(message(PING).header(SESSION_HEADER, UUID.randomUUID() + ".node02")).andExpect(status().isNotFound());
  }

  private MockMvc server(String nodeName) {
    GenericApplicationContext applicationContext = new GenericApplicationContext();
    if (nodeName != null) {
      ClusterNodeName clusterNodeName = mock(ClusterNodeName.class);
      when(clusterNodeName.getNodeName()).thenReturn(nodeName);
      applicationContext.registerBean(ClusterNodeName.class, () -> clusterNodeName);
    }
    applicationContext.refresh();
    CustomMcpStreamableServerTransportProvider provider =
        new McpServerToolListingHandlerConfiguration().mcpStreamableServerTransportProvider(applicationContext,
                                                                                            JsonMapper.builder().build(),
                                                                                            new McpServerStreamableHttpProperties());
    // building the server installs the session factory into the transport
    McpSyncServer mcpServer = McpServer.sync(provider).serverInfo("test", "1.0").build();
    assertNotNull(mcpServer);
    return MockMvcBuilders.routerFunctions(provider.getRouterFunction()).build();
  }

  private String openSession(MockMvc server) throws Exception {
    String id = server.perform(message(INITIALIZE))
                      .andExpect(status().isOk())
                      .andReturn()
                      .getResponse()
                      .getHeader(SESSION_HEADER);
    assertNotNull(id);
    return id;
  }

  private static MockHttpServletRequestBuilder message(String content) {
    return post("/mcp").contentType(MediaType.APPLICATION_JSON)
                       .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                       .content(content);
  }

  private static void assertIdIsUuidFollowedBy(String suffix, String id) {
    assertEquals(36 + suffix.length(), id.length(), id);
    assertDoesNotThrow(() -> UUID.fromString(id.substring(0, 36)), id);
    assertEquals(suffix, id.substring(36), id);
  }

}
