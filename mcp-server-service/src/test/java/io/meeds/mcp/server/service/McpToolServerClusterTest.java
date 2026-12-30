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

import static io.meeds.mcp.server.service.McpServerToolService.WRITE_APPROVE_SCOPE_AUTHORITY;
import static io.meeds.mcp.server.service.ToolServiceCluster.ALPHA_TOOL;
import static io.meeds.mcp.server.service.ToolServiceCluster.BETA_TOOL;
import static io.meeds.mcp.server.service.ToolServiceCluster.SCHEMA;
import static io.meeds.mcp.server.util.McpToolUtils.EVENT_TOOL_UPDATED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.services.listener.ListenerService;

import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.model.ToolDefinitionMethods;
import io.meeds.mcp.server.model.ToolDefinitionsConflictException;
import io.meeds.mcp.server.model.ToolDefinitionsSnapshot;
import io.meeds.mcp.server.util.McpToolUtils;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import lombok.SneakyThrows;

/**
 * The tool settings on two servers that share one setting store.
 */
class McpToolServerClusterTest {

  private static final String EDITED_ON_A = "Edited on A";

  private static final String EDITED_ON_B = "Edited on B";

  private ToolServiceCluster   cluster;

  private McpServerToolService serverA;

  private McpServerToolService serverB;

  /** What the listeners of server B were told */
  private List<String>         toldOnB;

  @BeforeEach
  void init(@TempDir
  Path folder) {
    cluster = new ToolServiceCluster(folder);
    serverA = cluster.newServer();
    serverB = cluster.newServer();
    serverA.getToolDefinitions();
    serverB.getToolDefinitions();
    toldOnB = new ArrayList<>();
    serverB.addToolUpdateListener(toldOnB::add);
  }

  @Test
  @DisplayName("An edit saved on a server is listed and applied by the other one, whose listeners are told once")
  void anEditSavedOnAServerIsAppliedByTheOther() {
    List<String> readByTheListener = new ArrayList<>();
    serverB.addToolUpdateListener(name -> readByTheListener.add(serverB.getToolDefinition(name).getDescription()));
    Authentication caller = new TestingAuthenticationToken("caller",
                                                           "n/a",
                                                           List.of(new SimpleGrantedAuthority(WRITE_APPROVE_SCOPE_AUTHORITY)));
    assertFalse(serverB.isApprovalGatedTool(ALPHA_TOOL));

    save(serverA, ALPHA_TOOL, EDITED_ON_A, true);

    assertEquals(EDITED_ON_A, serverB.getToolDefinition(ALPHA_TOOL).getDescription());
    assertTrue(serverB.isApprovalGatedTool(ALPHA_TOOL));
    assertTrue(serverB.isRequireApproval(ALPHA_TOOL, caller));
    assertEquals(EDITED_ON_A, serverB.getToolDefinitions().get(ALPHA_TOOL).getDescription());
    assertEquals(List.of(ALPHA_TOOL), toldOnB);
    assertEquals(List.of(EDITED_ON_A), readByTheListener);
    verify((ListenerService) ReflectionTestUtils.getField(serverB, "listenerService")).broadcast(eq(EVENT_TOOL_UPDATED),
                                                                                                eq(ALPHA_TOOL),
                                                                                                any());
  }

  @Test
  @DisplayName("A save keeps what another server saved for another tool since this one last read")
  void aSaveKeepsWhatAnotherServerSavedForAnotherTool() {
    save(serverA, ALPHA_TOOL, EDITED_ON_A, true);

    save(serverB, BETA_TOOL, EDITED_ON_B, false);

    assertEquals(EDITED_ON_A, cluster.storedDefinition(ALPHA_TOOL).getDescription());
    assertTrue(cluster.storedDefinition(ALPHA_TOOL).isRequireApproval());
    assertEquals(EDITED_ON_B, cluster.storedDefinition(BETA_TOOL).getDescription());
    assertEquals(EDITED_ON_A, serverB.getToolDefinition(ALPHA_TOOL).getDescription());
    assertEquals(List.of(ALPHA_TOOL, BETA_TOOL), toldOnB);
    assertEquals(EDITED_ON_B, serverA.getToolDefinition(BETA_TOOL).getDescription());
  }

