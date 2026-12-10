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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.mcp.server.tool.plugin.SpaceMemberSpaceScopeResolver;
import io.meeds.social.core.identity.service.AccountKindService;

/**
 * Pins when a person, named by username, is in a space for the space scope
 * decision of a digital worker's direct message (EXO-97175).
 */
@ExtendWith(MockitoExtension.class)
class SpaceMemberSpaceScopeResolverTest {

  private static final long             SPACE_ID = 12L;

  @Mock
  private IdentityManager               identityManager;

  @Mock
  private SpaceService                  spaceService;

  @Mock
  private AccountKindService            accountKindService;

  @InjectMocks
  private SpaceMemberSpaceScopeResolver resolver;

  private Space                         space;

  @BeforeEach
  void setUp() {
    space = new Space();
    space.setId(String.valueOf(SPACE_ID));
    lenient().when(spaceService.getSpaceById(String.valueOf(SPACE_ID))).thenReturn(space);
  }

  /**
   * An enabled person who is a member is in the space, read under the
   * username the platform stores, whatever the case the call sent; a person
   * belongs to no single space.
   * Mutants: the membership not checked, the stored username not used.
   */
  @Test
  void anEnabledMemberIsInTheSpace() {
    Identity mary = person("mary", true, false);
    when(identityManager.getOrCreateUserIdentity("Mary")).thenReturn(mary);
    when(spaceService.isMember(space, "mary")).thenReturn(true);

    assertThat(resolver.getName()).isEqualTo("space_member");
    assertThat(resolver.spaceOf("mary")).isNull();
    assertThat(resolver.isInSpace("Mary", SPACE_ID)).isTrue();
  }

  /**
   * A person who is not a member, a disabled or deleted user, an account of a
   * declared kind (a digital worker), a space identity, an unknown username, a
   * missing space and a failing read are in no space.
   * Mutants: each of those checks dropped, a failure read as yes.
   */
  @Test
  void outsidersDisabledWorkersUnknownsAndFailuresAreInNoSpace() {
    Identity zoe = person("zoe", true, false);
    Identity off = person("off", false, false);
    Identity gone = person("gone", true, true);
    Identity worker = person("eva-worker", true, false);
    Identity spaceIdentity = new Identity("space", "team");
    spaceIdentity.setEnable(true);
    when(identityManager.getOrCreateUserIdentity("zoe")).thenReturn(zoe);
    when(identityManager.getOrCreateUserIdentity("off")).thenReturn(off);
    when(identityManager.getOrCreateUserIdentity("gone")).thenReturn(gone);
    when(identityManager.getOrCreateUserIdentity("eva-worker")).thenReturn(worker);
    when(identityManager.getOrCreateUserIdentity("team")).thenReturn(spaceIdentity);
    when(identityManager.getOrCreateUserIdentity("boom")).thenThrow(new IllegalStateException("unreadable"));
    when(accountKindService.getDisplayedKind(worker)).thenReturn("digitalWorker");
    lenient().when(spaceService.isMember(space, "off")).thenReturn(true);
    lenient().when(spaceService.isMember(space, "gone")).thenReturn(true);
    lenient().when(spaceService.isMember(space, "eva-worker")).thenReturn(true);
    lenient().when(spaceService.isMember(space, "team")).thenReturn(true);

    assertThat(resolver.isInSpace("zoe", SPACE_ID)).isFalse();
    assertThat(resolver.isInSpace("off", SPACE_ID)).isFalse();
    assertThat(resolver.isInSpace("gone", SPACE_ID)).isFalse();
    assertThat(resolver.isInSpace("eva-worker", SPACE_ID)).isFalse();
    assertThat(resolver.isInSpace("team", SPACE_ID)).isFalse();
    assertThat(resolver.isInSpace("nobody", SPACE_ID)).isFalse();
    assertThat(resolver.isInSpace("boom", SPACE_ID)).isFalse();
    assertThat(resolver.isInSpace("zoe", 99L)).isFalse();
    assertThat(resolver.isInSpace(" ", SPACE_ID)).isFalse();
    assertThat(resolver.isInSpace("zoe", 0L)).isFalse();
    verify(spaceService, never()).isMember(space, "off");
    verify(spaceService, never()).isMember(space, "eva-worker");
  }

  private Identity person(String userName, boolean enabled, boolean deleted) {
    Identity identity = new Identity(OrganizationIdentityProvider.NAME, userName);
    identity.setEnable(enabled);
    identity.setDeleted(deleted);
    return identity;
  }
}
