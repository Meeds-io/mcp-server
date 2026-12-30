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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.commons.lang3.StringUtils;
import org.springframework.web.util.HtmlUtils;

/**
 * Turns the text of a tool call into the plain text its user edits on the
 * approval card, and back into what the tool takes (EXO-98632). A text that
 * would lose something on the way, bold or a link for instance, isn't editable.
 */
public final class EditableTextUtils {

  /** A text on one line, such as a subject. */
  public static final String   LINE_FORMAT          = "line";

  /** A text the tool takes as it is typed. */
  public static final String   PLAIN_FORMAT         = "plain";

  /** A text the tool takes in HTML. */
  public static final String   HTML_FORMAT          = "html";

  /**
   * A text the tool takes in HTML or in Markdown, and renders with
   * {@link McpToolUtils#contentToHtml(String)}: a post or a comment.
   */
  public static final String   CONTENT_FORMAT       = "content";

  /** The most characters of a text on one line. */
  public static final int      MAX_LINE_LENGTH      = 255;

  /** The most characters of a text the tool takes as it is typed. */
  public static final int      MAX_PLAIN_LENGTH     = 10_000;

  /** The most characters of a text the tool takes in HTML. */
  public static final int      MAX_HTML_LENGTH      = 50_000;

  private static final String  PARAGRAPH_SEPARATOR  = "\n\n";

  private static final Pattern PLAIN_TAG            = Pattern.compile("<(?:(p)|(/p)|(br)\\s*+/?)\\s*+>", Pattern.CASE_INSENSITIVE);

  private static final Pattern HTML_SPACES          = Pattern.compile("[ \\t\\n\\r\\f]++");

  private static final Pattern SPACES_AROUND_BREAK  = Pattern.compile(" ?\\n ?");

  private static final Pattern LINE_BREAKS          = Pattern.compile("[\\n\\r\\u000B\\f\\u0085\\u2028\\u2029]++");

  /** An entity, or what a browser may read as one without its semicolon. */
  private static final Pattern ENTITY               = Pattern.compile("&(?:#\\w++;?|[a-z]\\w*+;?|[A-Z]\\w*+;)");

  private static final Pattern WEB_ORIGIN           = Pattern.compile("https?://[^\\s/<]++", Pattern.CASE_INSENSITIVE);

  /** What the stream shows as a link to a content: {@code /type:id}. */
  private static final Pattern CONTENT_LINK         = Pattern.compile("/[A-Za-z][\\w-]*+:[^/\\s<]++");

  /**
   * The characters of a mention, {@code @username} or
   * {@code @role:spaceIdentityId}: those of social's MentionUtils, which reads
   * one from an {@code @} to the end of the run. A run is read once, however
   * many {@code @} it holds.
   */
  private static final Pattern MENTION_RUN          = Pattern.compile("[^\\s<>/%'\"=]++");

  private EditableTextUtils() {
    // Static methods only
  }

  /**
   * @param format the format of a text, as its tool's definition says
   * @param value  the text as the call holds it, may be null
   * @return the plain text to edit, or null when it can't be edited without
   *         losing something
   */
  public static String toPlainText(String format, String value) {
    if (value == null || format == null) {
      return null;
    }
    return switch (format) {
    case LINE_FORMAT -> toLine(value);
    case PLAIN_FORMAT -> value;
    case HTML_FORMAT -> htmlToPlainText(value);
    case CONTENT_FORMAT -> htmlToPlainText(McpToolUtils.contentToHtml(value));
    default -> null;
    };
  }

  /**
   * @param format the format of a text, one {@link #toPlainText} reads
   * @param text   the plain text typed by the user
   * @return the text as its tool takes it: what was typed is shown as it was,
   *         HTML and Markdown marks included, but several spaces in a row,
   *         which HTML shows as one
   */
  public static String toToolText(String format, String text) {
    return switch (format) {
    case LINE_FORMAT -> toLine(text);
    case PLAIN_FORMAT -> text;
    case HTML_FORMAT, CONTENT_FORMAT -> plainTextToHtml(text);
    default -> throw new IllegalArgumentException("Unknown text format: " + format);
    };
  }

  /**
   * @param format the format of a text
   * @return the most characters its user may type
   */
  public static int getMaxLength(String format) {
    return switch (format) {
    case LINE_FORMAT -> MAX_LINE_LENGTH;
    case PLAIN_FORMAT -> MAX_PLAIN_LENGTH;
    default -> MAX_HTML_LENGTH;
    };
  }

  /**
   * Tells whom an edited post would mention, and the previous one didn't.
   *
   * @param format   the format of the text
   * @param previous the text the call held
   * @param edited   the text it would hold
   * @return the new mentions, users and roles, empty for a text that notifies
   *         nobody by itself
   */
  public static Set<String> getNewMentions(String format, String previous, String edited) {
    if (!CONTENT_FORMAT.equals(format)) {
      return Set.of();
    }
    Set<String> mentions = getMentions(edited);
    mentions.removeAll(getMentions(previous));
    return mentions;
  }

  /**
   * Tells which typed texts an edited post would show as links to contents, and
   * the previous one didn't.
   *
   * @param format   the format of the text
   * @param previous the text the call held
   * @param edited   the text it would hold
   * @return the new links, such as {@code /note:12}
   */
  public static Set<String> getNewContentLinks(String format, String previous, String edited) {
    if (!CONTENT_FORMAT.equals(format)) {
      return Set.of();
    }
    Set<String> links = getContentLinks(edited);
    links.removeAll(getContentLinks(previous));
    return links;
  }

