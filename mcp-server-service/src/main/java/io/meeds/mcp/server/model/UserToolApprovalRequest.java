/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2020 - 2025 Meeds Association contact@meeds.io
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

import java.util.HashMap;
import java.util.Map;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

/**
 * A pending approval card: the call it was shown for, as the server resolved
 * it, and whether the card may offer "Always allow". An "Always allow" answer
 * builds its grant from this record only.
 */
@Data
public class UserToolApprovalRequest {

  private String                 username;

  private long                   start = System.currentTimeMillis();

  /** The call the card was shown for, or null for a card without grants. */
  private McpToolGrantRequest    grantRequest;

  /** Whether the card may offer "Always allow". */
  private boolean                grantable;

  /**
   * How many items of the call the user accepts one by one, 0 when the call is
   * approved as a whole.
   */
  private int                    itemCount;

  /** The argument limit the card may offer, or null. */
  private McpToolGrantConstraint offeredConstraint;

  /**
   * Whether the card is kept for later when its wait ends, instead of timing
   * out: its user is away (EXO-97384).
   */
  private volatile boolean       keepOnTimeout;

  /**
   * Whether the card is kept for later when its wait ends because its user
   * opened its text to change it, and could lose it (EXO-98632).
   */
  private boolean                keepForEdit;

  /**
   * The answer the card was raised for, or null when nothing identifies it
   * (EXO-98324).
   */
  private StoppedAnswer          answer;

  /**
   * Whether that answer was stopped while the card waited: the call doesn't
   * run. Written under the card's lock.
   */
  private volatile boolean       stopped;

  /**
   * The conversation the card was raised in, the one its page shows
   * (EXO-97384).
   */
  private String                 conversationId;

  /**
   * The card as sent to its user's pages, sent again to a page opened later
   * (EXO-97384), or null until sent.
   */
  private volatile Map<String, String> publishedParameters;

  /**
   * How the card ended, decided once under the card's lock, or null while it
   * waits: from then on no answer, edit, keep or stop changes it (EXO-98632).
   */
  private Ending                 ending;

  /** The call as the card shows it now, the edited one when it was edited. */
  private String                 toolInput;

  /**
   * The call as the assistant made it, of a card whose text may be edited, or
   * null when it may not.
   */
  private String                 proposedInput;

  /**
   * How many times the card's text was changed, going back to the first text
   * included: it only goes up, so that an answer names the text it was given
   * for (EXO-98632).
   */
  private int                    revision;

  /**
   * The latest revision each page was told after its answer to an older one, by
   * the page's CometD client.
   */
  private final Map<String, Integer> toldRevisions = new HashMap<>();

  /**
   * Taken around each publication of the card, so that its pages receive its
   * edits in order, and its end last. Never taken with the card's own lock
   * held: the timeout checker needs that one for every card.
   */
  @EqualsAndHashCode.Exclude
  @ToString.Exclude
  private final Object           publicationLock = new Object();

  /** How a card ends. */
  public enum Ending {
    ANSWERED,
    STOPPED,
    KEPT,
    TIMED_OUT
  }

  /**
   * @param username the user the card is shown to
   */
  public UserToolApprovalRequest(String username) {
    this.username = username;
  }

  /**
   * To be called with the card's lock held.
   *
   * @param wsClientId the CometD client of a page that answered an older text
   * @return whether that page still has to be told the card's revision
   */
  public boolean tellRevision(String wsClientId) {
    return !Integer.valueOf(revision).equals(toldRevisions.put(wsClientId, revision));
  }

  /**
   * To be called with the card's lock held.
   *
   * @return whether the card, once its wait ends with no answer, waits for its
   *         user instead of timing out
   */
  public boolean isKeptAtEnd() {
    return keepOnTimeout || keepForEdit;
  }

  /**
   * @return whether the card's end was decided
   */
  public boolean isEnded() {
    return ending != null;
  }

  /**
   * @param timeout the approval timeout in milliseconds
   * @return true when the card has waited longer than the timeout
   */
  public boolean isTimedOut(long timeout) {
    return (System.currentTimeMillis() - start) > timeout;
  }

}
