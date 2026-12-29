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
package io.meeds.mcp.server.util;

import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;

import org.exoplatform.commons.cluster.ClusterNodeName;

/**
 * The name of this server in a cluster: what a load balancer reads to send a
 * request to this server. It is Tomcat's {@code jvmRoute} when
 * {@code exo.cluster.node.name} is configured; else the platform generates one,
 * which no session cookie carries.
 */
public class McpClusterNodeUtils {

  /**
   * A node name a load balancer may route on: what a Tomcat {@code jvmRoute}
   * holds, which fits a cookie, an HTTP header and a quoted shell argument.
   */
  private static final Pattern ROUTABLE_NODE_NAME = Pattern.compile("[A-Za-z0-9._-]{1,64}");

  private McpClusterNodeUtils() {
    // Utility class
  }

  /**
   * @param clusterNodeName the platform's node name component, or null when the
   *          platform provides none
   * @return this server's node name, trimmed, or null when it has none
   */
  public static String getNodeName(ClusterNodeName clusterNodeName) {
    String nodeName = clusterNodeName == null ? null : StringUtils.trim(clusterNodeName.getNodeName());
    return StringUtils.isBlank(nodeName) ? null : nodeName;
  }

  /**
   * @param nodeName a node name, not null
   * @return whether the name holds only letters, digits, {@code .}, {@code _}
   *         and {@code -}, and at most 64 of them
   */
  public static boolean isRoutableNodeName(String nodeName) {
    return ROUTABLE_NODE_NAME.matcher(nodeName).matches();
  }

}