  @Test
  @DisplayName("A save another server makes between the read and the write of a save is kept")
  void aSaveMadeDuringASaveIsKept() {
    cluster.beforeNextConditionalWrite(() -> save(serverA, ALPHA_TOOL, EDITED_ON_A, true));

    save(serverB, BETA_TOOL, EDITED_ON_B, false);

    assertEquals(EDITED_ON_A, cluster.storedDefinition(ALPHA_TOOL).getDescription());
    assertEquals(EDITED_ON_B, cluster.storedDefinition(BETA_TOOL).getDescription());
    // refused once for server B, then stored, and one for server A in between
    assertEquals(3, cluster.replaceCalls());
    assertEquals(1, cluster.disabledFlagWrites(BETA_TOOL));
    assertEquals(List.of(ALPHA_TOOL, BETA_TOOL), toldOnB);
  }

  @Test
  @DisplayName("A save of a tool with nothing stored keeps what another server stored first")
  void aSaveWithNothingStoredKeepsWhatAnotherServerStoredFirst() {
    cluster.removeStoredDefinitions();
    SimpleToolDefinition alpha = new SimpleToolDefinition(serverB.getToolDefinition(ALPHA_TOOL));
    alpha.setDescription("Edited elsewhere");
    cluster.beforeNextConditionalWrite(() -> cluster.storeDefinitionsValue(value(alpha)));

    save(serverB, BETA_TOOL, EDITED_ON_B, false);

    assertEquals("Edited elsewhere", cluster.storedDefinition(ALPHA_TOOL).getDescription());
    assertEquals(EDITED_ON_B, cluster.storedDefinition(BETA_TOOL).getDescription());
  }

  @Test
  @DisplayName("A save gives up, with a plain message, when the stored definitions keep changing")
  void aSaveGivesUpWhenTheStoredDefinitionsKeepChanging() {
    String stored = cluster.storedDefinitionsValue();
    cluster.refuseEveryReplace();

    ToolDefinitionsConflictException failure = assertThrows(ToolDefinitionsConflictException.class,
                                                            () -> save(serverB, BETA_TOOL, EDITED_ON_B, false));

    assertTrue(failure.getMessage().contains(BETA_TOOL));
    assertEquals(5, cluster.replaceCalls());
    assertEquals(stored, cluster.storedDefinitionsValue());
    assertTrue(toldOnB.isEmpty());
    assertEquals("Shipped beta", serverB.getToolDefinition(BETA_TOOL).getDescription());
  }

  @Test
  @DisplayName("A save of an unknown tool fails and writes nothing")
  void aSaveOfAnUnknownToolFailsAndWritesNothing() {
    int writes = cluster.writes();

    assertThrows(NullPointerException.class, () -> save(serverB, "gamma_tool", EDITED_ON_B, false));

    assertEquals(writes, cluster.writes());
  }

  @Test
  @DisplayName("A server keeps its definitions and writes nothing while the stored value can't be read")
  void aValueThatCannotBeReadKeepsTheCopyAndWritesNothing() {
    SimpleToolDefinition before = serverB.getToolDefinition(ALPHA_TOOL);
    cluster.storeDefinitionsValue("not a set of definitions");
    int writes = cluster.writes();
    Logger logger = (Logger) LoggerFactory.getLogger(McpServerToolService.class);
    ListAppender<ILoggingEvent> logged = new ListAppender<>();
    logged.start();
    logger.addAppender(logged);
    try {
      assertSame(before, serverB.getToolDefinition(ALPHA_TOOL));
      assertSame(before, serverB.getToolDefinition(ALPHA_TOOL));
    } finally {
      logger.detachAppender(logged);
    }
    // one warning, which carries neither the error nor what it quotes
    List<ILoggingEvent> warnings = logged.list.stream().filter(event -> event.getLevel() == Level.WARN).toList();
    assertEquals(1, warnings.size());
    assertNull(warnings.get(0).getThrowableProxy());
    assertEquals(writes, cluster.writes());
    assertTrue(toldOnB.isEmpty());

    SimpleToolDefinition alpha = new SimpleToolDefinition(before);
    alpha.setDescription(EDITED_ON_A);
    cluster.storeDefinitionsValue(value(alpha));

    assertEquals(EDITED_ON_A, serverB.getToolDefinition(ALPHA_TOOL).getDescription());
    // a tool the stored value lacks keeps its definition
    assertEquals("Shipped beta", serverB.getToolDefinition(BETA_TOOL).getDescription());
    assertEquals(List.of(ALPHA_TOOL), toldOnB);
  }

