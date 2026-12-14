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
import java.util.List;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.commons.lang3.function.FailableFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xwiki.contrib.llm.IndexException;
import org.xwiki.contrib.llm.QuestionsSearchTrace;
import org.xwiki.contrib.llm.SearchQuestion;
import org.xwiki.contrib.llm.internal.SearchResultsRenderer.Rendering;
import org.xwiki.contrib.llm.openai.ChatCompletionRequest;
import org.xwiki.contrib.llm.openai.ChatCompletionResult;
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.contrib.llm.rest.RAGTrace.Rewriting;

/**
 * Prepares the messages of a chat request with the context of the context search: the question of the request,
 * rewritten into search questions when the rewriting is on, the search for these questions, and the search results
 * with the question. The chat and the trace of a request take this same path. When the search results are kept in the
 * conversation, the model gets the earlier questions as XWiki sent them, which the client gives back
 * ({@link RAGPromptMessages#withSentUserMessages(List)}), the preparation gives the question as sent, for the client to
 * give back, and the search results leave out what the documents of earlier messages contain (see
 * {@link SearchResultsRenderer}). The rewriting of the question reads the questions as typed (see
 * {@link QuestionRewriter}).
 *
 * @version $Id$
 * @since 1.0.2
 */
final class ContextSearch
{
    private static final String NO_MODEL = "No model follows the filter.";

    private static final Logger LOGGER = LoggerFactory.getLogger(ContextSearch.class);

    private final RAGPromptMessages promptMessages;

    private final String chunkTemplate;

    private final Integer maxSearchResultsLength;

    private final QuestionRewriter rewriter;

    private final boolean rewriteQuestions;

    private final String unavailableModel;

    private final boolean keepSearchResults;

    /**
     * How a request was prepared.
     *
     * @param rewriting how the question was rewritten into search questions, or {@code null} when it was not
     * @param search the search for the questions, or {@code null} when nothing was searched or the search failed
     * @param rendering the search results sent with the question, or {@code null} when nothing was searched
     * @param messages the messages for the model
     * @param sentUserMessage the last message of the messages for the model, when the search results are kept in the
     *     conversation and the request ends with a question, otherwise {@code null}
     */
    record Preparation(Rewriting rewriting, QuestionsSearchTrace search, Rendering rendering,
        List<ChatMessage> messages, String sentUserMessage)
    {
        /**
         * @return the search results sent to the model, none when nothing was searched
         */
        List<Context> sent()
        {
            return this.rendering == null ? List.of() : this.rendering.searchResults().sent();
        }

        /**
         * @return the URLs of the search results sent to the model, each once, in their order, each followed by a
         *     space and a line break
         */
        String sources()
        {
            StringBuilder sources = new StringBuilder();
            sent().stream().map(Context::url).distinct().forEach(url -> sources.append(String.format("%s %n", url)));
            return sources.toString();
        }
    }

    /**
     * A context search without maximum length of the search results and without rewriting of questions.
     *
     * @param contextPrompt the context prompt, see {@link RAGPromptMessages#RAGPromptMessages(String, boolean)}
     * @param chunkTemplate the template of a search result; blank for the default template
     * @param rewritingReasoningEffort the reasoning effort of the rewriting of questions, or {@code null} for the one
     *     of the model
     * @param rewritingInstruction the rewriting instruction; blank or {@code null} for the default one
     * @param keepSearchResults whether the search results are kept in the conversation: the client gives back the
     *     earlier questions as XWiki sent them, with their documents
     */
    ContextSearch(String contextPrompt, String chunkTemplate, String rewritingReasoningEffort,
        String rewritingInstruction, boolean keepSearchResults)
    {
        this(new RAGPromptMessages(contextPrompt, keepSearchResults), chunkTemplate, null,
            new QuestionRewriter(rewritingReasoningEffort, rewritingInstruction), false, null, keepSearchResults);
    }

    private ContextSearch(RAGPromptMessages promptMessages, String chunkTemplate, Integer maxSearchResultsLength,
        QuestionRewriter rewriter, boolean rewriteQuestions, String unavailableModel, boolean keepSearchResults)
    {
        this.promptMessages = promptMessages;
        this.chunkTemplate = chunkTemplate;
        this.maxSearchResultsLength = maxSearchResultsLength;
        this.rewriter = rewriter;
        this.rewriteQuestions = rewriteQuestions;
        this.unavailableModel = unavailableModel;
        this.keepSearchResults = keepSearchResults;
    }

    /**
     * @param maxLength the maximum length of the search results in characters, or {@code null} for no maximum
     * @param rewrite whether the model rewrites the question into search questions
     * @param unavailable why there is no model to rewrite questions, or {@code null} when there is one
     * @return a context search like this one, with the given settings; it shares the rewriter of this one, so that
     *     the failures of both are logged as one's
     */
    ContextSearch with(Integer maxLength, boolean rewrite, String unavailable)
    {
        return new ContextSearch(this.promptMessages, this.chunkTemplate, maxLength, this.rewriter, rewrite,
            unavailable, this.keepSearchResults);
    }

