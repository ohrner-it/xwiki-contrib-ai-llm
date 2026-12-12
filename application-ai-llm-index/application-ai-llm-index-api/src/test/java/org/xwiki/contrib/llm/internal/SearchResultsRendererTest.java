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
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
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

    @Test
    void withoutMaximumEverythingIsRendered()
    {
        JoinedPassage a = passage("a", "alpha", 0);
        JoinedPassage b = passage("b", "beta", 1);

        Rendering rendering = new SearchResultsRenderer(TEMPLATE, null).render(List.of(page(a), page(b)));

        assertEquals("1:url-a:alpha\n2:url-b:beta\n", rendering.text());
        assertEquals(new SearchResults(null, 27, 5, List.of(used(a), used(b)), List.of(a.context(), b.context())),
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
    void bestPassageIsCutWhenItAloneIsTooLong()
    {
        JoinedPassage a = passage("a", "abcdefghij", 0);
        JoinedPassage b = passage("b", "b", 1);

        Rendering rendering = new SearchResultsRenderer("{{index}}:{{content}}", 8).render(List.of(page(a), page(b)));

        assertEquals("1:abcde\n", rendering.text());
        Page first = rendering.searchResults().pages().get(0);
        assertEquals(new Passage(a.context(), a.chunks(), null, Use.CUT, 5), first.passages().get(0));
        assertEquals(List.of(withContent(a.context(), "abcde")), rendering.searchResults().sent());
        assertEquals(8, rendering.searchResults().length());
    }

    @Test
    void cutKeepsCharactersOutsideTheBasicPlaneWhole()
    {
        // The emoji takes two chars; a cut after 3 chars would split it.
        JoinedPassage a = passage("a", "ab😀cd", 0);

        Rendering rendering = new SearchResultsRenderer("{{content}}", 4).render(List.of(page(a)));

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
    void nothingFoundRendersTheNoResultText()
    {
        Rendering rendering = new SearchResultsRenderer(TEMPLATE, 10).render(List.of());

        assertEquals("No similar content found.", rendering.text());
        assertEquals(new SearchResults(10, 25, 5, List.of(), List.of()), rendering.searchResults());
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
        Context context = new Context("collection", document, null, "url-" + document, content, 0.5, null, rank, 0,
            null);
        return new JoinedPassage(context, List.of(context), null, rank);
    }

    private static Context withContent(Context context, String content)
    {
        return new Context(context.collectionId(), context.documentId(), context.language(), context.url(), content,
            context.similarityScore(), context.vector(), context.chunkIndex(), context.prefixLength(),
            context.continuation());
    }
}
