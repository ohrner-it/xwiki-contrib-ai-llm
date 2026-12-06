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
import java.util.function.Supplier;

import javax.inject.Inject;
import javax.inject.Singleton;

import org.xwiki.component.annotation.Component;
import org.xwiki.context.Execution;
import org.xwiki.context.ExecutionContext;

/**
 * The state of the MCP tool call running in the current thread, kept in its execution context: whether a tool call
 * runs at all, whether it is a write through a tool with script, and why one of its saves was refused. Holds for the
 * endpoint without delegation and for the delegated one alike.
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component(roles = MCPCallContext.class)
@Singleton
public class MCPCallContext
{
    /**
     * The execution context property marking a running tool call.
     */
    static final String TOOL_CALL_PROPERTY = "mcp.toolCall";

    /**
     * The execution context property marking a write through a tool with script.
     */
    static final String SCRIPT_WRITE_PROPERTY = "mcp.scriptWrite";

    /**
     * The execution context property holding the reason why the last save of the tool call was refused.
     */
    private static final String SAVE_REFUSAL_PROPERTY = "mcp.saveRefusal";

    @Inject
    private Execution execution;

    /**
     * Runs a tool call: until it returns, every save is checked (see
     * {@link org.xwiki.contrib.llm.mcp.internal.write.MCPWriteGuard}).
     *
     * @param <T> the type of the result
     * @param action the tool call
     * @return the result of the tool call
     */
    public <T> T runAsToolCall(Supplier<T> action)
    {
        return runMarked(TOOL_CALL_PROPERTY, action);
    }

    /**
     * @return whether the current thread runs a tool call (see {@link #runAsToolCall})
     */
    public boolean isToolCall()
    {
        return isMarked(TOOL_CALL_PROPERTY);
    }

    /**
     * Runs an action as a write through a tool with script: until it returns, a save may change content that needs
     * script right, where the current user has it (see {@link org.xwiki.contrib.llm.mcp.internal.write.MCPWriteGuard}),
     * and in a delegated request a check of script right is answered instead of refused (see
     * {@link org.xwiki.contrib.llm.mcp.internal.delegation.DelegationAccessPolicy}).
     *
     * @param <T> the type of the result
     * @param action the action
     * @return the result of the action
     */
    public <T> T runAsScriptWrite(Supplier<T> action)
    {
        return runMarked(SCRIPT_WRITE_PROPERTY, action);
    }

    /**
     * @return whether the current thread runs a write through a tool with script (see {@link #runAsScriptWrite})
     */
    public boolean isScriptWrite()
    {
        return isMarked(SCRIPT_WRITE_PROPERTY);
    }

    /**
     * Records why a save or deletion of the current tool call was refused, so that the tool call can report the
     * reason instead of a generic failure (see {@link #takeSaveRefusal()}).
     *
     * @param reason the reason, a sentence for the agent
     */
    public void recordSaveRefusal(String reason)
    {
        this.execution.getContext().setProperty(SAVE_REFUSAL_PROPERTY, reason);
    }

    /**
     * Returns and forgets the reason recorded by {@link #recordSaveRefusal(String)}.
     *
     * @return the reason, or empty when no save was refused since the last call
     */
    public Optional<String> takeSaveRefusal()
    {
        ExecutionContext context = this.execution.getContext();
        if (context == null || !(context.getProperty(SAVE_REFUSAL_PROPERTY) instanceof String reason)) {
            return Optional.empty();
        }
        context.removeProperty(SAVE_REFUSAL_PROPERTY);
        return Optional.of(reason);
    }

    /**
     * Marks the execution context while the action runs. The mark is inherited by contexts pushed on top of it, and a
     * nested call leaves the mark of the outer one in place.
     */
    private <T> T runMarked(String property, Supplier<T> action)
    {
        ExecutionContext context = this.execution.getContext();
        if (isMarked(property)) {
            return action.get();
        }
        context.newProperty(property).inherited().initial(Boolean.TRUE).declare();
        try {
            return action.get();
        } finally {
            context.removeProperty(property);
        }
    }

    private boolean isMarked(String property)
    {
        ExecutionContext context = this.execution.getContext();
        return context != null && Boolean.TRUE.equals(context.getProperty(property));
    }
}
