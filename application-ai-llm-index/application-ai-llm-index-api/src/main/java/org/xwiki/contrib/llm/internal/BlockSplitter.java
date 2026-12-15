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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;

import org.apache.commons.lang3.StringUtils;
import org.xwiki.contrib.llm.internal.DocumentSections.Part;
import org.xwiki.contrib.llm.internal.TextSplitter.Piece;
import org.xwiki.contrib.llm.openai.Context.Continuation;
import org.xwiki.rendering.block.Block;
import org.xwiki.rendering.block.BulletedListBlock;
import org.xwiki.rendering.block.ListBLock;
import org.xwiki.rendering.block.NumberedListBlock;
import org.xwiki.rendering.block.TableBlock;
import org.xwiki.rendering.block.TableHeadCellBlock;
import org.xwiki.rendering.block.VerbatimBlock;

/**
 * Splits a content block that is too long for one chunk. Tables are split between rows and repeat their header row
 * (unless it takes more than half of a piece), lists are split between items and keep their numbering, verbatim blocks
 * are split between lines and fenced again: every piece is rendered as a complete block of its own, and repeats the
 * last rows, items or lines of the previous piece that fit into the overlap length. Other blocks, and rows, items or
 * lines that are too long by themselves, are split as text ({@link TextSplitter}).
 * <p>
 * The first piece can start with a lead, the end of the chunk before the block, so that the block overlaps with it.
 * <p>
 * The pieces of a table, list or verbatim block are all given the position of the whole block, the first one from the
 * start of its lead; the pieces of a text their position in it.
 * <p>
 * Each piece says how it continues the piece or chunk before it (see
 * {@link org.xwiki.contrib.llm.ChunkText#continuation()}): the first piece repeats its lead, or starts after an empty
 * line without one; the pieces of a text repeat their overlap or follow the whitespace before them. A piece of a table,
 * list or verbatim block continues the piece before only when it is exact: when the piece before, followed by this
 * piece without its repeated start (the header row and the repeated rows, items or lines), or by a line break and this
 * piece when nothing is repeated, renders the elements of both pieces as one block. Pieces of a verbatim block, which
 * are fenced again, do not continue each other.
 *
 * @version $Id$
 * @since 1.0.2
 */
final class BlockSplitter
{
    private static final String START = "start";

    private static final String EMPTY_LINE = "\n\n";

    private static final String NEW_LINE = "\n";

    private final IndexTextRenderer renderer;

    private final TextSplitter textSplitter;

    private final int maxLength;

    private final int overlap;

    /**
     * @param renderer the renderer of the pieces
     * @param textSplitter the splitter of text, for the same maximum length and overlap
     * @param maxLength the maximum length of a piece
     * @param overlap the maximum length of the rows, items or lines repeated from the previous piece
     */
    BlockSplitter(IndexTextRenderer renderer, TextSplitter textSplitter, int maxLength, int overlap)
    {
        this.renderer = renderer;
        this.textSplitter = textSplitter;
        this.maxLength = maxLength;
        this.overlap = overlap;
    }

    /**
     * @param part a content block whose text is longer than the maximum length
     * @param lead the end of the chunk before the block, to start the first piece with, or {@code null} for none; a
     *     table, list or verbatim block leaves it out when it leaves no room for the first row, item or line
     * @return the pieces of the block, in order
     */
    List<Piece> split(Part part, Part lead)
    {
        if (!isStructured(part.block())) {
            return splitText(part, lead);
        }
        Elements elements = getElements(part.block());
        boolean withLead = lead != null
            && (lead.text() + EMPTY_LINE + elements.render(0, 1)).length() <= this.maxLength;
        List<Piece> texts = group(elements, withLead ? lead.text() : null, this.maxLength);
        List<Piece> result = new ArrayList<>();
        for (int i = 0; i < texts.size(); i++) {
            Piece text = texts.get(i);
            result.add(new Piece(text.text(), i == 0 && withLead ? lead.start() : part.start(), part.end(),
                i == 0 ? getFirstContinuation(withLead ? lead : null) : text.continuation()));
        }
        return result;
    }

    /**
     * Split a table, list or verbatim block whose start fills the room left at the end of a chunk: the first piece
     * holds as many of its first rows, items or lines as fit into that room, the pieces after it are made and continue
     * each other as in {@link #split(Part, Part)}.
     *
     * @param part a table, list or verbatim block, see {@link #isStructured(Block)}
     * @param firstMaxLength the maximum length of the first piece
     * @return the pieces of the block, in order, all with the position of the whole block; empty when not even its
     *     first row, item or line fits into the first piece
     */
    List<Piece> splitStart(Part part, int firstMaxLength)
    {
        Elements elements = getElements(part.block());
        List<Piece> result = new ArrayList<>();
        if (elements.count() > 0 && elements.render(0, 1).length() <= firstMaxLength) {
            for (Piece piece : group(elements, null, firstMaxLength)) {
                result.add(new Piece(piece.text(), part.start(), part.end(), piece.continuation()));
            }
        }
        return result;
    }