    /**
     * @param instruction the rewriting instruction; blank or {@code null} for the default one
     * @return a context search like this one, with the given rewriting instruction; it shares the logging of failures
     *     of the rewriting with this one (see {@link QuestionRewriter})
     */
    ContextSearch withRewritingInstruction(String instruction)
    {
        return new ContextSearch(this.promptMessages, this.chunkTemplate, this.maxSearchResultsLength,
            this.rewriter.withInstruction(instruction), this.rewriteQuestions, this.unavailableModel,
            this.keepSearchResults);
    }

    /**
     * @param request the request of the client, which is not modified
     * @param model the model that rewrites the question into search questions, without streaming, or {@code null}
     *     when there is none; when the rewriting fails or the model decides to search without giving a question, the
     *     question is searched as it is. When there is a reason why there is no model (see
     *     {@link #with(Integer, boolean, String)}), the model is not used.
     * @param search searches for questions; {@code null} when the search failed and the failure was handled: the
     *     model is then told that nothing was found
     * @param <E> the exception of a failed search
     * @return the request prepared: when its last message is a user message with text and there is something to
     *     search for, with the search results in front of the question, otherwise with the instructions only
     * @throws E when the search fails
     */
    <E extends Exception> Preparation prepare(ChatCompletionRequest request,
        FailableFunction<ChatCompletionRequest, ChatCompletionResult, IOException> model,
        FailableFunction<List<SearchQuestion>, QuestionsSearchTrace, E> search) throws E
    {
        List<ChatMessage> conversation = this.keepSearchResults
            ? RAGPromptMessages.withSentUserMessages(request.messages()) : request.messages();
        List<ChatMessage> messages = this.promptMessages.withInstructions(conversation);
        String question = RAGPromptMessages.getQuestion(request.messages());
        if (question == null) {
            return new Preparation(null, null, null, messages, null);
        }
        Rewriting rewriting = rewrite(request, model);
        List<SearchQuestion> questions = rewriting == null || rewriting.questions() == null
            ? List.of(SearchQuestion.of(question)) : rewriting.questions();
        if (questions.isEmpty()) {
            // The message needs no search: no documents, not even the note that nothing was found.
            return new Preparation(rewriting, null, null, messages, sentUserMessage(messages));
        }
        QuestionsSearchTrace found = search.apply(questions);
        // The search results the model already has: the chunks they contain are not sent again.
        List<String> earlierDocuments =
            this.keepSearchResults ? RAGPromptMessages.getEarlierDocuments(conversation) : List.of();
        Rendering rendering = new SearchResultsRenderer(this.chunkTemplate, this.maxSearchResultsLength)
            .renderChunks(found == null ? List.of() : found.results(), earlierDocuments);
        List<ChatMessage> withSearchResults = RAGPromptMessages.withSearchResults(messages, rendering.text());
        return new Preparation(rewriting, found, rendering, withSearchResults, sentUserMessage(withSearchResults));
    }

    /**
     * @param messages the messages for the model, ending with the question
     * @return the content of the last message when the search results are kept in the conversation, otherwise
     *     {@code null}
     */
    private String sentUserMessage(List<ChatMessage> messages)
    {
        return this.keepSearchResults ? messages.get(messages.size() - 1).getContent() : null;
    }

    /**
     * Prepares a request as {@link #prepare(ChatCompletionRequest, FailableFunction, FailableFunction)} does, telling
     * the model that nothing was found when the search fails, and logging the failure.
     *
     * @param request the request of the client, which is not modified
     * @param model the model that rewrites the question, see
     *     {@link #prepare(ChatCompletionRequest, FailableFunction, FailableFunction)}
     * @param search searches for questions
     * @return the request prepared
     */
    Preparation prepareLoggingFailedSearch(ChatCompletionRequest request,
        FailableFunction<ChatCompletionRequest, ChatCompletionResult, IOException> model,
        FailableFunction<List<SearchQuestion>, QuestionsSearchTrace, IndexException> search)
    {
        return prepare(request, model, questions -> {
            try {
                return search.apply(questions);
            } catch (Exception e) {
                LOGGER.error("There was an error during similarity search: {}", ExceptionUtils.getRootCauseMessage(e));
                return null;
            }
        });
    }

    /**
     * @return the search questions of the request, or {@code null} when the rewriting is off
     */
    private Rewriting rewrite(ChatCompletionRequest request,
        FailableFunction<ChatCompletionRequest, ChatCompletionResult, IOException> model)
    {
        if (!this.rewriteQuestions) {
            return null;
        }
        if (this.unavailableModel != null || model == null) {
            return this.rewriter.unavailable(request,
                this.unavailableModel != null ? this.unavailableModel : NO_MODEL);
        }
        return this.rewriter.rewrite(request, model);
    }
}