  @Test
  @DisplayName("A server keeps its definitions and writes nothing when no value is stored any more")
  void noStoredValueKeepsTheCopy() {
    SimpleToolDefinition before = serverB.getToolDefinition(ALPHA_TOOL);
    cluster.removeStoredDefinitions();
    int writes = cluster.writes();

    assertSame(before, serverB.getToolDefinition(ALPHA_TOOL));
    assertEquals(writes, cluster.writes());
    assertTrue(toldOnB.isEmpty());
  }

  @Test
  @DisplayName("A server reads what is stored at its start and writes it back only when it differs")
  void aServerStartingWritesNothingWhenNothingDiffers() {
    assertEquals(1, cluster.definitionsWrites());

    save(serverA, ALPHA_TOOL, EDITED_ON_A, true);
    int writes = cluster.definitionsWrites();
    McpServerToolService serverC = cluster.newServer();

    assertEquals(EDITED_ON_A, serverC.getToolDefinition(ALPHA_TOOL).getDescription());
    assertEquals(writes, cluster.definitionsWrites());
  }

  @Test
  @DisplayName("A definition read before a change is left as it was")
  void anObjectReadBeforeAChangeIsNotModified() {
    SimpleToolDefinition before = serverB.getToolDefinition(ALPHA_TOOL);

    save(serverA, ALPHA_TOOL, EDITED_ON_A, true);
    SimpleToolDefinition after = serverB.getToolDefinition(ALPHA_TOOL);

    assertNotSame(before, after);
    assertEquals("Shipped alpha", before.getDescription());
    assertFalse(before.isRequireApproval());
    assertEquals(EDITED_ON_A, after.getDescription());
  }

  @Test
  @DisplayName("A listener that fails stops neither the read nor the other listeners")
  void aFailingListenerStopsNeitherTheReadNorTheOtherListeners() {
    serverB.addToolUpdateListenerFirst(McpToolServerClusterTest::refuse);
    save(serverA, ALPHA_TOOL, EDITED_ON_A, true);

    assertEquals(EDITED_ON_A, serverB.getToolDefinition(ALPHA_TOOL).getDescription());
    assertEquals(List.of(ALPHA_TOOL), toldOnB);

    save(serverB, BETA_TOOL, EDITED_ON_B, false);

    assertEquals(List.of(ALPHA_TOOL, BETA_TOOL), toldOnB);
  }

  @Test
  @DisplayName("A server starting never overwrites what another server stored meanwhile")
  void aServerStartingNeverOverwritesWhatAnotherServerStoredMeanwhile() {
    // a stored value that lacks a tool, so that the start writes it
    cluster.storeDefinitionsValue(alphaAlone("Stored"));
    cluster.beforeNextConditionalWrite(() -> cluster.storeDefinitionsValue(alphaAlone("Stored elsewhere")));
    McpServerToolService serverC = cluster.newServer();

    assertEquals("Stored elsewhere", serverC.getToolDefinition(ALPHA_TOOL).getDescription());
    assertEquals("Stored elsewhere", cluster.storedDefinition(ALPHA_TOOL).getDescription());
    assertEquals("Shipped beta", cluster.storedDefinition(BETA_TOOL).getDescription());

    // the same with nothing stored when it reads
    cluster.removeStoredDefinitions();
    cluster.beforeNextConditionalWrite(() -> cluster.storeDefinitionsValue(alphaAlone("Stored first")));
    McpServerToolService serverD = cluster.newServer();

    assertEquals("Stored first", serverD.getToolDefinition(ALPHA_TOOL).getDescription());
    assertEquals("Stored first", cluster.storedDefinition(ALPHA_TOOL).getDescription());
    assertEquals("Shipped beta", cluster.storedDefinition(BETA_TOOL).getDescription());
  }

