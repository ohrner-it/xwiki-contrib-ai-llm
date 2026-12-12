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
import java.util.List;
import java.util.UUID;

import javax.inject.Provider;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.commons.lang3.function.FailableConsumer;
import org.apache.commons.lang3.function.FailableSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xwiki.component.manager.ComponentLookupException;
import org.xwiki.component.manager.ComponentManager;
import org.xwiki.contrib.llm.AbstractChatRequestFilter;
import org.xwiki.contrib.llm.CollectionManager;
import org.xwiki.contrib.llm.HybridSearchParameters;
import org.xwiki.contrib.llm.IndexException;
import org.xwiki.contrib.llm.internal.ContextSearch.Preparation;
import org.xwiki.contrib.llm.openai.ChatCompletionChunk;
import org.xwiki.contrib.llm.openai.ChatCompletionChunkChoice;
import org.xwiki.contrib.llm.openai.ChatCompletionRequest;
import org.xwiki.contrib.llm.openai.ChatCompletionResult;
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.contrib.llm.rest.RAGTrace;
import org.xwiki.model.reference.WikiReference;

import com.xpn.xwiki.XWikiContext;

/**
 * A filter that adds context from the given collections to the request: the context prompt as system message at the
 * start of the request, merged with the system message of the client when the request starts with one (a first
 * message of another role, such as {@code developer}, is not merged), and the search results for the last message,
 * when it is a user message with text, at the start of that message. See {@link RAGPromptMessages}.
 * <p>
 * With the rewriting of questions on, the model the filter passes requests on to first rewrites the last message into
 * search questions (see {@link QuestionRewriter}), which are searched instead of the message; when the message needs no
 * search, the request gets no search results. The rewriting is a request of its own, without streaming, before the
 * answer.
 *
 * @version $Id$
 * @since 0.3
 */
public class RAGChatRequestFilter extends AbstractChatRequestFilter
{
    private static final String SOURCE_STRING = "%s %n";
    private static final String SIMILARITY_SEARCH_ERROR_MSG = "There was an error during similarity search";
    private static final String ERROR_LOG_FORMAT = "{}: {}";
    private static final String NL = "\n";
    private static final String NL2 = "\n\n";
    private static final String SOURCES_STRING2 = "Sources: ";

    private static final Logger LOGGER = LoggerFactory.getLogger(RAGChatRequestFilter.class);

    private final List<String> collections;
    private final CollectionManager collectionManager;
    private final Provider<XWikiContext> contextProvider;
    private final HybridSearchParameters searchParameters;
    private final Integer maxSearchResultsLength;
    private final WikiReference wikiReference;
    private final boolean rewriteQuestions;
    private final String unavailableModel;
    private final ContextSearch contextSearch;

    /**
     * Constructor.
     *
     * @param collections the collections to use
     * @param searchParameters the parameters of the search in the collections; the limits count pages whatever the
     *     parameters say, and when neither the semantic nor the keyword search has a limit greater than 0, the limits
     *     are 3 semantic and 7 keyword pages
     * @param contextPrompt the context prompt: the instructions for the model, where {@code {{search_results}}}
     *     stands for a reference to the search results in the user message, appended without it; blank for the
     *     default context prompt
     * @param chunkTemplate the template of a search result; blank for the default template
     * @param maxSearchResultsLength the maximum length of the search results in characters, or
     *     {@code null} or 0 or less for no maximum
     * @param rewriteQuestions whether the model rewrites the last message into search questions before the search
     * @param wiki the wiki where the filter is defined
     * @param componentManager the component manager to get components from
     */
    // One parameter for each property of the configuration object of the filter.
    @SuppressWarnings("checkstyle:ParameterNumber")
    public RAGChatRequestFilter(List<String> collections,
        HybridSearchParameters searchParameters,
        String contextPrompt,
        String chunkTemplate,
        Integer maxSearchResultsLength,
        boolean rewriteQuestions,
        WikiReference wiki,
        ComponentManager componentManager) throws ComponentLookupException
    {
        this.collections = collections;
        this.searchParameters = getSearchParameters(searchParameters);
        this.maxSearchResultsLength = getMaxSearchResultsLength(maxSearchResultsLength);
        this.rewriteQuestions = rewriteQuestions;
        this.unavailableModel = null;
        this.wikiReference = wiki;
        this.collectionManager = componentManager.getInstance(CollectionManager.class);
        this.contextProvider = componentManager.getInstance(XWikiContext.TYPE_PROVIDER);
        this.contextSearch = new ContextSearch(contextPrompt, chunkTemplate)
            .with(this.maxSearchResultsLength, rewriteQuestions, null);
    }

