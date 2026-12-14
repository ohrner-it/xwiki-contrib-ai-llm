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

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.HybridSearchTrace.Hit;
import org.xwiki.contrib.llm.HybridSearchTrace.LeftOut;
import org.xwiki.contrib.llm.HybridSearchTrace.PageResult;
import org.xwiki.contrib.llm.HybridSearchTrace.Result;
import org.xwiki.contrib.llm.openai.Context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Unit tests for {@link ReciprocalRankFusion}.
 *
 * @version $Id$
 */
class ReciprocalRankFusionTest
{
    private static final double RANK_1 = 1.0 / 61;

    private static final double RANK_2 = 1.0 / 62;

    private static List<Context> fuseContexts(List<Context> semanticResults, List<Context> keywordResults)
    {
        return fuse(semanticResults, keywordResults).stream().map(Result::context).toList();
    }

    /**
     * @return the fusion of the given results of the two searches, which all count
     */
    private static List<Result> fuse(List<Context> semanticResults, List<Context> keywordResults)
    {
        return ReciprocalRankFusion.fuse(ranked(semanticResults), ranked(keywordResults));
    }

    /**
     * @return the given results of a search, which all count, ranked for the fusion
     */
    private static List<Hit> ranked(List<Context> results)
    {
        return ReciprocalRankFusion.rank(results.stream().map(result -> new Hit(result, null, null)).toList());
    }

    private static List<Integer> ranks(List<Hit> hits)
    {
        return ReciprocalRankFusion.rank(hits).stream().map(Hit::rank).toList();
    }

    @Test
    void hitsAreRankedByTheirPosition()
    {
        List<Hit> hits = List.of(new Hit(result("a", 0.9), null, null), new Hit(result("b", 0.8), null, null),
            new Hit(result("c", 0.7), null, null));

        assertEquals(List.of(1, 2, 3), ranks(hits));
    }

    @Test
    void hitsThatDoNotCountHaveNoRankAndDoNotTakeOne()
    {
        List<Hit> hits = List.of(new Hit(page("a", "a1"), null, null), new Hit(page("b", "b1"), LeftOut.PAGE_LIMIT,
            null), new Hit(page("a", "a2"), null, null), new Hit(page("c", "c1"), LeftOut.BELOW_MINIMUM_SCORE, null));

        assertEquals(Arrays.asList(1, null, 2, null), ranks(hits));
    }

    @Test
    void hitsWithTheContentOfAHitBeforeThemShareItsRank()
    {
        List<Hit> hits = List.of(new Hit(result("a", 0.9), null, null), new Hit(result("b", 0.8), null, null),
            new Hit(result("a", 0.7), null, null), new Hit(result("c", 0.6), null, null));

        assertEquals(List.of(1, 2, 1, 3), ranks(hits));
    }

    @Test
    void rankingKeepsTheHits()
    {
        Context leftOut = page("b", "b1");
        Context counting = page("a", "a1");

        assertEquals(List.of(new Hit(counting, null, 1), new Hit(leftOut, LeftOut.PAGE_LIMIT, null)),
            ReciprocalRankFusion.rank(List.of(new Hit(counting, null, null), new Hit(leftOut, LeftOut.PAGE_LIMIT,
                null))));
    }

    @Test
    void resultIsTheFirstInstanceThatCounts()
    {
        Context leftOut = page("b", "same");
        Context counting = page("a", "same");

        assertSame(counting, ReciprocalRankFusion.fuse(List.of(), ReciprocalRankFusion.rank(List.of(
            new Hit(leftOut, LeftOut.PAGE_LIMIT, null), new Hit(counting, null, null)))).get(0).context());
    }

    @Test
    void hitsThatDoNotCountDoNotRankTheirPage()
    {
        List<Hit> semantic = ReciprocalRankFusion.rank(List.of(new Hit(page("a", "a1"), LeftOut.BELOW_MINIMUM_SCORE,
            null), new Hit(page("b", "b1"), null, null)));

        assertEquals(List.of(new PageResult("collection", "b", "url-b", RANK_1, 1, RANK_1, null, null)),
            ReciprocalRankFusion.fusePages(semantic, List.of()));
    }

    private static Context result(String content, double score)
    {
        return new Context("collection", "document-" + content, null, "url-" + content, content, score,
            List.of(0.1f));
    }

    @Test
    void topSemanticHitComesBeforeTopKeywordHitWhateverTheScores()
    {
        Context semantic = result("semantic", 0.8);
        Context keyword = result("keyword", 12.0);

        // Both are first in their list: they have the same rank and stay in the order in which they were met.
        assertEquals(List.of(semantic, keyword), fuseContexts(List.of(semantic), List.of(keyword)));
    }

    @Test
    void resultFoundByBothSearchesComesFirstAndIsReturnedOnceAsTheSemanticInstance()
    {
        Context semanticA = result("A", 0.9);
        Context semanticB = result("B", 0.8);
        Context semanticShared = result("shared", 0.1);
        Context keywordC = result("C", 20.0);
        Context keywordD = result("D", 15.0);
        Context keywordShared = result("shared", 3.0);

        List<Context> fused = fuseContexts(List.of(semanticA, semanticB, semanticShared),
            List.of(keywordC, keywordD, keywordShared));

        assertEquals(List.of(semanticShared, semanticA, keywordC, semanticB, keywordD), fused);
        assertSame(semanticShared, fused.get(0));
        assertEquals(0.1, fused.get(0).similarityScore());
    }

