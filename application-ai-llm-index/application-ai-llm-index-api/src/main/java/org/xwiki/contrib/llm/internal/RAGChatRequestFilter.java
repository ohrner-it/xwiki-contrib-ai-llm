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
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import javax.inject.Provider;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.function.FailableConsumer;
import org.apache.commons.lang3.function.FailableSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xwiki.component.manager.ComponentLookupException;
import org.xwiki.component.manager.ComponentManager;
import org.xwiki.contrib.llm.AbstractChatRequestFilter;
import org.xwiki.contrib.llm.CollectionManager;
import org.xwiki.contrib.llm.HybridSearchParameters;
import org.xwiki.contrib.llm.HybridSearchTrace;
import org.xwiki.contrib.llm.IndexException;
import org.xwiki.contrib.llm.internal.SearchResultsRenderer.Rendering;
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
 * A filter that adds context from the given collections to the request.
 *
 * @version $Id$
 * @since 0.3
 */
// The filter connects the search, the search results and both ways of answering a chat request (streaming or not):
// each of them brings its own types.
@SuppressWarnings("checkstyle:ClassFanOutComplexity")
public class RAGChatRequestFilter extends AbstractChatRequestFilter
{
    private static final String KEYWARD_STRING = "{{search_results}}";
    private static final String DEFAULT_CONTEXT_PROMPT = "You are an AI assistant.\n"
        + "Use the following search results to answer the user's question:\n"
        + "<documents>\n"
        + KEYWARD_STRING
        + "\n</documents>\n"
        + "If the information is not relevant, inform the user and rely on your general knowledge to answer.\n"
        + "The answer must be written in the language of the user's question formatted using markdown syntax.\n";
    private static final String DEFAULT_CHUNK_TEMPLATE = """
        <document index="{{index}}">
        <source>{{url}}</source>
        <document_content>
        {{content}}
        </document_content>
        </document>
        """;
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
    private final String contextPrompt;
    private final String chunkTemplate;
    private final Integer maxSearchResultsLength;
    private final WikiReference wikiReference;

    /**
     * Constructor.
     *
     * @param collections the collections to use
     * @param searchParameters the parameters of the search in the collections; the limits count pages whatever the
     *     parameters say, and when neither the semantic nor the keyword search has a limit greater than 0, the limits
     *     are 3 semantic and 7 keyword pages
     * @param contextPrompt the context prompt
     * @param chunkTemplate the template of a search result in the context prompt
     * @param maxSearchResultsLength the maximum length of the search results in the context prompt in characters, or
     *     {@code null} or 0 or less for no maximum
     * @param wiki the wiki where the filter is defined
     * @param componentManager the component manager to get components from
     */
    public RAGChatRequestFilter(List<String> collections,
        HybridSearchParameters searchParameters,
        String contextPrompt,
        String chunkTemplate,
        Integer maxSearchResultsLength,
        WikiReference wiki,
        ComponentManager componentManager) throws ComponentLookupException
    {
        this.collections = collections;
        this.searchParameters = getSearchParameters(searchParameters);
        this.contextPrompt = contextPrompt;
        this.chunkTemplate = StringUtils.isBlank(chunkTemplate) ? DEFAULT_CHUNK_TEMPLATE : chunkTemplate;
        this.maxSearchResultsLength = getMaxSearchResultsLength(maxSearchResultsLength);
        this.wikiReference = wiki;
        this.collectionManager = componentManager.getInstance(CollectionManager.class);
        this.contextProvider = componentManager.getInstance(XWikiContext.TYPE_PROVIDER);
    }

