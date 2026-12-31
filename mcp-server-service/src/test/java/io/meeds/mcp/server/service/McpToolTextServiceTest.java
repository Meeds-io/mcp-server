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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalInt;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import io.meeds.mcp.server.model.CardEdit;
import io.meeds.mcp.server.model.CardEdit.Refusal;
import io.meeds.mcp.server.model.CardTexts;
import io.meeds.mcp.server.service.McpToolApprovalService.ShownCall;

/**
 * The edited call is made from the server's own copy (EXO-98632).
 */
@ExtendWith(MockitoExtension.class)
class McpToolTextServiceTest {

  private static final String    ID       = "card-1";

  private static final String    USERNAME = "john";

  private static final String    INPUT    =
                                       "{\"to\":[\"ann@x.y\"],\"subject\":\"Hello\",\"body\":\"<p>One</p>\\n<p>Two</p>\",\"limited\":7}";

  private static final String    PROPOSED = "{\"to\":[\"bob@x.y\"],\"subject\":\"First\",\"body\":\"<p>As made</p>\"}";

  @Mock
  private McpToolApprovalService approvalService;

  @Mock
  private McpServerToolService   toolService;

  @InjectMocks
  private McpToolTextService     service;

  @BeforeEach
  void setUp() {
    Map<String, String> formats = new LinkedHashMap<>();
    formats.put("subject", "line");
    formats.put("body", "html");
    lenient().when(toolService.getTextArguments("send_email")).thenReturn(formats);
    lenient().when(toolService.getTextArguments("create_activity")).thenReturn(Map.of("html_content", "content"));
    lenient().when(approvalService.editCard(any(), any(), anyInt(), any())).thenReturn(OptionalInt.of(3));
    shows("send_email", INPUT);
  }

  @Test
  void theTextsAreReadWithTheirLimits() {
    assertEquals(new CardTexts(2,
                               Map.of("subject", "Hello", "body", "One\n\nTwo"),
                               Map.of("subject", "First", "body", "As made"),
                               Map.of("subject", 255, "body", 50_000)),
                 service.getTexts(ID, USERNAME));
  }

  @Test
  void onlyTheTextsChange() {
    assertEquals(CardEdit.done(3), service.editTexts(ID, USERNAME, 2, texts("Bye", "One & two")));
    edited("{\"to\":[\"ann@x.y\"],\"subject\":\"Bye\",\"body\":\"<p>One &amp; two</p>\",\"limited\":7}");
  }

  @Test
  void aTextLeftAsItWasKeepsItsForm() {
    service.editTexts(ID, USERNAME, 2, texts("Bye", "One\n\nTwo"));
    edited(INPUT.replace("Hello", "Bye"));
  }

  @Test
  void nothingIsPublishedWhenNothingChanged() {
    assertEquals(CardEdit.done(2), service.editTexts(ID, USERNAME, 2, texts("Hello", "One\n\nTwo")));
    notEdited();
  }

  @Test
  void anotherArgumentOrAMissingTextIsRefused() {
    Map<String, String> more = texts("Bye", "One");
    more.put("to", "eve@x.y");
    assertEquals(Refusal.WRONG_TEXTS, service.editTexts(ID, USERNAME, 2, more).refusal());
    assertEquals(Refusal.WRONG_TEXTS, service.editTexts(ID, USERNAME, 2, Map.of("body", "One")).refusal());
    assertEquals(Refusal.WRONG_TEXTS, service.editTexts(ID, USERNAME, 2, texts("Bye", null)).refusal());
    assertEquals(Refusal.WRONG_TEXTS, service.editTexts(ID, USERNAME, 2, null).refusal());
    notEdited();
  }

  @Test
  void anotherRevisionOrACardThatEndedIsRefused() {
    assertEquals(CardEdit.refused(Refusal.OUTDATED, 2), service.editTexts(ID, USERNAME, 1, texts("Bye", "One")));
    assertEquals(CardEdit.refused(Refusal.OUTDATED, 2), service.restoreTexts(ID, USERNAME, 1));
    assertEquals(CardEdit.refused(Refusal.NOT_WAITING, 0), service.editTexts(ID, "mary", 2, texts("Bye", "One")));
    assertEquals(CardEdit.refused(Refusal.NOT_WAITING, 0), service.restoreTexts(ID, "mary", 2));
    assertNull(service.getTexts(ID, "mary"));
    notEdited();
  }

  @Test
  void aCardThatChangesMeanwhileSaysHow() {
    when(approvalService.editCard(any(), any(), anyInt(), any())).thenReturn(OptionalInt.empty());
    ShownCall shown = approvalService.getShownCall(ID, USERNAME);
    when(approvalService.getShownCall(ID, USERNAME)).thenReturn(shown, new ShownCall("send_email", INPUT, PROPOSED, 5), shown, null);
    assertEquals(CardEdit.refused(Refusal.OUTDATED, 5), service.editTexts(ID, USERNAME, 2, texts("Bye", "One")));
    assertEquals(CardEdit.refused(Refusal.NOT_WAITING, 0), service.editTexts(ID, USERNAME, 2, texts("Bye", "One")));
  }

  @Test
  void anEmptyMessageIsRefusedAndAnEmptySubjectIsNot() {
    assertEquals(new CardEdit(2, Refusal.BLANK, "body", null), service.editTexts(ID, USERNAME, 2, texts("Bye", " \n")));
    notEdited();
    assertTrue(service.editTexts(ID, USERNAME, 2, texts("", "One")).isDone());
  }

