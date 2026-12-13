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

import org.xwiki.contrib.llm.HybridSearchTrace;
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.stability.Unstable;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * How the RAG filter of a model handles a chat request, see {@link RAGTraceResource}.
 *
 * @param search the search in the collections of the filter for the content of the last message of the request, or
 *     {@code null} when the request has no message or the last message has no text
 * @param searchResults how the chunks found became the search results in the context prompt, or {@code null} when
 *     nothing was searched
 * @param messages the messages of the request after the RAG filter: the messages of the request with the context
 *     prompt and the search results as first message; this is what the model receives, unless other filters follow
 *     the RAG filter
 * @version $Id$
 * @since 1.0.2
 */
@Unstable
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record RAGTrace(HybridSearchTrace search, SearchResults searchResults, List<ChatMessage> messages)
{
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
     * Whether a passage is in the search results of the context prompt.
     */
    public enum Use
    {
        /** The passage is in the search results. */
        USED,

        /**
         * The start of the passage is in the search results: the passage does not fit into their maximum length, and
         * at least {@link SearchResults#minCutLength()} characters are left for it, or no passage fits.
         */
        CUT,

        /**
         * The passage is left out: the search results would be longer than their maximum with it, and fewer than
         * {@link SearchResults#minCutLength()} characters are left for it, or another passage fits.
         */
        LEFT_OUT
    }

    /**
     * The search results in the context prompt: the pages found, with their best chunks joined into passages, each
     * passage one result for the chunk template.
     *
     * @param maxLength the maximum length of the search results in characters, or {@code null} for no maximum
     * @param length the length of the search results in characters, the chunk template included; longer than the
     *     maximum only when the chunk template alone is longer
     * @param maxChunksPerPage the largest number of chunks a page contributes: its best ones
     * @param minCutLength the smallest number of characters left within the maximum length for which a passage that
     *     does not fit is cut instead of left out
     * @param pages the pages found, best first
     * @param sent the passages sent to the model, in the order of the search results, cut ones with their start only;
     *     this is the context the answer of a chat request lists
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SearchResults(Integer maxLength, int length, int maxChunksPerPage, int minCutLength,
        List<Page> pages, List<Context> sent)
    {
    }

    /**
     * A page found by the search.
     *
     * @param collectionId the collection of the page
     * @param documentId the identifier of the page in the collection
     * @param url the URL of the page
     * @param passages the passages of the page made of its best chunks, in the order of the page
     * @param leftOutChunks the chunks of the page left out because the page had more chunks among the results than a
     *     page can contribute, best first
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Page(String collectionId, String documentId, String url, List<Passage> passages,
        List<Context> leftOutChunks)
    {
    }

    /**
     * Neighbouring chunks of a page joined into one text, without the text they share.
     *
     * @param context the passage: the joined text of its chunks, with the score of its best chunk and the position
     *     and the prefix of its first chunk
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
