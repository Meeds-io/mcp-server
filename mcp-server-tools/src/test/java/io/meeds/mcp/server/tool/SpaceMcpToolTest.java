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

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.social.core.jpa.storage.SpaceStorage;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.mcp.server.model.ToolRefusalException;
import io.meeds.mcp.server.tool.constant.Registration;
import io.meeds.mcp.server.tool.constant.SpaceRole;
import io.meeds.mcp.server.tool.constant.Visibility;
import io.meeds.mcp.server.tool.model.SpaceMemberModel;
import io.meeds.mcp.server.tool.model.SpaceModel;
import io.meeds.mcp.server.tool.model.SpaceUsersPageModel;
import io.meeds.mcp.server.tool.model.SpaceTemplateModel;
import io.meeds.mcp.server.tool.model.SubSpacesPageModel;
import io.meeds.mcp.server.tool.model.UserModel;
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

  @Autowired
  private SpaceStorage         spaceStorage;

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

    List<SpaceMemberModel> members = spaceMcpTool.getSpaceMembers(space.getSpaceId(), null, 10).members();

    assertNotNull(members);
    assertTrue(members.stream()
                      .anyMatch(m -> USERNAME.equals(m.user().getUsername()) && m.roles().contains(SpaceRole.MANAGER)));
  }

  @Test
  void listSpaceJoinRequestsIsEmptyForNewSpace() throws Exception {
    SpaceModel space = createTestSpace();

    assertNotNull(spaceMcpTool.listSpaceJoinRequests(space.getSpaceId(), 0, 10));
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

  // --- subspaces -----------------------------------------------------------

  @Test
  void joinSubspaceWithoutParentMembershipIsRefused() throws Exception {
    Space subspace = createSubspace(Registration.OPEN);
    actAs("demo");

    ToolRefusalException refusal = assertThrows(ToolRefusalException.class,
                                                () -> spaceMcpTool.joinSpace(subspace.getSpaceId()));

    assertEquals("Space '%s' is a subspace: you must be a member of its parent space to join it.".formatted(subspace.getDisplayName()),
                 refusal.getMessage());
    assertFalse(spaceService.isMember(reload(subspace), "demo"));
  }

  @Test
  void requestToJoinSubspaceWithoutParentMembershipIsRefused() throws Exception {
    for (Registration registration : List.of(Registration.OPEN, Registration.REQUEST_JOIN)) {
      Space subspace = createSubspace(registration);
      actAs("demo");

      ToolRefusalException refusal = assertThrows(ToolRefusalException.class,
                                                  () -> spaceMcpTool.requestToJoinSpace(subspace.getSpaceId()));

      assertEquals("Space '%s' is a subspace: you must be a member of its parent space to join it.".formatted(subspace.getDisplayName()),
                   refusal.getMessage());
      assertFalse(spaceService.isMember(reload(subspace), "demo"));
      assertFalse(spaceService.isPendingUser(reload(subspace), "demo"));
      actAs(USERNAME);
    }
  }

  @Test
  void parentMemberJoinsOpenSubspace() throws Exception {
    Space subspace = createSubspace(Registration.OPEN);
    addToParent(subspace, "demo");
    actAs("demo");

    spaceMcpTool.joinSpace(subspace.getSpaceId());

    assertTrue(spaceService.isMember(reload(subspace), "demo"));
  }

  @Test
  void parentMemberRequestsToJoinSubspaceWithValidation() throws Exception {
    Space subspace = createSubspace(Registration.REQUEST_JOIN);
    addToParent(subspace, "demo");
    actAs("demo");

    spaceMcpTool.requestToJoinSpace(subspace.getSpaceId());

    assertTrue(spaceService.isPendingUser(reload(subspace), "demo"));
    assertFalse(spaceService.isMember(reload(subspace), "demo"));
  }

  @Test
  void invitedUserRequestsToJoinSubspace() throws Exception {
    Space subspace = createSubspace(Registration.REQUEST_JOIN);
    spaceService.addInvitedUser(subspace, "demo");
    actAs("demo");

    spaceMcpTool.requestToJoinSpace(subspace.getSpaceId());

    assertTrue(spaceService.isMember(reload(subspace), "demo"));
  }

  // --- manager-side join requests ------------------------------------------

  @Test
  void acceptSpaceJoinRequestAddsPendingUserAsMember() throws Exception {
    SpaceModel spaceModel = createValidationSpace();
    identityManager.getOrCreateUserIdentity("mary");
    spaceService.addPendingUser(spaceService.getSpaceById(spaceModel.getSpaceId()), "mary");

    List<UserModel> requests = spaceMcpTool.listSpaceJoinRequests(spaceModel.getSpaceId(), 0, 10);
    assertTrue(requests.stream().anyMatch(u -> "mary".equals(u.getUsername())));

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

  private Space createSubspace(Registration registration) throws Exception {
    identityManager.getOrCreateUserIdentity("demo");
    SpaceModel parent = createTestSpace();
    SpaceModel child = registration == Registration.OPEN ? createTestSpace() : createValidationSpace();
    spaceStorage.saveSpace(spaceService.getSpaceById(child.getSpaceId()), parent.getSpaceId(), false);
    return spaceService.getSpaceById(child.getSpaceId());
  }

  private void addToParent(Space subspace, String username) {
    spaceService.addMember(spaceService.getSpaceById(subspace.getParentSpaceId()), username);
  }

  private Space reload(Space space) {
    return spaceService.getSpaceById(space.getSpaceId());
  }

  private void actAs(String username) {
    ConversationState.setCurrent(new ConversationState(new Identity(username)));
  }

  private long resolveTemplateId() {
    List<SpaceTemplateModel> templates = spaceTemplateMcpTool.listSpaceTemplates(null);
    assertFalse(templates.isEmpty(), "At least one space template is required");
    return templates.get(0).getId();
  }

}
