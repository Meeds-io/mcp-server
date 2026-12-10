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
package io.meeds.mcp.server.model;

import java.util.List;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * How a tool may be called when the call is limited to one space (the
 * {@code space_scope} of an {@code ai-tool-definitions.json} entry). A tool
 * without one is refused while a call is limited. Exactly one of three kinds:
 * <ul>
 * <li>a space argument: {@code space_arg} names the argument holding the
 * space id, which must be the call's space; for a read, {@code when_absent}
 * says what an absent or null value means, {@value #USE_SCOPE} to read the
 * call's space, anything else to refuse;</li>
 * <li>an object by id: {@code object_arg} names the argument holding the id,
 * and {@code resolver} the {@code SpaceScopeResolver} that tells the
 * object's space, which must be the call's space;</li>
 * <li>a read of nothing that belongs to a space, such as the user directory:
 * {@code unscoped: true}.</li>
 * </ul>
 * A write (a tool not marked read-only) may declare the first two kinds
 * only, without {@code when_absent}: it names the place it changes, and an
 * absent space is refused, never filled in, since filling it in would change
 * the target the asker approved.
 * <p>
 * The call's arguments are then limited to {@code allowed_args}, the space or
 * object argument and {@code false_only_args}, each of the latter false or
 * absent.
 * <p>
 * An object declaration may say how its id is written, {@code id_format}:
 * {@value #ID_FORMAT_NUMERIC}, the default, for decimal digits, or
 * {@value #ID_FORMAT_HEX32} for a JSON string of exactly 32 lowercase
 * hexadecimal digits, or {@value #ID_FORMAT_MATRIX_ROOM} for a JSON string
 * holding a Matrix room id, {@code !} and its local part, with or without
 * {@code :} and its server name and port, or {@value #ID_FORMAT_USERNAME} for
 * a JSON string holding a username, letters, digits, {@code .}, {@code _},
 * {@code -} and {@code @}; the last three are handed to the resolver as sent.
 * A person belongs to several spaces: a resolver of people answers whether the
 * person is in the call's space ({@code SpaceScopeResolver#isInSpace}). An {@code id_format} on another kind, or any other
 * value, makes the declaration malformed, and the tool is refused.
 * <p>
 * {@code space_admin: true} marks a tool whose use depends on a role in the
 * space above member, a read or a write. On a write, it administers the
 * space itself (its settings, its members and their roles, its join
 * requests, its deletion) or moderates its content (pinning a post,
 * deleting a post, which a manager may do to another member's), rather than
 * adding content to it. On a read, it returns what not every member of the
 * space may see: what only its managers may see (its pending join
 * requests), or a result that depends on the caller's manager, redactor or
 * publisher role (its scheduled posts, every one of which its managers,
 * redactors and publishers see, and each other member only their own).
 * The server enforces nothing more for it, read or write: the declaration
 * is checked and the call limited as without the flag. A caller reads it:
 * one that lets someone approve such a write asks the approver for the
 * right to manage the space; one whose run answers where every member of
 * the space reads it keeps such a read out of the run.
 * <p>
 * {@code space_role} names, for a write, the role in the space that a
 * person must hold for a digital worker to make that write on their behalf
 * (EXO-91405): {@value #SPACE_ROLE_MEMBER}, {@value #SPACE_ROLE_REDACTOR}
 * (who may add content: any member of a space without redactors),
 * {@value #SPACE_ROLE_PUBLISHER} or {@value #SPACE_ROLE_MANAGER}; or, on a
 * declaration of the object kind, {@value #SPACE_ROLE_EDITOR}: the person must
 * be able to edit the very object the call reaches, which the declaration's
 * resolver tells ({@code SpaceScopeResolver#canEdit}). A write that declares
 * none needs {@value #SPACE_ROLE_MANAGER}, and so does a {@code space_admin}
 * one, which may declare no other role
 * ({@link #getEffectiveSpaceRole(boolean)}). An unknown value, another role
 * on a {@code space_admin} declaration, a role on a declaration of the
 * unscoped kind, or {@value #SPACE_ROLE_EDITOR} on one that isn't of the
 * object kind, makes the declaration malformed. The server enforces
 * nothing more for it: the caller that runs a digital worker's write for a
 * person reads it, and lets the write run only for one who holds that role,
 * the worker remaining the author of what it does. A run with no person
 * behind it (a scheduled one) asks no role: a write a manager's standing
 * approval covers runs at once, and any other is a proposal whose approving
 * manager must hold the role: for a {@value #SPACE_ROLE_EDITOR} write, be
 * able to edit the object in person.
 * <p>
 * Owned by the add-on that ships the tool: always read from its file, never
 * from the persisted copy an administrator edits.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(Include.NON_EMPTY)
public class SpaceScopeDeclaration {

  /** The {@code when_absent} value that reads the call's space. */
  public static final String USE_SCOPE = "use_scope";

  /** The {@code id_format} value of a decimal id, the default. */
  public static final String ID_FORMAT_NUMERIC = "numeric";

  /** The {@code id_format} value of an id of 32 lowercase hexadecimal digits. */
  public static final String ID_FORMAT_HEX32 = "hex32";

  /** The {@code id_format} value of a Matrix room id, with or without its server name. */
  public static final String ID_FORMAT_MATRIX_ROOM = "matrix_room";

  /** The {@code id_format} value of a username, the id of a person. */
  public static final String ID_FORMAT_USERNAME = "username";

  /** The {@code space_role} of a write any member of the space may have made for them. */
  public static final String SPACE_ROLE_MEMBER     = "member";

  /** The {@code space_role} of a write who may add content to the space may have made for them. */
  public static final String SPACE_ROLE_REDACTOR   = "redactor";

  /** The {@code space_role} of a write who may publish in the space may have made for them. */
  public static final String SPACE_ROLE_PUBLISHER  = "publisher";

  /** The {@code space_role} of a write only who manages the space may have made for them; the default. */
  public static final String SPACE_ROLE_MANAGER    = "manager";

  /**
   * The {@code space_role} of a write on an object only who could edit that
   * object in person may have made for them, as the object's resolver tells.
   */
  public static final String SPACE_ROLE_EDITOR     = "editor";

  /** The {@code space_role} values naming a role in the space, the lowest first. */
  public static final List<String> SPACE_ROLES     = List.of(SPACE_ROLE_MEMBER,
                                                             SPACE_ROLE_REDACTOR,
                                                             SPACE_ROLE_PUBLISHER,
                                                             SPACE_ROLE_MANAGER);

  @JsonProperty("space_arg")
  private String             spaceArg;

  @JsonProperty("when_absent")
  private String             whenAbsent;

  @JsonProperty("object_arg")
  private String             objectArg;

  @JsonProperty("resolver")
  private String             resolver;

  @JsonProperty("unscoped")
  private boolean            unscoped;

  @JsonProperty("allowed_args")
  private List<String>       allowedArgs;

  @JsonProperty("false_only_args")
  private List<String>       falseOnlyArgs;

  @JsonProperty("space_admin")
  private boolean            spaceAdmin;

  @JsonProperty("id_format")
  private String             idFormat;

  @JsonProperty("space_role")
  private String             spaceRole;

  /**
   * @return true when the declaration names a space argument and nothing else
   */
  @JsonIgnore
  public boolean isSpaceKind() {
    return StringUtils.isNotBlank(spaceArg) && StringUtils.isBlank(objectArg) && StringUtils.isBlank(resolver) && !unscoped;
  }

  /**
   * @return true when the declaration names an object argument with its
   *         resolver, and nothing else
   */
  @JsonIgnore
  public boolean isObjectKind() {
    return StringUtils.isNotBlank(objectArg) && StringUtils.isNotBlank(resolver) && StringUtils.isBlank(spaceArg) && !unscoped;
  }

  /**
   * @return true when the declaration reaches nothing that belongs to a
   *         space, and names no space or object argument
   */
  @JsonIgnore
  public boolean isUnscopedKind() {
    return unscoped && StringUtils.isBlank(spaceArg) && StringUtils.isBlank(objectArg) && StringUtils.isBlank(resolver);
  }

  /**
   * Tells whether the declaration is well formed for its tool: exactly one
   * kind, and, for a write, one that names the place it changes (a space or
   * an object) with no {@code when_absent}.
   *
   * @param write true when the tool isn't marked read-only
   * @return true when a call limited to one space may run the tool, its
   *         arguments permitting
   */
  @JsonIgnore
  public boolean isWellFormedFor(boolean write) {
    int kinds = (isSpaceKind() ? 1 : 0) + (isObjectKind() ? 1 : 0) + (isUnscopedKind() ? 1 : 0);
    return kinds == 1
           && (!write || (!isUnscopedKind() && StringUtils.isBlank(whenAbsent)))
           && isIdFormatWellFormed()
           && isSpaceRoleWellFormed();
  }

  /**
   * The role in the space a person must hold for a digital worker to make
   * this write for them: {@value #SPACE_ROLE_MANAGER} for a
   * {@code space_admin} declaration or one that declares no role, the
   * declared one otherwise.
   *
   * @param write true when the tool isn't marked read-only
   * @return the role, null for a read
   */
  @JsonIgnore
  public String getEffectiveSpaceRole(boolean write) {
    if (!write) {
      return null;
    }
    return spaceAdmin || StringUtils.isBlank(spaceRole) ? SPACE_ROLE_MANAGER : spaceRole;
  }

  /**
   * @return true when no {@code space_role} is given, a known one on a space
   *         or object declaration, {@value #SPACE_ROLE_MANAGER} alone on a
   *         {@code space_admin} one, or {@value #SPACE_ROLE_EDITOR} on an
   *         object declaration that isn't {@code space_admin}
   */
  private boolean isSpaceRoleWellFormed() {
    if (spaceRole == null) {
      return true;
    } else if (SPACE_ROLE_EDITOR.equals(spaceRole)) {
      return isObjectKind() && !spaceAdmin;
    }
    return SPACE_ROLES.contains(spaceRole) && !isUnscopedKind() && (!spaceAdmin || SPACE_ROLE_MANAGER.equals(spaceRole));
  }

  /**
   * @return true when the object id is written as 32 lowercase hexadecimal
   *         digits; false for the default, a decimal number
   */
  @JsonIgnore
  public boolean isHexId() {
    return ID_FORMAT_HEX32.equals(idFormat);
  }

  /**
   * @return true when the object id is a Matrix room id; false for the
   *         default, a decimal number
   */
  @JsonIgnore
  public boolean isMatrixRoomId() {
    return ID_FORMAT_MATRIX_ROOM.equals(idFormat);
  }

  /**
   * @return true when the object id is a username
   */
  @JsonIgnore
  public boolean isUsernameId() {
    return ID_FORMAT_USERNAME.equals(idFormat);
  }

  /**
   * @return true when no {@code id_format} is given, or an object
   *         declaration gives a known one; an {@code id_format} on any other
   *         kind, or an unknown value, isn't well formed
   */
  private boolean isIdFormatWellFormed() {
    return idFormat == null
           || isObjectKind()
              && (ID_FORMAT_NUMERIC.equals(idFormat) || ID_FORMAT_HEX32.equals(idFormat) || ID_FORMAT_MATRIX_ROOM.equals(idFormat)
                  || ID_FORMAT_USERNAME.equals(idFormat));
  }

  /**
   * @return true when an absent space argument reads the call's space; a
   *         write declaring it is malformed
   */
  @JsonIgnore
  public boolean isUseScopeWhenAbsent() {
    return USE_SCOPE.equals(whenAbsent);
  }

}
