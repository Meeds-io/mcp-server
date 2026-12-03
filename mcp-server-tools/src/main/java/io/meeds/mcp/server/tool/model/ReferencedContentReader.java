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
package io.meeds.mcp.server.tool.model;

import org.apache.commons.lang3.StringUtils;

/**
 * Tells an agent how to read the item a post announces. A post announcing a
 * news article or a note holds the item's title as its content, so an agent
 * that reads the post and stops there answers that the item says nothing. The hint names the item's own reader, which a
 * run limited to a space may call too.
 */
public final class ReferencedContentReader {

  /** The content type of a post announcing a news article. */
  public static final String NEWS_CONTENT_TYPE  = "news";

  /** The content type of a post announcing a note. */
  public static final String NOTES_CONTENT_TYPE = "notes";

  /** The hint for a post announcing a news article; the argument is its news id. */
  public static final String NEWS_READ_WITH     =
                                            "This post announces an article: read the article itself with get_news_by_id, news_id %s.";

  /** The hint for a post announcing a note; the argument is its note id. */
  public static final String NOTES_READ_WITH    =
                                             "This post announces a note: read the note itself with get_note, note_id %s.";

  /**
   * Prevents instantiation.
   */
  private ReferencedContentReader() {
  }

  /**
   * Builds the hint of a post that announces a content.
   *
   * @param contentType the post's content type, its metadata object type
   * @param contentId the post's content id, its metadata object id
   * @return the hint naming the content's reader and its id, {@code null} for a
   *         post that announces no content, for a type no reader is named for,
   *         or for an id that is not a number
   */
  public static String readWith(String contentType, String contentId) {
    if (!StringUtils.isNumeric(contentId)) {
      return null;
    } else if (NEWS_CONTENT_TYPE.equals(contentType)) {
      return NEWS_READ_WITH.formatted(contentId);
    } else if (NOTES_CONTENT_TYPE.equals(contentType)) {
      return NOTES_READ_WITH.formatted(contentId);
    } else {
      return null;
    }
  }
}