  @Test
  @DisplayName("A server starting takes what is stored, without writing it, when its write is always refused")
  void aServerStartingTakesWhatIsStoredWhenItsWriteIsAlwaysRefused() {
    String stored = alphaAlone("Stored");
    cluster.storeDefinitionsValue(stored);
    cluster.refuseEveryReplace();
    McpServerToolService serverC = cluster.newServer();

    assertEquals("Stored", serverC.getToolDefinition(ALPHA_TOOL).getDescription());
    assertEquals("Shipped beta", serverC.getToolDefinition(BETA_TOOL).getDescription());
    assertEquals(5, cluster.replaceCalls());
    assertEquals(stored, cluster.storedDefinitionsValue());
  }

  @Test
  @DisplayName("A server starting reads its definitions when they can't be written")
  void aServerStartingReadsItsDefinitionsWhenTheyCannotBeWritten() {
    cluster.storeDefinitionsValue(alphaAlone("Stored"));
    cluster.failEveryConditionalWrite();
    McpServerToolService serverC = cluster.newServer();

    assertEquals("Stored", serverC.getToolDefinition(ALPHA_TOOL).getDescription());
    assertEquals("Shipped beta", serverC.getToolDefinition(BETA_TOOL).getDescription());
  }

  @Test
  @DisplayName("A switch-off holds before its definition is stored, a switch-on only after")
  void aSwitchOffHoldsBeforeTheDefinitionAndASwitchOnOnlyAfterIt() {
    cluster.refuseEveryReplace();

    assertThrows(ToolDefinitionsConflictException.class, () -> switchTool(serverB, ALPHA_TOOL, true));
    assertTrue(serverA.isToolDisabled(ALPHA_TOOL));

    assertThrows(ToolDefinitionsConflictException.class, () -> switchTool(serverB, ALPHA_TOOL, false));
    assertTrue(serverA.isToolDisabled(ALPHA_TOOL));
  }

  @Test
  @DisplayName("A save replaces a stored value that can't be read, which a starting server fails on")
  void aSaveReplacesAStoredValueThatCannotBeRead() {
    save(serverB, BETA_TOOL, EDITED_ON_B, true);
    cluster.storeDefinitionsValue("not a set of definitions");
    int writes = cluster.writes();
    McpServerToolService serverC = cluster.newServer();

    assertThrows(Exception.class, serverC::getToolDefinitions);
    assertThrows(Exception.class, () -> save(serverC, ALPHA_TOOL, EDITED_ON_A, false));
    assertEquals(writes, cluster.writes());

    // server B replaces it with the definitions it holds
    save(serverB, ALPHA_TOOL, EDITED_ON_A, false);

    assertEquals(EDITED_ON_A, cluster.storedDefinition(ALPHA_TOOL).getDescription());
    assertEquals(EDITED_ON_B, cluster.storedDefinition(BETA_TOOL).getDescription());
    assertEquals(EDITED_ON_A, serverC.getToolDefinition(ALPHA_TOOL).getDescription());
    assertTrue(serverC.isApprovalGatedTool(BETA_TOOL));
  }

  @Test
  @DisplayName("A forced reimport replaces a stored value that can't be read with the shipped definitions")
  void aForcedReimportReplacesAStoredValueThatCannotBeRead() {
    cluster.storeDefinitionsValue("not a set of definitions");
    McpServerToolService serverC = cluster.newServer();
    ReflectionTestUtils.setField(serverC, "forceReimport", true);

    assertEquals("Shipped alpha", serverC.getToolDefinition(ALPHA_TOOL).getDescription());
    assertEquals("Shipped alpha", cluster.storedDefinition(ALPHA_TOOL).getDescription());
  }

