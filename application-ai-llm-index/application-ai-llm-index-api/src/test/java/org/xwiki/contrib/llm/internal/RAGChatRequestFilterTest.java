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

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import javax.inject.Provider;

import org.apache.commons.lang3.function.FailableConsumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.xwiki.component.manager.ComponentManager;
import org.xwiki.contrib.llm.ChatRequestFilter;
import org.xwiki.contrib.llm.CollectionManager;
import org.xwiki.contrib.llm.HybridSearchParameters;
import org.xwiki.contrib.llm.IndexException;
import org.xwiki.contrib.llm.QuestionsSearchTrace;
import org.xwiki.contrib.llm.SearchQuestion;
import org.xwiki.contrib.llm.openai.ChatCompletionChoice;
import org.xwiki.contrib.llm.openai.ChatCompletionChunk;
import org.xwiki.contrib.llm.openai.ChatCompletionChunkChoice;
import org.xwiki.contrib.llm.openai.ChatCompletionRequest;
import org.xwiki.contrib.llm.openai.ChatCompletionResult;
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.contrib.llm.openai.Context.Continuation;
import org.xwiki.contrib.llm.openai.ResponseFormat;
import org.xwiki.contrib.llm.rest.RAGTrace;
import org.xwiki.contrib.llm.rest.RAGTrace.Page;
import org.xwiki.contrib.llm.rest.RAGTrace.Passage;
import org.xwiki.contrib.llm.rest.RAGTrace.Rewriting;
import org.xwiki.contrib.llm.rest.RAGTrace.Rewriting.Failure;
import org.xwiki.contrib.llm.rest.RAGTrace.SearchResults;
import org.xwiki.contrib.llm.rest.RAGTrace.Use;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;

import com.xpn.xwiki.XWikiContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit test for {@link RAGChatRequestFilter}.
 *
 * @version $Id$
 */
class RAGChatRequestFilterTest
{
    private static final String QUESTION = "How do I install zsh?";

    private static final List<String> COLLECTIONS = List.of("handbook");

    private static final String NO_SEARCH = "{\"search\":false,\"questions\":[]}";

    private static final String FILTER_WIKI = "filterwiki";

    private static final String USER = "user";

    private static final String SYSTEM = "system";

    private static final String ASSISTANT = "assistant";

    private static final String ANSWER = "Answer";

    private static final String NOTHING_FOUND = "<documents>\nNo similar content found.\n</documents>\n\n";

    private static final String DOCUMENT = """
        <documents>
        <document index="1">
        <source>https://wiki/page</source>
        <document_content>
        Install it with apt.
        </document_content>
        </document>
        </documents>

        """;

    private static final String MAC = "And on a Mac?";

    private static final String SOURCES = "Sources: https://wiki/page \n\n\n";

    /**
     * A chunk long enough to be recognized in the documents of an earlier message, and these documents.
     */
    private static final Context LONG_CHUNK = new Context("handbook", "doc", "en", "https://wiki/page",
        "Install it with apt, the package manager of Debian.", 0.02, null);

    private static final String LONG_DOCUMENT = """
        <documents>
        <document index="1">
        <source>https://wiki/page</source>
        <document_content>
        Install it with apt, the package manager of Debian.
        </document_content>
        </document>
        </documents>

        """;

    /**
     * What the model gets instead of the chunks of a page that the documents of an earlier message contain.
     */
    private static final Context NOTICE = new Context("handbook", "doc", "en", "https://wiki/page",
        "Passages of this page found for this question are already in the documents of an earlier message.", 0.02,
        null);

    private static final Context CHUNK =
        new Context("handbook", "doc", "en", "https://wiki/page", "Install it with apt.", 0.02, null);

    /**
     * The system message of the filter: its context prompt, with the reference to the documents in place of the
     * placeholder.
     */
    private static final ChatMessage INSTRUCTIONS =
        new ChatMessage(SYSTEM, "Answer with:\n" + RAGPromptMessages.REFERENCE);

    /**
     * The system message of a filter that keeps the search results in the conversation.
     */
    private static final ChatMessage KEPT_INSTRUCTIONS =
        new ChatMessage(SYSTEM, "Answer with:\n" + RAGPromptMessages.REFERENCE_KEPT);

    private static final HybridSearchParameters PARAMETERS = new HybridSearchParameters(2, 1, null, 0.3, false);

    /**
     * The parameters of the search of the filter: its limits always count pages.
     */
    private static final HybridSearchParameters SEARCHED = new HybridSearchParameters(2, 1, null, 0.3, true);

    private static final String SEARCH_FAILED =
        "There was an error during similarity search: IndexException: Solr is down";

    private static final String TWO_QUESTIONS = "{\"search\":true,\"questions\":[{\"question\":\"How to install zsh on Debian?\","
        + "\"terms\":[\"zsh\"],\"alternatives\":[]},{\"question\":\"How to install oh-my-zsh?\"}]}";