    @Test
    void emptyKeywordResultsKeepTheOrderOfTheSemanticResults()
    {
        // The scores are deliberately not in descending order: only the position counts.
        List<Context> semantic = List.of(result("A", 0.2), result("B", 0.9), result("C", 0.5));

        assertEquals(semantic, fuseContexts(semantic, List.of()));
    }

    @Test
    void emptySemanticResultsKeepTheOrderOfTheKeywordResults()
    {
        List<Context> keyword = List.of(result("A", 2.0), result("B", 9.0), result("C", 5.0));

        assertEquals(keyword, fuseContexts(List.of(), keyword));
    }

    @Test
    void emptyListsGiveAnEmptyList()
    {
        assertEquals(List.of(), fuseContexts(List.of(), List.of()));
    }

    @Test
    void everyDistinctContentIsReturnedOnce()
    {
        List<Context> semantic = List.of(result("A", 0.9), result("B", 0.8), result("A", 0.7));
        List<Context> keyword = List.of(result("B", 9.0), result("C", 8.0), result("D", 7.0), result("C", 6.0));

        List<Context> fused = fuseContexts(semantic, keyword);

        assertEquals(4, fused.size());
        assertEquals(List.of("B", "A", "C", "D"), fused.stream().map(Context::content).toList());
    }

    @Test
    void resultsAreOrderedByTheSumOfTheirReciprocalRanks()
    {
        Context semanticA = result("A", 0.82);
        Context semanticB = result("B", 0.80);
        Context keywordC = result("C", 14.0);
        Context keywordB = result("B", 9.0);

        // B: 1/62 + 1/62, A: 1/61, C: 1/61.
        assertEquals(List.of(semanticB, semanticA, keywordC),
            fuseContexts(List.of(semanticA, semanticB), List.of(keywordC, keywordB)));
    }

    @Test
    void contentRepeatedInOneListCountsOnceAndDoesNotTakeARank()
    {
        Context repeated = result("repeated", 0.9);
        Context repeatedAgain = result("repeated", 0.85);
        Context semantic = result("semantic", 0.8);
        Context keyword = result("keyword", 12.0);
        Context both = result("both", 0.7);
        Context bothKeyword = result("both", 9.0);

        // Semantic: repeated (1), semantic (2), both (3). Keyword: keyword (1), both (2). Counting the repetition
        // twice would put "repeated" before "both", and letting it take a rank would put "keyword" before "semantic".
        List<Context> fused = fuseContexts(List.of(repeated, repeatedAgain, semantic, both),
            List.of(keyword, bothKeyword));

        assertEquals(List.of(both, repeated, keyword, semantic), fused);
        assertSame(repeated, fused.get(1));
    }

    @Test
    void eachResultNamesItsFusionScoreAndTheRanksItIsMadeOf()
    {
        Context semanticA = result("a", 0.9);
        Context semanticB = result("b", 0.8);
        Context keywordB = result("b", 12.0);
        Context keywordC = result("c", 3.0);

        assertEquals(List.of(new Result(semanticB, RANK_2 + RANK_1, 2, RANK_2, 1, RANK_1),
            new Result(semanticA, RANK_1, 1, RANK_1, null, null), new Result(keywordC, RANK_2, null, null, 2, RANK_2)),
            fuse(List.of(semanticA, semanticB), List.of(keywordB, keywordC)));
    }

    @Test
    void theRankOfAResultCountsTheDistinctContentsBeforeIt()
    {
        Context first = result("a", 9.0);
        Context repeated = result("a", 8.0);
        Context second = result("b", 7.0);

        assertEquals(List.of(new Result(first, RANK_1, null, null, 1, RANK_1),
            new Result(second, RANK_2, null, null, 2, RANK_2)),
            fuse(List.of(), List.of(first, repeated, second)));
    }

    @Test
    void pagesAreRankedByTheirPositionAmongThePagesOfEachSearch()
    {
        Context a1 = page("a", "a1");
        Context a2 = page("a", "a2");
        Context a3 = page("a", "a3");
        Context b1 = page("b", "b1");
        Context b2 = page("b", "b2");

        // Page a has the best chunks of the semantic search, page b is first in the keyword search and second in the
        // semantic search. Counted by chunks, b would have rank 4 in the semantic search; among pages it is second.
        List<PageResult> pages =
            ReciprocalRankFusion.fusePages(ranked(List.of(a1, a2, a3, b1)), ranked(List.of(b2, a3)));

        assertEquals(List.of(new PageResult("collection", "a", "url-a", RANK_1 + RANK_2, 1, RANK_1, 2, RANK_2),
            new PageResult("collection", "b", "url-b", RANK_2 + RANK_1, 2, RANK_2, 1, RANK_1)), pages);
    }

    @Test
    void pageFoundByOneSearchOnlyHasOneRank()
    {
        List<PageResult> pages = ReciprocalRankFusion.fusePages(ranked(List.of(page("a", "a1"))), List.of());

        assertEquals(List.of(new PageResult("collection", "a", "url-a", RANK_1, 1, RANK_1, null, null)), pages);
    }

    private static Context page(String document, String content)
    {
        return new Context("collection", document, null, "url-" + document, content, 0.5, null);
    }
}
