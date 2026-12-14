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
package org.xwiki.contrib.llm;

import java.util.List;

import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.stability.Unstable;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * How a hybrid search in collections went, step by step, for checking the search configuration: see
 * {@link CollectionManager#traceHybridSearch(String, List, HybridSearchParameters)}. Only results the current user may
 * view are listed; the others are only counted.
 *
 * @param textQuery the text that was searched
 * @param parameters the parameters of the search
 * @param searchedCollections the collections that were searched; none when the text is blank, which is not searched
 * @param skippedCollections the requested collections that were not searched: unknown ones, those the current user
 *     has no access to and those whose rights check could not be set up
 * @param semanticSearch the semantic search, or {@code null} when it was not performed: when its limit is 0 or less,
 *     or when no collection could be searched
 * @param keywordSearch the keyword search, or {@code null} when it was not performed: when its limit is 0 or less, or
 *     when no collection could be searched
 * @param results the results of the hybrid search, best first: the chunks that
 *     {@link CollectionManager#hybridSearch(String, List, HybridSearchParameters)} returns, in the same order; when the
 *     limits count pages, ordered by page (see {@code pages}), then by their own score
 * @param pages when the limits count pages, the pages of the results of both searches, best first; {@code null}
 *     otherwise. A page whose chunks were all merged with chunks of the same content of a better page has no result.
 * @version $Id$
 * @since 1.0.2
 */
@Unstable
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record HybridSearchTrace(String textQuery, HybridSearchParameters parameters, List<String> searchedCollections,
    List<String> skippedCollections, SemanticSearch semanticSearch, KeywordSearch keywordSearch,
    List<Result> results, List<PageResult> pages)
{
    /**
     * Why a result of the semantic or the keyword search is not used.
     */
    public enum LeftOut
    {
        /** The score of the result is below the minimum semantic score. */
        BELOW_MINIMUM_SCORE,

        /** The result is not in one of the best pages of its search, as many as the limit of the search. */
        PAGE_LIMIT
    }

    /**
     * The semantic search of a hybrid search.
     *
     * @param queries the texts that were embedded to search, one for each embedding model of the searched collections
     * @param results the results the current user may view, best first, with their similarity score
     * @param hiddenResults the number of results left out because the current user may not view their document
     * @param candidates the number of results asked from the index: the limit, or more when the limits count pages
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SemanticSearch(List<SemanticQuery> queries, List<Hit> results, int hiddenResults, int candidates)
    {
    }

    /**
     * The text embedded for the semantic search in the collections of one embedding model.
     *
     * @param embeddingModel the identifier of the embedding model
     * @param collections the collections that use this embedding model
     * @param text the text that the embedding model embeds, e.g. with the query prefix of the model
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SemanticQuery(String embeddingModel, List<String> collections, String text)
    {
    }

    /**
     * The keyword search of a hybrid search.
     *
     * @param query the query sent to Solr's extended DisMax parser, empty when no term of the text is left after
     *     removing the stop words; nothing is searched then
     * @param results the results the current user may view, best first, with their BM25 score
     * @param hiddenResults the number of results left out because the current user may not view their document
     * @param candidates the number of results asked from the index: the limit, or more when the limits count pages
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record KeywordSearch(String query, List<Hit> results, int hiddenResults, int candidates)
    {
    }

    /**
     * A result of the semantic or the keyword search.
     *
     * @param context the chunk with the score of the search that found it
     * @param leftOut why the result does not count for the hybrid search, or {@code null} when it counts
     * @param rank the rank of the result in its search, which the reciprocal rank fusion uses: its position among the
     *     distinct contents of the results of the search that count, starting at 1; results with equal content share
     *     the rank of the first of them; {@code null} exactly when {@code leftOut} is set
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Hit(Context context, LeftOut leftOut, Integer rank)
    {
    }

    /**
     * A result of the hybrid search.
     *
     * @param context the chunk, with the score of the search that found it, the semantic search when both counted it
     * @param score the score of the chunk in the reciprocal rank fusion, which orders the results: the sum of the
     *     contributions of its ranks
     * @param semanticRank the rank of the chunk in the semantic search ({@link Hit#rank()}), or {@code null} when no
     *     result of the semantic search with its content counts
     * @param semanticContribution {@code 1 / (60 + semanticRank)}, or {@code null} without semantic rank
     * @param keywordRank the rank of the chunk in the keyword search ({@link Hit#rank()}), or {@code null} when no
     *     result of the keyword search with its content counts
     * @param keywordContribution {@code 1 / (60 + keywordRank)}, or {@code null} without keyword rank
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Result(Context context, double score, Integer semanticRank, Double semanticContribution,
        Integer keywordRank, Double keywordContribution)
    {
    }

    /**
     * A page of the results of a hybrid search whose limits count pages, ranked like a result (see {@link Result}),
     * by its position among the pages of each search: the position of its best chunk that counts.
     *
     * @param collectionId the collection of the page
     * @param documentId the identifier of the page in the collection
     * @param url the URL of the page
     * @param score the score of the page in the reciprocal rank fusion, which orders the pages
     * @param semanticRank the rank of the page among the pages of the results of the semantic search that count,
     *     starting at 1, or {@code null} when none of them is on the page
     * @param semanticContribution {@code 1 / (60 + semanticRank)}, or {@code null} without semantic rank
     * @param keywordRank the rank of the page among the pages of the results of the keyword search that count,
     *     starting at 1, or {@code null} when none of them is on the page
     * @param keywordContribution {@code 1 / (60 + keywordRank)}, or {@code null} without keyword rank
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record PageResult(String collectionId, String documentId, String url, double score, Integer semanticRank,
        Double semanticContribution, Integer keywordRank, Double keywordContribution)
    {
    }

    /**
     * @return the chunks of the results, best first
     */
    @JsonIgnore
    public List<Context> getContexts()
    {
        return this.results.stream().map(Result::context).toList();
    }
}