    private Elements getElements(Block block)
    {
        Elements result;
        if (block instanceof TableBlock table) {
            result = getRows(table);
        } else if (block instanceof ListBLock list) {
            result = getItems(list);
        } else {
            result = getLines((VerbatimBlock) block);
        }
        return result;
    }

    /**
     * @param lead the lead the first piece starts with, or {@code null} for none
     * @return how the first piece of a block continues the chunk before the block: it repeats the lead, which is the
     *     end of that chunk, or it starts a new block after it
     */
    private static Continuation getFirstContinuation(Part lead)
    {
        return lead != null ? new Continuation("", lead.text().length()) : new Continuation(EMPTY_LINE, 0);
    }

    /**
     * @param block a content block, or {@code null}
     * @return whether the block is a table, a list or a code block, which are split between their rows, items or
     *     lines rather than as text
     */
    static boolean isStructured(Block block)
    {
        return block instanceof TableBlock || block instanceof ListBLock
            || block instanceof VerbatimBlock verbatim && !verbatim.isInline();
    }

    private List<Piece> splitText(Part part, Part lead)
    {
        String prefix = lead == null ? "" : lead.text() + EMPTY_LINE;
        List<Piece> pieces = this.textSplitter.split(prefix + part.text(), prefix.length());
        List<Piece> result = new ArrayList<>(pieces.size());
        for (Piece piece : pieces) {
            result.add(new Piece(piece.text(), toPosition(piece.start(), part, lead, prefix.length()),
                toPosition(piece.end(), part, lead, prefix.length()),
                result.isEmpty() ? getFirstContinuation(lead) : piece.continuation()));
        }
        return result;
    }

    /**
     * @param offset an offset in the text of the lead, the empty line and the block
     * @param textStart the offset of the block in that text
     * @return the offset in the text of the document
     */
    private static int toPosition(int offset, Part part, Part lead, int textStart)
    {
        return offset >= textStart ? part.start() + offset - textStart : Math.min(lead.start() + offset, lead.end());
    }

    private Elements getRows(TableBlock table)
    {
        List<Block> rows = table.getChildren();
        boolean repeatHeaderRow = rows.size() > 1 && !rows.get(0).getChildren().isEmpty()
            && rows.get(0).getChildren().stream().allMatch(TableHeadCellBlock.class::isInstance)
            && render(new TableBlock(copy(rows.subList(0, 1)), table.getParameters())).length() <= this.maxLength / 2;
        List<Block> headerRows = repeatHeaderRow ? rows.subList(0, 1) : List.of();
        List<Block> bodyRows = repeatHeaderRow ? rows.subList(1, rows.size()) : rows;
        return new Elements(bodyRows.size(), (first, last) -> {
            List<Block> pieceRows = new ArrayList<>(copy(headerRows));
            pieceRows.addAll(copy(bodyRows.subList(first, last)));
            return render(new TableBlock(pieceRows, table.getParameters()));
        }, index -> render(new TableBlock(copy(bodyRows.subList(index, index + 1)), table.getParameters())).length());
    }

    private Elements getItems(ListBLock list)
    {
        List<Block> items = list.getChildren();
        String start = list.getParameter(START);
        int startNumber = StringUtils.isNumeric(start) ? Integer.parseInt(start) : 1;
        RangeRenderer itemsRenderer = (first, last) -> {
            List<Block> pieceItems = copy(items.subList(first, last));
            Block pieceList;
            if (list instanceof NumberedListBlock) {
                Map<String, String> parameters = new HashMap<>(list.getParameters());
                parameters.put(START, String.valueOf(startNumber + first));
                pieceList = new NumberedListBlock(pieceItems, parameters);
            } else {
                pieceList = new BulletedListBlock(pieceItems, list.getParameters());
            }
            return render(pieceList);
        };
        return new Elements(items.size(), itemsRenderer, index -> itemsRenderer.render(index, index + 1).length());
    }

    private Elements getLines(VerbatimBlock verbatim)
    {
        List<String> lines = StringUtils.strip(verbatim.getProtectedString(), "\r\n").lines().toList();
        return new Elements(lines.size(), (first, last) -> render(new VerbatimBlock(
            String.join(NEW_LINE, lines.subList(first, last)), verbatim.getParameters(), false)),
            index -> lines.get(index).length());
    }

    private interface RangeRenderer
    {
        String render(int first, int last);
    }

    /**
     * The rows, items or lines of a block.
     *
     * @param count the number of elements
     * @param rangeRenderer renders the elements from the first (included) to the last (excluded) index as a block
     * @param lengths the length of the text of each element on its own, by index
     */
    private record Elements(int count, RangeRenderer rangeRenderer, IntUnaryOperator lengths)
    {
        String render(int first, int last)
        {
            return this.rangeRenderer.render(first, last);
        }
    }

