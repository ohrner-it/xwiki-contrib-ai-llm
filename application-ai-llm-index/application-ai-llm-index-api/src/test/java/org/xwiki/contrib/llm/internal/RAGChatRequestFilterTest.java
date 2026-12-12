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

import javax.inject.Provider;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.xwiki.component.manager.ComponentManager;
import org.xwiki.contrib.llm.ChatRequestFilter;
import org.xwiki.contrib.llm.CollectionManager;
import org.xwiki.contrib.llm.HybridSearchParameters;
import org.xwiki.contrib.llm.HybridSearchTrace;
import org.xwiki.contrib.llm.HybridSearchTrace.Result;
import org.xwiki.contrib.llm.IndexException;
import org.xwiki.contrib.llm.openai.ChatCompletionChoice;
import org.xwiki.contrib.llm.openai.ChatCompletionRequest;
import org.xwiki.contrib.llm.openai.ChatCompletionResult;
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.contrib.llm.openai.Context.Continuation;
import org.xwiki.contrib.llm.rest.RAGTrace;
import org.xwiki.contrib.llm.rest.RAGTrace.Page;
import org.xwiki.contrib.llm.rest.RAGTrace.Passage;
import org.xwiki.contrib.llm.rest.RAGTrace.SearchResults;
import org.xwiki.contrib.llm.rest.RAGTrace.Use;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;

