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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.json.JsonMapper;

import org.exoplatform.commons.utils.ISO8601;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.mcp.server.model.ToolRefusalException;
import io.meeds.mcp.server.tool.constant.Registration;
import io.meeds.mcp.server.tool.constant.SpaceRole;
import io.meeds.mcp.server.tool.constant.Visibility;
import io.meeds.mcp.server.tool.model.SpaceJoinRequestsPageModel;
import io.meeds.mcp.server.tool.model.SpaceMemberModel;
import io.meeds.mcp.server.tool.model.SpaceModel;
import io.meeds.mcp.server.tool.model.SpaceUsersPageModel;
import io.meeds.mcp.server.tool.model.SpaceTemplateModel;
import io.meeds.mcp.server.tool.model.SubSpacesPageModel;
import io.meeds.mcp.server.tool.test.IntegrationTestBase;

class SpaceMcpToolTest extends IntegrationTestBase {

  @Autowired
  private SpaceMcpTool         spaceMcpTool;

  @Autowired
  private SpaceTemplateMcpTool spaceTemplateMcpTool;

  @Autowired
  private SpaceService         spaceService;

  @Autowired
  private IdentityManager      identityManager;

  @Test
  void createUpdateAndGetSpace() throws Exception {// NOSONAR
    long templateId = resolveTemplateId();
    String name = "mcp-test-space-" + UUID.randomUUID();

    SpaceModel created = spaceMcpTool.createSpace(templateId,
                                                  name,
                                                  "Initial description",
                                                  Visibility.LISTED,
                                                  Registration.OPEN,
                                                  List.of(),
                                                  null);

    assertNotNull(created);
    assertTrue(created.getSpaceId() > 0);
    assertEquals(name, created.getName());

    SpaceModel updated = spaceMcpTool.updateSpaceSettings(created.getSpaceId(),
                                                          name + "-updated",
                                                          "Updated description",
                                                          Visibility.UNLISTED,
                                                          Registration.REQUEST_JOIN);

    assertNotNull(updated);
    assertEquals(name + "-updated", updated.getName());
    assertEquals("Updated description", updated.getDescription());

    SpaceModel loaded = spaceMcpTool.getSpaceById(created.getSpaceId());

    assertNotNull(loaded);
    assertEquals(created.getSpaceId(), loaded.getSpaceId());
  }

  @Test
  void getAllSpaces() {
    List<SpaceModel> spaces = spaceMcpTool.getAllSpaces(null, 0, 10);

    assertNotNull(spaces);
  }

  @Test
  void getMySpaces() {
    List<SpaceModel> spaces = spaceMcpTool.getMySpaces(null, 0, 10);

    assertNotNull(spaces);
  }

  @Test
  void countMySpaces() {
    long count = spaceMcpTool.countMySpaces(null);

    assertTrue(count >= 0);
  }

  @Test
  void getManagedSpaces() {
    List<SpaceModel> spaces = spaceMcpTool.getManagedSpaces(null, 0, 10);

    assertNotNull(spaces);
  }

  /**
   * A managed space carries the creation date social stores, so one call
   * gives how many spaces the user manages and when each was created, with
   * no read of each space (EXO-94746). Compared to the second, so that a
   * date given in seconds or left out fails.
   */
  @Test
  void getManagedSpacesGivesEachSpaceItsCreationDate() throws Exception {// NOSONAR
    SpaceModel created = createTestSpace();

    SpaceModel managed = spaceMcpTool.getManagedSpaces(created.getName(), 0, 10)
                                     .stream()
                                     .filter(space -> space.getSpaceId() == created.getSpaceId())
                                     .findFirst()
                                     .orElseThrow();

    assertNotNull(managed.getCreatedDate());
    long stored = spaceService.getSpaceById(created.getSpaceId()).getCreatedTime();
    assertTrue(stored > 0);
    assertEquals(stored / 1000, ISO8601.parse(managed.getCreatedDate()).getTimeInMillis() / 1000);
  }

