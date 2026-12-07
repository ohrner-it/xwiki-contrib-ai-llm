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

import java.util.Map;
import java.util.function.Supplier;

import javax.inject.Named;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.mcp.MCPTool;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationContext;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import io.modelcontextprotocol.spec.McpSchema;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link MCPEditDocumentWithScriptTool}.
 *
 * @version $Id$
 */
@ComponentTest
class MCPEditDocumentWithScriptToolTest
{
    private static final Map<String, Object> SCHEMA = Map.of("type", "object", "properties", Map.of());

    @InjectMockComponents
    private MCPEditDocumentWithScriptTool tool;

    @MockComponent
    @Named(MCPEditDocumentTool.TOOL_ID)
    private MCPTool baseTool;

    @MockComponent
    private DelegationContext delegationContext;

    @BeforeEach
    void setUp()
    {
        when(this.baseTool.getToolDefinition())
            .thenReturn(McpSchema.Tool.builder(MCPEditDocumentTool.TOOL_ID, SCHEMA).description("Write.").build());
    }

    @Test
    void itTakesTheParametersOfEditDocumentUnderItsOwnName()
    {
        McpSchema.Tool definition = this.tool.getToolDefinition();

        assertEquals("edit_document_with_script", definition.name());
        assertEquals(SCHEMA, definition.inputSchema());
        assertTrue(this.tool.isWrite());
    }

    @Test
    void itRunsEditDocumentAsAScriptWrite()
    {
        McpSchema.CallToolRequest request = McpSchema.CallToolRequest.builder("edit_document_with_script")
            .arguments(Map.of()).build();
        McpSchema.CallToolResult result = McpSchema.CallToolResult.builder().addTextContent("Saved.").build();
        when(this.baseTool.execute(request)).thenReturn(result);
        McpSchema.CallToolResult[] duringScriptWrite = new McpSchema.CallToolResult[1];
        when(this.delegationContext.runAsScriptWrite(any())).thenAnswer(invocation -> {
            duringScriptWrite[0] = ((Supplier<McpSchema.CallToolResult>) invocation.getArgument(0)).get();
            return duringScriptWrite[0];
        });

        assertSame(result, this.tool.execute(request));
        // edit_document ran inside the script write, not outside it.
        assertSame(result, duringScriptWrite[0]);
        verify(this.delegationContext).runAsScriptWrite(any());
    }
}
