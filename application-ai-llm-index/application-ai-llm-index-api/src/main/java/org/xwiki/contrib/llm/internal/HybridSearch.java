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
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.apache.solr.client.solrj.SolrServerException;
import org.xwiki.contrib.llm.HybridSearchParameters;
import org.xwiki.contrib.llm.HybridSearchTrace;
import org.xwiki.contrib.llm.HybridSearchTrace.Hit;
import org.xwiki.contrib.llm.HybridSearchTrace.KeywordSearch;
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
                null, null, List.of());
        }

        List<Context> semanticResults;
        List<Context> keywordResults;
        try {
            semanticResults = this.solrConnector.similaritySearch(this.textQuery, collectionEmbeddingModelMap,
                collectionStoreHintMap, this.parameters.limitSemanticSimilarity(), this.parameters.locale());
            keywordResults = this.solrConnector.keywordSearch(this.textQuery, collectionStoreHintMap,
                this.parameters.limitKeywordSearch(), this.parameters.locale());
        } catch (SolrServerException e) {
            throw new IndexException("Failed to perform similarity search", e);
        }

        // Authorize the results of both searches together, so that a duplicate in a document the user cannot view
        // cannot hide the viewable one.
        Map<String, Map<String, Boolean>> viewableDocumentMap =
            this.viewableDocuments.apply(Stream.concat(semanticResults.stream(), keywordResults.stream()).toList());
        Predicate<Context> viewable = context -> viewableDocumentMap.getOrDefault(context.collectionId(), Map.of())
            .getOrDefault(context.documentId(), false);
        SemanticSearch semanticSearch = null;
        if (this.parameters.limitSemanticSimilarity() > 0) {
            List<SemanticQuery> queries = describeQueries
                ? this.solrConnector.getSemanticQueries(this.textQuery, collectionEmbeddingModelMap) : List.of();
            // The minimum applies before the fusion: a chunk below it can still come from the keyword search.
            List<Hit> hits = semanticResults.stream().filter(viewable)
                .map(context -> new Hit(context, context.similarityScore() < this.parameters.minSemanticScore()))
                .toList();
            semanticSearch = new SemanticSearch(queries, hits, semanticResults.size() - hits.size());
        }
        KeywordSearch keywordSearch = null;
        if (this.parameters.limitKeywordSearch() > 0) {
            String query =
                describeQueries ? this.solrConnector.getKeywordQuery(this.textQuery, this.parameters.locale()) : null;
            List<Hit> hits =
                keywordResults.stream().filter(viewable).map(context -> new Hit(context, false)).toList();
            keywordSearch = new KeywordSearch(query, hits, keywordResults.size() - hits.size());
        }

        return new HybridSearchTrace(this.textQuery, this.parameters, searchedCollections, skippedCollections,
            semanticSearch, keywordSearch, merge(semanticSearch, keywordSearch));
    }

    /**
     * Merges the results of the searches that were performed by reciprocal rank fusion, without the results of the
     * semantic search below the minimum score.
     */
    private static List<Result> merge(SemanticSearch semanticSearch, KeywordSearch keywordSearch)
    {
        List<Context> semanticResults = semanticSearch == null ? List.of() : semanticSearch.results().stream()
            .filter(hit -> !hit.belowMinimumScore())
            .map(Hit::context)
            .toList();
        List<Context> keywordResults =
            keywordSearch == null ? List.of() : keywordSearch.results().stream().map(Hit::context).toList();
        return ReciprocalRankFusion.fuse(semanticResults, keywordResults);
    }
}
