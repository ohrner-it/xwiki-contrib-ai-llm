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
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationConfiguration;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationContext;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import io.modelcontextprotocol.spec.McpSchema;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link MCPWriteDocumentWithScriptTool}.
 *
 * @version $Id$
 */
@ComponentTest
class MCPWriteDocumentWithScriptToolTest
{
    private static final Map<String, Object> SCHEMA = Map.of("type", "object", "properties", Map.of());

    @InjectMockComponents
    private MCPWriteDocumentWithScriptTool tool;

    @MockComponent
    @Named(MCPWriteDocumentTool.TOOL_ID)
    private MCPTool writeDocument;

    @MockComponent
    private DelegationContext delegationContext;

    @MockComponent
    private DelegationConfiguration delegationConfiguration;

    @BeforeEach
    void setUp()
    {
        when(this.writeDocument.getToolDefinition())
            .thenReturn(McpSchema.Tool.builder(MCPWriteDocumentTool.TOOL_ID, SCHEMA).description("Write.").build());
    }

    @Test
    void itTakesTheParametersOfWriteDocumentUnderItsOwnName()
    {
        McpSchema.Tool definition = this.tool.getToolDefinition();

        assertEquals("write_document_with_script", definition.name());
        assertEquals(SCHEMA, definition.inputSchema());
        assertTrue(this.tool.isWrite());
    }

    @Test
    void itTakesTheCategoryOfWriteDocument()
    {
        when(this.writeDocument.getCategory()).thenReturn("Authoring");

        assertEquals("Authoring", this.tool.getCategory());
    }

    @Test
    void itPointsToTheManPageOfWriteDocument()
    {
        when(this.writeDocument.getManPage()).thenReturn("How to write.");

        assertEquals("The notes below are those of write_document and apply to this tool as well.\n\n"
            + "How to write.", this.tool.getManPage());
    }

    @Test
    void itHasNoManPageWhenWriteDocumentHasNone()
    {
        assertNull(this.tool.getManPage());
    }

    @Test
    void itIsOfferedOnlyWithDelegatedAccess()
    {
        assertFalse(this.tool.isEnabled());

        when(this.delegationConfiguration.isRequested()).thenReturn(true);
        assertTrue(this.tool.isEnabled());
    }

    @Test
    void itRunsWriteDocumentAsAScriptWrite()
    {
        McpSchema.CallToolRequest request = McpSchema.CallToolRequest.builder("write_document_with_script")
            .arguments(Map.of()).build();
        McpSchema.CallToolResult result = McpSchema.CallToolResult.builder().addTextContent("Saved.").build();
        when(this.writeDocument.execute(request)).thenReturn(result);
        McpSchema.CallToolResult[] duringScriptWrite = new McpSchema.CallToolResult[1];
        when(this.delegationContext.runAsScriptWrite(any())).thenAnswer(invocation -> {
            duringScriptWrite[0] = ((Supplier<McpSchema.CallToolResult>) invocation.getArgument(0)).get();
            return duringScriptWrite[0];
        });

        assertSame(result, this.tool.execute(request));
        // write_document ran inside the script write, not outside it.
        assertSame(result, duringScriptWrite[0]);
        verify(this.delegationContext).runAsScriptWrite(any());
    }

    @Test
    void nothingIsWrittenOutsideTheScriptWrite()
    {
        McpSchema.CallToolRequest request = McpSchema.CallToolRequest.builder("write_document_with_script")
            .arguments(Map.of()).build();

        this.tool.execute(request);

        // The mocked context does not run the action: write_document is only ever called through it.
        verify(this.writeDocument, never()).execute(any());
    }
}