    /**
     * A piece of whole elements.
     *
     * @param prefix the lead and the empty line after it that the piece starts with, or an empty string
     * @param first the index of the first element of the piece
     * @param last the index after the last element of the piece
     * @param text the text of the piece
     */
    private record ElementPiece(String prefix, int first, int last, String text)
    {
    }

    /**
     * Group consecutive elements, given by their index, into pieces that are as long as possible but not longer than
     * the maximum length (the first one than {@code firstMaxLength}), each one repeating the last elements of the
     * previous piece that fit into the overlap; a single element that is too long is split as text, without repeating
     * the elements before it.
     *
     * @param lead the text to start the first piece with, or {@code null}
     * @param firstMaxLength the maximum length of the first piece, at least the length of the first element; the pieces
     *     of an element split as text keep the maximum length
     * @return the pieces, with their continuation of the piece before; their positions are not set, and the first one
     *     has no continuation
     */
    private List<Piece> group(Elements elements, String lead, int firstMaxLength)
    {
        List<Piece> result = new ArrayList<>();
        String prefix = lead == null ? "" : lead + EMPTY_LINE;
        int pieceMaxLength = firstMaxLength;
        // The first element of the piece, repeated ones included, and the first element that is new in it.
        int first = 0;
        int next = 0;
        // The piece before, when it is made of whole elements, so that this one can continue it.
        ElementPiece previous = null;
        while (next < elements.count()) {
            ElementPiece piece = getPiece(elements, prefix, first, next, pieceMaxLength);
            // A piece without text, e.g. of an empty line of code, is no chunk.
            if (piece.text().isBlank()) {
                previous = null;
            } else if (piece.text().length() > pieceMaxLength) {
                // Neither the first nor the last piece of an element split as text are a block of whole elements.
                result.addAll(this.textSplitter.split(piece.text()));
                previous = null;
            } else {
                Continuation continuation = previous == null ? null : getContinuation(elements, previous, piece, next);
                result.add(new Piece(piece.text(), 0, 0, continuation));
                previous = piece;
            }
            first = getRepeatedStart(elements, piece.first(), piece.last());
            next = piece.last();
            prefix = "";
            pieceMaxLength = this.maxLength;
        }
        return result;
    }

    /**
     * @param first the index of the first element the piece can start with, repeated ones included
     * @param next the index of the first element that is new in the piece
     * @param maxLength the maximum length of the piece
     * @return the piece starting at the first element that leaves room for a new one, with as many new elements as fit
     */
    private ElementPiece getPiece(Elements elements, String prefix, int first, int next, int maxLength)
    {
        int start = first;
        int last = next + 1;
        String text = prefix + elements.render(start, last);
        // Repeated elements are left out as long as they leave no room for a new one.
        while (start < next && text.length() > maxLength) {
            start++;
            text = prefix + elements.render(start, last);
        }
        boolean longerFits = true;
        while (last < elements.count() && longerFits) {
            String longer = prefix + elements.render(start, last + 1);
            longerFits = longer.length() <= maxLength;
            if (longerFits) {
                text = longer;
                last++;
            }
        }
        return new ElementPiece(prefix, start, last, text);
    }

    /**
     * @return the index of the first of the last elements of a piece that fit into the overlap, separated by line
     *     breaks; {@code last} when none fits
     */
    private int getRepeatedStart(Elements elements, int first, int last)
    {
        int start = last;
        int length = 0;
        boolean fits = this.overlap > 0;
        while (start > first && fits) {
            int withPrevious = length + elements.lengths().applyAsInt(start - 1) + (start < last ? 1 : 0);
            fits = withPrevious <= this.overlap;
            if (fits) {
                length = withPrevious;
                start--;
            }
        }
        return start;
    }

    /**
     * @param previous the piece before
     * @param piece the piece
     * @param next the index of the first element that is new in the piece
     * @return how the piece continues the piece before, or {@code null} when no continuation gives the text of both
     *     pieces as one block
     */
    private Continuation getContinuation(Elements elements, ElementPiece previous, ElementPiece piece, int next)
    {
        // The header row, if any, and the repeated elements.
        String repeated = elements.render(piece.first(), next);
        Continuation result = null;
        if (piece.text().startsWith(repeated)) {
            // The elements of a block are separated by line breaks.
            String separator = repeated.isEmpty() ? NEW_LINE : "";
            String joined = previous.text() + separator + piece.text().substring(repeated.length());
            if (joined.equals(previous.prefix() + elements.render(previous.first(), piece.last()))) {
                result = new Continuation(separator, repeated.length());
            }
        }
        return result;
    }

    private static List<Block> copy(List<Block> blocks)
    {
        return blocks.stream().map(Block::clone).toList();
    }

    private String render(Block block)
    {
        return this.renderer.render(List.of(block));
    }
}
