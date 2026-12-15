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
package org.xwiki.contrib.llm.rest;

import java.util.List;

import org.xwiki.contrib.llm.QuestionsSearchTrace;
import org.xwiki.contrib.llm.SearchQuestion;
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.stability.Unstable;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * How the RAG filter of a model handles a chat request, see {@link RAGTraceResource}.
 *
 * @param rewriting how the model rewrote the last message of the request into search questions, or {@code null} when
 *     the rewriting of questions is off or the last message is not a user message with text
 * @param search the search in the collections of the filter: for the questions of the rewriting, or for the content of
 *     the last message of the request without rewriting or when it failed; {@code null} when nothing was searched,
 *     because the last message is not a user message with text or the rewriting found nothing to search for
 * @param searchResults how the chunks found became the search results sent with the question, or {@code null} when
 *     nothing was searched
 * @param messages the messages of the request after the RAG filter: the context prompt as first message, merged with
 *     the system message of the request when it starts with one, then the messages of the request, the last one
 *     starting with the search results when something was searched; this is what the model receives, unless other
 *     filters follow the RAG filter
 * @version $Id$
 * @since 1.0.2
 */
@Unstable
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record RAGTrace(Rewriting rewriting, QuestionsSearchTrace search, SearchResults searchResults,
    List<ChatMessage> messages)
{
    /**
     * How the model rewrote the last message of a request into the questions to search for.
     *
     * @param search the decision of the model whether the message needs a search, {@code null} when the rewriting
     *     failed
     * @param questions the questions to search for, at most 3, none when the model decided that the message needs no
     *     search; {@code null} when the rewriting failed or the model decided to search but wrote no question, the
     *     last message is then searched as it is
     * @param droppedQuestions the number of questions of the model beyond the first 3, which are not searched
     * @param failure why the rewriting failed, or {@code null} when it did not fail
     * @param failureDetail what failed, e.g. the error of the AI server or the part of the answer that is not valid,
     *     or {@code null}
     * @param answer the answer of the model, or {@code null} when there is none
     * @param durationMillis the time the call to the model and the reading of its answer took, in milliseconds
     * @param messages the messages sent to the model: the rewriting instruction as system message, then the
     *     last messages of the conversation, the earlier answers without the sources before them and, when they are
     *     long, cut to their start; {@code null} when no model could be asked
     * @param reasoningEffort the reasoning effort of the rewriting request, which replaces the one of the model, or
     *     {@code null} for the one of the model
     * @param firstLook the first answer, when the model decided in it that the message needs no search: the
     *     identical request was then sent a second time, and the other fields are those of the second answer, which
     *     decides; {@code null} when the first answer is the only one
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Rewriting(Boolean search, List<SearchQuestion> questions, int droppedQuestions, Failure failure,
        String failureDetail, String answer, long durationMillis, List<ChatMessage> messages, String reasoningEffort,
        Rewriting firstLook)
    {
        /**
         * Why the rewriting failed.
         */
        public enum Failure
        {
            /** No model to call: the model is not running, or the current user may not use it. */
            MODEL_UNAVAILABLE,
            /** The call to the model failed, e.g. because the AI server refused the request. */
            MODEL_ERROR,
            /** The model gave no answer, or an empty one. */
            NO_ANSWER,
            /** The answer is not a JSON object, or has other text around it. */
            INVALID_JSON,
            /** The JSON object of the answer does not have the structure of the questions. */
            INVALID_RESULT
        }
    }

    /**
     * Why a passage of a page is not joined to the passage before it, although their chunks are neighbours.
     */
    public enum Separation
    {
        /** One of the chunks was indexed before the joining of chunks was possible: index the collection again. */
        NOT_INDEXED_FOR_JOINING,

        /** The chunking method did not record that the chunk continues the chunk before it. */
        NOT_CONTINUED,

        /** The chunks have different prefixes, such as the headings of different sections. */
        DIFFERENT_PREFIX
    }

    /**
     * Whether a passage is in the search results sent with the question.
     */
    public enum Use
    {
        /** The passage is in the search results. */
        USED,

        /**
         * The start of the passage is in the search results: the passage does not fit into their maximum length, and
         * at least {@link SearchResults#minCutLength()} characters are left for it, or nothing fits, neither a
         * passage nor the notice of {@link Page#inConversation()}. Never that notice.
         */
        CUT,

        /**
         * The passage is left out: the search results would be longer than their maximum with it, and fewer than
         * {@link SearchResults#minCutLength()} characters are left for it, or another passage or a notice fits. The
         * notice of {@link Page#inConversation()} is left out whenever it does not fit.
         */
        LEFT_OUT
    }

    /**
     * The search results sent with the question: the pages found, with their best chunks joined into passages, each
     * passage one result for the chunk template.
     *
     * @param maxLength the maximum length of the search results in characters, or {@code null} for no maximum
     * @param length the length of the search results in characters, the chunk template included; longer than the
     *     maximum only when the chunk template alone is longer
     * @param maxChunksPerPage the largest number of chunks a page contributes: its best ones
     * @param minCutLength the smallest number of characters left within the maximum length for which a passage that
     *     does not fit is cut instead of left out
     * @param pages the pages found, best first
     * @param sent the passages sent to the model, in the order of the search results, cut ones with their start only,
     *     and the notices that the conversation already contains passages of a page (see
     *     {@link Page#inConversation()}); this is the context the answer of a chat request lists
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SearchResults(Integer maxLength, int length, int maxChunksPerPage, int minCutLength,
        List<Page> pages, List<Context> sent)
    {
    }

    /**
     * A page found by the search.
     * <p>
     * The same content found on several pages, such as a text included in several pages, is used at most once: by
     * the first of these pages, in the order of the pages, that has it among its best chunks or among its chunks
     * already in the conversation. A later page neither spends one of its best chunks on it nor lists it as left out
     * or in the conversation, and the same content beyond the best chunks of one page can still be used by a later
     * page that has room for it. A page whose chunks are all used by pages before it is not listed. When the maximum
     * length of the search results leaves out the passage that uses the content, no other page stands in.
     *
     * @param collectionId the collection of the page
     * @param documentId the identifier of the page in the collection
     * @param url the URL of the page
     * @param passages the passages of the page made of its best chunks, in the order of the page
     * @param leftOutChunks the chunks of the page beyond its best ones, left out because the page had more chunks
     *     among the results than a page can contribute, best first; a page after it can still use them. Chunks whose
     *     content a page before it uses and chunks already in the conversation (see {@code inConversation}) neither
     *     take the place of a best chunk nor are listed here
     * @param inConversation when the search results are kept in the conversation and the documents of earlier messages
     *     already contain chunks of the page: the notice sent instead of these chunks, which tells the model that they
     *     are in an earlier message; its context has the notice as content, the page and the score of the best of
     *     these chunks, its chunks are these chunks in the order of the page, not necessarily neighbours, and not
     *     joined; {@code null} when the page has no such chunks
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Page(String collectionId, String documentId, String url, List<Passage> passages,
        List<Context> leftOutChunks, Passage inConversation)
    {
    }

    /**
     * Neighbouring chunks of a page joined into one text, without the text they share. Also the notice of
     * {@link Page#inConversation()}, see there.
     *
     * @param context the passage: the joined text of its chunks, with the score of its best chunk and the position
     *     and the prefix of its first chunk; in the text, the {@code <} of a tag of {@code documents} or of an element
     *     of the chunk template is replaced by {@code &lt;}, so that the page cannot change the structure of the
     *     search results
     * @param chunks the chunks of the passage, in the order of the page
     * @param separation why the passage is not joined to the passage before it in the page although their chunks are
     *     neighbours, or {@code null} when they are not neighbours
     * @param use whether the passage is in the search results
     * @param sentLength the number of characters of the passage in the search results
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Passage(Context context, List<Context> chunks, Separation separation, Use use, int sentLength)
    {
    }
}
