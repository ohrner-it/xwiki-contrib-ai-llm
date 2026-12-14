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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

import org.xwiki.contrib.llm.HybridSearchTrace.Hit;
import org.xwiki.contrib.llm.HybridSearchTrace.PageResult;
import org.xwiki.contrib.llm.HybridSearchTrace.Result;
import org.xwiki.contrib.llm.openai.Context;

/**
 * Merges the results of a semantic search and of a keyword search into a single ranked list with Reciprocal Rank
 * Fusion.
 * <p>
 * The scores of the two searches are on unrelated scales: the score of a semantic result is the similarity of two
 * vectors, between 0 and 1, while the score of a keyword result has no upper bound. They cannot be compared, so the
 * merge ignores them and only uses the rank of each result in its own search (see {@link #rank(List)}): a result
 * gets {@code 1 / (K + rank)} from each search that ranks it, the rank of the first result of a search being 1, and
 * the results are ordered by the sum of what they got. A result found by both searches therefore ranks before a result
 * found at the same position by only one of them.
 *
 * @version $Id$
 * @since 1.0.1
 */
public final class ReciprocalRankFusion
{
    /**
     * The constant added to the rank of a result. The larger it is, the less the first positions of a list weigh
     * compared to the following ones.
     */
    private static final int K = 60;

    private ReciprocalRankFusion()
    {
        // Utility class.
    }

    /**
     * The ranks of one result in the two lists.
     */
    private static final class RankedResult
    {
        private final Context context;

        private Integer semanticRank;

        private Integer keywordRank;

        RankedResult(Context context)
        {
            this.context = context;
        }

        double score()
        {
            return contribution(this.semanticRank) + contribution(this.keywordRank);
        }

        Result toResult()
        {
            return new Result(this.context, score(), this.semanticRank, contributionOrNull(this.semanticRank),
                this.keywordRank, contributionOrNull(this.keywordRank));
        }

        PageResult toPageResult()
        {
            return new PageResult(this.context.collectionId(), this.context.documentId(), this.context.url(), score(),
                this.semanticRank, contributionOrNull(this.semanticRank), this.keywordRank,
                contributionOrNull(this.keywordRank));
        }

        private static double contribution(Integer rank)
        {
            return rank == null ? 0 : 1.0 / (K + rank);
        }

        private static Double contributionOrNull(Integer rank)
        {
            return rank == null ? null : contribution(rank);
        }
    }

    /**
     * Sets the rank of each result of a search ({@link Hit#rank()}), which the fusion uses: a content that the search
     * found several times, for instance a text repeated on several pages, takes one rank.
     *
     * @param hits the results of a search, the best one first
     * @return the results with their rank, in the same order
     * @since 1.0.2
     */
    public static List<Hit> rank(List<Hit> hits)
    {
        Map<Object, Integer> ranks = distinctRanks(
            hits.stream().filter(hit -> hit.leftOut() == null).map(Hit::context).toList(), Context::content);
        return hits.stream().map(hit -> new Hit(hit.context(), hit.leftOut(),
            hit.leftOut() == null ? ranks.get(hit.context().content()) : null)).toList();
    }

    /**
     * Merges the results of a semantic and of a keyword search whose results were ranked with {@link #rank(List)};
     * results without rank are ignored. Two results are the same result when their content is equal: the result is
     * then returned once, as the first instance met when going through the semantic results and then through the
     * keyword results. The results are returned as received, with the score given by the search that found them.
     *
     * @param semanticHits the results of the semantic search, the best one first
     * @param keywordHits the results of the keyword search, the best one first
     * @return the distinct results of both searches that have a rank, the best one first, each with its fusion score
     *     and the ranks it is made of; results of equal rank are in the order in which they were first met, so when
     *     one search has no ranked result the results of the other one are returned in their own order
     * @since 1.0.2
     */
    public static List<Result> fuse(List<Hit> semanticHits, List<Hit> keywordHits)
    {
        return fuseBy(semanticHits, Hit::rank, keywordHits, Hit::rank, Context::content).stream()
            .map(RankedResult::toResult).toList();
    }

    /**
     * Ranks the pages of the results of a semantic and of a keyword search whose results were ranked with
     * {@link #rank(List)}, in the same way as {@link #fuse(List, List)} ranks the results; results without rank are
     * ignored. The rank of a page in a search is its position among the pages of the ranked results of the search,
     * given by its first ranked result, so that the number of results of the pages before it does not matter.
     *
     * @param semanticHits the results of the semantic search, the best one first
     * @param keywordHits the results of the keyword search, the best one first
     * @return the pages of the ranked results of both searches, the best one first, each with its fusion score and the
     *     ranks it is made of; pages of equal rank are in the order in which they were first met
     * @since 1.0.2
     */
    public static List<PageResult> fusePages(List<Hit> semanticHits, List<Hit> keywordHits)
    {
        return fuseBy(semanticHits, pageRanks(semanticHits), keywordHits, pageRanks(keywordHits), PageLimit::getPage)
            .stream().map(RankedResult::toPageResult).toList();
    }

    /**
     * @return the rank of the page of a ranked result among the pages of the ranked results given, {@code null} for a
     *     result without rank
     */
    private static Function<Hit, Integer> pageRanks(List<Hit> hits)
    {
        Map<Object, Integer> ranks =
            distinctRanks(hits.stream().filter(hit -> hit.rank() != null).map(Hit::context).toList(),
                PageLimit::getPage);
        return hit -> hit.rank() == null ? null : ranks.get(PageLimit.getPage(hit.context()));
    }

    /**
     * @param results the results of a search that have or get a rank, the best one first
     * @param key what makes two results the same
     * @return the position of each distinct key among the keys of the results, starting at 1
     */
    private static Map<Object, Integer> distinctRanks(List<Context> results, Function<Context, Object> key)
    {
        Map<Object, Integer> ranks = new HashMap<>();
        for (Context result : results) {
            ranks.putIfAbsent(key.apply(result), ranks.size() + 1);
        }
        return ranks;
    }

    /**
     * @param semanticRank the rank of a semantic result, {@code null} when it has none
     * @param keywordRank the rank of a keyword result, {@code null} when it has none
     * @param key what makes two results the same result
     * @return the distinct results with a rank, the best one first
     */
    private static List<RankedResult> fuseBy(List<Hit> semanticHits, Function<Hit, Integer> semanticRank,
        List<Hit> keywordHits, Function<Hit, Integer> keywordRank, Function<Context, Object> key)
    {
        Map<Object, RankedResult> resultByKey = new LinkedHashMap<>();
        addRanks(resultByKey, semanticHits, semanticRank, key, (result, rank) -> result.semanticRank = rank);
        addRanks(resultByKey, keywordHits, keywordRank, key, (result, rank) -> result.keywordRank = rank);

        List<RankedResult> fusedResults = new ArrayList<>(resultByKey.values());
        // The sort is stable: results with the same fused score stay in the order in which they were first met.
        fusedResults.sort((first, second) -> Double.compare(second.score(), first.score()));
        return fusedResults;
    }

    private static void addRanks(Map<Object, RankedResult> resultByKey, List<Hit> hits, Function<Hit, Integer> rankOf,
        Function<Context, Object> key, BiConsumer<RankedResult, Integer> setRank)
    {
        for (Hit hit : hits) {
            Integer rank = rankOf.apply(hit);
            if (rank != null) {
                // The results with the same key have the same rank; the first one met stands for them.
                RankedResult result =
                    resultByKey.computeIfAbsent(key.apply(hit.context()), k -> new RankedResult(hit.context()));
                setRank.accept(result, rank);
            }
        }
    }
}
