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
package org.xwiki.contrib.llm.internal.rest;

import java.util.List;
import java.util.Map;

import javax.inject.Named;
import javax.inject.Provider;
import javax.ws.rs.core.Response;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.Mock;
import org.xwiki.component.manager.ComponentManager;
import org.xwiki.contrib.llm.CollectionManager;
import org.xwiki.contrib.llm.HybridSearchParameters;
import org.xwiki.contrib.llm.HybridSearchTrace;
import org.xwiki.contrib.llm.IndexException;
import org.xwiki.contrib.llm.internal.RAGChatRequestFilter;
import org.xwiki.contrib.llm.internal.RAGChatRequestFilterBuilder;
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.contrib.llm.rest.RAGTrace;
import org.xwiki.contrib.llm.rest.RAGTraceRequest;
import org.xwiki.localization.ContextualLocalizationManager;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.DocumentReferenceResolver;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.security.SecurityConfiguration;
import org.xwiki.security.authorization.ContextualAuthorizationManager;
import org.xwiki.security.authorization.Right;
import org.xwiki.test.LogLevel;
import org.xwiki.test.annotation.BeforeComponent;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.XWiki;
import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.doc.XWikiDocument;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link DefaultRAGTraceResource}.
 *
 * @version $Id$
 */
@ComponentTest
class DefaultRAGTraceResourceTest
{
    private static final String WIKI = "subwiki";

    private static final String MAIN_WIKI = "xwiki";

    private static final String MODEL = "AI.Models.Assistant";

    private static final DocumentReference MODEL_REFERENCE =
        new DocumentReference(WIKI, List.of("AI", "Models"), "Assistant");

    private static final String COLLECTION = "handbook";

    private static final DocumentReference COLLECTION_REFERENCE =
        new DocumentReference(WIKI, List.of("AI", "Collections", COLLECTION), "WebHome");

    private static final String QUESTION = "How do I install zsh?";

    private static final List<ChatMessage> MESSAGES = List.of(new ChatMessage("user", QUESTION));

    private static final HybridSearchParameters FILTER_PARAMETERS = new HybridSearchParameters(2, 4, null, 0.3, false);

    /**
     * The parameters the filter searches with: its limits always count pages.
     */
    private static final HybridSearchParameters SEARCHED = new HybridSearchParameters(2, 4, null, 0.3, true);