  @Test
  @DisplayName("A tool switched off, then on again, is told to the listeners of the other server each time")
  void aSwitchedToolIsToldToTheOtherServer() {
    // once saved, so that the next saves change the switch alone
    switchTool(serverA, ALPHA_TOOL, false);
    serverB.getToolDefinition(ALPHA_TOOL);
    toldOnB.clear();

    switchTool(serverA, ALPHA_TOOL, true);
    assertTrue(serverB.getToolDefinition(ALPHA_TOOL).isDisabled());
    switchTool(serverA, ALPHA_TOOL, false);
    assertFalse(serverB.getToolDefinition(ALPHA_TOOL).isDisabled());

    assertEquals(List.of(ALPHA_TOOL, ALPHA_TOOL), toldOnB);
  }

  @Test
  @DisplayName("A save keeps the stored definitions of the tools this server doesn't have")
  void aSaveKeepsTheStoredDefinitionsOfToolsThisServerDoesNotHave() {
    SimpleToolDefinition gamma = new SimpleToolDefinition("gamma_tool", "Gamma", "Of another server", SCHEMA, true, false, null);
    cluster.storeDefinitionsValue(value(serverB.getToolDefinition(ALPHA_TOOL), gamma));

    save(serverB, BETA_TOOL, EDITED_ON_B, false);

    assertEquals("Of another server", cluster.storedDefinition("gamma_tool").getDescription());
    assertEquals(EDITED_ON_B, cluster.storedDefinition(BETA_TOOL).getDescription());
    assertNull(serverB.getToolDefinition("gamma_tool"));
  }

  @Test
  @DisplayName("A save whose input schema can't be registered is refused and stores nothing")
  void aSaveWithASchemaThatCannotBeRegisteredStoresNothing() {
    int writes = cluster.writes();

    // Not JSON, not a JSON object, the JSON null, none, and an invalid JSON Schema
    for (String schema : Arrays.asList("not a schema", "[]", "null", null, "{\"type\":\"objet\"}")) {
      assertThrows(IllegalArgumentException.class,
                   () -> serverB.updateToolDefinition(ALPHA_TOOL, "Alpha", EDITED_ON_B, schema, false, true),
                   () -> "Schema " + schema);
    }

    assertEquals(writes, cluster.writes());
    assertTrue(toldOnB.isEmpty());
    assertFalse(serverA.isToolDisabled(ALPHA_TOOL));
    assertEquals("Shipped alpha", serverB.getToolDefinition(ALPHA_TOOL).getDescription());
  }

  @Test
  @DisplayName("A forced reimport whose first write is refused still stores the shipped definitions")
  void aForcedReimportRefusedAtItsFirstWriteStillStoresTheShippedDefinitions() {
    cluster.storeDefinitionsValue(alphaAlone("Stored"));
    cluster.beforeNextConditionalWrite(() -> cluster.storeDefinitionsValue(alphaAlone("Stored elsewhere")));
    McpServerToolService serverC = cluster.newServer();
    ReflectionTestUtils.setField(serverC, "forceReimport", true);

    assertEquals("Shipped alpha", serverC.getToolDefinition(ALPHA_TOOL).getDescription());
    assertEquals("Shipped alpha", cluster.storedDefinition(ALPHA_TOOL).getDescription());
  }

  @Test
  @DisplayName("A tool two add-ons declare is stored once, so that a start after a save writes nothing")
  void aToolDeclaredTwiceIsStoredOnce() {
    save(serverA, ALPHA_TOOL, EDITED_ON_A, true);
    int writes = cluster.definitionsWrites();
    cluster.shipEveryToolTwice();
    McpServerToolService serverC = cluster.newServer();

    assertEquals(EDITED_ON_A, serverC.getToolDefinition(ALPHA_TOOL).getDescription());
    assertEquals(writes, cluster.definitionsWrites());
    assertEquals(List.of(ALPHA_TOOL, BETA_TOOL), cluster.storedDefinitionNames());
  }

