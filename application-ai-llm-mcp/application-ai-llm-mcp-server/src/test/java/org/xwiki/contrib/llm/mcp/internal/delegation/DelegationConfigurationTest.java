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

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.configuration.internal.MemoryConfigurationSource;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationConfiguration.RenderingMode;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.XWikiPropertiesMemoryConfigurationSource;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectComponentManager;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.test.mockito.MockitoComponentManager;
import org.xwiki.wiki.descriptor.WikiDescriptorManager;

import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link DelegationConfiguration}.
 *
 * @version $Id$
 */
@ComponentTest
@ReferenceComponentList
@ComponentList(XWikiPropertiesMemoryConfigurationSource.class)
class DelegationConfigurationTest
{
    private static final String AGENT_USER = "mcp.delegation.agentUser";

    private static final String AUDIT_LOG = "mcp.delegation.auditLog";

    private static final String RENDERING_MODE = "mcp.delegation.renderingMode";

    private static final String AUDIT_PATH = "/var/log/xwiki/mcp-delegation.log";

    @InjectMockComponents
    private DelegationConfiguration configuration;

    @MockComponent
    private WikiDescriptorManager wikiDescriptorManager;

    @InjectComponentManager
    private MockitoComponentManager componentManager;

    private MemoryConfigurationSource properties;

    @BeforeEach
    void setUp() throws Exception
    {
        when(this.wikiDescriptorManager.getMainWikiId()).thenReturn("xwiki");
        this.properties = this.componentManager.getInstance(
            org.xwiki.configuration.ConfigurationSource.class, "xwikiproperties");
    }

    private void complete()
    {
        this.properties.setProperty(AGENT_USER, "XWiki.MCPAgent");
        this.properties.setProperty(AUDIT_LOG, AUDIT_PATH);
    }

    @Test
    void notRequestedWithoutAnyDelegationProperty()
    {
        this.properties.setProperty("mcp.other", "value");

        assertFalse(this.configuration.isRequested());
        assertEquals(List.of(), this.configuration.getProblems());
        assertNull(this.configuration.getAgentUser());
    }

    @Test
    void anyDelegationPropertyRequestsDelegationAndMissingMandatoryOnesAreProblems()
    {
        this.properties.setProperty(RENDERING_MODE, "strict");

        assertTrue(this.configuration.isRequested());
        assertEquals(List.of("[mcp.delegation.agentUser] is missing: set it to the reference of the AI user.",
            "[mcp.delegation.auditLog] is missing: set it to the absolute path of the audit log file."),
            this.configuration.getProblems());
        assertNull(this.configuration.getAgentUser());
    }

    @Test
    void completeConfigurationWithDefaults()
    {
        complete();

        assertTrue(this.configuration.isRequested());
        assertEquals(List.of(), this.configuration.getProblems());
        assertEquals(new DocumentReference("xwiki", "XWiki", "MCPAgent"), this.configuration.getAgentUser());
        assertEquals(Path.of(AUDIT_PATH), this.configuration.getAuditLog());
        assertEquals(RenderingMode.STRICT, this.configuration.getRenderingMode());
        assertEquals(Set.of("get_document", "query_documents", "get_tree", "get_links", "get_history",
            "get_attachment", "get_schema", "query_objects", "list_wikis", "man"),
            this.configuration.getEnabledTools());
        assertEquals(Set.of("XWiki.XWikiComments", "XWiki.TagClass"), this.configuration.getReadableClasses());
        assertEquals(Set.of("XWiki.XWikiComments"), this.configuration.getWritableClasses());
        assertEquals(Set.of(), this.configuration.getPublicCollections());
        assertFalse(this.configuration.isOldRevisionsAllowed());
        assertFalse(this.configuration.isAmbiguousAnalysisScript());
    }

    @Test
    void agentUserInAnotherWikiIsKept()
    {
        complete();
        this.properties.setProperty(AGENT_USER, "sub:XWiki.MCPAgent");

        assertEquals(new DocumentReference("sub", "XWiki", "MCPAgent"), this.configuration.getAgentUser());
    }

    @Test
    void listsAreTrimmedAndBlankEntriesDropped()
    {
        complete();
        this.properties.setProperty("mcp.delegation.enabledTools", List.of(" get_document", "", "man "));
        this.properties.setProperty("mcp.delegation.readableClasses", List.of("XWiki.TagClass"));
        this.properties.setProperty("mcp.delegation.writableClasses", List.of());
        this.properties.setProperty("mcp.delegation.publicCollections", List.of(" handbook "));
        this.properties.setProperty("mcp.delegation.allowOldRevisions", "true");
        this.properties.setProperty("mcp.delegation.ambiguousAsScript", "true");
        this.properties.setProperty(RENDERING_MODE, " Programming ");

        assertEquals(Set.of("get_document", "man"), this.configuration.getEnabledTools());
        assertEquals(Set.of("XWiki.TagClass"), this.configuration.getReadableClasses());
        assertEquals(Set.of(), this.configuration.getWritableClasses());
        assertEquals(Set.of("handbook"), this.configuration.getPublicCollections());
        assertTrue(this.configuration.isOldRevisionsAllowed());
        assertTrue(this.configuration.isAmbiguousAnalysisScript());
        assertEquals(RenderingMode.PROGRAMMING, this.configuration.getRenderingMode());
        assertEquals(List.of(), this.configuration.getProblems());
    }

