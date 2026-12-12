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

import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.contrib.llm.rest.RAGTrace.Separation;

/**
 * Joins neighbouring chunks of a document into one passage, as their chunking method recorded it (see
 * {@link org.xwiki.contrib.llm.ChunkText}): the text both chunks share is kept once. The texts of the chunks are not
 * compared, except for their prefixes.
 *
 * @version $Id$
 * @since 1.0.2
 */
final class ChunkJoiner
{
    private ChunkJoiner()
    {
        // Utility class.
    }

    /**
     * @param previous a chunk
     * @param next the chunk after it in the same document
     * @return why the chunks cannot be joined, or {@code null} when they can
     */
    static Separation getSeparation(Context previous, Context next)
    {
        Separation result = null;
        if (previous.prefixLength() == null || next.prefixLength() == null) {
            result = Separation.NOT_INDEXED_FOR_JOINING;
        } else if (next.continuation() == null) {
            result = Separation.NOT_CONTINUED;
        } else if (!getPrefix(previous).equals(getPrefix(next))) {
            result = Separation.DIFFERENT_PREFIX;
        }
        return result;
    }

    /**
     * @param passage the text of the passage that ends with the chunk before the given one
     * @param next a chunk that can be joined to the chunk before it, see {@link #getSeparation(Context, Context)}
     * @return the text of the passage followed by the text of the chunk that is not in the passage yet
     */
    static String join(String passage, Context next)
    {
        return passage + next.continuation().separator()
            + next.content().substring(next.prefixLength() + next.continuation().overlapLength());
    }

    private static String getPrefix(Context chunk)
    {
        return chunk.content().substring(0, chunk.prefixLength());
    }
}