  /**
   * A space the user belongs to, listed by get_my_spaces and
   * get_managed_spaces and read by get_space_by_id, carries the date social
   * keeps for the membership, the date the user joined, apart from its
   * creation date (EXO-95697).
   * Mutant: withJoinedDate dropped from any of the three tools.
   */
  @Test
  void mySpacesGiveTheDateTheUserJoined() throws Exception {// NOSONAR
    SpaceModel created = createTestSpace();
    Instant stored = spaceService.getSpaceMembershipDate(created.getSpaceId(), USERNAME);
    assertNotNull(stored);

    SpaceModel mine = spaceMcpTool.getMySpaces(created.getName(), 0, 10)
                                  .stream()
                                  .filter(space -> space.getSpaceId() == created.getSpaceId())
                                  .findFirst()
                                  .orElseThrow();
    SpaceModel read = spaceMcpTool.getSpaceById(created.getSpaceId());
    SpaceModel managed = spaceMcpTool.getManagedSpaces(created.getName(), 0, 10)
                                     .stream()
                                     .filter(space -> space.getSpaceId() == created.getSpaceId())
                                     .findFirst()
                                     .orElseThrow();

    assertEquals(stored.getEpochSecond(), ISO8601.parse(mine.getJoinedDate()).getTimeInMillis() / 1000);
    assertEquals(mine.getJoinedDate(), read.getJoinedDate());
    assertEquals(mine.getJoinedDate(), managed.getJoinedDate());
  }

  /**
   * The creation date leaves the tool under the key its description names.
   */
  @Test
  void spaceCreationDateIsWrittenAsCreatedDate() {
    SpaceModel space = new SpaceModel();
    space.setCreatedDate("2026-11-20T07:37:42.504+01:00");

    String json = JsonMapper.builder().build().writeValueAsString(space);

    assertTrue(json.contains("\"created_date\":\"2026-11-20T07:37:42.504+01:00\""), json);
  }

  @Test
  void getSpaceByIdWhenNotFound() {
    SpaceModel space = spaceMcpTool.getSpaceById(-1L);

    assertNull(space);
  }

  @Test
  void listUsersOfSpaceByRole() throws Exception {
    SpaceModel space = createTestSpace();

    SpaceUsersPageModel members = spaceMcpTool.listUsersOfSpaceByRole(space.getSpaceId(),
                                                                      SpaceRole.MEMBER,
                                                                      null,
                                                                      10);

    assertNotNull(members.users());
  }

  @Test
  void inviteUsersToSpaceWhenSpaceDoesNotExist() {
    assertThrows(ToolRefusalException.class,
                 () -> spaceMcpTool.inviteUsersToSpace(-1L, List.of(USERNAME)));
  }

  @Test
  void removeUsersFromSpaceWhenSpaceDoesNotExist() {
    assertThrows(ToolRefusalException.class,
                 () -> spaceMcpTool.removeUsersFromSpace(-1L, List.of(USERNAME)));
  }

  @Test
  void setUserRoleInSpaceWhenSpaceDoesNotExist() {
    assertThrows(ToolRefusalException.class,
                 () -> spaceMcpTool.setUserRoleInSpace(-1L, USERNAME, SpaceRole.MANAGER));
  }

  @Test
  void removeUserRoleInSpaceWhenSpaceDoesNotExist() {
    assertThrows(ToolRefusalException.class,
                 () -> spaceMcpTool.removeUserRoleInSpace(-1L, USERNAME, SpaceRole.MANAGER));
  }

  @Test
  void getSpaceMembersIncludesManagerRole() throws Exception {
    SpaceModel space = createTestSpace();

    List<SpaceMemberModel> members = members(space.getSpaceId(), null);

    assertNotNull(members);
    assertTrue(members.stream()
                      .anyMatch(m -> USERNAME.equals(m.user().getUsername()) && m.roles().contains(SpaceRole.MANAGER)));
  }