  /**
   * @param content a post's text
   * @return whom it mentions, users and roles, in lower case
   */
  private static Set<String> getMentions(String content) {
    String html = McpToolUtils.contentToHtml(content);
    Set<String> mentions = new HashSet<>();
    Matcher run = MENTION_RUN.matcher(html);
    while (run.find()) {
      String mention = StringUtils.substringAfter(run.group(), "@");
      boolean ended = run.end() == html.length() || html.charAt(run.end()) == '<' || Character.isWhitespace(html.charAt(run.end()));
      if (ended && !mention.isEmpty()) {
        mentions.add(mention.toLowerCase(Locale.ROOT));
      }
    }
    return mentions;
  }

  /**
   * @param content a post's text
   * @return what it shows as links to contents, a web address with a port aside
   */
  private static Set<String> getContentLinks(String content) {
    String html = WEB_ORIGIN.matcher(McpToolUtils.contentToHtml(content)).replaceAll(" ");
    return CONTENT_LINK.matcher(html).results().map(link -> link.group()).collect(Collectors.toCollection(HashSet::new));
  }

  /**
   * @param text a text
   * @return the text on one line
   */
  private static String toLine(String text) {
    return LINE_BREAKS.matcher(text).replaceAll(" ").strip();
  }

  /**
   * @param text the typed text
   * @return its paragraphs in HTML, its line breaks kept
   */
  private static String plainTextToHtml(String text) {
    String typed = StringUtils.strip(text.replace("\r\n", "\n").replace('\r', '\n'), "\n");
    return Stream.of(typed.split(PARAGRAPH_SEPARATOR, -1))
                 .map(paragraph -> StringUtils.isBlank(paragraph) ? "<p><br></p>"
                                                                  : "<p>" + escape(paragraph).replace("\n", "<br>") + "</p>")
                 .collect(Collectors.joining());
  }

  /**
   * @param text a typed text
   * @return the text shown as it was typed: a backslash too, since a post loses
   *         the two characters {@code \n} written next to a tag
   */
  private static String escape(String text) {
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\\", "&#92;");
  }

  /**
   * @param html a text in HTML
   * @return the same text with no tag, or null when it holds more than
   *         paragraphs and line breaks, or wouldn't come back the same
   */
  private static String htmlToPlainText(String html) {
    String text = readParagraphs(html);
    return text == null || !text.equals(readParagraphs(plainTextToHtml(text))) ? null : text;
  }

  /**
   * @param html a text in HTML
   * @return its paragraphs, a blank line between them, or null when it holds
   *         anything else
   */
  private static String readParagraphs(String html) {
    List<String> paragraphs = new ArrayList<>();
    StringBuilder paragraph = new StringBuilder();
    Matcher tag = PLAIN_TAG.matcher(html);
    boolean opened = false;
    int from = 0;
    while (from < html.length()) {
      int next = html.indexOf('<', from);
      paragraph.append(HTML_SPACES.matcher(html.substring(from, next < 0 ? html.length() : next)).replaceAll(" "));
      if (next < 0) {
        break;
      }
      if (!tag.region(next, html.length()).lookingAt() || (tag.group(2) != null && !opened)) {
        return null;
      }
      if (tag.group(3) != null) {
        paragraph.append('\n');
      } else {
        if (!endParagraph(paragraph, paragraphs)) {
          return null;
        }
        opened = tag.group(1) != null;
      }
      from = tag.end();
    }
    return endParagraph(paragraph, paragraphs) ? StringUtils.strip(String.join(PARAGRAPH_SEPARATOR, paragraphs), "\n") : null;
  }

  /**
   * Reads a paragraph that ends, and empties it for the next one.
   *
   * @param paragraph  what was read of it, a line break for each {@code <br>}
   * @param paragraphs where it is added, unless it shows nothing
   * @return whether it could be read
   */
  private static boolean endParagraph(StringBuilder paragraph, List<String> paragraphs) {
    String text = StringUtils.strip(SPACES_AROUND_BREAK.matcher(paragraph).replaceAll("\n"), " ");
    paragraph.setLength(0);
    if (text.isEmpty()) {
      return true;
    }
    // the last break of a paragraph isn't shown
    String decoded = decode(StringUtils.removeEnd(text, "\n"));
    if (decoded == null) {
      return false;
    }
    paragraphs.add(decoded);
    return true;
  }

  /**
   * @param text a text with its entities
   * @return the text they stand for, or null when one isn't known, or stands
   *         for a line break, for a space that wouldn't be shown, or for a
   *         control character, which a browser shows as another one
   */
  private static String decode(String text) {
    Matcher entity = ENTITY.matcher(text);
    StringBuilder decoded = new StringBuilder();
    while (entity.find()) {
      String character = "&apos;".equals(entity.group()) ? "'" : HtmlUtils.htmlUnescape(entity.group());
      if (character.equals(entity.group()) || HTML_SPACES.matcher(character).matches()
          || character.chars().anyMatch(Character::isISOControl)) {
        return null;
      }
      entity.appendReplacement(decoded, Matcher.quoteReplacement(character));
    }
    return entity.appendTail(decoded).toString();
  }

}
