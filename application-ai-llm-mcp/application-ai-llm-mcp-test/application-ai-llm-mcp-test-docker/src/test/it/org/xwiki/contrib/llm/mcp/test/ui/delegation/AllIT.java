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
package org.xwiki.contrib.llm.mcp.test.ui.delegation;

import org.junit.jupiter.api.Nested;
import org.xwiki.test.docker.junit5.UITest;

/**
 * Runs the functional tests of delegated MCP access on a wiki of their own: delegation configured in
 * {@code xwiki.properties} replaces the MCP endpoint without delegation, which the other tests of this module use.
 * The extension of the authorization manager only takes effect when it is loaded at startup, as after installing it
 * and restarting XWiki, so it is added to {@code WEB-INF/lib} instead of being installed during the test (the other
 * suite of the module adds it as well, as the WAR is built once for the module).
 *
 * @version $Id$
 */
@UITest(properties = {
    "xwikiPropertiesAdditionalProperties=mcp.delegation.agentUser=XWiki." + DelegationIT.AGENT + "\n"
        + "mcp.delegation.enabledTools=get_document,query_documents,get_history,man,write_document,"
        + "write_document_with_script,edit_document,edit_document_with_script,write_object,write_object_with_script\n"
        // The required rights analysis cannot tell script from programming right in Velocity: count it as script.
        + "mcp.delegation.ambiguousAsScript=true"
}, extraJARs = {
    "org.xwiki.contrib.llm:application-ai-llm-mcp-delegation"
}, resolveExtraJARs = true)
class AllIT
{
    @Nested
    class NestedDelegationIT extends DelegationIT
    {
    }
}
