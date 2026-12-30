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

import static io.meeds.mcp.server.util.EditableTextUtils.CONTENT_FORMAT;
import static io.meeds.mcp.server.util.EditableTextUtils.HTML_FORMAT;
import static io.meeds.mcp.server.util.EditableTextUtils.LINE_FORMAT;
import static io.meeds.mcp.server.util.EditableTextUtils.PLAIN_FORMAT;
import static io.meeds.mcp.server.util.EditableTextUtils.getNewContentLinks;
import static io.meeds.mcp.server.util.EditableTextUtils.getNewMentions;
import static io.meeds.mcp.server.util.EditableTextUtils.toPlainText;
import static io.meeds.mcp.server.util.EditableTextUtils.toToolText;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The plain text a user edits, and what the tool then takes (EXO-98632).
 */
class EditableTextUtilsTest {

  @Test
  void paragraphsAndBreaksAreReadAsLines() {
    assertEquals("Hello Ann,\n\nSee you\ntomorrow.",
                 toPlainText(HTML_FORMAT, "<p>Hello\n  Ann,</p>\n<P>See you<br/>tomorrow.<br></P>"));
    assertEquals("Hello\n\nthere", toPlainText(HTML_FORMAT, "Hello<p>there</p>"));
    assertEquals("a\n\n\n\nb", toPlainText(HTML_FORMAT, "<p>a</p><p><br></p><p>b</p>"));
    assertEquals("a\n\nb", toPlainText(HTML_FORMAT, "<p>a</p><p></p><p>b</p>"));
  }

  @Test
  void entitiesAreReadOnce() {
    assertEquals("R&D < 5 > \"it's\" é &lt;", toPlainText(HTML_FORMAT, "<p>R&amp;D &lt; 5 &gt; &quot;it&apos;s&quot; &eacute; &amp;lt;</p>"));
    assertEquals("AT&T & co", toPlainText(HTML_FORMAT, "AT&T & co"));
    assertEquals("a b", toPlainText(HTML_FORMAT, "<p>a&#32;b</p>"));
  }

  @ParameterizedTest
  @ValueSource(strings = { "<p>a <b>b</b></p>", "<p>a <a href=\"https://x.y\">b</a></p>", "<p style=\"color:red\">a</p>",
      "<ul><li>a</li></ul>", "<h1>a</h1>", "a < b", "<p>a</p></p>", "<!-- a -->b", "<p>a&#10;b</p>", "<p>&unknown;</p>",
      "<p>a&copy b</p>", "<p>a &#150; b</p>", "<p>a&#1;b</p>", "<p>a&#9;b</p>", "<img src=\"x\">",
      // spaces that would be lost on the way back
      "<p>a&#32;&#32;b</p>", "<p>&#32;a</p>", "<p>a</p><p>&emsp;</p><p>b</p>" })
  void aTextThatWouldLoseSomethingIsNotEdited(String html) {
    assertNull(toPlainText(HTML_FORMAT, html));
  }

  @ParameterizedTest
  @ValueSource(strings = { "**bold**", "a [link](https://x.y)", "- one\n- two", "1. one\n2. two", "# Title", "`code`", "> quote" })
  void formattedMarkdownIsNotEdited(String markdown) {
    assertNull(toPlainText(CONTENT_FORMAT, markdown));
  }

  @Test
  void aPostIsEditedAsItIsShown() {
    assertEquals("Hello team, see you\n\nBye", toPlainText(CONTENT_FORMAT, "Hello team,\nsee you\n\nBye"));
    assertEquals("Hi @john and all", toPlainText(CONTENT_FORMAT, "<p>Hi @john and all</p>"));
  }

  /** What is typed is shown, never read as HTML or Markdown. */
  @ParameterizedTest
  @ValueSource(strings = { "one\n\ntwo\nthree", "* star\n* star", "1. one\n2. two", "**not bold** _nor_ `this`", "# no title",
      "<b>no</b> <script>x</script>", "a & b &amp; &lt;", "\\n", "end\\n\n\n\\r start", "a\n\n\n\nb", "a\n\n\nb",
      "[no](https://x.y) link", "C:\\new\\notes" })
  void aTypedTextComesBackAsTyped(String text) {
    for (String format : new String[] { HTML_FORMAT, CONTENT_FORMAT }) {
      String sent = toToolText(format, text);
      assertEquals(text, toPlainText(format, sent));
      assertTrue(sent.startsWith("<p>"));
    }
    // the post's own rendering changes nothing of it
    assertEquals(toToolText(CONTENT_FORMAT, text), McpToolUtils.contentToHtml(toToolText(CONTENT_FORMAT, text)));
  }

