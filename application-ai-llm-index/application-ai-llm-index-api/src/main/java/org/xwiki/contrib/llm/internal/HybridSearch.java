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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.apache.solr.client.solrj.SolrServerException;
import org.xwiki.contrib.llm.HybridSearchParameters;
import org.xwiki.contrib.llm.HybridSearchTrace;
import org.xwiki.contrib.llm.HybridSearchTrace.Hit;
import org.xwiki.contrib.llm.HybridSearchTrace.KeywordSearch;
import org.xwiki.contrib.llm.HybridSearchTrace.LeftOut;
import org.xwiki.contrib.llm.HybridSearchTrace.PageResult;
import org.xwiki.contrib.llm.HybridSearchTrace.Result;
import org.xwiki.contrib.llm.HybridSearchTrace.SemanticQuery;
import org.xwiki.contrib.llm.HybridSearchTrace.SemanticSearch;
import org.xwiki.contrib.llm.IndexException;
import org.xwiki.contrib.llm.SolrConnector;
import org.xwiki.contrib.llm.openai.Context;

/**
 * One hybrid search in collections, as described by
 * {@link org.xwiki.contrib.llm.CollectionManager#hybridSearch(String, List, HybridSearchParameters)}: the semantic and
 * the keyword search, without the results the current user may not view, and their results merged.
 *
 * @version $Id$
 * @since 1.0.2
 */
final class HybridSearch
{
    /**
     * When the limits count pages, the smallest number of chunks a search asks for: the semantic search computes that
     * many nearest neighbours anyway.
     */
    private static final int MIN_CANDIDATES = 100;

    /**
     * When the limits count pages, the number of chunks a search asks for per page, so that the best pages are found
     * even when other pages have many chunks that match.
     */
    private static final int CANDIDATES_PER_PAGE = 20;

    /**
     * The largest number of chunks a search asks for, which bounds the work of a search and of the rights check of
     * its results.
     */
    private static final int MAX_CANDIDATES = 1000;

    private final SolrConnector solrConnector;

    private final String textQuery;

    private final HybridSearchParameters parameters;

    private final Function<List<Context>, Map<String, Map<String, Boolean>>> viewableDocuments;

    /**
     * @param solrConnector the connector that performs the searches
     * @param textQuery the text to search for
     * @param parameters the parameters of the search
     * @param viewableDocuments gives, for the results of both searches together, whether the current user may view
     *     each of their documents, by collection and document identifier; a document that is missing may not be
     *     viewed
     */
    HybridSearch(SolrConnector solrConnector, String textQuery, HybridSearchParameters parameters,
        Function<List<Context>, Map<String, Map<String, Boolean>>> viewableDocuments)
    {
        this.solrConnector = solrConnector;
        this.textQuery = textQuery;
        this.parameters = parameters;
        this.viewableDocuments = viewableDocuments;
    }

    /**
     * @param requestedCollections the collections requested for the search, each once
     * @param collectionEmbeddingModelMap the embedding model of each collection that can be searched
     * @param collectionStoreHintMap the document store hint of each collection that can be searched
     * @param describeQueries whether to describe the queries of the searches, which only a trace needs: without, the
     *     semantic search has no queries and the keyword search a {@code null} query
     * @return the search, with its results
     * @throws IndexException if a search fails, or the text embedded for the semantic search cannot be determined
     */
    HybridSearchTrace run(List<String> requestedCollections, Map<String, String> collectionEmbeddingModelMap,
        Map<String, String> collectionStoreHintMap, boolean describeQueries) throws IndexException
    {
        List<String> searchedCollections =
            requestedCollections.stream().filter(collectionEmbeddingModelMap::containsKey).toList();
        List<String> skippedCollections = requestedCollections.stream()
            .filter(collection -> !collectionEmbeddingModelMap.containsKey(collection))
            .toList();
        if (collectionEmbeddingModelMap.isEmpty()) {
            return new HybridSearchTrace(this.textQuery, this.parameters, searchedCollections, skippedCollections,
                null, null, List.of(), null);
        }

        int semanticCandidates = getCandidates(this.parameters.limitSemanticSimilarity());
        int keywordCandidates = getCandidates(this.parameters.limitKeywordSearch());
        List<Context> semanticResults;
        List<Context> keywordResults;
        try {
            semanticResults = this.solrConnector.similaritySearch(this.textQuery, collectionEmbeddingModelMap,
                collectionStoreHintMap, semanticCandidates, this.parameters.locale());
            keywordResults = this.solrConnector.keywordSearch(this.textQuery, collectionStoreHintMap,
                keywordCandidates, this.parameters.locale());
        } catch (SolrServerException e) {
            throw new IndexException("Failed to perform similarity search", e);
        }

        // Authorize the results of both searches together, so that a duplicate in a document the user cannot view
        // cannot hide the viewable one.
        Map<String, Map<String, Boolean>> viewableDocumentMap =
            this.viewableDocuments.apply(Stream.concat(semanticResults.stream(), keywordResults.stream()).toList());
        Predicate<Context> viewable = context -> viewableDocumentMap.getOrDefault(context.collectionId(), Map.of())
            .getOrDefault(context.documentId(), false);
        SemanticSearch semanticSearch = this.parameters.limitSemanticSimilarity() > 0 ? getSemanticSearch(
            semanticResults, viewable, semanticCandidates, collectionEmbeddingModelMap, describeQueries) : null;
        KeywordSearch keywordSearch = this.parameters.limitKeywordSearch() > 0
            ? getKeywordSearch(keywordResults, viewable, keywordCandidates, describeQueries) : null;

        List<Hit> semanticHits = semanticSearch == null ? List.of() : semanticSearch.results();
        List<Hit> keywordHits = keywordSearch == null ? List.of() : keywordSearch.results();
        List<Result> results = ReciprocalRankFusion.fuse(semanticHits, keywordHits);
        List<PageResult> pages = null;
        if (this.parameters.limitsCountPages()) {
            pages = ReciprocalRankFusion.fusePages(semanticHits, keywordHits);
            results = orderByPage(results, pages);
        }
        return new HybridSearchTrace(this.textQuery, this.parameters, searchedCollections, skippedCollections,
            semanticSearch, keywordSearch, results, pages);
    }

