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

import org.apache.commons.lang3.function.FailableFunction;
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
 * with the question. The chat and the trace of a request take this same path.
 *
 * @version $Id$
 * @since 1.0.2
 */
final class ContextSearch
{
    private static final String NO_MODEL = "No model follows the filter.";

    private final RAGPromptMessages promptMessages;

    private final String chunkTemplate;

    private final Integer maxSearchResultsLength;

    private final QuestionRewriter rewriter;

    private final boolean rewriteQuestions;

    private final String unavailableModel;

    /**
     * How a request was prepared.
     *
     * @param rewriting how the question was rewritten into search questions, or {@code null} when it was not
     * @param search the search for the questions, or {@code null} when nothing was searched or the search failed
     * @param rendering the search results sent with the question, or {@code null} when nothing was searched
     * @param messages the messages for the model
     */
    record Preparation(Rewriting rewriting, QuestionsSearchTrace search, Rendering rendering,
        List<ChatMessage> messages)
    {
        /**
         * @return the search results sent to the model, none when nothing was searched
         */
        List<Context> sent()
        {
            return this.rendering == null ? List.of() : this.rendering.searchResults().sent();
        }
    }

    /**
     * A context search without maximum length of the search results and without rewriting of questions.
     *
     * @param contextPrompt the context prompt, see {@link RAGPromptMessages#RAGPromptMessages(String)}
     * @param chunkTemplate the template of a search result; blank for the default template
     */
    ContextSearch(String contextPrompt, String chunkTemplate)
    {
        this(new RAGPromptMessages(contextPrompt), chunkTemplate);
    }

    private ContextSearch(RAGPromptMessages promptMessages, String chunkTemplate)
    {
        this(promptMessages, chunkTemplate, null, new QuestionRewriter(promptMessages), false, null);
    }

    private ContextSearch(RAGPromptMessages promptMessages, String chunkTemplate, Integer maxSearchResultsLength,
        QuestionRewriter rewriter, boolean rewriteQuestions, String unavailableModel)
    {
        this.promptMessages = promptMessages;
        this.chunkTemplate = chunkTemplate;
        this.maxSearchResultsLength = maxSearchResultsLength;
        this.rewriter = rewriter;
        this.rewriteQuestions = rewriteQuestions;
        this.unavailableModel = unavailableModel;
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
            unavailable);
    }

    /**
     * @param request the request of the client, which is not modified
     * @param model the model that rewrites the question into search questions, without streaming, or {@code null}
     *     when there is none; when the rewriting fails, the question is searched as it is. When there is a reason
     *     why there is no model (see {@link #with(Integer, boolean, String)}), the model is not used.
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
        List<ChatMessage> messages = this.promptMessages.withInstructions(request.messages());
        String question = RAGPromptMessages.getQuestion(request.messages());
        if (question == null) {
            return new Preparation(null, null, null, messages);
        }
        Rewriting rewriting = rewrite(request, model);
        List<SearchQuestion> questions = rewriting == null || rewriting.questions() == null
            ? List.of(SearchQuestion.of(question)) : rewriting.questions();
        if (questions.isEmpty()) {
            // The message needs no search: no documents, not even the note that nothing was found.
            return new Preparation(rewriting, null, null, messages);
        }
        QuestionsSearchTrace found = search.apply(questions);
        Rendering rendering = new SearchResultsRenderer(this.chunkTemplate, this.maxSearchResultsLength)
            .renderChunks(found == null ? List.of() : found.results());
        return new Preparation(rewriting, found, rendering,
            RAGPromptMessages.withSearchResults(messages, rendering.text()));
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
