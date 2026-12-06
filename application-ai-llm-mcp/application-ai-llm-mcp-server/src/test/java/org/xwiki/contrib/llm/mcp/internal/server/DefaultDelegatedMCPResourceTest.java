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

import java.lang.reflect.Field;
import java.net.URI;
import java.util.List;
import java.util.Optional;

import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.UriInfo;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.xwiki.container.Container;
import org.xwiki.container.servlet.ServletRequest;
import org.xwiki.container.servlet.ServletResponse;
import org.xwiki.contrib.llm.mcp.internal.access.MCPCallerAccess;
import org.xwiki.contrib.llm.mcp.internal.access.MCPCallerAccess.Refusal;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationConfiguration;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationContext;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationSelfTest;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.rest.XWikiResource;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link DefaultDelegatedMCPResource}: the parts specific to the delegated endpoint. The caller checks it
 * shares with the endpoint without delegation are tested in {@link DefaultMCPResourceTest}.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
@SuppressWarnings("checkstyle:ClassFanOutComplexity")
class DefaultDelegatedMCPResourceTest
{
    private static final String WIKI_NAME = "testwiki";

    private static final DocumentReference ALICE = new DocumentReference("xwiki", "XWiki", "Alice");

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @InjectMockComponents
    private DefaultDelegatedMCPResource resource;

    @MockComponent
    private XWikiMCPServerManager mcpServerManager;

    @MockComponent
    private MCPServerConfiguration mcpConfig;

    @MockComponent
    private Container container;

    @MockComponent
    private MCPCallerAccess callerAccess;

    @MockComponent
    private OIDCProviderStatus oidcProviderStatus;

    @MockComponent
    private DelegationConfiguration delegationConfiguration;

    @MockComponent
    private DelegationSelfTest selfTest;

    @MockComponent
    private DelegationContext delegationContext;

    @Mock
    private HttpServletRequest request;

    @Mock
    private HttpServletResponse response;

    @Mock
    private UriInfo uriInfo;

    @BeforeEach
    void setUp() throws Exception
    {
        when(this.mcpConfig.isEnabled(WIKI_NAME)).thenReturn(true);
        when(this.mcpConfig.isCanonicalWikiId(WIKI_NAME)).thenReturn(true);
        when(this.delegationConfiguration.isRequested()).thenReturn(true);
        when(this.selfTest.check()).thenReturn(List.of());
        when(this.callerAccess.check(any(), any())).thenReturn(Optional.empty());
        ServletRequest servletRequest = mock();
        when(servletRequest.getRequest()).thenReturn(this.request);
        ServletResponse servletResponse = mock();
        when(servletResponse.getResponse()).thenReturn(this.response);
        when(this.container.getRequest()).thenReturn(servletRequest);
        when(this.container.getResponse()).thenReturn(servletResponse);
        Field uriInfoField = XWikiResource.class.getDeclaredField("uriInfo");
        uriInfoField.setAccessible(true);
        uriInfoField.set(this.resource, this.uriInfo);
    }

    private int statusOf(WebApplicationException exception)
    {
        return exception.getResponse().getStatus();
    }

    @Test
    void anAuthenticatedCallerIsServedAsTheAgentUserOnTheirBehalf() throws Exception
    {
        this.oldcore.getXWikiContext().setUserReference(ALICE);

        this.resource.handlePost(WIKI_NAME);

        InOrder order = inOrder(this.delegationContext, this.mcpServerManager);
        order.verify(this.delegationContext).enter(ALICE);
        order.verify(this.mcpServerManager).handleRequest(WIKI_NAME, this.request, this.response);
    }

    @Test
    void aGuestIsServedOnBehalfOfTheGuestUserWhenTheWikiAllowsGuests() throws Exception
    {
        when(this.mcpConfig.isGuestAccessAllowed(WIKI_NAME)).thenReturn(true);

        this.resource.handleGet(WIKI_NAME);

        verify(this.delegationContext).enter(null);
        verify(this.mcpServerManager).handleRequest(WIKI_NAME, this.request, this.response);
    }

    @Test
    void aGuestIsRefusedWith401WhenTheWikiDoesNotAllowGuests() throws Exception
    {
        WebApplicationException exception =
            assertThrows(WebApplicationException.class, () -> this.resource.handlePost(WIKI_NAME));

        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, statusOf(exception));
        verify(this.delegationContext, never()).enter(any());
        verify(this.mcpServerManager, never()).handleRequest(any(), any(), any());
    }

    @Test
    void theCallerRulesApplyToTheCallerBeforeTheSwitch() throws Exception
    {
        this.oldcore.getXWikiContext().setUserReference(ALICE);
        when(this.callerAccess.check(WIKI_NAME, ALICE)).thenReturn(Optional.of(Refusal.GROUP));

        WebApplicationException exception =
            assertThrows(WebApplicationException.class, () -> this.resource.handleDelete(WIKI_NAME));

        assertEquals(HttpServletResponse.SC_FORBIDDEN, statusOf(exception));
        verify(this.delegationContext, never()).enter(any());
    }

    @Test
    void everyRequestIsRefusedWith503WhileTheSelfTestFails() throws Exception
    {
        this.oldcore.getXWikiContext().setUserReference(ALICE);
        when(this.selfTest.check()).thenReturn(List.of("The AI user does not exist."));

        WebApplicationException exception =
            assertThrows(WebApplicationException.class, () -> this.resource.handlePost(WIKI_NAME));

        assertEquals(HttpServletResponse.SC_SERVICE_UNAVAILABLE, statusOf(exception));
        assertEquals("Delegated MCP access is not ready. The wiki administrator finds the reason in the server log.",
            exception.getResponse().getEntity());
        verify(this.delegationContext, never()).enter(any());
        verify(this.mcpServerManager, never()).handleRequest(any(), any(), any());
    }

    @Test
    void theEndpointAnswers404WhenDelegatedAccessIsNotConfigured() throws Exception
    {
        when(this.delegationConfiguration.isRequested()).thenReturn(false);
        this.oldcore.getXWikiContext().setUserReference(ALICE);

        WebApplicationException exception =
            assertThrows(WebApplicationException.class, () -> this.resource.handlePost(WIKI_NAME));

        assertEquals(HttpServletResponse.SC_NOT_FOUND, statusOf(exception));
        verify(this.selfTest, never()).check();
        try (Response metadata = this.resource.handleGetOAuthMetadata(WIKI_NAME)) {
            assertEquals(HttpServletResponse.SC_NOT_FOUND, metadata.getStatus());
        }
    }

    @Test
    void theMetadataNameTheDelegatedEndpointAsResource() throws Exception
    {
        when(this.oidcProviderStatus.isAdvertisable(WIKI_NAME)).thenReturn(true);
        when(this.uriInfo.getAbsolutePath()).thenReturn(
            new URI("https://server/rest/wikis/testwiki/aiLLM/delegated/mcp/.well-known/oauth-protected-resource"));
        when(this.uriInfo.getBaseUri()).thenReturn(new URI("https://server/rest/"));

        try (Response metadata = this.resource.handleGetOAuthMetadata(WIKI_NAME)) {
            assertEquals("{\"resource\":\"https://server/rest/wikis/testwiki/aiLLM/delegated/mcp\","
                + "\"authorization_servers\":[\"https://server/oidc\"],\"bearer_methods_supported\":[\"header\"]}",
                metadata.getEntity());
        }
    }
}
