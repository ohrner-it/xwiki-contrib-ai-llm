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

import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.internal.ContextPassages.JoinedPassage;
import org.xwiki.contrib.llm.internal.ContextPassages.PagePassages;
import org.xwiki.contrib.llm.internal.SearchResultsRenderer.Rendering;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.contrib.llm.rest.RAGTrace.Page;
import org.xwiki.contrib.llm.rest.RAGTrace.Passage;
import org.xwiki.contrib.llm.rest.RAGTrace.SearchResults;
import org.xwiki.contrib.llm.rest.RAGTrace.Use;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Unit tests for {@link SearchResultsRenderer}.
 *
 * @version $Id$
 */
class SearchResultsRendererTest
{
    private static final String TEMPLATE = "{{index}}:{{url}}:{{content}}";

    private static final String CONTENT_TEMPLATE = "{{content}}";

    /**
     * Ten sentences of 100 characters each, the space after the full stop included: 1000 characters, sentence ends
     * at 100, 200, ...
     */
    private static final String SENTENCES = ("A" + "b".repeat(97) + ". ").repeat(10);

    @Test
    void withoutMaximumEverythingIsRendered()
    {
        JoinedPassage a = passage("a", "alpha", 0);
        JoinedPassage b = passage("b", "beta", 1);

        Rendering rendering = new SearchResultsRenderer(TEMPLATE, null).render(List.of(page(a), page(b)));

        assertEquals("1:url-a:alpha\n2:url-b:beta\n", rendering.text());
        assertEquals(new SearchResults(null, 27, 5, 500, List.of(used(a), used(b)), List.of(a.context(), b.context())),
            rendering.searchResults());
    }

    @Test
    void passagesOfLowerRankedPagesAreLeftOutFirst()
    {
        JoinedPassage a1 = passage("a", "first", 2);
        JoinedPassage a2 = passage("a", "second", 0);
        JoinedPassage b = passage("b", "b", 1);

        // "1:url-a:first\n2:url-a:second\n" has 29 characters; page b would need 10 more.
        Rendering rendering = new SearchResultsRenderer(TEMPLATE, 30).render(List.of(page(a1, a2), page(b)));

        assertEquals("1:url-a:first\n2:url-a:second\n", rendering.text());
        assertEquals(List.of(Use.USED, Use.USED, Use.LEFT_OUT), uses(rendering));
    }

    @Test
    void passagesAreChosenByRankAndRenderedInDocumentOrder()
    {
        // In document order; the passage that comes last in the page is its best one.
        JoinedPassage x = passage("a", "x", 1);
        JoinedPassage w = passage("a", "w", 2);
        JoinedPassage y = passage("a", "y", 0);

        Rendering rendering = new SearchResultsRenderer(TEMPLATE, 20).render(List.of(page(x, w, y)));

        assertEquals("1:url-a:x\n2:url-a:y\n", rendering.text());
        assertEquals(List.of(Use.USED, Use.LEFT_OUT, Use.USED), uses(rendering));
    }

    @Test
    void renderedTemplateCountsForTheLength()
    {
        JoinedPassage a = passage("a", "alpha", 0);

        assertEquals(List.of(Use.USED), uses(new SearchResultsRenderer(TEMPLATE, 14).render(List.of(page(a)))));
        assertEquals(List.of(Use.CUT), uses(new SearchResultsRenderer(TEMPLATE, 13).render(List.of(page(a)))));
    }

    @Test
    void passageThatDoesNotFitIsLeftOutAndLaterPassagesThatFitAreUsed()
    {
        JoinedPassage a = passage("a", "aaaaaaaaaa", 0);
        JoinedPassage b = passage("b", "bb", 1);
        JoinedPassage c = passage("c", "c", 2);

        // "1:url-a:aaaaaaaaaa\n" has 19 characters, "1:url-b:bb\n" 11; with page c it would be 21. With 3 characters
        // left for the content of page a, it is not cut.
        Rendering rendering = new SearchResultsRenderer(TEMPLATE, 12).render(List.of(page(a), page(b), page(c)));

        assertEquals("1:url-b:bb\n", rendering.text());
        assertEquals(List.of(Use.LEFT_OUT, Use.USED, Use.LEFT_OUT), uses(rendering));
    }

