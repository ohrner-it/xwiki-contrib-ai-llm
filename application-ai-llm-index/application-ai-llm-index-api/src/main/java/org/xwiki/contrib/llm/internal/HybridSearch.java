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
import org.xwiki.contrib.llm.SearchQuestion;
import org.xwiki.contrib.llm.SolrConnector;
import org.xwiki.contrib.llm.openai.Context;

/**
 * The hybrid searches for one or more questions in collections, as described by
 * {@link org.xwiki.contrib.llm.CollectionManager#hybridSearch(String, List, HybridSearchParameters)} and
 * {@link org.xwiki.contrib.llm.CollectionManager#searchQuestions(List, List, HybridSearchParameters)}: for each
 * question the semantic and the keyword search, without the results the current user may not view, and their results
 * merged. The texts of all questions are embedded together, and the rights are checked once for all results.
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

    private final List<SearchQuestion> questions;

    private final HybridSearchParameters parameters;

    private final Function<List<Context>, Map<String, Map<String, Boolean>>> viewableDocuments;

    /**
     * @param solrConnector the connector that performs the searches
     * @param questions the questions to search for
     * @param parameters the parameters of the search of each question
     * @param viewableDocuments gives, for the results of both searches together, whether the current user may view
     *     each of their documents, by collection and document identifier; a document that is missing may not be
     *     viewed
     */
    HybridSearch(SolrConnector solrConnector, List<SearchQuestion> questions, HybridSearchParameters parameters,
        Function<List<Context>, Map<String, Map<String, Boolean>>> viewableDocuments)
    {
        this.solrConnector = solrConnector;
        this.questions = questions;
        this.parameters = parameters;
        this.viewableDocuments = viewableDocuments;
    }

    /**
     * @param requestedCollections the collections requested for the search, each once
     * @param collectionEmbeddingModelMap the embedding model of each collection that can be searched
     * @param collectionStoreHintMap the document store hint of each collection that can be searched
     * @param describeQueries whether to describe the queries of the searches, which only a trace needs: without, the
     *     semantic search has no queries and the keyword search a {@code null} query
     * @return the search of each question, with its results, in the order of the questions
     * @throws IndexException if the text embedded for the semantic search cannot be determined; a failed search is
     *     logged by the connector and gives the results found until then
     */
    List<HybridSearchTrace> run(List<String> requestedCollections, Map<String, String> collectionEmbeddingModelMap,
        Map<String, String> collectionStoreHintMap, boolean describeQueries) throws IndexException
    {
        List<String> searchedCollections =
            requestedCollections.stream().filter(collectionEmbeddingModelMap::containsKey).toList();
        List<String> skippedCollections = requestedCollections.stream()
            .filter(collection -> !collectionEmbeddingModelMap.containsKey(collection))
            .toList();
        if (collectionEmbeddingModelMap.isEmpty()) {
            return this.questions.stream().map(question -> new HybridSearchTrace(question, this.parameters,
                searchedCollections, skippedCollections, null, null, List.<Result>of(), null)).toList();
        }

        int semanticCandidates = getCandidates(this.parameters.limitSemanticSimilarity());
        int keywordCandidates = getCandidates(this.parameters.limitKeywordSearch());
        // The connector logs a failed search and returns what it found.
        List<List<Context>> semanticResults = this.solrConnector.similaritySearch(
            this.questions.stream().map(SearchQuestion::text).toList(), collectionEmbeddingModelMap,
            collectionStoreHintMap, semanticCandidates, this.parameters.locale());
        List<List<Context>> keywordResults = new ArrayList<>();
        for (SearchQuestion question : this.questions) {
            keywordResults.add(this.solrConnector.keywordSearch(question, collectionStoreHintMap,
                keywordCandidates, this.parameters.locale()));
        }

        // Authorize the results of all searches together, so that a duplicate in a document the user cannot view
        // cannot hide the viewable one, and the rights of a document are checked once.
        Map<String, Map<String, Boolean>> viewableDocumentMap = this.viewableDocuments.apply(
            Stream.concat(semanticResults.stream(), keywordResults.stream()).flatMap(List::stream).toList());
        Predicate<Context> viewable = context -> viewableDocumentMap.getOrDefault(context.collectionId(), Map.of())
            .getOrDefault(context.documentId(), false);
        Scope scope = new Scope(searchedCollections, skippedCollections, collectionEmbeddingModelMap, viewable,
            semanticCandidates, keywordCandidates, describeQueries);
        List<HybridSearchTrace> searches = new ArrayList<>();
        for (int i = 0; i < this.questions.size(); i++) {
            searches.add(search(this.questions.get(i), semanticResults.get(i), keywordResults.get(i), scope));
        }
        return searches;
    }

    /**
     * What the searches of all questions share.
     *
     * @param searchedCollections the collections that are searched
     * @param skippedCollections the requested collections that are not searched
     * @param embeddingModels the embedding model of each collection that is searched
     * @param viewable whether the current user may view the document of a result
     * @param semanticCandidates the number of results asked from the index by the semantic search
     * @param keywordCandidates the number of results asked from the index by the keyword search
     * @param describeQueries whether to describe the queries of the searches
     */
    private record Scope(List<String> searchedCollections, List<String> skippedCollections,
        Map<String, String> embeddingModels, Predicate<Context> viewable, int semanticCandidates,
        int keywordCandidates, boolean describeQueries)
    {
    }

    /**
     * @return the hybrid search of one question, from the results of its semantic and its keyword search
     */
    private HybridSearchTrace search(SearchQuestion question, List<Context> semanticResults,
        List<Context> keywordResults, Scope scope) throws IndexException
    {
        SemanticSearch semanticSearch = this.parameters.limitSemanticSimilarity() > 0
            ? getSemanticSearch(question, semanticResults, scope) : null;
        KeywordSearch keywordSearch = this.parameters.limitKeywordSearch() > 0
            ? getKeywordSearch(question, keywordResults, scope) : null;

        List<Hit> semanticHits = semanticSearch == null ? List.of() : semanticSearch.results();
        List<Hit> keywordHits = keywordSearch == null ? List.of() : keywordSearch.results();
        List<Result> results = ReciprocalRankFusion.fuse(semanticHits, keywordHits);
        List<PageResult> pages = null;
        if (this.parameters.limitsCountPages()) {
            pages = ReciprocalRankFusion.fusePages(semanticHits, keywordHits);
            results = orderByPage(results, pages);
        }
        return new HybridSearchTrace(question, this.parameters, scope.searchedCollections(),
            scope.skippedCollections(), semanticSearch, keywordSearch, results, pages);
    }

    private SemanticSearch getSemanticSearch(SearchQuestion question, List<Context> semanticResults, Scope scope)
        throws IndexException
    {
        List<SemanticQuery> queries = scope.describeQueries()
            ? this.solrConnector.getSemanticQueries(question.text(), scope.embeddingModels()) : List.of();
        // The minimum applies before the fusion: a chunk below it can still come from the keyword search.
        double minimum = this.parameters.minSemanticScore();
        List<Hit> hits = semanticResults.stream().filter(scope.viewable())
            .map(context -> new Hit(context, context.similarityScore() < minimum ? LeftOut.BELOW_MINIMUM_SCORE : null,
                null))
            .toList();
        return new SemanticSearch(queries, limitAndRank(hits, this.parameters.limitSemanticSimilarity()),
            semanticResults.size() - hits.size(), scope.semanticCandidates());
    }

    private KeywordSearch getKeywordSearch(SearchQuestion question, List<Context> keywordResults, Scope scope)
    {
        String query =
            scope.describeQueries() ? this.solrConnector.getKeywordQuery(question, this.parameters.locale()) : null;
        List<Hit> hits =
            keywordResults.stream().filter(scope.viewable()).map(context -> new Hit(context, null, null)).toList();
        return new KeywordSearch(query, limitAndRank(hits, this.parameters.limitKeywordSearch()),
            keywordResults.size() - hits.size(), scope.keywordCandidates());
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
