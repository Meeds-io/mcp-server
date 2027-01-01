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
package io.meeds.mcp.server.tool;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import io.meeds.mcp.server.model.SimpleToolDefinition;
import io.meeds.mcp.server.model.ToolDefinitionUpgrade;
import io.meeds.mcp.server.util.McpToolUtils;

class ToolDefinitionUpgradesTest {

  /**
   * Every upgrade of this module names one of its tools, and replaces only
   * texts older than the shipped one: a digest of the shipped text would make
   * the upgrade replace nothing, and a misspelt name would leave the saved
   * definition of the tool it meant in place.
   */
  @Test
  void everyUpgradeNamesAShippedToolAndReplacesOnlyOlderTexts() {
    URL definitionsUrl = getClass().getClassLoader().getResource("ai-tool-definitions.json");
    URL upgradesUrl = getClass().getClassLoader().getResource("ai-tool-definition-upgrades.json");
    assertNotNull(definitionsUrl);
    assertNotNull(upgradesUrl);
    Map<String, SimpleToolDefinition> tools = McpToolUtils.parseToolDefinitions(definitionsUrl)
                                                          .stream()
                                                          .collect(Collectors.toMap(SimpleToolDefinition::getName,
                                                                                    Function.identity()));
    List<ToolDefinitionUpgrade> upgrades = McpToolUtils.parseToolDefinitionUpgrades(upgradesUrl);
    assertFalse(upgrades.isEmpty());
    for (ToolDefinitionUpgrade upgrade : upgrades) {
      SimpleToolDefinition tool = tools.get(upgrade.name());
      assertNotNull(tool, upgrade.name() + " is no tool of this module");
      assertFalse(upgrade.replacedDefinitions().isEmpty(), upgrade.name() + " replaces nothing");
      String shipped = McpToolUtils.definitionDigest(tool.getDescription(), tool.inputSchema());
      assertFalse(upgrade.replacedDefinitions().contains(shipped), upgrade.name() + " lists the digest of its shipped text");
    }
  }

  /**
   * The managed spaces' description that names the creation date reaches
   * every booted instance: each text a lineage shipped before it is listed
   * as replaced, the one without « (max 100) » that develop shipped and the
   * one with it that the feature branches shipped next (EXO-94746).
   */
  @Test
  void managedSpacesReplacesEveryTextShippedBeforeTheCreationDate() {
    URL upgradesUrl = getClass().getClassLoader().getResource("ai-tool-definition-upgrades.json");
    assertNotNull(upgradesUrl);
    List<String> replaced = McpToolUtils.parseToolDefinitionUpgrades(upgradesUrl)
                                        .stream()
                                        .filter(upgrade -> "get_managed_spaces".equals(upgrade.name()))
                                        .flatMap(upgrade -> upgrade.replacedDefinitions().stream())
                                        .toList();
    for (String limit : List.of("Limit of spaces to retrieve", "Limit of spaces to retrieve (max 100)")) {
      String schema = """
          {"type":"object","properties":{"query":{"type":"string","description":"Keyword search"},"offset":{"type":"integer","description":"Offset of spaces to retrieve"},"limit":{"type":"integer","description":"%s"}}}
          """.formatted(limit);
      assertTrue(replaced.contains(McpToolUtils.definitionDigest("Retrieve the list of spaces where the current user is a manager.", schema)),
                 "the text whose limit reads « " + limit + " » is not replaced");
    }
  }

