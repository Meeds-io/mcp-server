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
package io.meeds.mcp.server.tool.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.execution.DefaultToolCallResultConverter;

import io.meeds.mcp.server.tool.model.ActivityModel;
import io.meeds.mcp.server.tool.model.ActivitySummaryModel;

/**
 * A post that announces a news article or a note tells the agent which tool
 * reads the item itself, so that an agent reading the post does not answer
 * from its title alone (EXO-96192).
 */
class ReferencedContentReaderTest {

  /**
   * A news post names get_news_by_id with its news id, a note's post get_note
   * with its note id; any other type, no type, or an id that is not a number
   * gives no hint, so no agent is sent to a tool that cannot read it. Mutants:
   * the news branch removed; the notes branch removed; the numeric check
   * removed.
   */
  @Test
  void testTheHintNamesTheReaderOfANewsArticleOrANoteOnly() {
    assertEquals("This post announces an article: read the article itself with get_news_by_id, news_id 42.",
                 ReferencedContentReader.readWith("news", "42"));
    assertEquals("This post announces a note: read the note itself with get_note, note_id 7.",
                 ReferencedContentReader.readWith("notes", "7"));
    assertNull(ReferencedContentReader.readWith("rule", "3"));
    assertNull(ReferencedContentReader.readWith("activity", "42"));
    assertNull(ReferencedContentReader.readWith(null, null));
    assertNull(ReferencedContentReader.readWith("news", null));
    assertNull(ReferencedContentReader.readWith("news", "abc"));
  }

  /**
   * The hint reaches the agent as read_with in the JSON the tool call returns,
   * from get_activity's model and from search_activities' summary, beside the
   * post's content, which stays its title; a post that announces nothing has
   * no read_with key. Mutants: the accessor removed from either record; its
   * JSON name changed.
   */
  @Test
  void testTheToolResultCarriesTheHintBesideTheContent() {
    DefaultToolCallResultConverter converter = new DefaultToolCallResultConverter();
    ActivityModel news = activity("news", "42");
    for (String json : new String[] { converter.convert(news, ActivityModel.class),
        converter.convert(ActivityToolUtils.toActivitySummaryModel(news), ActivitySummaryModel.class) }) {
      assertTrue(json.contains("\"read_with\":\"This post announces an article: read the article itself with get_news_by_id, news_id 42.\""),
                 json);
      assertTrue(json.contains("\"content\":\"Release 7.3 highlights\""), json);
      assertTrue(json.contains("\"content_type\":\"news\""), json);
    }
    ActivityModel post = activity(null, null);
    for (String json : new String[] { converter.convert(post, ActivityModel.class),
        converter.convert(ActivityToolUtils.toActivitySummaryModel(post), ActivitySummaryModel.class) }) {
      assertFalse(json.contains("read_with"), json);
    }
  }

  /**
   * @param contentType the post's content type
   * @param contentId the post's content id
   * @return a post titled « Release 7.3 highlights » with that content
   */
  private static ActivityModel activity(String contentType, String contentId) {
    return new ActivityModel(42L,
                             null,
                             "Release 7.3 highlights",
                             "http://localhost:8080/portal/dw/activity?id=42",
                             null,
                             "2026-11-11T22:00:39+01:00",
                             "2026-11-11T22:00:39+01:00",
                             null,
                             contentType,
                             contentId,
                             0,
                             0,
                             0,
                             false,
                             false,
                             false,
                             false,
                             false,
                             false,
                             null,
                             null,
                             null);
  }
}