    private static final String REASON = "reason";

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.WARN);

    @InjectMockComponents
    private DefaultRAGTraceResource resource;

    @MockComponent
    @Named("rag")
    private RAGChatRequestFilterBuilder filterBuilder;

    @MockComponent
    private CollectionManager collectionManager;

    @MockComponent
    private ContextualAuthorizationManager authorization;

    @MockComponent
    private DocumentReferenceResolver<String> documentReferenceResolver;

    @MockComponent
    private ContextualLocalizationManager localization;

    @MockComponent
    private Provider<XWikiContext> contextProvider;

    @MockComponent
    private SecurityConfiguration securityConfiguration;

    @Mock
    private XWiki xwiki;

    @Mock
    private XWikiDocument modelDocument;

    private final XWikiContext context = new XWikiContext();

    @BeforeComponent
    void beforeComponent()
    {
        // The resource reads the context when it is initialized.
        this.context.setWikiId(MAIN_WIKI);
        when(this.contextProvider.get()).thenReturn(this.context);
    }

    @BeforeEach
    void setUp() throws Exception
    {
        this.context.setWiki(this.xwiki);
        when(this.documentReferenceResolver.resolve(MODEL, new WikiReference(WIKI))).thenReturn(MODEL_REFERENCE);
        when(this.authorization.hasAccess(Right.EDIT, MODEL_REFERENCE)).thenReturn(true);
        when(this.xwiki.getDocument(MODEL_REFERENCE, this.context)).thenReturn(this.modelDocument);
        when(this.collectionManager.getDocumentReference(COLLECTION)).thenReturn(COLLECTION_REFERENCE);
        when(this.xwiki.exists(COLLECTION_REFERENCE, this.context)).thenReturn(true);
        when(this.authorization.hasAccess(Right.EDIT, COLLECTION_REFERENCE)).thenReturn(true);
        when(this.securityConfiguration.getQueryItemsLimit()).thenReturn(100);
        when(this.localization.getTranslationPlain(anyString(), any(Object[].class)))
            .then(invocation -> invocation.getArgument(0));

        ComponentManager componentManager = mock();
        when(componentManager.getInstance(CollectionManager.class)).thenReturn(this.collectionManager);
        when(componentManager.getInstance(XWikiContext.TYPE_PROVIDER)).thenReturn(this.contextProvider);
        RAGChatRequestFilter filter = new RAGChatRequestFilter(List.of(COLLECTION), FILTER_PARAMETERS, null, null,
            null, new WikiReference(WIKI), componentManager);
        when(this.filterBuilder.buildFilter(this.modelDocument)).thenReturn(filter);
        when(this.collectionManager.traceHybridSearch(any(), any(), any())).then(invocation -> new HybridSearchTrace(
            invocation.getArgument(0), invocation.getArgument(2), List.of(COLLECTION), List.of(), null, null,
            List.of(), List.of()));
    }

    private Response trace(Integer limitSemantic, Integer limitKeyword, Double minSemanticScore) throws Exception
    {
        return this.resource.trace(WIKI,
            new RAGTraceRequest(MODEL, MESSAGES, limitSemantic, limitKeyword, minSemanticScore, null));
    }

    private Response traceWithMaximumLength(Integer maxSearchResultsLength) throws Exception
    {
        return this.resource.trace(WIKI,
            new RAGTraceRequest(MODEL, MESSAGES, null, null, null, maxSearchResultsLength));
    }

    private static Object reason(Response response)
    {
        return ((Map<?, ?>) response.getEntity()).get(REASON);
    }

    @Test
    void traceUsesTheParametersOfTheFilter() throws Exception
    {
        HybridSearchTrace search =
            new HybridSearchTrace(QUESTION, SEARCHED, List.of(COLLECTION), List.of(), null, null, List.of(), List.of());
        when(this.collectionManager.traceHybridSearch(QUESTION, List.of(COLLECTION), SEARCHED)).thenReturn(search);

        Response response = trace(null, null, null);

        assertEquals(200, response.getStatus());
        assertEquals(search, ((RAGTrace) response.getEntity()).search());
        assertEquals(MAIN_WIKI, this.context.getWikiId());
    }

    @Test
    void traceReplacesTheGivenParameters() throws Exception
    {
        trace(5, 0, 0.6);

        // Like the chat, the trace searches with limits that count pages.
        verify(this.collectionManager).traceHybridSearch(QUESTION, List.of(COLLECTION),
            new HybridSearchParameters(5, 0, null, 0.6, true));
    }

    @Test
    void traceReplacesTheMaximumLengthOfTheSearchResults() throws Exception
    {
        assertEquals(50, ((RAGTrace) traceWithMaximumLength(50).getEntity()).searchResults().maxLength());
        // 0 is no maximum, as for the filter.
        assertNull(((RAGTrace) traceWithMaximumLength(0).getEntity()).searchResults().maxLength());
        assertNull(((RAGTrace) traceWithMaximumLength(null).getEntity()).searchResults().maxLength());
    }

    @Test
    void negativeMaximumLengthIsInvalid() throws Exception
    {
        Response response = traceWithMaximumLength(-1);

        assertEquals(400, response.getStatus());
        assertEquals("INVALID_MAX_LENGTH", reason(response));
    }

    @Test
    void traceWithoutModelIsInvalid() throws Exception
    {
        Response response = this.resource.trace(WIKI, new RAGTraceRequest(" ", MESSAGES, null, null, null, null));

        assertEquals(400, response.getStatus());
        assertEquals("INVALID_REQUEST", reason(response));
        assertEquals("llm.rag.trace.error.INVALID_REQUEST", ((Map<?, ?>) response.getEntity()).get("message"));
    }

    @Test
    void traceWithoutMessagesIsInvalid() throws Exception
    {
        Response response = this.resource.trace(WIKI, new RAGTraceRequest(MODEL, null, null, null, null, null));

        assertEquals(400, response.getStatus());
        assertEquals("INVALID_REQUEST", reason(response));
    }

    @Test
    void traceRequiresEditRightOnTheModel() throws Exception
    {
        when(this.authorization.hasAccess(Right.EDIT, MODEL_REFERENCE)).thenReturn(false);

        Response response = trace(null, null, null);

        assertEquals(403, response.getStatus());
        assertEquals("FORBIDDEN_MODEL", reason(response));
        verifyNoInteractions(this.filterBuilder);
    }

    @Test
    void traceRequiresAnActiveRAGFilter() throws Exception
    {
        when(this.filterBuilder.buildFilter(this.modelDocument)).thenReturn(null);

        Response response = trace(null, null, null);

        assertEquals(404, response.getStatus());
        assertEquals("NO_FILTER", reason(response));
    }

    @Test
    void traceRequiresEditRightOnTheCollections() throws Exception
    {
        when(this.authorization.hasAccess(Right.EDIT, COLLECTION_REFERENCE)).thenReturn(false);

        Response response = trace(null, null, null);

        assertEquals(403, response.getStatus());
        assertEquals("FORBIDDEN_COLLECTION", reason(response));
        verify(this.localization).getTranslationPlain("llm.rag.trace.error.FORBIDDEN_COLLECTION", COLLECTION);
    }

    @Test
    void traceSearchesACollectionThatDoesNotExist() throws Exception
    {
        when(this.xwiki.exists(COLLECTION_REFERENCE, this.context)).thenReturn(false);
        when(this.authorization.hasAccess(Right.EDIT, COLLECTION_REFERENCE)).thenReturn(false);

        assertEquals(200, trace(null, null, null).getStatus());
    }

    @Test
    void traceRefusesALimitAboveTheConfiguredOne() throws Exception
    {
        Response response = trace(101, null, null);

        assertEquals(400, response.getStatus());
        assertEquals("LIMIT_TOO_HIGH", reason(response));
        verify(this.localization).getTranslationPlain("llm.rag.trace.error.LIMIT_TOO_HIGH", "100");
    }

    @Test
    void traceRefusesAnInvalidMinimumScore() throws Exception
    {
        Response response = trace(null, null, 1.5);

        assertEquals(400, response.getStatus());
        assertEquals("INVALID_MIN_SCORE", reason(response));
    }

    @Test
    void traceReportsAFailedSearch() throws Exception
    {
        when(this.collectionManager.traceHybridSearch(any(), any(), any()))
            .thenThrow(new IndexException("Search failed", new IllegalStateException("Solr is down")));

        Response response = trace(null, null, null);

        assertEquals(500, response.getStatus());
        assertEquals("SEARCH_FAILED", reason(response));
        verify(this.localization).getTranslationPlain("llm.rag.trace.error.SEARCH_FAILED",
            "IllegalStateException: Solr is down");
        assertEquals("Failed to trace the RAG filter of the model [subwiki:AI.Models.Assistant]",
            this.logCapture.getMessage(0));
    }
}
