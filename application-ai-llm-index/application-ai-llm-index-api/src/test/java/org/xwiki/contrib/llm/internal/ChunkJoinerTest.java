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

import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.contrib.llm.openai.Context.Continuation;
import org.xwiki.contrib.llm.rest.RAGTrace.Separation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Unit tests for {@link ChunkJoiner}.
 *
 * @version $Id$
 */
class ChunkJoinerTest
{
    private static final String PREFIX = "Page > A\n\n";

    @Test
    void continuationIsJoinedWithItsSeparatorWithoutItsOverlap()
    {
        Context previous = chunk(0, PREFIX + "One two three.", PREFIX.length(), null);
        Context next = chunk(1, PREFIX + "three. Four.", PREFIX.length(), new Continuation("", "three.".length()));

        assertNull(ChunkJoiner.getSeparation(previous, next));
        assertEquals(PREFIX + "One two three. Four.", ChunkJoiner.join(previous.content(), next));
    }

    @Test
    void continuationWithASeparatorStartsAfterIt()
    {
        Context next = chunk(1, PREFIX + "Second paragraph.", PREFIX.length(), new Continuation("\n\n", 0));

        assertEquals(PREFIX + "First paragraph.\n\nSecond paragraph.",
            ChunkJoiner.join(PREFIX + "First paragraph.", next));
    }

    @Test
    void chunkThatDoesNotContinueIsNotJoined()
    {
        Context previous = chunk(0, PREFIX + "One.", PREFIX.length(), null);
        Context next = chunk(1, PREFIX + "Two.", PREFIX.length(), null);

        assertEquals(Separation.NOT_CONTINUED, ChunkJoiner.getSeparation(previous, next));
    }

    @Test
    void chunksWithDifferentPrefixesAreNotJoined()
    {
        Context previous = chunk(0, PREFIX + "One.", PREFIX.length(), null);
        Context next = chunk(1, "Page > B\n\nTwo.", PREFIX.length(), new Continuation("\n\n", 0));

        assertEquals(Separation.DIFFERENT_PREFIX, ChunkJoiner.getSeparation(previous, next));
    }

    @Test
    void chunkIndexedBeforeThePrefixWasRecordedIsNotJoined()
    {
        Context previous = new Context("handbook", "doc", "en", "url", "One.", 0.5, null, 0, null, null);
        Context next = chunk(1, "Two.", 0, new Continuation("", 0));

        assertEquals(Separation.NOT_INDEXED_FOR_JOINING, ChunkJoiner.getSeparation(previous, next));
        assertEquals(Separation.NOT_INDEXED_FOR_JOINING, ChunkJoiner.getSeparation(next, previous));
    }

    @Test
    void newTextOfAContinuingChunkIsItsTextAfterThePrefixAndTheOverlap()
    {
        // A piece of a table repeats the header row of the table, which the passage has once, at its start.
        Context next = chunk(1, PREFIX + "| A |\n| 3 |", PREFIX.length(), new Continuation("", "| A |\n".length()));

        assertEquals("| 3 |", ChunkJoiner.getNewText(next));
    }

    @Test
    void newTextOfAChunkThatDoesNotContinueIsItsContent()
    {
        Context chunk = chunk(0, PREFIX + "One.", PREFIX.length(), null);

        assertEquals(PREFIX + "One.", ChunkJoiner.getNewText(chunk));
    }

    @Test
    void newTextOfAChunkIndexedBeforeThePrefixWasRecordedIsItsContent()
    {
        Context chunk = new Context("handbook", "doc", "en", "url", "One two.", 0.5, null, 1, null,
            new Continuation("", "One".length()));

        assertEquals("One two.", ChunkJoiner.getNewText(chunk));
    }

    private static Context chunk(int index, String content, int prefixLength, Continuation continuation)
    {
        return new Context("handbook", "doc", "en", "url", content, 0.5, null, index, prefixLength, continuation);
    }
}