  /**
   * The space's creator, its manager, reads the members who joined since a
   * date through the real social storage: the creator is listed with the date
   * they joined, and nobody is listed after it. The members without a date
   * carry none.
   */
  @Test
  void getSpaceMembersJoinedSinceListsTheCreatorWithTheDateTheyJoined() throws Exception {
    SpaceModel space = createTestSpace();

    List<SpaceMemberModel> joined = members(space.getSpaceId(), "2000-01-01");

    SpaceMemberModel creator = joined.stream().filter(m -> USERNAME.equals(m.user().getUsername())).findFirst().orElseThrow();
    assertNotNull(creator.joinedDate());
    assertTrue(creator.roles().contains(SpaceRole.MANAGER));
    assertTrue(members(space.getSpaceId(), "2999-01-01").isEmpty());
    assertTrue(members(space.getSpaceId(), null).stream().allMatch(m -> m.joinedDate() == null));
  }

  /**
   * @param spaceId the space
   * @param joinedSince the join date asked, null for none
   * @return the first ten members the tool lists, outside any space scope
   * @throws Exception when the tool refuses the call
   */
  private List<SpaceMemberModel> members(long spaceId, String joinedSince) throws Exception {
    return spaceMcpTool.getSpaceMembers(spaceId, null, 10, joinedSince).members();
  }

  @Test
  void listSpaceJoinRequestsIsEmptyForNewSpace() throws Exception {
    SpaceModel space = createTestSpace();

    SpaceJoinRequestsPageModel page = spaceMcpTool.listSpaceJoinRequests(space.getSpaceId(), 0, 10);

    assertTrue(page.requests().isEmpty());
    assertNull(page.nextOffset());
  }

  /**
   * Without a space, one call lists, through social's requests to manage on
   * the database, the pending requests of every space where the current user
   * is a manager, each with its space, and none of a space where they are a
   * member only (EXO-98003). Mutants: the requests of one space only; the
   * space of a request swapped.
   */
  @Test
  void listSpaceJoinRequestsWithoutSpaceListsEveryManagedSpace() throws Exception {
    identityManager.getOrCreateUserIdentity("mary");
    identityManager.getOrCreateUserIdentity("demo");
    SpaceModel support = createValidationSpace();
    SpaceModel hiring = createValidationSpace();
    SpaceModel memberOnly = createValidationSpace();
    spaceService.addPendingUser(spaceService.getSpaceById(support.getSpaceId()), "mary");
    spaceService.addPendingUser(spaceService.getSpaceById(support.getSpaceId()), "demo");
    spaceService.addPendingUser(spaceService.getSpaceById(hiring.getSpaceId()), "mary");
    Space memberOnlySpace = spaceService.getSpaceById(memberOnly.getSpaceId());
    spaceService.addMember(memberOnlySpace, "mary");
    spaceService.setManager(memberOnlySpace, "mary", true);
    spaceService.setManager(memberOnlySpace, USERNAME, false);
    spaceService.addPendingUser(spaceService.getSpaceById(memberOnly.getSpaceId()), "demo");

    List<String> requests = new ArrayList<>();
    Integer offset = 0;
    for (int pages = 0; offset != null && pages < 20; pages++) {
      SpaceJoinRequestsPageModel page = spaceMcpTool.listSpaceJoinRequests(null, offset, 100);
      page.requests().forEach(r -> requests.add(r.space().spaceId() + ":" + r.user().getUsername()));
      offset = page.nextOffset();
    }

    assertNull(offset);
    assertTrue(requests.containsAll(List.of(support.getSpaceId() + ":mary",
                                            support.getSpaceId() + ":demo",
                                            hiring.getSpaceId() + ":mary")),
               requests.toString());
    assertFalse(requests.contains(memberOnly.getSpaceId() + ":demo"), requests.toString());
  }

  @Test
  void joinSpaceWhenAlreadyMemberFails() throws Exception {
    SpaceModel space = createTestSpace();

    assertThrows(ToolRefusalException.class, () -> spaceMcpTool.joinSpace(space.getSpaceId()));
  }

