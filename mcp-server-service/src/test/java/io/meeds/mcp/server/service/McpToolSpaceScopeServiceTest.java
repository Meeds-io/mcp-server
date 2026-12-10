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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;

import io.meeds.mcp.server.constant.Origin;
import io.meeds.mcp.server.model.ActingIdentity;
import io.meeds.mcp.server.model.SpaceScopeDeclaration;
import io.meeds.mcp.server.model.SpaceScopeRefusedException;
import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.plugin.SpaceScopeResolver;
import io.meeds.mcp.server.util.McpToolUtils;

import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;

/**
 * Pins the space scope check: a call limited to one space reads that space and
 * nothing else, and a call that isn't limited is never looked at.
 */
class McpToolSpaceScopeServiceTest {

  private static final Long               SPACE_ID   = 12L;

  private static final ActingIdentity     SCOPED     = ActingIdentity.agent("agent-mail", "EMAIL_ASSISTANT", Origin.MENTION, SPACE_ID);

  private static final ActingIdentity     UNSCOPED   = ActingIdentity.person("john", Origin.CHAT);

  private static final ActingIdentity     PROPOSAL   = ActingIdentity.agent("agent-mail", "EMAIL_ASSISTANT", Origin.PROPOSAL, SPACE_ID);

  private static final String             NODE_ID    = "0123456789abcdef0123456789abcdef";

  private static final String             OTHER_NODE_ID = "fedcba9876543210fedcba9876543210";

  private static final String             SPACE_WRITE_INPUT = "{\"space_id\":12,\"html_content\":\"hi\"}";

  private final List<SpaceScopeResolver>   resolvers  = new ArrayList<>();

  private McpToolSpaceScopeService         service;

