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

import java.util.Map;

/**
 * The texts a user may change on an approval card (EXO-98632).
 *
 * @param revision   the revision of the card they were read from
 * @param texts      the plain text of each argument, by its name
 * @param proposed   the plain text of each argument as the assistant proposed
 *                     it, by its name
 * @param maxLengths the most characters of each one, by its name
 */
public record CardTexts(int revision, Map<String, String> texts, Map<String, String> proposed, Map<String, Integer> maxLengths) {
}