  @Test
  void leaveSpaceAsOnlyManagerFails() throws Exception {
    SpaceModel space = createTestSpace();

    assertThrows(ToolRefusalException.class, () -> spaceMcpTool.leaveSpace(space.getSpaceId()));
  }

  @Test
  void listSubSpacesIsEmptyForLeafSpace() throws Exception {
    SpaceModel space = createTestSpace();

    SubSpacesPageModel page = spaceMcpTool.listSubSpaces(space.getSpaceId(), 0, 10);
    assertTrue(page.subSpaces().isEmpty());
    assertNull(page.nextOffset());
  }

  @Test
  void createSpaceWithInvalidParentFails() {
    assertThrows(IllegalArgumentException.class,
                 () -> spaceMcpTool.createSpace(resolveTemplateId(),
                                                "mcp-orphan-" + UUID.randomUUID(),
                                                "orphan",
                                                Visibility.LISTED,
                                                Registration.OPEN,
                                                List.of(),
                                                999999L));
  }

  /**
   * The space service's own check of the name reaches the model as a refusal.
   */
  @Test
  void createSpaceWithATooShortNameIsRefused() {
    ToolRefusalException refusal = assertThrows(ToolRefusalException.class,
                                                () -> spaceMcpTool.createSpace(resolveTemplateId(),
                                                                               "ab",
                                                                               null,
                                                                               Visibility.LISTED,
                                                                               Registration.OPEN,
                                                                               List.of(),
                                                                               null));
    assertTrue(refusal.getMessage().contains("between 3 and 200 characters"), refusal.getMessage());
  }

  @Test
  void createSubSpaceUnderTemplateThatDisallowsSubspacesFails() throws Exception {
    SpaceModel parent = createTestSpace();

    // the test template declares no allowed sub-space templates -> must be rejected
    assertThrows(ToolRefusalException.class,
                 () -> spaceMcpTool.createSpace(resolveTemplateId(),
                                                "child-" + UUID.randomUUID(),
                                                "child",
                                                Visibility.LISTED,
                                                Registration.OPEN,
                                                List.of(),
                                                parent.getSpaceId()));
  }

  @Test
  void deleteSpaceRemovesIt() throws Exception {
    SpaceModel space = createTestSpace();

    spaceMcpTool.deleteSpace(space.getSpaceId());

    assertNull(spaceMcpTool.getSpaceById(space.getSpaceId()));
  }

  // --- self-service membership guards --------------------------------------

  @Test
  void requestToJoinSpaceWhenAlreadyMemberFails() throws Exception {
    SpaceModel space = createTestSpace();

    assertThrows(ToolRefusalException.class, () -> spaceMcpTool.requestToJoinSpace(space.getSpaceId()));
  }

  @Test
  void cancelJoinRequestWithoutPendingRequestFails() throws Exception {
    SpaceModel space = createTestSpace();

    assertThrows(ToolRefusalException.class, () -> spaceMcpTool.cancelJoinRequest(space.getSpaceId()));
  }

  @Test
  void acceptSpaceInvitationWithoutInvitationFails() throws Exception {
    SpaceModel space = createTestSpace();

    assertThrows(ToolRefusalException.class, () -> spaceMcpTool.acceptSpaceInvitation(space.getSpaceId()));
  }

  @Test
  void declineSpaceInvitationWithoutInvitationFails() throws Exception {
    SpaceModel space = createTestSpace();

    assertThrows(ToolRefusalException.class, () -> spaceMcpTool.declineSpaceInvitation(space.getSpaceId()));
  }

  // --- manager-side join requests ------------------------------------------