    @Test
    void passageThatDoesNotFitIsCutAtTheEndOfASentenceWhenEnoughRoomIsLeft()
    {
        // Ten sentences of 100 characters each, the space after the full stop included.
        JoinedPassage a = passage("a", SENTENCES, 0);

        // 650 characters are left for the content; the sixth sentence ends at 600.
        Rendering rendering = new SearchResultsRenderer(CONTENT_TEMPLATE, 651).render(List.of(page(a)));

        String start = SENTENCES.substring(0, 599);
        assertEquals(start + "\n", rendering.text());
        assertEquals(600, rendering.searchResults().length());
        assertEquals(new Passage(a.context(), a.chunks(), null, Use.CUT, 599),
            rendering.searchResults().pages().get(0).passages().get(0));
        assertEquals(List.of(withContent(a.context(), start)), rendering.searchResults().sent());
    }

    @Test
    void passagesAfterACutOneAreTakenWhenTheyFit()
    {
        JoinedPassage a = passage("a", SENTENCES, 0);
        // It fits into the 51 characters the cut leaves.
        JoinedPassage b = passage("b", "short", 1);

        Rendering rendering = new SearchResultsRenderer(CONTENT_TEMPLATE, 651).render(List.of(page(a), page(b)));

        assertEquals(SENTENCES.substring(0, 599) + "\nshort\n", rendering.text());
        assertEquals(List.of(Use.CUT, Use.USED), uses(rendering));
    }

    @Test
    void severalPassagesCanBeCut()
    {
        // Cut after its first paragraph, page a leaves 849 characters for the content of page b, which is cut at the
        // end of its eighth sentence.
        JoinedPassage a = passage("a", "c".repeat(1200) + "\n\n" + "d".repeat(2000), 0);
        JoinedPassage b = passage("b", SENTENCES, 1);

        Rendering rendering = new SearchResultsRenderer(CONTENT_TEMPLATE, 2051).render(List.of(page(a), page(b)));

        assertEquals("c".repeat(1200) + "\n" + SENTENCES.substring(0, 799) + "\n", rendering.text());
        assertEquals(List.of(Use.CUT, Use.CUT), uses(rendering));
    }

    @Test
    void passageIsCutWhenTheMinimumIsLeftForIt()
    {
        JoinedPassage a = passage("a", SENTENCES, 0);
        JoinedPassage b = passage("b", "short", 1);
        List<PagePassages> pages = List.of(page(a), page(b));

        // 500 characters left for the content of page a: it is cut at the end of its fifth sentence.
        Rendering atMinimum = new SearchResultsRenderer(CONTENT_TEMPLATE, 501).render(pages);
        // 499 characters left: it is left out.
        Rendering belowMinimum = new SearchResultsRenderer(CONTENT_TEMPLATE, 500).render(pages);

        assertEquals(List.of(Use.CUT, Use.LEFT_OUT), uses(atMinimum));
        assertEquals(SENTENCES.substring(0, 499) + "\n", atMinimum.text());
        assertEquals(List.of(Use.LEFT_OUT, Use.USED), uses(belowMinimum));
    }

    @Test
    void passagesThatFitBeforeTheCutOneAreUsed()
    {
        JoinedPassage a = passage("a", "short", 0);
        JoinedPassage b = passage("b", SENTENCES, 1);

        // "short\n" leaves 645 characters, 644 of them for the content of page b: its sixth sentence ends at 600.
        Rendering rendering = new SearchResultsRenderer(CONTENT_TEMPLATE, 651).render(List.of(page(a), page(b)));

        assertEquals("short\n" + SENTENCES.substring(0, 599) + "\n", rendering.text());
        assertEquals(List.of(Use.USED, Use.CUT), uses(rendering));
    }

