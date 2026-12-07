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
package org.xwiki.contrib.llm.mcp.internal.delegation;

import java.util.Optional;
import java.util.function.Supplier;

import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;

import jakarta.servlet.http.HttpServletRequest;

import org.apache.commons.lang3.StringUtils;
import org.xwiki.cache.CacheControl;
import org.xwiki.component.annotation.Component;
import org.xwiki.container.Container;
import org.xwiki.container.servlet.ServletRequest;
import org.xwiki.context.Execution;
import org.xwiki.context.ExecutionContext;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.rendering.async.AsyncContext;

import com.xpn.xwiki.XWikiContext;

/**
 * The state of delegated MCP access in the execution context of the current thread. A delegated request runs as
 * the AI user and carries its principal (see {@link DelegationPrincipal}) in a final, inherited execution context
 * property: once declared, nothing can replace or remove it for the rest of the request, and contexts pushed on top
 * of it in the same thread see it. Threads with an execution context of their own (jobs, asynchronous rendering)
 * do not: running as the AI user without principal, they are refused every right (see
 * {@link DelegationAccessPolicy}).
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component(roles = DelegationContext.class)
@Singleton
public class DelegationContext
{
    /**
     * The execution context property holding the principal of a delegated request.
     */
    static final String PRINCIPAL_PROPERTY = "mcp.delegation.principal";

    /**
     * The execution context property holding the probe of a running self-test.
     */
    static final String PROBE_PROPERTY = "mcp.delegation.selfTestProbe";

    /**
     * The execution context property marking a save through a tool with script, for which script right is checked
     * instead of refused.
     */
    static final String SCRIPT_WRITE_PROPERTY = "mcp.delegation.scriptWrite";

    /**
     * The execution context property holding the reason why the last save of a delegated request was refused.
     */
    private static final String SAVE_REFUSAL_PROPERTY = "mcp.delegation.saveRefusal";

    /**
     * The execution context property remembering whether the request goes to an MCP endpoint, so that the request
     * path is matched once per request instead of on every rights check.
     */
    private static final String MCP_REQUEST_PROPERTY = "mcp.delegation.mcpRequest";

    @Inject
    private Execution execution;

    @Inject
    private Provider<XWikiContext> xcontextProvider;

    @Inject
    private Container container;

    @Inject
    private DelegationConfiguration configuration;

    @Inject
    private AsyncContext asyncContext;

    @Inject
    private CacheControl cacheControl;

    /**
     * Turns the current request into a delegated request: declares the principal, makes the AI user the current
     * user, switches asynchronous rendering off and refuses rendering cache entries computed before this request,
     * so that no content rendered for another user is served (see {@link CacheControl#setCacheReadAllowed}).
     *
     * @param caller the user on whose behalf the AI user acts, {@code null} for the guest user
     * @throws IllegalStateException if the request already carries a principal, or delegation is not configured
     */
    public void enter(DocumentReference caller)
    {
        DelegationPrincipal principal = caller != null ? new DelegationPrincipal(caller) : DelegationPrincipal.guest();
        DocumentReference agentUser = this.configuration.getAgentUser();
        if (agentUser == null) {
            throw new IllegalStateException("Delegated MCP access is not configured: no AI user.");
        }
        ExecutionContext context = this.execution.getContext();
        if (context.hasProperty(PRINCIPAL_PROPERTY)) {
            throw new IllegalStateException("The request already acts on behalf of a principal.");
        }
        context.newProperty(PRINCIPAL_PROPERTY).inherited().makeFinal().initial(principal).declare();
        this.xcontextProvider.get().setUserReference(agentUser);
        this.asyncContext.setEnabled(false);
        this.cacheControl.setCacheReadAllowed(false);
    }

    /**
     * @return the principal of the current request, or empty when the request is not a delegated one
     */
    public Optional<DelegationPrincipal> getPrincipal()
    {
        ExecutionContext context = this.execution.getContext();
        if (context != null && context.getProperty(PRINCIPAL_PROPERTY) instanceof DelegationPrincipal principal) {
            return Optional.of(principal);
        }
        return Optional.empty();
    }

    /**
     * @return whether the current request is a delegated request: it runs as the AI user and carries a principal
     */
    public boolean isDelegatedRequest()
    {
        DocumentReference agentUser = this.configuration.getAgentUser();
        return agentUser != null && agentUser.equals(getCurrentUser()) && getPrincipal().isPresent();
    }

    /**
     * @return the current user, or {@code null} for the guest user and when there is no XWiki context
     */
    public DocumentReference getCurrentUser()
    {
        XWikiContext xcontext = this.xcontextProvider.get();
        return xcontext != null ? xcontext.getUserReference() : null;
    }

    /**
     * @return whether the current request goes to an MCP endpoint the safety net covers (see
     *     {@link DelegationConfiguration#isMCPPath(String)})
     */
    public boolean isMCPRequest()
    {
        ExecutionContext context = this.execution.getContext();
        if (context == null) {
            return false;
        }
        if (context.getProperty(MCP_REQUEST_PROPERTY) instanceof Boolean known) {
            return known;
        }
        // The servlet and path info are decoded and free of path parameters, unlike the raw request URI, and JAX-RS
        // dispatches on the same decoded path.
        boolean mcpRequest = false;
        if (this.container.getRequest() instanceof ServletRequest servletRequest) {
            HttpServletRequest request = servletRequest.getRequest();
            mcpRequest = this.configuration.isMCPPath(
                StringUtils.defaultString(request.getServletPath()) + StringUtils.defaultString(request.getPathInfo()));
        }
        context.setProperty(MCP_REQUEST_PROPERTY, mcpRequest);
        return mcpRequest;
    }

    /**
     * Runs an action as a write through a tool with script: until it returns, a check of script right is answered with
     * the script right of the AI user and of the principal instead of being refused (see
     * {@link DelegationAccessPolicy}), and a save may change content that needs script right (see
     * {@link DelegationWriteGuard}).
     *
     * @param <T> the type of the result
     * @param action the action
     * @return the result of the action
     */
    public <T> T runAsScriptWrite(Supplier<T> action)
    {
        ExecutionContext context = this.execution.getContext();
        context.setProperty(SCRIPT_WRITE_PROPERTY, Boolean.TRUE);
        try {
            return action.get();
        } finally {
            context.removeProperty(SCRIPT_WRITE_PROPERTY);
        }
    }

    /**
     * @return whether the current thread runs a write through a tool with script (see {@link #runAsScriptWrite})
     */
    public boolean isScriptWrite()
    {
        ExecutionContext context = this.execution.getContext();
        return context != null && Boolean.TRUE.equals(context.getProperty(SCRIPT_WRITE_PROPERTY));
    }

    /**
     * Records why a save or deletion of the current request was refused, so that the tool call can report the reason
     * instead of a generic failure (see {@link #takeSaveRefusal()}).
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
     * @return the probe of the self-test running in this thread, or {@code null}
     */
    DelegationSelfTestProbe getProbe()
    {
        ExecutionContext context = this.execution.getContext();
        return context != null && context.getProperty(PROBE_PROPERTY) instanceof DelegationSelfTestProbe probe
            ? probe : null;
    }

    /**
     * Starts a self-test probe in this thread: until {@link #stopProbe()}, every rights check that reaches the
     * delegation wrapper is counted by the probe and refused.
     *
     * @return the probe
     */
    DelegationSelfTestProbe startProbe()
    {
        DelegationSelfTestProbe probe = new DelegationSelfTestProbe();
        this.execution.getContext().setProperty(PROBE_PROPERTY, probe);
        return probe;
    }

    /**
     * Stops the self-test probe of this thread.
     */
    void stopProbe()
    {
        this.execution.getContext().removeProperty(PROBE_PROPERTY);
    }
}
