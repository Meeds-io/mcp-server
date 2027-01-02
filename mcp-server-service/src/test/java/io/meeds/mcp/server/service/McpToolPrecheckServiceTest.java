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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;

import io.meeds.mcp.server.model.McpToolCallItem;
import io.meeds.mcp.server.model.McpToolPrecheckRefusedException;
import io.meeds.mcp.server.model.UserToolOutdatedException;
import io.meeds.mcp.server.plugin.McpToolCallPrecheck;

@ExtendWith(MockitoExtension.class)
class McpToolPrecheckServiceTest {

  private static final String         TOOL      = "apply_list_definition";

  private static final String         USERNAME  = "root";

  private static final Map<String, Object> ARGUMENTS = Map.of("planToken", "v2.1.abc");

  private static final Authentication AUTHENTICATION = new TestingAuthenticationToken("outside-app", null);

  @Mock
  private ObjectProvider<McpToolCallPrecheck> prechecks;

  /**
   * A tool no precheck supports is let through, even with arguments that are
   * not an object.
   */
  @Test
  void check_noPrecheckSupportsTheTool_letsTheCallThrough() {
    McpToolCallPrecheck other = precheck(false);
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(other));

    new McpToolPrecheckService(prechecks).check(TOOL, null, USERNAME, AUTHENTICATION);