    @Test
    void roomIsCountedForEachPassage()
    {
        // With its long URL, 399 characters are left for the content of page a: too few to cut it. Page b, with a
        // short URL, has 994: it is cut after its ninth sentence.
        JoinedPassage a = passage("a", "u".repeat(600), null, SENTENCES, 0);
        JoinedPassage b = passage("b", SENTENCES, 1);

        Rendering rendering = new SearchResultsRenderer("{{url}}{{content}}", 1000).render(List.of(page(a), page(b)));

        assertEquals("url-b" + SENTENCES.substring(0, 899) + "\n", rendering.text());
        assertEquals(List.of(Use.LEFT_OUT, Use.CUT), uses(rendering));
    }

    @Test
    void cutCountsTheLineBreakAddedAfterTheContent()
    {
        // The template ends with a line break only when the content is empty; otherwise one is added after it.
        String content = "c".repeat(1000);
        JoinedPassage a = passage("a", content, 0);

        Rendering rendering = new SearchResultsRenderer("{{url}}\n{{content}}", 657).render(List.of(page(a)));

        // "url-a\n" and the line break after the content leave 650 characters, cut without a boundary.
        assertEquals("url-a\n" + content.substring(0, 650) + "\n", rendering.text());
        assertEquals(657, rendering.searchResults().length());
    }

    @Test
    void cutPrefersTheLastLineBreakToALaterSentenceEnd()
    {
        // Six lines of 99 characters, then sentences of 20 characters: the last sentence end within the 650
        // characters left is at 640, the last line break at 599.
        String content = ("a".repeat(99) + "\n").repeat(6) + ("A" + "b".repeat(17) + ". ").repeat(20);
        JoinedPassage a = passage("a", content, 0);

        Rendering rendering = new SearchResultsRenderer(CONTENT_TEMPLATE, 651).render(List.of(page(a)));

        assertEquals(content.substring(0, 599) + "\n", rendering.text());
    }

    @Test
    void cutWithoutASentenceEndOrALineBreakFallsBackToTheLastSpace()
    {
        String words = "word ".repeat(200);
        JoinedPassage a = passage("a", words, 0);

        Rendering rendering = new SearchResultsRenderer(CONTENT_TEMPLATE, 651).render(List.of(page(a)));

        // The last space within the 650 characters is at 649.
        assertEquals(words.substring(0, 649) + "\n", rendering.text());
    }

    @Test
    void cutKeepsAtLeastHalfTheRoom()
    {
        // The only sentence end and the only space come before half of the 650 characters left.
        String content = "A" + "b".repeat(97) + ". " + "c".repeat(900);
        JoinedPassage a = passage("a", content, 0);

        Rendering rendering = new SearchResultsRenderer(CONTENT_TEMPLATE, 651).render(List.of(page(a)));

        assertEquals(content.substring(0, 650) + "\n", rendering.text());
    }

    @Test
    void cutFindsTheEndOfAChineseSentence()
    {
        // A hundred sentences of ten characters, without spaces.
        String sentences = ("文".repeat(9) + "。").repeat(100);
        JoinedPassage a = passage("a", "url-a", "zh", sentences, 0);

        Rendering rendering = new SearchResultsRenderer(CONTENT_TEMPLATE, 656).render(List.of(page(a)));

        assertEquals(sentences.substring(0, 650) + "\n", rendering.text());
    }