    private SemanticSearch getSemanticSearch(List<Context> semanticResults, Predicate<Context> viewable,
        int candidates, Map<String, String> collectionEmbeddingModelMap, boolean describeQueries) throws IndexException
    {
        List<SemanticQuery> queries = describeQueries
            ? this.solrConnector.getSemanticQueries(this.textQuery, collectionEmbeddingModelMap) : List.of();
        // The minimum applies before the fusion: a chunk below it can still come from the keyword search.
        double minimum = this.parameters.minSemanticScore();
        List<Hit> hits = semanticResults.stream().filter(viewable)
            .map(context -> new Hit(context, context.similarityScore() < minimum ? LeftOut.BELOW_MINIMUM_SCORE : null,
                null))
            .toList();
        return new SemanticSearch(queries, limitAndRank(hits, this.parameters.limitSemanticSimilarity()),
            semanticResults.size() - hits.size(), candidates);
    }

    private KeywordSearch getKeywordSearch(List<Context> keywordResults, Predicate<Context> viewable, int candidates,
        boolean describeQueries)
    {
        String query =
            describeQueries ? this.solrConnector.getKeywordQuery(this.textQuery, this.parameters.locale()) : null;
        List<Hit> hits =
            keywordResults.stream().filter(viewable).map(context -> new Hit(context, null, null)).toList();
        return new KeywordSearch(query, limitAndRank(hits, this.parameters.limitKeywordSearch()),
            keywordResults.size() - hits.size(), candidates);
    }

    /**
     * @param limit the limit of a search
     * @return the number of results to ask the index for: the limit, or, when the limits count pages, enough chunks
     *     to find the chunks of that many pages, within bounds; 0 or less when the search is not performed
     */
    private int getCandidates(int limit)
    {
        return this.parameters.limitsCountPages() && limit > 0
            ? Math.min(Math.max(MIN_CANDIDATES, CANDIDATES_PER_PAGE * limit), MAX_CANDIDATES) : limit;
    }

    /**
     * Marks the results that are not in the best pages of the search as left out, when the limits count pages, then
     * ranks the results that count: the ranks depend on which results count.
     *
     * @param hits the results of a search, without rank
     * @param limit the limit of the search
     * @return the results with their rank
     */
    private List<Hit> limitAndRank(List<Hit> hits, int limit)
    {
        return ReciprocalRankFusion.rank(this.parameters.limitsCountPages() ? PageLimit.apply(hits, limit) : hits);
    }

    /**
     * @return the results ordered by the rank of their page, and by their own rank within a page
     */
    private static List<Result> orderByPage(List<Result> results, List<PageResult> pages)
    {
        Map<List<String>, Integer> pageRanks = new HashMap<>();
        for (PageResult page : pages) {
            pageRanks.put(Arrays.asList(page.collectionId(), page.documentId()), pageRanks.size());
        }
        List<Result> ordered = new ArrayList<>(results);
        // The sort is stable: the results of a page keep their order.
        ordered.sort(Comparator.comparing(result -> pageRanks.get(PageLimit.getPage(result.context()))));
        return ordered;
    }
}