  /**
   * The categories tool's description that points to the readable content
   * types reaches every booted instance: the text it shipped before is listed
   * as replaced (EXO-95724). The ai add-on lists its own former text under the
   * same name in its own file, which the server merges with this one, so the
   * test checks only that this module's digest is there.
   */
  @Test
  void categoriesContentTypesReplacesTheTextShippedBeforeTheReadableTypesPointer() {
    URL upgradesUrl = getClass().getClassLoader().getResource("ai-tool-definition-upgrades.json");
    assertNotNull(upgradesUrl);
    List<String> replaced = McpToolUtils.parseToolDefinitionUpgrades(upgradesUrl)
                                        .stream()
                                        .filter(upgrade -> "get_content_types".equals(upgrade.name()))
                                        .flatMap(upgrade -> upgrade.replacedDefinitions().stream())
                                        .toList();
    String former = "List the content types that can be categorized - the values to pass as content_type to "
        + "get_categories_of_content, add_content_to_category and remove_content_from_category (e.g. document, space, "
        + "activity). Note: email content is categorized through its own dedicated list_email_categories / "
        + "add_email_category / remove_email_category tools, so use those for email.";
    assertTrue(replaced.contains(McpToolUtils.definitionDigest(former, "{\"type\":\"object\",\"properties\":{}}")),
               "the categories text shipped before EXO-95724 is not replaced");
  }

  /**
   * The comment-edit tool's description, rewritten in the user's words with
   * the read-first rule (EXO-96257: an edit asked about « my previous comment »
   * found no tool), reaches every booted instance: the one-line text it
   * shipped before is listed as replaced.
   * Mutant: the digest changed.
   */
  @Test
  void updateCommentReplacesTheOneLineTextItShippedBefore() {
    URL upgradesUrl = getClass().getClassLoader().getResource("ai-tool-definition-upgrades.json");
    assertNotNull(upgradesUrl);
    List<String> replaced = McpToolUtils.parseToolDefinitionUpgrades(upgradesUrl)
                                        .stream()
                                        .filter(upgrade -> "update_comment".equals(upgrade.name()))
                                        .flatMap(upgrade -> upgrade.replacedDefinitions().stream())
                                        .toList();
    String former = "Update an existing activity's comment by its ID.";
    String formerSchema = "{\"type\":\"object\",\"properties\":{\"activity_comment_id\":{\"type\":\"integer\"},"
        + "\"comment\":{\"type\":\"string\"}},\"required\":[\"activity_comment_id\",\"comment\"]}";
    assertTrue(replaced.contains(McpToolUtils.definitionDigest(former, formerSchema)),
               "the comment-edit text shipped before EXO-96257 is not replaced");
  }

  /**
   * The space-members tool, which now takes joined_since (EXO-96624), reaches
   * every booted instance: the text it shipped before is listed as replaced.
   * Mutant: the digest changed.
   */
  @Test
  void spaceMembersReplacesTheTextItShippedBeforeTheJoinDate() {
    URL upgradesUrl = getClass().getClassLoader().getResource("ai-tool-definition-upgrades.json");
    assertNotNull(upgradesUrl);
    List<String> replaced = McpToolUtils.parseToolDefinitionUpgrades(upgradesUrl)
                                        .stream()
                                        .filter(upgrade -> "get_space_members".equals(upgrade.name()))
                                        .flatMap(upgrade -> upgrade.replacedDefinitions().stream())
                                        .toList();
    String former = "List the members of a space, each annotated with their roles in that space (MANAGER, REDACTOR, PUBLISHER, MEMBER).";
    String formerSchema = "{\"type\":\"object\",\"properties\":{"
        + "\"space_id\":{\"type\":\"integer\",\"description\":\"Identifier of the space\"},"
        + "\"offset\":{\"type\":\"integer\",\"description\":\"Offset of members to retrieve\"},"
        + "\"limit\":{\"type\":\"integer\",\"description\":\"Limit of members to retrieve (max 100)\"}},"
        + "\"required\":[\"space_id\"]}";
    assertTrue(replaced.contains(McpToolUtils.definitionDigest(former, formerSchema)),
               "the space-members text shipped before EXO-96624 is not replaced");
    String paged = "List the members of a space, each annotated with their roles in that space (MANAGER, REDACTOR, PUBLISHER, MEMBER). "
        + "Returns members, next_offset and has_more. A page can hold fewer members than the limit while more follow: to read the next page, "
        + "call again with next_offset as offset, as it is. The list has ended only when next_offset is absent and has_more is false.";
    String pagedSchema = "{\"type\":\"object\",\"properties\":{"
        + "\"space_id\":{\"type\":\"integer\",\"description\":\"Identifier of the space\"},"
        + "\"offset\":{\"type\":\"string\",\"description\":\"Leave it out for the first page, then the next_offset returned by the previous page, as it is: it is not a number to compute\"},"
        + "\"limit\":{\"type\":\"integer\",\"description\":\"Limit of members to retrieve (max 100)\"}},"
        + "\"required\":[\"space_id\"]}";
    assertTrue(replaced.contains(McpToolUtils.definitionDigest(paged, pagedSchema)),
               "the paged space-members text shipped before EXO-96624 is not replaced");
  }