  @Test
  void acceptSpaceJoinRequestAddsPendingUserAsMember() throws Exception {
    SpaceModel spaceModel = createValidationSpace();
    identityManager.getOrCreateUserIdentity("mary");
    spaceService.addPendingUser(spaceService.getSpaceById(spaceModel.getSpaceId()), "mary");

    SpaceJoinRequestsPageModel requests = spaceMcpTool.listSpaceJoinRequests(spaceModel.getSpaceId(), 0, 10);
    assertTrue(requests.requests()
                       .stream()
                       .anyMatch(r -> "mary".equals(r.user().getUsername()) && r.space().spaceId() == spaceModel.getSpaceId()));

    spaceMcpTool.acceptSpaceJoinRequest(spaceModel.getSpaceId(), "mary");

    assertTrue(spaceService.isMember(spaceService.getSpaceById(spaceModel.getSpaceId()), "mary"));
  }

  @Test
  void declineSpaceJoinRequestRemovesPendingUser() throws Exception {
    SpaceModel spaceModel = createValidationSpace();
    identityManager.getOrCreateUserIdentity("demo");
    spaceService.addPendingUser(spaceService.getSpaceById(spaceModel.getSpaceId()), "demo");
    assertTrue(spaceService.isPendingUser(spaceService.getSpaceById(spaceModel.getSpaceId()), "demo"));

    spaceMcpTool.declineSpaceJoinRequest(spaceModel.getSpaceId(), "demo");

    Space reloaded = spaceService.getSpaceById(spaceModel.getSpaceId());
    assertFalse(spaceService.isPendingUser(reloaded, "demo"));
    assertFalse(spaceService.isMember(reloaded, "demo"));
  }

  @Test
  void acceptSpaceJoinRequestWithoutPendingRequestFails() throws Exception {
    SpaceModel space = createTestSpace();
    identityManager.getOrCreateUserIdentity("james");

    assertThrows(ToolRefusalException.class,
                 () -> spaceMcpTool.acceptSpaceJoinRequest(space.getSpaceId(), "james"));
  }

  // --- avatar / banner -----------------------------------------------------

  // 1x1 transparent PNG
  private static final String PNG_1PX =
      "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";

  @Test
  void setSpaceAvatarFromBase64() throws Exception {
    SpaceModel space = createTestSpace();

    SpaceModel updated = spaceMcpTool.setSpaceAvatar(space.getSpaceId(), null, PNG_1PX, null, null, null);

    assertNotNull(updated);
    assertEquals(space.getSpaceId(), updated.getSpaceId());
  }

  @Test
  void setSpaceBannerFromBase64() throws Exception {
    SpaceModel space = createTestSpace();

    SpaceModel updated = spaceMcpTool.setSpaceBanner(space.getSpaceId(), null, PNG_1PX, null, null, null);

    assertNotNull(updated);
    assertEquals(space.getSpaceId(), updated.getSpaceId());
  }

  @Test
  void setSpaceAvatarWhenSpaceDoesNotExist() {
    assertThrows(org.exoplatform.commons.exception.ObjectNotFoundException.class,
                 () -> spaceMcpTool.setSpaceAvatar(-1L, null, PNG_1PX, null, null, null));
  }

  private SpaceModel createTestSpace() throws Exception {// NOSONAR
    return spaceMcpTool.createSpace(resolveTemplateId(),
                                    "mcp-test-space-" + UUID.randomUUID(),
                                    "Test space",
                                    Visibility.LISTED,
                                    Registration.OPEN,
                                    List.of(),
                                    null);
  }

  private SpaceModel createValidationSpace() throws Exception {// NOSONAR
    return spaceMcpTool.createSpace(resolveTemplateId(),
                                    "mcp-test-space-" + UUID.randomUUID(),
                                    "Test space requiring validation",
                                    Visibility.LISTED,
                                    Registration.REQUEST_JOIN,
                                    List.of(),
                                    null);
  }

  private long resolveTemplateId() {
    List<SpaceTemplateModel> templates = spaceTemplateMcpTool.listSpaceTemplates(null);
    assertFalse(templates.isEmpty(), "At least one space template is required");
    return templates.get(0).getId();
  }

}
