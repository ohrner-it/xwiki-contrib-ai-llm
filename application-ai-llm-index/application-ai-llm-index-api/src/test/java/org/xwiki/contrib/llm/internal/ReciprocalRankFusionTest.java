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
import org.xwiki.contrib.llm.HybridSearchParameters;
import org.xwiki.contrib.llm.HybridSearchTrace;
import org.xwiki.contrib.llm.HybridSearchTrace.Hit;
import org.xwiki.contrib.llm.HybridSearchTrace.KeywordSearch;
import org.xwiki.contrib.llm.HybridSearchTrace.LeftOut;
import org.xwiki.contrib.llm.HybridSearchTrace.PageResult;
import org.xwiki.contrib.llm.HybridSearchTrace.Result;
import org.xwiki.contrib.llm.HybridSearchTrace.SemanticSearch;
import org.xwiki.contrib.llm.QuestionsSearchTrace;
import org.xwiki.contrib.llm.QuestionsSearchTrace.MergedPage;
import org.xwiki.contrib.llm.SearchQuestion;
import org.xwiki.contrib.llm.openai.Context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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

    private static final double RANK_3 = 1.0 / 63;

    /**
     * Limits of 5 pages for each search: at most 10 pages in the merged result.
     */
    private static final HybridSearchParameters PAGES = new HybridSearchParameters(5, 5, null, 0, true);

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

    @Test
    void mergedPageScoreIsTheSumOfItsScoresInTheQuestions()
    {
        Context a1 = page("a", "a1");
        Context b1 = page("b", "b1");
        Context c1 = page("c", "c1");
        // Question 1: page a first in both of its searches, page b second in one; question 2: page b first, page c
        // second, each in one search. The sums are those of a fusion of all four lists.
        HybridSearchTrace first = search(PAGES, List.of(result(a1, 2 * RANK_1), result(b1, RANK_2)),
            List.of(pageResult("a", 2 * RANK_1), pageResult("b", RANK_2)));
        HybridSearchTrace second = search(PAGES, List.of(result(b1, RANK_1), result(c1, RANK_2)),
            List.of(pageResult("b", RANK_1), pageResult("c", RANK_2)));

        QuestionsSearchTrace merged = ReciprocalRankFusion.mergeQuestions(List.of(first, second), PAGES);

        assertEquals(List.of(mergedPage("a", 2 * RANK_1, null, 2 * RANK_1, null),
            mergedPage("b", RANK_2 + RANK_1, null, RANK_2, RANK_1), mergedPage("c", RANK_2, null, null, RANK_2)),
            merged.pages());
        assertEquals(List.of(a1, b1, c1), merged.results());
        assertEquals(List.of(first, second), merged.searches());
    }

    @Test
    void pagesBeyondTheSumOfTheLimitsAreLeftOutWithTheirChunks()
    {
        HybridSearchParameters parameters = new HybridSearchParameters(1, 1, null, 0, true);
        Context a1 = page("a", "a1");
        Context b1 = page("b", "b1");
        Context c1 = page("c", "c1");
        HybridSearchTrace first = search(parameters, List.of(result(a1, RANK_1), result(b1, RANK_2)),
            List.of(pageResult("a", RANK_1), pageResult("b", RANK_2)));
        HybridSearchTrace second = search(parameters, List.of(result(c1, RANK_3)), List.of(pageResult("c", RANK_3)));

        QuestionsSearchTrace merged = ReciprocalRankFusion.mergeQuestions(List.of(first, second), parameters);

        assertEquals(List.of(mergedPage("a", RANK_1, null, RANK_1, null), mergedPage("b", RANK_2, null, RANK_2, null),
            mergedPage("c", RANK_3, LeftOut.PAGE_LIMIT, null, RANK_3)), merged.pages());
        assertEquals(List.of(a1, b1), merged.results());
    }

    @Test
    void bestPageOfEachQuestionIsKept()
    {
        HybridSearchParameters parameters = new HybridSearchParameters(1, 1, null, 0, true);
        HybridSearchTrace first = search(parameters, List.of(result(page("a", "a1"), RANK_1),
            result(page("b", "b1"), RANK_2)), List.of(pageResult("a", RANK_1), pageResult("b", RANK_2)));
        HybridSearchTrace second = search(parameters, List.of(result(page("c", "c1"), RANK_1)),
            List.of(pageResult("c", RANK_1)));

        QuestionsSearchTrace merged = ReciprocalRankFusion.mergeQuestions(List.of(first, second), parameters);

        assertEquals(List.of("a", "c", "b"), merged.pages().stream().map(MergedPage::documentId).toList());
        assertEquals(LeftOut.PAGE_LIMIT, merged.pages().get(2).leftOut());
    }

    @Test
    void chunksOfAPageFollowTheirMergedScore()
    {
        Context a1 = page("a", "a1");
        Context a2 = page("a", "a2");
        HybridSearchTrace first = search(PAGES, List.of(result(a1, RANK_1), result(a2, RANK_2)),
            List.of(pageResult("a", RANK_1)));
        HybridSearchTrace second = search(PAGES, List.of(result(a2, RANK_1)), List.of(pageResult("a", RANK_1)));

        QuestionsSearchTrace merged = ReciprocalRankFusion.mergeQuestions(List.of(first, second), PAGES);

        // a2 has RANK_2 + RANK_1, more than RANK_1 of a1.
        assertEquals(List.of(a2, a1), merged.results());
    }

    @Test
    void contentFoundByTwoQuestionsIsKeptOnceAsTheInstanceMetFirst()
    {
        Context fromFirst = page("a", "shared");
        Context fromSecond = new Context("collection", "a", null, "url-a", "shared", 0.9, null);
        HybridSearchTrace first = search(PAGES, List.of(result(fromFirst, RANK_1)), List.of(pageResult("a", RANK_1)));
        HybridSearchTrace second =
            search(PAGES, List.of(result(fromSecond, RANK_1)), List.of(pageResult("a", RANK_1)));

        QuestionsSearchTrace merged = ReciprocalRankFusion.mergeQuestions(List.of(first, second), PAGES);

        assertEquals(1, merged.results().size());
        assertSame(fromFirst, merged.results().get(0));
    }

    @Test
    void oneQuestionKeepsItsPagesAndResults()
    {
        Context a1 = page("a", "a1");
        Context b1 = page("b", "b1");
        HybridSearchTrace only = search(PAGES, List.of(result(b1, RANK_1), result(a1, RANK_2)),
            List.of(pageResult("b", RANK_1), pageResult("a", RANK_2)));

        QuestionsSearchTrace merged = ReciprocalRankFusion.mergeQuestions(List.of(only), PAGES);

        assertEquals(List.of(mergedPage("b", RANK_1, null, RANK_1), mergedPage("a", RANK_2, null, RANK_2)),
            merged.pages());
        assertEquals(List.of(b1, a1), merged.results());
    }

    @Test
    void chunkSearchesAreMergedByTheSumOfTheChunkScoresWithoutPages()
    {
        HybridSearchParameters chunks = new HybridSearchParameters(5, 5, null, 0, false);
        Context x = page("a", "x");
        Context y = page("b", "y");
        HybridSearchTrace first = search(chunks, List.of(result(x, RANK_1), result(y, RANK_2)), null);
        HybridSearchTrace second = search(chunks, List.of(result(y, RANK_1)), null);

        QuestionsSearchTrace merged = ReciprocalRankFusion.mergeQuestions(List.of(first, second), chunks);

        assertNull(merged.pages());
        assertEquals(List.of(y, x), merged.results());
    }

    /**
     * @return the search of a question with the given results and pages, whose semantic search found the contexts of
     *     the results, in their order
     */
    private static HybridSearchTrace search(HybridSearchParameters parameters, List<Result> results,
        List<PageResult> pages)
    {
        List<Hit> semanticHits = ranked(results.stream().map(Result::context).toList());
        return new HybridSearchTrace(SearchQuestion.of("question"), parameters, List.of("collection"), List.of(),
            new SemanticSearch(List.of(), semanticHits, 0, 0), null, results, pages);
    }

    /**
     * @return the search of a question whose semantic and keyword searches found the given hits, with the results and
     *     the pages the fusion gives for them
     */
    private static HybridSearchTrace question(HybridSearchParameters parameters, List<Hit> semanticHits,
        List<Hit> keywordHits)
    {
        List<Hit> semantic = ReciprocalRankFusion.rank(semanticHits);
        List<Hit> keyword = ReciprocalRankFusion.rank(keywordHits);
        return new HybridSearchTrace(SearchQuestion.of("question"), parameters, List.of("collection"), List.of(),
            new SemanticSearch(List.of(), semantic, 0, 0), new KeywordSearch("query", keyword, 0, 0),
            ReciprocalRankFusion.fuse(semantic, keyword), ReciprocalRankFusion.fusePages(semantic, keyword));
    }

    private static List<Hit> hits(Context... contexts)
    {
        return Arrays.stream(contexts).map(context -> new Hit(context, null, null)).toList();
    }

    @Test
    void contentOfAPageLeftOutByTheLimitIsKeptWithAnotherKeptPageThatFoundIt()
    {
        HybridSearchParameters parameters = new HybridSearchParameters(1, 1, null, 0, true);
        Context sharedOnA = page("a", "shared");
        Context sharedOnB = page("b", "shared");
        Context b2 = page("b", "b2");
        Context c1 = page("c", "c1");
        // Question 1: the shared content on page a (semantic) and on page b (keyword); the fusion keeps it once, as
        // the instance of page a. Question 2: page c first in both searches, page b second in the semantic one.
        HybridSearchTrace first = question(parameters, hits(sharedOnA), hits(sharedOnB));
        HybridSearchTrace second = question(parameters, hits(c1, b2), hits(c1));
        assertEquals(List.of(new Result(sharedOnA, 2 * RANK_1, 1, RANK_1, 1, RANK_1)), first.results());

        QuestionsSearchTrace merged = ReciprocalRankFusion.mergeQuestions(List.of(first, second), parameters);

        // Pages: c 2/61, b 1/61 + 1/62, a 1/61; the limit of 2 pages leaves out page a.
        assertEquals(List.of("c", "b", "a"), merged.pages().stream().map(MergedPage::documentId).toList());
        assertEquals(LeftOut.PAGE_LIMIT, merged.pages().get(2).leftOut());
        // The shared content stays, with page b, and keeps its score 2/61 from question 1, which puts it before b2
        // (1/62) on page b, as the merged result of question 1 shows it.
        assertEquals(List.of(c1, sharedOnB, b2), merged.results());
    }

    @Test
    void instanceOfAContentIsOrderedAmongTheChunksOfItsPageByTheSummedScoreOfTheContent()
    {
        Context b9 = page("b", "b9");
        Context b5 = page("b", "b5");
        Context sharedOnA = page("a", "shared");
        Context sharedOnB = page("b", "shared");
        // b9: 2/61; shared: 1/61 + 1/62 in question 2, with page a in the semantic search and page b in the keyword
        // search; b5: 1/61.
        HybridSearchTrace first = question(PAGES, hits(b9), hits(b9));
        HybridSearchTrace second = question(PAGES, hits(sharedOnA), hits(b5, sharedOnB));

        QuestionsSearchTrace merged = ReciprocalRankFusion.mergeQuestions(List.of(first, second), PAGES);

        assertEquals(List.of(b9, sharedOnB, b5, sharedOnA), merged.results());
    }

    @Test
    void contentRankedByBothSearchesOnOnePageIsTheInstanceOfTheSemanticSearch()
    {
        Context semantic = new Context("collection", "a", null, "url-a", "shared", 0.9, null);
        Context keyword = new Context("collection", "a", null, "url-a", "shared", 12.0, null);

        QuestionsSearchTrace merged =
            ReciprocalRankFusion.mergeQuestions(List.of(question(PAGES, hits(semantic), hits(keyword))), PAGES);

        assertEquals(1, merged.results().size());
        assertSame(semantic, merged.results().get(0));
    }

    @Test
    void contentFoundOnTwoKeptPagesIsKeptWithEach()
    {
        Context sharedOnA = page("a", "shared");
        Context sharedOnB = page("b", "shared");

        QuestionsSearchTrace merged = ReciprocalRankFusion.mergeQuestions(
            List.of(question(PAGES, hits(sharedOnA), hits(sharedOnB))), PAGES);

        assertEquals(List.of(sharedOnA, sharedOnB), merged.results());
    }

    @Test
    void contentIsFirstWithTheBestRankedPageThatFoundItEvenWhenMetLater()
    {
        Context sharedOnA = page("a", "shared");
        Context b0 = page("b", "b0");
        Context sharedOnB = page("b", "shared");

        // Page a is first in the semantic search only; page b second in it and first in the keyword search.
        QuestionsSearchTrace merged = ReciprocalRankFusion.mergeQuestions(
            List.of(question(PAGES, hits(sharedOnA, b0), hits(sharedOnB))), PAGES);

        assertEquals(List.of("b", "a"), merged.pages().stream().map(MergedPage::documentId).toList());
        assertEquals(List.of(sharedOnB, b0, sharedOnA), merged.results());
    }

    @Test
    void pageOfAHitThatDoesNotCountDoesNotGetItsContent()
    {
        Context sharedOnA = page("a", "shared");
        Context belowMinimumOnB = page("b", "shared");
        Context b1 = page("b", "b1");

        QuestionsSearchTrace merged = ReciprocalRankFusion.mergeQuestions(List.of(question(PAGES,
            List.of(new Hit(sharedOnA, null, null), new Hit(belowMinimumOnB, LeftOut.BELOW_MINIMUM_SCORE, null)),
            hits(b1))), PAGES);

        assertEquals(List.of(sharedOnA, b1), merged.results());
    }

    @Test
    void chunksOfAPageWithTheSameScoreKeepTheOrderInWhichTheirContentWasFirstMerged()
    {
        Context x = page("a", "x");
        Context y = page("a", "y");
        // Question 1 ranks y (1/62 + 1/61) before x (1/61), although its semantic search met x first; question 2
        // gives x 1/62: both have 1/61 + 1/62.
        HybridSearchTrace first = question(PAGES, hits(x, y), hits(y));
        HybridSearchTrace second = question(PAGES, hits(page("b", "b1"), x), List.of());

        QuestionsSearchTrace merged = ReciprocalRankFusion.mergeQuestions(List.of(first, second), PAGES);

        assertEquals(List.of(y, x), merged.results().subList(0, 2));
    }

    private static Result result(Context context, double score)
    {
        return new Result(context, score, null, null, null, null);
    }

    private static PageResult pageResult(String document, double score)
    {
        return new PageResult("collection", document, "url-" + document, score, null, null, null, null);
    }

    private static MergedPage mergedPage(String document, double score, LeftOut leftOut, Double... scores)
    {
        return new MergedPage("collection", document, "url-" + document, score, Arrays.asList(scores), leftOut);
    }
}
