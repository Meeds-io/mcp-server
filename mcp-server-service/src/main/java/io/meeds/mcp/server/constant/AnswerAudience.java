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
package io.meeds.mcp.server.constant;

/**
 * Who reads the answer a tool call is made for, as the entry point of the run
 * knows it. A tool whose result depends on its readers, and not only on the
 * rights of the user it reads as, uses it to choose what it tells. It is never
 * derived from the origin alone: when no entry point stated it, it is unknown.
 */
public enum AnswerAudience {

  /** Only the person the work is for. */
  ASKER,

  /** Every member of the space the answer is posted in, or can be. */
  SPACE_MEMBERS;

}