    private static final List<SearchQuestion> REWRITTEN = List.of(
        new SearchQuestion("How to install zsh on Debian?", List.of("zsh"), List.of()),
        SearchQuestion.of("How to install oh-my-zsh?"));

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.ERROR);

    private final CollectionManager collectionManager = mock();

    private final XWikiContext context = mock();

    private final ComponentManager componentManager = mock();

    private RAGChatRequestFilter filter;

    /**
     * Stands in for the filters and the model after the RAG filter: answers each rewriting request with the next of
     * the given rewriting answers, the last one again when there are no more, and every other request with
     * {@link #ANSWER}, and records the requests.
     */
    private static final class Model implements ChatRequestFilter
    {
        private final List<ChatCompletionRequest> requests = new ArrayList<>();

        private final List<Boolean> streamed = new ArrayList<>();

        private final List<String> rewritingAnswers;

        private int rewritings;

        Model(String... rewritingAnswers)
        {
            this.rewritingAnswers = List.of(rewritingAnswers);
        }

        @Override
        public void setNext(ChatRequestFilter next)
        {
            // The last one.
        }

        @Override
        public void processStreaming(ChatCompletionRequest request,
            FailableConsumer<ChatCompletionChunk, IOException> consumer) throws IOException
        {
            this.requests.add(request);
            this.streamed.add(true);
            consumer.accept(new ChatCompletionChunk("id", 0, "model",
                List.of(new ChatCompletionChunkChoice(0, new ChatMessage(ASSISTANT, ANSWER), "stop"))));
        }

        @Override
        public ChatCompletionResult process(ChatCompletionRequest request)
        {
            this.requests.add(request);
            this.streamed.add(false);
            String content = ANSWER;
            if (QuestionRewriter.RESPONSE_FORMAT.equals(request.responseFormat())) {
                content = this.rewritingAnswers.get(Math.min(this.rewritings++, this.rewritingAnswers.size() - 1));
            }
            return new ChatCompletionResult(null, null, 0, null,
                List.of(new ChatCompletionChoice(0, new ChatMessage(ASSISTANT, content), "stop")), null);
        }
    }

    @BeforeEach
    void setUp() throws Exception
    {
        Provider<XWikiContext> contextProvider = mock();
        when(this.componentManager.getInstance(CollectionManager.class)).thenReturn(this.collectionManager);
        when(this.componentManager.getInstance(XWikiContext.TYPE_PROVIDER)).thenReturn(contextProvider);
        when(contextProvider.get()).thenReturn(this.context);
        when(this.context.getWikiId()).thenReturn("currentwiki");
        this.filter = createFilter(false);
    }

    private RAGChatRequestFilter createFilter(boolean rewriteQuestions) throws Exception
    {
        return createFilter(rewriteQuestions, false);
    }

    private RAGChatRequestFilter createFilter(boolean rewriteQuestions, boolean keepSearchResults) throws Exception
    {
        return createFilter(new QuestionRewriting(rewriteQuestions, null, null), keepSearchResults);
    }

    private RAGChatRequestFilter createFilter(QuestionRewriting rewriting, boolean keepSearchResults)
        throws Exception
    {
        return new RAGChatRequestFilter(COLLECTIONS, PARAMETERS, "Answer with:\n{{search_results}}", null, null,
            rewriting, keepSearchResults, new WikiReference(FILTER_WIKI), this.componentManager);
    }

    private Model connect(RAGChatRequestFilter connected, String... rewritingAnswers)
    {
        Model model = new Model(rewritingAnswers);
        connected.setNext(model);
        return model;
    }

    private static ChatCompletionRequest request(ChatMessage... messages)
    {
        return ChatCompletionRequest.builder().model("model").messages(List.of(messages)).build();
    }

    /**
     * @return a question as typed, with the message XWiki sent for it, as a client gives it back
     */
    private static ChatMessage sentQuestion(String typed, String sent)
    {
        ChatMessage question = new ChatMessage(USER, typed);
        question.setSentUserMessage(sent);
        return question;
    }

    /**
     * @return the question as typed, with the message XWiki sent for it as the answer returned it
     */
    private static ChatMessage givenBack(String typed, ChatCompletionResult answer)
    {
        return sentQuestion(typed, answer.choices().get(0).message().getSentUserMessage());
    }

    /**
     * Lets the search for the given questions find the given chunks.
     */
    private QuestionsSearchTrace found(List<SearchQuestion> questions, Context... chunks) throws Exception
    {
        QuestionsSearchTrace search = new QuestionsSearchTrace(List.of(), List.of(), List.of(chunks));
        when(this.collectionManager.searchQuestions(questions, COLLECTIONS, SEARCHED)).thenReturn(search);
        return search;
    }

    private QuestionsSearchTrace found(String text, Context... chunks) throws Exception
    {
        return found(List.of(SearchQuestion.of(text)), chunks);
    }

    @Test
    void traceSearchesTheLastMessageInTheWikiOfTheFilterAndGivesTheMessagesForTheModel() throws Exception
    {
        QuestionsSearchTrace search = found(QUESTION, CHUNK);
        ChatMessage earlier = new ChatMessage(USER, "Hello");

        RAGTrace trace = this.filter.trace(request(earlier, new ChatMessage(USER, QUESTION)));

        assertSame(search, trace.search());
        assertNull(trace.rewriting());
        assertEquals(List.of(INSTRUCTIONS, earlier, new ChatMessage(USER, DOCUMENT + QUESTION)), trace.messages());
        InOrder wikiSwitch = inOrder(this.context, this.collectionManager);
        wikiSwitch.verify(this.context).setWikiId(FILTER_WIKI);
        wikiSwitch.verify(this.collectionManager).searchQuestions(any(), any(), any());
        wikiSwitch.verify(this.context).setWikiId("currentwiki");
    }

    @Test
    void traceWithoutMessageSearchesNothing() throws Exception
    {
        RAGTrace trace = this.filter.trace(request());

        assertNull(trace.search());
        assertEquals(List.of(INSTRUCTIONS), trace.messages());
        verifyNoInteractions(this.collectionManager);
    }

    @Test
    void traceWithABlankLastMessageSearchesNothing() throws Exception
    {
        RAGTrace trace = this.filter.trace(request(new ChatMessage(USER, " ")));

        assertNull(trace.search());
        assertEquals(List.of(INSTRUCTIONS, new ChatMessage(USER, " ")), trace.messages());
        verifyNoInteractions(this.collectionManager);
    }

    @Test
    void traceMergesTheSystemMessageOfTheClientIntoTheInstructions() throws Exception
    {
        found(QUESTION);

        RAGTrace trace =
            this.filter.trace(request(new ChatMessage(SYSTEM, "Be brief."), new ChatMessage(USER, QUESTION)));

        assertEquals(List.of(new ChatMessage(SYSTEM, INSTRUCTIONS.getContent() + "\n\nBe brief."),
            new ChatMessage(USER, NOTHING_FOUND + QUESTION)), trace.messages());
    }

    @Test
    void lastMessageOfAnotherRoleIsNotSearched() throws Exception
    {
        Model model = connect(this.filter);
        ChatMessage question = new ChatMessage(USER, QUESTION);
        ChatMessage answer = new ChatMessage(ASSISTANT, "Use apt");

        this.filter.process(request(question, answer));

        assertEquals(List.of(INSTRUCTIONS, question, answer), model.requests.get(0).messages());
        verifyNoInteractions(this.collectionManager);
    }

    @Test
    void failedSearchIsSentLikeASearchWithoutResults() throws Exception
    {
        when(this.collectionManager.searchQuestions(any(), any(), any())).thenThrow(new IndexException("Solr is down"));
        Model model = connect(this.filter);

        this.filter.process(request(new ChatMessage(USER, QUESTION)));

        assertEquals(List.of(INSTRUCTIONS, new ChatMessage(USER, NOTHING_FOUND + QUESTION)),
            model.requests.get(0).messages());
        assertEquals(SEARCH_FAILED, this.logCapture.getMessage(0));
    }

    @Test
    void systemMessageIsTheSameWhetherTheSearchFindsSomethingFailsOrIsNotDone() throws Exception
    {
        found(QUESTION, CHUNK);
        when(this.collectionManager.searchQuestions(List.of(SearchQuestion.of("Fail")), COLLECTIONS, SEARCHED))
            .thenThrow(new IndexException("Solr is down"));
        Model model = connect(this.filter);
        ChatMessage system = new ChatMessage(SYSTEM, "Be brief.");

        this.filter.process(request(system, new ChatMessage(USER, QUESTION)));
        this.filter.process(request(system, new ChatMessage(USER, "Fail")));
        this.filter.process(request(system, new ChatMessage(USER, " ")));

        ChatMessage expected = new ChatMessage(SYSTEM, INSTRUCTIONS.getContent() + "\n\nBe brief.");
        assertEquals(List.of(expected, expected, expected),
            model.requests.stream().map(passed -> passed.messages().get(0)).toList());
        assertEquals(DOCUMENT + QUESTION, model.requests.get(0).messages().get(1).getContent());
        assertEquals(SEARCH_FAILED, this.logCapture.getMessage(0));
    }

    @Test
    void requestsOfOneConversationShareEverythingBeforeTheLastUserMessage() throws Exception
    {
        found(QUESTION, CHUNK);
        found(MAC);
        Model model = connect(this.filter);
        ChatMessage system = new ChatMessage(SYSTEM, "Be brief.");
        ChatMessage question = new ChatMessage(USER, QUESTION);
        ChatMessage answer = new ChatMessage(ASSISTANT, "Use apt.");

        this.filter.process(request(system, question));
        this.filter.process(request(system, question, answer, new ChatMessage(USER, MAC)));

        List<ChatMessage> first = model.requests.get(0).messages();
        List<ChatMessage> second = model.requests.get(1).messages();
        // The second request starts with the first one, without the documents of the first question.
        assertEquals(List.of(first.get(0), question, answer), second.subList(0, 3));
        assertEquals(new ChatMessage(USER, DOCUMENT + QUESTION), first.get(1));
        assertEquals(new ChatMessage(USER, NOTHING_FOUND + MAC), second.get(3));
    }

    @Test
    void streamingPassesOnTheMessagesOfTheTrace() throws Exception
    {
        found(QUESTION, CHUNK);
        ChatRequestFilter next = mock();
        this.filter.setNext(next);
        ChatCompletionRequest request = request(new ChatMessage(SYSTEM, "Be brief."), new ChatMessage(USER, QUESTION));

        this.filter.processStreaming(request, chunks -> { });

        ArgumentCaptor<ChatCompletionRequest> passedOn = ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(next).processStreaming(passedOn.capture(), any());
        assertEquals(List.of(new ChatMessage(SYSTEM, INSTRUCTIONS.getContent() + "\n\nBe brief."),
            new ChatMessage(USER, DOCUMENT + QUESTION)), passedOn.getValue().messages());
    }

    @Test
    void processWithABlankLastMessageSearchesNothing() throws Exception
    {
        connect(this.filter);

        this.filter.process(request(new ChatMessage(USER, " ")));

        verifyNoInteractions(this.collectionManager);
    }

    @Test
    void traceFailsWhenTheSearchFails() throws Exception
    {
        IndexException failure = new IndexException("Solr is down");
        when(this.collectionManager.searchQuestions(any(), any(), any())).thenThrow(failure);

        assertSame(failure,
            assertThrows(IndexException.class, () -> this.filter.trace(request(new ChatMessage(USER, QUESTION)))));
    }

    @Test
    void withSearchParametersKeepsTheConfigurationAndAppliesTheDefaultLimits() throws Exception
    {
        HybridSearchParameters defaults = new HybridSearchParameters(3, 7, null, 0.4, true);
        when(this.collectionManager.searchQuestions(List.of(SearchQuestion.of(QUESTION)), COLLECTIONS, defaults))
            .thenReturn(new QuestionsSearchTrace(List.of(), List.of(), List.of()));

        RAGChatRequestFilter changed =
            this.filter.withSearchParameters(new HybridSearchParameters(0, 0, null, 0.4, false));

        assertEquals(defaults, changed.getSearchParameters());
        assertEquals(COLLECTIONS, changed.getCollections());
        assertEquals(SEARCHED, this.filter.getSearchParameters());
        // The context prompt and the wiki of the filter are kept as well.
        assertEquals(List.of(INSTRUCTIONS, new ChatMessage(USER, NOTHING_FOUND + QUESTION)),
            changed.trace(request(new ChatMessage(USER, QUESTION))).messages());
        verify(this.context).setWikiId(FILTER_WIKI);
    }

    @Test
    void traceGivesTheMessagesTheFilterPassesOn() throws Exception
    {
        found(QUESTION, CHUNK);
        Model model = connect(this.filter);
        ChatCompletionRequest request = request(new ChatMessage(USER, "Hello"), new ChatMessage(USER, QUESTION));

        this.filter.process(request);

        assertEquals(model.requests.get(0).messages(), this.filter.trace(request).messages());
    }

    @Test
    void neighbouringChunksOfAPageAreOneSearchResultAndTheContextOfTheAnswer() throws Exception
    {
        Context first = chunk("doc", 1, "Install it", null);
        Context second = chunk("doc", 2, "it with apt.", new Continuation("", "it".length()));
        Context other = chunk("other", 0, "Or use brew.", null);
        // Ordered by page, then by rank.
        found(QUESTION, second, first, other);
        Model model = connect(this.filter);

        ChatCompletionResult result = this.filter.process(request(new ChatMessage(USER, QUESTION)));

        assertEquals(INSTRUCTIONS, model.requests.get(0).messages().get(0));
        assertEquals("""
            <documents>
            <document index="1">
            <source>url-doc</source>
            <document_content>
            Install it with apt.
            </document_content>
            </document>
            <document index="2">
            <source>url-other</source>
            <document_content>
            Or use brew.
            </document_content>
            </document>
            </documents>

            How do I install zsh?""", model.requests.get(0).messages().get(1).getContent());
        assertEquals(List.of(new Context("handbook", "doc", "en", "url-doc", "Install it with apt.", 0.5, null, 1, 0,
            null), other), result.choices().get(0).message().getContext());
    }

    @Test
    void traceShowsThePagesThePassagesAndWhatTheMaximumLengthLeftOut() throws Exception
    {
        Context first = chunk("doc", 1, "Install it with apt.", null);
        Context other = chunk("other", 0, "Or use brew.", null);
        found(QUESTION, first, other);
        // With the default chunk template, the first search result has 118 characters, the second one 112.
        RAGChatRequestFilter limited = this.filter.withMaxSearchResultsLength(120);

        RAGTrace trace = limited.trace(request(new ChatMessage(USER, QUESTION)));

        assertEquals(new SearchResults(120, 118, 5, 500, List.of(
            new Page("handbook", "doc", "url-doc", List.of(new Passage(first, List.of(first), null, Use.USED, 20)),
                List.of(), null),
            new Page("handbook", "other", "url-other", List.of(new Passage(other, List.of(other), null, Use.LEFT_OUT,
                0)), List.of(), null)), List.of(first)), trace.searchResults());
        assertEquals(120, limited.getMaxSearchResultsLength());
        assertNull(this.filter.getMaxSearchResultsLength());
    }

    @Test
    void answerStartsWithTheSources() throws Exception
    {
        found(QUESTION, CHUNK);
        connect(this.filter);

        ChatCompletionResult result = this.filter.process(request(new ChatMessage(USER, QUESTION)));

        assertEquals("Sources: https://wiki/page \n\n\n" + ANSWER, result.choices().get(0).message().getContent());
    }

    @Test
    void answerHasNoSourcesWhenTheSearchFindsNothing() throws Exception
    {
        found(QUESTION);
        connect(this.filter);

        ChatCompletionResult result = this.filter.process(request(new ChatMessage(USER, QUESTION)));

        assertEquals(ANSWER, result.choices().get(0).message().getContent());
    }

    @Test
    void answerHasNoSourcesWhenNothingIsSearched() throws Exception
    {
        RAGChatRequestFilter rewriting = createFilter(true);
        connect(rewriting, NO_SEARCH);

        ChatCompletionResult result = rewriting.process(request(new ChatMessage(USER, "Thanks!")));

        assertEquals(ANSWER, result.choices().get(0).message().getContent());
    }

    @Test
    void streamingWithoutSourcesStartsWithAChunkWithoutTextThatHasTheContextAndTheMemory() throws Exception
    {
        found(QUESTION);
        connect(this.filter);
        List<ChatCompletionChunk> chunks = new ArrayList<>();

        this.filter.processStreaming(request(new ChatMessage(USER, QUESTION)), chunks::add);

        ChatMessage first = chunks.get(0).choices().get(0).delta();
        assertEquals("", first.getContent());
        assertEquals(List.of(), first.getContext());
        assertTrue(first.getMemory().contains(NOTHING_FOUND + QUESTION), first.getMemory());
        assertEquals(ANSWER, chunks.get(1).choices().get(0).delta().getContent());
    }

    @Test
    void noSourcesPrefixWhenTheClientAsksForAFormat() throws Exception
    {
        found(QUESTION, CHUNK);
        connect(this.filter);

        ChatCompletionResult result = this.filter.process(request(new ChatMessage(USER, QUESTION)).but()
            .responseFormat(new ResponseFormat("json_object", null)).build());

        // A prefix would make the answer invalid for the format.
        assertEquals(ANSWER, result.choices().get(0).message().getContent());
        assertEquals(List.of(CHUNK), result.choices().get(0).message().getContext());
    }

    @Test
    void streamingSourcesChunkHasNoTextWhenTheClientAsksForAFormat() throws Exception
    {
        found(QUESTION, CHUNK);
        connect(this.filter);
        List<ChatCompletionChunk> withFormat = new ArrayList<>();
        List<ChatCompletionChunk> withoutFormat = new ArrayList<>();
        ChatCompletionRequest request = request(new ChatMessage(USER, QUESTION));

        this.filter.processStreaming(request.but().responseFormat(new ResponseFormat("json_object", null)).build(),
            withFormat::add);
        this.filter.processStreaming(request, withoutFormat::add);

        ChatMessage sources = withFormat.get(0).choices().get(0).delta();
        assertEquals("", sources.getContent());
        assertEquals(List.of(CHUNK), sources.getContext());
        assertEquals(withoutFormat.get(0).choices().get(0).delta().getMemory(), sources.getMemory());
        assertEquals("Sources: https://wiki/page \n\n\n", withoutFormat.get(0).choices().get(0).delta().getContent());
    }

    @Test
    void answerGivesTheSourcesItPutInFrontOfIt() throws Exception
    {
        found(QUESTION, CHUNK);
        connect(this.filter);

        ChatMessage message = this.filter.process(request(new ChatMessage(USER, QUESTION))).choices().get(0).message();

        assertEquals(SOURCES + ANSWER, message.getContent());
        assertEquals(SOURCES, message.getSourcesText());
    }

    @Test
    void firstStreamedChunkGivesTheSourcesItConsistsOf() throws Exception
    {
        found(QUESTION, CHUNK);
        connect(this.filter);
        List<ChatCompletionChunk> chunks = new ArrayList<>();

        this.filter.processStreaming(request(new ChatMessage(USER, QUESTION)), chunks::add);

        ChatMessage first = chunks.get(0).choices().get(0).delta();
        assertEquals(SOURCES, first.getContent());
        assertEquals(SOURCES, first.getSourcesText());
        assertNull(chunks.get(1).choices().get(0).delta().getSourcesText());
    }

    @Test
    void noSourcesTextWhenNoSourcesArePutInFrontOfTheAnswer() throws Exception
    {
        found(QUESTION);
        found(MAC, CHUNK);
        connect(this.filter);
        List<ChatCompletionChunk> chunks = new ArrayList<>();
        ChatCompletionRequest nothingFound = request(new ChatMessage(USER, QUESTION));
        ChatCompletionRequest withFormat = request(new ChatMessage(USER, MAC)).but()
            .responseFormat(new ResponseFormat("json_object", null)).build();

        List<ChatMessage> answers = new ArrayList<>();
        for (ChatCompletionRequest request : List.of(nothingFound, withFormat)) {
            answers.add(this.filter.process(request).choices().get(0).message());
            this.filter.processStreaming(request, chunks::add);
        }

        assertEquals(List.of(ANSWER, ANSWER), answers.stream().map(ChatMessage::getContent).toList());
        assertEquals(Arrays.asList(null, null), answers.stream().map(ChatMessage::getSourcesText).toList());
        assertEquals(Collections.nCopies(4, null),
            chunks.stream().map(chunk -> chunk.choices().get(0).delta().getSourcesText()).toList());
    }

    @Test
    void answerHasTheLastUserMessageAsSentWhenSearchResultsAreKept() throws Exception
    {
        found(QUESTION, CHUNK);
        RAGChatRequestFilter keeping = createFilter(false, true);
        connect(keeping);

        ChatCompletionResult result = keeping.process(request(new ChatMessage(USER, QUESTION)));

        ChatMessage message = result.choices().get(0).message();
        assertEquals(DOCUMENT + QUESTION, message.getSentUserMessage());
        assertEquals(List.of(CHUNK), message.getContext());
    }

    @Test
    void firstChunkHasTheLastUserMessageAsSentWhenSearchResultsAreKept() throws Exception
    {
        found(QUESTION, CHUNK);
        RAGChatRequestFilter keeping = createFilter(false, true);
        connect(keeping);
        List<ChatCompletionChunk> chunks = new ArrayList<>();

        keeping.processStreaming(request(new ChatMessage(USER, QUESTION)), chunks::add);

        assertEquals(2, chunks.size(), chunks::toString);
        assertEquals(DOCUMENT + QUESTION, chunks.get(0).choices().get(0).delta().getSentUserMessage());
        assertNull(chunks.get(1).choices().get(0).delta().getSentUserMessage());
    }

    @Test
    void answerHasNoSentUserMessageByDefault() throws Exception
    {
        found(QUESTION, CHUNK);
        connect(this.filter);
        List<ChatCompletionChunk> chunks = new ArrayList<>();
        ChatCompletionRequest request = request(new ChatMessage(USER, QUESTION));

        ChatCompletionResult result = this.filter.process(request);
        this.filter.processStreaming(request, chunks::add);

        assertNull(result.choices().get(0).message().getSentUserMessage());
        assertNull(chunks.get(0).choices().get(0).delta().getSentUserMessage());
    }

    @Test
    void sentUserMessageIsTheQuestionWhenNothingIsSearched() throws Exception
    {
        RAGChatRequestFilter keeping = createFilter(true, true);
        connect(keeping, NO_SEARCH);

        ChatCompletionResult result = keeping.process(request(new ChatMessage(USER, QUESTION)));

        assertEquals(QUESTION, result.choices().get(0).message().getSentUserMessage());
        verifyNoInteractions(this.collectionManager);
    }

    @Test
    void sentUserMessageIsReturnedWithAResponseFormatAsWell() throws Exception
    {
        found(QUESTION, CHUNK);
        RAGChatRequestFilter keeping = createFilter(false, true);
        connect(keeping);

        ChatCompletionResult result = keeping.process(request(new ChatMessage(USER, QUESTION)).but()
            .responseFormat(new ResponseFormat("json_object", null)).build());

        assertEquals(ANSWER, result.choices().get(0).message().getContent());
        assertEquals(DOCUMENT + QUESTION, result.choices().get(0).message().getSentUserMessage());
    }

    @Test
    void noSentUserMessageWhenTheLastMessageIsNoQuestion() throws Exception
    {
        RAGChatRequestFilter keeping = createFilter(false, true);
        connect(keeping);

        ChatCompletionResult result = keeping.process(
            request(new ChatMessage(USER, QUESTION), new ChatMessage(ASSISTANT, "Use apt")));

        assertNull(result.choices().get(0).message().getSentUserMessage());
    }

    @Test
    void requestStartsWithThePreviousRequestWhenTheClientSendsTheReturnedMessage() throws Exception
    {
        found(QUESTION, CHUNK);
        found(MAC);
        RAGChatRequestFilter keeping = createFilter(false, true);
        Model model = connect(keeping);
        ChatMessage system = new ChatMessage(SYSTEM, "Be brief.");

        ChatCompletionResult first = keeping.process(request(system, new ChatMessage(USER, QUESTION)));
        ChatMessage returned = givenBack(QUESTION, first);
        ChatMessage answer = new ChatMessage(ASSISTANT, "Use apt.");
        keeping.process(request(system, returned, answer, new ChatMessage(USER, MAC)));

        List<ChatMessage> firstRequest = model.requests.get(0).messages();
        // The earlier message is passed on as it was sent, with its documents: the conversation only grows at its end.
        assertEquals(List.of(new ChatMessage(SYSTEM, KEPT_INSTRUCTIONS.getContent() + "\n\nBe brief."),
            new ChatMessage(USER, DOCUMENT + QUESTION)), firstRequest);
        assertEquals(List.of(firstRequest.get(0), firstRequest.get(1), answer,
            new ChatMessage(USER, NOTHING_FOUND + MAC)), model.requests.get(1).messages());
    }

    @Test
    void passagesAlreadyInTheConversationAreNotSentAgain() throws Exception
    {
        found(QUESTION, LONG_CHUNK);
        Context other = chunk("other", 0, "Or use brew.", null);
        found(MAC, LONG_CHUNK, other);
        RAGChatRequestFilter keeping = createFilter(false, true);
        Model model = connect(keeping);

        ChatCompletionResult first = keeping.process(request(new ChatMessage(USER, QUESTION)));
        ChatMessage returned = givenBack(QUESTION, first);
        ChatCompletionResult second =
            keeping.process(request(returned, new ChatMessage(ASSISTANT, "Use apt."), new ChatMessage(USER, MAC)));

        assertEquals(LONG_DOCUMENT + QUESTION, returned.getSentUserMessage());
        assertEquals("""
            <documents>
            <document index="1">
            <source>https://wiki/page</source>
            <document_content>
            Passages of this page found for this question are already in the documents of an earlier message.
            </document_content>
            </document>
            <document index="2">
            <source>url-other</source>
            <document_content>
            Or use brew.
            </document_content>
            </document>
            </documents>

            And on a Mac?""", model.requests.get(1).messages().get(3).getContent());
        // The page stays a source of the answer, which may use its passages in the earlier message.
        ChatMessage answer = second.choices().get(0).message();
        assertEquals(List.of(NOTICE, other), answer.getContext());
        assertEquals("Sources: https://wiki/page \nurl-other \n\n\n" + ANSWER, answer.getContent());
    }

    @Test
    void searchResultsOfEarlierMessagesAreIgnoredWhenTheyAreNotKept() throws Exception
    {
        found(MAC, LONG_CHUNK);
        Model model = connect(this.filter);

        this.filter.process(request(sentQuestion(QUESTION, LONG_DOCUMENT + QUESTION),
            new ChatMessage(ASSISTANT, "Use apt."), new ChatMessage(USER, MAC)));

        // The question as typed, and the chunk again.
        List<ChatMessage> messages = model.requests.get(0).messages();
        assertEquals(new ChatMessage(USER, QUESTION), messages.get(1));
        assertEquals(LONG_DOCUMENT + MAC, messages.get(3).getContent());
    }

    @Test
    void rewritingGetsTheQuestionsAsTypedAndTheAnswerTheQuestionsAsSent() throws Exception
    {
        RAGChatRequestFilter keeping = createFilter(true, true);
        Model model = connect(keeping, TWO_QUESTIONS);
        found(REWRITTEN, CHUNK);
        ChatMessage answer = new ChatMessage(ASSISTANT, ANSWER);

        keeping.process(request(sentQuestion(MAC, DOCUMENT + MAC), answer, new ChatMessage(USER, QUESTION)));

        List<ChatMessage> rewriting = model.requests.get(0).messages();
        assertEquals(List.of(new ChatMessage(SYSTEM, QuestionRewriter.INSTRUCTION), new ChatMessage(USER, MAC), answer,
            new ChatMessage(USER, QUESTION)), rewriting);
        // The trace shows the messages sent: the question as typed only.
        assertNull(rewriting.get(1).getSentUserMessage());
        assertEquals(new ChatMessage(USER, DOCUMENT + MAC), model.requests.get(1).messages().get(1));
    }

    @Test
    void lastMessageIsSentAsTypedWhenTheClientGivesAMessageAsSentForIt() throws Exception
    {
        found(QUESTION, CHUNK);
        RAGChatRequestFilter keeping = createFilter(false, true);
        Model model = connect(keeping);

        keeping.process(request(sentQuestion(QUESTION, NOTHING_FOUND + QUESTION)));

        // The last message gets the documents of its own search.
        assertEquals(new ChatMessage(USER, DOCUMENT + QUESTION), model.requests.get(0).messages().get(1));
    }

    @Test
    void traceShowsTheChunksAlreadyInTheConversation() throws Exception
    {
        found(MAC, LONG_CHUNK);
        RAGChatRequestFilter keeping = createFilter(false, true);

        RAGTrace trace = keeping.trace(request(sentQuestion(QUESTION, LONG_DOCUMENT + QUESTION),
            new ChatMessage(ASSISTANT, "Use apt."), new ChatMessage(USER, MAC)));

        assertEquals(List.of(new Page("handbook", "doc", "https://wiki/page", List.of(), List.of(),
            new Passage(NOTICE, List.of(LONG_CHUNK), null, Use.USED, NOTICE.content().length()))),
            trace.searchResults().pages());
    }

    @Test
    void modelGetsTheRewritingRequestThenTheAnswerRequest() throws Exception
    {
        RAGChatRequestFilter rewriting = createFilter(true);
        Model model = connect(rewriting, TWO_QUESTIONS);
        found(REWRITTEN, CHUNK);

        rewriting.process(request(new ChatMessage(USER, QUESTION)));

        assertEquals(2, model.requests.size());
        assertEquals(QuestionRewriter.RESPONSE_FORMAT, model.requests.get(0).responseFormat());
        assertEquals(List.of(INSTRUCTIONS, new ChatMessage(USER, DOCUMENT + QUESTION)),
            model.requests.get(1).messages());
    }

    @Test
    void rewritingReadsAnEarlierAnswerWithoutTheSourcesTheFilterPutBeforeIt() throws Exception
    {
        found(QUESTION, CHUNK);
        connect(this.filter);
        String answer = this.filter.process(request(new ChatMessage(USER, QUESTION))).choices().get(0).message()
            .getContent();
        RAGChatRequestFilter rewriting = createFilter(true);
        Model model = connect(rewriting, TWO_QUESTIONS);
        found(REWRITTEN, CHUNK);

        rewriting.process(request(new ChatMessage(USER, QUESTION), new ChatMessage(ASSISTANT, answer),
            new ChatMessage(USER, "And on macOS?")));

        assertEquals(new ChatMessage(ASSISTANT, ANSWER), model.requests.get(0).messages().get(2));
    }

    @Test
    void rewrittenQuestionsAreSearchedTogether() throws Exception
    {
        RAGChatRequestFilter rewriting = createFilter(true);
        connect(rewriting, TWO_QUESTIONS);
        found(REWRITTEN, CHUNK);

        rewriting.process(request(new ChatMessage(USER, QUESTION)));

        verify(this.collectionManager).searchQuestions(REWRITTEN, COLLECTIONS, SEARCHED);
    }

    @Test
    void streamingAnswerIsRewrittenWithoutStreaming() throws Exception
    {
        RAGChatRequestFilter rewriting = createFilter(true);
        Model model = connect(rewriting, TWO_QUESTIONS);
        found(REWRITTEN, CHUNK);

        rewriting.processStreaming(request(new ChatMessage(USER, QUESTION)), chunk -> { });

        assertEquals(List.of(false, true), model.streamed);
        assertEquals(QuestionRewriter.RESPONSE_FORMAT, model.requests.get(0).responseFormat());
    }

    @Test
    void noSearchConfirmedBySecondLookPassesTheQuestionOnWithoutDocuments() throws Exception
    {
        RAGChatRequestFilter rewriting = createFilter(true);
        Model model = connect(rewriting, NO_SEARCH);

        rewriting.process(request(new ChatMessage(USER, "Thanks!")));

        // Two rewriting requests, then the answer request.
        assertEquals(3, model.requests.size());
        assertEquals(model.requests.get(0), model.requests.get(1));
        assertEquals(List.of(INSTRUCTIONS, new ChatMessage(USER, "Thanks!")), model.requests.get(2).messages());
        verifyNoInteractions(this.collectionManager);
    }

    @Test
    void secondLookThatSearchesSearchesItsQuestionsAndTheTraceShowsBothAnswers() throws Exception
    {
        RAGChatRequestFilter rewriting = createFilter(true);
        Model model = connect(rewriting, NO_SEARCH, TWO_QUESTIONS);
        QuestionsSearchTrace search = found(REWRITTEN, CHUNK);

        RAGTrace trace = rewriting.trace(request(new ChatMessage(USER, QUESTION)));

        assertEquals(REWRITTEN, trace.rewriting().questions());
        assertEquals(TWO_QUESTIONS, trace.rewriting().answer());
        assertEquals(false, trace.rewriting().firstLook().search());
        assertEquals(NO_SEARCH, trace.rewriting().firstLook().answer());
        assertSame(search, trace.search());
        assertEquals(2, model.requests.size());
    }

    @Test
    void decisionToSearchWithoutQuestionSearchesTheLastMessage() throws Exception
    {
        RAGChatRequestFilter rewriting = createFilter(true);
        Model model = connect(rewriting, "{\"search\":true,\"questions\":[]}");
        QuestionsSearchTrace search = found(QUESTION, CHUNK);

        RAGTrace trace = rewriting.trace(request(new ChatMessage(USER, QUESTION)));
        rewriting.process(request(new ChatMessage(USER, QUESTION)));

        assertEquals(true, trace.rewriting().search());
        assertNull(trace.rewriting().failure());
        assertSame(search, trace.search());
        assertEquals(List.of(INSTRUCTIONS, new ChatMessage(USER, DOCUMENT + QUESTION)),
            model.requests.get(model.requests.size() - 1).messages());
    }

    @Test
    void invalidRewritingSearchesTheLastMessage() throws Exception
    {
        RAGChatRequestFilter rewriting = createFilter(true);
        Model model = connect(rewriting, "Sorry, I cannot do that.");
        found(QUESTION, CHUNK);

        rewriting.process(request(new ChatMessage(USER, QUESTION)));

        assertEquals(List.of(INSTRUCTIONS, new ChatMessage(USER, DOCUMENT + QUESTION)),
            model.requests.get(1).messages());
    }

    @Test
    void withoutQuestionNothingIsRewritten() throws Exception
    {
        RAGChatRequestFilter rewriting = createFilter(true);
        Model model = connect(rewriting, TWO_QUESTIONS);

        rewriting.process(request(new ChatMessage(USER, QUESTION), new ChatMessage(ASSISTANT, "Use apt")));

        assertEquals(1, model.requests.size());
        verifyNoInteractions(this.collectionManager);
    }

    @Test
    void traceShowsTheRewritingAndCallsTheModelForItOnly() throws Exception
    {
        RAGChatRequestFilter rewriting = createFilter(true);
        Model model = connect(rewriting, TWO_QUESTIONS);
        QuestionsSearchTrace search = found(REWRITTEN, CHUNK);

        RAGTrace trace = rewriting.trace(request(new ChatMessage(USER, QUESTION)));

        assertEquals(REWRITTEN, trace.rewriting().questions());
        assertEquals(TWO_QUESTIONS, trace.rewriting().answer());
        assertSame(search, trace.search());
        assertEquals(1, model.requests.size());
    }

    @Test
    void traceCanSwitchRewritingOnAndOffInCopiesThatCallTheSameModel() throws Exception
    {
        Model model = connect(this.filter, TWO_QUESTIONS);
        found(REWRITTEN, CHUNK);
        found(QUESTION, CHUNK);
        ChatCompletionRequest request = request(new ChatMessage(USER, QUESTION));

        RAGTrace switchedOn = this.filter.withSearchParameters(PARAMETERS).withMaxSearchResultsLength(1000)
            .withQuestionRewriting(true).trace(request);
        RAGTrace switchedOff = createFilter(true).withQuestionRewriting(false).trace(request);

        assertEquals(REWRITTEN, switchedOn.rewriting().questions());
        assertEquals(1, model.requests.size());
        assertNull(switchedOff.rewriting());
    }

    @Test
    void unavailableModelFailsTheRewritingAndTheLastMessageIsSearched() throws Exception
    {
        found(QUESTION, CHUNK);
        ChatCompletionRequest request = request(new ChatMessage(USER, QUESTION));

        RAGTrace marked = this.filter.withUnavailableModel("No access to the model.").withQuestionRewriting(true)
            .trace(request);
        RAGTrace withoutModel = createFilter(true).trace(request);

        assertEquals(
            new Rewriting(null, null, 0, Failure.MODEL_UNAVAILABLE, "No access to the model.", null, 0, null, null,
                null),
            marked.rewriting());
        assertEquals(Failure.MODEL_UNAVAILABLE, withoutModel.rewriting().failure());
        assertEquals("No model follows the filter.", withoutModel.rewriting().failureDetail());
        assertEquals(new ChatMessage(USER, DOCUMENT + QUESTION), marked.messages().get(1));
    }

    @Test
    void traceShowsTheRequestOfTheRewritingWithTheReasoningEffortOfTheSetting() throws Exception
    {
        RAGChatRequestFilter rewriting = new RAGChatRequestFilter(COLLECTIONS, PARAMETERS, null, null, null,
            new QuestionRewriting(true, "none", null), false, new WikiReference(FILTER_WIKI), this.componentManager);
        Model model = connect(rewriting, TWO_QUESTIONS);
        found(REWRITTEN, CHUNK);

        RAGTrace trace = rewriting.withSearchParameters(PARAMETERS).trace(request(new ChatMessage(SYSTEM, "Be brief."),
            new ChatMessage(USER, QUESTION)));

        assertEquals(List.of(new ChatMessage(SYSTEM, QuestionRewriter.INSTRUCTION), new ChatMessage(USER, QUESTION)),
            trace.rewriting().messages());
        assertEquals("none", trace.rewriting().reasoningEffort());
        assertEquals("none", model.requests.get(0).reasoningEffort());
        assertTrue(model.requests.get(0).fixedReasoningEffort());
    }

    @Test
    void answerInAnotherFormatWithAConfiguredInstructionFailsTheRewritingAndTheLastMessageIsSearched()
        throws Exception
    {
        String instruction = "List the search terms as {\"queries\": [...]}.";
        String answer = "{\"queries\":[\"zsh\"]}";
        RAGChatRequestFilter rewriting = createFilter(new QuestionRewriting(true, null, instruction), false);
        Model model = connect(rewriting, answer);
        QuestionsSearchTrace search = found(QUESTION, CHUNK);

        RAGTrace trace = rewriting.trace(request(new ChatMessage(USER, QUESTION)));
        rewriting.process(request(new ChatMessage(USER, QUESTION)));

        // The trace shows the failure, the answer and the instruction the model was given.
        assertEquals(Failure.INVALID_RESULT, trace.rewriting().failure());
        assertEquals("The answer has no boolean \"search\".", trace.rewriting().failureDetail());
        assertEquals(answer, trace.rewriting().answer());
        assertEquals(List.of(new ChatMessage(SYSTEM, instruction), new ChatMessage(USER, QUESTION)),
            trace.rewriting().messages());
        // The last message is searched, in the trace and in the chat.
        assertSame(search, trace.search());
        assertEquals(List.of(INSTRUCTIONS, new ChatMessage(USER, DOCUMENT + QUESTION)),
            model.requests.get(model.requests.size() - 1).messages());
    }

    @Test
    void traceCanReplaceTheRewritingInstruction() throws Exception
    {
        RAGChatRequestFilter configured = createFilter(new QuestionRewriting(true, null, "Saved instruction."), false);
        connect(configured, TWO_QUESTIONS);
        found(REWRITTEN, CHUNK);
        ChatCompletionRequest request = request(new ChatMessage(USER, QUESTION));

        // A copy of a filter with another instruction keeps it.
        RAGTrace replaced =
            configured.withRewritingInstruction("Tried instruction.").withSearchParameters(PARAMETERS).trace(request);
        RAGTrace byDefault = configured.withRewritingInstruction(" ").trace(request);
        RAGTrace saved = configured.trace(request);

        assertEquals(List.of("Tried instruction.", QuestionRewriter.INSTRUCTION, "Saved instruction."),
            Stream.of(replaced, byDefault, saved).map(trace -> trace.rewriting().messages().get(0).getContent())
                .toList());
    }

    @Test
    void answerKeepsTheReasoningEffortOfTheClientWhenTheRewritingHasItsOwn() throws Exception
    {
        RAGChatRequestFilter rewriting = new RAGChatRequestFilter(COLLECTIONS, PARAMETERS, null, null, null,
            new QuestionRewriting(true, "none", null), false, new WikiReference(FILTER_WIKI), this.componentManager);
        Model model = connect(rewriting, TWO_QUESTIONS);
        found(REWRITTEN, CHUNK);

        rewriting.process(request(new ChatMessage(USER, QUESTION)).but().reasoningEffort("high").build());

        assertEquals("high", model.requests.get(1).reasoningEffort());
        assertFalse(model.requests.get(1).fixedReasoningEffort());
    }

    private static Context chunk(String document, int index, String content, Continuation continuation)
    {
        return new Context("handbook", document, "en", "url-" + document, content, 0.5, null, index, 0, continuation);
    }
}
