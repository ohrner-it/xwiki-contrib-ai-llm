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
package org.xwiki.contrib.llm.mcp.internal.server;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.context.Execution;
import org.xwiki.context.ExecutionContext;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link MCPCallContext}.
 *
 * @version $Id$
 */
@ComponentTest
class MCPCallContextTest
{
    @InjectMockComponents
    private MCPCallContext callContext;

    @MockComponent
    private Execution execution;

    private ExecutionContext executionContext = new ExecutionContext();

    @BeforeEach
    void setUp()
    {
        when(this.execution.getContext()).thenReturn(this.executionContext);
    }

    @Test
    void aToolCallLastsUntilItsActionReturns()
    {
        assertFalse(this.callContext.isToolCall());

        assertEquals("done", this.callContext.runAsToolCall(() -> {
            assertTrue(this.callContext.isToolCall());
            return "done";
        }));
        assertFalse(this.callContext.isToolCall());
    }

    @Test
    void aToolCallEndsWhenItsActionFails()
    {
        assertThrows(IllegalStateException.class, () -> this.callContext.runAsToolCall(() -> {
            throw new IllegalStateException("failed");
        }));

        assertFalse(this.callContext.isToolCall());
    }

    @Test
    void aNestedToolCallLeavesTheOuterOneMarked()
    {
        assertEquals(Boolean.TRUE, this.callContext.runAsToolCall(() -> {
            this.callContext.runAsToolCall(() -> "inner");
            return this.callContext.isToolCall();
        }));
    }

    @Test
    void aToolCallIsInheritedByAContextPushedOnTop()
    {
        this.callContext.runAsToolCall(() -> {
            ExecutionContext child = new ExecutionContext();
            child.inheritFrom(this.executionContext);
            when(this.execution.getContext()).thenReturn(child);
            assertTrue(this.callContext.isToolCall());
            when(this.execution.getContext()).thenReturn(this.executionContext);
            return null;
        });
    }

    @Test
    void aScriptWriteLastsUntilItsActionReturns()
    {
        assertFalse(this.callContext.isScriptWrite());

        assertEquals("saved", this.callContext.runAsScriptWrite(() -> {
            assertTrue(this.callContext.isScriptWrite());
            return "saved";
        }));
        assertFalse(this.callContext.isScriptWrite());
    }

    @Test
    void aScriptWriteEndsWhenItsActionFails()
    {
        assertThrows(IllegalStateException.class, () -> this.callContext.runAsScriptWrite(() -> {
            throw new IllegalStateException("failed");
        }));

        assertFalse(this.callContext.isScriptWrite());
    }

    @Test
    void aRecordedSaveRefusalIsTakenOnce()
    {
        assertEquals(Optional.empty(), this.callContext.takeSaveRefusal());

        this.callContext.recordSaveRefusal("This page is read-only.");

        assertEquals(Optional.of("This page is read-only."), this.callContext.takeSaveRefusal());
        assertEquals(Optional.empty(), this.callContext.takeSaveRefusal());
    }

    @Test
    void nothingIsMarkedWithoutExecutionContext()
    {
        when(this.execution.getContext()).thenReturn(null);

        assertFalse(this.callContext.isToolCall());
        assertFalse(this.callContext.isScriptWrite());
        assertEquals(Optional.empty(), this.callContext.takeSaveRefusal());
    }
}
