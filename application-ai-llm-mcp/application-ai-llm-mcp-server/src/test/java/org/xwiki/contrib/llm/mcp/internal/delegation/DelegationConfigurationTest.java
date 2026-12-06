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

import java.util.List;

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

    private static final String RENDERING_MODE = "mcp.delegation.renderingMode";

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
        assertEquals(List.of("[mcp.delegation.agentUser] is missing: set it to the reference of the AI user."),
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
        assertEquals(RenderingMode.STRICT, this.configuration.getRenderingMode());
    }

    @Test
    void agentUserInAnotherWikiIsKept()
    {
        complete();
        this.properties.setProperty(AGENT_USER, "sub:XWiki.MCPAgent");

        assertEquals(new DocumentReference("sub", "XWiki", "MCPAgent"), this.configuration.getAgentUser());
    }

    @Test
    void theRenderingModeIsReadWhateverItsCaseAndSurroundingBlanks()
    {
        complete();
        this.properties.setProperty(RENDERING_MODE, " Programming ");

        assertEquals(RenderingMode.PROGRAMMING, this.configuration.getRenderingMode());
        assertEquals(List.of(), this.configuration.getProblems());
    }

    @Test
    void invalidValuesAreProblems()
    {
        this.properties.setProperty(AGENT_USER, "XWiki.MCPAgent");
        this.properties.setProperty(RENDERING_MODE, "off");

        assertEquals(List.of("[mcp.delegation.renderingMode] must be one of [strict, programming], not [off]. To "
            + "refuse rendered content, turn it off in the MCP administration of the wiki instead."),
            this.configuration.getProblems());
        assertEquals(RenderingMode.STRICT, this.configuration.getRenderingMode());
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
    void theGuestIsNoAIUser()
    {
        complete();
        this.properties.setProperty(AGENT_USER, "XWiki.XWikiGuest");

        assertEquals(List.of("[mcp.delegation.agentUser] must name a dedicated user, not [XWiki.XWikiGuest]."),
            this.configuration.getProblems());
    }
}
