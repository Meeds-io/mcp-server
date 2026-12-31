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

/**
 * What became of an edit of an approval card's texts (EXO-98632).
 *
 * @param revision the card's revision now, 0 when it no longer waits
 * @param refusal  why nothing was changed, or null when the edit counts
 * @param argument the argument that is refused, or null when none is
 * @param detail   what is refused in it: the most characters it takes, or the
 *                   new mention or link, or null
 */
public record CardEdit(int revision, Refusal refusal, String argument, String detail) {

  /** Why an edit is refused. */
  public enum Refusal {
    /** The card doesn't wait for this user any more. */
    NOT_WAITING,
    /** The card shows another text than the one that was edited. */
    OUTDATED,
    /** The card has no text to edit, or one that plain text would damage. */
    NOT_EDITABLE,
    /** A text is missing, or isn't one of the card's. */
    WRONG_TEXTS,
    /** A message is empty. */
    BLANK,
    /** A text, or the whole call, is too long. */
    TOO_LONG,
    /** The text would mention somebody the card didn't tell. */
    NEW_MENTION,
    /** The text would link to a content the card didn't tell. */
    NEW_LINK
  }

  /**
   * @param revision the card's revision
   * @return an edit that counts
   */
  public static CardEdit done(int revision) {
    return new CardEdit(revision, null, null, null);
  }

  /**
   * @param refusal  why the edit is refused
   * @param revision the card's revision
   * @return an edit refused as a whole
   */
  public static CardEdit refused(Refusal refusal, int revision) {
    return new CardEdit(revision, refusal, null, null);
  }

  /**
   * @return whether the card now shows the text
   */
  public boolean isDone() {
    return refusal == null;
  }

}
