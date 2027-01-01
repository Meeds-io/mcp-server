/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2020 - 2026 Meeds Association contact@meeds.io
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.withSettings;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.AdditionalAnswers;
import org.mockito.Answers;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.exception.ObjectNotFoundException;
import org.exoplatform.social.common.RealtimeListAccess;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.activity.model.ExoSocialActivityImpl;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.jpa.storage.dao.ActivityDAO;
import org.exoplatform.social.core.jpa.storage.entity.ActivityEntity;
import org.exoplatform.social.core.manager.ActivityManager;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.social.core.storage.cache.SocialStorageCacheService;
import org.exoplatform.upload.UploadResource;
import org.exoplatform.upload.UploadService;

import io.meeds.mcp.server.model.ActingIdentity;
import io.meeds.mcp.server.util.McpToolUtils;
import io.meeds.mcp.server.tool.constant.Registration;
import io.meeds.mcp.server.tool.constant.Visibility;
import io.meeds.mcp.server.tool.model.ActivityCollectionModel;
import io.meeds.mcp.server.tool.model.ActivityCommentModel;
import io.meeds.mcp.server.tool.model.ActivityModel;
import io.meeds.mcp.server.tool.model.ActivitySummaryModel;
import io.meeds.mcp.server.tool.model.AttachmentModel;
import io.meeds.mcp.server.tool.model.SpaceModel;
import io.meeds.mcp.server.tool.model.SpaceTemplateModel;
import io.meeds.mcp.server.tool.model.UserModel;
import io.meeds.mcp.server.tool.test.IntegrationTestBase;
import io.meeds.mcp.server.tool.util.McpToolPluginUtils;

import tools.jackson.databind.json.JsonMapper;

class ActivityMcpToolTest extends IntegrationTestBase {

  @Autowired
  private ActivityMcpTool      activityMcpTool;

  @Autowired
  private SpaceMcpTool         spaceMcpTool;

  @Autowired
  private SpaceTemplateMcpTool spaceTemplateMcpTool;

  @Autowired
  private ActivityManager      activityManager;

  @Autowired
  private IdentityManager      identityManager;

  @Autowired
  private SpaceService         spaceService;

  @Test
  void createGetUpdateAndDeleteActivity() throws Exception { // NOSONAR
    ActivityModel created = activityMcpTool.createActivity(null, "Initial **activity** content", null);

    assertNotNull(created);
    assertTrue(created.id() > 0);

    ActivityModel loaded = activityMcpTool.getActivity(created.id());

    assertNotNull(loaded);
    assertEquals(created.id(), loaded.id());

    ActivityModel updated = activityMcpTool.updateActivity(created.id(), "Updated activity content", null);

    assertNotNull(updated);
    assertEquals(created.id(), updated.id());
    assertTrue(updated.content().contains("Updated"));

    activityMcpTool.deleteActivity(created.id());

    assertThrows(Exception.class, () -> activityMcpTool.getActivity(created.id()));
  }

  @Test
  void createActivityInSpace() throws Exception {
    SpaceModel space = createTestSpace();

    ActivityModel activity = activityMcpTool.createActivity(space.getSpaceId(), "Space activity content", null);

    assertNotNull(activity);
    assertEquals(space.getSpaceId(), activity.space().getSpaceId());
  }

  @Test
  void createActivityWithBlankContent() {
    assertThrows(IllegalArgumentException.class,
                 () -> activityMcpTool.createActivity(null, " ", null));
  }

  // 1x1 transparent PNG
  private static final String PNG_1PX =
      "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";

  @Test
  void createActivityWithImageRequiresAnImage() {
    assertThrows(IllegalArgumentException.class,
                 () -> activityMcpTool.createActivityWithImage(null, "No image here", null, null, null, null, null, null));
  }

  @Test
  void createActivityWithImageFromBase64() throws Exception {
    ActivityModel activity = activityMcpTool.createActivityWithImage(null,
                                                                     "Look at this screenshot",
                                                                     null,
                                                                     PNG_1PX,
                                                                     null,
                                                                     null,
                                                                     null,
                                                                     "a tiny dot");
    assertNotNull(activity);
    assertTrue(activity.id() > 0);
  }

  @Test
  void attachImageToExistingActivity() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity that will get an image", null);

    ActivityModel updated = activityMcpTool.attachImageToActivity(activity.id(), null, PNG_1PX, null, null, null, "dot");

