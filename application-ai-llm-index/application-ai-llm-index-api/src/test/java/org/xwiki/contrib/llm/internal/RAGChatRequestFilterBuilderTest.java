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
package org.xwiki.contrib.llm.internal;

import java.util.List;
import java.util.Optional;

import javax.inject.Named;
import javax.inject.Provider;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.xwiki.component.manager.ComponentManager;
import org.xwiki.contrib.llm.ChatModel;
import org.xwiki.contrib.llm.ChatModelManager;
import org.xwiki.contrib.llm.ChatRequestFilter;
import org.xwiki.contrib.llm.CollectionManager;
import org.xwiki.contrib.llm.GPTAPIException;
import org.xwiki.contrib.llm.HybridSearchParameters;
import org.xwiki.contrib.llm.QuestionsSearchTrace;
import org.xwiki.contrib.llm.SearchQuestion;
import org.xwiki.contrib.llm.openai.ChatCompletionRequest;
import org.xwiki.contrib.llm.openai.ChatCompletionResult;
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.contrib.llm.rest.RAGTrace.Rewriting;
import org.xwiki.contrib.llm.rest.RAGTrace.Rewriting.Failure;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.user.CurrentUserReference;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit test for {@link RAGChatRequestFilterBuilder}.
 *
 * @version $Id$
 */
@ComponentTest
class RAGChatRequestFilterBuilderTest
{
    private static final String QUESTION = "How do I install zsh?";

    /**
     * The question as XWiki sent it to the model, with the documents found for it.
     */
    private static final String SENT_QUESTION = "<documents>\nInstall it with apt.\n</documents>\n\n" + QUESTION;

    private static final String MODEL = "AI.Models.Assistant";

    private static final List<String> COLLECTIONS = List.of("handbook");

    private static final String MIN_SEMANTIC_SCORE = "minSemanticScore";

