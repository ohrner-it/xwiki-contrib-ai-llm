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
package org.xwiki.contrib.llm.internal.mcp;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xwiki.bridge.DocumentAccessBridge;
import org.xwiki.contrib.llm.Collection;
import org.xwiki.contrib.llm.CollectionManager;
import org.xwiki.contrib.llm.IndexException;
import org.xwiki.contrib.llm.mcp.MCPDelegation;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link MCPDelegatedCollections}.
 *
 * @version $Id$
 */
@ComponentTest
class MCPDelegatedCollectionsTest
{
    private static final DocumentReference ALICE = new DocumentReference("xwiki", "XWiki", "Alice");

    private static final DocumentReference AGENT = new DocumentReference("xwiki", "XWiki", "MCPAgent");

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.WARN);

    @InjectMockComponents
    private MCPDelegatedCollections delegatedCollections;

    @MockComponent
    private MCPDelegation delegation;

    @MockComponent
    private CollectionManager collectionManager;

    @MockComponent
    private DocumentAccessBridge documentAccessBridge;

    private Collection pages;

    private Collection uploads;

    private Collection teamPages;

    private Collection collection(String id, String storeHint)
    {
        Collection collection = mock(Collection.class);
        when(collection.getDocumentStoreHint()).thenReturn(storeHint);
        try {
            when(this.collectionManager.getCollection(id)).thenReturn(collection);
        } catch (IndexException e) {
            throw new IllegalStateException(e);
        }
        return collection;
    }

    @BeforeEach
    void setUp()
    {
        this.pages = collection("pages", "xwiki");
        this.uploads = collection("uploads", "internal");
        this.teamPages = collection("teamPages", "xwiki");
        when(this.delegation.isDelegatedRequest()).thenReturn(true);
        when(this.delegation.getPrincipalUser()).thenReturn(Optional.of(ALICE));
        when(this.documentAccessBridge.getCurrentUserReference()).thenReturn(AGENT);
        when(this.collectionManager.hasAccess(this.pages, ALICE)).thenReturn(true);
        when(this.collectionManager.hasAccess(this.uploads, ALICE)).thenReturn(true);
    }

    @Test
    void theListIsLeftAsItIsOutsideADelegatedRequest()
    {
        when(this.delegation.isDelegatedRequest()).thenReturn(false);
        List<String> ids = List.of("pages", "uploads", "teamPages");

        assertSame(ids, this.delegatedCollections.filter(ids));
    }

    @Test
    void aDelegatedRequestReachesTheProtectedCollectionsThePrincipalMayQuery()
    {
        assertEquals(List.of("pages"), this.delegatedCollections.filter(List.of("teamPages", "pages", "uploads")));
    }

    @Test
    void anUnprotectedCollectionNeedsTheAIUserInItsQueryGroups()
    {
        when(this.collectionManager.isQueryGroupMember(this.uploads, AGENT)).thenReturn(true);

        assertEquals(List.of("pages", "uploads"), this.delegatedCollections.filter(List.of("pages", "uploads")));
    }

    @Test
    void theGuestPrincipalIsCheckedAsGuest()
    {
        when(this.delegation.getPrincipalUser()).thenReturn(Optional.empty());
        when(this.collectionManager.hasAccess(this.teamPages, null)).thenReturn(true);

        assertEquals(List.of("teamPages"), this.delegatedCollections.filter(List.of("pages", "teamPages")));
    }

    @Test
    void aCollectionThatCannotBeCheckedOrDoesNotExistIsExcluded() throws Exception
    {
        when(this.collectionManager.getCollection("broken")).thenThrow(new IndexException("No access to the store"));

        assertEquals(List.of("pages"), this.delegatedCollections.filter(List.of("broken", "missing", "pages")));
        assertEquals("Failed to check access to collection [broken] for a delegated request, excluding it: "
            + "[IndexException: No access to the store]", this.logCapture.getMessage(0));
    }
}
