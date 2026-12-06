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
package org.xwiki.contrib.llm.mcp.internal.tool;

import javax.inject.Inject;

import org.xwiki.contrib.llm.mcp.MCPTool;
import org.xwiki.contrib.llm.mcp.internal.server.MCPCallContext;

import io.modelcontextprotocol.spec.McpSchema;

/**
 * A tool that changes documents containing scripts or needing script right: it runs another write tool, its base tool,
 * as a script write ({@link MCPCallContext#runAsScriptWrite}), under its own name and with the parameters of the base
 * tool. The save is allowed only where the current user has script right (in a delegated request, the AI user and the
 * principal both), and documents needing programming right stay read-only (see
 * {@link org.xwiki.contrib.llm.mcp.internal.write.MCPWriteGuard}). Keeping these rare, risky changes in tools of their
 * own lets users keep the confirmation of their MCP client for these tools only.
 *
 * @version $Id$
 * @since 1.0.2
 */
public abstract class AbstractMCPWithScriptTool implements MCPTool
{
    /**
     * Where the tools with script may change a document, for their descriptions.
     */
    protected static final String ALLOWED = "Allowed only where you have script right, and through the delegated "
        + "endpoint the AI user as well; documents needing programming right cannot be changed.";

    @Inject
    private MCPCallContext callContext;

    /**
     * @return the tool this one runs as a script write
     */
    protected abstract MCPTool getBaseTool();

    /**
     * @return the stable identifier of this tool
     */
    protected abstract String getToolId();

    /**
     * @return the description of the tool for the agent
     */
    protected abstract String getDescription();

    @Override
    public McpSchema.Tool getToolDefinition()
    {
        return McpSchema.Tool.builder(getToolId(), getBaseTool().getToolDefinition().inputSchema())
            .description(getDescription())
            .build();
    }

    @Override
    public boolean isWrite()
    {
        return true;
    }

    @Override
    public String getCategory()
    {
        return getBaseTool().getCategory();
    }

    @Override
    public String getManPage()
    {
        String baseManPage = getBaseTool().getManPage();
        if (baseManPage == null) {
            return null;
        }
        return "The notes below are those of " + getBaseTool().getToolDefinition().name()
            + " and apply to this tool as well.\n\n" + baseManPage;
    }

    @Override
    public McpSchema.CallToolResult execute(McpSchema.CallToolRequest request)
    {
        return this.callContext.runAsScriptWrite(() -> getBaseTool().execute(request));
    }
}
