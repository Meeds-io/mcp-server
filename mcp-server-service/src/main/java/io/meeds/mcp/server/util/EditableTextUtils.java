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

import org.apache.commons.lang3.StringUtils;
import org.springframework.web.util.HtmlUtils;

/**
 * Turns the text of a tool call into the plain text its user edits on the
 * approval card, and back into what the tool takes (EXO-98632). A simple list is
 * edited as lines that start with a dash. A text that would lose something on
 * the way, bold or a link for instance, isn't editable.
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

  /** What an item of a list starts with, on its line. */
  private static final String  ITEM_START           = "- ";

  /** A line that is an item of a list, and what it says. */
  private static final Pattern ITEM_LINE            = Pattern.compile("[ \\t]*+-[ \\t]++(\\S.*+)", Pattern.DOTALL);

  private static final Pattern PLAIN_TAG            = Pattern.compile("<(/?(?:p|ul|li)|br\\s*+/?)\\s*+>", Pattern.CASE_INSENSITIVE);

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
   *         HTML and Markdown marks included, but for the lines that start
   *         with a dash, which are the items of a list, and several spaces in
   *         a row, which HTML shows as one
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
   * @return its paragraphs and its lists in HTML, its line breaks kept
   */
  private static String plainTextToHtml(String text) {
    // a pasted form feed or vertical tab is a space: a text that holds one in HTML isn't edited
    String typed = StringUtils.strip(text.replace("\r\n", "\n").replace('\r', '\n').replace('\f', ' ').replace('\u000B', ' '), "\n");
    return splitBlocks(typed).stream().map(EditableTextUtils::blockToHtml).collect(Collectors.joining());
  }

  /**
   * @param block a paragraph or a list, one of {@link #splitBlocks(String)}
   * @return the block in HTML
   */
  private static String blockToHtml(String block) {
    if (StringUtils.isBlank(block)) {
      return "<p><br></p>";
    } else if (ITEM_LINE.matcher(block).matches()) {
      return block.lines()
                  .map(item -> "<li>" + escape(item.substring(ITEM_START.length())) + "</li>")
                  .collect(Collectors.joining("", "<ul>", "</ul>"));
    }
    return "<p>" + escape(block).replace("\n", "<br>") + "</p>";
  }

  /**
   * @param text a plain text
   * @return its paragraphs and its lists, in order: a list needs no blank line
   *         around it, and each of its lines starts with {@link #ITEM_START}
   */
  private static List<String> splitBlocks(String text) {
    List<String> blocks = new ArrayList<>();
    for (String paragraph : text.split(PARAGRAPH_SEPARATOR, -1)) {
      List<String> lines = new ArrayList<>();
      boolean list = false;
      for (String line : paragraph.split("\n", -1)) {
        Matcher item = ITEM_LINE.matcher(line);
        boolean isItem = item.matches();
        if (isItem != list && !lines.isEmpty()) {
          blocks.add(String.join("\n", lines));
          lines.clear();
        }
        lines.add(isItem ? ITEM_START + item.group(1) : line);
        list = isItem;
      }
      blocks.add(String.join("\n", lines));
    }
    return blocks;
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
   *         paragraphs, line breaks and simple lists, or wouldn't come back the
   *         same
   */
  private static String htmlToPlainText(String html) {
    String text = new BlockReader().read(html);
    // a blank line is added around a list written with none
    return text == null
        || !String.join(PARAGRAPH_SEPARATOR, splitBlocks(text)).equals(new BlockReader().read(plainTextToHtml(text))) ? null : text;
  }

  /**
   * @param text a text with its entities
   * @return the text they stand for, or null when one isn't known, or stands
   *         for a line break or another control character, which a browser
   *         shows as something else
   */
  private static String decode(String text) {
    Matcher entity = ENTITY.matcher(text);
    StringBuilder decoded = new StringBuilder();
    while (entity.find()) {
      String character = "&apos;".equals(entity.group()) ? "'" : HtmlUtils.htmlUnescape(entity.group());
      if (character.equals(entity.group()) || character.chars().anyMatch(Character::isISOControl)) {
        return null;
      }
      entity.appendReplacement(decoded, Matcher.quoteReplacement(character));
    }
    return entity.appendTail(decoded).toString();
  }

  /**
   * Reads the paragraphs and the simple lists of a text in HTML. Anything else,
   * a list in a list or an item on two lines for instance, isn't read.
   */
  private static final class BlockReader {

    private final List<String>  blocks = new ArrayList<>();

    private final List<String>  items  = new ArrayList<>();

    /** What was read since the last tag of a block, a break for each br. */
    private final StringBuilder shown  = new StringBuilder();

    private boolean             inParagraph;

    private boolean             inList;

    private boolean             inItem;

    /**
     * @param html a text in HTML
     * @return its paragraphs and lists, a blank line between them, or null when
     *         it holds anything else
     */
    private String read(String html) {
      Matcher tag = PLAIN_TAG.matcher(html);
      int from = 0;
      while (from < html.length()) {
        int next = html.indexOf('<', from);
        shown.append(HTML_SPACES.matcher(html.substring(from, next < 0 ? html.length() : next)).replaceAll(" "));
        if (next < 0) {
          break;
        }
        if (!tag.region(next, html.length()).lookingAt() || !readTag(tag.group(1).toLowerCase(Locale.ROOT))) {
          return null;
        }
        from = tag.end();
      }
      return !inList && endParagraph() ? StringUtils.strip(String.join(PARAGRAPH_SEPARATOR, blocks), "\n") : null;
    }

    /**
     * @param tag a tag's name, a slash before the one of an end
     * @return whether it could be read where it is
     */
    private boolean readTag(String tag) {
      return switch (tag) {
      case "p" -> startBlock(true);
      case "/p" -> inParagraph && startBlock(false);
      case "ul" -> startList();
      case "/ul" -> endList();
      case "li" -> startItem();
      case "/li" -> endItem();
      default -> {
        shown.append('\n');
        yield true;
      }
      };
    }

    /**
     * Ends the paragraph being read, if any.
     *
     * @param  paragraph whether another one starts
     * @return           whether it could be read, and a block may start here
     */
    private boolean startBlock(boolean paragraph) {
      inParagraph = paragraph;
      return !inList && endParagraph();
    }

    /**
     * @return whether a list may start here: not in another one
     */
    private boolean startList() {
      boolean started = startBlock(false);
      inList = true;
      return started;
    }

    /**
     * @return whether an item may start here, with no text before it
     */
    private boolean startItem() {
      boolean started = inList && !inItem && showsNothing();
      shown.setLength(0);
      inItem = true;
      return started;
    }

    /**
     * @return whether an item ends here, and is a line with a text
     */
    private boolean endItem() {
      String item = inItem ? readShown() : null;
      inItem = false;
      if (StringUtils.isEmpty(item) || item.contains("\n")) {
        return false;
      }
      items.add(ITEM_START + item);
      return true;
    }

    /**
     * @return whether a list ends here, with no text after its last item
     */
    private boolean endList() {
      boolean ended = inList && !inItem && showsNothing();
      if (!items.isEmpty()) {
        blocks.add(String.join("\n", items));
      }
      items.clear();
      shown.setLength(0);
      inList = false;
      return ended;
    }

    /**
     * Adds the paragraph that ends to the blocks, unless it shows nothing.
     *
     * @return whether it could be read
     */
    private boolean endParagraph() {
      boolean empty = showsNothing();
      String paragraph = readShown();
      if (!empty && paragraph != null) {
        blocks.add(paragraph);
      }
      return paragraph != null;
    }

    /**
     * @return whether nothing but spaces was read since the last tag of a
     *         block: a wide space and a line break are shown
     */
    private boolean showsNothing() {
      return StringUtils.strip(shown.toString(), " ").isEmpty();
    }

    /**
     * @return the text read since the last tag of a block, null when it can't
     *         be, and empties it for the next one
     */
    private String readShown() {
      String text = StringUtils.strip(SPACES_AROUND_BREAK.matcher(shown).replaceAll("\n"), " ");
      shown.setLength(0);
      // the last break of a block isn't shown
      return decode(StringUtils.removeEnd(text, "\n"));
    }

  }

}
