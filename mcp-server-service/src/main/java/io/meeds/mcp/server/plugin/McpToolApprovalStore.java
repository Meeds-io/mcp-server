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
package io.meeds.mcp.server.plugin;

import io.meeds.mcp.server.constant.McpToolApprovalState;
import io.meeds.mcp.server.model.McpToolWaitingApproval;

/**
 * Keeps the calls from outside AI apps that wait for their user's approval on
 * the platform, for the tools whose definition declares
 * {@code approval_outside_chat}. Such a call carries no chat conversation, so
 * no card can be shown for it: the user answers it on the platform, through
 * the add-on that implements this store, on any node of a cluster. The MCP
 * server decides and waits; the store only keeps and answers.
 * <p>
 * The waiting call checks its answer every
 * {@code meeds.mcp.tool.userApproval.timeoutCheckInterval} (5 s by default),
 * each check telling the store the call still waits, and expires the call
 * once {@code meeds.mcp.tool.userApproval.timeout} (5 minutes by default) has
 * passed with no answer. An answer and the expiry are exclusive: whichever
 * the store applies first is the call's final state, which the call follows.
 * <p>
 * Every method is called on the thread of the tool call, inside its
 * container scope ({@code @ContainerTransactional}), which keeps one kernel
 * EntityManager for the whole wait: an entity it loaded earlier is returned
 * as it was, whatever another request committed since. So a store reads and
 * writes the committed row on each call: a Spring Data repository called
 * outside any transaction, or in its own Spring {@code @Transactional}, gets
 * an EntityManager of its own and does; a kernel DAO, or a method marked
 * {@code @ContainerTransactional(atomic = true)}, which binds the scope's
 * EntityManager into Spring, reads the instance it holds, and a write through
 * that instance puts the old state back. Such a store refreshes the entity
 * before reading or writing it, or reads a scalar projection.
 * <p>
 * A method that throws never lets the call run: a failure to register or to
 * expire it refuses the call with a fixed text, the cause logged and never
 * shown to the caller; a failed check counts as a check with no answer; a
 * failure to remove it is logged and changes nothing to its outcome.
 * <p>
 * With no store installed, which is a valid state, such a call is refused
 * before it waits, as every approval-gated call without a conversation is.
 * The platform supports a single store: with several installed none is used,
 * such a call fails fast, and the server logs a warning naming the stores. A
 * contributor is a Spring {@code @Service} with an explicit, unique bean
 * name, non-final (the Kernel/Spring bridge exports it to the MCP server as a
 * proxy of its class).
 */
public interface McpToolApprovalStore {

  /**
   * Registers a call that starts waiting for its user's approval. A user waits
   * on at most one call per tool: while another call of the same user and
   * tool waits and still checks its answer, this one is not registered. One
   * whose call stopped checking (its node stopped) is expired, and this one
   * registered.
   *
   * @param approval the waiting call
   * @return true when the call was registered, false when the user already has
   *         a call of this tool waiting
   */
  boolean register(McpToolWaitingApproval approval);

  /**
   * Notes that the call still waits, then reads its answer.
   *
   * @param id the call identifier
   * @return the call's state, {@link McpToolApprovalState#WAITING} while it
   *         has no answer; null for a call the store no longer has, which the
   *         server takes as no answer: the call keeps waiting, then is
   *         expired
   */
  McpToolApprovalState check(String id);

  /**
   * Ends the wait of a call whose time is up: it is expired unless it was
   * answered first.
   *
   * @param id the call identifier
   * @return the call's final state: the answer when it came first, else
   *         {@link McpToolApprovalState#EXPIRED}; null for a call the store
   *         no longer has, which the server takes as a timeout
   */
  McpToolApprovalState expire(String id);

  /**
   * Forgets a call that has read its final state.
   *
   * @param id the call identifier
   */
  void remove(String id);

  /**
   * Tells where the user gives the approval of a waiting call, for the text
   * a call that expired unanswered ends with, so that the user knows where
   * to answer next time, for example their notifications and the approvals
   * drawer, with its address. The text names that place only when the store
   * gives one: the server knows neither the notifications of a user nor the
   * address of the drawer, which belong to the add-on. A user can switch
   * their notifications off, so a store whose approvals are also reachable
   * elsewhere names both places.
   *
   * @return a short English phrase that completes "You approve such a call
   *         ...", for example "from your notifications or from the approvals
   *         drawer at /portal/approvals"; null or blank, as by default, when
   *         the store names no place
   */
  default String getApprovalPlace() {
    return null;
  }

}
