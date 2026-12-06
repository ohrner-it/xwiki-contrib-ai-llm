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

import javax.inject.Provider;

import jakarta.servlet.http.HttpServletRequest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.cache.CacheControl;
import org.xwiki.container.Container;
import org.xwiki.container.servlet.ServletRequest;
import org.xwiki.context.Execution;
import org.xwiki.context.ExecutionContext;
import org.xwiki.context.PropertyIsFinalException;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.rendering.async.AsyncContext;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.XWikiContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link DelegationContext}.
 *
 * @version $Id$
 */
@ComponentTest
class DelegationContextTest
{
    private static final DocumentReference AGENT = new DocumentReference("xwiki", "XWiki", "MCPAgent");

    private static final DocumentReference ALICE = new DocumentReference("xwiki", "XWiki", "Alice");

    private static final String MCP_PATH = "/rest/wikis/xwiki/aiLLM/mcp";

    @InjectMockComponents
    private DelegationContext delegationContext;

    @MockComponent
    private Execution execution;

    @MockComponent
    private Provider<XWikiContext> xcontextProvider;

    @MockComponent
    private Container container;

    @MockComponent
    private DelegationConfiguration configuration;

    @MockComponent
    private AsyncContext asyncContext;

    @MockComponent
    private CacheControl cacheControl;

    private ExecutionContext executionContext = new ExecutionContext();

    private XWikiContext xcontext = mock(XWikiContext.class);

    @BeforeEach
    void setUp()
    {
        when(this.execution.getContext()).thenReturn(this.executionContext);
        when(this.xcontextProvider.get()).thenReturn(this.xcontext);
        when(this.configuration.getAgentUser()).thenReturn(AGENT);
        when(this.xcontext.getUserReference()).thenReturn(ALICE);
    }

    @Test
    void enterDeclaresAFinalPrincipalRunsAsTheAgentUserAndBypassesAsyncRenderingAndOlderCacheEntries()
    {
        this.delegationContext.enter(ALICE);

        assertEquals(Optional.of(new DelegationPrincipal(ALICE)), this.delegationContext.getPrincipal());
        verify(this.xcontext).setUserReference(AGENT);
        verify(this.asyncContext).setEnabled(false);
        verify(this.cacheControl).setCacheReadAllowed(false);
        assertThrows(PropertyIsFinalException.class,
            () -> this.executionContext.setProperty(DelegationContext.PRINCIPAL_PROPERTY, DelegationPrincipal.guest()));
        assertThrows(PropertyIsFinalException.class,
            () -> this.executionContext.removeProperty(DelegationContext.PRINCIPAL_PROPERTY));
    }

    @Test
    void thePrincipalIsInheritedByContextsPushedOnTop()
    {
        this.delegationContext.enter(null);
        ExecutionContext pushed = new ExecutionContext();
        pushed.inheritFrom(this.executionContext);
        when(this.execution.getContext()).thenReturn(pushed);

        assertEquals(Optional.of(DelegationPrincipal.guest()), this.delegationContext.getPrincipal());
    }

    @Test
    void aSecondPrincipalIsRefused()
    {
        this.delegationContext.enter(ALICE);

        assertThrows(IllegalStateException.class, () -> this.delegationContext.enter(null));
        assertEquals(Optional.of(new DelegationPrincipal(ALICE)), this.delegationContext.getPrincipal());
    }

    @Test
    void enterIsRefusedWithoutAgentUser()
    {
        when(this.configuration.getAgentUser()).thenReturn(null);

        assertThrows(IllegalStateException.class, () -> this.delegationContext.enter(null));
        assertEquals(Optional.empty(), this.delegationContext.getPrincipal());
        verify(this.xcontext, never()).setUserReference(any());
    }

    @Test
    void aDelegatedRequestRunsAsTheAgentUserAndCarriesAPrincipal()
    {
        assertFalse(this.delegationContext.isDelegatedRequest());

        when(this.xcontext.getUserReference()).thenReturn(AGENT);
        assertFalse(this.delegationContext.isDelegatedRequest());

        this.delegationContext.enter(ALICE);
        assertTrue(this.delegationContext.isDelegatedRequest());

        when(this.xcontext.getUserReference()).thenReturn(ALICE);
        assertFalse(this.delegationContext.isDelegatedRequest());
    }

    @Test
    void noPrincipalAndNoUserWithoutContexts()
    {
        when(this.execution.getContext()).thenReturn(null);
        when(this.xcontextProvider.get()).thenReturn(null);

        assertEquals(Optional.empty(), this.delegationContext.getPrincipal());
        assertNull(this.delegationContext.getCurrentUser());
        assertFalse(this.delegationContext.isMCPRequest());
        assertNull(this.delegationContext.getProbe());
    }

    @Test
    void theMCPRequestCheckMatchesThePathOncePerRequest()
    {
        ServletRequest request = mock(ServletRequest.class);
        HttpServletRequest httpRequest = mock(HttpServletRequest.class);
        when(this.container.getRequest()).thenReturn(request);
        when(request.getRequest()).thenReturn(httpRequest);
        // The decoded path within the web application, without the path parameters the raw URI may carry.
        when(httpRequest.getRequestURI()).thenReturn("/xwiki/rest/wikis/xwiki/aiLLM/m%63p;x=1");
        when(httpRequest.getServletPath()).thenReturn("/rest");
        when(httpRequest.getPathInfo()).thenReturn("/wikis/xwiki/aiLLM/mcp");
        when(this.configuration.isMCPPath(MCP_PATH)).thenReturn(true);

        assertTrue(this.delegationContext.isMCPRequest());
        assertTrue(this.delegationContext.isMCPRequest());
        verify(this.configuration, times(1)).isMCPPath(MCP_PATH);
    }

    @Test
    void aRequestOutsideTheServletContainerIsNoMCPRequest()
    {
        assertFalse(this.delegationContext.isMCPRequest());
    }

    @Test
    void aScriptWriteLastsUntilItsActionReturnsOrFails()
    {
        assertFalse(this.delegationContext.isScriptWrite());

        assertEquals("saved", this.delegationContext.runAsScriptWrite(() -> {
            assertTrue(this.delegationContext.isScriptWrite());
            return "saved";
        }));
        assertFalse(this.delegationContext.isScriptWrite());

        assertThrows(IllegalStateException.class, () -> this.delegationContext.runAsScriptWrite(() -> {
            throw new IllegalStateException("failed");
        }));
        assertFalse(this.delegationContext.isScriptWrite());
    }

    @Test
    void aRecordedSaveRefusalIsTakenOnce()
    {
        assertEquals(Optional.empty(), this.delegationContext.takeSaveRefusal());

        this.delegationContext.recordSaveRefusal("This page is read-only.");

        assertEquals(Optional.of("This page is read-only."), this.delegationContext.takeSaveRefusal());
        assertEquals(Optional.empty(), this.delegationContext.takeSaveRefusal());
    }

    @Test
    void theProbeLivesBetweenStartAndStop()
    {
        DelegationSelfTestProbe probe = this.delegationContext.startProbe();

        assertSame(probe, this.delegationContext.getProbe());
        this.delegationContext.stopProbe();
        assertNull(this.delegationContext.getProbe());
    }
}
