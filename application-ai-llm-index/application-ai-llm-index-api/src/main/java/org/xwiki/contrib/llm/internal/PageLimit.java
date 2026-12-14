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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.xwiki.contrib.llm.HybridSearchTrace.Hit;
import org.xwiki.contrib.llm.HybridSearchTrace.LeftOut;
import org.xwiki.contrib.llm.openai.Context;

/**
 * Keeps the results of a search that are in its best pages, when the limits of a hybrid search count pages.
 *
 * @version $Id$
 * @since 1.0.2
 */
final class PageLimit
{
    private PageLimit()
    {
        // Utility class.
    }

    /**
     * @param hits the results of a search, best first
     * @param limit the number of pages to keep
     * @return the results, those that count but are not in one of the best pages marked as left out
     *     ({@link LeftOut#PAGE_LIMIT}); the pages are ranked by their best result that counts
     */
    static List<Hit> apply(List<Hit> hits, int limit)
    {
        Set<List<String>> bestPages = new HashSet<>();
        for (Hit hit : hits) {
            if (hit.leftOut() == null && bestPages.size() < limit) {
                bestPages.add(getPage(hit.context()));
            }
        }
        return hits.stream()
            .map(hit -> hit.leftOut() == null && !bestPages.contains(getPage(hit.context()))
                ? new Hit(hit.context(), LeftOut.PAGE_LIMIT, null) : hit)
            .toList();
    }

    /**
     * @param chunk a chunk
     * @return what identifies the page of the chunk: its collection and its document; the same document in another
     *     collection is another page
     */
    static List<String> getPage(Context chunk)
    {
        return Arrays.asList(chunk.collectionId(), chunk.documentId());
    }
}
