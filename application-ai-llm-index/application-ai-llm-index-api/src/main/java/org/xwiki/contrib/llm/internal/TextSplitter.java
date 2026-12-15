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
import java.util.OptionalInt;

import org.apache.commons.lang3.LocaleUtils;
import org.apache.commons.lang3.StringUtils;
import org.xwiki.contrib.llm.openai.Context.Continuation;

/**
 * Splits a text that is too long for one chunk into pieces of at most a maximum length, preferring to cut at the last
 * empty line, then line break, sentence end and space that keeps more than half of the new text that fits into the
 * piece, and cutting anywhere otherwise. Consecutive pieces overlap by up to the overlap length, see
 * {@link #getOverlapStart(String, int, int, int)}.
 *
 * @version $Id$
 * @since 1.0.2
 */
final class TextSplitter
{
    private static final List<String> SEPARATORS = List.of("\n\n", "\n");

    private static final char SPACE = ' ';

    private static final char NEW_LINE = '\n';

    /**
     * A piece of the text.
     *
     * @param text the text of the piece, without surrounding whitespace
     * @param start the offset of the piece in the text, surrounding whitespace included
     * @param end the offset after the piece in the text, surrounding whitespace included
     * @param continuation how the piece continues the piece before it, see
     *     {@link org.xwiki.contrib.llm.ChunkText#continuation()}; {@code null} for the first piece
     */
    record Piece(String text, int start, int end, Continuation continuation)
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
        return split(text, 0);
    }

    /**
     * @param text the text to split
     * @param leadLength the length of the start of the text that repeats the end of the chunk before, including the
     *     separator after it: like the overlap of the other pieces, it does not count as new text, of which a piece
     *     keeps more than half of what fits beside it
     * @return the pieces of the text, in order; a text that fits is one piece
     */
    List<Piece> split(String text, int leadLength)
    {
        BreakIterator sentences = BreakIterator.getSentenceInstance(this.locale);
        sentences.setText(text);
        List<Piece> pieces = new ArrayList<>();
        int start = 0;
        // The length of the start of the piece that repeats the text before it.
        int repeated = leadLength;
        // The offset after the text of the piece before, without the whitespace after it.
        int previousTextEnd = -1;
        while (start < text.length()) {
            int end = Math.min(start + this.maxLength, text.length());
            if (end < text.length()) {
                end = findEnd(text, start, end, start + repeated + (this.maxLength - repeated) / 2, sentences);
            }
            String withWhitespace = text.substring(start, end);
            String pieceText = withWhitespace.strip();
            if (!pieceText.isEmpty()) {
                int textStart = start + withWhitespace.length() - withWhitespace.stripLeading().length();
                Continuation continuation =
                    previousTextEnd < 0 ? null : getContinuation(text, previousTextEnd, textStart);
                pieces.add(new Piece(pieceText, start, end, continuation));
                previousTextEnd = textStart + pieceText.length();
            }
            int nextStart = end < text.length() ? getOverlapStart(text, start, end, this.overlap, sentences) : end;
            repeated = end - nextStart;
            start = nextStart;
        }
        return pieces;
    }

    /**
     * @return a piece starting at {@code textStart} continues the piece before, ending at {@code previousTextEnd}: it
     *     repeats the text between both offsets, or it follows the whitespace between them
     */
    private static Continuation getContinuation(String text, int previousTextEnd, int textStart)
    {
        return textStart < previousTextEnd ? new Continuation("", previousTextEnd - textStart)
            : new Continuation(text.substring(previousTextEnd, textStart), 0);
    }

    /**
     * @param language the language of a text, as a locale string ({@code en}, {@code pt_BR}), or {@code null}
     * @return the locale whose rules find the ends of sentences in the text; the root locale, whose rules work for
     *     most languages, when the language is unknown or invalid
     */
    static Locale getLocale(String language)
    {
        try {
            return StringUtils.isBlank(language) ? Locale.ROOT : LocaleUtils.toLocale(language);
        } catch (IllegalArgumentException e) {
            return Locale.ROOT;
        }
    }

    /**
     * Finds where to cut a text: at the last of these boundaries after the offset {@code minimum}, in this order of
     * preference: after an empty line, after a line break, at the end of a sentence, after a space; otherwise at
     * {@code end}.
     *
     * @param text the text to cut
     * @param start the offset where the part to cut starts
     * @param end the offset after which the part must not extend, at most the length of the text
     * @param minimum the offset the cut has to be after
     * @param sentences a sentence {@link BreakIterator} whose text is {@code text}
     * @return the offset of the cut, after the separator or the space it is at
     */
    static int findEnd(String text, int start, int end, int minimum, BreakIterator sentences)
    {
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

    /**
     * Finds where to cut a text to its start: at the boundary {@link #findEnd(String, int, int, int, BreakIterator)}
     * prefers, keeping more than half of {@code length}.
     *
     * @param text the text to cut, longer than {@code length}
     * @param length the largest length of the start
     * @param locale the language of the text, for finding the ends of sentences
     * @return the length of the start: at the end of a paragraph, line, sentence or word where that keeps more than
     *     half of {@code length}, otherwise {@code length}; never within a character outside the basic multilingual
     *     plane
     */
    static int findCut(String text, int length, Locale locale)
    {
        BreakIterator sentences = BreakIterator.getSentenceInstance(locale);
        sentences.setText(text);
        int end = findEnd(text, 0, length, length / 2, sentences);
        return end > 0 && Character.isHighSurrogate(text.charAt(end - 1)) ? end - 1 : end;
    }

    /**
     * Finds where the overlap before a cut starts: at the first line start within the last {@code length} characters
     * before the cut (not counting whitespace before the cut), otherwise at the first sentence start, otherwise after
     * the first space; never within a word.
     *
     * @param text the text
     * @param start the start of the piece before the cut; the overlap starts after it
     * @param end the offset of the cut
     * @param length the maximum length of the overlap
     * @return the offset where the overlap starts, or {@code end} when there is none
     */
    int getOverlapStart(String text, int start, int end, int length)
    {
        BreakIterator sentences = BreakIterator.getSentenceInstance(this.locale);
        sentences.setText(text);
        return getOverlapStart(text, start, end, length, sentences);
    }

    private static int getOverlapStart(String text, int start, int end, int length, BreakIterator sentences)
    {
        int contentEnd = end;
        while (contentEnd > start && Character.isWhitespace(text.charAt(contentEnd - 1))) {
            contentEnd--;
        }
        int windowStart = Math.max(start + 1, contentEnd - length);
        return length > 0 && windowStart < contentEnd
            ? findOverlapStart(text, windowStart, contentEnd, sentences).orElse(end) : end;
    }

    private static OptionalInt findOverlapStart(String text, int windowStart, int contentEnd, BreakIterator sentences)
    {
        int lineStart = text.indexOf(NEW_LINE, windowStart - 1) + 1;
        // The text of the line, after the line breaks of an empty line and the indentation.
        while (lineStart > 0 && lineStart < contentEnd && Character.isWhitespace(text.charAt(lineStart))) {
            lineStart++;
        }
        if (lineStart > 0 && lineStart < contentEnd) {
            return OptionalInt.of(lineStart);
        }
        int sentenceStart = sentences.following(windowStart - 1);
        if (sentenceStart != BreakIterator.DONE && sentenceStart < contentEnd) {
            return OptionalInt.of(sentenceStart);
        }
        int space = text.indexOf(SPACE, windowStart - 1);
        return space >= 0 && space + 1 < contentEnd ? OptionalInt.of(space + 1) : OptionalInt.empty();
    }
}