  @Test
  void aTextOrACallTooLongIsRefused() {
    assertEquals(new CardEdit(2, Refusal.TOO_LONG, "subject", "255"), service.editTexts(ID, USERNAME, 2, texts("a".repeat(256), "One")));
    assertEquals(new CardEdit(2, Refusal.TOO_LONG, "body", "50000"), service.editTexts(ID, USERNAME, 2, texts("a", "a".repeat(50_001))));
    // under its own limit, but longer once escaped
    assertEquals(CardEdit.refused(Refusal.TOO_LONG, 2), service.editTexts(ID, USERNAME, 2, texts("a", "&".repeat(20_000))));
    notEdited();
    assertTrue(service.editTexts(ID, USERNAME, 2, texts("a".repeat(255), "a".repeat(50_000))).isDone());
  }

  @Test
  void aPostMentionsAndLinksNobodyNew() {
    shows("create_activity", "{\"space_id\":4,\"html_content\":\"Hi @john\"}");
    assertEquals(new CardEdit(2, Refusal.NEW_MENTION, "html_content", "mary"),
                 service.editTexts(ID, USERNAME, 2, Map.of("html_content", "Hi @john @mary")));
    assertEquals(new CardEdit(2, Refusal.NEW_LINK, "html_content", "/note:12"),
                 service.editTexts(ID, USERNAME, 2, Map.of("html_content", "Hi /note:12")));
    notEdited();
    assertTrue(service.editTexts(ID, USERNAME, 2, Map.of("html_content", "* Hi @john")).isDone());
    edited("{\"space_id\":4,\"html_content\":\"<p>* Hi @john</p>\"}");
  }

  @Test
  void aListOfAPostIsEditedAsLines() {
    shows("create_activity", "{\"html_content\":\"Hi:\\n- @john\\n- two\"}");
    assertEquals(Map.of("html_content", "Hi:\n\n- @john\n- two"), service.getTexts(ID, USERNAME).texts());
    assertEquals(new CardEdit(2, Refusal.NEW_MENTION, "html_content", "mary"),
                 service.editTexts(ID, USERNAME, 2, Map.of("html_content", "- @john\n- @mary")));
    notEdited();
    assertTrue(service.editTexts(ID, USERNAME, 2, Map.of("html_content", "- @john\n- 2")).isDone());
    edited("{\"html_content\":\"<ul><li>@john</li><li>2</li></ul>\"}");
  }

  @Test
  void aCallWithAFormattedTextOrNoneIsNotEdited() {
    for (String input : new String[] { "{\"subject\":\"Hello\",\"body\":\"<b>One</b>\"}", "{\"subject\":7,\"body\":\"One\"}",
        "{\"to\":[]}", "[]", "not json" }) {
      shows("send_email", input);
      assertNull(service.getTexts(ID, USERNAME), input);
      assertEquals(Refusal.NOT_EDITABLE, service.editTexts(ID, USERNAME, 2, texts("Bye", "One")).refusal(), input);
      assertEquals(Refusal.NOT_EDITABLE, service.restoreTexts(ID, USERNAME, 2).refusal(), input);
    }
    notEdited();
  }

  /** The tool receives one value of an argument written twice: never edited. */
  @Test
  void aTextTheCallHoldsTwiceIsNotEdited() {
    for (String input : new String[] { "{\"htmlContent\":\"A\",\"html_content\":\"B\"}", "{\"html_content\":\"B\",\"htmlContent\":\"A\"}" }) {
      shows("create_activity", input);
      assertNull(service.getTexts(ID, USERNAME), input);
      assertEquals(Refusal.NOT_EDITABLE, service.editTexts(ID, USERNAME, 2, Map.of("html_content", "C")).refusal(), input);
      assertEquals(Refusal.NOT_EDITABLE, service.restoreTexts(ID, USERNAME, 2).refusal(), input);
    }
    notEdited();
  }

  @Test
  void aTextIsEditedUnderTheNameTheCallGivesIt() {
    shows("create_activity", "{\"htmlContent\":\"A\"}");
    assertEquals(Map.of("html_content", "A"), service.getTexts(ID, USERNAME).texts());
    assertTrue(service.editTexts(ID, USERNAME, 2, Map.of("html_content", "C")).isDone());
    edited("{\"htmlContent\":\"<p>C</p>\"}");
  }

  @Test
  void anAbsentTextIsNotAsked() {
    shows("send_email", "{\"subject\":null,\"body\":\"One\"}");
    assertEquals(Map.of("body", "One"), service.getTexts(ID, USERNAME).texts());
  }

  /** What the server set in the call stays, and so does the rest of it. */
  @Test
  void theFirstTextsComeBackAsMadeAndNothingElse() {
    assertEquals(CardEdit.done(3), service.restoreTexts(ID, USERNAME, 2));
    edited("{\"to\":[\"ann@x.y\"],\"subject\":\"First\",\"body\":\"<p>As made</p>\",\"limited\":7}");
  }

  private void shows(String toolName, String input) {
    lenient().when(approvalService.getShownCall(ID, USERNAME)).thenReturn(new ShownCall(toolName, input, PROPOSED, 2));
  }

  private Map<String, String> texts(String subject, String body) {
    Map<String, String> texts = new HashMap<>();
    texts.put("subject", subject);
    texts.put("body", body);
    return texts;
  }

  private void edited(String input) {
    verify(approvalService).editCard(ID, USERNAME, 2, input);
  }

  private void notEdited() {
    verify(approvalService, never()).editCard(eq(ID), any(), anyInt(), any());
  }

}