import com.xpn.xwiki.XWikiContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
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

    private static final String FILTER_WIKI = "filterwiki";

    private static final String USER = "user";

    private static final String SYSTEM = "system";

    private static final String ASSISTANT = "assistant";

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

    /**
     * The system message of the filter: its context prompt, with the reference to the documents in place of the
     * placeholder.
     */
    private static final ChatMessage INSTRUCTIONS =
        new ChatMessage(SYSTEM, "Answer with:\n" + RAGPromptMessages.REFERENCE);

    private static final HybridSearchParameters PARAMETERS = new HybridSearchParameters(2, 1, null, 0.3, false);

    /**
     * The parameters of the search of the filter: its limits always count pages.
     */
    private static final HybridSearchParameters SEARCHED = new HybridSearchParameters(2, 1, null, 0.3, true);

    private static final String SEARCH_FAILED =
        "There was an error during similarity search: IndexException: Solr is down";

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.ERROR);

    private final CollectionManager collectionManager = mock();

    private final XWikiContext context = mock();

    private RAGChatRequestFilter filter;

    @BeforeEach
    void setUp() throws Exception
    {
        ComponentManager componentManager = mock();
        Provider<XWikiContext> contextProvider = mock();
        when(componentManager.getInstance(CollectionManager.class)).thenReturn(this.collectionManager);
        when(componentManager.getInstance(XWikiContext.TYPE_PROVIDER)).thenReturn(contextProvider);
        when(contextProvider.get()).thenReturn(this.context);
        when(this.context.getWikiId()).thenReturn("currentwiki");
        this.filter = new RAGChatRequestFilter(COLLECTIONS, PARAMETERS, "Answer with:\n{{search_results}}", null, null,
            new WikiReference(FILTER_WIKI), componentManager);
    }

    private static ChatCompletionRequest request(ChatMessage... messages)
    {
        return ChatCompletionRequest.builder().model("model").messages(List.of(messages)).build();
    }

    @Test
    void traceSearchesTheLastMessageInTheWikiOfTheFilterAndGivesTheMessagesForTheModel() throws Exception
    {
        Context chunk = new Context("handbook", "doc", "en", "https://wiki/page", "Install it with apt.", 0.02, null);
        HybridSearchTrace search = new HybridSearchTrace(QUESTION, SEARCHED, COLLECTIONS, List.of(), null, null,
            List.of(new Result(chunk, 1.0 / 61, 1, 1.0 / 61, null, null)), List.of());
        when(this.collectionManager.traceHybridSearch(QUESTION, COLLECTIONS, SEARCHED)).thenReturn(search);
        ChatMessage earlier = new ChatMessage(USER, "Hello");

        RAGTrace trace = this.filter.trace(request(earlier, new ChatMessage(USER, QUESTION)));

        assertSame(search, trace.search());
        assertEquals(List.of(INSTRUCTIONS, earlier, new ChatMessage(USER, DOCUMENT + QUESTION)), trace.messages());
        InOrder wikiSwitch = inOrder(this.context, this.collectionManager);
        wikiSwitch.verify(this.context).setWikiId(FILTER_WIKI);
        wikiSwitch.verify(this.collectionManager).traceHybridSearch(any(), any(), any());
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
        when(this.collectionManager.traceHybridSearch(QUESTION, COLLECTIONS, SEARCHED)).thenReturn(
            new HybridSearchTrace(QUESTION, SEARCHED, COLLECTIONS, List.of(), null, null, List.of(), List.of()));

        RAGTrace trace =
            this.filter.trace(request(new ChatMessage(SYSTEM, "Be brief."), new ChatMessage(USER, QUESTION)));

        assertEquals(List.of(new ChatMessage(SYSTEM, INSTRUCTIONS.getContent() + "\n\nBe brief."),
            new ChatMessage(USER, NOTHING_FOUND + QUESTION)), trace.messages());
    }

    @Test
    void lastMessageOfAnotherRoleIsNotSearched() throws Exception
    {
        ChatRequestFilter next = answering();
        ChatMessage question = new ChatMessage(USER, QUESTION);
        ChatMessage answer = new ChatMessage(ASSISTANT, "Use apt");

        this.filter.process(request(question, answer));

        assertEquals(List.of(INSTRUCTIONS, question, answer), passedOn(next).get(0).messages());
        verifyNoInteractions(this.collectionManager);
    }

    @Test
    void failedSearchIsSentLikeASearchWithoutResults() throws Exception
    {
        when(this.collectionManager.hybridSearch(any(), any(), any())).thenThrow(new IndexException("Solr is down"));
        ChatRequestFilter next = answering();

        this.filter.process(request(new ChatMessage(USER, QUESTION)));

        assertEquals(List.of(INSTRUCTIONS, new ChatMessage(USER, NOTHING_FOUND + QUESTION)),
            passedOn(next).get(0).messages());
        assertEquals(SEARCH_FAILED, this.logCapture.getMessage(0));
    }

    @Test
    void systemMessageIsTheSameWhetherTheSearchFindsSomethingFailsOrIsNotDone() throws Exception
    {
        Context chunk = new Context("handbook", "doc", "en", "https://wiki/page", "Install it with apt.", 0.02, null);
        when(this.collectionManager.hybridSearch(QUESTION, COLLECTIONS, SEARCHED)).thenReturn(List.of(chunk));
        when(this.collectionManager.hybridSearch("Fail", COLLECTIONS, SEARCHED))
            .thenThrow(new IndexException("Solr is down"));
        ChatRequestFilter next = answering();
        ChatMessage system = new ChatMessage(SYSTEM, "Be brief.");

        this.filter.process(request(system, new ChatMessage(USER, QUESTION)));
        this.filter.process(request(system, new ChatMessage(USER, "Fail")));
        this.filter.process(request(system, new ChatMessage(USER, " ")));

        List<ChatCompletionRequest> requests = passedOn(next);
        ChatMessage expected = new ChatMessage(SYSTEM, INSTRUCTIONS.getContent() + "\n\nBe brief.");
        assertEquals(List.of(expected, expected, expected),
            requests.stream().map(passed -> passed.messages().get(0)).toList());
        assertEquals(DOCUMENT + QUESTION, requests.get(0).messages().get(1).getContent());
        assertEquals(SEARCH_FAILED, this.logCapture.getMessage(0));
    }

    @Test
    void requestsOfOneConversationShareEverythingBeforeTheLastUserMessage() throws Exception
    {
        Context chunk = new Context("handbook", "doc", "en", "https://wiki/page", "Install it with apt.", 0.02, null);
        when(this.collectionManager.hybridSearch(QUESTION, COLLECTIONS, SEARCHED)).thenReturn(List.of(chunk));
        when(this.collectionManager.hybridSearch("And on a Mac?", COLLECTIONS, SEARCHED)).thenReturn(List.of());
        ChatRequestFilter next = answering();
        ChatMessage system = new ChatMessage(SYSTEM, "Be brief.");
        ChatMessage question = new ChatMessage(USER, QUESTION);
        ChatMessage answer = new ChatMessage(ASSISTANT, "Use apt.");

        this.filter.process(request(system, question));
        this.filter.process(request(system, question, answer, new ChatMessage(USER, "And on a Mac?")));

        List<ChatCompletionRequest> requests = passedOn(next);
        List<ChatMessage> first = requests.get(0).messages();
        List<ChatMessage> second = requests.get(1).messages();
        // The second request starts with the first one, without the documents of the first question.
        assertEquals(List.of(first.get(0), question, answer), second.subList(0, 3));
        assertEquals(new ChatMessage(USER, DOCUMENT + QUESTION), first.get(1));
        assertEquals(new ChatMessage(USER, NOTHING_FOUND + "And on a Mac?"), second.get(3));
    }

    @Test
    void streamingPassesOnTheMessagesOfTheTrace() throws Exception
    {
        Context chunk = new Context("handbook", "doc", "en", "https://wiki/page", "Install it with apt.", 0.02, null);
        when(this.collectionManager.hybridSearch(QUESTION, COLLECTIONS, SEARCHED)).thenReturn(List.of(chunk));
        ChatRequestFilter next = mock();
        this.filter.setNext(next);
        ChatCompletionRequest request = request(new ChatMessage(SYSTEM, "Be brief."), new ChatMessage(USER, QUESTION));

        this.filter.processStreaming(request, chunks -> { });

        ArgumentCaptor<ChatCompletionRequest> passedOn = ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(next).processStreaming(passedOn.capture(), any());
        assertEquals(List.of(new ChatMessage(SYSTEM, INSTRUCTIONS.getContent() + "\n\nBe brief."),
            new ChatMessage(USER, DOCUMENT + QUESTION)), passedOn.getValue().messages());
    }

    private ChatRequestFilter answering() throws Exception
    {
        ChatRequestFilter next = mock();
        when(next.process(any())).thenReturn(new ChatCompletionResult(null, null, 0, null, List.of(), null));
        this.filter.setNext(next);
        return next;
    }

    /**
     * @return the requests the filter passed on to the next filter, in order
     */
    private static List<ChatCompletionRequest> passedOn(ChatRequestFilter next) throws Exception
    {
        ArgumentCaptor<ChatCompletionRequest> passedOn = ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(next, atLeastOnce()).process(passedOn.capture());
        return passedOn.getAllValues();
    }

    @Test
    void processWithABlankLastMessageSearchesNothing() throws Exception
    {
        ChatRequestFilter next = mock();
        when(next.process(any())).thenReturn(new ChatCompletionResult(null, null, 0, null, List.of(), null));
        this.filter.setNext(next);

        this.filter.process(request(new ChatMessage(USER, " ")));

        verifyNoInteractions(this.collectionManager);
    }

    @Test
    void traceFailsWhenTheSearchFails() throws Exception
    {
        IndexException failure = new IndexException("Solr is down");
        when(this.collectionManager.traceHybridSearch(any(), any(), any())).thenThrow(failure);

        assertSame(failure,
            assertThrows(IndexException.class, () -> this.filter.trace(request(new ChatMessage(USER, QUESTION)))));
    }

    @Test
    void withSearchParametersKeepsTheConfigurationAndAppliesTheDefaultLimits() throws Exception
    {
        HybridSearchParameters defaults = new HybridSearchParameters(3, 7, null, 0.4, true);
        when(this.collectionManager.traceHybridSearch(QUESTION, COLLECTIONS, defaults)).thenReturn(
            new HybridSearchTrace(QUESTION, defaults, COLLECTIONS, List.of(), null, null, List.of(), null));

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
        Context chunk = new Context("handbook", "doc", "en", "https://wiki/page", "Install it with apt.", 0.02, null);
        when(this.collectionManager.traceHybridSearch(QUESTION, COLLECTIONS, SEARCHED)).thenReturn(
            new HybridSearchTrace(QUESTION, SEARCHED, COLLECTIONS, List.of(), null, null,
                List.of(new Result(chunk, 1.0 / 61, 1, 1.0 / 61, null, null)), List.of()));
        when(this.collectionManager.hybridSearch(QUESTION, COLLECTIONS, SEARCHED)).thenReturn(List.of(chunk));
        ChatRequestFilter next = mock();
        when(next.process(any())).thenReturn(new ChatCompletionResult(null, null, 0, null, List.of(), null));
        this.filter.setNext(next);
        ChatCompletionRequest request = request(new ChatMessage(USER, "Hello"), new ChatMessage(USER, QUESTION));

        this.filter.process(request);

        ArgumentCaptor<ChatCompletionRequest> passedOn = ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(next).process(passedOn.capture());
        assertEquals(passedOn.getValue().messages(), this.filter.trace(request).messages());
    }

    @Test
    void neighbouringChunksOfAPageAreOneSearchResultAndTheContextOfTheAnswer() throws Exception
    {
        Context first = chunk("doc", 1, "Install it", null);
        Context second = chunk("doc", 2, "it with apt.", new Continuation("", "it".length()));
        Context other = chunk("other", 0, "Or use brew.", null);
        // Ordered by page, then by rank.
        when(this.collectionManager.hybridSearch(QUESTION, COLLECTIONS, SEARCHED))
            .thenReturn(List.of(second, first, other));
        ChatRequestFilter next = mock();
        when(next.process(any())).thenReturn(new ChatCompletionResult(null, null, 0, null,
            List.of(new ChatCompletionChoice(0, new ChatMessage("assistant", "Answer"), null)), null));
        this.filter.setNext(next);

        ChatCompletionResult result = this.filter.process(request(new ChatMessage(USER, QUESTION)));

        ArgumentCaptor<ChatCompletionRequest> passedOn = ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(next).process(passedOn.capture());
        assertEquals(INSTRUCTIONS, passedOn.getValue().messages().get(0));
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

            How do I install zsh?""", passedOn.getValue().messages().get(1).getContent());
        assertEquals(List.of(new Context("handbook", "doc", "en", "url-doc", "Install it with apt.", 0.5, null, 1, 0,
            null), other), result.choices().get(0).message().getContext());
    }

    @Test
    void traceShowsThePagesThePassagesAndWhatTheMaximumLengthLeftOut() throws Exception
    {
        Context first = chunk("doc", 1, "Install it with apt.", null);
        Context other = chunk("other", 0, "Or use brew.", null);
        when(this.collectionManager.traceHybridSearch(QUESTION, COLLECTIONS, SEARCHED)).thenReturn(
            new HybridSearchTrace(QUESTION, SEARCHED, COLLECTIONS, List.of(), null, null,
                List.of(new Result(first, 0.2, 1, 0.2, null, null), new Result(other, 0.1, 2, 0.1, null, null)),
                List.of()));
        // With the default chunk template, the first search result has 118 characters, the second one 112.
        RAGChatRequestFilter limited = this.filter.withMaxSearchResultsLength(120);

        RAGTrace trace = limited.trace(request(new ChatMessage(USER, QUESTION)));

        assertEquals(new SearchResults(120, 118, 5, List.of(
            new Page("handbook", "doc", "url-doc", List.of(new Passage(first, List.of(first), null, Use.USED, 20)),
                List.of()),
            new Page("handbook", "other", "url-other", List.of(new Passage(other, List.of(other), null, Use.LEFT_OUT,
                0)), List.of())), List.of(first)), trace.searchResults());
        assertEquals(120, limited.getMaxSearchResultsLength());
        assertNull(this.filter.getMaxSearchResultsLength());
    }

    private static Context chunk(String document, int index, String content, Continuation continuation)
    {
        return new Context("handbook", document, "en", "url-" + document, content, 0.5, null, index, 0, continuation);
    }
}