  /**
   * The notifications tool, which now takes from_user and since (EXO-96880),
   * reaches every booted instance: the text it shipped before is listed as
   * replaced. Mutant: the digest changed.
   */
  @Test
  void notificationsReplacesTheTextItShippedBeforeThePersonFilter() {
    URL upgradesUrl = getClass().getClassLoader().getResource("ai-tool-definition-upgrades.json");
    assertNotNull(upgradesUrl);
    List<String> replaced = McpToolUtils.parseToolDefinitionUpgrades(upgradesUrl)
                                        .stream()
                                        .filter(upgrade -> "list_notifications".equals(upgrade.name()))
                                        .flatMap(upgrade -> upgrade.replacedDefinitions().stream())
                                        .toList();
    String former = "Retrieve the current user's web notifications, most recent first. Optionally return only unread ones "
        + "or filter by a notification plugin type (see get_notification_settings for valid plugin ids).";
    String formerSchema = "{\"type\":\"object\",\"properties\":{"
        + "\"only_unread\":{\"type\":\"boolean\",\"description\":\"When true, return only unread notifications\"},"
        + "\"plugin\":{\"type\":\"string\",\"description\":\"Optional notification plugin/type id to filter on\"},"
        + "\"offset\":{\"type\":\"integer\",\"description\":\"Offset of notifications to retrieve\"},"
        + "\"limit\":{\"type\":\"integer\",\"description\":\"Limit of notifications to retrieve (max 100)\"}}}";
    assertTrue(replaced.contains(McpToolUtils.definitionDigest(former, formerSchema)),
               "the notifications text shipped before EXO-96880 is not replaced");
  }

  /**
   * The since-days activities tool, which now takes author (EXO-96880),
   * reaches every booted instance: the text it shipped before is listed as
   * replaced. Mutant: the digest changed.
   */
  @Test
  void activitiesSinceDaysReplacesTheTextItShippedBeforeTheAuthorFilter() {
    URL upgradesUrl = getClass().getClassLoader().getResource("ai-tool-definition-upgrades.json");
    assertNotNull(upgradesUrl);
    List<String> replaced = McpToolUtils.parseToolDefinitionUpgrades(upgradesUrl)
                                        .stream()
                                        .filter(upgrade -> "get_activities_since_days".equals(upgrade.name()))
                                        .flatMap(upgrade -> upgrade.replacedDefinitions().stream())
                                        .toList();
    String former = "Retrieve a paginated list of activities (Also Known As 'posts') in a space (or all activities if space_id is null). "
        + "This will return the posted activities since the number of designated 'days'. At most 100, has_more when more match. "
        + "Compact items; get_activity for details.";
    String formerSchema = "{\"type\":\"object\",\"properties\":{\"space_id\":{\"type\":\"integer\"},\"days\":{\"type\":\"integer\"}}}";
    assertTrue(replaced.contains(McpToolUtils.definitionDigest(former, formerSchema)),
               "the since-days activities text shipped before EXO-96880 is not replaced");
  }

