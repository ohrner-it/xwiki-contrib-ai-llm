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
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationConfiguration.RenderingMode;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link DelegationToolRules}.
 *
 * @version $Id$
 */
@ComponentTest
class DelegationToolRulesTest
{
    private static final String COMMENTS = "XWiki.XWikiComments";

    private static final String RIGHTS = "XWiki.XWikiRights";

    private static final String BLOG = "Blog.BlogPostClass";

    @InjectMockComponents
    private DelegationToolRules rules;

    @MockComponent
    private DelegationContext context;

    @MockComponent
    private DelegationConfiguration configuration;

    @BeforeEach
    void setUp()
    {
        when(this.configuration.getRenderingMode()).thenReturn(RenderingMode.STRICT);
        when(this.configuration.getReadableClasses()).thenReturn(Set.of(COMMENTS, RIGHTS));
        when(this.configuration.getWritableClasses()).thenReturn(Set.of(COMMENTS, RIGHTS));
    }

    @Test
    void nothingIsLimitedOutsideADelegatedRequest()
    {
        when(this.configuration.getRenderingMode()).thenReturn(RenderingMode.OFF);

        assertFalse(this.rules.isRenderingRefused());
        assertFalse(this.rules.isRenderingRestricted());
        assertEquals(Optional.empty(), this.rules.getOldRevisionsRefusal());
        assertTrue(this.rules.isClassReadable(BLOG));
        assertTrue(this.rules.isClassWritable(RIGHTS));
    }

    @Test
    void renderingFollowsTheModeInADelegatedRequest()
    {
        when(this.context.isDelegatedRequest()).thenReturn(true);

        assertFalse(this.rules.isRenderingRefused());
        assertTrue(this.rules.isRenderingRestricted());

        when(this.configuration.getRenderingMode()).thenReturn(RenderingMode.PROGRAMMING);
        assertFalse(this.rules.isRenderingRefused());
        assertFalse(this.rules.isRenderingRestricted());

        when(this.configuration.getRenderingMode()).thenReturn(RenderingMode.OFF);
        assertTrue(this.rules.isRenderingRefused());
    }

    @Test
    void earlierRevisionsNeedTheConfigurationInADelegatedRequest()
    {
        when(this.context.isDelegatedRequest()).thenReturn(true);

        assertTrue(this.rules.getOldRevisionsRefusal().isPresent());

        when(this.configuration.isOldRevisionsAllowed()).thenReturn(true);
        assertEquals(Optional.empty(), this.rules.getOldRevisionsRefusal());
    }

    @Test
    void onlyListedClassesOutsideTheDeniedOnesAreReachedInADelegatedRequest()
    {
        when(this.context.isDelegatedRequest()).thenReturn(true);

        assertTrue(this.rules.isClassReadable(COMMENTS));
        assertTrue(this.rules.isClassWritable(COMMENTS));
        assertFalse(this.rules.isClassReadable(BLOG));
        assertFalse(this.rules.isClassWritable(BLOG));
        // Listed, but denied whatever the configuration says.
        assertFalse(this.rules.isClassReadable(RIGHTS));
        assertFalse(this.rules.isClassWritable(RIGHTS));
    }

    @Test
    void theDeniedClassesCoverCredentialsAndCode()
    {
        assertTrue(DelegationToolRules.DENIED_CLASSES.containsAll(Set.of("XWiki.OIDC.ConsentClass",
            "XWiki.OIDC.Provider.ClientClass", "AI.Code.AIConfigClass", "XWiki.XWikiUsers", "XWiki.XWikiGroups",
            "XWiki.JavaScriptExtension", "XWiki.WikiMacroClass", "XWiki.SchedulerJobClass")));
    }
}