    /**
     * A filter like the given one, with other search parameters, another maximum length of the search results and
     * another setting of the rewriting, passing requests on to the same filter or model.
     *
     * @param unavailableModel why there is no model to rewrite questions, or {@code null}
     */
    private RAGChatRequestFilter(RAGChatRequestFilter filter, HybridSearchParameters searchParameters,
        Integer maxSearchResultsLength, boolean rewriteQuestions, String unavailableModel)
    {
        this.collections = filter.collections;
        this.searchParameters = getSearchParameters(searchParameters);
        this.maxSearchResultsLength = getMaxSearchResultsLength(maxSearchResultsLength);
        this.rewriteQuestions = rewriteQuestions;
        this.unavailableModel = unavailableModel;
        this.wikiReference = filter.wikiReference;
        this.collectionManager = filter.collectionManager;
        this.contextProvider = filter.contextProvider;
        this.contextSearch =
            filter.contextSearch.with(this.maxSearchResultsLength, rewriteQuestions, unavailableModel);
        setNext(filter.getNext());
    }

    /**
     * @return the parameters of the search of the filter: the context of a model is made of pages, so the limits
     *     always count pages, also for a trace with other search parameters, so that it searches like the chat;
     *     without positive limits, the limits are 3 semantic and 7 keyword pages
     */
    private static HybridSearchParameters getSearchParameters(HybridSearchParameters searchParameters)
    {
        boolean withoutLimits =
            searchParameters.limitSemanticSimilarity() <= 0 && searchParameters.limitKeywordSearch() <= 0;
        return new HybridSearchParameters(withoutLimits ? 3 : searchParameters.limitSemanticSimilarity(),
            withoutLimits ? 7 : searchParameters.limitKeywordSearch(), searchParameters.locale(),
            searchParameters.minSemanticScore(), true);
    }

    private static Integer getMaxSearchResultsLength(Integer maxSearchResultsLength)
    {
        return maxSearchResultsLength != null && maxSearchResultsLength > 0 ? maxSearchResultsLength : null;
    }

    /**
     * @return the context prompt of a filter whose context prompt is blank
     * @since 1.0.2
     */
    public static String getDefaultContextPrompt()
    {
        return RAGPromptMessages.DEFAULT_CONTEXT_PROMPT;
    }

    /**
     * @return the chunk template of a filter whose chunk template is blank
     * @since 1.0.2
     */
    public static String getDefaultChunkTemplate()
    {
        return SearchResultsRenderer.DEFAULT_CHUNK_TEMPLATE;
    }

    /**
     * @param searchParameters the parameters of the search in the collections, with the same defaults as in the
     *     constructor
     * @return a filter like this one, but with the given search parameters
     */
    public RAGChatRequestFilter withSearchParameters(HybridSearchParameters searchParameters)
    {
        return new RAGChatRequestFilter(this, searchParameters, this.maxSearchResultsLength, this.rewriteQuestions,
            this.unavailableModel);
    }

    /**
     * @param maxSearchResultsLength the maximum length of the search results in characters, or {@code null} or 0 or
     *     less for no maximum
     * @return a filter like this one, but with the given maximum length of the search results
     */
    public RAGChatRequestFilter withMaxSearchResultsLength(Integer maxSearchResultsLength)
    {
        return new RAGChatRequestFilter(this, this.searchParameters, maxSearchResultsLength, this.rewriteQuestions,
            this.unavailableModel);
    }

    /**
     * @param rewriteQuestions whether the model rewrites the last message into search questions before the search
     * @return a filter like this one, but with the given setting of the rewriting
     * @since 1.0.2
     */
    public RAGChatRequestFilter withQuestionRewriting(boolean rewriteQuestions)
    {
        return new RAGChatRequestFilter(this, this.searchParameters, this.maxSearchResultsLength, rewriteQuestions,
            this.unavailableModel);
    }

    /**
     * For a filter that is not part of a running model, such as one built from the page of a model whose model is
     * not running: its rewriting of questions fails for the given reason, and the last message is searched.
     *
     * @param reason why there is no model to rewrite questions, e.g. that the current user may not use it
     * @return a filter like this one, without a model to rewrite questions
     * @since 1.0.2
     */
    public RAGChatRequestFilter withUnavailableModel(String reason)
    {
        return new RAGChatRequestFilter(this, this.searchParameters, this.maxSearchResultsLength,
            this.rewriteQuestions, reason);
    }

    /**
     * @return whether the model rewrites the last message into search questions before the search
     * @since 1.0.2
     */
    public boolean rewritesQuestions()
    {
        return this.rewriteQuestions;
    }

    /**
     * @return the maximum length of the search results in characters, or {@code null} for no
     *     maximum
     */
    public Integer getMaxSearchResultsLength()
    {
        return this.maxSearchResultsLength;
    }

    /**
     * @return the collections the filter searches in
     */
    public List<String> getCollections()
    {
        return this.collections;
    }

    /**
     * @return the parameters of the search in the collections, with the defaults applied
     */
    public HybridSearchParameters getSearchParameters()
    {
        return this.searchParameters;
    }

