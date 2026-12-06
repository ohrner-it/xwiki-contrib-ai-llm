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
import javax.inject.Named;
import javax.inject.Singleton;

import org.xwiki.component.annotation.Component;
import org.xwiki.contrib.llm.mcp.MCPTool;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationConfiguration;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationContext;

import io.modelcontextprotocol.spec.McpSchema;

/**
 * The only tool of delegated access that may change a document containing scripts or needing script right. It is
 * {@code write_document} run as a script write ({@link DelegationContext#runAsScriptWrite}): the save is allowed only
 * where the AI user and the principal both have script right, and documents needing programming right stay
 * read-only. Keeping these rare, risky changes in a tool of their own lets users keep the confirmation of their MCP
 * client for this tool only. Offered only when delegated access is configured.
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component
@Named(MCPWriteScriptTool.TOOL_ID)
@Singleton
public class MCPWriteScriptTool implements MCPTool
{
    /**
     * The stable tool identifier. Used as the XWiki component hint.
     */
    public static final String TOOL_ID = "write_script";

    @Inject
    @Named(MCPWriteDocumentTool.TOOL_ID)
    private MCPTool writeDocument;

    @Inject
    private DelegationContext delegationContext;

    @Inject
    private DelegationConfiguration delegationConfiguration;

    @Override
    public McpSchema.Tool getToolDefinition()
    {
        return McpSchema.Tool.builder(TOOL_ID, this.writeDocument.getToolDefinition().inputSchema())
            .description("Like write_document, for a document that contains scripts (e.g. Velocity) or needs script "
                + "right: create it or replace its full content. Allowed only where both you and the AI user have "
                + "script right; documents needing programming right cannot be changed. Use write_document or "
                + "edit_document for everything else.")
            .build();
    }

    @Override
    public boolean isEnabled()
    {
        return this.delegationConfiguration.isRequested();
    }

    @Override
    public boolean isWrite()
    {
        return true;
    }

    @Override
    public String getCategory()
    {
        return "Authoring";
    }

    @Override
    public String getSummary()
    {
        return "Create or replace a document that contains scripts.";
    }

    @Override
    public McpSchema.CallToolResult execute(McpSchema.CallToolRequest request)
    {
        return this.delegationContext.runAsScriptWrite(() -> this.writeDocument.execute(request));
    }
}