  @Test
  @DisplayName("Those who get the definitions can't change their map")
  void theDefinitionsGivenToCallersCannotBeChanged() {
    Map<String, SimpleToolDefinition> definitions = serverB.getToolDefinitions();

    assertThrows(UnsupportedOperationException.class, () -> definitions.remove(ALPHA_TOOL));
  }

  @Test
  @DisplayName("Two changes picked up by two threads are notified one at a time, each with the newest definition")
  void twoChangesPickedUpByTwoThreadsAreNotifiedOneAtATime() throws InterruptedException {
    Map<String, String> registered = new ConcurrentHashMap<>();
    CountDownLatch firstNotifying = new CountDownLatch(1);
    CountDownLatch releaseFirst = new CountDownLatch(1);
    AtomicBoolean first = new AtomicBoolean(true);
    // As the MCP server registers a tool: it reads the definition, then registers it
    serverB.addToolUpdateListener(name -> {
      String description = serverB.getToolDefinition(name).getDescription();
      if (first.compareAndSet(true, false)) {
        firstNotifying.countDown();
        await(releaseFirst);
      }
      registered.put(name, description);
    });

    save(serverA, ALPHA_TOOL, "First", false);
    Thread firstReader = new Thread(() -> serverB.getToolDefinition(ALPHA_TOOL));
    firstReader.start();
    await(firstNotifying);
    save(serverA, ALPHA_TOOL, "Second", false);
    Thread secondReader = new Thread(() -> serverB.getToolDefinition(ALPHA_TOOL));
    secondReader.start();
    awaitPublishedAndWaitingOrDone(secondReader, "Second");
    releaseFirst.countDown();
    firstReader.join(10_000);
    secondReader.join(10_000);

    assertEquals("Second", registered.get(ALPHA_TOOL));
    ArgumentCaptor<SimpleToolDefinition> broadcasted = ArgumentCaptor.forClass(SimpleToolDefinition.class);
    verify((ListenerService) ReflectionTestUtils.getField(serverB, "listenerService"),
           times(2)).broadcast(eq(EVENT_TOOL_UPDATED), eq(ALPHA_TOOL), broadcasted.capture());
    assertEquals(List.of("Second", "Second"),
                 broadcasted.getAllValues().stream().map(SimpleToolDefinition::getDescription).toList());
  }

  // Waits until the reader of server B published the change and waits for its
  // turn to notify it, or ended
  @SuppressWarnings("unchecked")
  private void awaitPublishedAndWaitingOrDone(Thread reader, String description) {
    Object snapshot = ReflectionTestUtils.getField(serverB, "snapshot");
    AtomicReference<ToolDefinitionsSnapshot> published = (AtomicReference<ToolDefinitionsSnapshot>) snapshot;
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (reader.getState() != Thread.State.TERMINATED
           && !(reader.getState() == Thread.State.BLOCKED
                && description.equals(published.get().definitions().get(ALPHA_TOOL).getDescription()))) {
      assertTrue(System.nanoTime() < deadline, "the reader neither waits nor ends");
      Thread.onSpinWait();
    }
  }

  @SneakyThrows
  private static void await(CountDownLatch latch) {
    assertTrue(latch.await(10, TimeUnit.SECONDS));
  }

  private static void switchTool(McpServerToolService server, String toolName, boolean disabled) {
    server.updateToolDefinition(toolName, toolName, "Switched", SCHEMA, false, disabled);
  }

  private static String alphaAlone(String description) {
    return value(new SimpleToolDefinition(ALPHA_TOOL, "Alpha", description, SCHEMA, false, false, null));
  }

  private static void save(McpServerToolService server, String toolName, String description, boolean requireApproval) {
    server.updateToolDefinition(toolName, toolName, description, SCHEMA, requireApproval, false);
  }

  private static String value(SimpleToolDefinition... definitions) {
    return McpToolUtils.toJsonStringBase64(new ToolDefinitionMethods(List.of(definitions)));
  }

  // fails as the MCP server's listener does for a tool it has no method for
  @SneakyThrows
  private static void refuse(String toolName) {
    throw new ObjectNotFoundException("Tool with name '%s' not found".formatted(toolName));
  }

}