    /**
     * Describe how the filter handles the given request, without passing the request on: the rewriting of the
     * question, the search in the collections and the messages the request continues with. The search is the one the
     * filter performs for the request, with the same results; the rewriting asks the model again, which may answer
     * otherwise.
     *
     * @param request the request to trace
     * @return how the filter handles the request
     * @throws IndexException if the search fails; the filter itself goes on without search results then
     */
    public RAGTrace trace(ChatCompletionRequest request) throws IndexException
    {
        Preparation preparation = this.contextSearch.prepare(request, getNext() == null ? null : super::process,
            questions -> inFilterWiki(() -> this.collectionManager.searchQuestions(questions, this.collections,
                this.searchParameters)));
        return new RAGTrace(preparation.rewriting(), preparation.search(),
            preparation.rendering() == null ? null : preparation.rendering().searchResults(), preparation.messages());
    }

    @Override
    public void processStreaming(ChatCompletionRequest request,
        FailableConsumer<ChatCompletionChunk, IOException> consumer) throws IOException
    {
        Preparation preparation = prepare(request);
        List<Context> searchResults = preparation.sent();

        // First, modify the request with additional context as needed
        ChatCompletionRequest modifiedRequest = request.but().messages(preparation.messages()).build();
        String sources = extractURLsAndformat(searchResults);

        long timestamp = System.currentTimeMillis() / 1000;

        // Set the id to a random UUID
        String id = UUID.randomUUID().toString();

        // Create and send a custom ChatCompletionChunk with the sources; its text would be part of an answer the
        // client asked to have a format.
        String sourcesText = request.responseFormat() == null ? SOURCES_STRING2 + sources + NL2 : "";
        ChatMessage chatMessage = new ChatMessage("assistant", sourcesText, searchResults);

        ChatCompletionChunkChoice choice = new ChatCompletionChunkChoice(0, chatMessage, null);
        ChatCompletionChunk sourcesResponse = new ChatCompletionChunk(id, timestamp, request.model(), List.of(choice));
        String llmCurrentMemoryState = formatMessages(modifiedRequest.messages());
        chatMessage.setMemory(llmCurrentMemoryState);
        consumer.accept(sourcesResponse);
        // Wrap the consumer to add the same timestamp and id to all responses
        FailableConsumer<ChatCompletionChunk, IOException> wrappedConsumer = response -> {
            ChatCompletionChunk wrappedResponse = new ChatCompletionChunk(id, timestamp, response.model(),
                response.choices());
            consumer.accept(wrappedResponse);
        };

        // Now, use the super implementation with the modified request
        super.processStreaming(modifiedRequest, wrappedConsumer);
    }

    @Override
    public ChatCompletionResult process(ChatCompletionRequest request) throws IOException
    {
        Preparation preparation = prepare(request);
        List<Context> searchResults = preparation.sent();
        ChatCompletionRequest modifiedRequest = request.but().messages(preparation.messages()).build();
        String llmCurrentMemoryState = formatMessages(modifiedRequest.messages());
        ChatCompletionResult response = super.process(modifiedRequest);
        // Get the message from the response and add the context
        if (!response.choices().isEmpty()) {
            ChatMessage message = response.choices().get(0).message();
            message.setContext(searchResults);
            // Add full memory to the message
            message.setMemory(llmCurrentMemoryState);
            // Add the sources to the content, unless the client asked the answer to have a format, which they would
            // break.
            if (request.responseFormat() == null) {
                message.setContent(SOURCES_STRING2 + extractURLsAndformat(searchResults) + NL2
                    + message.getContent());
            }
        }
        return response;
    }

    private String formatMessages(List<ChatMessage> messages)
    {
        StringBuilder sb = new StringBuilder();
        for (ChatMessage message : messages) {
            sb.append("Role: ").append(message.getRole()).append(NL);
            sb.append("Content: ").append(message.getContent()).append(NL2);
        }
        return sb.toString();
    }

    /**
     * Prepares the request for the chat: a failed search is logged, and the model is told that nothing was found.
     */
    private Preparation prepare(ChatCompletionRequest request)
    {
        return this.contextSearch.prepare(request, getNext() == null ? null : super::process, questions -> {
            try {
                return inFilterWiki(() -> this.collectionManager.searchQuestions(questions, this.collections,
                    this.searchParameters));
            } catch (Exception e) {
                LOGGER.error(ERROR_LOG_FORMAT, SIMILARITY_SEARCH_ERROR_MSG, ExceptionUtils.getRootCauseMessage(e));
                return null;
            }
        });
    }

    /**
     * Searches in the wiki where the filter is defined, which is the wiki of its collections.
     */
    private <T> T inFilterWiki(FailableSupplier<T, IndexException> search) throws IndexException
    {
        XWikiContext context = this.contextProvider.get();
        String currentWiki = context.getWikiId();
        try {
            context.setWikiId(this.wikiReference.getName());
            return search.get();
        } finally {
            context.setWikiId(currentWiki);
        }
    }

    private String extractURLsAndformat(List<Context> searchResults)
    {
        StringBuilder sourcesBuilder = new StringBuilder();
        List<String> addedUrls = new ArrayList<>();

        for (Context result : searchResults) {
            String sourceURL = result.url();

            // Check if URL has already been added
            if (!addedUrls.contains(sourceURL)) {
                sourcesBuilder.append(String.format(SOURCE_STRING, sourceURL));
                addedUrls.add(sourceURL);
            }
        }

        return sourcesBuilder.toString();
    }
}