    @Test
    void bestPassageIsCutWhenNoPassageFits()
    {
        JoinedPassage a = passage("a", "abcdefghij", 0);
        JoinedPassage b = passage("b", "bcdefghijk", 1);

        Rendering rendering = new SearchResultsRenderer("{{index}}:{{content}}", 8).render(List.of(page(a), page(b)));

        assertEquals("1:abcde\n", rendering.text());
        Page first = rendering.searchResults().pages().get(0);
        assertEquals(new Passage(a.context(), a.chunks(), null, Use.CUT, 5), first.passages().get(0));
        assertEquals(List.of(Use.CUT, Use.LEFT_OUT), uses(rendering));
        assertEquals(List.of(withContent(a.context(), "abcde")), rendering.searchResults().sent());
        assertEquals(8, rendering.searchResults().length());
    }

    @Test
    void cutKeepsCharactersOutsideTheBasicPlaneWhole()
    {
        // The emoji takes two chars; a cut after 3 chars would split it.
        JoinedPassage a = passage("a", "ab😀cd", 0);

        Rendering rendering = new SearchResultsRenderer(CONTENT_TEMPLATE, 4).render(List.of(page(a)));

        assertEquals("ab\n", rendering.text());
    }

    @Test
    void templateLongerThanTheMaximumKeepsTheFirstCharactersOfTheBestPassage()
    {
        JoinedPassage a = passage("a", "abcdefghij", 0);

        Rendering rendering =
            new SearchResultsRenderer("<document>{{content}}</document>", 5).render(List.of(page(a)));

        // Never an empty context when something was found: the length shows the overrun.
        assertEquals("<document>abcde</document>\n", rendering.text());
        assertEquals(27, rendering.searchResults().length());
        assertEquals(5, rendering.searchResults().maxLength());
    }

    @Test
    void passageShorterThanTheMaximumWithATemplateLongerThanItIsKeptWhole()
    {
        JoinedPassage a = passage("a", "abc", 0);

        Rendering rendering =
            new SearchResultsRenderer("<document>{{content}}</document>", 5).render(List.of(page(a)));

        assertEquals("<document>abc</document>\n", rendering.text());
        assertEquals(List.of(Use.USED), uses(rendering));
    }

    @Test
    void contentHoldingAPlaceholderIsKept()
    {
        JoinedPassage a = passage("a", "see {{index}} and {{url}}", 0);

        assertEquals("1:url-a:see {{index}} and {{url}}\n",
            new SearchResultsRenderer(TEMPLATE, null).render(List.of(page(a))).text());
    }

    @Test
    void nothingFoundRendersTheNoResultText()
    {
        Rendering rendering = new SearchResultsRenderer(TEMPLATE, 10).render(List.of());

        assertEquals("No similar content found.", rendering.text());
        assertEquals(new SearchResults(10, 25, 5, 500, List.of(), List.of()), rendering.searchResults());
    }

    private static List<Use> uses(Rendering rendering)
    {
        return rendering.searchResults().pages().stream().flatMap(page -> page.passages().stream()).map(Passage::use)
            .toList();
    }

    private static Page used(JoinedPassage passage)
    {
        Context context = passage.context();
        return new Page(context.collectionId(), context.documentId(), context.url(), List.of(
            new Passage(context, passage.chunks(), null, Use.USED, context.content().length())), List.of());
    }

    private static PagePassages page(JoinedPassage... passages)
    {
        Context context = passages[0].context();
        return new PagePassages(context.collectionId(), context.documentId(), context.url(), List.of(passages),
            List.of());
    }

    private static JoinedPassage passage(String document, String content, int rank)
    {
        return passage(document, "url-" + document, null, content, rank);
    }

    private static JoinedPassage passage(String document, String url, String language, String content, int rank)
    {
        Context context = new Context("collection", document, language, url, content, 0.5, null, rank, 0, null);
        return new JoinedPassage(context, List.of(context), null, rank);
    }

    private static Context withContent(Context context, String content)
    {
        return new Context(context.collectionId(), context.documentId(), context.language(), context.url(), content,
            context.similarityScore(), context.vector(), context.chunkIndex(), context.prefixLength(),
            context.continuation());
    }
}
