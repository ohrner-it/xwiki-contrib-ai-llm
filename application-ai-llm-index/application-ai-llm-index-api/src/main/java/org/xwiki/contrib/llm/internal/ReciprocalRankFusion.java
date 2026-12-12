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
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;

import org.xwiki.contrib.llm.HybridSearchParameters;
import org.xwiki.contrib.llm.HybridSearchTrace;
import org.xwiki.contrib.llm.HybridSearchTrace.LeftOut;
import org.xwiki.contrib.llm.HybridSearchTrace.PageResult;
import org.xwiki.contrib.llm.QuestionsSearchTrace;
import org.xwiki.contrib.llm.QuestionsSearchTrace.MergedPage;
import org.xwiki.contrib.llm.HybridSearchTrace.Result;
import org.xwiki.contrib.llm.openai.Context;

/**
 * Merges the results of a semantic search and of a keyword search into a single ranked list with Reciprocal Rank
 * Fusion.
 * <p>
 * The scores of the two searches are on unrelated scales: the score of a semantic result is the similarity of two
 * vectors, between 0 and 1, while the score of a keyword result has no upper bound. They cannot be compared, so the
 * merge ignores them and only uses the position of each result in its own list: a result gets
 * {@code 1 / (K + rank)} from each list it appears in, the rank of the first result of a list being 1, and the
 * results are ordered by the sum of what they got. A result found by both searches therefore ranks before a result
 * found at the same position by only one of them. The searches of several questions are merged in the same way, see
 * {@link #mergeQuestions(List, HybridSearchParameters)}.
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
     * Merges two ranked lists of results. Two results are the same result when their content is equal: the result
     * is then returned once, as the first instance met when going through the semantic results and then through the
     * keyword results. A content that one list holds several times only counts once in that list, at its first
     * position. The results are returned as received, with the score given by the search that found them, and no
     * distinct content is left out.
     *
     * @param semanticResults the results of the semantic search, the best one first
     * @param keywordResults the results of the keyword search, the best one first
     * @return the distinct results of both lists, the best one first, each with its fusion score and the ranks it is
     *     made of; results of equal rank are in the order in which they were first met, so when one list is empty
     *     the other one is returned in its own order
     */
    public static List<Result> fuse(List<Context> semanticResults, List<Context> keywordResults)
    {
        return rank(semanticResults, keywordResults, Context::content).stream().map(RankedResult::toResult).toList();
    }

    /**
     * Ranks the pages of two ranked lists of results in the same way as {@link #fuse(List, List)} ranks the results:
     * the rank of a page in a list is its position among the pages of the list, given by its first result in the
     * list, so that the number of results of the pages before it does not matter.
     *
     * @param semanticResults the results of the semantic search, the best one first
     * @param keywordResults the results of the keyword search, the best one first
     * @return the pages of the results of both lists, the best one first, each with its fusion score and the ranks it
     *     is made of; pages of equal rank are in the order in which they were first met
     * @since 1.0.2
     */
    public static List<PageResult> fusePages(List<Context> semanticResults, List<Context> keywordResults)
    {
        return rank(semanticResults, keywordResults, PageLimit::getPage).stream().map(RankedResult::toPageResult)
            .toList();
    }

    /**
     * Merges the hybrid searches of several questions. A page gets the sum of its scores in the searches of the
     * questions: as each of them sums the contributions of its ranks in the semantic and the keyword search of a
     * question, this is the fusion of its ranks in the searches of all questions. A chunk gets the sum of its scores
     * in the same way.
     *
     * @param searches the hybrid searches of the questions, in the order of the questions
     * @param parameters the parameters of the searches: when the limits count pages, only the best pages are kept, as
     *     many as both limits together
     * @return the merged searches: when the limits count pages, the pages ranked by their summed score, with the
     *     pages beyond the limit left out, and the chunks of the pages kept, ordered by page and then by their summed
     *     score; otherwise no pages and the chunks ordered by their summed score
     * @since 1.0.2
     */
    public static QuestionsSearchTrace mergeQuestions(List<HybridSearchTrace> searches,
        HybridSearchParameters parameters)
    {
        if (!parameters.limitsCountPages()) {
            return new QuestionsSearchTrace(searches, null, mergeChunks(searches, null));
        }
        Map<Object, MergedPageScores> pageByKey = new LinkedHashMap<>();
        for (int question = 0; question < searches.size(); question++) {
            List<PageResult> pages = searches.get(question).pages();
            for (PageResult page : pages == null ? List.<PageResult>of() : pages) {
                pageByKey.computeIfAbsent(Arrays.asList(page.collectionId(), page.documentId()),
                    key -> new MergedPageScores(page, searches.size())).add(question, page.score());
            }
        }
        List<MergedPageScores> ranked = new ArrayList<>(pageByKey.values());
        // The sort is stable: pages with the same score stay in the order in which they were first met.
        ranked.sort((first, second) -> Double.compare(second.score, first.score));
        int pageLimit = Math.max(parameters.limitSemanticSimilarity(), 0)
            + Math.max(parameters.limitKeywordSearch(), 0);
        List<MergedPage> mergedPages = new ArrayList<>();
        Map<Object, Integer> keptPageRanks = new HashMap<>();
        for (MergedPageScores page : ranked) {
            boolean kept = mergedPages.size() < pageLimit;
            if (kept) {
                keptPageRanks.put(Arrays.asList(page.page.collectionId(), page.page.documentId()), mergedPages.size());
            }
            mergedPages.add(page.toMergedPage(kept ? null : LeftOut.PAGE_LIMIT));
        }
        return new QuestionsSearchTrace(searches, mergedPages, mergeChunks(searches, keptPageRanks));
    }

    /**
     * @param pageRanks the rank of each page whose chunks are kept, by collection and document; {@code null} to keep
     *     the chunks of all pages, ordered by score only
     * @return the distinct chunks of the searches, ordered by the rank of their page and then by their summed score
     */
    private static List<Context> mergeChunks(List<HybridSearchTrace> searches, Map<Object, Integer> pageRanks)
    {
        Map<String, Context> chunkByContent = new LinkedHashMap<>();
        Map<String, Double> scoreByContent = new HashMap<>();
        for (HybridSearchTrace search : searches) {
            for (Result result : search.results()) {
                Context chunk = result.context();
                if (pageRanks == null || pageRanks.containsKey(PageLimit.getPage(chunk))) {
                    chunkByContent.putIfAbsent(chunk.content(), chunk);
                    scoreByContent.merge(chunk.content(), result.score(), Double::sum);
                }
            }
        }
        Comparator<Context> byScore =
            Comparator.comparing((Context chunk) -> scoreByContent.get(chunk.content())).reversed();
        Comparator<Context> order = pageRanks == null ? byScore
            : Comparator.comparing((Context chunk) -> pageRanks.get(PageLimit.getPage(chunk))).thenComparing(byScore);
        // The sort is stable: chunks with the same score stay in the order in which they were first met.
        return chunkByContent.values().stream().sorted(order).toList();
    }

    /**
     * The scores of a page in the searches of the questions.
     */
    private static final class MergedPageScores
    {
        private final PageResult page;

        private final Double[] scores;

        private double score;

        MergedPageScores(PageResult page, int questions)
        {
            this.page = page;
            this.scores = new Double[questions];
        }

        void add(int question, double questionScore)
        {
            this.scores[question] = questionScore;
            this.score += questionScore;
        }

        MergedPage toMergedPage(LeftOut leftOut)
        {
            return new MergedPage(this.page.collectionId(), this.page.documentId(), this.page.url(), this.score,
                Collections.unmodifiableList(Arrays.asList(this.scores)), leftOut);
        }
    }

    /**
     * @param key what makes two results the same result
     * @return the distinct results, the best one first
     */
    private static List<RankedResult> rank(List<Context> semanticResults, List<Context> keywordResults,
        Function<Context, Object> key)
    {
        Map<Object, RankedResult> resultByKey = new LinkedHashMap<>();
        addRanks(resultByKey, semanticResults, key, (result, rank) -> result.semanticRank = rank);
        addRanks(resultByKey, keywordResults, key, (result, rank) -> result.keywordRank = rank);

        List<RankedResult> fusedResults = new ArrayList<>(resultByKey.values());
        // The sort is stable: results with the same fused score stay in the order in which they were first met.
        fusedResults.sort((first, second) -> Double.compare(second.score(), first.score()));
        return fusedResults;
    }

    private static void addRanks(Map<Object, RankedResult> resultByKey, List<Context> rankedResults,
        Function<Context, Object> key, BiConsumer<RankedResult, Integer> setRank)
    {
        // A result that a list holds several times, for instance a text repeated on several pages, counts once in
        // that list, at its first position, and the results that follow it move up.
        Set<Object> keysOfList = new HashSet<>();
        for (Context result : rankedResults) {
            Object resultKey = key.apply(result);
            if (keysOfList.add(resultKey)) {
                setRank.accept(resultByKey.computeIfAbsent(resultKey, k -> new RankedResult(result)),
                    keysOfList.size());
            }
        }
    }
}