    private static final DocumentReference FILTER_PAGE = new DocumentReference("xwiki", "AI", "Filter");

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.ERROR);

    @InjectMockComponents(role = RAGChatRequestFilterBuilder.class)
    private RAGChatRequestFilterBuilder builder;

    @MockComponent
    @Named("context")
    private Provider<ComponentManager> componentManagerProvider;

    @MockComponent
    private Provider<ChatModelManager> chatModelManagerProvider;

    @Mock
    private ChatModelManager chatModelManager;

    @Mock
    private ChatModel chatModel;

    @Mock
    private ComponentManager componentManager;

    @Mock
    private CollectionManager collectionManager;

    @Mock
    private Provider<XWikiContext> contextProvider;

    @Mock
    private XWikiContext context;

    @Mock
    private BaseObject object;

    @BeforeEach
    void setUp() throws Exception
    {
        when(this.componentManagerProvider.get()).thenReturn(this.componentManager);
        when(this.componentManager.getInstance(CollectionManager.class)).thenReturn(this.collectionManager);
        when(this.componentManager.getInstance(XWikiContext.TYPE_PROVIDER)).thenReturn(this.contextProvider);
        when(this.contextProvider.get()).thenReturn(this.context);
        when(this.context.getWikiId()).thenReturn("xwiki");

        doReturnCollections();
        when(this.object.getIntValue("maxResults")).thenReturn(3);
        when(this.object.getIntValue("maxKeywordResults")).thenReturn(7);
        when(this.object.getDocumentReference()).thenReturn(FILTER_PAGE);
        when(this.collectionManager.searchQuestions(any(), any(), any()))
            .thenReturn(new QuestionsSearchTrace(List.of(), List.of(), List.of()));
        when(this.chatModelManagerProvider.get()).thenReturn(this.chatModelManager);
    }

    private XWikiDocument modelPage()
    {
        XWikiDocument document = mock();
        when(document.getDocumentReference()).thenReturn(FILTER_PAGE);
        when(document.getXObject(this.builder.getClassReference())).thenReturn(this.object);
        return document;
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private void doReturnCollections()
    {
        when(this.object.getListValue("collections")).thenReturn((List) COLLECTIONS);
    }

    private void processQuestion(ChatRequestFilter filter) throws Exception
    {
        ChatRequestFilter next = mock();
        when(next.process(any())).thenReturn(new ChatCompletionResult(null, null, 0, null, List.of(), null));
        filter.setNext(next);
        filter.process(ChatCompletionRequest.builder().messages(List.of(new ChatMessage("user", QUESTION))).build());
    }

    @Test
    void filterSearchesWithTheConfiguredMinimumSemanticScore() throws Exception
    {
        when(this.object.getDoubleValue(MIN_SEMANTIC_SCORE)).thenReturn(0.5);

        List<ChatRequestFilter> filters = this.builder.build(this.object);

        assertEquals(1, filters.size());
        processQuestion(filters.get(0));
        verify(this.collectionManager).searchQuestions(List.of(SearchQuestion.of(QUESTION)), COLLECTIONS,
            new HybridSearchParameters(3, 7, null, 0.5, true));
    }

    @Test
    void filterWithoutMinimumSemanticScoreSearchesWithoutMinimum() throws Exception
    {
        List<ChatRequestFilter> filters = this.builder.build(this.object);

        processQuestion(filters.get(0));
        verify(this.collectionManager).searchQuestions(List.of(SearchQuestion.of(QUESTION)), COLLECTIONS,
            new HybridSearchParameters(3, 7, null, 0, true));
    }

    @Test
    void invalidMinimumSemanticScoreBuildsNoFilter()
    {
        when(this.object.getDoubleValue(MIN_SEMANTIC_SCORE)).thenReturn(1.5);
        // BaseObjectReference cannot be created without the platform; the reference is only logged.
        when(this.object.getReference()).thenReturn(null);

        assertEquals(List.of(), this.builder.build(this.object));

        assertEquals(1, this.logCapture.size());
        assertEquals("Invalid configuration of the RAG chat request filter [null]: [The minimum semantic score must be"
            + " between 0 and 1, got [1.5]]", this.logCapture.getMessage(0));
    }

    @Test
    void filterWithOnePositiveLimitKeepsTheConfiguredLimits() throws Exception
    {
        when(this.object.getIntValue("maxResults")).thenReturn(5);
        when(this.object.getIntValue("maxKeywordResults")).thenReturn(-10);

        processQuestion(this.builder.build(this.object).get(0));

        verify(this.collectionManager).searchQuestions(List.of(SearchQuestion.of(QUESTION)), COLLECTIONS,
            new HybridSearchParameters(5, -10, null, 0, true));
    }

    @Test
    void filterWithoutPositiveLimitsSearchesWithTheDefaultLimitsAndTheConfiguredMinimum() throws Exception
    {
        when(this.object.getIntValue("maxResults")).thenReturn(0);
        when(this.object.getIntValue("maxKeywordResults")).thenReturn(-1);
        when(this.object.getDoubleValue(MIN_SEMANTIC_SCORE)).thenReturn(0.5);

        processQuestion(this.builder.build(this.object).get(0));

        verify(this.collectionManager).searchQuestions(List.of(SearchQuestion.of(QUESTION)), COLLECTIONS,
            new HybridSearchParameters(3, 7, null, 0.5, true));
    }

    @Test
    void buildFilterBuildsTheFilterOfTheModelPage()
    {
        XWikiDocument document = mock();
        when(document.getXObject(this.builder.getClassReference())).thenReturn(this.object);

        RAGChatRequestFilter filter = this.builder.buildFilter(document);

        assertEquals(COLLECTIONS, filter.getCollections());
        assertEquals(new HybridSearchParameters(3, 7, null, 0, true), filter.getSearchParameters());
    }

    @Test
    void buildFilterReadsTheMaximumLengthOfTheSearchResults()
    {
        XWikiDocument document = mock();
        when(document.getXObject(this.builder.getClassReference())).thenReturn(this.object);
        when(this.object.getIntValue("maxSearchResultsLength")).thenReturn(4000);

        assertEquals(4000, this.builder.buildFilter(document).getMaxSearchResultsLength());
    }

    @Test
    void emptyMaximumLengthOfTheSearchResultsIsNoMaximum()
    {
        XWikiDocument document = mock();
        when(document.getXObject(this.builder.getClassReference())).thenReturn(this.object);
        // The value of an empty number property.
        when(this.object.getIntValue("maxSearchResultsLength")).thenReturn(0);

        assertNull(this.builder.buildFilter(document).getMaxSearchResultsLength());
    }

    @Test
    void readsTheRewritingSetting()
    {
        when(this.object.getIntValue("rewriteQuestions")).thenReturn(1);

        assertTrue(((RAGChatRequestFilter) this.builder.build(this.object).get(0)).rewritesQuestions());
    }

    @Test
    void readsTheReasoningEffortOfTheRewriting() throws Exception
    {
        when(this.object.getIntValue("rewriteQuestions")).thenReturn(1);
        when(this.object.getStringValue("rewriteReasoningEffort")).thenReturn(" none ");
        RAGChatRequestFilter filter = (RAGChatRequestFilter) this.builder.build(this.object).get(0);
        ChatRequestFilter model = mock();
        filter.setNext(model);

        filter.trace(ChatCompletionRequest.builder().model(MODEL).messages(List.of(new ChatMessage("user", QUESTION)))
            .build());

        ArgumentCaptor<ChatCompletionRequest> rewritingRequest = ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(model).process(rewritingRequest.capture());
        assertEquals("none", rewritingRequest.getValue().reasoningEffort());
    }

    @Test
    void emptyReasoningEffortOfTheRewritingIsTheOneOfTheModel() throws Exception
    {
        when(this.object.getIntValue("rewriteQuestions")).thenReturn(1);
        when(this.object.getStringValue("rewriteReasoningEffort")).thenReturn("");
        RAGChatRequestFilter filter = (RAGChatRequestFilter) this.builder.build(this.object).get(0);
        ChatRequestFilter model = mock();
        filter.setNext(model);

        filter.trace(ChatCompletionRequest.builder().model(MODEL).messages(List.of(new ChatMessage("user", QUESTION)))
            .build());

        ArgumentCaptor<ChatCompletionRequest> rewritingRequest = ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(model).process(rewritingRequest.capture());
        assertNull(rewritingRequest.getValue().reasoningEffort());
        assertFalse(rewritingRequest.getValue().fixedReasoningEffort());
    }

    @Test
    void readsTheInstructionOfTheRewriting() throws Exception
    {
        when(this.object.getIntValue("rewriteQuestions")).thenReturn(1);
        when(this.object.getLargeStringValue("rewritingInstruction")).thenReturn("Write the search questions.");
        RAGChatRequestFilter filter = (RAGChatRequestFilter) this.builder.build(this.object).get(0);
        ChatRequestFilter model = mock();
        filter.setNext(model);

        filter.trace(ChatCompletionRequest.builder().model(MODEL).messages(List.of(new ChatMessage("user", QUESTION)))
            .build());

        ArgumentCaptor<ChatCompletionRequest> rewritingRequest = ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(model).process(rewritingRequest.capture());
        assertEquals(new ChatMessage("system", "Write the search questions."),
            rewritingRequest.getValue().messages().get(0));
    }

    @Test
    void rewritingIsOffWithoutTheSetting()
    {
        // The value of an unset boolean property.
        when(this.object.getIntValue("rewriteQuestions")).thenReturn(0);

        assertFalse(((RAGChatRequestFilter) this.builder.build(this.object).get(0)).rewritesQuestions());
    }

    @Test
    void filterKeepsTheSearchResultsWhenTheSettingIsOn() throws Exception
    {
        when(this.object.getIntValue("keepSearchResults")).thenReturn(1);

        assertEquals(SENT_QUESTION, traceEarlierQuestion());
    }

    @Test
    void searchResultsAreNotKeptWithoutTheSetting() throws Exception
    {
        // The value of an unset boolean property.
        when(this.object.getIntValue("keepSearchResults")).thenReturn(0);

        assertEquals(QUESTION, traceEarlierQuestion());
    }

    /**
     * @return the earlier question of a conversation as a trace of the filter built from the object sends it to the
     *     model: as XWiki sent it, with its documents, when the filter keeps the search results, otherwise as typed
     */
    private String traceEarlierQuestion() throws Exception
    {
        RAGChatRequestFilter filter = (RAGChatRequestFilter) this.builder.build(this.object).get(0);
        ChatMessage earlier = new ChatMessage("user", QUESTION);
        earlier.setSentUserMessage(SENT_QUESTION);
        List<ChatMessage> messages =
            List.of(earlier, new ChatMessage("assistant", "Use apt."), new ChatMessage("user", "And on a Mac?"));

        // The first message is the system message of the filter.
        return filter.trace(ChatCompletionRequest.builder().model(MODEL).messages(messages).build()).messages().get(1)
            .getContent();
    }

    @Test
    void modelFilterIsTheFilterOfTheRunningModel() throws Exception
    {
        RAGChatRequestFilter running = (RAGChatRequestFilter) this.builder.build(this.object).get(0);
        when(this.chatModelManager.getModel(MODEL, CurrentUserReference.INSTANCE, "xwiki")).thenReturn(this.chatModel);
        when(this.chatModel.getFilter(RAGChatRequestFilter.class)).thenReturn(Optional.of(running));

        assertSame(running, this.builder.getModelFilter(MODEL, modelPage()));
    }

    @Test
    void runningModelWithoutRAGFilterHasNoModelFilter() throws Exception
    {
        when(this.chatModelManager.getModel(MODEL, CurrentUserReference.INSTANCE, "xwiki")).thenReturn(this.chatModel);
        when(this.chatModel.getFilter(RAGChatRequestFilter.class)).thenReturn(Optional.empty());

        assertNull(this.builder.getModelFilter(MODEL, modelPage()));
    }

    @Test
    void withoutRunningModelTheModelFilterIsTheFilterOfThePageWhichCannotRewrite() throws Exception
    {
        when(this.chatModelManager.getModel(MODEL, CurrentUserReference.INSTANCE, "xwiki"))
            .thenThrow(new GPTAPIException("No access to the model."));
        when(this.object.getIntValue("rewriteQuestions")).thenReturn(1);

        RAGChatRequestFilter filter = this.builder.getModelFilter(MODEL, modelPage());

        Rewriting rewriting = filter.trace(ChatCompletionRequest.builder().model(MODEL)
            .messages(List.of(new ChatMessage("user", QUESTION))).build()).rewriting();
        assertEquals(Failure.MODEL_UNAVAILABLE, rewriting.failure());
        assertEquals("No access to the model.", rewriting.failureDetail());
    }

    @Test
    void buildFilterWithoutFilterObjectBuildsNoFilter()
    {
        assertNull(this.builder.buildFilter(mock()));
    }
}