  /**
   * The join requests tool, which now lists every managed space without a
   * space (EXO-98003), reaches every booted instance: both texts it shipped
   * before are listed as replaced, the one whose limit reads « (max 100) »
   * and the one the releases up to 7.3.0-20261129 shipped without it.
   * Mutants: either digest removed or changed.
   */
  @Test
  void spaceJoinRequestsReplacesTheTextItShippedBeforeTheManagedSpacesListing() {
    URL upgradesUrl = getClass().getClassLoader().getResource("ai-tool-definition-upgrades.json");
    assertNotNull(upgradesUrl);
    List<String> replaced = McpToolUtils.parseToolDefinitionUpgrades(upgradesUrl)
                                        .stream()
                                        .filter(upgrade -> "list_space_join_requests".equals(upgrade.name()))
                                        .flatMap(upgrade -> upgrade.replacedDefinitions().stream())
                                        .toList();
    String former = "List the users who have requested to join a space and are awaiting validation. "
        + "The current user must be a manager of the space.";
    for (String limit : List.of("Limit of requests to retrieve", "Limit of requests to retrieve (max 100)")) {
      String formerSchema = "{\"type\":\"object\",\"properties\":{"
          + "\"space_id\":{\"type\":\"integer\",\"description\":\"Identifier of the space\"},"
          + "\"offset\":{\"type\":\"integer\",\"description\":\"Offset of requests to retrieve\"},"
          + "\"limit\":{\"type\":\"integer\",\"description\":\"" + limit + "\"}},"
          + "\"required\":[\"space_id\"]}";
      assertTrue(replaced.contains(McpToolUtils.definitionDigest(former, formerSchema)),
                 "the join requests text whose limit reads « " + limit + " » is not replaced");
    }
  }

  /**
   * The comments tool, which now takes newest_first (EXO-98780), reaches
   * every booted instance: the three texts it shipped before are listed as
   * replaced, the one whose limit is described, the one whose limit has no
   * description and the one of 7.2. Mutants: any digest removed or changed.
   */
  @Test
  void activityCommentsReplacesTheTextItShippedBeforeTheNewestFirstChoice() {
    URL upgradesUrl = getClass().getClassLoader().getResource("ai-tool-definition-upgrades.json");
    assertNotNull(upgradesUrl);
    List<String> replaced = McpToolUtils.parseToolDefinitionUpgrades(upgradesUrl)
                                        .stream()
                                        .filter(upgrade -> "get_activity_comments".equals(upgrade.name()))
                                        .flatMap(upgrade -> upgrade.replacedDefinitions().stream())
                                        .toList();
    String former = "Read the discussion under an activity (Also Known As 'post'): its comments and the replies to them, as a flat "
        + "paginated list in thread order. A reply carries `parent_comment_id`, the comment it answers, and follows that comment in "
        + "the list; a top-level comment has no `parent_comment_id`. `offset` and `limit` (default 10) count top-level comments only: "
        + "each page returns those comments together with all their replies, so lower `limit` to walk a long discussion page by page.";
    for (String limit : List.of("{\"type\":\"integer\",\"description\":\"Maximum number of top-level comments to retrieve (max 100)\"}",
                                "{\"type\":\"integer\"}")) {
      String formerSchema = "{\"type\":\"object\",\"properties\":{\"activity_id\":{\"type\":\"integer\"},"
          + "\"offset\":{\"type\":\"integer\"},"
          + "\"limit\":" + limit + "},"
          + "\"required\":[\"activity_id\"]}";
      assertTrue(replaced.contains(McpToolUtils.definitionDigest(former, formerSchema)),
                 "the comments text whose limit is " + limit + " is not replaced");
    }
    assertTrue(replaced.contains(McpToolUtils.definitionDigest("Retrieve a paginated list of comments for an activity (Also Known As 'post').",
                                                               "{\"type\":\"object\",\"properties\":{\"activity_id\":{\"type\":\"integer\"},"
                                                                   + "\"offset\":{\"type\":\"integer\"},\"limit\":{\"type\":\"integer\"}},"
                                                                   + "\"required\":[\"activity_id\"]}")),
               "the comments text of 7.2 is not replaced");
  }

}
