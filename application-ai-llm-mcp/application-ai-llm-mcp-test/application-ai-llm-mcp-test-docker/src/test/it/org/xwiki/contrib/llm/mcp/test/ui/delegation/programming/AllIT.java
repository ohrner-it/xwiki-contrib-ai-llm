/*
 * See the NOTICE file distributed with this work for additional
 * information regarding copyright ownership.
 *
 * This is free software; you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as
 * published by the Free Software Foundation; either version 2.1 of
 * the License, or (at your option) any later version.
 *
 * This software is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this software; if not, write to the Free
 * Software Foundation, Inc., 51 Franklin St, Fifth Floor, Boston, MA
 * 02110-1301 USA, or see the FSF site: http://www.fsf.org.
 */
package org.xwiki.contrib.llm.mcp.test.ui.delegation.programming;

import org.junit.jupiter.api.Nested;
import org.xwiki.test.docker.junit5.UITest;

/**
 * Runs the functional tests of delegated MCP access in the rendering mode that lets scripts run, on a wiki of its own,
 * as the rendering mode is read from {@code xwiki.properties}. The extension of the authorization manager is in
 * {@code WEB-INF/lib}, as after installing it and restarting XWiki.
 *
 * @version $Id$
 */
@UITest(properties = {
    "xwikiPropertiesAdditionalProperties=mcp.delegation.agentUser=XWiki." + ProgrammingModeIT.AGENT + "\n"
        + "mcp.delegation.renderingMode=programming"
}, extraJARs = {
    "org.xwiki.contrib.llm:application-ai-llm-mcp-delegation"
}, resolveExtraJARs = true)
class AllIT
{
    @Nested
    class NestedProgrammingModeIT extends ProgrammingModeIT
    {
    }
}
