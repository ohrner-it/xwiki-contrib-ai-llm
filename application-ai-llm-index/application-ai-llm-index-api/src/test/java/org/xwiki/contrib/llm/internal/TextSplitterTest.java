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

import java.util.Locale;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Unit tests for {@link TextSplitter}.
 *
 * @version $Id$
 */
class TextSplitterTest
{
    @Test
    void cutIsAfterTheLastParagraphThatKeepsMoreThanHalf()
    {
        assertEquals(6, TextSplitter.findCut("aaaa\n\nbbbbbbbb", 10, Locale.ROOT));
    }

    @Test
    void cutIsAtTheLengthWhenNoBoundaryKeepsMoreThanHalf()
    {
        assertEquals(10, TextSplitter.findCut("aa\n\nbbbbbbbbbbbb", 10, Locale.ROOT));
    }

    @Test
    void cutIsNeverWithinACharacterOutsideTheBasicMultilingualPlane()
    {
        // The emoji takes the indices 9 and 10.
        assertEquals(9, TextSplitter.findCut("a".repeat(9) + "\uD83D\uDE00bbb", 10, Locale.ROOT));
    }
}
