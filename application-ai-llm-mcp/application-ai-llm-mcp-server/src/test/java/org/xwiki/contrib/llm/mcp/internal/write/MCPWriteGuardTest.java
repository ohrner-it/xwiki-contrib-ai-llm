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
package org.xwiki.contrib.llm.mcp.internal.write;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.xwiki.bridge.DocumentAccessBridge;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationConfiguration;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationContext;
import org.xwiki.contrib.llm.mcp.internal.server.MCPCallContext;
import org.xwiki.model.EntityType;
import org.xwiki.model.reference.ClassPropertyReference;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReference;
import org.xwiki.model.reference.ObjectReference;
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
 * Tests for {@link MCPWriteGuard}.
 *
 * @version $Id$
 */
@ComponentTest
class MCPWriteGuardTest
{
    private static final DocumentReference AGENT = new DocumentReference("xwiki", "XWiki", "MCPAgent");

    private static final DocumentReference ALICE = new DocumentReference("xwiki", "XWiki", "Alice");

    private static final DocumentReference PAGE = new DocumentReference("xwiki", "Main", "Page");

    private static final ObjectReference OBJECT = new ObjectReference("XWiki.UIExtensionClass[0]", PAGE);

    private static final String READ_ONLY = "This page needs programming or administration right, so it is read-only "
        + "through this endpoint. Ask a user with that right to change it.";

    private static final String USE_SCRIPT_TOOL_DELEGATED =
        "This page contains scripts or needs script right: only write_document_with_script, "
            + "edit_document_with_script and write_object_with_script can change it, where both you and the AI user "
            + "have script right.";

    private static final String USE_SCRIPT_TOOL =
        "This page contains scripts or needs script right: only write_document_with_script, "
            + "edit_document_with_script and write_object_with_script can change it, where you have script right.";

    private static final String AGENT_PROFILE =
        "The profile of the AI user cannot be changed or deleted through this endpoint.";

    private static final String NOT_ANALYZED =
        "The rights this page needs could not be analyzed, so it cannot be changed through this endpoint.";

    @InjectMockComponents
    private MCPWriteGuard guard;

    @MockComponent
    private RequiredRightAnalyzer<XWikiDocument> analyzer;

    @MockComponent
    private DelegationContext delegationContext;

    @MockComponent
    private MCPCallContext callContext;

    @MockComponent
    private DelegationConfiguration configuration;

    @MockComponent
    private AuthorizationManager authorization;

    @MockComponent
    private DocumentAccessBridge documentAccessBridge;

    private XWikiDocument before = mock(XWikiDocument.class);

    private XWikiDocument after = mock(XWikiDocument.class);

    @BeforeEach
    void setUp() throws Exception
    {
        when(this.configuration.getAgentUser()).thenReturn(AGENT);
        when(this.documentAccessBridge.getCurrentUserReference()).thenReturn(ALICE);
        when(this.after.getDocumentReference()).thenReturn(PAGE);
        when(this.after.getOriginalDocument()).thenReturn(this.before);
        when(this.after.isContentDirty()).thenReturn(true);
        needs(this.before, PAGE);
        needs(this.after, PAGE);
    }

    private void needs(XWikiDocument document, EntityReference entity, RequiredRight... rights)
        throws RequiredRightsException
    {
        List<RequiredRightAnalysisResult> results = List.of(result(entity, rights));
        when(this.analyzer.analyze(document)).thenReturn(results);
    }

    private void needsInContentAndObject(XWikiDocument document, List<RequiredRight> content,
        List<RequiredRight> object) throws RequiredRightsException
    {
        List<RequiredRightAnalysisResult> results = new ArrayList<>();
        results.add(result(PAGE, content.toArray(RequiredRight[]::new)));
        results.add(result(OBJECT, object.toArray(RequiredRight[]::new)));
        when(this.analyzer.analyze(document)).thenReturn(results);
    }

