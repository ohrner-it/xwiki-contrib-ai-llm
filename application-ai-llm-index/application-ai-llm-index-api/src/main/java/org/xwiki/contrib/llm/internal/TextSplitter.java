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

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Splits a text that is too long for one chunk into pieces of at most a maximum length, preferring to cut at the last
 * empty line, then line break, sentence end and space that keeps more than half the maximum length in the piece,
 * and cutting anywhere otherwise. Consecutive pieces overlap by up to the overlap length, starting after a space.
 *
 * @version $Id$
 * @since 1.0.1
 */
final class TextSplitter
{
    private static final List<String> SEPARATORS = List.of("\n\n", "\n");

    private static final char SPACE = ' ';

    /**
     * A piece of the text.
     *
     * @param text the text of the piece, without surrounding whitespace
     * @param start the offset of the piece in the text, surrounding whitespace included
     * @param end the offset after the piece in the text, surrounding whitespace included
     */
    record Piece(String text, int start, int end)
    {
    }

    private final int maxLength;

    private final int overlap;

    private final Locale locale;

    /**
     * @param maxLength the maximum length of a piece, at least 1
     * @param overlap the maximum length of the overlap between pieces, smaller than half the maximum length
     * @param locale the language of the text, for finding the ends of sentences
     */
    TextSplitter(int maxLength, int overlap, Locale locale)
    {
        this.maxLength = maxLength;
        this.overlap = overlap;
        this.locale = locale;
    }

    /**
     * @param text the text to split
     * @return the pieces of the text, in order; a text that fits is one piece
     */
    List<Piece> split(String text)
    {
        BreakIterator sentences = BreakIterator.getSentenceInstance(this.locale);
        sentences.setText(text);
        List<Piece> pieces = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + this.maxLength, text.length());
            if (end < text.length()) {
                end = findEnd(text, start, end, sentences);
            }
            String pieceText = text.substring(start, end).strip();
            if (!pieceText.isEmpty()) {
                pieces.add(new Piece(pieceText, start, end));
            }
            start = end < text.length() ? findNextStart(text, start, end) : end;
        }
        return pieces;
    }

    private int findEnd(String text, int start, int end, BreakIterator sentences)
    {
        int minimum = start + this.maxLength / 2;
        String window = text.substring(start, end);
        for (String separator : SEPARATORS) {
            int separatorIndex = window.lastIndexOf(separator);
            if (separatorIndex >= 0 && start + separatorIndex + separator.length() > minimum) {
                return start + separatorIndex + separator.length();
            }
        }
        int sentenceEnd = sentences.isBoundary(end) ? end : sentences.preceding(end);
        if (sentenceEnd > minimum) {
            return sentenceEnd;
        }
        int spaceIndex = window.lastIndexOf(SPACE);
        return spaceIndex >= 0 && start + spaceIndex + 1 > minimum ? start + spaceIndex + 1 : end;
    }

    private int findNextStart(String text, int start, int end)
    {
        int nextStart = end;
        if (this.overlap > 0) {
            int space = text.indexOf(SPACE, end - this.overlap);
            if (space >= 0 && space + 1 < end && space + 1 > start) {
                nextStart = space + 1;
            }
        }
        return nextStart;
    }
}
