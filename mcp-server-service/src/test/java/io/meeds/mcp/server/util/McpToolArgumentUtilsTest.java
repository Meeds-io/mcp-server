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
package io.meeds.mcp.server.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import io.modelcontextprotocol.json.schema.jackson3.DefaultJsonSchemaValidator;

import io.modelcontextprotocol.server.McpAsyncServer;
import io.modelcontextprotocol.server.McpRequestHandler;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.util.ToolInputValidator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class McpToolArgumentUtilsTest {

  private static final String              TOOL_NAME    = "create_agenda_event";

  private static final String              SPACE_ID     = "space_id";

  private static final String              SUMMARY      = "summary";

  private static final String              UNKNOWN      = "unknown";

  private static final Map<String, Object> INPUT_SCHEMA = Map.of("type",
                                                                 "object",
                                                                 "properties",
                                                                 Map.of(SUMMARY,
                                                                        Map.of("type", "string"),
                                                                        SPACE_ID,
                                                                        Map.of("type", "integer")),
                                                                 "required",
                                                                 List.of(SUMMARY));

  /**
   * A {@code null} optional argument is dropped, the others are kept.
   */
  @Test
  void nullOptionalArgumentIsDropped() {
    Map<String, Object> arguments = arguments(SUMMARY, "Meeting", SPACE_ID, null);

    Map<String, Object> cleaned = McpToolArgumentUtils.removeNullOptionalArguments(INPUT_SCHEMA, arguments);

    assertEquals(Map.of(SUMMARY, "Meeting"), cleaned);
    assertTrue(arguments.containsKey(SPACE_ID), "The caller's map must not be modified");
  }

  /**
   * A {@code null} required argument is kept, so the validation still refuses
   * it.
   */
  @Test
  void nullRequiredArgumentIsKept() {
    Map<String, Object> arguments = arguments(SUMMARY, null, SPACE_ID, null);

    Map<String, Object> cleaned = McpToolArgumentUtils.removeNullOptionalArguments(INPUT_SCHEMA, arguments);

    assertEquals(1, cleaned.size());
    assertTrue(cleaned.containsKey(SUMMARY));
    assertNull(cleaned.get(SUMMARY));
  }

  /**
   * A non-null optional argument is kept, and the same map is returned when
   * nothing is dropped.
   */
  @Test
  void nonNullOptionalArgumentIsKept() {
    Map<String, Object> arguments = arguments(SUMMARY, "Meeting", SPACE_ID, 42);

    assertSame(arguments, McpToolArgumentUtils.removeNullOptionalArguments(INPUT_SCHEMA, arguments));
  }

  /**
   * An argument the schema does not declare is left untouched, even
   * {@code null}.
   */
  @Test
  void undeclaredNullArgumentIsKept() {
    Map<String, Object> arguments = arguments(SUMMARY, "Meeting", UNKNOWN, null);

    assertSame(arguments, McpToolArgumentUtils.removeNullOptionalArguments(INPUT_SCHEMA, arguments));
  }

  /**
   * Without a {@code required} list, every declared property is optional.
   */
  @Test
  void schemaWithoutRequiredListDropsEveryDeclaredNull() {
    Map<String, Object> schema = Map.of("type",
                                        "object",
                                        "properties",
                                        Map.of(SUMMARY, Map.of("type", "string"), SPACE_ID, Map.of("type", "integer")));
    Map<String, Object> arguments = arguments(SUMMARY, null, SPACE_ID, null);

    assertEquals(Map.of(), McpToolArgumentUtils.removeNullOptionalArguments(schema, arguments));
  }

  /**
   * Without a schema, or without declared properties, nothing is dropped.
   */
  @Test
  void schemaWithoutPropertiesDropsNothing() {
    Map<String, Object> arguments = arguments(SUMMARY, null, SPACE_ID, null);

    assertSame(arguments, McpToolArgumentUtils.removeNullOptionalArguments(null, arguments));
    assertSame(arguments, McpToolArgumentUtils.removeNullOptionalArguments(Map.of("type", "object"), arguments));
    assertNull(McpToolArgumentUtils.removeNullOptionalArguments(INPUT_SCHEMA, (Map<String, Object>) null));
  }

  /**
   * Raw JSON-RPC parameters get a cleaned copy of their arguments, the other
   * parameters being kept.
   */
  @Test
  @SuppressWarnings("unchecked")
  void rawParametersAreCleanedIntoACopy() {
    Map<String, Object> params = new HashMap<>();
    params.put("name", TOOL_NAME);
    params.put("arguments", arguments(SUMMARY, "Meeting", SPACE_ID, null));
    params.put("_meta", Map.of("progressToken", "1"));

    Map<String, Object> cleaned = (Map<String, Object>) McpToolArgumentUtils.normalizeParameters(INPUT_SCHEMA, params);

    assertEquals(Map.of(SUMMARY, "Meeting"), cleaned.get("arguments"));
    assertEquals(TOOL_NAME, cleaned.get("name"));
    assertEquals(Map.of("progressToken", "1"), cleaned.get("_meta"));
    assertTrue(((Map<String, Object>) params.get("arguments")).containsKey(SPACE_ID));
  }

  /**
   * A typed {@link CallToolRequest} is rebuilt with the cleaned arguments.
   */
  @Test
  void typedRequestIsRebuilt() {
    Map<String, Object> meta = Map.of("progressToken", "token-1");
    CallToolRequest request = new CallToolRequest(TOOL_NAME, arguments(SUMMARY, "Meeting", SPACE_ID, null), meta);

    CallToolRequest cleaned = (CallToolRequest) McpToolArgumentUtils.normalizeParameters(INPUT_SCHEMA, request);

    assertEquals(TOOL_NAME, cleaned.name());
    assertEquals(Map.of(SUMMARY, "Meeting"), cleaned.arguments());
    assertEquals(meta, cleaned.meta());
  }

  /**
   * The wrapped handler receives the parameters without the {@code null}
   * optional argument: the key is absent, not {@code null}.
   */
  @Test
  @SuppressWarnings("unchecked")
  void wrappedHandlerReceivesNullOptionalArgumentAsAbsent() {
    AtomicReference<Object> received = new AtomicReference<>();
    McpRequestHandler<String> handler = McpToolArgumentUtils.withNormalizedArguments(recording(received),
                                                                                     name -> Mono.just(tool(name)));

    String result = handler.handle(null, params(arguments(SUMMARY, "Meeting", SPACE_ID, null))).block();

    assertEquals("handled", result);
    Map<String, Object> arguments = (Map<String, Object>) ((Map<String, Object>) received.get()).get("arguments");
    assertFalse(arguments.containsKey(SPACE_ID));
    assertEquals("Meeting", arguments.get(SUMMARY));
  }

  /**
   * A call whose arguments already have their declared names, with no
   * {@code null} and no string of digits, resolves the tool and is handed over
   * as is, the same instance. Mutant: a copy handed over anyway.
   */
  @Test
  void wrappedHandlerKeepsTheParamsWhenNothingChanges() {
    AtomicReference<Object> received = new AtomicReference<>();
    AtomicInteger resolutions = new AtomicInteger();
    McpRequestHandler<String> handler = McpToolArgumentUtils.withNormalizedArguments(recording(received), name -> {
      resolutions.incrementAndGet();
      return Mono.just(tool(name));
    });
    Map<String, Object> params = params(arguments(SUMMARY, "Meeting 2", SPACE_ID, 42));

    handler.handle(null, params).block();

    assertSame(params, received.get());
    assertEquals(1, resolutions.get());
  }

  /**
   * A call without arguments does not resolve the tool, and is handed over as
   * is. Mutant: every call resolves the tool.
   */
  @Test
  void wrappedHandlerSkipsResolutionWithoutArguments() {
    AtomicReference<Object> received = new AtomicReference<>();
    AtomicInteger resolutions = new AtomicInteger();
    McpRequestHandler<String> handler = McpToolArgumentUtils.withNormalizedArguments(recording(received), name -> {
      resolutions.incrementAndGet();
      return Mono.just(tool(name));
    });
    Map<String, Object> params = params(new HashMap<>());

    handler.handle(null, params).block();

    assertSame(params, received.get());
    assertEquals(0, resolutions.get());
  }

  /**
   * The wrapper gives an argument sent under its other spelling under its
   * declared name before the SDK's handler reads it. Mutant: the arguments
   * handed over under the names sent.
   */
  @Test
  @SuppressWarnings("unchecked")
  void wrappedHandlerGivesTheDeclaredNames() {
    AtomicReference<Object> received = new AtomicReference<>();
    McpRequestHandler<String> handler = McpToolArgumentUtils.withNormalizedArguments(recording(received),
                                                                                     name -> Mono.just(tool(name)));

    handler.handle(null, params(arguments(SUMMARY, "Meeting", "spaceId", 42))).block();

    assertEquals(Map.of(SUMMARY, "Meeting", SPACE_ID, 42), ((Map<String, Object>) received.get()).get("arguments"));
  }

  /**
   * An argument sent under its other spelling is renamed before the
   * {@code null} optional arguments are dropped and the strings of digits
   * turned: a {@code null} under the other spelling is dropped as omitted,
   * and digits under it become a number under the declared name. Mutant: the
   * rename made after the drop and the turn, which keeps the {@code null} and
   * the string under the declared name.
   */
  @Test
  @SuppressWarnings("unchecked")
  void otherSpellingIsRenamedBeforeTheNormalisation() {
    Map<String, Object> dropped = (Map<String, Object>) ((Map<String, Object>) McpToolArgumentUtils.normalizeParameters(INPUT_SCHEMA,
                                                                                                                       params(arguments(SUMMARY,
                                                                                                                                        "Meeting",
                                                                                                                                        "spaceId",
                                                                                                                                        null)))).get("arguments");
    Map<String, Object> turned = (Map<String, Object>) ((Map<String, Object>) McpToolArgumentUtils.normalizeParameters(INPUT_SCHEMA,
                                                                                                                      params(arguments(SUMMARY,
                                                                                                                                       "Meeting",
                                                                                                                                       "spaceId",
                                                                                                                                       "7")))).get("arguments");

    assertEquals(Map.of(SUMMARY, "Meeting"), dropped);
    assertEquals(Map.of(SUMMARY, "Meeting", SPACE_ID, 7L), turned);
  }

  /**
   * A call that gives one argument under two of its spellings is left as it
   * is: nothing renamed, no {@code null} dropped, for the server to refuse
   * it. Mutants: the duplicate renamed anyway, one value then winning; the
   * {@code null} dropped, which leaves one spelling and runs the call.
   */
  @Test
  void argumentGivenTwiceIsLeftAsItIs() {
    Map<String, Object> params = params(arguments(SPACE_ID, null, "spaceId", 12));

    assertSame(params, McpToolArgumentUtils.normalizeParameters(INPUT_SCHEMA, params));
    assertTrue(McpToolArgumentUtils.givesAnArgumentTwice(INPUT_SCHEMA, arguments(SPACE_ID, 1, "spaceId", 2)));
  }

  /**
   * Two declared names the tool method receives as one, or a name matching
   * two declared ones, give one argument twice; a wider spelling matches no
   * declared name. Mutants: the duplicates keyed on the declared name only;
   * a name matching two declared ones taken as the first; the names compared
   * once both are renamed to camel case.
   */
  @Test
  void foldedNamesAndWiderSpellings() {
    Map<String, Object> folded = Map.of("properties", Map.of("content", Map.of(), "content_", Map.of()));
    Map<String, Object> twoMatches = Map.of("properties", Map.of("note_id", Map.of(), "noteId_", Map.of()));

    assertTrue(McpToolArgumentUtils.givesAnArgumentTwice(folded, arguments("content", "a", "content_", "b")));
    assertEquals(List.of("noteId_", "note_id"), McpToolArgumentUtils.matchingDeclaredNames("noteId", List.of("note_id", "noteId_")));
    assertTrue(McpToolArgumentUtils.givesAnArgumentTwice(twoMatches, Map.of("noteId", 1)));
    assertTrue(McpToolArgumentUtils.matchingDeclaredNames("space_id_", List.of(SPACE_ID)).isEmpty());
    assertTrue(McpToolArgumentUtils.matchingDeclaredNames("space__id", List.of(SPACE_ID)).isEmpty());
    assertEquals(List.of(SPACE_ID), McpToolArgumentUtils.matchingDeclaredNames("spaceId", List.of(SPACE_ID)));
    assertFalse(McpToolArgumentUtils.givesAnArgumentTwice(INPUT_SCHEMA, Map.of("spaceId", 1)));
  }

  /**
   * An argument matching no declared name is left as it is, for the server
   * to refuse, and a schema without {@code properties} renames nothing.
   */
  @Test
  void unknownNamesAndSchemasWithoutPropertiesRenameNothing() {
    Map<String, Object> arguments = arguments(SUMMARY, "Meeting", UNKNOWN, 1);

    assertSame(arguments, McpToolArgumentUtils.renameToDeclaredNames(INPUT_SCHEMA, arguments));
    Map<String, Object> otherSpelling = arguments(SUMMARY, "Meeting", "spaceId", 1);
    assertSame(otherSpelling, McpToolArgumentUtils.renameToDeclaredNames(Map.of("type", "object"), otherSpelling));
  }

  /**
   * The SDK's own validation reads the renamed call: a required argument sent
   * under its other spelling passes it, and a value of the wrong type sent
   * under the other spelling of an optional argument is refused by it. Mutant:
   * no rename, which the validation refuses as a missing required argument
   * and lets the wrong type through.
   */
  @Test
  @SuppressWarnings("unchecked")
  void theSdksValidationReadsTheDeclaredNames() {
    Map<String, Object> requiredSchema = Map.of("type",
                                                "object",
                                                "properties",
                                                Map.of(SUMMARY, Map.of("type", "string"), SPACE_ID, Map.of("type", "integer")),
                                                "required",
                                                List.of(SPACE_ID));
    McpSchema.Tool requiredTool = McpSchema.Tool.builder(TOOL_NAME, requiredSchema).build();
    DefaultJsonSchemaValidator validator = new DefaultJsonSchemaValidator();

    Map<String, Object> required = (Map<String, Object>) ((Map<String, Object>) McpToolArgumentUtils.normalizeParameters(requiredSchema,
                                                                                                                        params(arguments(SUMMARY,
                                                                                                                                         "Meeting",
                                                                                                                                         "spaceId",
                                                                                                                                         5)))).get("arguments");
    Map<String, Object> wrongType = (Map<String, Object>) ((Map<String, Object>) McpToolArgumentUtils.normalizeParameters(INPUT_SCHEMA,
                                                                                                                         params(arguments(SUMMARY,
                                                                                                                                          "Meeting",
                                                                                                                                          "spaceId",
                                                                                                                                          "abc")))).get("arguments");

    CallToolResult requiredResult = ToolInputValidator.validate(requiredTool, required, true, validator);
    CallToolResult wrongTypeResult = ToolInputValidator.validate(tool(TOOL_NAME), wrongType, true, validator);
    assertTrue(requiredResult == null || !Boolean.TRUE.equals(requiredResult.isError()), String.valueOf(requiredResult));
    assertTrue(wrongTypeResult != null && Boolean.TRUE.equals(wrongTypeResult.isError()), String.valueOf(wrongTypeResult));
  }

  /**
   * An unknown tool leaves the parameters as they are, for the SDK to refuse.
   */
  @Test
  void wrappedHandlerPassesUnknownToolThrough() {
    AtomicReference<Object> received = new AtomicReference<>();
    McpRequestHandler<String> handler = McpToolArgumentUtils.withNormalizedArguments(recording(received),
                                                                                     name -> Mono.empty());
    Map<String, Object> params = params(arguments(SUMMARY, "Meeting", SPACE_ID, null));

    handler.handle(null, params).block();

    assertSame(params, received.get());
  }

  /**
   * The session's {@code tools/call} handler is replaced by one that drops
   * the {@code null} optional arguments, resolving the tool on the server
   * obtained once, and the other handlers are kept.
   */
  @Test
  @SuppressWarnings("unchecked")
  void toolsCallHandlerIsWrappedInPlace() {
    AtomicReference<Object> received = new AtomicReference<>();
    McpRequestHandler<String> toolsList = (exchange, params) -> Mono.just("list");
    Map<String, McpRequestHandler<?>> handlers = new HashMap<>();
    handlers.put(McpSchema.METHOD_TOOLS_CALL, recording(received));
    handlers.put(McpSchema.METHOD_TOOLS_LIST, toolsList);
    McpAsyncServer server = mock(McpAsyncServer.class);
    when(server.listTools()).thenAnswer(invocation -> Flux.just(tool("other_tool"), tool(TOOL_NAME)));
    AtomicInteger serverLookups = new AtomicInteger();

    McpToolArgumentUtils.wrapToolsCallHandler(handlers, () -> {
      serverLookups.incrementAndGet();
      return server;
    });
    McpRequestHandler<String> toolsCall = (McpRequestHandler<String>) handlers.get(McpSchema.METHOD_TOOLS_CALL);
    toolsCall.handle(null, params(arguments(SUMMARY, "Meeting", SPACE_ID, null))).block();
    Map<String, Object> firstArguments = (Map<String, Object>) ((Map<String, Object>) received.get()).get("arguments");
    toolsCall.handle(null, params(arguments(SUMMARY, "Other", SPACE_ID, null))).block();

    assertSame(toolsList, handlers.get(McpSchema.METHOD_TOOLS_LIST));
    assertFalse(firstArguments.containsKey(SPACE_ID));
    assertEquals(1, serverLookups.get(), "The server must be looked up once, then kept");
  }

  /**
   * A string of digits sent for an {@code integer} argument becomes a number,
   * in a copy, the other arguments being kept.
   */
  @Test
  void wholeNumberStringForAnIntegerArgumentBecomesANumber() {
    Map<String, Object> arguments = arguments(SUMMARY, "Meeting", SPACE_ID, "12");

    Map<String, Object> coerced = McpToolArgumentUtils.coerceWholeNumberArguments(INPUT_SCHEMA, arguments);

    assertEquals(Map.of(SUMMARY, "Meeting", SPACE_ID, 12L), coerced);
    assertEquals("12", arguments.get(SPACE_ID));
  }

  /**
   * A string that is not a whole number, one too large for a {@link Long}, a
   * string of digits for a {@code string} argument and an undeclared argument
   * are all left as they are.
   */
  @Test
  void otherStringsAreLeftAsTheyAre() {
    Map<String, Object> notANumber = arguments(SUMMARY, "Meeting", SPACE_ID, "4a2");
    Map<String, Object> tooLarge = arguments(SUMMARY, "Meeting", SPACE_ID, "99999999999999999999");
    Map<String, Object> digitsForAString = arguments(SUMMARY, "123", UNKNOWN, "7");
    Map<String, Object> decimal = arguments(SUMMARY, "Meeting", SPACE_ID, "1.5");

    assertSame(notANumber, McpToolArgumentUtils.coerceWholeNumberArguments(INPUT_SCHEMA, notANumber));
    assertSame(tooLarge, McpToolArgumentUtils.coerceWholeNumberArguments(INPUT_SCHEMA, tooLarge));
    assertSame(digitsForAString, McpToolArgumentUtils.coerceWholeNumberArguments(INPUT_SCHEMA, digitsForAString));
    assertSame(decimal, McpToolArgumentUtils.coerceWholeNumberArguments(INPUT_SCHEMA, decimal));
  }

  /**
   * A {@code number} property takes a string of digits too, a negative one
   * included.
   */
  @Test
  void wholeNumberStringForANumberArgumentBecomesANumber() {
    Map<String, Object> schema = Map.of("type", "object", "properties", Map.of("offset", Map.of("type", "number")));
    Map<String, Object> arguments = new HashMap<>(Map.of("offset", "-3"));

    assertEquals(Map.of("offset", -3L), McpToolArgumentUtils.coerceWholeNumberArguments(schema, arguments));
  }

  /**
   * The wrapped handler resolves the tool for a string of digits, although no
   * argument is {@code null}, and hands over the number.
   */
  @Test
  @SuppressWarnings("unchecked")
  void wrappedHandlerReceivesWholeNumberStringAsANumber() {
    AtomicReference<Object> received = new AtomicReference<>();
    McpRequestHandler<String> handler = McpToolArgumentUtils.withNormalizedArguments(recording(received),
                                                                                     name -> Mono.just(tool(name)));
    handler.handle(null, params(arguments(SUMMARY, "Meeting", SPACE_ID, "42"))).block();

    Map<String, Object> receivedArguments = (Map<String, Object>) ((Map<String, Object>) received.get()).get("arguments");
    assertEquals(42L, receivedArguments.get(SPACE_ID));
    assertEquals("Meeting", receivedArguments.get(SUMMARY));
  }

  /**
   * Without a {@code tools/call} handler, nothing is added.
   */
  @Test
  void handlersWithoutToolsCallAreLeftUnchanged() {
    Map<String, McpRequestHandler<?>> handlers = new HashMap<>();

    McpToolArgumentUtils.wrapToolsCallHandler(handlers, () -> mock(McpAsyncServer.class));

    assertTrue(handlers.isEmpty());
  }

  /**
   * No delegate, no wrapper.
   */
  @Test
  void missingDelegateIsNotWrapped() {
    assertNull(McpToolArgumentUtils.withNormalizedArguments(null, name -> Mono.empty()));
  }

  /**
   * @param received where the handler records the parameters it receives
   * @return a handler recording its parameters and answering
   *         {@code "handled"}
   */
  private McpRequestHandler<String> recording(AtomicReference<Object> received) {
    return (exchange, params) -> {
      received.set(params);
      return Mono.just("handled");
    };
  }

  /**
   * @param name the tool name
   * @return a tool carrying {@link #INPUT_SCHEMA}
   */
  private McpSchema.Tool tool(String name) {
    return McpSchema.Tool.builder(name, INPUT_SCHEMA).build();
  }

  /**
   * @param arguments the tool arguments
   * @return raw {@code tools/call} parameters for {@link #TOOL_NAME}
   */
  private Map<String, Object> params(Map<String, Object> arguments) {
    Map<String, Object> params = new HashMap<>();
    params.put("name", TOOL_NAME);
    params.put("arguments", arguments);
    return params;
  }

  /**
   * @param name1  the first argument name
   * @param value1 the first argument value, may be {@code null}
   * @param name2  the second argument name
   * @param value2 the second argument value, may be {@code null}
   * @return a mutable map accepting {@code null} values
   */
  private Map<String, Object> arguments(String name1, Object value1, String name2, Object value2) {
    Map<String, Object> arguments = new HashMap<>();
    arguments.put(name1, value1);
    arguments.put(name2, value2);
    return arguments;
  }

}