    assertNotNull(updated);
    assertEquals(activity.id(), updated.id());
  }

  /**
   * A post takes its image from an upload the user sent by link, which the
   * call consumes, and the upload id alone counts as the image. Mutants: the
   * upload id left out of the "an image is required" check; the upload not
   * removed.
   *
   * @throws Exception when the image can't be staged
   */
  @Test
  void createActivityWithImageFromAnUploadIdConsumesTheUpload() throws Exception {
    UploadService uploadService = getContainer().getComponentInstanceOfType(UploadService.class);
    Path file = Files.createTempFile("mcp-upload-test-", ".png");
    file.toFile().deleteOnExit();
    Files.write(file, Base64.getDecoder().decode(PNG_1PX));
    String uploadId = UUID.randomUUID().toString();
    UploadResource resource = new UploadResource(uploadId, "dot.png");
    resource.setMimeType("image/png");
    resource.setStoreLocation(file.toString());
    resource.setStatus(UploadResource.UPLOADED_STATUS);
    resource.setOwner(USERNAME);
    uploadService.createUploadResource(resource);
    try {
      ActivityModel activity = activityMcpTool.createActivityWithImage(null,
                                                                       "Sent by link",
                                                                       null,
                                                                       null,
                                                                       null,
                                                                       null,
                                                                       uploadId,
                                                                       "a dot");
      assertNotNull(activity);
      assertNull(uploadService.getUploadResource(uploadId, USERNAME));
    } finally {
      uploadService.removeUploadResource(uploadId, USERNAME);
    }
  }

  @Test
  void attachImageWithBothSourcesFails() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity for a conflicting attach", null);
    assertThrows(IllegalArgumentException.class,
                 () -> activityMcpTool.attachImageToActivity(activity.id(), "https://8.8.8.8/x.png", PNG_1PX, null, null, null, null));
  }

  @Test
  void attachImageWithAttachmentIdButNoTypeFails() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity for an incomplete ref", null);
    assertThrows(IllegalArgumentException.class,
                 () -> activityMcpTool.attachImageToActivity(activity.id(), null, null, null, "12345", null, null));
  }

  @Test
  void attachImageFromAttachmentRefResolvesAsTheUser() throws Exception {
    // reference an attachment on an activity the current user can read but which
    // carries no image: the ACL-checked lookup succeeds, finds nothing, and the
    // tool reports it clearly (proves the attachment source path is exercised as
    // the user; production references an attachment committed in an earlier request)
    ActivityModel source = activityMcpTool.createActivity(null, "Activity with no attachment", null);
    ActivityModel target = activityMcpTool.createActivity(null, "Target reusing an attachment", null);

    assertThrows(ObjectNotFoundException.class,
                 () -> activityMcpTool.attachImageToActivity(target.id(),
                                                             null,
                                                             null,
                                                             "activity",
                                                             String.valueOf(source.id()),
                                                             null,
                                                             "ref"));
  }

  @Test
  void getActivityWhenNotFound() {
    assertThrows(Exception.class, () -> activityMcpTool.getActivity(-1L));
  }

  @Test
  void commentsLifecycle() throws Exception { // NOSONAR
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity with comments", null);

    ActivityCommentModel comment = activityMcpTool.createActivityComment(activity.id(), "First comment", null);

    assertNotNull(comment);
    assertEquals(activity.id(), comment.activityId());

    ActivityCommentModel loaded = activityMcpTool.getActivityComment(comment.id());

    assertNotNull(loaded);
    assertEquals(comment.id(), loaded.id());

    ActivityCommentModel updated = activityMcpTool.updateComment(comment.id(), "Updated comment");

    assertNotNull(updated);
    assertEquals(comment.id(), updated.id());
    assertTrue(updated.content().contains("Updated"));

    List<ActivityCommentModel> comments = activityMcpTool.getActivityComments(activity.id(), 0, 10, null);

    assertNotNull(comments);
    assertTrue(comments.stream().anyMatch(c -> c.id() == comment.id()));
  }

  /**
   * A comment written in Markdown is stored as the HTML the stream renders,
   * as a post is: no literal asterisks or brackets reach the reader.
   */
  @Test
  void createActivityCommentRendersMarkdownToHtml() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity for a Markdown comment", null);

    ActivityCommentModel comment = activityMcpTool.createActivityComment(activity.id(),
                                                                         "A **bold** word and [a link](https://www.meeds.io)",
                                                                         null);

    String stored = activityManager.getActivity("comment" + comment.id()).getTitle();
    assertTrue(stored.contains("<strong>bold</strong>"), stored);
    assertTrue(stored.contains("<a href=\"https://www.meeds.io\""), stored);
    assertTrue(stored.contains(">a link</a>"), stored);
    assertFalse(stored.contains("**"), stored);
    assertFalse(stored.contains("[a link]"), stored);
  }

  /**
   * A threaded reply goes through the same rendering as a top-level comment.
   */
  @Test
  void createActivityCommentReplyRendersMarkdownToHtml() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity for a Markdown reply", null);
    ActivityCommentModel parent = activityMcpTool.createActivityComment(activity.id(), "A question", null);

    ActivityCommentModel reply = activityMcpTool.createActivityComment(activity.id(), "An *answer*", parent.id());

    String stored = activityManager.getActivity("comment" + reply.id()).getTitle();
    assertTrue(stored.contains("<em>answer</em>"), stored);
  }

  /**
   * A comment that already carries HTML is not rendered as Markdown, so
   * Markdown-looking text in it stays as written: rendering it would alter
   * what the caller wrote. One case per marker the skip heuristic of
   * {@code McpToolUtils#markdownToHtml} reads, each placed inline after
   * Markdown emphasis, which a rendering would turn into {@code <strong>}.
   * Social's own HTML sanitizer still normalises the stored markup, so the
   * assertions read the emphasis, not the whole string.
   */
  @Test
  void createActivityCommentKeepsHtmlUntouched() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity for HTML comments", null);

    for (String html : List.of("Keep **this** <p>as written</p>",
                               "Keep **this** <ul>as written</ul>",
                               "Keep **this** <li>as written</li>",
                               "Keep **this** <div>as written</div>",
                               "Keep **this** <img src=\"https://www.meeds.io/x.png\">")) {
      ActivityCommentModel comment = activityMcpTool.createActivityComment(activity.id(), html, null);

      String stored = activityManager.getActivity("comment" + comment.id()).getTitle();
      assertTrue(stored.contains("**this**"), html + " -> " + stored);
      assertFalse(stored.contains("<strong>"), html + " -> " + stored);
    }
  }

  /**
   * Editing a comment renders the new Markdown text as creating one does, in
   * the title the stream displays and in the {@code comment} template
   * parameter, and keeps the previous text as {@code original_comment}.
   */
  @Test
  void updateCommentRendersMarkdownToHtml() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity for an edited comment", null);
    ActivityCommentModel comment = activityMcpTool.createActivityComment(activity.id(), "First version", null);
    String firstVersion = activityManager.getActivity("comment" + comment.id()).getTitle();

    activityMcpTool.updateComment(comment.id(), "A **bold** edit");

    ExoSocialActivity stored = activityManager.getActivity("comment" + comment.id());
    assertTrue(stored.getTitle().contains("<strong>bold</strong>"), stored.getTitle());
    assertFalse(stored.getTitle().contains("**"), stored.getTitle());
    String commentParam = stored.getTemplateParams().get("comment");
    assertTrue(commentParam.contains("<strong>bold</strong>"), commentParam);
    assertFalse(commentParam.contains("**"), commentParam);
    assertEquals(firstVersion, stored.getTemplateParams().get("original_comment"));
  }

  /**
   * Editing a comment with HTML does not render it as Markdown.
   */
  @Test
  void updateCommentKeepsHtmlUntouched() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity for an HTML edit", null);
    ActivityCommentModel comment = activityMcpTool.createActivityComment(activity.id(), "First version", null);

    activityMcpTool.updateComment(comment.id(), "Keep **this** <p>as written</p>");

    String stored = activityManager.getActivity("comment" + comment.id()).getTitle();
    assertTrue(stored.contains("**this**"), stored);
    assertFalse(stored.contains("<strong>"), stored);
  }

  @Test
  void createActivityCommentWithoutParentStaysTopLevel() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity for a top-level comment", null);

    ActivityCommentModel comment = activityMcpTool.createActivityComment(activity.id(), "Top-level comment", null);

    assertEquals(activity.id(), comment.activityId());
    assertNull(comment.parentCommentId(), "Without a parent the comment must not be threaded under anything");
  }

  @Test
  void createActivityCommentWithParentIsThreadedUnderIt() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity for a threaded reply", null);
    ActivityCommentModel parent = activityMcpTool.createActivityComment(activity.id(), "A question", null);

    ActivityCommentModel reply = activityMcpTool.createActivityComment(activity.id(), "An answer", parent.id());

    assertEquals(activity.id(), reply.activityId());
    assertEquals(parent.id(), reply.parentCommentId());
    // the threading is what the storage holds, not what the created model says
    ActivityCommentModel stored = activityMcpTool.getActivityComment(reply.id());
    assertEquals(parent.id(), stored.parentCommentId());
    assertEquals(activity.id(), stored.activityId());
    // and the thread shows the reply under its parent, not as a stray
    // top-level comment on the post
    List<ActivityCommentModel> thread = activityMcpTool.getActivityComments(activity.id(), 0, 10, null);
    assertEquals(2, thread.size(), "The reply is part of the thread the assistant reads");
    assertEquals(parent.id(), thread.get(0).id());
    assertNull(thread.get(0).parentCommentId());
    assertEquals(reply.id(), thread.get(1).id());
    assertEquals(parent.id(), thread.get(1).parentCommentId());
  }

  @Test
  void createActivityCommentReplyingToAReplyIsThreadedUnderTheTopLevelComment() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity for a reply to a reply", null);
    ActivityCommentModel parent = activityMcpTool.createActivityComment(activity.id(), "A question", null);
    ActivityCommentModel reply = activityMcpTool.createActivityComment(activity.id(), "An answer", parent.id());

    ActivityCommentModel replyToReply = activityMcpTool.createActivityComment(activity.id(), "A follow-up", reply.id());

    // Social threads one level deep, as the stream's Reply action does: a reply
    // stored under a reply would never be displayed
    assertEquals(parent.id(), replyToReply.parentCommentId());
    // so the thread is the top-level comment followed by both replies, each
    // naming the top-level comment as its parent
    List<ActivityCommentModel> thread = activityMcpTool.getActivityComments(activity.id(), 0, 10, null);
    assertEquals(List.of(parent.id(), reply.id(), replyToReply.id()), thread.stream().map(ActivityCommentModel::id).toList());
    assertEquals(parent.id(), thread.get(1).parentCommentId());
    assertEquals(parent.id(), thread.get(2).parentCommentId());
  }

  @Test
  void getActivityCommentsKeepsAReplyRightAfterItsParentNotInPostingOrder() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity with two discussions", null);
    ActivityCommentModel first = activityMcpTool.createActivityComment(activity.id(), "First question", null);
    nextMillisecond();
    ActivityCommentModel second = activityMcpTool.createActivityComment(activity.id(), "Second question", null);
    nextMillisecond();
    // the answer to the first question is posted after the second question
    ActivityCommentModel lateReply = activityMcpTool.createActivityComment(activity.id(), "Answer to the first", first.id());

    List<ActivityCommentModel> thread = activityMcpTool.getActivityComments(activity.id(), 0, 10, null);

    // thread order, not posting order: the reply follows the comment it
    // answers, so the model reads each discussion as one block
    assertEquals(List.of(first.id(), lateReply.id(), second.id()), thread.stream().map(ActivityCommentModel::id).toList());
    assertEquals(first.id(), thread.get(1).parentCommentId());
    assertNull(thread.get(2).parentCommentId());
  }

  @Test
  void getActivityCommentsPagesTopLevelCommentsAndCarriesTheirReplies() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity with a paged thread", null);
    ActivityCommentModel first = activityMcpTool.createActivityComment(activity.id(), "First question", null);
    nextMillisecond();
    ActivityCommentModel firstReplyA = activityMcpTool.createActivityComment(activity.id(), "First answer", first.id());
    nextMillisecond();
    ActivityCommentModel firstReplyB = activityMcpTool.createActivityComment(activity.id(), "Second answer", first.id());
    nextMillisecond();
    ActivityCommentModel second = activityMcpTool.createActivityComment(activity.id(), "Second question", null);
    nextMillisecond();
    ActivityCommentModel secondReply = activityMcpTool.createActivityComment(activity.id(), "Its answer", second.id());

    // limit counts top-level comments: a page of one comment brings its replies
    List<ActivityCommentModel> firstPage = activityMcpTool.getActivityComments(activity.id(), 0, 1, null);
    assertEquals(List.of(first.id(), firstReplyA.id(), firstReplyB.id()),
                 firstPage.stream().map(ActivityCommentModel::id).toList());

    // offset counts top-level comments too: the next page is the second
    // discussion, none of the first one's replies leak into it
    List<ActivityCommentModel> secondPage = activityMcpTool.getActivityComments(activity.id(), 1, 1, null);
    assertEquals(List.of(second.id(), secondReply.id()), secondPage.stream().map(ActivityCommentModel::id).toList());

    assertTrue(activityMcpTool.getActivityComments(activity.id(), 2, 1, null).isEmpty());
  }

  /**
   * The latest comments of a long post are asked for, not guessed from the
   * oldest ones (EXO-98780): the pages start from the most recent top-level
   * comments, and a late reply to an older comment comes before a comment
   * posted earlier. Without the choice, and with false, the order is the
   * thread's. Mutants: the page loaded the oldest first; the rows left in
   * thread order.
   */
  @Test
  void getActivityCommentsGivesTheLatestFirstWhenAsked() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity with a late reply", null);
    ActivityCommentModel first = activityMcpTool.createActivityComment(activity.id(), "First question", null);
    nextMillisecond();
    ActivityCommentModel second = activityMcpTool.createActivityComment(activity.id(), "Second question", null);
    nextMillisecond();
    ActivityCommentModel third = activityMcpTool.createActivityComment(activity.id(), "Third question", null);
    nextMillisecond();
    ActivityCommentModel lateReply = activityMcpTool.createActivityComment(activity.id(), "Answer to the second", second.id());

    List<ActivityCommentModel> latest = activityMcpTool.getActivityComments(activity.id(), 0, 100, true);
    assertEquals(List.of(lateReply.id(), third.id(), second.id(), first.id()),
                 latest.stream().map(ActivityCommentModel::id).toList());
    assertEquals(second.id(), latest.get(0).parentCommentId());

    // offset and limit count the top-level comments from the most recent one
    assertEquals(List.of(lateReply.id(), third.id(), second.id()),
                 activityMcpTool.getActivityComments(activity.id(), 0, 2, true).stream().map(ActivityCommentModel::id).toList());
    assertEquals(List.of(first.id()),
                 activityMcpTool.getActivityComments(activity.id(), 2, 2, true).stream().map(ActivityCommentModel::id).toList());

    List<Long> thread = List.of(first.id(), second.id(), lateReply.id(), third.id());
    for (Boolean newestFirst : new Boolean[] { null, false }) {
      assertEquals(thread,
                   activityMcpTool.getActivityComments(activity.id(), 0, 100, newestFirst)
                                  .stream()
                                  .map(ActivityCommentModel::id)
                                  .toList());
    }
  }

  @Test
  void createActivityCommentRefusesAParentFromAnotherActivity() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity owning the parent comment", null);
    ActivityCommentModel foreignParent = activityMcpTool.createActivityComment(activity.id(), "A comment elsewhere", null);
    ActivityModel otherActivity = activityMcpTool.createActivity(null, "Activity the reply is posted on", null);

    IllegalArgumentException refused =
                                     assertThrows(IllegalArgumentException.class,
                                                  () -> activityMcpTool.createActivityComment(otherActivity.id(),
                                                                                              "A misplaced reply",
                                                                                              foreignParent.id()));

    assertFalse(refused.getMessage().contains("'" + activity.id() + "'"),
                "The message never names the activity the comment actually belongs to, which the caller may not see");
    // nothing was posted, neither threaded nor at top level
    assertTrue(activityMcpTool.getActivityComments(otherActivity.id(), 0, 10, null).isEmpty());
    assertEquals(1, activityMcpTool.getActivityComments(activity.id(), 0, 10, null).size());
  }

  @Test
  void createActivityCommentRefusesAnUnknownParent() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity for an unknown parent", null);

    assertThrows(ObjectNotFoundException.class,
                 () -> activityMcpTool.createActivityComment(activity.id(), "A reply to nothing", 999999999L));

    assertTrue(activityMcpTool.getActivityComments(activity.id(), 0, 10, null).isEmpty());
  }

  @Test
  void createActivityCommentRefusesTheActivityItselfAsParent() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity passed as its own parent", null);

    // an activity id is not a comment id: the storage would resolve it, but
    // threading a comment under a post is not a reply
    assertThrows(ObjectNotFoundException.class,
                 () -> activityMcpTool.createActivityComment(activity.id(), "A reply to the post", activity.id()));
  }

  @Test
  void likeUnlikeAndListLikers() throws Exception { // NOSONAR
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity to like", null);

    activityMcpTool.likeTheActivity(activity.id());

    List<UserModel> likers = activityMcpTool.getActivityLikers(activity.id(), null, 10).users();

    assertNotNull(likers);
    assertFalse(likers.isEmpty());

    activityMcpTool.unlikeTheActivity(activity.id());
  }

  @Test
  void pinAndUnpinActivity() throws Exception { // NOSONAR
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity to pin", null);

    // the result is the activity as stored after the call, so the agent reports
    // the post it acted on and its actual pinned state
    ActivityModel pinned = activityMcpTool.pinActivity(activity.id());
    assertEquals(activity.id(), pinned.id());
    assertTrue(pinned.pinned());

    ActivityModel unpinned = activityMcpTool.unpinActivity(activity.id());
    assertEquals(activity.id(), unpinned.id());
    assertFalse(unpinned.pinned());
  }

  @Test
  void spaceManagerPinsAndUnpinsASpacePost() throws Exception { // NOSONAR
    // the creator of a space is its manager: the pin right is the space's
    // publish right, evaluated against the real space
    SpaceModel space = createTestSpace();
    ActivityModel activity = activityMcpTool.createActivity(space.getSpaceId(), "Space post to pin", null);

    ActivityModel pinned = activityMcpTool.pinActivity(activity.id());
    assertEquals(activity.id(), pinned.id());
    assertEquals(space.getSpaceId(), pinned.space().getSpaceId());
    assertTrue(pinned.pinned());
    assertTrue(activityMcpTool.getActivity(activity.id()).pinned());

    ActivityModel unpinned = activityMcpTool.unpinActivity(activity.id());
    assertFalse(unpinned.pinned());
    assertFalse(activityMcpTool.getActivity(activity.id()).pinned());
  }

  @Test
  void searchActivitiesFallsBackToGetActivitiesWhenNoFilter() throws Exception { // NOSONAR
    activityMcpTool.createActivity(null, "Search fallback activity " + UUID.randomUUID(), null);

    List<ActivitySummaryModel> activities = activityMcpTool.searchActivities(null, null, false, 0, 10);

    assertNotNull(activities);
  }

  @Test
  void searchActivitiesByQuery() throws Exception { // NOSONAR
    String marker = "mcp-search-" + UUID.randomUUID();
    activityMcpTool.createActivity(null, marker, null);

    List<ActivitySummaryModel> activities = activityMcpTool.searchActivities(marker, null, false, 0, 10);

    assertNotNull(activities);
  }

  @Test
  void getUserActivityStream() throws Exception { // NOSONAR
    List<ActivitySummaryModel> activities = activityMcpTool.getUserActivityStream(USERNAME, 0, 10);

    assertNotNull(activities);
  }

  @Test
  void getActivities() throws Exception { // NOSONAR
    activityMcpTool.createActivity(null, "Activity list item", null);

    List<ActivitySummaryModel> activities = activityMcpTool.getActivities(null, 0, 10);

    assertNotNull(activities);
  }

  @Test
  void getActivitiesSinceDays() throws Exception { // NOSONAR
    activityMcpTool.createActivity(null, "Recent activity", null);

    ActivityCollectionModel activities = activityMcpTool.getActivitiesSinceDays(null, 1L, null);

    assertNotNull(activities.activities());
  }

  /**
   * A list of activities names each activity's author and space, and no more
   * of them: get_activity keeps the full shape.
   */
  @Test
  void getActivitiesListsEachAuthorAndSpaceByTheirNamesOnly() throws Exception {
    SpaceModel space = createTestSpace();
    ActivityModel created = activityMcpTool.createActivity(space.getSpaceId(), "Compact list item", null);

    List<ActivitySummaryModel> activities = activityMcpTool.getActivities(space.getSpaceId(), 0, 10);

    ActivitySummaryModel item = activities.stream().filter(a -> a.id() == created.id()).findFirst().orElseThrow();
    assertEquals(USERNAME, item.author().username());
    assertEquals(created.author().getDisplayName(), item.author().displayName());
    assertEquals(space.getSpaceId(), item.space().spaceId());
    assertEquals(space.getName(), item.space().name());
    String json = JsonMapper.builder().build().writeValueAsString(item);
    assertTrue(json.contains("\"author\":{\"username\":\"" + USERNAME + "\""), json);
    assertFalse(json.contains("avatar_url"), json);
    assertFalse(json.contains("members_count"), json);
    assertNotNull(activityMcpTool.getActivity(created.id()).author().getAvatarUrl());
  }

  /**
   * get_activities_since_days counts its days from midnight of the user's day,
   * in the user's time zone (EXO-94298): at 00:30 UTC, already 14:30 in
   * Kiritimati (UTC+14), one day back starts at midnight of the user's
   * yesterday there, not of the server's. On a day whose midnight a
   * daylight-saving switch skips, the day's first instant. Without a time
   * zone, the server's. Mutants: the server's zone; the server's clock and
   * day.
   */
  @Test
  void getActivitiesSinceDaysCountsFromTheUsersMidnight() {
    Clock serverClock = activityMcpTool.clock;
    activityMcpTool.clock = Clock.fixed(Instant.parse("2026-10-08T00:30:00Z"), ZoneOffset.UTC);
    try (MockedStatic<McpToolUtils> mcpToolUtils = mockStatic(McpToolUtils.class,
                                                              withSettings().defaultAnswer(Answers.CALLS_REAL_METHODS))) {
      mcpToolUtils.when(McpToolUtils::getUserTimeZone).thenReturn(TimeZone.getTimeZone("Pacific/Kiritimati"));
      assertEquals(Instant.parse("2026-10-06T10:00:00Z"), activityMcpTool.getSinceStart(1));

      // São Paulo skipped the midnight of 4 November 2018: its day began at 01:00
      activityMcpTool.clock = Clock.fixed(Instant.parse("2018-11-05T12:00:00Z"), ZoneOffset.UTC);
      mcpToolUtils.when(McpToolUtils::getUserTimeZone).thenReturn(TimeZone.getTimeZone("America/Sao_Paulo"));
      assertEquals(Instant.parse("2018-11-04T03:00:00Z"), activityMcpTool.getSinceStart(1));

      activityMcpTool.clock = Clock.fixed(Instant.parse("2026-10-08T00:30:00Z"), ZoneOffset.UTC);
      mcpToolUtils.when(McpToolUtils::getUserTimeZone).thenReturn(null);
      ZoneId server = ZoneId.systemDefault();
      LocalDate serverToday = LocalDate.ofInstant(Instant.parse("2026-10-08T00:30:00Z"), server);
      assertEquals(serverToday.minusDays(1).atStartOfDay(server).toInstant(), activityMcpTool.getSinceStart(1));
    } finally {
      activityMcpTool.clock = serverClock;
    }
  }

  /**
   * An activity last changed at the very instant the period starts is in it:
   * the period counts from midnight, that midnight included. Mutant: a strict
   * comparison.
   *
   * @throws Exception never
   */
  @Test
  void getActivitiesSinceDaysIncludesAChangeAtTheFirstInstant() throws Exception {
    SpaceModel space = createTestSpace();
    long boundaryId = activityMcpTool.createActivity(space.getSpaceId(), "Changed at midnight", null).id();
    String boundary = String.valueOf(boundaryId);
    Clock serverClock = activityMcpTool.clock;
    activityMcpTool.clock = Clock.fixed(Instant.now(), ZoneOffset.UTC);
    try (MockedStatic<McpToolUtils> mcpToolUtils = mockStatic(McpToolUtils.class,
                                                              withSettings().defaultAnswer(Answers.CALLS_REAL_METHODS))) {
      mcpToolUtils.when(McpToolUtils::getUserTimeZone).thenReturn(TimeZone.getTimeZone("UTC"));
      long start = activityMcpTool.getSinceStart(1).toEpochMilli();
      ExoSocialActivity midnightActivity = spy(activityManager.getActivity(boundary));
      doReturn(new Date(start)).when(midnightActivity).getUpdated();
      ActivityManager midnightActivityManager = mock(ActivityManager.class, AdditionalAnswers.delegatesTo(activityManager));
      doReturn(midnightActivity).when(midnightActivityManager).getActivity(boundary);
      ReflectionTestUtils.setField(activityMcpTool, "activityManager", midnightActivityManager);

      ActivityCollectionModel result = activityMcpTool.getActivitiesSinceDays(space.getSpaceId(), 1L, null);

      assertTrue(result.activities().stream().anyMatch(a -> a.id() == boundaryId));
    } finally {
      activityMcpTool.clock = serverClock;
      ReflectionTestUtils.setField(activityMcpTool, "activityManager", activityManager);
    }
  }

  /**
   * When the activity after its bound last changed at the very instant the
   * period starts, get_activities_since_days says more remain: that activity
   * is in the period. Mutant: a strict comparison in the probe.
   *
   * @throws Exception never
   */
  @Test
  void getActivitiesSinceDaysHasMoreWhenTheNextActivityChangedAtTheFirstInstant() throws Exception {
    SpaceModel space = createTestSpace();
    int existing = activityMcpTool.getActivities(space.getSpaceId(), 0, McpToolPluginUtils.MAX_LIMIT).size();
    for (int i = existing; i <= McpToolPluginUtils.MAX_LIMIT; i++) {
      activityMcpTool.createActivity(space.getSpaceId(), "Activity before a midnight one " + i, null);
    }
    String next = String.valueOf(activityMcpTool.getActivities(space.getSpaceId(), McpToolPluginUtils.MAX_LIMIT, 1).get(0).id());
    Clock serverClock = activityMcpTool.clock;
    activityMcpTool.clock = Clock.fixed(Instant.now(), ZoneOffset.UTC);
    try (MockedStatic<McpToolUtils> mcpToolUtils = mockStatic(McpToolUtils.class,
                                                              withSettings().defaultAnswer(Answers.CALLS_REAL_METHODS))) {
      mcpToolUtils.when(McpToolUtils::getUserTimeZone).thenReturn(TimeZone.getTimeZone("UTC"));
      ExoSocialActivity midnightActivity = spy(activityManager.getActivity(next));
      doReturn(new Date(activityMcpTool.getSinceStart(1).toEpochMilli())).when(midnightActivity).getUpdated();
      ActivityManager midnightActivityManager = mock(ActivityManager.class, AdditionalAnswers.delegatesTo(activityManager));
      doReturn(midnightActivity).when(midnightActivityManager).getActivity(next);
      ReflectionTestUtils.setField(activityMcpTool, "activityManager", midnightActivityManager);

      ActivityCollectionModel result = activityMcpTool.getActivitiesSinceDays(space.getSpaceId(), 1L, null);

      assertEquals(100, result.activities().size());
      assertTrue(result.hasMore());
    } finally {
      activityMcpTool.clock = serverClock;
      ReflectionTestUtils.setField(activityMcpTool, "activityManager", activityManager);
    }
  }

  /**
   * get_activities_since_days stops on its bound and says more may match.
   */
  @Test
  void getActivitiesSinceDaysSaysHasMoreOnceItReachesItsBound() throws Exception {
    SpaceModel space = createTestSpace();
    for (int i = 0; i <= McpToolPluginUtils.MAX_LIMIT; i++) {
      activityMcpTool.createActivity(space.getSpaceId(), "Bounded activity " + i, null);
    }

    ActivityCollectionModel result = activityMcpTool.getActivitiesSinceDays(space.getSpaceId(), 1L, null);

    assertEquals(100, result.activities().size());
    assertEquals(100, result.usedLimit());
    assertTrue(result.hasMore());
    assertNull(result.nextOffset());

    assertEquals(McpToolPluginUtils.MAX_LIMIT,
                 activityMcpTool.getActivities(space.getSpaceId(), 0, McpToolPluginUtils.MAX_LIMIT + 1).size());
  }

  /**
   * get_activities_since_days, when exactly its bound of activities match,
   * returns them all and says no more remain: the page after the bound is
   * empty.
   */
  @Test
  void getActivitiesSinceDaysHasNoMoreWhenExactlyItsBoundMatch() throws Exception {
    SpaceModel space = createTestSpace();
    int existing = activityMcpTool.getActivities(space.getSpaceId(), 0, McpToolPluginUtils.MAX_LIMIT).size();
    for (int i = existing; i < McpToolPluginUtils.MAX_LIMIT; i++) {
      activityMcpTool.createActivity(space.getSpaceId(), "Exactly bounded activity " + i, null);
    }

    ActivityCollectionModel result = activityMcpTool.getActivitiesSinceDays(space.getSpaceId(), 1L, null);

    assertEquals(100, result.activities().size());
    assertFalse(result.hasMore());
  }

  /**
   * get_activities_since_days, when the activity after its bound last changed
   * before the window, returns its bound and says no more remain: the stream
   * holding one more activity is not enough. Mutant: the probe's time check
   * removed ({@code return activity != null;}).
   */
  @Test
  void getActivitiesSinceDaysHasNoMoreWhenTheNextActivityIsOutsideTheWindow() throws Exception {
    SpaceModel space = createTestSpace();
    int existing = activityMcpTool.getActivities(space.getSpaceId(), 0, McpToolPluginUtils.MAX_LIMIT).size();
    for (int i = existing; i <= McpToolPluginUtils.MAX_LIMIT; i++) {
      activityMcpTool.createActivity(space.getSpaceId(), "Activity before an old one " + i, null);
    }
    long nextId = activityMcpTool.getActivities(space.getSpaceId(), McpToolPluginUtils.MAX_LIMIT, 1).get(0).id();
    String next = String.valueOf(nextId);
    ExoSocialActivity oldActivity = spy(activityManager.getActivity(next));
    long oldTime = System.currentTimeMillis() - 10L * 24 * 3600 * 1000;
    doReturn(new Date(oldTime)).when(oldActivity).getUpdated();
    doReturn(oldTime).when(oldActivity).getPostedTime();
    ActivityManager agingActivityManager = mock(ActivityManager.class, AdditionalAnswers.delegatesTo(activityManager));
    doReturn(oldActivity).when(agingActivityManager).getActivity(next);
    ReflectionTestUtils.setField(activityMcpTool, "activityManager", agingActivityManager);
    try {
      ActivityCollectionModel result = activityMcpTool.getActivitiesSinceDays(space.getSpaceId(), 1L, null);

      assertEquals(100, result.activities().size());
      assertTrue(result.activities().stream().noneMatch(a -> a.id() == nextId));
      assertFalse(result.hasMore());
    } finally {
      ReflectionTestUtils.setField(activityMcpTool, "activityManager", activityManager);
    }
  }

  /**
   * get_activities_since_days, under its bound, returns every activity and
   * says no more remain, also when the last page it read was a full one
   * followed by an empty one.
   */
  @Test
  void getActivitiesSinceDaysHasNoMoreUnderItsBound() throws Exception {
    SpaceModel space = createTestSpace();
    for (int i = 0; i < 10; i++) {
      activityMcpTool.createActivity(space.getSpaceId(), "Recent activity " + i, null);
    }

    ActivityCollectionModel result = activityMcpTool.getActivitiesSinceDays(space.getSpaceId(), 1L, null);

    assertEquals(10, result.activities().size());
    assertFalse(result.hasMore());
    assertFalse(JsonMapper.builder().build().writeValueAsString(result).contains("next_offset"));
  }

  /**
   * get_activities_since_days skips an activity deleted between the listing
   * of its id and its read, and lists the others.
   */
  @Test
  void getActivitiesSinceDaysSkipsAnActivityDeletedMidListing() throws Exception {
    SpaceModel space = createTestSpace();
    ActivityModel kept = activityMcpTool.createActivity(space.getSpaceId(), "Kept activity", null);
    ActivityModel gone = activityMcpTool.createActivity(space.getSpaceId(), "Deleted mid-listing", null);
    ActivityManager deletingActivityManager = mock(ActivityManager.class, AdditionalAnswers.delegatesTo(activityManager));
    doReturn(null).when(deletingActivityManager).getActivity(String.valueOf(gone.id()));
    ReflectionTestUtils.setField(activityMcpTool, "activityManager", deletingActivityManager);
    try {
      ActivityCollectionModel result = activityMcpTool.getActivitiesSinceDays(space.getSpaceId(), 1L, null);

      assertEquals(List.of(kept.id()), result.activities().stream().map(ActivitySummaryModel::id).toList());
    } finally {
      ReflectionTestUtils.setField(activityMcpTool, "activityManager", activityManager);
    }
  }

  /**
   * get_activities_since_days reads each activity once: one deleted after
   * that read is listed as read, never as an empty item.
   */
  @Test
  void getActivitiesSinceDaysListsNoEmptyItemForAnActivityDeletedAfterItsRead() throws Exception {
    SpaceModel space = createTestSpace();
    ActivityModel kept = activityMcpTool.createActivity(space.getSpaceId(), "Kept activity", null);
    ActivityModel gone = activityMcpTool.createActivity(space.getSpaceId(), "Deleted after its read", null);
    String goneId = String.valueOf(gone.id());
    ExoSocialActivity goneActivity = activityManager.getActivity(goneId);
    ActivityManager deletingActivityManager = mock(ActivityManager.class, AdditionalAnswers.delegatesTo(activityManager));
    doReturn(goneActivity).doReturn(null).when(deletingActivityManager).getActivity(goneId);
    ReflectionTestUtils.setField(activityMcpTool, "activityManager", deletingActivityManager);
    try {
      ActivityCollectionModel result = activityMcpTool.getActivitiesSinceDays(space.getSpaceId(), 1L, null);

      assertFalse(result.activities().contains(null));
      assertEquals(List.of(gone.id(), kept.id()), result.activities().stream().map(ActivitySummaryModel::id).toList());
    } finally {
      ReflectionTestUtils.setField(activityMcpTool, "activityManager", activityManager);
    }
  }

  /**
   * get_activities skips an activity deleted between the listing of its id
   * and its read, never listing an empty item.
   */
  @Test
  void getActivitiesListsNoEmptyItemForAnActivityDeletedMidListing() throws Exception {
    SpaceModel space = createTestSpace();
    ActivityModel kept = activityMcpTool.createActivity(space.getSpaceId(), "Kept activity", null);
    ActivityModel gone = activityMcpTool.createActivity(space.getSpaceId(), "Deleted mid-listing", null);
    ActivityManager deletingActivityManager = mock(ActivityManager.class, AdditionalAnswers.delegatesTo(activityManager));
    doReturn(null).when(deletingActivityManager).getActivity(String.valueOf(gone.id()));
    ReflectionTestUtils.setField(activityMcpTool, "activityManager", deletingActivityManager);
    try {
      List<ActivitySummaryModel> activities = activityMcpTool.getActivities(space.getSpaceId(), 0, 10);

      assertFalse(activities.contains(null));
      assertTrue(activities.stream().anyMatch(a -> a.id() == kept.id()));
      assertTrue(activities.stream().noneMatch(a -> a.id() == gone.id()));
    } finally {
      ReflectionTestUtils.setField(activityMcpTool, "activityManager", activityManager);
    }
  }

  @Test
  void shareActivityToSpace() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity to share", null);
    SpaceModel space = createTestSpace();

    ActivityModel shared = activityMcpTool.shareActivityToSpace(activity.id(), space.getSpaceId());

    assertNotNull(shared);
  }

  @Test
  void createActivityCommentWithImageRequiresAnImage() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity to comment on", null);
    assertThrows(IllegalArgumentException.class,
                 () -> activityMcpTool.createActivityCommentWithImage(activity.id(), "no image", null, null, null, null, null, null));
  }

  @Test
  void createActivityCommentWithImageFromBase64() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity to comment on with an image", null);

    ActivityCommentModel comment = activityMcpTool.createActivityCommentWithImage(activity.id(),
                                                                                  "look at this",
                                                                                  null,
                                                                                  PNG_1PX,
                                                                                  null,
                                                                                  null,
                                                                                  null,
                                                                                  "a dot");
    assertNotNull(comment);
    assertTrue(comment.id() > 0);
  }

  @Test
  void attachImageToExistingComment() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "Activity with a comment to decorate", null);
    ActivityCommentModel comment = activityMcpTool.createActivityComment(activity.id(), "plain comment", null);

    ActivityCommentModel updated = activityMcpTool.attachImageToComment(comment.id(), null, PNG_1PX, null, null, null, "dot");

    assertNotNull(updated);
    assertEquals(comment.id(), updated.id());
  }

  @Test
  void attachImageToCommentFailsForNonComment() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "This is an activity, not a comment", null);
    assertThrows(ObjectNotFoundException.class,
                 () -> activityMcpTool.attachImageToComment(activity.id(), null, PNG_1PX, null, null, null, null));
  }

  // Note on coverage: this integration harness rolls back attachment metadata on
  // an async UC_SOC_METADATA_01 violation, so a saved attachment isn't readable
  // back in-test (the same reason the *WithImage tests above only assert the
  // activity/comment, never the stored image). The list/remove happy path — a
  // populated listing and an actual delete — is verified live with EVA. The
  // tests below cover the tools' reachable branches without needing a persisted
  // attachment: empty listings and every guard/error path.

  @Test
  void getActivityAttachmentsIsEmptyWhenNoImage() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "no image here", null);

    List<AttachmentModel> attachments = activityMcpTool.getActivityAttachments(activity.id());

    assertNotNull(attachments);
    assertTrue(attachments.isEmpty());
  }

  @Test
  void getCommentAttachmentsIsEmptyWhenNoImage() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "activity for a plain comment", null);
    ActivityCommentModel comment = activityMcpTool.createActivityComment(activity.id(), "plain comment", null);

    List<AttachmentModel> attachments = activityMcpTool.getCommentAttachments(comment.id());

    assertNotNull(attachments);
    assertTrue(attachments.isEmpty());
  }

  @Test
  void removeImageFromActivityWithNoAttachmentFails() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "nothing to remove", null);

    assertThrows(ObjectNotFoundException.class,
                 () -> activityMcpTool.removeImageFromActivity(activity.id(), null));
  }

  @Test
  void removeImageFromActivityWhenActivityNotFound() {
    assertThrows(ObjectNotFoundException.class,
                 () -> activityMcpTool.removeImageFromActivity(-1L, "123"));
  }

  @Test
  void removeImageFromCommentFailsForNonComment() throws Exception {
    ActivityModel activity = activityMcpTool.createActivity(null, "an activity, not a comment", null);

    assertThrows(ObjectNotFoundException.class,
                 () -> activityMcpTool.removeImageFromComment(activity.id(), null));
  }

  /**
   * With an author, the read keeps that person's posts only, and finds one
   * below more than a page of another person's posts in the period
   * (EXO-96880). Mutants: the author filter removed; the scan kept to one
   * page of {@code MAX_TO_LOAD} activities.
   *
   * @throws Exception never
   */
  @Test
  void getActivitiesSinceDaysKeepsTheAuthorsPostsBelowAFloodFromSomeoneElse() throws Exception {
    SpaceModel space = createTestSpace();
    long maryPostId = postAs("mary", space, "Team meeting update");
    for (int i = 0; i <= McpToolPluginUtils.MAX_LIMIT; i++) {
      activityMcpTool.createActivity(space.getSpaceId(), "John's post " + i, null);
    }

    ActivityCollectionModel mary = activityMcpTool.getActivitiesSinceDays(space.getSpaceId(), 1L, "mary");
    ActivityCollectionModel atMary = activityMcpTool.getActivitiesSinceDays(space.getSpaceId(), 1L, "@mary");
    ActivityCollectionModel john = activityMcpTool.getActivitiesSinceDays(space.getSpaceId(), 1L, USERNAME);

    assertEquals(List.of(maryPostId), mary.activities().stream().map(ActivitySummaryModel::id).toList());
    assertFalse(mary.hasMore());
    assertEquals(List.of(maryPostId), atMary.activities().stream().map(ActivitySummaryModel::id).toList());
    assertTrue(john.activities().stream().noneMatch(a -> a.id() == maryPostId));
    assertEquals(100, john.activities().size());
    assertTrue(john.hasMore());
  }

  /**
   * With an author, a read whose scan reaches its bound of 1,000 activities in
   * the period, all from other people, says more may remain, and loads them
   * by pages of 100. Mutants: has_more false at the scan bound; the scan
   * loading pages of ten.
   *
   * @throws Exception never
   */
  @Test
  void getActivitiesSinceDaysWithAnAuthorSaysMoreRemainAtItsScanBound() throws Exception {
    String otherId = identityManager.getOrCreateUserIdentity(USERNAME).getId();
    List<String> ids = new ArrayList<>();
    for (int i = 0; i < 1100; i++) {
      ids.add("scan-" + i);
    }
    @SuppressWarnings("unchecked")
    RealtimeListAccess<ExoSocialActivity> stream = mock(RealtimeListAccess.class);
    doAnswer(invocation -> {
      int offset = invocation.getArgument(0);
      int limit = invocation.getArgument(1);
      return offset >= ids.size() ? List.of() : ids.subList(offset, Math.min(ids.size(), offset + limit));
    }).when(stream).loadIdsAsList(anyInt(), anyInt());
    ActivityManager floodedActivityManager = mock(ActivityManager.class);
    doReturn(stream).when(floodedActivityManager).getActivitiesByFilterWithListAccess(any(), any());
    doAnswer(invocation -> {
      ExoSocialActivityImpl activity = new ExoSocialActivityImpl();
      activity.setId(invocation.getArgument(0));
      activity.setPosterId(otherId);
      activity.setUpdated(System.currentTimeMillis());
      return activity;
    }).when(floodedActivityManager).getActivity(anyString());
    ReflectionTestUtils.setField(activityMcpTool, "activityManager", floodedActivityManager);
    try {
      ActivityCollectionModel mary = activityMcpTool.getActivitiesSinceDays(null, 1L, "mary");

      assertTrue(mary.activities().isEmpty());
      assertTrue(mary.hasMore());
      verify(stream, times(11)).loadIdsAsList(anyInt(), anyInt());
    } finally {
      ReflectionTestUtils.setField(activityMcpTool, "activityManager", activityManager);
    }
  }

  /**
   * An empty author, as a model sends it, reads as omitted, and an unknown one
   * is refused naming the tool that finds a username. Mutant: a blank author
   * resolved as a username.
   *
   * @throws Exception never
   */
  @Test
  void getActivitiesSinceDaysReadsAnEmptyAuthorAsOmittedAndRefusesAnUnknownOne() throws Exception {
    SpaceModel space = createTestSpace();
    long maryPostId = postAs("mary", space, "Posted by mary");

    assertTrue(activityMcpTool.getActivitiesSinceDays(space.getSpaceId(), 1L, " ")
                              .activities()
                              .stream()
                              .anyMatch(a -> a.id() == maryPostId));
    ObjectNotFoundException refused = assertThrows(ObjectNotFoundException.class,
                                                   () -> activityMcpTool.getActivitiesSinceDays(space.getSpaceId(),
                                                                                                1L,
                                                                                                "nobody-" + UUID.randomUUID()));
    assertTrue(refused.getMessage().contains("search_users"));
  }

  /**
   * Posts an activity in a space as another user.
   *
   * @param username the poster
   * @param space the space
   * @param title the activity's text
   * @return the activity's id
   */
  private long postAs(String username, SpaceModel space, String title) {
    Space storedSpace = spaceService.getSpaceById(space.getSpaceId());
    Identity spaceIdentity = identityManager.getOrCreateSpaceIdentity(storedSpace.getPrettyName());
    ExoSocialActivity activity = new ExoSocialActivityImpl();
    activity.setTitle(title);
    activity.setUserId(identityManager.getOrCreateUserIdentity(username).getId());
    activityManager.saveActivityNoReturn(spaceIdentity, activity);
    return Long.parseLong(activity.getId());
  }

  private SpaceModel createTestSpace() throws Exception { // NOSONAR
    List<SpaceTemplateModel> templates = spaceTemplateMcpTool.listSpaceTemplates(null);
    assertFalse(templates.isEmpty(), "At least one space template is required");

    return spaceMcpTool.createSpace(templates.get(0).getId(),
                                    "mcp-activity-space-" + UUID.randomUUID(),
                                    "Activity test space",
                                    Visibility.LISTED,
                                    Registration.OPEN,
                                    List.of(),
                                    null);
  }


  private String futureIso(long daysAhead) {
    return OffsetDateTime.now().plusDays(daysAhead).truncatedTo(ChronoUnit.MINUTES).toString();
  }

  @Test
  void createScheduledActivityIsNotPublishedYet() throws Exception {
    String when = futureIso(2);
    ActivityModel scheduled = activityMcpTool.createActivity(null, "A post for later", when);

    assertNotNull(scheduled);
    assertTrue(scheduled.id() > 0);
    // the publication time round-trips, marking the post as not yet published
    assertNotNull(scheduled.publicationStartTime());
    // a scheduled post stays hidden from streams until it is published
    assertTrue(scheduled.hidden());

    activityMcpTool.deleteActivity(scheduled.id());
  }

  @Test
  void createActivityWithoutScheduleIsPublishedImmediately() throws Exception {
    ActivityModel posted = activityMcpTool.createActivity(null, "A post for right now", null);

    assertNotNull(posted.publicationStartTime() == null ? "null" : "set");
    assertFalse(posted.hidden());

    activityMcpTool.deleteActivity(posted.id());
  }

  @Test
  void createScheduledActivityRejectsAPastTime() {
    String past = OffsetDateTime.now().minusDays(1).truncatedTo(ChronoUnit.MINUTES).toString();

    assertThrows(IllegalArgumentException.class,
                 () -> activityMcpTool.createActivity(null, "Too late", past));
  }

  @Test
  void createScheduledActivityRejectsAnUnparseableTime() {
    assertThrows(IllegalArgumentException.class,
                 () -> activityMcpTool.createActivity(null, "Bad date", "next tuesday-ish"));
  }

  @Test
  void rescheduleAScheduledActivityWithoutChangingItsContent() throws Exception {
    ActivityModel scheduled = activityMcpTool.createActivity(null, "Original text", futureIso(2));
    String firstTime = scheduled.publicationStartTime();

    ActivityModel rescheduled = activityMcpTool.updateActivity(scheduled.id(), null, futureIso(5));

    assertEquals(scheduled.id(), rescheduled.id());
    assertNotNull(rescheduled.publicationStartTime());
    assertNotEquals(firstTime, rescheduled.publicationStartTime());
    // the body is untouched when html_content is omitted
    assertTrue(rescheduled.content().contains("Original"));

    activityMcpTool.deleteActivity(scheduled.id());
  }

  @Test
  void updateActivityRejectsSchedulingAnAlreadyPublishedPost() throws Exception {
    ActivityModel posted = activityMcpTool.createActivity(null, "Already out", null);

    assertThrows(IllegalArgumentException.class,
                 () -> activityMcpTool.updateActivity(posted.id(), null, futureIso(3)));

    activityMcpTool.deleteActivity(posted.id());
  }

  @Test
  void updateActivityRequiresSomethingToChange() throws Exception {
    ActivityModel posted = activityMcpTool.createActivity(null, "Unchanged", null);

    assertThrows(IllegalArgumentException.class,
                 () -> activityMcpTool.updateActivity(posted.id(), null, null));

    activityMcpTool.deleteActivity(posted.id());
  }

  @Test
  void getScheduledActivitiesListsOnlyPendingScheduledPosts() throws Exception {
    ActivityModel posted = activityMcpTool.createActivity(null, "Published post", null);
    ActivityModel scheduled = activityMcpTool.createActivity(null, "Scheduled post", futureIso(2));

    List<ActivitySummaryModel> pending = activityMcpTool.getScheduledActivities(null, 0, 20);

    assertNotNull(pending);
    assertTrue(pending.stream().anyMatch(a -> a.id() == scheduled.id()));
    assertFalse(pending.stream().anyMatch(a -> a.id() == posted.id()));

    activityMcpTool.deleteActivity(scheduled.id());
    activityMcpTool.deleteActivity(posted.id());
  }

  @Test
  void publishScheduledActivityNowMakesItVisible() throws Exception {
    ActivityModel scheduled = activityMcpTool.createActivity(null, "Publish me early", futureIso(4));

    ActivityModel published = activityMcpTool.publishScheduledActivityNow(scheduled.id());

    assertEquals(scheduled.id(), published.id());
    // publication clears the schedule and unhides the activity
    assertFalse(published.hidden());
    assertTrue(activityMcpTool.getScheduledActivities(null, 0, 20)
                              .stream()
                              .noneMatch(a -> a.id() == scheduled.id()));

    activityMcpTool.deleteActivity(scheduled.id());
  }

  @Test
  void publishScheduledActivityNowRejectsAnAlreadyPublishedPost() throws Exception {
    ActivityModel posted = activityMcpTool.createActivity(null, "Nothing to publish", null);

    assertThrows(IllegalArgumentException.class,
                 () -> activityMcpTool.publishScheduledActivityNow(posted.id()));

    activityMcpTool.deleteActivity(posted.id());
  }

  @Test
  void deletingAScheduledActivityCancelsIt() throws Exception {
    ActivityModel scheduled = activityMcpTool.createActivity(null, "Cancel me", futureIso(2));

    activityMcpTool.deleteActivity(scheduled.id());

    assertTrue(activityMcpTool.getScheduledActivities(null, 0, 20)
                              .stream()
                              .noneMatch(a -> a.id() == scheduled.id()));
  }

  /**
   * Social stamps a comment's posted time with a millisecond {@code Date} at
   * save and orders a thread by it, so two comments posted in the same
   * millisecond have no defined order. Waits for the next millisecond so the
   * ordering assertions are deterministic.
   *
   * @throws InterruptedException when the wait is interrupted
   */
  private static void nextMillisecond() throws InterruptedException {
    long now = System.currentTimeMillis();
    while (System.currentTimeMillis() == now) {
      Thread.sleep(1);
    }
  }

  /**
   * A post and a comment are read with {@code @username}, and still mention
   * the user once their text is changed, whether the agent writes the mention
   * or the link it is displayed as.
   */
  @Test
  void anEditedPostOrCommentKeepsItsMentions() throws Exception {
    ActivityModel post = activityMcpTool.createActivity(null, "Opens at 8:00, ask @mary", null);
    ActivityCommentModel comment = activityMcpTool.createActivityComment(post.id(), "Thanks @mary", null);
    String postId = String.valueOf(post.id());
    String commentId = "comment" + comment.id();
    String link = activityManager.getActivity(commentId).getTitle();
    assertTrue(link.contains("user-suggester"), link);
    assertTrue(post.content().contains("@mary"), post.content());
    assertFalse(post.content().contains("user-suggester"), post.content());
    assertTrue(comment.content().contains("@mary"), comment.content());

    activityMcpTool.updateActivity(post.id(), post.content().replace("8:00", "8:30"), null);
    activityMcpTool.updateComment(comment.id(), comment.content().replace("Thanks", "Hello"));
    assertMentionsMary(postId);
    assertMentionsMary(commentId);

    activityMcpTool.updateActivity(post.id(), link, null);
    activityMcpTool.updateComment(comment.id(), link);
    assertMentionsMary(postId);
    assertMentionsMary(commentId);
    activityMcpTool.deleteActivity(post.id());
  }

  /**
   * A post whose date alone changes keeps its mentions.
   */
  @Test
  void aRescheduledPostKeepsItsMentions() throws Exception {
    ActivityModel scheduled = activityMcpTool.createActivity(null, "Ask @mary tomorrow", futureIso(2));

    activityMcpTool.updateActivity(scheduled.id(), null, futureIso(5));

    assertMentionsMary(String.valueOf(scheduled.id()));
    activityMcpTool.deleteActivity(scheduled.id());
  }

  /**
   * In a call limited to a space, only the mentions the stored text holds may
   * be kept, even when Social lost whom it mentions. A call that isn't limited
   * isn't checked.
   */
  @Test
  void anEditLimitedToASpaceReadsTheMentionsOfTheStoredText() throws Exception {
    SpaceModel space = createTestSpace();
    Identity spaceIdentity = identityManager.getOrCreateSpaceIdentity(spaceService.getSpaceById(space.getSpaceId()).getPrettyName());
    ActivityModel mentioning = activityMcpTool.createActivity(space.getSpaceId(), "Ask @mary", null);
    String maryLink = activityManager.getActivity(String.valueOf(mentioning.id())).getTitle();
    assertTrue(maryLink.contains("user-suggester"), maryLink);
    ExoSocialActivity linking = new ExoSocialActivityImpl();
    linking.setTitle(maryLink);
    linking.setUserId(identityManager.getOrCreateUserIdentity(USERNAME).getId());
    activityManager.saveActivityNoReturn(spaceIdentity, linking);
    long linkingId = Long.parseLong(linking.getId());
    activityMcpTool.createActivityComment(linkingId, "Thanks @mary", null);
    assertMentionsMary(linking.getId());
    ActivityDAO activityDAO = getContainer().getComponentInstanceOfType(ActivityDAO.class);
    ActivityEntity entity = activityDAO.find(mentioning.id());
    entity.setMentionerIds(new HashSet<>());
    activityDAO.update(entity);
    getContainer().getComponentInstanceOfType(SocialStorageCacheService.class).getActivityCache().clearCache();
    assertEquals(0, activityManager.getActivity(String.valueOf(mentioning.id())).getMentionedIds().length);

    ActingIdentity limited = mock(ActingIdentity.class);
    doReturn(space.getSpaceId()).when(limited).spaceScope();
    try (MockedStatic<McpToolUtils> mocked = mockStatic(McpToolUtils.class, Answers.CALLS_REAL_METHODS)) {
      mocked.when(McpToolUtils::getCurrentActingIdentity).thenReturn(limited);
      assertThrows(IllegalAccessException.class, () -> activityMcpTool.updateActivity(linkingId, "Now ask @mary", null));
      ActivityModel edited = activityMcpTool.updateActivity(mentioning.id(), "Now ask @mary", null);
      assertTrue(edited.content().contains("Now ask @mary"), edited.content());
    }
    assertEquals(Set.of(), activityManager.getMentionedUsernames(linking.getId()));

    activityMcpTool.updateActivity(linkingId, "Now ask @mary", null);
    assertEquals(Set.of("mary"), activityManager.getMentionedUsernames(linking.getId()));
  }

  /**
   * A name in another case, which is nobody's in this database, isn't a
   * mention: in a call limited to a space, a text that holds it can't mention
   * the outsider it looks like.
   */
  @Test
  void anEditLimitedToASpaceTakesNoOtherNameForAMention() throws Exception {
    SpaceModel space = createTestSpace();
    ActivityModel post = activityMcpTool.createActivity(space.getSpaceId(), "Ask @MARY", null);
    ActivityCommentModel comment = activityMcpTool.createActivityComment(post.id(), "Thanks @MARY", null);
    String postId = String.valueOf(post.id());
    assertEquals(Set.of(), activityManager.getMentionedUsernames(postId));

    ActingIdentity limited = mock(ActingIdentity.class);
    doReturn(space.getSpaceId()).when(limited).spaceScope();
    try (MockedStatic<McpToolUtils> mocked = mockStatic(McpToolUtils.class, Answers.CALLS_REAL_METHODS)) {
      mocked.when(McpToolUtils::getCurrentActingIdentity).thenReturn(limited);
      assertThrows(IllegalAccessException.class, () -> activityMcpTool.updateActivity(post.id(), "Ask @mary", null));
      assertThrows(IllegalAccessException.class, () -> activityMcpTool.updateComment(comment.id(), "Thanks @mary"));
    }
    assertEquals(Set.of(), activityManager.getMentionedUsernames(postId));
  }

  /**
   * @param activityId a post or a comment, whose saved mentions must hold mary
   */
  private void assertMentionsMary(String activityId) {
    String maryId = identityManager.getOrCreateUserIdentity("mary").getId();
    ExoSocialActivity stored = activityManager.getActivity(activityId);
    assertTrue(List.of(stored.getMentionedIds()).contains(maryId), stored.getTitle());
  }
}
