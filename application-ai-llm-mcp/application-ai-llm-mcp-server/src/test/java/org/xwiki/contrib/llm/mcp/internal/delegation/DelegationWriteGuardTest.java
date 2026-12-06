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
import org.xwiki.model.EntityType;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.platform.security.requiredrights.RequiredRight;
import org.xwiki.platform.security.requiredrights.RequiredRightAnalysisResult;
import org.xwiki.platform.security.requiredrights.RequiredRightAnalyzer;
import org.xwiki.platform.security.requiredrights.RequiredRightsException;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.Right;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.doc.XWikiDocument;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link DelegationWriteGuard}.
 *
 * @version $Id$
 */
@ComponentTest
class DelegationWriteGuardTest
{
    private static final DocumentReference AGENT = new DocumentReference("xwiki", "XWiki", "MCPAgent");

    private static final DocumentReference PAGE = new DocumentReference("xwiki", "Main", "Page");

    private static final String READ_ONLY = "This page needs programming or administration right, so it is read-only "
        + "through this endpoint. Ask a user with that right to change it.";

    private static final String USE_SCRIPT_TOOL =
        "This page contains scripts or needs script right: only write_document_with_script, "
            + "edit_document_with_script and write_object_with_script can change it, where both you and the AI user "
            + "have script right.";

    private static final String AGENT_PROFILE =
        "The profile of the AI user cannot be changed or deleted through this endpoint.";

    private static final String NOT_ANALYZED =
        "The rights this page needs could not be analyzed, so it cannot be changed through this endpoint.";

    private static final String UNCLEAR = "It cannot be determined whether this page needs script right, so it "
        + "cannot be changed through this endpoint. Ask a user with script right to change it.";

    @InjectMockComponents
    private DelegationWriteGuard guard;

    @MockComponent
    private RequiredRightAnalyzer<XWikiDocument> analyzer;

    @MockComponent
    private DelegationContext context;

    @MockComponent
    private DelegationConfiguration configuration;

    @MockComponent
    private AuthorizationManager authorization;

    private XWikiDocument before = mock(XWikiDocument.class);

    private XWikiDocument after = mock(XWikiDocument.class);

    @BeforeEach
    void setUp() throws Exception
    {
        when(this.configuration.getAgentUser()).thenReturn(AGENT);
        when(this.after.getDocumentReference()).thenReturn(PAGE);
        when(this.after.getOriginalDocument()).thenReturn(this.before);
        needs(this.before);
        needs(this.after);
    }

    private void needs(XWikiDocument document, RequiredRight... rights) throws RequiredRightsException
    {
        RequiredRightAnalysisResult result = mock(RequiredRightAnalysisResult.class);
        when(result.getRequiredRights()).thenReturn(List.of(rights));
        when(this.analyzer.analyze(document)).thenReturn(List.of(result));
    }

    @Test
    void aDocumentNeedingNoRightMayBeSaved()
    {
        assertNull(this.guard.check(this.after));
    }

    @Test
    void theProfileOfTheAIUserIsNeverSaved()
    {
        when(this.after.getDocumentReference()).thenReturn(AGENT);

        assertEquals(AGENT_PROFILE, this.guard.check(this.after));
    }

    @Test
    void aDocumentNeedingProgrammingOrAdministrationRightBeforeOrAfterIsReadOnly() throws Exception
    {
        needs(this.before, RequiredRight.PROGRAM);
        assertEquals(READ_ONLY, this.guard.check(this.after));

        needs(this.before);
        needs(this.after, RequiredRight.WIKI_ADMIN);
        assertEquals(READ_ONLY, this.guard.check(this.after));
    }

    @Test
    void aDocumentNeedingScriptRightNeedsTheScriptTool() throws Exception
    {
        needs(this.after, RequiredRight.SCRIPT);

        assertEquals(USE_SCRIPT_TOOL, this.guard.check(this.after));
    }

    @Test
    void theScriptToolNeedsTheScriptRightOfTheAIUserAndThePrincipal() throws Exception
    {
        needs(this.before, RequiredRight.SCRIPT);
        when(this.context.isScriptWrite()).thenReturn(true);

        when(this.authorization.hasAccess(Right.SCRIPT, AGENT, PAGE)).thenReturn(true);
        assertNull(this.guard.check(this.after));

        when(this.authorization.hasAccess(Right.SCRIPT, AGENT, PAGE)).thenReturn(false);
        assertEquals("Changing this page needs script right on it, which the AI user or you do not have.",
            this.guard.check(this.after));
    }

    @Test
    void anAnalysisNeedingAReviewRefusesUnlessConfiguredAsScriptRight() throws Exception
    {
        when(this.context.isScriptWrite()).thenReturn(true);
        when(this.authorization.hasAccess(Right.SCRIPT, AGENT, PAGE)).thenReturn(true);

        for (List<RequiredRight> rights : List.of(List.of(RequiredRight.MAYBE_SCRIPT),
            RequiredRight.SCRIPT_AND_MAYBE_PROGRAM))
        {
            needs(this.after, rights.toArray(RequiredRight[]::new));
            when(this.configuration.isAmbiguousAnalysisScript()).thenReturn(false);
            assertEquals(UNCLEAR, this.guard.check(this.after));

            when(this.configuration.isAmbiguousAnalysisScript()).thenReturn(true);
            assertNull(this.guard.check(this.after));
        }
    }

    @Test
    void aDefiniteProgrammingNeedWinsOverAReview() throws Exception
    {
        when(this.configuration.isAmbiguousAnalysisScript()).thenReturn(true);
        needs(this.after, RequiredRight.MAYBE_SCRIPT, new RequiredRight(Right.PROGRAM, EntityType.DOCUMENT, false));

        assertEquals(READ_ONLY, this.guard.check(this.after));
    }

    @Test
    void aNewDocumentIsJudgedByItsContentAlone() throws Exception
    {
        // The document being created is new as well, until it is saved.
        when(this.before.isNew()).thenReturn(true);
        when(this.after.isNew()).thenReturn(true);
        needs(this.before, RequiredRight.PROGRAM);

        assertNull(this.guard.check(this.after));

        needs(this.after, RequiredRight.SCRIPT);
        assertEquals(USE_SCRIPT_TOOL, this.guard.check(this.after));
    }

    @Test
    void aFailingAnalysisRefuses() throws Exception
    {
        when(this.analyzer.analyze(this.after)).thenThrow(new RequiredRightsException("broken", null));

        assertEquals(NOT_ANALYZED, this.guard.check(this.after));
    }

    @Test
    void aDocumentNeedingProgrammingRightMayBeDeletedAsDeletingCreatesNoScript() throws Exception
    {
        needs(this.after, RequiredRight.PROGRAM);

        assertNull(this.guard.checkDeletion(this.after));
    }

    @Test
    void theProfileOfTheAIUserIsNeverDeleted()
    {
        when(this.after.getDocumentReference()).thenReturn(AGENT);

        assertEquals(AGENT_PROFILE, this.guard.checkDeletion(this.after));
    }
}