    /**
     * A filter like the given one, with other search parameters and another maximum length of the search results.
     */
    private RAGChatRequestFilter(RAGChatRequestFilter filter, HybridSearchParameters searchParameters,
        Integer maxSearchResultsLength)
    {
        this.collections = filter.collections;
        this.searchParameters = getSearchParameters(searchParameters);
        this.contextPrompt = filter.contextPrompt;
        this.chunkTemplate = filter.chunkTemplate;
        this.maxSearchResultsLength = getMaxSearchResultsLength(maxSearchResultsLength);
        this.wikiReference = filter.wikiReference;
        this.collectionManager = filter.collectionManager;
        this.contextProvider = filter.contextProvider;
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
     * @param searchParameters the parameters of the search in the collections, with the same defaults as in the
     *     constructor
     * @return a filter like this one, but with the given search parameters
     */
    public RAGChatRequestFilter withSearchParameters(HybridSearchParameters searchParameters)
    {
        return new RAGChatRequestFilter(this, searchParameters, this.maxSearchResultsLength);
    }

    /**
     * @param maxSearchResultsLength the maximum length of the search results in characters, or {@code null} or 0 or
     *     less for no maximum
     * @return a filter like this one, but with the given maximum length of the search results
     */
    public RAGChatRequestFilter withMaxSearchResultsLength(Integer maxSearchResultsLength)
    {
        return new RAGChatRequestFilter(this, this.searchParameters, maxSearchResultsLength);
    }

    /**
     * @return the maximum length of the search results in the context prompt in characters, or {@code null} for no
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
     * Describe how the filter handles the given request, without passing the request on: the search in the
     * collections and the messages the request continues with. The search is the one the filter performs for the
     * request, with the same results.
     *
     * @param request the request to trace
     * @return how the filter handles the request
     * @throws IndexException if the search fails; the filter itself goes on without search results then
     */
    public RAGTrace trace(ChatCompletionRequest request) throws IndexException
    {
        String query = getSearchText(request);
        if (query == null) {
            return new RAGTrace(null, null, addContext(request, render(List.of()).text()).messages());
        }
        HybridSearchTrace search =
            inFilterWiki(() -> this.collectionManager.traceHybridSearch(query, this.collections,
                this.searchParameters));
        Rendering rendering = render(search.getContexts());
        return new RAGTrace(search, rendering.searchResults(), addContext(request, rendering.text()).messages());
    }

    @Override
    public void processStreaming(ChatCompletionRequest request,
        FailableConsumer<ChatCompletionChunk, IOException> consumer) throws IOException
    {
        Rendering rendering = render(getSearchResults(request));
        List<Context> searchResults = rendering.searchResults().sent();

        // First, modify the request with additional context as needed
        ChatCompletionRequest modifiedRequest = addContext(request, rendering.text());
        String sources = extractURLsAndformat(searchResults);

        long timestamp = System.currentTimeMillis() / 1000;

        // Set the id to a random UUID
        String id = UUID.randomUUID().toString();

        // Create and send a custom ChatCompletionChunk with the sources
        ChatMessage chatMessage = new ChatMessage("assistant", SOURCES_STRING2 + sources + NL2, searchResults);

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
        Rendering rendering = render(getSearchResults(request));
        List<Context> searchResults = rendering.searchResults().sent();
        ChatCompletionRequest modifiedRequest = addContext(request, rendering.text());
        String llmCurrentMemoryState = formatMessages(modifiedRequest.messages());
        ChatCompletionResult response = super.process(modifiedRequest);
        // Get the message from the response and add the context
        if (!response.choices().isEmpty()) {
            ChatMessage message = response.choices().get(0).message();
            message.setContext(searchResults);
            // Add full memory to the message
            message.setMemory(llmCurrentMemoryState);
            // Add the sources to the content
            message.setContent(SOURCES_STRING2 + extractURLsAndformat(searchResults) + NL2 + message.getContent());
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

    private ChatCompletionRequest addContext(ChatCompletionRequest request, String searchResults)
    {
        String effectivePrompt = StringUtils.isBlank(this.contextPrompt) ? DEFAULT_CONTEXT_PROMPT : this.contextPrompt;
        String updatedContextPrompt;
        
        if (effectivePrompt.contains(KEYWARD_STRING)) {
            updatedContextPrompt = effectivePrompt.replace(KEYWARD_STRING, searchResults);
        } else {
            updatedContextPrompt = effectivePrompt + "\n\nRelevant information:\n" + searchResults;
        }
        
        ChatMessage systemMessage = new ChatMessage("system", updatedContextPrompt);
        List<ChatMessage> messages = new ArrayList<>(request.messages());
        messages.add(0, systemMessage);
    
        return request.but()
            .messages(messages)
            .build();
    }

    /**
     * @param chunks the chunks found, ordered by page
     * @return the search results in the context prompt: the best chunks of each page, the neighbouring ones joined
     */
    private Rendering render(List<Context> chunks)
    {
        return new SearchResultsRenderer(this.chunkTemplate, this.maxSearchResultsLength).renderChunks(chunks);
    }

    private List<Context> getSearchResults(ChatCompletionRequest request)
    {
        String query = getSearchText(request);
        if (query == null) {
            return Collections.emptyList();
        }

        // Perform solr similarity search on the last message
        try {
            return inFilterWiki(() -> this.collectionManager.hybridSearch(query, this.collections,
                this.searchParameters));
        } catch (Exception e) {
            LOGGER.error(ERROR_LOG_FORMAT, SIMILARITY_SEARCH_ERROR_MSG, ExceptionUtils.getRootCauseMessage(e));
            return Collections.emptyList();
        }
    }

    /**
     * @return the text to search for: the content of the last message, or {@code null} when there is no message or
     *     its content is blank
     */
    private static String getSearchText(ChatCompletionRequest request)
    {
        if (request.messages().isEmpty()) {
            return null;
        }
        String content = request.messages().get(request.messages().size() - 1).getContent();
        return StringUtils.isBlank(content) ? null : content;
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
