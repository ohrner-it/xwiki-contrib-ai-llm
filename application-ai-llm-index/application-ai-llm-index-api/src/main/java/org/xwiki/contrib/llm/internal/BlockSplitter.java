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

import org.apache.commons.lang3.StringUtils;
import org.xwiki.contrib.llm.internal.DocumentSections.Part;
import org.xwiki.contrib.llm.internal.TextSplitter.Piece;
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
 * are split between lines and fenced again: every piece is rendered as a complete block of its own. Other blocks, and
 * rows, items or lines that are too long by themselves, are split as text ({@link TextSplitter}).
 * <p>
 * The pieces of a table, list or verbatim block are all given the position of the whole block, the pieces of a text
 * their position in it.
 *
 * @version $Id$
 * @since 1.0.1
 */
final class BlockSplitter
{
    private static final String START = "start";

    private final IndexTextRenderer renderer;

    private final TextSplitter textSplitter;

    private final int maxLength;

    /**
     * @param renderer the renderer of the pieces
     * @param textSplitter the splitter of text, for the same maximum length
     * @param maxLength the maximum length of a piece
     */
    BlockSplitter(IndexTextRenderer renderer, TextSplitter textSplitter, int maxLength)
    {
        this.renderer = renderer;
        this.textSplitter = textSplitter;
        this.maxLength = maxLength;
    }

    /**
     * @param part a content block whose text is longer than the maximum length
     * @return the pieces of the block, in order
     */
    List<Piece> split(Part part)
    {
        List<String> texts;
        if (part.block() instanceof TableBlock table) {
            texts = splitTable(table);
        } else if (part.block() instanceof ListBLock list) {
            texts = splitList(list);
        } else if (part.block() instanceof VerbatimBlock verbatim && !verbatim.isInline()) {
            texts = splitVerbatim(verbatim);
        } else {
            return this.textSplitter.split(part.text()).stream()
                .map(piece -> new Piece(piece.text(), part.start() + piece.start(), part.start() + piece.end()))
                .toList();
        }
        return texts.stream().map(text -> new Piece(text, part.start(), part.end())).toList();
    }

    private List<String> splitTable(TableBlock table)
    {
        List<Block> rows = table.getChildren();
        boolean repeatHeaderRow = rows.size() > 1 && !rows.get(0).getChildren().isEmpty()
            && rows.get(0).getChildren().stream().allMatch(TableHeadCellBlock.class::isInstance)
            && render(new TableBlock(copy(rows.subList(0, 1)), table.getParameters())).length() <= this.maxLength / 2;
        List<Block> headerRows = repeatHeaderRow ? rows.subList(0, 1) : List.of();
        List<Block> bodyRows = repeatHeaderRow ? rows.subList(1, rows.size()) : rows;
        return group(bodyRows.size(), (first, last) -> {
            List<Block> pieceRows = new ArrayList<>(copy(headerRows));
            pieceRows.addAll(copy(bodyRows.subList(first, last)));
            return render(new TableBlock(pieceRows, table.getParameters()));
        });
    }

    private List<String> splitList(ListBLock list)
    {
        List<Block> items = list.getChildren();
        String start = list.getParameter(START);
        int startNumber = StringUtils.isNumeric(start) ? Integer.parseInt(start) : 1;
        return group(items.size(), (first, last) -> {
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
        });
    }

    private List<String> splitVerbatim(VerbatimBlock verbatim)
    {
        List<String> lines = StringUtils.strip(verbatim.getProtectedString(), "\r\n").lines().toList();
        return group(lines.size(), (first, last) -> render(new VerbatimBlock(
            String.join("\n", lines.subList(first, last)), verbatim.getParameters(), false)));
    }

    private interface RangeRenderer
    {
        String render(int first, int last);
    }

    /**
     * Group consecutive elements, given by their index, into pieces that are as long as possible but not longer than
     * the maximum length; a single element that is too long is split as text.
     */
    private List<String> group(int count, RangeRenderer rangeRenderer)
    {
        List<String> result = new ArrayList<>();
        int first = 0;
        while (first < count) {
            int last = first + 1;
            String text = rangeRenderer.render(first, last);
            boolean longerFits = true;
            while (last < count && longerFits) {
                String longer = rangeRenderer.render(first, last + 1);
                longerFits = longer.length() <= this.maxLength;
                if (longerFits) {
                    text = longer;
                    last++;
                }
            }
            result.addAll(text.length() > this.maxLength ? splitText(text) : List.of(text));
            first = last;
        }
        return result;
    }

    private List<String> splitText(String text)
    {
        return this.textSplitter.split(text).stream().map(Piece::text).toList();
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
