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

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.inject.Named;
import javax.inject.Provider;
import javax.ws.rs.core.Response;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.Mock;
import org.apache.commons.lang3.function.FailableConsumer;
import org.xwiki.component.manager.ComponentManager;
import org.xwiki.contrib.llm.ChatRequestFilter;
import org.xwiki.contrib.llm.CollectionManager;
import org.xwiki.contrib.llm.HybridSearchParameters;
import org.xwiki.contrib.llm.IndexException;
import org.xwiki.contrib.llm.QuestionsSearchTrace;
import org.xwiki.contrib.llm.SearchQuestion;
import org.xwiki.contrib.llm.internal.QuestionRewriting;
import org.xwiki.contrib.llm.internal.RAGChatRequestFilter;
import org.xwiki.contrib.llm.internal.RAGChatRequestFilterBuilder;
import org.xwiki.contrib.llm.openai.ChatCompletionChoice;
import org.xwiki.contrib.llm.openai.ChatCompletionChunk;
import org.xwiki.contrib.llm.openai.ChatCompletionRequest;
import org.xwiki.contrib.llm.openai.ChatCompletionResult;
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.contrib.llm.rest.RAGTrace;
import org.xwiki.contrib.llm.rest.RAGTrace.Rewriting.Failure;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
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

    private static final String NO_ACCESS =
        "User [XWiki.Alice] does not have access to chat model [AI.Models.Assistant].";

    private static final List<SearchQuestion> LAST_MESSAGE = List.of(SearchQuestion.of(QUESTION));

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

    private ComponentManager filterComponentManager;

    /**
     * Stands in for the model after the RAG filter of a running model: answers the rewriting with one question.
     */
    private static final class Model implements ChatRequestFilter
    {
        private final List<ChatCompletionRequest> requests = new ArrayList<>();

        @Override
        public void setNext(ChatRequestFilter next)
        {
            // The last one.
        }

        @Override
        public void processStreaming(ChatCompletionRequest request,
            FailableConsumer<ChatCompletionChunk, IOException> consumer)
        {
            this.requests.add(request);
        }

        @Override
        public ChatCompletionResult process(ChatCompletionRequest request)
        {
            this.requests.add(request);
            return new ChatCompletionResult(null, null, 0, null, List.of(new ChatCompletionChoice(0,
                new ChatMessage("assistant", "{\"search\":true,\"questions\":[{\"question\":\"Installing zsh\"}]}"), "stop")), null);
        }
    }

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

        this.filterComponentManager = mock();
        when(this.filterComponentManager.getInstance(CollectionManager.class)).thenReturn(this.collectionManager);
        when(this.filterComponentManager.getInstance(XWikiContext.TYPE_PROVIDER)).thenReturn(this.contextProvider);
        // Unless a test says otherwise, the model is not running, or not usable by the current user: the filter is
        // the one of the page.
        RAGChatRequestFilter pageFilter = createFilter(false).withUnavailableModel(NO_ACCESS);
        when(this.filterBuilder.getModelFilter(MODEL, this.modelDocument)).thenReturn(pageFilter);
        when(this.collectionManager.searchQuestions(any(), any(), any()))
            .thenReturn(new QuestionsSearchTrace(List.of(), List.of(), List.of()));
    }

    private RAGChatRequestFilter createFilter(boolean rewriteQuestions) throws Exception
    {
        return createFilter(new QuestionRewriting(rewriteQuestions, null, null));
    }

    private RAGChatRequestFilter createFilter(QuestionRewriting rewriting) throws Exception
    {
        return new RAGChatRequestFilter(List.of(COLLECTION), FILTER_PARAMETERS, null, null, null, rewriting, false,
            new WikiReference(WIKI), this.filterComponentManager);
    }

    /**
     * Lets the model run with the given RAG filter, connected to a model that rewrites questions.
     */
    private Model runModel(RAGChatRequestFilter filter) throws Exception
    {
        Model model = new Model();
        filter.setNext(model);
        doReturn(filter).when(this.filterBuilder).getModelFilter(MODEL, this.modelDocument);
        return model;
    }

    private RAGTrace traceRewriting(Boolean rewriteQuestions) throws Exception
    {
        return traceRewriting(rewriteQuestions, null);
    }

    private RAGTrace traceRewriting(Boolean rewriteQuestions, String rewritingInstruction) throws Exception
    {
        Response response = this.resource.trace(WIKI,
            new RAGTraceRequest(MODEL, MESSAGES, null, null, null, null, rewriteQuestions, rewritingInstruction));
        assertEquals(200, response.getStatus());
        return (RAGTrace) response.getEntity();
    }

    private Response trace(Integer limitSemantic, Integer limitKeyword, Double minSemanticScore) throws Exception
    {
        return this.resource.trace(WIKI,
            new RAGTraceRequest(MODEL, MESSAGES, limitSemantic, limitKeyword, minSemanticScore, null, null, null));
    }

    private Response traceWithMaximumLength(Integer maxSearchResultsLength) throws Exception
    {
        return this.resource.trace(WIKI,
            new RAGTraceRequest(MODEL, MESSAGES, null, null, null, maxSearchResultsLength, null, null));
    }

    private static Object reason(Response response)
    {
        return ((Map<?, ?>) response.getEntity()).get(REASON);
    }

    @Test
    void traceUsesTheParametersOfTheFilter() throws Exception
    {
        QuestionsSearchTrace search = new QuestionsSearchTrace(List.of(), List.of(), List.of());
        when(this.collectionManager.searchQuestions(LAST_MESSAGE, List.of(COLLECTION), SEARCHED)).thenReturn(search);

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
        verify(this.collectionManager).searchQuestions(LAST_MESSAGE, List.of(COLLECTION),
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
        Response response =
            this.resource.trace(WIKI, new RAGTraceRequest(" ", MESSAGES, null, null, null, null, null, null));

        assertEquals(400, response.getStatus());
        assertEquals("INVALID_REQUEST", reason(response));
        assertEquals("llm.rag.trace.error.INVALID_REQUEST", ((Map<?, ?>) response.getEntity()).get("message"));
    }

    @Test
    void traceWithoutMessagesIsInvalid() throws Exception
    {
        Response response =
            this.resource.trace(WIKI, new RAGTraceRequest(MODEL, null, null, null, null, null, null, null));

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
        when(this.filterBuilder.getModelFilter(MODEL, this.modelDocument)).thenReturn(null);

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
        when(this.collectionManager.searchQuestions(any(), any(), any()))
            .thenThrow(new IndexException("Search failed", new IllegalStateException("Solr is down")));

        Response response = trace(null, null, null);

        assertEquals(500, response.getStatus());
        assertEquals("SEARCH_FAILED", reason(response));
        verify(this.localization).getTranslationPlain("llm.rag.trace.error.SEARCH_FAILED",
            "IllegalStateException: Solr is down");
        assertEquals("Failed to trace the RAG filter of the model [subwiki:AI.Models.Assistant]",
            this.logCapture.getMessage(0));
    }

    @Test
    void traceUsesTheFilterOfTheRunningModelWhichCallsTheModelForTheRewritingOnly() throws Exception
    {
        Model model = runModel(createFilter(true));

        RAGTrace trace = traceRewriting(null);

        assertEquals(List.of(SearchQuestion.of("Installing zsh")), trace.rewriting().questions());
        assertEquals(1, model.requests.size());
        verify(this.collectionManager).searchQuestions(List.of(SearchQuestion.of("Installing zsh")),
            List.of(COLLECTION), SEARCHED);
    }

    @Test
    void requestSwitchesTheRewritingOnAndOff() throws Exception
    {
        RAGChatRequestFilter off = createFilter(false);
        runModel(off);
        assertNotNull(traceRewriting(true).rewriting());

        RAGChatRequestFilter on = createFilter(true);
        runModel(on);
        assertNull(traceRewriting(false).rewriting());
    }

    @Test
    void requestReplacesTheRewritingInstruction() throws Exception
    {
        Model model = runModel(createFilter(new QuestionRewriting(true, null, "Saved instruction.")));

        traceRewriting(null, "Tried instruction.");
        traceRewriting(null, "");
        traceRewriting(null, null);

        // An empty instruction is the default one; without one, the trace has the one of the filter.
        assertEquals(List.of("Tried instruction.", RAGChatRequestFilter.getDefaultRewritingInstruction(),
            "Saved instruction."),
            model.requests.stream().map(request -> request.messages().get(0).getContent()).toList());
    }

    @Test
    void withoutRunningModelTheTraceWorksWithRewritingOff() throws Exception
    {
        RAGTrace trace = traceRewriting(null);

        assertNull(trace.rewriting());
        verify(this.collectionManager).searchQuestions(LAST_MESSAGE, List.of(COLLECTION), SEARCHED);
    }

    @Test
    void withoutRunningModelRewritingFailsAndTheLastMessageIsSearched() throws Exception
    {
        RAGTrace trace = traceRewriting(true);

        assertEquals(Failure.MODEL_UNAVAILABLE, trace.rewriting().failure());
        assertEquals(NO_ACCESS, trace.rewriting().failureDetail());
        verify(this.collectionManager).searchQuestions(LAST_MESSAGE, List.of(COLLECTION), SEARCHED);
        // Logged as debug only, which the warnings captured here do not include.
    }
}
