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
package org.xwiki.contrib.llm;

import org.xwiki.contrib.llm.openai.Context.Continuation;
import org.xwiki.stability.Unstable;

/**
 * The text of a chunk, as produced by a {@link ChunkingMethod}.
 * <p>
 * Neighbouring chunks of a document can be joined into one passage, without repeating what they share: the
 * {@code continuation} of a chunk says how. The text of both chunks is then the content of the chunk before, followed
 * by the separator of the continuation and the content of this chunk without its first
 * {@code prefixLength + continuation.overlapLength()} characters. A chunking method sets a continuation only where
 * this gives the text of both chunks exactly, each part once and with its structure intact. A continuation is only
 * used when the prefix of the chunk is the same as the one of the chunk before.
 *
 * @param content the complete text of the chunk: it is stored, indexed for keyword search and embedded as it is,
 *     including any context that the chunking method puts in front of the text taken from the document
 * @param prefixLength the length of the start of the content that the chunking method puts in front of the text taken
 *     from the document, such as the headings above it; 0 for none
 * @param continuation how the chunk continues the chunk before it, or {@code null} when it does not continue it, for
 *     instance for the first chunk of a document
 * @param posFirstChar the offset of the first character taken from the document, in the text of the document as
 *     the chunking method represents it; informational only
 * @param posLastChar the offset after the last character taken from the document, in the same text; informational
 *     only
 * @version $Id$
 * @since 1.0.2
 */
@Unstable
public record ChunkText(String content, int prefixLength, Continuation continuation, int posFirstChar,
    int posLastChar)
{
    /**
     * @param content the complete text of the chunk
     * @param prefixLength the length of the start of the content that the chunking method puts in front of the text
     * @param continuation how the chunk continues the chunk before it, or {@code null}
     * @param posFirstChar the offset of the first character taken from the document
     * @param posLastChar the offset after the last character taken from the document
     * @throws IllegalArgumentException if the prefix, or the prefix and the overlap, are longer than the content
     */
    public ChunkText
    {
        int repeatedLength = prefixLength + (continuation != null ? continuation.overlapLength() : 0);
        if (prefixLength < 0 || repeatedLength > content.length()) {
            throw new IllegalArgumentException(("The prefix [%s] and the overlap of the continuation [%s] must fit into"
                + " the content of [%s] characters").formatted(prefixLength, continuation, content.length()));
        }
    }

    /**
     * @param content the complete text of the chunk
     * @param prefixLength the length of the start of the content that the chunking method puts in front of the text
     * @param posFirstChar the offset of the first character taken from the document
     * @param posLastChar the offset after the last character taken from the document
     * @return the text of a chunk that does not continue the chunk before it
     */
    public static ChunkText notContinuing(String content, int prefixLength, int posFirstChar, int posLastChar)
    {
        return new ChunkText(content, prefixLength, null, posFirstChar, posLastChar);
    }
}
