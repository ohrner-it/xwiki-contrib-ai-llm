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
import java.util.List;

import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.internal.ContextPassages.JoinedPassage;
import org.xwiki.contrib.llm.internal.ContextPassages.PagePassages;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.contrib.llm.openai.Context.Continuation;
import org.xwiki.contrib.llm.rest.RAGTrace.Separation;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Unit tests for {@link ContextPassages}.
 *
 * @version $Id$
 */
class ContextPassagesTest
{
    private static final Continuation CONTIGUOUS = new Continuation("", 0);

    @Test
    void keepsTheFiveBestChunksOfAPageInDocumentOrder()
    {
        // Ordered by rank; no chunk is the neighbour of another one.
        List<Context> chunks = List.of(chunk("a", 7), chunk("a", 1), chunk("a", 3), chunk("a", 5), chunk("a", 9),
            chunk("a", 11));

        PagePassages page = ContextPassages.of(chunks).get(0);

        assertEquals(List.of(1, 3, 5, 7, 9),
            page.passages().stream().map(passage -> passage.context().chunkIndex()).toList());
        assertEquals(List.of(chunk("a", 11)), page.leftOutChunks());
        // The rank of a passage is the position of its best chunk among the chunks found.
        assertEquals(List.of(1, 2, 3, 0, 4), page.passages().stream().map(JoinedPassage::rank).toList());
    }

    @Test
    void neighbouringChunksFormOnePassage()
    {
        Context second = new Context("collection", "a", "en", "url-a", "two", 0.9, null, 2, 0, CONTIGUOUS);
        Context first = new Context("collection", "a", "en", "url-a", "one ", 0.4, null, 1, 0, null);
        Context third = new Context("collection", "a", "en", "url-a", " three", 0.5, null, 3, 0, CONTIGUOUS);

        List<PagePassages> pages = ContextPassages.of(List.of(second, third, first));

        assertEquals(List.of(new PagePassages("collection", "a", "url-a", List.of(new JoinedPassage(
            new Context("collection", "a", "en", "url-a", "one two three", 0.9, null, 1, 0, null),
            List.of(first, second, third), null, 0)), List.of())), pages);
    }

    @Test
    void neighboursThatCannotBeJoinedSayWhy()
    {
        Context first = new Context("collection", "a", null, "url-a", "one", 0.5, null, 1, 0, null);
        Context notContinuing = new Context("collection", "a", null, "url-a", "two", 0.5, null, 2, 0, null);
        Context farther = new Context("collection", "a", null, "url-a", "four", 0.5, null, 4, 0, CONTIGUOUS);

        List<JoinedPassage> passages = ContextPassages.of(List.of(first, notContinuing, farther)).get(0).passages();

        assertEquals(List.of("one", "two", "four"), passages.stream().map(p -> p.context().content()).toList());
        // The chunk 4 is no neighbour of the chunk 2: there is nothing to explain.
        assertEquals(Arrays.asList(null, Separation.NOT_CONTINUED, null),
            passages.stream().map(JoinedPassage::separation).toList());
    }

    @Test
    void pagesKeepTheOrderOfTheirChunks()
    {
        List<PagePassages> pages = ContextPassages.of(List.of(chunk("b", 1), chunk("a", 1), chunk("b", 4)));

        assertEquals(List.of("b", "a"), pages.stream().map(PagePassages::documentId).toList());
        assertEquals(2, pages.get(0).passages().size());
    }

    @Test
    void nothingFoundGivesNoPage()
    {
        assertEquals(List.of(), ContextPassages.of(List.of()));
    }

    @Test
    void contentAnEarlierPageSendsIsNotRepeatedAndLeavesRoomForAnotherChunk()
    {
        Context sharedOnA = chunk("a", 1, "shared");
        List<Context> bestOfB = List.of(chunk("b", 1), chunk("b", 3), chunk("b", 5), chunk("b", 7), chunk("b", 9));
        List<Context> chunks = new ArrayList<>(List.of(sharedOnA, chunk("a", 3), chunk("b", 11, "shared")));
        chunks.addAll(bestOfB);

        List<PagePassages> pages = ContextPassages.of(chunks);

        assertEquals(List.of("shared", "a3"), contents(pages.get(0)));
        // The shared content is not repeated on page b, which sends its five other chunks and leaves none out.
        assertEquals(bestOfB.stream().map(Context::content).toList(), contents(pages.get(1)));
        assertEquals(List.of(), pages.get(1).leftOutChunks());
    }

    @Test
    void contentBeyondTheBestChunksOfAnEarlierPageIsSentWithALaterPage()
    {
        Context sharedOnA = chunk("a", 11, "shared");
        Context sharedOnB = chunk("b", 2, "shared");
        List<Context> chunks = List.of(chunk("a", 1), chunk("a", 3), chunk("a", 5), chunk("a", 7), chunk("a", 9),
            sharedOnA, chunk("b", 4), sharedOnB);

        List<PagePassages> pages = ContextPassages.of(chunks);

        assertEquals(List.of(sharedOnA), pages.get(0).leftOutChunks());
        assertEquals(List.of("shared", "b4"), contents(pages.get(1)));
    }

    @Test
    void pageWhoseChunksAreAllSentWithEarlierPagesIsLeftOut()
    {
        List<PagePassages> pages =
            ContextPassages.of(List.of(chunk("a", 1, "shared"), chunk("b", 5, "shared"), chunk("c", 1)));

        assertEquals(List.of("a", "c"), pages.stream().map(PagePassages::documentId).toList());
    }

    private static List<String> contents(PagePassages page)
    {
        return page.passages().stream().map(passage -> passage.context().content()).toList();
    }

    private static Context chunk(String document, int index, String content)
    {
        return new Context("collection", document, null, "url-" + document, content, 0.5, null, index, 0, null);
    }

    private static Context chunk(String document, int index)
    {
        return new Context("collection", document, null, "url-" + document, document + index, 0.5, null, index, 0,
            null);
    }
}
