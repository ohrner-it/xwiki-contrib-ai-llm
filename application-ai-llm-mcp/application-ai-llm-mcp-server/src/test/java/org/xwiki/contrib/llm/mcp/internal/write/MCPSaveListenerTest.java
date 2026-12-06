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
import java.util.Optional;

import javax.inject.Named;
import javax.inject.Provider;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xwiki.bridge.event.DocumentCreatingEvent;
import org.xwiki.bridge.event.DocumentDeletingEvent;
import org.xwiki.bridge.event.DocumentUpdatingEvent;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationContext;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationPrincipal;
import org.xwiki.contrib.llm.mcp.internal.server.MCPCallContext;
import org.xwiki.model.document.DocumentAuthors;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReference;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.user.UserReference;
import org.xwiki.user.UserReferenceResolver;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link MCPSaveListener}. An oldcore test, as comparing objects needs XWiki's components.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
class MCPSaveListenerTest
{
    private static final DocumentReference ALICE = new DocumentReference("xwiki", "XWiki", "Alice");

    private static final DocumentReference PAGE = new DocumentReference("xwiki", "Main", "Page");

    private static final String AUTHOR = "author";

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.ERROR);

    private static final String NOT_CHECKED_LOG =
        "Refused the change of [xwiki:Main.Page] by an MCP request, as it could not be checked.";

    @InjectMockComponents
    private MCPSaveListener listener;

    @MockComponent
    private DelegationContext context;

    @MockComponent
    private MCPCallContext callContext;

    @MockComponent
    private Provider<MCPWriteGuard> writeGuardProvider;

    @MockComponent
    private MCPWriteGuard writeGuard;

    @MockComponent
    @Named("document")
    private UserReferenceResolver<DocumentReference> userResolver;

    private XWikiDocument document = mock(XWikiDocument.class);

    private XWikiDocument original = mock(XWikiDocument.class);

    private DocumentAuthors authors = mock(DocumentAuthors.class);

    private UserReference aliceUser = mock(UserReference.class);

    @BeforeEach
    void setUp()
    {
        when(this.writeGuardProvider.get()).thenReturn(this.writeGuard);
        when(this.context.isDelegatedRequest()).thenReturn(true);
        when(this.callContext.isToolCall()).thenReturn(true);
        when(this.context.getPrincipal()).thenReturn(Optional.of(new DelegationPrincipal(ALICE)));
        when(this.document.getDocumentReference()).thenReturn(PAGE);
        when(this.document.getAuthors()).thenReturn(this.authors);
        when(this.document.getOriginalDocument()).thenReturn(this.original);
        when(this.document.getXObjects(any(EntityReference.class))).thenReturn(List.of());
        when(this.userResolver.resolve(ALICE)).thenReturn(this.aliceUser);
    }

    private static BaseObject comment(int number, String author, String text)
    {
        BaseObject comment = new BaseObject();
        comment.setNumber(number);
        comment.setStringValue(AUTHOR, author);
        comment.setLargeStringValue("comment", text);
        return comment;
    }

    @Test
    void aSaveOutsideToolCallsAndDelegatedRequestsIsLeftAlone()
    {
        when(this.context.isDelegatedRequest()).thenReturn(false);
        when(this.callContext.isToolCall()).thenReturn(false);

        this.listener.onEvent(new DocumentUpdatingEvent(PAGE), this.document, null);

        verify(this.document, never()).setComment(any());
        verify(this.writeGuard, never()).check(any());
    }

    @Test
    void aSaveOfAToolCallWithoutDelegationIsCheckedButNotCompleted()
    {
        when(this.context.isDelegatedRequest()).thenReturn(false);
        when(this.document.getComment()).thenReturn("Fix typo");
        DocumentUpdatingEvent event = new DocumentUpdatingEvent(PAGE);

        this.listener.onEvent(event, this.document, null);

        assertFalse(event.isCanceled());
        verify(this.writeGuard).check(this.document);
        verify(this.document, never()).setComment(any());
        verify(this.authors, never()).setOriginalMetadataAuthor(any());
    }

    @Test
    void aSaveOfAToolCallWithoutDelegationTheGuardRefusesIsCancelled()
    {
        when(this.context.isDelegatedRequest()).thenReturn(false);
        when(this.writeGuard.check(this.document)).thenReturn("This page is read-only.");
        DocumentUpdatingEvent event = new DocumentUpdatingEvent(PAGE);

        this.listener.onEvent(event, this.document, null);

        assertTrue(event.isCanceled());
        verify(this.callContext).recordSaveRefusal("This page is read-only.");
    }

    @Test
    void aDeletionOfAToolCallWithoutDelegationIsLeftAlone()
    {
        when(this.context.isDelegatedRequest()).thenReturn(false);
        DocumentDeletingEvent event = new DocumentDeletingEvent(PAGE);

        this.listener.onEvent(event, this.document, null);

        assertFalse(event.isCanceled());
        verify(this.writeGuard, never()).checkDeletion(any());
    }

    @Test
    void aSaveTheGuardRefusesIsCancelledWithItsReason()
    {
        when(this.writeGuard.check(this.document)).thenReturn("This page is read-only.");
        DocumentUpdatingEvent event = new DocumentUpdatingEvent(PAGE);

        this.listener.onEvent(event, this.document, null);

        assertTrue(event.isCanceled());
        assertEquals("This page is read-only.", event.getReason());
        verify(this.callContext).recordSaveRefusal("This page is read-only.");
        verify(this.authors, never()).setOriginalMetadataAuthor(any());
    }

    @Test
    void aDeletionTheGuardRefusesIsCancelledWithItsReason()
    {
        when(this.writeGuard.checkDeletion(this.document)).thenReturn("This page cannot be deleted.");
        DocumentDeletingEvent event = new DocumentDeletingEvent(PAGE);

        this.listener.onEvent(event, this.document, null);

        assertTrue(event.isCanceled());
        assertEquals("This page cannot be deleted.", event.getReason());
        verify(this.callContext).recordSaveRefusal("This page cannot be deleted.");
        verify(this.writeGuard, never()).check(any());
    }

    @Test
    void aDeletionTheGuardAllowsIsLeftAlone()
    {
        DocumentDeletingEvent event = new DocumentDeletingEvent(PAGE);

        this.listener.onEvent(event, this.document, null);

        assertFalse(event.isCanceled());
        verify(this.writeGuard).checkDeletion(this.document);
        verify(this.document, never()).setComment(any());
    }

    @Test
    void aDeletionThatCannotBeCheckedIsRefused()
    {
        when(this.writeGuard.checkDeletion(this.document)).thenThrow(new IllegalStateException("broken"));
        DocumentDeletingEvent event = new DocumentDeletingEvent(PAGE);

        this.listener.onEvent(event, this.document, null);

        assertTrue(event.isCanceled());
        assertEquals("The change could not be checked, so it was refused.", event.getReason());
        assertEquals(NOT_CHECKED_LOG, this.logCapture.getMessage(0));
    }

    @Test
    void aSaveThatCannotBeCheckedIsRefused()
    {
        when(this.writeGuard.check(this.document)).thenThrow(new IllegalStateException("No analyzer"));
        DocumentUpdatingEvent event = new DocumentUpdatingEvent(PAGE);

        this.listener.onEvent(event, this.document, null);

        assertTrue(event.isCanceled());
        assertEquals("The change could not be checked, so it was refused.", event.getReason());
        verify(this.callContext).recordSaveRefusal("The change could not be checked, so it was refused.");
        assertEquals(NOT_CHECKED_LOG, this.logCapture.getMessage(0));
        verify(this.authors, never()).setOriginalMetadataAuthor(any());
    }

    @Test
    void aSaveIsRefusedWhenTheDelegationStateCannotBeRead()
    {
        when(this.context.getPrincipal()).thenThrow(new IllegalStateException("No execution context"));
        DocumentUpdatingEvent event = new DocumentUpdatingEvent(PAGE);

        this.listener.onEvent(event, this.document, null);

        assertTrue(event.isCanceled());
        assertEquals(NOT_CHECKED_LOG, this.logCapture.getMessage(0));
    }

    @Test
    void thePrincipalBecomesTheOriginalAuthorAndTheCommentIsMarked()
    {
        when(this.document.getComment()).thenReturn("Fix typo");
        DocumentCreatingEvent event = new DocumentCreatingEvent(PAGE);

        this.listener.onEvent(event, this.document, null);

        assertFalse(event.isCanceled());
        verify(this.authors).setOriginalMetadataAuthor(this.aliceUser);
        verify(this.document).setComment("[AI] Fix typo");
    }

    @Test
    void aMarkedCommentIsKept()
    {
        when(this.document.getComment()).thenReturn("[AI] Fix typo");

        this.listener.onEvent(new DocumentUpdatingEvent(PAGE), this.document, null);

        verify(this.document, never()).setComment(any());
    }

    @Test
    void aBlankCommentBecomesTheMarker()
    {
        when(this.document.getComment()).thenReturn(" ");

        this.listener.onEvent(new DocumentUpdatingEvent(PAGE), this.document, null);

        verify(this.document).setComment("[AI]");
    }

    @Test
    void addedCommentsGetThePrincipalAsAuthorAndChangedOnesKeepTheirAuthorWhateverTheClientGave()
    {
        BaseObject unchanged = comment(0, "XWiki.Bob", "Earlier comment");
        // The client edited the text and gave another author.
        BaseObject changed = comment(1, "XWiki.Carol", "Edited comment");
        BaseObject added = comment(2, "XWiki.Carol", "New comment");
        List<BaseObject> comments = new ArrayList<>();
        comments.add(unchanged);
        comments.add(null);
        comments.add(changed);
        comments.add(added);
        when(this.document.getXObjects(any(EntityReference.class))).thenReturn(comments);
        when(this.original.getXObject(any(EntityReference.class), eq(0))).thenReturn(unchanged.clone());
        when(this.original.getXObject(any(EntityReference.class), eq(1)))
            .thenReturn(comment(1, "XWiki.Bob", "Original comment"));

        this.listener.onEvent(new DocumentUpdatingEvent(PAGE), this.document, null);

        assertEquals("XWiki.Bob", unchanged.getStringValue(AUTHOR));
        assertEquals("XWiki.Bob", changed.getStringValue(AUTHOR));
        assertEquals("XWiki.Alice", added.getStringValue(AUTHOR));
    }

    @Test
    void onBehalfOfTheGuestOnlyTheCommentIsMarked()
    {
        when(this.context.getPrincipal()).thenReturn(Optional.of(DelegationPrincipal.guest()));
        when(this.document.getComment()).thenReturn("");

        this.listener.onEvent(new DocumentUpdatingEvent(PAGE), this.document, null);

        verify(this.document).setComment("[AI]");
        verify(this.authors, never()).setOriginalMetadataAuthor(any());
    }
}