  @Test
  void theSentHtmlIsSimple() {
    assertEquals("<p>a &lt;b&gt; &amp; c<br>d</p><p>e</p>", toToolText(HTML_FORMAT, "\r\na <b> & c\r\nd\r\n\r\ne\n"));
    assertEquals("<p>a</p><p><br></p><p>b</p>", toToolText(HTML_FORMAT, "a\n\n\n\nb"));
  }

  @Test
  void aLineHasNoBreakAndPlainTextIsKept() {
    assertEquals("Hello Bcc: x@y.z", toToolText(LINE_FORMAT, " Hello\r\nBcc: x@y.z\u2028"));
    assertEquals("a b", toPlainText(LINE_FORMAT, "a\nb"));
    assertEquals("a b c d e", toToolText(LINE_FORMAT, "a\rb\r\nc\u0085d\u000Be"));
    assertEquals(" <b>*a*\n", toToolText(PLAIN_FORMAT, " <b>*a*\n"));
    assertEquals(" <b>*a*\n", toPlainText(PLAIN_FORMAT, " <b>*a*\n"));
  }

  @Test
  void anUnknownFormatIsNotEdited() {
    assertNull(toPlainText("rtf", "a"));
    assertNull(toPlainText(null, "a"));
    assertNull(toPlainText(PLAIN_FORMAT, null));
    assertThrows(IllegalArgumentException.class, () -> toToolText("rtf", "a"));
  }

  @Test
  void onlyANewMentionOfAPostIsTold() {
    String previous = "Hi @john and @role:12";
    assertEquals(Set.of(), getNewMentions(CONTENT_FORMAT, previous, toToolText(CONTENT_FORMAT, "Bye @role:12 and @john")));
    assertEquals(Set.of("mary"), getNewMentions(CONTENT_FORMAT, previous, toToolText(CONTENT_FORMAT, "Hi @john\n@mary")));
    assertEquals(1, getNewMentions(CONTENT_FORMAT, previous, toToolText(CONTENT_FORMAT, "Hi @role:13")).size());
    // an e-mail notifies its receivers only
    assertEquals(Set.of(), getNewMentions(HTML_FORMAT, "a", toToolText(HTML_FORMAT, "write to a@b.com")));
  }

  /** The mentions social reads, and what it doesn't read as one. */
  @Test
  void aMentionIsReadAsTheStreamReadsIt() {
    assertEquals(Set.of("john"), getNewMentions(CONTENT_FORMAT, "a", "<p>@John</p>"));
    assertEquals(Set.of("b.com"), getNewMentions(CONTENT_FORMAT, "a", "<p>write to a@b.com</p>"));
    assertEquals(Set.of("@mary"), getNewMentions(CONTENT_FORMAT, "a", "<p>@@mary</p>"));
    assertEquals(Set.of(), getNewMentions(CONTENT_FORMAT, "a", "<p>@ @john/x @mary=</p>"));
  }

  @Test
  void aLongTextIsReadQuickly() {
    String signs = "@".repeat(50_000);
    String spaces = " ".repeat(65_000);
    assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
      getNewMentions(CONTENT_FORMAT, "a", toToolText(CONTENT_FORMAT, signs + "/"));
      getNewMentions(CONTENT_FORMAT, "a", toToolText(CONTENT_FORMAT, signs + ">/"));
      toPlainText(LINE_FORMAT, spaces + "x");
      toPlainText(LINE_FORMAT, "x" + spaces + "x");
      toPlainText(HTML_FORMAT, "x" + spaces + "x");
      toPlainText(HTML_FORMAT, "&".repeat(50_000));
    });
  }

  @Test
  void onlyANewContentLinkOfAPostIsTold() {
    assertEquals(Set.of("/note:13"),
                 getNewContentLinks(CONTENT_FORMAT, "see /note:12", toToolText(CONTENT_FORMAT, "see /note:12 and /note:13")));
    assertEquals(Set.of(), getNewContentLinks(CONTENT_FORMAT, "a", toToolText(CONTENT_FORMAT, "http://server:8080/a at 10:30")));
    assertEquals(Set.of(), getNewContentLinks(HTML_FORMAT, "a", toToolText(HTML_FORMAT, "/note:13")));
  }

}