  /**
   * Builds the service over a resolver list each test fills.
   */
  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    ObjectProvider<SpaceScopeResolver> provider = mock(ObjectProvider.class);
    lenient().when(provider.orderedStream()).thenAnswer(invocation -> resolvers.stream());
    service = new McpToolSpaceScopeService(provider);
  }

  /**
   * A call that isn't limited gets its input back untouched, the same string,
   * whatever the tool declares or the input holds. Mutant: the early return
   * removed, which refuses the undeclared tool.
   */
  @Test
  void unscopedCallIsUntouched() {
    String input = "{\"space_id\":99,\"space_id\":98,\"anything\":true}";
    SimpleToolDefinition write = definition("delete_space", false, null);

    assertThat(service.enforce("delete_space", write, input, UNSCOPED)).isSameAs(input);
    assertThat(service.enforce("delete_space", null, input, null)).isSameAs(input);
    assertThat(service.enforce("get_activities", spaceRead("use_scope"), "garbage", UNSCOPED)).isSameAs("garbage");
  }

  /**
   * Under a space scope, a tool with no declaration is refused, and the refusal
   * names the space. Mutant: an undeclared tool let through.
   */
  @Test
  void undeclaredToolIsRefused() {
    assertRefused(() -> service.enforce("list_my_favorites", definition("list_my_favorites", true, null), "{}", SCOPED),
                  "isn't available");
    assertRefused(() -> service.enforce("unknown", null, "{}", SCOPED), "isn't available");
  }

  /**
   * A run answering in a space never writes, whatever the write declares: an
   * origin of {@link ActingIdentity#READ_SCOPED_ORIGINS}, or a chat limited to
   * a space, is refused a write declared in its very space; a tool with no
   * read-only hint counts as a write. Mutant: the origin check removed, which
   * runs the declared write.
   */
  @Test
  void writeOfARunThatIsntAnApprovedProposalIsRefusedEvenWhenDeclared() {
    SimpleToolDefinition noHint = new SimpleToolDefinition("create_activity", "t", "d", "{}", true, false, null);
    noHint.setSpaceScope(spaceWriteDeclaration());

    for (Origin origin : Origin.values()) {
      if (origin == Origin.PROPOSAL) {
        continue;
      }
      ActingIdentity run = ActingIdentity.agent("agent-mail", "EMAIL_ASSISTANT", origin, SPACE_ID);
      assertRefused(() -> service.enforce("create_activity", spaceWrite(), SPACE_WRITE_INPUT, run), "isn't available");
      assertRefused(() -> service.enforce("create_activity", noHint, SPACE_WRITE_INPUT, run), "isn't available");
    }
    assertRefused(() -> service.enforce("create_activity",
                                        spaceWrite(),
                                        SPACE_WRITE_INPUT,
                                        ActingIdentity.person("john", Origin.CHAT, SPACE_ID)),
                  "isn't available");
  }

  /**
   * An approved proposal runs a write declared with a space argument when
   * that argument is the call's space, its arguments as sent. Mutant: every
   * write refused under a space scope.
   */
  @Test
  void declaredWriteOfAnApprovedProposalRunsInItsSpace() {
    assertThat(service.enforce("create_activity", spaceWrite(), SPACE_WRITE_INPUT, PROPOSAL)).isSameAs(SPACE_WRITE_INPUT);
    assertThat(service.enforce("create_activity", spaceWrite(), "{\"space_id\":\"12\"}", PROPOSAL)).isEqualTo("{\"space_id\":\"12\"}");
  }

  /**
   * An approved proposal's write in another space is refused, and so is an
   * argument the declaration doesn't accept. Mutant: the space equality
   * removed.
   */
  @Test
  void declaredWriteOfAnApprovedProposalOutsideItsSpaceIsRefused() {
    assertRefused(() -> service.enforce("create_activity", spaceWrite(), "{\"space_id\":13,\"html_content\":\"hi\"}", PROPOSAL),
                  "space_id 12");
    assertRefused(() -> service.enforce("create_activity", spaceWrite(), "{\"space_id\":12,\"target_space_id\":13}", PROPOSAL),
                  "'target_space_id' isn't one of them");
  }

  /**
   * An approved proposal's write that declares no space scope, or one that
   * names no place (the directory kind), is refused. Mutant: the write's
   * well-formedness reduced to the reads' one, which runs the unscoped write.
   */
  @Test
  void undeclaredOrPlacelessWriteOfAnApprovedProposalIsRefused() {
    SimpleToolDefinition undeclared = definition("delete_space", false, null);
    SimpleToolDefinition placeless = definition("send_email",
                                                false,
                                                new SpaceScopeDeclaration(null, null, null, null, true, List.of("to"), null, false, null, null));

    assertRefused(() -> service.enforce("delete_space", undeclared, "{\"space_id\":12}", PROPOSAL), "isn't available");
    assertRefused(() -> service.enforce("send_email", placeless, "{\"to\":\"x\"}", PROPOSAL), "isn't available");
  }

  /**
   * {@code when_absent} is for reads only: a write declaring it, whatever its
   * value, is malformed and refused, even with its space given; and a write's
   * absent or null space is refused, never filled in. Mutants: the
   * {@code when_absent} clause of the write's well-formedness removed, which
   * runs the first calls; the fill applied to writes, which then fills the
   * absent space (reachable only once the first mutant is applied too).
   */
  @Test
  void whenAbsentIsForReadsOnlyAndAWritesAbsentSpaceIsRefused() {
    for (String whenAbsent : List.of("use_scope", "refuse")) {
      SimpleToolDefinition write = definition("create_activity", false, spaceDeclaration(whenAbsent));
      assertRefused(() -> service.enforce("create_activity", write, "{\"space_id\":12}", PROPOSAL), "isn't available");
      assertRefused(() -> service.enforce("create_activity", write, "{}", PROPOSAL), "space with id 12");
    }
    assertRefused(() -> service.enforce("create_activity", spaceWrite(), "{\"html_content\":\"hi\"}", PROPOSAL), "no space_id");
    assertRefused(() -> service.enforce("create_activity", spaceWrite(), "{\"space_id\":null}", PROPOSAL), "no space_id");
  }

  /**
   * An approved proposal's write by id runs when its resolver puts the object
   * in the call's space, and gets one refusal whether the object is elsewhere
   * or missing. Mutant: the resolver's answer compared inverted.
   */
  @Test
  void objectWriteOfAnApprovedProposalIsResolvedLikeARead() {
    SpaceScopeResolver resolver = resolver("activity");
    when(resolver.spaceOf("7")).thenReturn(SPACE_ID);
    when(resolver.spaceOf("8")).thenReturn(13L);
    when(resolver.spaceOf("9")).thenReturn(null);
    SimpleToolDefinition comment = definition("create_activity_comment",
                                              false,
                                              new SpaceScopeDeclaration(null, null, "activity_id", "activity", false, List.of("comment"), null, false, null, null));
    String input = "{\"activity_id\":7,\"comment\":\"hi\"}";

    assertThat(service.enforce("create_activity_comment", comment, input, PROPOSAL)).isSameAs(input);
    String elsewhere = refusal(() -> service.enforce("create_activity_comment", comment, "{\"activity_id\":8}", PROPOSAL));
    String missing = refusal(() -> service.enforce("create_activity_comment", comment, "{\"activity_id\":9}", PROPOSAL));
    assertThat(elsewhere).isEqualTo(missing.replace("activity_id 9", "activity_id 8")).contains("space with id 12");
  }

  /**
   * Whether a person may have a write on an object made for them is the
   * object's resolver's answer for that person and that object, read from the
   * arguments as the space scope reads them; anything but a "yes" is a no: a
   * resolver that doesn't tell or fails, no single resolver, no or a badly
   * written id, unreadable arguments, no person, a declaration that isn't of
   * the object kind. The resolver answers yes for any other object and person,
   * so each "no" is {@code mayEdit}'s own. Mutants: the answer not compared to
   * true, the person or the id not passed, a failure read as yes, the blank
   * person, the object-kind or the id guard removed.
   */
  @Test
  void mayEditIsTheResolversAnswerForThePersonAndTheObject() {
    SpaceScopeResolver resolver = resolver("event");
    lenient().when(resolver.canEdit(any(), any())).thenReturn(true);
    when(resolver.canEdit("7", "anna")).thenReturn(true);
    when(resolver.canEdit("7", "paul")).thenReturn(false);
    when(resolver.canEdit("8", "anna")).thenReturn(null);
    when(resolver.canEdit("9", "anna")).thenThrow(new IllegalStateException("boom"));
    SimpleToolDefinition update = definition("update_agenda_event",
                                             false,
                                             new SpaceScopeDeclaration(null, null, "event_id", "event", false, List.of("title"), null, false, null, "editor"));

    assertThat(service.mayEdit(update, "{\"event_id\":7,\"title\":\"x\"}", "anna")).isTrue();
    assertThat(service.mayEdit(update, "{\"event_id\":\"7\"}", "anna")).isTrue();
    assertThat(service.mayEdit(update, "{\"event_id\":7}", "paul")).isFalse();
    assertThat(service.mayEdit(update, "{\"event_id\":8}", "anna")).as("a resolver that doesn't tell").isFalse();
    assertThat(service.mayEdit(update, "{\"event_id\":9}", "anna")).as("a failing resolver").isFalse();
    assertThat(service.mayEdit(update, "{\"event_id\":0}", "anna")).isFalse();
    assertThat(service.mayEdit(update, "{\"title\":\"x\"}", "anna")).isFalse();
    assertThat(service.mayEdit(update, "not json", "anna")).isFalse();
    assertThat(service.mayEdit(update, "{\"event_id\":7}", " ")).isFalse();
    assertThat(service.mayEdit(spaceWrite(), SPACE_WRITE_INPUT, "anna")).isFalse();
    SimpleToolDefinition notObjectKind = definition("update_agenda_event",
                                                    false,
                                                    new SpaceScopeDeclaration("space_id", null, "event_id", "event", false, List.of("title"), null, false, null, "editor"));
    assertThat(service.mayEdit(notObjectKind, "{\"space_id\":12,\"event_id\":7}", "anna")).as("a declaration that isn't of the object kind").isFalse();
    assertThat(service.mayEdit(null, "{\"event_id\":7}", "anna")).isFalse();
    resolver("event");
    assertThat(service.mayEdit(update, "{\"event_id\":7}", "anna")).as("two resolvers of one name").isFalse();
  }

  /**
   * A resolver that only tells an object's space, as an add-on's that
   * predates {@code canEdit} does, answers no for every person, and so does
   * {@code mayEdit} through it. Mutant: the default answering
   * {@code Boolean.TRUE}, which would let an {@code editor} write run for anyone.
   */
  @Test
  void aResolverThatDoesNotTellAnswersNo() {
    SpaceScopeResolver spaceOnly = new SpaceScopeResolver() {
      @Override
      public String getName() {
        return "event";
      }

      @Override
      public Long spaceOf(String objectId) {
        return SPACE_ID;
      }
    };
    resolvers.add(spaceOnly);
    SimpleToolDefinition update = definition("update_agenda_event",
                                             false,
                                             new SpaceScopeDeclaration(null, null, "event_id", "event", false, List.of("title"), null, false, null, "editor"));

    assertThat(spaceOnly.canEdit("7", "anna")).isFalse();
    assertThat(service.mayEdit(update, "{\"event_id\":7}", "anna")).isFalse();
  }

  /**
   * A declaration that isn't exactly one kind is refused. Mutant: the
   * well-formedness check removed, which runs the unscoped branch.
   */
  @Test
  void malformedDeclarationIsRefused() {
    SpaceScopeDeclaration both = spaceDeclaration("use_scope");
    both.setUnscoped(true);
    SpaceScopeDeclaration objectWithoutResolver = new SpaceScopeDeclaration(null, null, "activity_id", null, false, null, null, false, null, null);

    assertRefused(() -> service.enforce("t", definition("t", true, both), "{\"space_id\":12}", SCOPED), "isn't available");
    assertRefused(() -> service.enforce("t", definition("t", true, objectWithoutResolver), "{\"activity_id\":1}", SCOPED),
                  "isn't available");
    assertRefused(() -> service.enforce("t", definition("t", true, new SpaceScopeDeclaration()), "{}", SCOPED), "isn't available");
  }

  /**
   * The space argument equal to the call's space runs as sent, as a number or
   * a decimal string. Mutant: the equality inverted.
   */
  @Test
  void sameSpaceRuns() {
    String input = "{\"space_id\":12,\"offset\":0}";

    assertThat(service.enforce("get_activities", spaceRead("use_scope"), input, SCOPED)).isSameAs(input);
    assertThat(service.enforce("get_activities", spaceRead("refuse"), "{\"space_id\":\"12\"}", SCOPED)).isEqualTo("{\"space_id\":\"12\"}");
  }

  /**
   * Another space, zero (which every tool reads as "all spaces"), a negative
   * id, a float, a signed or padded string and a non-id value are refused,
   * and the refusal tells the model which space id to use. Mutants: the
   * equality removed; the strict id reading relaxed.
   */
  @Test
  void anotherSpaceIsRefused() {
    for (String value : List.of("13", "0", "-12", "12.0", "1.2e1", "\"+12\"", "\"012\"", "\" 12\"", "true", "[12]", "{\"id\":12}")) {
      assertRefused(() -> service.enforce("get_activities", spaceRead("use_scope"), "{\"space_id\":" + value + "}", SCOPED),
                    "space_id 12");
    }
  }

  /**
   * An absent or null space argument is filled with the call's space when
   * the tool says {@code use_scope}, the other arguments kept. Mutant: the
   * fill removed, which passes the absent space through.
   */
  @Test
  void absentSpaceIsFilledWithUseScope() {
    assertThat(service.enforce("get_activities", spaceRead("use_scope"), "{\"offset\":5}", SCOPED)).isEqualTo("{\"offset\":5,\"space_id\":12}");
    assertThat(service.enforce("get_activities", spaceRead("use_scope"), "{\"space_id\":null}", SCOPED)).isEqualTo("{\"space_id\":12}");
    assertThat(service.enforce("get_activities", spaceRead("use_scope"), "", SCOPED)).isEqualTo("{\"space_id\":12}");
    assertThat(service.enforce("get_activities", spaceRead("use_scope"), null, SCOPED)).isEqualTo("{\"space_id\":12}");
  }

  /**
   * An absent space argument is refused when the tool says anything but
   * {@code use_scope}, or nothing. Mutant: the fill applied whatever the
   * declaration says.
   */
  @Test
  void absentSpaceIsRefusedOtherwise() {
    assertRefused(() -> service.enforce("get_activities", spaceRead("refuse"), "{}", SCOPED), "space_id 12");
    assertRefused(() -> service.enforce("get_activities", spaceRead(null), "{\"space_id\":null}", SCOPED), "space_id 12");
    assertRefused(() -> service.enforce("get_activities", spaceRead("USE_SCOPE"), "{}", SCOPED), "space_id 12");
  }

  /**
   * Only the declared arguments are accepted: an extra one, another spelling
   * of an accepted one (which the server reads as the same argument) and a
   * duplicated key are refused. Mutants: the name check removed; duplicate
   * detection off.
   */
  @Test
  void extraArgumentsAreRefused() {
    assertRefused(() -> service.enforce("get_activities", spaceRead("use_scope"), "{\"space_id\":12,\"stream\":\"all\"}", SCOPED),
                  "'stream' isn't one of them");
    assertRefused(() -> service.enforce("get_activities", spaceRead("use_scope"), "{\"space_id\":12,\"spaceId\":13}", SCOPED),
                  "'spaceId' isn't one of them");
    assertRefused(() -> service.enforce("get_activities", spaceRead("use_scope"), "{\"space_id\":12,\"space_id\":13}", SCOPED),
                  "distinct keys");
    assertRefused(() -> service.enforce("get_activities", spaceRead("use_scope"), "[12]", SCOPED), "distinct keys");
    assertRefused(() -> service.enforce("get_activities", spaceRead("use_scope"), "{not json", SCOPED), "distinct keys");
  }

  /**
   * A false-only argument may be false, null or absent, nothing else. Mutant:
   * the false-only check removed.
   */
  @Test
  void falseOnlyArgumentIsEnforced() {
    SimpleToolDefinition search = definition("search_activities",
                                             true,
                                             new SpaceScopeDeclaration("space_id",
                                                                      "use_scope",
                                                                      null,
                                                                      null,
                                                                      false,
                                                                      List.of("query"),
                                                                      List.of("is_favorite"),
                                                                      false,
                                                                      null,
                                                                      null));

    assertThat(service.enforce("search_activities", search, "{\"space_id\":12,\"is_favorite\":false}", SCOPED)).contains("false");
    assertThat(service.enforce("search_activities", search, "{\"space_id\":12,\"is_favorite\":null}", SCOPED)).contains("null");
    for (String value : List.of("true", "\"false\"", "0", "\"true\"")) {
      assertRefused(() -> service.enforce("search_activities", search, "{\"space_id\":12,\"is_favorite\":" + value + "}", SCOPED),
                    "'is_favorite' false or absent");
    }
  }

  /**
   * An unscoped declaration (the user directory) checks the argument names
   * only. Mutant: the name check skipped for that kind.
   */
  @Test
  void unscopedDeclarationChecksNamesOnly() {
    SimpleToolDefinition directory = definition("search_users",
                                                true,
                                                new SpaceScopeDeclaration(null, null, null, null, true, List.of("query", "limit"), null, false, null, null));
    String input = "{\"query\":\"mary\",\"limit\":5}";

    assertThat(service.enforce("search_users", directory, input, SCOPED)).isSameAs(input);
    assertRefused(() -> service.enforce("search_users", directory, "{\"query\":\"mary\",\"space_id\":13}", SCOPED),
                  "'space_id' isn't one of them");
  }

  /**
   * A read by id runs when its resolver puts the object in the call's space,
   * the id given as a number or a decimal string. Mutant: the resolver's
   * answer compared inverted.
   */
  @Test
  void objectInTheSpaceRuns() {
    SpaceScopeResolver resolver = resolver("activity");
    when(resolver.spaceOf("7")).thenReturn(SPACE_ID);
    String input = "{\"activity_id\":7,\"limit\":3}";

    assertThat(service.enforce("get_activity_comments", objectRead(), input, SCOPED)).isSameAs(input);
    assertThat(service.enforce("get_activity_comments", objectRead(), "{\"activity_id\":\"7\"}", SCOPED)).isEqualTo("{\"activity_id\":\"7\"}");
  }

  /**
   * An object in another space, an object of no space (missing), a resolver
   * that throws and an absent id all get the same refusal, which doesn't tell
   * them apart. Mutants: the comparison removed; the exception let through.
   */
  @Test
  void objectElsewhereMissingOrFailingIsRefusedTheSameWay() {
    SpaceScopeResolver resolver = resolver("activity");
    when(resolver.spaceOf("7")).thenReturn(13L);
    when(resolver.spaceOf("8")).thenReturn(null);
    when(resolver.spaceOf("9")).thenThrow(new IllegalStateException("database down"));

    String elsewhere = refusal(() -> service.enforce("get_activity", objectRead(), "{\"activity_id\":7}", SCOPED));
    String missing = refusal(() -> service.enforce("get_activity", objectRead(), "{\"activity_id\":8}", SCOPED));
    String failing = refusal(() -> service.enforce("get_activity", objectRead(), "{\"activity_id\":9}", SCOPED));

    assertThat(elsewhere).isEqualTo(missing.replace("activity_id 8", "activity_id 7"));
    assertThat(failing).isEqualTo(missing.replace("activity_id 8", "activity_id 9"));
    assertThat(missing).contains("space with id 12").doesNotContain("database down");
  }

  /**
   * An absent object argument, or one that isn't an id, is refused without
   * asking the resolver, even one that would answer the call's space for
   * anything. Mutant: the id check removed, which asks the resolver.
   */
  @Test
  void objectArgumentThatIsNoIdIsRefusedWithoutAskingTheResolver() {
    SpaceScopeResolver resolver = resolver("activity");
    lenient().when(resolver.spaceOf(anyString())).thenReturn(SPACE_ID);

    for (String input : List.of("{}", "{\"activity_id\":null}", "{\"activity_id\":\"07\"}", "{\"activity_id\":7.5}", "{\"activity_id\":\"7 \"}")) {
      assertRefused(() -> service.enforce("get_activity", objectRead(), input, SCOPED), "can only reach an item");
    }
    verify(resolver, never()).spaceOf(anyString());
  }

  /**
   * A JSON integer that is zero or negative is no id, as its string form
   * isn't: an object argument holding one is refused without asking the
   * resolver, even one that would answer the call's space for anything, and
   * a space argument holding one is refused; a positive integer and a
   * canonical decimal string still run, and a hex32 id is read as before.
   * Mutant: the sign check on the integer removed, which hands 0, -7 and
   * the smallest long to the resolver.
   */
  @Test
  void zeroOrNegativeIntegerIdIsRefusedBeforeAnyResolver() {
    SpaceScopeResolver activity = resolver("activity");
    lenient().when(activity.spaceOf(anyString())).thenReturn(SPACE_ID);
    SpaceScopeResolver document = resolver("document");
    lenient().when(document.spaceOf(anyString())).thenReturn(SPACE_ID);
    SimpleToolDefinition numeric = definition("get_document_by_id", true, hexDeclaration("numeric"));

    for (String value : List.of("0", "-7", String.valueOf(Long.MIN_VALUE))) {
      assertRefused(() -> service.enforce("get_activity", objectRead(), "{\"activity_id\":" + value + "}", SCOPED), "can only reach an item");
      assertRefused(() -> service.enforce("get_document_by_id", numeric, "{\"node_id\":" + value + "}", SCOPED), "can only reach an item");
      assertRefused(() -> service.enforce("get_activities", spaceRead("use_scope"), "{\"space_id\":" + value + "}", SCOPED), "space_id 12");
      assertRefused(() -> service.enforce("create_activity", spaceWrite(), "{\"space_id\":" + value + ",\"html_content\":\"hi\"}", PROPOSAL),
                    "space_id 12");
    }
    verify(activity, never()).spaceOf(anyString());
    verify(document, never()).spaceOf(anyString());

    String positive = "{\"activity_id\":7}";
    String canonical = "{\"activity_id\":\"7\"}";
    assertThat(service.enforce("get_activity", objectRead(), positive, SCOPED)).isSameAs(positive);
    assertThat(service.enforce("get_activity", objectRead(), canonical, SCOPED)).isEqualTo(canonical);
    assertThat(service.enforce("get_activities", spaceRead("use_scope"), "{\"space_id\":12}", SCOPED)).isEqualTo("{\"space_id\":12}");
    assertThat(service.enforce("get_activities", spaceRead("use_scope"), "{\"space_id\":\"12\"}", SCOPED)).isEqualTo("{\"space_id\":\"12\"}");
    String hex = "{\"node_id\":\"" + NODE_ID + "\"}";
    assertThat(service.enforce("get_document_by_id", hexRead(), hex, SCOPED)).isSameAs(hex);
    verify(activity, times(2)).spaceOf("7");
    verify(document).spaceOf(NODE_ID);
  }

  /**
   * A by-id tool whose resolver no add-on provides, or two provide under one
   * name, is refused without asking any of them. Mutant: the first resolver
   * of the name taken.
   */
  @Test
  void absentOrAmbiguousResolverIsRefused() {
    assertRefused(() -> service.enforce("get_activity", objectRead(), "{\"activity_id\":7}", SCOPED), "isn't available");

    SpaceScopeResolver first = resolver("activity");
    SpaceScopeResolver second = resolver("activity");
    lenient().when(first.spaceOf(anyString())).thenReturn(SPACE_ID);
    lenient().when(second.spaceOf(anyString())).thenReturn(SPACE_ID);
    assertRefused(() -> service.enforce("get_activity", objectRead(), "{\"activity_id\":7}", SCOPED), "isn't available");
    verify(first, never()).spaceOf(anyString());
    verify(second, never()).spaceOf(anyString());
  }

  /**
   * @param toolName the tool name
   * @param readOnly the read-only hint
   * @param scope    the space scope, may be null
   * @return a tool definition
   */
  private static SimpleToolDefinition definition(String toolName, boolean readOnly, SpaceScopeDeclaration scope) {
    SimpleToolDefinition definition = new SimpleToolDefinition(toolName,
                                                               "title",
                                                               "description",
                                                               "{}",
                                                               !readOnly,
                                                               false,
                                                               new ToolAnnotations("title", readOnly, false, true, false, null));
    definition.setSpaceScope(scope);
    return definition;
  }

  /**
   * @param whenAbsent the {@code when_absent} value
   * @return a space read declaration on {@code space_id} with offset and limit
   */
  private static SpaceScopeDeclaration spaceDeclaration(String whenAbsent) {
    return new SpaceScopeDeclaration("space_id", whenAbsent, null, null, false, List.of("offset", "limit"), null, false, null, null);
  }

  /**
   * @return a write declaration on {@code space_id}, with no
   *         {@code when_absent}, accepting {@code html_content}
   */
  private static SpaceScopeDeclaration spaceWriteDeclaration() {
    return new SpaceScopeDeclaration("space_id", null, null, null, false, List.of("html_content"), null, false, null, null);
  }

  /**
   * @return a write tool declaring {@link #spaceWriteDeclaration()}
   */
  private static SimpleToolDefinition spaceWrite() {
    return definition("create_activity", false, spaceWriteDeclaration());
  }

  /**
   * @param whenAbsent the {@code when_absent} value
   * @return a read-only space tool
   */
  private static SimpleToolDefinition spaceRead(String whenAbsent) {
    return definition("get_activities", true, spaceDeclaration(whenAbsent));
  }

  /**
   * @param idFormat the {@code id_format} value
   * @return an object declaration on {@code node_id} resolved by
   *         {@code document}
   */
  private static SpaceScopeDeclaration hexDeclaration(String idFormat) {
    return new SpaceScopeDeclaration(null, null, "node_id", "document", false, null, null, false, idFormat, null);
  }

  /**
   * @return an object declaration on {@code conversation_id} resolved by
   *         {@code chat_room}, whose id is a Matrix room id
   */
  private static SpaceScopeDeclaration roomDeclaration() {
    return new SpaceScopeDeclaration(null, null, "conversation_id", "chat_room", false, List.of("limit"), null, false, "matrix_room", null);
  }

  /**
   * @return a read-only by-id tool whose id is a hexadecimal node id
   */
  /**
   * @return the space scope of a write reaching a person by username
   */
  private static SpaceScopeDeclaration memberDeclaration() {
    return new SpaceScopeDeclaration(null, null, "username", "space_member", false, List.of("text"), null, false, "username", "member");
  }

  private static SimpleToolDefinition hexRead() {
    return definition("get_document_by_id", true, hexDeclaration("hex32"));
  }

  /**
   * @return a read-only by-id tool resolved by {@code activity}
   */
  private static SimpleToolDefinition objectRead() {
    return definition("get_activity",
                      true,
                      new SpaceScopeDeclaration(null, null, "activity_id", "activity", false, List.of("offset", "limit"), null, false, null, null));
  }

  /**
   * The {@code id_format} is read from the tool definitions file by the
   * production parser, defaults to a decimal id,
   * and is well formed only on an object declaration, with a known value.
   * Mutants: the property name changed; the kind check removed (a space
   * declaration carrying one is accepted); the value check removed (an unknown
   * format is accepted).
   */
  @Test
  void idFormatIsParsedAndValidatedOnObjectDeclarationsOnly(@TempDir Path tmp) throws Exception {
    Path file = tmp.resolve("ai-tool-definitions.json");
    Files.writeString(file, """
        { "tools": [
          { "name": "hex_tool", "input_schema": {},
            "space_scope": { "object_arg": "node_id", "resolver": "document", "id_format": "hex32" } },
          { "name": "default_tool", "input_schema": {},
            "space_scope": { "object_arg": "node_id", "resolver": "document" } } ] }
        """, StandardCharsets.UTF_8);
    List<SimpleToolDefinition> tools = McpToolUtils.parseToolDefinitions(file.toUri().toURL());
    SpaceScopeDeclaration parsed = tools.get(0).getSpaceScope();
    SpaceScopeDeclaration byDefault = tools.get(1).getSpaceScope();

    assertThat(parsed.getIdFormat()).isEqualTo("hex32");
    assertThat(parsed.isHexId()).isTrue();
    assertThat(parsed.isWellFormedFor(false)).isTrue();
    assertThat(parsed.isWellFormedFor(true)).isTrue();
    assertThat(byDefault.getIdFormat()).isNull();
    assertThat(byDefault.isHexId()).isFalse();
    assertThat(byDefault.isWellFormedFor(false)).isTrue();
    assertThat(hexDeclaration("numeric").isWellFormedFor(false)).isTrue();
    assertThat(hexDeclaration("numeric").isHexId()).isFalse();
    assertThat(hexDeclaration("HEX32").isWellFormedFor(false)).isFalse();
    assertThat(hexDeclaration("hex").isWellFormedFor(false)).isFalse();
    assertThat(hexDeclaration("").isWellFormedFor(false)).isFalse();
    assertThat(hexDeclaration("username").isWellFormedFor(true)).isTrue();
    assertThat(hexDeclaration("username").isUsernameId()).isTrue();
    assertThat(hexDeclaration("USERNAME").isWellFormedFor(true)).isFalse();
    assertThat(new SpaceScopeDeclaration("space_id", null, null, null, false, null, null, false, "username", null).isWellFormedFor(false))
                                                                                                                                  .isFalse();

    SpaceScopeDeclaration onSpace = spaceDeclaration("use_scope");
    onSpace.setIdFormat("hex32");
    SpaceScopeDeclaration onUnscoped = new SpaceScopeDeclaration(null, null, null, null, true, null, null, false, "numeric", null);
    assertThat(onSpace.isWellFormedFor(false)).isFalse();
    assertThat(onUnscoped.isWellFormedFor(false)).isFalse();
    assertRefused(() -> service.enforce("t", definition("t", true, onSpace), "{\"space_id\":12}", SCOPED), "isn't available");
    assertRefused(() -> service.enforce("t", definition("t", true, hexDeclaration("hex3")), "{\"node_id\":\"" + NODE_ID + "\"}", SCOPED),
                  "isn't available");
  }

  /**
   * {@code space_admin} is parsed on a read declaration as on a write, the
   * declaration stays well formed, and the call is limited as without the
   * flag: its own space runs, another is refused, an absent space is filled.
   * The server enforces nothing more for it; the caller reads it. Mutants:
   * the flag unread from the file; a flagged read made malformed or refused.
   *
   * @param tmp a temporary folder
   */
  @Test
  void spaceAdminReadIsParsedAndLimitedAsAnyRead(@TempDir Path tmp) throws Exception {
    Path file = tmp.resolve("ai-tool-definitions.json");
    Files.writeString(file, """
        { "tools": [
          { "name": "list_space_join_requests", "input_schema": {},
            "annotations": { "readOnlyHint": true },
            "space_scope": { "space_arg": "space_id", "when_absent": "use_scope",
                             "allowed_args": ["offset", "limit"], "space_admin": true } } ] }
        """, StandardCharsets.UTF_8);
    SimpleToolDefinition read = McpToolUtils.parseToolDefinitions(file.toUri().toURL()).get(0);

    assertThat(McpToolSpaceScopeService.isReadTool(read)).isTrue();
    assertThat(read.getSpaceScope().isSpaceAdmin()).isTrue();
    assertThat(read.getSpaceScope().isWellFormedFor(false)).isTrue();
    String input = "{\"space_id\":12,\"offset\":0}";
    assertThat(service.enforce("list_space_join_requests", read, input, SCOPED)).isSameAs(input);
    assertThat(service.enforce("list_space_join_requests", read, "{}", SCOPED)).isEqualTo("{\"space_id\":12}");
    assertRefused(() -> service.enforce("list_space_join_requests", read, "{\"space_id\":13}", SCOPED), "space_id 12");
  }

  /**
   * {@code matrix_room} is a known id format on an object declaration only:
   * well formed there, for a read or a write, and malformed on a space
   * declaration or written in another case. Mutants: the value missing from
   * the known formats; the kind check removed.
   */
  @Test
  void matrixRoomIdFormatIsWellFormedOnObjectDeclarationsOnly() {
    SpaceScopeDeclaration room = roomDeclaration();
    assertThat(room.isMatrixRoomId()).isTrue();
    assertThat(room.isHexId()).isFalse();
    assertThat(room.isWellFormedFor(false)).isTrue();
    assertThat(room.isWellFormedFor(true)).isTrue();
    assertThat(hexDeclaration("MATRIX_ROOM").isWellFormedFor(false)).isFalse();
    assertThat(hexDeclaration("hex32").isMatrixRoomId()).isFalse();

    SpaceScopeDeclaration onSpace = spaceDeclaration("use_scope");
    onSpace.setIdFormat("matrix_room");
    assertThat(onSpace.isWellFormedFor(false)).isFalse();
  }

  /**
   * A Matrix room id runs in both of its stored shapes, the local part alone
   * and with its server name and port, when the resolver puts the room in the
   * call's space; the resolver gets the id exactly as sent. A value that isn't
   * a room id is refused without asking the resolver: no {@code !}, an empty
   * local part, a space, a slash, a number, an empty server name, a port of
   * six digits. Mutants: the format check removed; the id rewritten before
   * the resolver; the {@code !} or the server part's shape loosened.
   */
  @Test
  void matrixRoomObjectRunsInBothShapesAndRefusesAnythingElse() {
    SpaceScopeResolver resolver = resolver("chat_room");
    // two different rooms, so a resolver given a rewritten id finds nothing
    when(resolver.spaceOf("!abc")).thenReturn(SPACE_ID);
    when(resolver.spaceOf("!xyz:matrix.exo.com:8448")).thenReturn(SPACE_ID);
    when(resolver.spaceOf("!other:matrix.exo.com")).thenReturn(13L);
    SimpleToolDefinition read = definition("get_chat_messages", true, roomDeclaration());

    String local = "{\"conversation_id\":\"!abc\"}";
    String full = "{\"conversation_id\":\"!xyz:matrix.exo.com:8448\"}";
    assertThat(service.enforce("get_chat_messages", read, local, SCOPED)).isSameAs(local);
    assertThat(service.enforce("get_chat_messages", read, full, SCOPED)).isSameAs(full);
    verify(resolver).spaceOf("!xyz:matrix.exo.com:8448");
    assertThat(refusal(() -> service.enforce("get_chat_messages", read, "{\"conversation_id\":\"!other:matrix.exo.com\"}", SCOPED)))
                                                                                                                                  .contains("space with id 12");

    List<String> notRoomIds = List.of("abc", "!", "!a b", "!a/b", "!abc:", "!abc:matrix.exo.com:123456", " !abc", "!abc:matrix.exo.com:84x8");
    for (String value : notRoomIds) {
      assertRefused(() -> service.enforce("get_chat_messages", read, "{\"conversation_id\":\"" + value + "\"}", SCOPED), "isn't one of them");
      verify(resolver, never()).spaceOf(value);
    }
    assertRefused(() -> service.enforce("get_chat_messages", read, "{\"conversation_id\":12}", SCOPED), "isn't one of them");
    verify(resolver, never()).spaceOf("12");
  }

  /**
   * A person, named by username, is in no single space: the call runs when the
   * resolver says the person is in the call's space, the resolver asked with
   * the username exactly as sent and the call's space; a person elsewhere, a
   * resolver that fails and a value that is no username are refused, the last
   * without asking the resolver (EXO-97175).
   * Mutants: isInSpace not asked when spaceOf answers null, asked with another
   * space, its failure read as yes, the username format not checked.
   */
  @Test
  void personRunsWhenTheResolverSaysTheyAreInTheCallsSpace() {
    SpaceScopeResolver resolver = resolver("space_member");
    // a mock answers 0 for a Long: a resolver of people answers null, as SpaceMemberSpaceScopeResolver does
    lenient().when(resolver.spaceOf(org.mockito.ArgumentMatchers.anyString())).thenReturn(null);
    when(resolver.isInSpace("mary.o-brien", SPACE_ID)).thenReturn(true);
    when(resolver.isInSpace("zoe", SPACE_ID)).thenReturn(false);
    when(resolver.isInSpace("boom", SPACE_ID)).thenThrow(new IllegalStateException("unreadable"));
    SimpleToolDefinition write = definition("send_direct_message", false, memberDeclaration());

    String member = "{\"username\":\"mary.o-brien\",\"text\":\"hi\"}";
    assertThat(service.enforce("send_direct_message", write, member, PROPOSAL)).isSameAs(member);
    assertRefused(() -> service.enforce("send_direct_message", write, "{\"username\":\"zoe\",\"text\":\"hi\"}", PROPOSAL),
                  "isn't one of them");
    assertRefused(() -> service.enforce("send_direct_message", write, "{\"username\":\"boom\",\"text\":\"hi\"}", PROPOSAL),
                  "isn't one of them");

    List<String> notUsernames = List.of("", "mary o", "mary/o", "mary;o", "a".repeat(101));
    for (String value : notUsernames) {
      assertRefused(() -> service.enforce("send_direct_message", write, "{\"username\":\"" + value + "\"}", PROPOSAL),
                    "isn't one of them");
      verify(resolver, never()).isInSpace(value, SPACE_ID);
    }
    assertRefused(() -> service.enforce("send_direct_message", write, "{\"username\":12}", PROPOSAL), "isn't one of them");
    verify(resolver, never()).isInSpace(org.mockito.ArgumentMatchers.eq("12"), org.mockito.ArgumentMatchers.anyLong());
  }

  /**
   * A resolver of one-space objects answers its space and is never asked
   * isInSpace; one that answers no space and does not override isInSpace
   * refuses, as before.
   * Mutant: isInSpace asked when spaceOf answered a space.
   */
  @Test
  void anObjectOfOneSpaceIsDecidedBySpaceOfAlone() {
    SpaceScopeResolver resolver = resolver("activity");
    when(resolver.spaceOf("7")).thenReturn(13L);

    assertRefused(() -> service.enforce("get_activity", objectRead(), "{\"activity_id\":7}", SCOPED), "isn't one of them");
    verify(resolver, never()).isInSpace(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyLong());
  }

  /**
   * A hex32 object runs when the resolver puts its node id in the call's
   * space, and the resolver gets the id exactly as the model wrote it, which
   * is the value the tool receives, the input coming back as the same string.
   * Mutants: the id handed to the resolver rewritten; the space comparison
   * removed.
   */
  @Test
  void hexObjectInTheSpaceRunsAndTheResolverGetsTheIdAsSent() {
    SpaceScopeResolver resolver = resolver("document");
    when(resolver.spaceOf(NODE_ID)).thenReturn(SPACE_ID);
    when(resolver.spaceOf(OTHER_NODE_ID)).thenReturn(13L);
    String input = "{\"node_id\":\"" + NODE_ID + "\"}";

    assertThat(service.enforce("get_document_by_id", hexRead(), input, SCOPED)).isSameAs(input);
    String elsewhere = refusal(() -> service.enforce("get_document_by_id", hexRead(), "{\"node_id\":\"" + OTHER_NODE_ID + "\"}", SCOPED));
    assertThat(elsewhere).contains("space with id 12").contains(OTHER_NODE_ID);
  }

  /**
   * A hex32 object argument that isn't exactly 32 lowercase hexadecimal digits
   * in a JSON string is refused without asking the resolver: a number, a
   * decimal id, another length, upper case, a space or a line break around it,
   * a non-hex digit, null, an object, an array. Upper case isn't folded: the
   * value checked must be the value the tool gets, so the model writes it
   * as the node id is. Mutants: the pattern loosened to case-insensitive; the
   * string check removed (a number is accepted through its text); the
   * format ignored, which applies the decimal rule and refuses the valid id.
   */
  @Test
  void hexObjectArgumentThatIsNotALowercaseHex32StringIsRefusedWithoutAskingTheResolver() {
    SpaceScopeResolver resolver = resolver("document");
    lenient().when(resolver.spaceOf(anyString())).thenReturn(SPACE_ID);

    for (String input : List.of("{}",
                                "{\"node_id\":null}",
                                "{\"node_id\":7}",
                                "{\"node_id\":\"7\"}",
                                "{\"node_id\":12345678901234567890123456789012}",
                                "{\"node_id\":\"" + NODE_ID.toUpperCase() + "\"}",
                                "{\"node_id\":\"" + NODE_ID.substring(0, 31) + "\"}",
                                "{\"node_id\":\"" + NODE_ID + "0\"}",
                                "{\"node_id\":\" " + NODE_ID + "\"}",
                                "{\"node_id\":\"" + NODE_ID + " \"}",
                                "{\"node_id\":\"" + NODE_ID + "\\n\"}",
                                "{\"node_id\":\"" + NODE_ID.substring(0, 31) + "g\"}",
                                "{\"node_id\":[\"" + NODE_ID + "\"]}",
                                "{\"node_id\":{\"id\":\"" + NODE_ID + "\"}}")) {
      assertRefused(() -> service.enforce("get_document_by_id", hexRead(), input, SCOPED), "can only reach an item");
    }
    verify(resolver, never()).spaceOf(anyString());
  }

  /**
   * A hex32 id missing, failing or in another space gets the same refusal as
   * an id that isn't one, and a decimal declaration still refuses a hex id.
   * Mutants: the resolver's failure let through; the numeric rule loosened to
   * accept hexadecimal text.
   */
  @Test
  void hexObjectMissingOrFailingIsRefusedAndNumericStaysNumeric() {
    SpaceScopeResolver resolver = resolver("document");
    when(resolver.spaceOf(NODE_ID)).thenReturn(null);
    when(resolver.spaceOf(OTHER_NODE_ID)).thenThrow(new IllegalStateException("repository down"));
    lenient().when(resolver.spaceOf("7")).thenReturn(SPACE_ID);

    assertRefused(() -> service.enforce("get_document_by_id", hexRead(), "{\"node_id\":\"" + NODE_ID + "\"}", SCOPED), "space with id 12");
    String failing = refusal(() -> service.enforce("get_document_by_id", hexRead(), "{\"node_id\":\"" + OTHER_NODE_ID + "\"}", SCOPED));
    assertThat(failing).doesNotContain("repository down");

    SimpleToolDefinition numeric = definition("get_document_by_id", true, hexDeclaration("numeric"));
    String seven = "{\"node_id\":7}";
    assertThat(service.enforce("get_document_by_id", numeric, seven, SCOPED)).isSameAs(seven);
    assertRefused(() -> service.enforce("get_document_by_id", numeric, "{\"node_id\":\"" + NODE_ID + "\"}", SCOPED), "can only reach an item");
    assertRefused(() -> service.enforce("get_document_by_id", numeric, "{\"node_id\":\"0f\"}", SCOPED), "can only reach an item");
  }

  /**
   * @param name the resolver name
   * @return a mocked resolver, added to the contributed ones
   */
  private SpaceScopeResolver resolver(String name) {
    SpaceScopeResolver resolver = mock(SpaceScopeResolver.class);
    lenient().when(resolver.getName()).thenReturn(name);
    resolvers.add(resolver);
    return resolver;
  }

  /**
   * @param call     the call expected to be refused
   * @param fragment a fragment of the refusal message
   */
  private static void assertRefused(Runnable call, String fragment) {
    assertThatThrownBy(call::run).isInstanceOf(SpaceScopeRefusedException.class)
                                 .hasMessageContaining(fragment)
                                 .hasMessageContaining(String.valueOf(SPACE_ID));
  }

  /**
   * @param call the call expected to be refused
   * @return the refusal message
   */
  private static String refusal(Runnable call) {
    try {
      call.run();
    } catch (SpaceScopeRefusedException e) {
      return e.getMessage();
    }
    throw new AssertionError("The call wasn't refused");
  }

}