    private static RequiredRightAnalysisResult result(EntityReference entity, RequiredRight... rights)
    {
        RequiredRightAnalysisResult result = mock(RequiredRightAnalysisResult.class);
        when(result.getEntityReference()).thenReturn(entity);
        when(result.getRequiredRights()).thenReturn(List.of(rights));
        return result;
    }

    private void delegated()
    {
        when(this.delegationContext.isDelegatedRequest()).thenReturn(true);
        when(this.documentAccessBridge.getCurrentUserReference()).thenReturn(AGENT);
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
    void aDocumentThatNeededProgrammingRightBeforeIsReadOnly() throws Exception
    {
        needs(this.before, PAGE, RequiredRight.PROGRAM);

        assertEquals(READ_ONLY, this.guard.check(this.after));
    }

    @Test
    void aDocumentNeedingAdministrationRightAfterIsReadOnly() throws Exception
    {
        needs(this.after, PAGE, RequiredRight.WIKI_ADMIN);

        assertEquals(READ_ONLY, this.guard.check(this.after));
    }

    @Test
    void aDocumentNeedingScriptRightNeedsTheScriptTool() throws Exception
    {
        needs(this.after, PAGE, RequiredRight.SCRIPT);

        assertEquals(USE_SCRIPT_TOOL, this.guard.check(this.after));
    }

    @Test
    void inADelegatedRequestTheRefusalNamesTheScriptRightOfTheAIUserToo() throws Exception
    {
        delegated();
        needs(this.after, PAGE, RequiredRight.SCRIPT);

        assertEquals(USE_SCRIPT_TOOL_DELEGATED, this.guard.check(this.after));
    }

    @Test
    void theScriptToolSavesWhereTheCurrentUserHasScriptRight() throws Exception
    {
        needs(this.before, PAGE, RequiredRight.SCRIPT);
        when(this.callContext.isScriptWrite()).thenReturn(true);
        when(this.authorization.hasAccess(Right.SCRIPT, ALICE, PAGE)).thenReturn(true);

        assertNull(this.guard.check(this.after));
    }

    @Test
    void theScriptToolIsRefusedWithoutScriptRightOfTheCurrentUser() throws Exception
    {
        needs(this.before, PAGE, RequiredRight.SCRIPT);
        when(this.callContext.isScriptWrite()).thenReturn(true);

        assertEquals("Changing this page needs script right on it, which you do not have.",
            this.guard.check(this.after));
    }

    @Test
    void inADelegatedRequestTheScriptToolChecksTheScriptRightOfTheAIUser() throws Exception
    {
        delegated();
        needs(this.before, PAGE, RequiredRight.SCRIPT);
        when(this.callContext.isScriptWrite()).thenReturn(true);
        // The delegation wrapper of the authorization manager answers this check for the AI user and the principal.
        when(this.authorization.hasAccess(Right.SCRIPT, AGENT, PAGE)).thenReturn(true);

        assertNull(this.guard.check(this.after));
    }

    @Test
    void inADelegatedRequestTheScriptToolIsRefusedWithoutTheScriptRightOfBoth() throws Exception
    {
        delegated();
        needs(this.before, PAGE, RequiredRight.SCRIPT);
        when(this.callContext.isScriptWrite()).thenReturn(true);

        assertEquals("Changing this page needs script right on it, which the AI user or you do not have.",
            this.guard.check(this.after));
    }

    /**
     * @return what XWiki reports for a script macro such as Velocity, and for a macro it cannot analyze
     */
    static Stream<List<RequiredRight>> analysesThatMayNeedProgrammingRight()
    {
        return Stream.of(RequiredRight.SCRIPT_AND_MAYBE_PROGRAM, List.of(RequiredRight.MAYBE_SCRIPT));
    }

    @ParameterizedTest
    @MethodSource("analysesThatMayNeedProgrammingRight")
    void anAnalysisThatMayNeedProgrammingRightNeedsTheScriptTool(List<RequiredRight> rights) throws Exception
    {
        needs(this.after, PAGE, rights.toArray(RequiredRight[]::new));

        assertEquals(USE_SCRIPT_TOOL, this.guard.check(this.after));
    }

    @ParameterizedTest
    @MethodSource("analysesThatMayNeedProgrammingRight")
    void anAnalysisThatMayNeedProgrammingRightIsSavedByTheScriptTool(List<RequiredRight> rights) throws Exception
    {
        needs(this.after, PAGE, rights.toArray(RequiredRight[]::new));
        when(this.callContext.isScriptWrite()).thenReturn(true);
        when(this.authorization.hasAccess(Right.SCRIPT, ALICE, PAGE)).thenReturn(true);

        assertNull(this.guard.check(this.after));
    }

    @Test
    void aDefiniteProgrammingNeedWinsOverAMaybe() throws Exception
    {
        needs(this.after, PAGE, RequiredRight.MAYBE_SCRIPT,
            new RequiredRight(Right.PROGRAM, EntityType.DOCUMENT, false));

        assertEquals(READ_ONLY, this.guard.check(this.after));
    }

    @Test
    void theContentCountsOnlyWhenTheSaveChangesIt() throws Exception
    {
        // XWiki changes the content author only when the content or the title changes.
        when(this.after.isContentDirty()).thenReturn(false);
        needsInContentAndObject(this.before, List.of(RequiredRight.PROGRAM), List.of());
        needsInContentAndObject(this.after, RequiredRight.SCRIPT_AND_MAYBE_PROGRAM, List.of());

        assertNull(this.guard.check(this.after));
    }

    @Test
    void theObjectsCountOnEverySave() throws Exception
    {
        // Every save makes the saving user the metadata author, with whose rights objects such as UI extensions run.
        when(this.after.isContentDirty()).thenReturn(false);
        needsInContentAndObject(this.after, List.of(), List.of(RequiredRight.SCRIPT));

        assertEquals(USE_SCRIPT_TOOL, this.guard.check(this.after));
    }

    @Test
    void theObjectsOfTheDocumentBeforeTheChangeCountOnEverySave() throws Exception
    {
        when(this.after.isContentDirty()).thenReturn(false);
        needsInContentAndObject(this.before, List.of(), List.of(RequiredRight.SCRIPT));

        assertEquals(USE_SCRIPT_TOOL, this.guard.check(this.after));
    }

    @Test
    void theClassDefinitionCountsOnEverySave() throws Exception
    {
        when(this.after.isContentDirty()).thenReturn(false);
        needs(this.after, new ClassPropertyReference("total", PAGE), RequiredRight.SCRIPT);

        assertEquals(USE_SCRIPT_TOOL, this.guard.check(this.after));
    }

    @Test
    void aNewDocumentIsJudgedWithoutItsPreviousState() throws Exception
    {
        // The document being created is new as well, until it is saved.
        when(this.before.isNew()).thenReturn(true);
        when(this.after.isNew()).thenReturn(true);
        needs(this.before, PAGE, RequiredRight.PROGRAM);

        assertNull(this.guard.check(this.after));
    }

    @Test
    void aNewDocumentNeedingScriptRightNeedsTheScriptTool() throws Exception
    {
        when(this.before.isNew()).thenReturn(true);
        when(this.after.isNew()).thenReturn(true);
        needs(this.after, PAGE, RequiredRight.SCRIPT);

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
        needs(this.after, PAGE, RequiredRight.PROGRAM);

        assertNull(this.guard.checkDeletion(this.after));
    }

    @Test
    void theProfileOfTheAIUserIsNeverDeleted()
    {
        when(this.after.getDocumentReference()).thenReturn(AGENT);

        assertEquals(AGENT_PROFILE, this.guard.checkDeletion(this.after));
    }
}