    verify(other, never()).check(any(), any(), any(), any());
  }

  /**
   * No precheck installed is a valid state.
   */
  @Test
  void check_noPrecheckInstalled_letsTheCallThrough() {
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.empty());

    new McpToolPrecheckService(prechecks).check(TOOL, ARGUMENTS, USERNAME, AUTHENTICATION);
    new McpToolPrecheckService(null).check(TOOL, ARGUMENTS, USERNAME, AUTHENTICATION);
  }

  /** The mark that hides a password is never used as one, even with no precheck installed (EXO-98516). Mutant: the check gone. */
  @Test
  void check_theMarkOfAHiddenPassword_isRefused() {
    McpToolPrecheckService service = new McpToolPrecheckService(null);
    Map<String, Object> hidden = Map.of("password", "[password]");
    assertThrows(McpToolPrecheckRefusedException.class, () -> service.check(TOOL, hidden, USERNAME, AUTHENTICATION));
    service.check(TOOL, Map.of("password", "Hunter2222", "title", "[password]"), USERNAME, AUTHENTICATION);
  }

  /**
   * A refusal reaches the model with the precheck's own message.
   */
  @Test
  void check_refusal_keepsTheMessage() {
    McpToolCallPrecheck precheck = precheck(true);
    doThrow(new IllegalArgumentException("forms.plan.mismatch")).when(precheck).check(TOOL, ARGUMENTS, USERNAME, AUTHENTICATION);
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(precheck));

    McpToolPrecheckService precheckService = new McpToolPrecheckService(prechecks);
    McpToolPrecheckRefusedException e = assertThrows(McpToolPrecheckRefusedException.class,
                                                     () -> precheckService.check(TOOL, ARGUMENTS, USERNAME, AUTHENTICATION));

    assertEquals("forms.plan.mismatch", e.getMessage());
  }

  /**
   * The rights are checked as soon as one of the tool's prechecks says so, and
   * not for a tool only another precheck supports. Mutant: allMatch.
   */
  @Test
  void checksRights_onePrecheckIsEnough() {
    McpToolCallPrecheck other = precheck(true);
    McpToolCallPrecheck rights = precheck(true);
    when(rights.checksRights(TOOL)).thenReturn(true);
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(other, rights));
    assertTrue(new McpToolPrecheckService(prechecks).checksRights(TOOL));

    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(other));
    assertFalse(new McpToolPrecheckService(prechecks).checksRights(TOOL));
    assertFalse(new McpToolPrecheckService(null).checksRights(TOOL));
  }

  /**
   * A precheck that can't tell leaves the call checked. Mutant: false returned.
   */
  @Test
  void checksRights_aFailureLeavesTheCallChecked() {
    McpToolCallPrecheck broken = precheck(true);
    when(broken.checksRights(TOOL)).thenThrow(new IllegalStateException("broken"));
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(broken));

    assertTrue(new McpToolPrecheckService(prechecks).checksRights(TOOL));
  }

  /**
   * The items come from the first precheck that tells them; one that fails, or
   * arguments that can't be read, give none.
   */
  @Test
  void getItems_firstPrecheckThatTellsThem() {
    McpToolCallPrecheck failing = precheck(true);
    when(failing.getItems(TOOL, ARGUMENTS, USERNAME)).thenThrow(new IllegalStateException("connection refused"));
    McpToolCallPrecheck silent = precheck(true);
    // what a precheck that tells no item answers, and not a mock's empty list
    when(silent.getItems(TOOL, ARGUMENTS, USERNAME)).thenReturn(null);
    McpToolCallPrecheck telling = precheck(true);
    List<McpToolCallItem> items = List.of(new McpToolCallItem("Cost", "One.", "1.", false, true));
    when(telling.getItems(TOOL, ARGUMENTS, USERNAME)).thenReturn(items);
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(failing, silent, telling));
    McpToolPrecheckService service = new McpToolPrecheckService(prechecks);

    assertEquals(items, service.getItems(TOOL, ARGUMENTS, USERNAME));
    assertNull(service.getItems(TOOL, null, USERNAME));
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(failing));
    assertNull(service.getItems(TOOL, ARGUMENTS, USERNAME));
  }

  /**
   * The names of what a call acts on come from the first precheck that tells
   * them; one that fails, or arguments that can't be read, give none.
   */
  @Test
  void getFacts_firstPrecheckThatTellsThem() {
    McpToolCallPrecheck failing = precheck(true);
    when(failing.getFacts(TOOL, ARGUMENTS, USERNAME)).thenThrow(new IllegalStateException("connection refused"));
    McpToolCallPrecheck silent = precheck(true);
    // what a precheck that tells none answers, and not a mock's empty map
    when(silent.getFacts(TOOL, ARGUMENTS, USERNAME)).thenReturn(null);
    McpToolCallPrecheck telling = precheck(true);
    when(telling.getFacts(TOOL, ARGUMENTS, USERNAME)).thenReturn(Map.of("message", "Thank you"));
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(failing, silent, telling));
    McpToolPrecheckService service = new McpToolPrecheckService(prechecks);

    assertEquals(Map.of("message", "Thank you"), service.getFacts(TOOL, ARGUMENTS, USERNAME));
    assertNull(service.getFacts(TOOL, null, USERNAME));
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(failing));
    assertNull(service.getFacts(TOOL, ARGUMENTS, USERNAME));
  }

  /**
   * A precheck that fails refuses the call, without handing its failure's text
   * to the model.
   */
  @Test
  void check_failure_refusesWithoutTheFailureText() {
    McpToolCallPrecheck precheck = precheck(true);
    doThrow(new IllegalStateException("connection refused")).when(precheck).check(TOOL, ARGUMENTS, USERNAME, AUTHENTICATION);
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(precheck));

    McpToolPrecheckService precheckService = new McpToolPrecheckService(prechecks);
    McpToolPrecheckRefusedException e = assertThrows(McpToolPrecheckRefusedException.class,
                                                     () -> precheckService.check(TOOL, ARGUMENTS, USERNAME, AUTHENTICATION));

    assertTrue(e.getMessage().contains("could not be checked"), e.getMessage());
    assertFalse(e.getMessage().contains("connection refused"), e.getMessage());
  }

  /**
   * A call that came with no state is not compared, nor is a tool no precheck
   * supports.
   */
  @Test
  void checkTargetUnchanged_noStateOrNoPrecheck_letsTheCallThrough() {
    McpToolCallPrecheck precheck = mock(McpToolCallPrecheck.class);
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(precheck));
    McpToolPrecheckService service = new McpToolPrecheckService(prechecks);

    service.checkTargetUnchanged(TOOL, ARGUMENTS, USERNAME, null);
    service.checkTargetUnchanged(TOOL, ARGUMENTS, USERNAME, " ");
    service.checkTargetUnchanged(TOOL, null, USERNAME, "s1");

    verify(precheck, never()).checkTargetUnchanged(any(), any(), any(), any());
  }

  /**
   * A changed target refuses the call with the start ai recognises, followed by
   * the precheck's own message. Mutant: refused as a precheck's refusal.
   */
  @Test
  void checkTargetUnchanged_changed_isRefusedAsOutdated() {
    McpToolCallPrecheck precheck = precheck(true);
    doThrow(new IllegalArgumentException("Read it again.")).when(precheck).checkTargetUnchanged(TOOL, ARGUMENTS, USERNAME, "s1");
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(precheck));
    McpToolPrecheckService service = new McpToolPrecheckService(prechecks);

    UserToolOutdatedException e = assertThrows(UserToolOutdatedException.class,
                                               () -> service.checkTargetUnchanged(TOOL, ARGUMENTS, USERNAME, "s1"));

    assertEquals("Tool execution outdated. Read it again.", e.getMessage());
    service.checkTargetUnchanged(TOOL, ARGUMENTS, USERNAME, "s2");
  }

  /**
   * A comparison that fails, or can't read the arguments, refuses the call
   * without the failure's text. Mutant: the failure lets the call run.
   */
  @Test
  void checkTargetUnchanged_failure_refusesTheCall() {
    McpToolCallPrecheck precheck = precheck(true);
    doThrow(new IllegalStateException("connection refused")).when(precheck).checkTargetUnchanged(any(), any(), any(), any());
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(precheck));
    McpToolPrecheckService service = new McpToolPrecheckService(prechecks);

    McpToolPrecheckRefusedException e = assertThrows(McpToolPrecheckRefusedException.class,
                                                     () -> service.checkTargetUnchanged(TOOL, ARGUMENTS, USERNAME, "s1"));

    assertTrue(e.getMessage().contains("could not be checked"), e.getMessage());
    assertFalse(e.getMessage().contains("connection refused"), e.getMessage());
    assertThrows(McpToolPrecheckRefusedException.class, () -> service.checkTargetUnchanged(TOOL, null, USERNAME, "s1"));
  }

  /**
   * A precheck written before targets were compared compares nothing.
   */
  @Test
  void checkTargetUnchanged_byDefault_letsTheCallThrough() {
    McpToolCallPrecheck precheck = new McpToolCallPrecheck() {
      @Override
      public boolean supports(String toolName) {
        return true;
      }

      @Override
      public void check(String toolName, Map<String, Object> arguments, String username) {
        throw new IllegalArgumentException("not this one");
      }
    };
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(precheck));

    assertDoesNotThrow(() -> new McpToolPrecheckService(prechecks).checkTargetUnchanged(TOOL, ARGUMENTS, USERNAME, "s1"));
  }

  /**
   * Arguments that are not an object are refused when a precheck supports the
   * tool: it could not read them.
   */
  @Test
  void check_unreadableArguments_refusedWhenSupported() {
    McpToolCallPrecheck precheck = precheck(true);
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(precheck));

    McpToolPrecheckService precheckService = new McpToolPrecheckService(prechecks);
    assertThrows(McpToolPrecheckRefusedException.class, () -> precheckService.check(TOOL, null, USERNAME, AUTHENTICATION));
    verify(precheck, never()).check(any(), any(), any(), any());
  }

  /**
   * A precheck that fails to tell whether it supports a tool is not applied,
   * so that a broken contributor never blocks every other add-on's tools; the
   * others still run, and the first refusal ends the check.
   */
  @Test
  void check_supportsFailure_notAppliedAndFirstRefusalEnds() {
    McpToolCallPrecheck broken = mock(McpToolCallPrecheck.class);
    when(broken.supports(TOOL)).thenThrow(new IllegalStateException("broken"));
    McpToolCallPrecheck refusing = precheck(true);
    doThrow(new IllegalArgumentException("no place")).when(refusing).check(TOOL, ARGUMENTS, USERNAME, AUTHENTICATION);
    McpToolCallPrecheck last = precheck(true);
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(broken, refusing, last));

    McpToolPrecheckService precheckService = new McpToolPrecheckService(prechecks);
    McpToolPrecheckRefusedException e = assertThrows(McpToolPrecheckRefusedException.class,
                                                     () -> precheckService.check(TOOL, ARGUMENTS, USERNAME, AUTHENTICATION));

    assertEquals("no place", e.getMessage());
    verify(broken, never()).check(any(), any(), any(), any());
    verify(last, never()).check(any(), any(), any(), any());
  }

  /**
   * A precheck receives the caller's authentication with the call, so that it
   * can refuse a caller (D-11: a token without the approval scope). Mutant:
   * the service calling the three-argument check, or passing no
   * authentication.
   */
  @Test
  void check_passesTheCallersAuthentication() {
    McpToolCallPrecheck precheck = mock(McpToolCallPrecheck.class);
    when(precheck.supports(TOOL)).thenReturn(true);
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(precheck));

    new McpToolPrecheckService(prechecks).check(TOOL, ARGUMENTS, USERNAME, AUTHENTICATION);

    verify(precheck).check(TOOL, ARGUMENTS, USERNAME, AUTHENTICATION);
  }

  /**
   * A precheck that implements only the three-argument check, as the add-ons'
   * prechecks written before the caller was passed, is still called, and its
   * refusal still reaches the model. Mutant: the four-argument default doing
   * nothing.
   */
  @Test
  void check_threeArgumentPrecheck_stillCalled() {
    List<Map<String, Object>> checked = new ArrayList<>();
    McpToolCallPrecheck threeArgumentPrecheck = new McpToolCallPrecheck() {
      @Override
      public boolean supports(String toolName) {
        return TOOL.equals(toolName);
      }

      @Override
      public void check(String toolName, Map<String, Object> arguments, String username) {
        checked.add(arguments);
        throw new IllegalArgumentException("refused by " + username);
      }
    };
    when(prechecks.orderedStream()).thenAnswer(invocation -> Stream.of(threeArgumentPrecheck));

    McpToolPrecheckService precheckService = new McpToolPrecheckService(prechecks);
    McpToolPrecheckRefusedException e = assertThrows(McpToolPrecheckRefusedException.class,
                                                     () -> precheckService.check(TOOL, ARGUMENTS, USERNAME, AUTHENTICATION));

    assertEquals("refused by " + USERNAME, e.getMessage());
    assertEquals(List.of(ARGUMENTS), checked);
  }

  /**
   * @param supports what the precheck answers for {@link #TOOL}
   * @return a mocked precheck
   */
  private static McpToolCallPrecheck precheck(boolean supports) {
    McpToolCallPrecheck precheck = mock(McpToolCallPrecheck.class);
    when(precheck.supports(TOOL)).thenReturn(supports);
    return precheck;
  }

}