    @Test
    void invalidValuesAreProblems()
    {
        this.properties.setProperty(AGENT_USER, "XWiki.MCPAgent");
        this.properties.setProperty(AUDIT_LOG, "relative/audit.log");
        this.properties.setProperty(RENDERING_MODE, "lenient");
        this.properties.setProperty("mcp.delegation.mcpPathPatterns", List.of("/rest/wikis/[^/]+/aiLLM/(mcp"));

        assertEquals(List.of(
            "[mcp.delegation.auditLog] must be an absolute path, not [relative/audit.log].",
            "[mcp.delegation.renderingMode] must be one of [strict, programming, off], not [lenient].",
            "[mcp.delegation.mcpPathPatterns] contains the invalid regular expression [/rest/wikis/[^/]+/aiLLM/(mcp].",
            "[mcp.delegation.mcpPathPatterns] must match the path of the MCP endpoint without delegation, such as "
                + "[/rest/wikis/xwiki/aiLLM/mcp]."),
            this.configuration.getProblems());
    }

    @Test
    void defaultPathPatternsCoverTheEndpointWithoutDelegationOnly()
    {
        complete();

        assertTrue(this.configuration.isMCPPath("/rest/wikis/xwiki/aiLLM/mcp"));
        assertTrue(this.configuration.isMCPPath("/rest/wikis/sub/aiLLM/mcp/.well-known/oauth-protected-resource"));
        // The delegated endpoint runs its caller checks before the switch to the AI user.
        assertFalse(this.configuration.isMCPPath("/rest/wikis/xwiki/aiLLM/delegated/mcp"));
        assertFalse(this.configuration.isMCPPath("/rest/wikis/xwiki/aiLLM/mcpx"));
        assertFalse(this.configuration.isMCPPath("/rest/wikis/xwiki/spaces/Main/pages/WebHome"));
        assertFalse(this.configuration.isMCPPath(null));
    }

    @Test
    void patternsThatMissTheEndpointWithoutDelegationAreAProblem()
    {
        complete();
        this.properties.setProperty("mcp.delegation.mcpPathPatterns", List.of());

        assertEquals(List.of("[mcp.delegation.mcpPathPatterns] must match the path of the MCP endpoint without "
            + "delegation, such as [/rest/wikis/xwiki/aiLLM/mcp]."), this.configuration.getProblems());
    }

    @Test
    void superadminIsNoAIUser()
    {
        complete();
        this.properties.setProperty(AGENT_USER, "XWiki.superadmin");

        assertEquals(List.of("[mcp.delegation.agentUser] must name a dedicated user, not [XWiki.superadmin]."),
            this.configuration.getProblems());
        assertNull(this.configuration.getAgentUser());
    }

    @Test
    void patternsThatCoverTheDelegatedEndpointAreAProblem()
    {
        complete();
        this.properties.setProperty("mcp.delegation.mcpPathPatterns",
            List.of(".*/rest/wikis/[^/]+/aiLLM/(delegated/)?mcp(/.*)?"));

        assertEquals(List.of("[mcp.delegation.mcpPathPatterns] must not match the path of the delegated MCP endpoint, "
            + "such as [/rest/wikis/xwiki/aiLLM/delegated/mcp]: it checks the caller's own rights before acting as "
            + "the AI user."), this.configuration.getProblems());
    }

    @Test
    void theGuestIsNoAIUser()
    {
        complete();
        this.properties.setProperty(AGENT_USER, "XWiki.XWikiGuest");

        assertEquals(List.of("[mcp.delegation.agentUser] must name a dedicated user, not [XWiki.XWikiGuest]."),
            this.configuration.getProblems());
    }

    @Test
    void configuredPathPatternsReplaceTheDefaults()
    {
        complete();
        this.properties.setProperty("mcp.delegation.mcpPathPatterns", List.of(".*/custom/mcp", ".*/aiLLM/mcp"));

        assertTrue(this.configuration.isMCPPath("/custom/mcp"));
        assertTrue(this.configuration.isMCPPath("/rest/wikis/xwiki/aiLLM/mcp"));
        assertFalse(this.configuration.isMCPPath("/rest/wikis/xwiki/aiLLM/mcp/x"));
    }
}
