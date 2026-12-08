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

/**
 * {@link MCPEditDocumentTool} for documents that contain scripts or need script right, before or after the change (see
 * {@link AbstractMCPWithScriptTool}).
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component
@Named(MCPEditDocumentWithScriptTool.TOOL_ID)
@Singleton
public class MCPEditDocumentWithScriptTool extends AbstractMCPWithScriptTool
{
    /**
     * The stable tool identifier. Used as the XWiki component hint.
     */
    public static final String TOOL_ID = "edit_document_with_script";

    @Inject
    @Named(MCPEditDocumentTool.TOOL_ID)
    private MCPTool baseTool;

    @Override
    protected MCPTool getBaseTool()
    {
        return this.baseTool;
    }

    @Override
    protected String getToolId()
    {
        return TOOL_ID;
    }

    @Override
    protected String getDescription()
    {
        return "Like edit_document, for a document that contains scripts (e.g. Velocity) or needs script right, "
            + "before or after the change: change its content by exact string replacement. Allowed only where both "
            + "you and the AI user have script right; documents needing programming right cannot be changed. Use "
            + "edit_document for other documents.";
    }

    @Override
    public String getSummary()
    {
        return "Edit a document that contains scripts by exact string replacement.";
    }
}
