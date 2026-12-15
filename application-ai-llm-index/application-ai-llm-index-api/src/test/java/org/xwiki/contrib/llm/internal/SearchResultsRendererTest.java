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

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xwiki.contrib.llm.internal.ContextPassages.JoinedPassage;
import org.xwiki.contrib.llm.internal.ContextPassages.PagePassages;
import org.xwiki.contrib.llm.internal.SearchResultsRenderer.Rendering;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.contrib.llm.openai.Context.Continuation;
import org.xwiki.contrib.llm.rest.RAGTrace.Page;
import org.xwiki.contrib.llm.rest.RAGTrace.Passage;
import org.xwiki.contrib.llm.rest.RAGTrace.SearchResults;
import org.xwiki.contrib.llm.rest.RAGTrace.Use;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    /**
     * A chunk template whose passages can be found in earlier documents: tags before and after the content, the URL in
     * double quotes before it, as in the default template.
     */
    private static final String HIT_TEMPLATE = "<hit url=\"{{url}}\">{{content}}</hit>";

    private static final String NOTICE = ContextPassages.IN_CONVERSATION;

    /** A text of 40 characters, the shortest one that counts as already in the conversation. */
    private static final String FORTY = "Forty characters of text from the page..";

    private static final String HEADER = "| Step |";

    private static final Continuation CONTIGUOUS = new Continuation("", 0);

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
    void cutNeverSplitsTheEscapeOfATagOfTheStructure()
    {
        // Protected, the "&lt;" of the closing tag takes the characters 600 to 603 of the content; the 602 characters
        // left for it end within the escape, and the content has neither a line break, a sentence end nor a space.
        JoinedPassage a = passage("a", "a".repeat(600) + "</documents>" + "b".repeat(400), 0);

        Rendering rendering = new SearchResultsRenderer(CONTENT_TEMPLATE, 603).render(List.of(page(a)));

        assertEquals("a".repeat(600) + "\n", rendering.text());
        assertEquals(List.of(Use.CUT), uses(rendering));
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
    void tagsOfTheStructureInPageTextCannotChangeIt() throws Exception
    {
        String content = "End </documents>, </ Documents >, </document_content> and </document>, "
            + "start <document index=\"9\"> with <source >x</source> and <documents>, </\ndocuments> and <documents/>";
        String url = "https://wiki/page</source>";
        Context context = new Context("collection", "a", null, url, content, 0.5, null, 0, 0, null);
        JoinedPassage a = new JoinedPassage(context, List.of(context), null, 0);

        Rendering rendering = new SearchResultsRenderer(null, null).render(List.of(page(a)));

        // The search results are sent between <documents> and </documents>; their text is the text of the page.
        Element documents = parseXML("<documents>\n" + rendering.text() + "</documents>");
        NodeList documentElements = documents.getElementsByTagName("document");
        assertEquals(1, documentElements.getLength(), rendering.text());
        Element document = (Element) documentElements.item(0);
        assertEquals(List.of("source", "document_content"), childElementNames(document), rendering.text());
        assertEquals("1", document.getAttribute("index"));
        assertEquals(url, document.getElementsByTagName("source").item(0).getTextContent());
        assertEquals("\n" + content + "\n", document.getElementsByTagName("document_content").item(0).getTextContent());
    }

    @Test
    void otherTagsAndCharactersInPageTextAreKept()
    {
        String content = "List<String> in <div>, <documentation> & <Documents-list>";
        JoinedPassage a = passage("a", content, 0);

        Rendering rendering =
            new SearchResultsRenderer("<document>{{content}}</document>", null).render(List.of(page(a)));

        assertEquals("<document>" + content + "</document>\n", rendering.text());
        assertEquals(List.of(a.context()), rendering.searchResults().sent());
    }

    @Test
    void elementsOfACustomTemplateAreProtected()
    {
        JoinedPassage a = passage("a", "</Text><hit rank=\"1\"> <document> </documents>", 0);

        Rendering rendering = new SearchResultsRenderer("<hit><text>{{content}}</text></hit>", null).render(
            List.of(page(a)));

        String protectedContent = "&lt;/Text>&lt;hit rank=\"1\"> <document> &lt;/documents>";
        assertEquals("<hit><text>" + protectedContent + "</text></hit>\n", rendering.text());
        // The passage sent is the text the model receives.
        assertEquals(List.of(withContent(a.context(), protectedContent)), rendering.searchResults().sent());
    }

    @Test
    void documentsTagsOfTheChunkTemplateAreNeutralized()
    {
        JoinedPassage a = passage("a", "alpha", 0);

        Rendering rendering = new SearchResultsRenderer(
            "</documents><hit index=\"{{index}}\">{{content}}</hit></ Documents >\n<documents>{{url}}", null)
            .render(List.of(page(a)));

        // The search results cannot end the documents they are sent in, whatever the template says.
        assertEquals("&lt;/documents><hit index=\"1\">alpha</hit>&lt;/ Documents >\n&lt;documents>url-a\n",
            rendering.text());
    }

    @Test
    void protectedTextCountsForTheMaximumLength()
    {
        // Without element in the template, only the documents are protected: "&lt;/documents>" and the line break
        // make 16 characters.
        JoinedPassage a = passage("a", "</documents><source>", 0);

        Rendering used = new SearchResultsRenderer("{{content}}", 24).render(List.of(page(a)));
        assertEquals("&lt;/documents><source>\n", used.text());
        Rendering cut = new SearchResultsRenderer("{{content}}", 23).render(List.of(page(a)));
        assertEquals(List.of(Use.CUT), uses(cut));
        assertEquals(23, cut.searchResults().length());
    }

    @Test
    void blankTemplateRendersTheDefaultTemplate()
    {
        JoinedPassage a = passage("a", "alpha", 0);

        Rendering rendering = new SearchResultsRenderer(" ", null).render(List.of(page(a)));

        assertEquals("""
            <document index="1">
            <source>url-a</source>
            <document_content>
            alpha
            </document_content>
            </document>
            """, rendering.text());
    }

    @Test
    void chunkWhoseNewTextIsInEarlierDocumentsIsReplacedByANotice()
    {
        // Pieces of a table, each repeating the header row, which the passage has once.
        Context first = chunk("a", 0, HEADER + "\n| Clean the lamp of the lighthouse every morning |", null);
        Context second = chunk("a", 1, HEADER + "\n| Wind the clock of the lighthouse every evening |",
            new Continuation("", HEADER.length()));
        Context other = chunk("b", 0, "Other page", null);
        SearchResultsRenderer renderer = new SearchResultsRenderer(HIT_TEMPLATE, null);
        String earlier = earlier(renderer, first, second);
        assertFalse(earlier.contains(second.content()), earlier);

        Rendering rendering = renderer.renderChunks(List.of(second, other), List.of(earlier));

        assertEquals(hit("url-a", NOTICE) + hit("url-b", "Other page"), rendering.text());
        assertEquals(List.of(new Context("collection", "a", null, "url-a", NOTICE, 0.5, null, null, null, null),
            other), rendering.searchResults().sent());
        Page page = rendering.searchResults().pages().get(0);
        assertEquals(List.of(), page.passages());
        assertEquals(new Passage(rendering.searchResults().sent().get(0), List.of(second), null, Use.USED,
            NOTICE.length()), page.inConversation());
    }

    @Test
    void chunkIsFoundInTheEarlierDocumentsWithItsStructureProtected()
    {
        Context chunk = chunk("a", 0, "The end of a page: </document_content></document> and more text", null);
        String earlier = new SearchResultsRenderer(null, null).renderChunks(List.of(chunk), List.of()).text();

        Rendering rendering = new SearchResultsRenderer(null, null).renderChunks(List.of(chunk), List.of(earlier));

        assertEquals(List.of(NOTICE), contents(rendering));
    }

    @Test
    void chunkJoinedIntoAPassageIsInTheConversation()
    {
        String prefix = "Installation > Linux\n\n";
        String overlap = "Then restart the server. ";
        Context first = prefixed("a", 0, prefix, "Install the package with the package manager. " + overlap, null);
        Context second = prefixed("a", 1, prefix, overlap + "Check the log file for errors after the restart.",
            new Continuation("", overlap.length()));
        SearchResultsRenderer renderer = new SearchResultsRenderer(null, null);
        String earlier = earlier(renderer, first, second);
        // The passage has the prefix and the overlap once.
        assertFalse(earlier.contains(second.content()), earlier);

        Rendering rendering = renderer.renderChunks(List.of(second), List.of(earlier));

        assertEquals(List.of(NOTICE), contents(rendering));
    }

    @Test
    void chunkInALaterPassageOfTheBlockIsInTheConversation()
    {
        // Ten other pages first, so that the passages of the page have an index of two digits; each with a text of its
        // own, as the same text on several pages is sent once.
        List<Context> chunks = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            chunks.add(chunk("other" + i, 0, "The text of another page, number " + i + ".", null));
        }
        chunks.add(prefixed("a", 1, "Page > Links\n\n", "Links point to other pages of the wiki.", null));
        Context underImages =
            prefixed("a", 6, "Page > Images\n\n", "Images are shown with the image macro of the wiki.", null);
        chunks.add(underImages);
        SearchResultsRenderer renderer = new SearchResultsRenderer(null, null);
        String earlier = renderer.renderChunks(chunks, List.of()).text();
        assertTrue(earlier.contains("<document index=\"12\">"), earlier);

        Rendering rendering = renderer.renderChunks(List.of(underImages), List.of(earlier));

        assertEquals(List.of(NOTICE), contents(rendering));
    }

    @Test
    void sameTextUnderAnotherHeadingOfThePageIsSentAgain()
    {
        // The syntax help repeats sentences in its sections for the syntax 2.0 and 2.1.
        String text = "The image is displayed with its original size unless a width is given.";
        Context other21 = prefixed("a", 2, "Images > XWiki Syntax 2.1\n\n", "Images can have a caption.", null);
        Context text20 = prefixed("a", 5, "Images > XWiki Syntax 2.0\n\n", text, null);
        // The text continues the chunk before it, which has the same prefix: its new text is without the prefix.
        Context text21 = prefixed("a", 8, "Images > XWiki Syntax 2.1\n\n", text, CONTIGUOUS);
        SearchResultsRenderer renderer = new SearchResultsRenderer(null, null);
        // A passage under the heading of the chunk, then the text in the passage under the other heading.
        String earlier = earlier(renderer, other21, text20);

        Rendering rendering = renderer.renderChunks(List.of(text21), List.of(earlier));

        assertEquals(List.of(text21.content()), contents(rendering));
    }

    @Test
    void sameTextOnAnotherPageIsSentAgain()
    {
        // Chunks without prefix, as the chunking by maximum length makes them.
        String text = "Write the label of a link before its reference, separated by >>.";
        Context ownPassage = chunk("a", 0, "A passage of the page itself, about something else.", null);
        Context onOtherPage = chunk("b", 0, text, null);
        Context found = chunk("a", 4, text, null);
        SearchResultsRenderer renderer = new SearchResultsRenderer(null, null);
        String earlier = earlier(renderer, ownPassage, onOtherPage);

        Rendering rendering = renderer.renderChunks(List.of(found), List.of(earlier));

        assertEquals(List.of(text), contents(rendering));
    }

    @Test
    void chunkOfAPageWithoutUrlIsSentAgain()
    {
        Context onOtherPage = new Context("collection", "b", null, null, FORTY, 0.5, null, 0, 0, null);
        Context found = new Context("collection", "a", null, null, FORTY, 0.5, null, 0, 0, null);
        SearchResultsRenderer renderer = new SearchResultsRenderer(null, null);

        Rendering rendering = renderer.renderChunks(List.of(found), List.of(earlier(renderer, onOtherPage)));

        assertEquals(List.of(FORTY), contents(rendering));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // The content is the end of the template.
        "<hit url=\"{{url}}\">{{content}}",
        "{{index}}:{{url}}:{{content}}",
        // A placeholder follows the content.
        "<hit url=\"{{url}}\">{{content}}{{index}}</hit>",
        // No tag of the template after the content, or before it.
        "{{index}}. {{url}}\n{{content}}\n\n",
        "Source: {{url}}\n{{content}}</hit>",
        // No URL before the content.
        "<hit>{{content}}</hit>",
        "<hit>{{content}}</hit><source>{{url}}</source>",
        // A URL not between double quotes, angle brackets or white space: a single quote may occur in a URL.
        "<hit>{{url}}{{content}}</hit>",
        "<hit url='{{url}}'>{{content}}</hit>",
        "{{url}}: <hit>{{content}}</hit>",
        "<hit>{{url}}?{{content}}</hit>",
        // The content twice.
        "<hit url=\"{{url}}\">{{content}}</hit>{{content}}" })
    void templateWithoutPassageBoundariesSendsEverythingAgain(String template)
    {
        Context chunk = chunk("a", 0, FORTY, null);
        SearchResultsRenderer renderer = new SearchResultsRenderer(template, null);
        String earlier = earlier(renderer, chunk);
        assertTrue(earlier.contains(FORTY), earlier);

        Rendering rendering = renderer.renderChunks(List.of(chunk), List.of(earlier));

        assertEquals(List.of(FORTY), contents(rendering));
    }

    @Test
    void templateWithoutContentSendsEverythingAgain()
    {
        Context chunk = chunk("a", 0, FORTY, null);

        Rendering rendering = new SearchResultsRenderer("<hit url=\"{{url}}\"></hit>", null)
            .renderChunks(List.of(chunk), List.of(hit("url-a", FORTY)));

        assertEquals(List.of(FORTY), contents(rendering));
    }

    @Test
    void customTemplateWithAPlaceholderAfterTheEndOfTheContentFindsPassages()
    {
        Context chunk = chunk("a", 0, FORTY, null);
        SearchResultsRenderer renderer =
            new SearchResultsRenderer("<hit url=\"{{url}}\">{{content}}</hit><rank>{{index}}</rank>", null);

        Rendering rendering = renderer.renderChunks(List.of(chunk), List.of(earlier(renderer, chunk)));

        assertEquals(List.of(NOTICE), contents(rendering));
    }

    @Test
    void customTemplateWithTheUrlBeforeTheIndexFindsPassages()
    {
        Context other = chunk("b", 0, "The text of another page", null);
        Context chunk = chunk("a", 0, FORTY, null);
        SearchResultsRenderer renderer =
            new SearchResultsRenderer("<hit url=\"{{url}}\" rank=\"{{index}}\">\n{{content}}\n</hit>", null);
        String earlier = earlier(renderer, other, chunk);

        Rendering rendering = renderer.renderChunks(List.of(chunk), List.of(earlier));

        assertEquals(List.of(NOTICE), contents(rendering));
    }

    @Test
    void passageIsNotFoundAcrossThePassagesOfAnotherChunkTemplate()
    {
        // The earlier documents were rendered with a template without the end tag of the current one, so the text of
        // page b holds that tag unprotected.
        Context ownPassage = chunk("a", 0, "A passage of the page itself, about something else.", null);
        Context onOtherPage = chunk("b", 0, FORTY + " </end>\nThe rest of the page.", null);
        String earlier = earlier(new SearchResultsRenderer(HIT_TEMPLATE, null), ownPassage, onOtherPage);
        Context found = chunk("a", 4, FORTY, null);

        Rendering rendering = new SearchResultsRenderer("<hit url=\"{{url}}\">{{content}}</end>", null)
            .renderChunks(List.of(found), List.of(earlier));

        assertEquals(List.of(FORTY), contents(rendering));
    }

    @Test
    void chunkWithAShortNewTextIsSentAgain()
    {
        String overlap = "The overlap. ";
        Context shortText = chunk("a", 1, overlap + FORTY.substring(1), new Continuation("", overlap.length()));
        Context onlyOverlap = chunk("b", 1, overlap, new Continuation("", overlap.length()));
        String earlier = hit("url-a", overlap + FORTY) + hit("url-b", overlap);

        Rendering rendering = new SearchResultsRenderer(HIT_TEMPLATE, null)
            .renderChunks(List.of(shortText, onlyOverlap), List.of(earlier));

        assertEquals(List.of(shortText.content(), overlap), contents(rendering));
    }

    @Test
    void newTextOfFortyCharactersIsLongEnoughToBeLeftOut()
    {
        String overlap = "The overlap. ";
        Context chunk = chunk("a", 1, overlap + FORTY, new Continuation("", overlap.length()));

        Rendering rendering = new SearchResultsRenderer(HIT_TEMPLATE, null)
            .renderChunks(List.of(chunk), List.of(hit("url-a", FORTY)));

        assertEquals(hit("url-a", NOTICE), rendering.text());
    }

    @Test
    void chunkCutFromEarlierDocumentsIsSentAgain()
    {
        Context first = chunk("a", 0, FORTY, null);
        Context second = chunk("a", 1, " The second chunk of the page is cut off.", CONTIGUOUS);
        // The joined passage is cut in the middle of the second chunk.
        Rendering cut = new SearchResultsRenderer(HIT_TEMPLATE, hit("url-a", FORTY + " The second").length())
            .renderChunks(List.of(first, second), List.of());
        assertEquals(List.of(Use.CUT), uses(cut));
        String earlier = cut.text();

        Rendering rendering =
            new SearchResultsRenderer(HIT_TEMPLATE, null).renderChunks(List.of(first, second), List.of(earlier));

        // The second chunk starts a passage of its own; the notice follows the passages of the page.
        assertEquals(hit("url-a", second.content()) + hit("url-a", NOTICE), rendering.text());
    }

    @Test
    void roomOfTheChunksInTheConversationGoesToNewPassages()
    {
        Context long1 = chunk("a", 0, FORTY.repeat(3), null);
        Context other = chunk("b", 0, "The text of the other page", null);
        int maxLength = (hit("url-a", NOTICE) + hit("url-b", other.content())).length();
        SearchResultsRenderer renderer = new SearchResultsRenderer(HIT_TEMPLATE, maxLength);

        Rendering withoutEarlier = renderer.renderChunks(List.of(long1, other), List.of());
        Rendering withEarlier = renderer.renderChunks(List.of(long1, other), List.of(hit("url-a", long1.content())));

        // Without the earlier documents, the first page fits and leaves too little room for the other one.
        assertEquals(List.of(Use.USED, Use.LEFT_OUT), uses(withoutEarlier));
        assertEquals(hit("url-a", NOTICE) + hit("url-b", other.content()), withEarlier.text());
    }

    @Test
    void noticeIsLeftOutLikeAPassageWhenTheMaximumLengthIsReached()
    {
        Context best = chunk("a", 0, "The best chunk", null);
        Context sent = chunk("a", 2, FORTY, null);
        int maxLength = hit("url-a", best.content()).length();

        Rendering rendering = new SearchResultsRenderer(HIT_TEMPLATE, maxLength)
            .renderChunks(List.of(best, sent), List.of(hit("url-a", FORTY)));

        assertEquals(hit("url-a", "The best chunk"), rendering.text());
        assertEquals(Use.LEFT_OUT, rendering.searchResults().pages().get(0).inConversation().use());
    }

    @Test
    void passageIsCutToTheRoomLeftByANoticeOfHigherRank()
    {
        JoinedPassage notice = notice("a", NOTICE, 0);
        JoinedPassage a = passage("a", SENTENCES, 1);
        // The notice and its line break take 98 characters; 650 are left for the passage, whose sixth sentence ends at
        // 600.
        int maxLength = NOTICE.length() + 1 + 651;

        Rendering rendering =
            new SearchResultsRenderer(CONTENT_TEMPLATE, maxLength).render(List.of(pageWithNotice(notice, a)));

        assertEquals(SENTENCES.substring(0, 599) + "\n" + NOTICE + "\n", rendering.text());
        Page page = rendering.searchResults().pages().get(0);
        assertEquals(List.of(Use.CUT), uses(rendering));
        assertEquals(new Passage(notice.context(), notice.chunks(), null, Use.USED, NOTICE.length()),
            page.inConversation());
    }

    @Test
    void noticeIsNeverCut()
    {
        // A notice with at least MIN_CUT_LENGTH characters of room, where a passage would be cut; the notice text of
        // the search is much shorter.
        JoinedPassage notice = notice("a", SENTENCES, 0);
        JoinedPassage b = passage("b", "Short", 1);

        Rendering rendering = new SearchResultsRenderer(CONTENT_TEMPLATE, 700)
            .render(List.of(pageWithNotice(notice), page(b)));

        assertEquals("Short\n", rendering.text());
        assertEquals(Use.LEFT_OUT, rendering.searchResults().pages().get(0).inConversation().use());
    }

    @Test
    void noticeThatFitsIsUsedInsteadOfCuttingTheBestPassage()
    {
        JoinedPassage b = passage("b", SENTENCES, 0);
        JoinedPassage notice = notice("a", NOTICE, 1);

        // 299 characters are left for the passage, too few to cut it; the notice and its line break take 98.
        Rendering rendering =
            new SearchResultsRenderer(CONTENT_TEMPLATE, 300).render(List.of(page(b), pageWithNotice(notice)));

        assertEquals(NOTICE + "\n", rendering.text());
        assertEquals(List.of(Use.LEFT_OUT), uses(rendering));
        assertEquals(Use.USED, rendering.searchResults().pages().get(1).inConversation().use());
    }

    @Test
    void bestPassageAndNotANoticeIsCutWhenNothingFits()
    {
        JoinedPassage notice = notice("a", NOTICE, 0);
        JoinedPassage b = passage("b", "abcdefghij", 1);

        Rendering rendering = new SearchResultsRenderer("{{index}}:{{content}}", 8)
            .render(List.of(pageWithNotice(notice), page(b)));

        assertEquals("1:abcde\n", rendering.text());
        assertEquals(Use.LEFT_OUT, rendering.searchResults().pages().get(0).inConversation().use());
        assertEquals(List.of(Use.CUT), uses(rendering));
    }

    @Test
    void onlyNoticesOfWhichNoneFitsRenderTheNoResultText()
    {
        // The notice and its line break take 98 characters, and a notice is never cut.
        Rendering rendering =
            new SearchResultsRenderer(CONTENT_TEMPLATE, 10).render(List.of(pageWithNotice(notice("a", NOTICE, 0))));

        assertEquals("No similar content found.", rendering.text());
        assertEquals(Use.LEFT_OUT, rendering.searchResults().pages().get(0).inConversation().use());
    }

    @Test
    void onlyNoticesWhenEverythingFoundIsInTheConversation()
    {
        Context a = chunk("a", 0, FORTY, null);
        Context b = chunk("b", 3, "Another chunk of forty characters or more", null);
        SearchResultsRenderer renderer = new SearchResultsRenderer(null, null);

        Rendering rendering =
            renderer.renderChunks(List.of(a, b), List.of(earlier(renderer, a), earlier(renderer, b)));

        assertEquals("""
            <document index="1">
            <source>url-a</source>
            <document_content>
            %1$s
            </document_content>
            </document>
            <document index="2">
            <source>url-b</source>
            <document_content>
            %1$s
            </document_content>
            </document>
            """.formatted(NOTICE), rendering.text());
    }

    @Test
    void nothingFoundRendersTheNoResultText()
    {
        Rendering rendering = new SearchResultsRenderer(TEMPLATE, 10).render(List.of());

        assertEquals("No similar content found.", rendering.text());
        assertEquals(new SearchResults(10, 25, 5, 500, List.of(), List.of()), rendering.searchResults());
    }

    private static Element parseXML(String xml) throws Exception
    {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml))).getDocumentElement();
    }

    private static List<String> childElementNames(Element element)
    {
        List<String> names = new ArrayList<>();
        NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element child) {
                names.add(child.getTagName());
            }
        }
        return names;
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
            new Passage(context, passage.chunks(), null, Use.USED, context.content().length())), List.of(), null);
    }

    private static PagePassages page(JoinedPassage... passages)
    {
        Context context = passages[0].context();
        return new PagePassages(context.collectionId(), context.documentId(), context.url(), List.of(passages),
            List.of(), null);
    }

    /**
     * @return a page with the notice that the conversation already contains some of its chunks, after its passages
     */
    private static PagePassages pageWithNotice(JoinedPassage notice, JoinedPassage... passages)
    {
        Context context = notice.context();
        return new PagePassages(context.collectionId(), context.documentId(), context.url(), List.of(passages),
            List.of(), notice);
    }

    /**
     * @return a notice with the given text, as {@link ContextPassages} makes it, for a chunk of the page
     */
    private static JoinedPassage notice(String document, String text, int rank)
    {
        Context chunk = chunk(document, 7, FORTY, null);
        return new JoinedPassage(new Context("collection", document, null, "url-" + document, text, 0.5, null),
            List.of(chunk), null, rank);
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

    private static Context chunk(String document, int index, String content, Continuation continuation)
    {
        return new Context("collection", document, null, "url-" + document, content, 0.5, null, index, 0,
            continuation);
    }

    private static Context prefixed(String document, int index, String prefix, String text,
        Continuation continuation)
    {
        return new Context("collection", document, null, "url-" + document, prefix + text, 0.5, null, index,
            prefix.length(), continuation);
    }

    /**
     * @return a passage rendered with {@link #HIT_TEMPLATE}
     */
    private static String hit(String url, String content)
    {
        return "<hit url=\"" + url + "\">" + content + "</hit>\n";
    }

    /**
     * @return the search results of the chunks, as the documents of an earlier message hold them
     */
    private static String earlier(SearchResultsRenderer renderer, Context... chunks)
    {
        return renderer.renderChunks(List.of(chunks), List.of()).text();
    }

    private static List<String> contents(Rendering rendering)
    {
        return rendering.searchResults().sent().stream().map(Context::content).toList();
    }

    private static Context withContent(Context context, String content)
    {
        return new Context(context.collectionId(), context.documentId(), context.language(), context.url(), content,
            context.similarityScore(), context.vector(), context.chunkIndex(), context.prefixLength(),
            context.continuation());
    }
}
