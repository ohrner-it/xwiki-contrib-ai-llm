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
import org.xwiki.contrib.llm.HybridSearchTrace.Hit;
import org.xwiki.contrib.llm.HybridSearchTrace.LeftOut;
import org.xwiki.contrib.llm.openai.Context;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Unit tests for {@link PageLimit}.
 *
 * @version $Id$
 */
class PageLimitTest
{
    @Test
    void keepsTheHitsOfTheBestPages()
    {
        List<Hit> hits = List.of(hit("a", "a1"), hit("a", "a2"), hit("b", "b1"), hit("c", "c1"), hit("a", "a3"),
            hit("b", "b2"));

        List<Hit> limited = PageLimit.apply(hits, 2);

        // The pages a and b come first; all of their hits are kept, also those after the first hit of page c.
        assertEquals(List.of(hit("a", "a1"), hit("a", "a2"), hit("b", "b1"), leftOut(hit("c", "c1")), hit("a", "a3"),
            hit("b", "b2")), limited);
    }

    @Test
    void hitsBelowTheMinimumScoreDoNotMakeAPageCount()
    {
        Hit belowMinimum = new Hit(chunk("a", "a1"), LeftOut.BELOW_MINIMUM_SCORE, null);
        List<Hit> hits = List.of(belowMinimum, hit("b", "b1"), hit("c", "c1"), hit("a", "a2"));

        // Page a counts from its second hit only, after b; a hit below the minimum score keeps its reason.
        assertEquals(List.of(belowMinimum, hit("b", "b1"), hit("c", "c1"), leftOut(hit("a", "a2"))),
            PageLimit.apply(hits, 2));
    }

    @Test
    void pagesOfTheSameNameInOtherCollectionsAreOtherPages()
    {
        Hit other = new Hit(new Context("other", "a", null, "url", "x", 0.5, null), null, null);

        assertEquals(List.of(hit("a", "a1"), leftOut(other)), PageLimit.apply(List.of(hit("a", "a1"), other), 1));
    }

    @Test
    void fewerPagesThanTheLimitKeepsEveryHit()
    {
        List<Hit> hits = List.of(hit("a", "a1"), hit("b", "b1"));

        assertEquals(hits, PageLimit.apply(hits, 5));
    }

    private static Hit hit(String document, String content)
    {
        return new Hit(chunk(document, content), null, null);
    }

    private static Hit leftOut(Hit hit)
    {
        return new Hit(hit.context(), LeftOut.PAGE_LIMIT, null);
    }

    private static Context chunk(String document, String content)
    {
        return new Context("collection", document, null, "url-" + document, content, 0.5, null);
    }
}
