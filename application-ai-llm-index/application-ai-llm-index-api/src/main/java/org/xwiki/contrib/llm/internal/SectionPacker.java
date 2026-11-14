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
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.xwiki.contrib.llm.ChunkText;
import org.xwiki.contrib.llm.internal.DocumentSections.Heading;
import org.xwiki.contrib.llm.internal.DocumentSections.Part;
import org.xwiki.contrib.llm.internal.DocumentSections.Section;
import org.xwiki.contrib.llm.internal.TextSplitter.Piece;

/**
 * Packs the sections of a document into chunks for {@link SectionsChunkingMethod}.
 * <ul>
 * <li>A chunk holds whole sections. A section is added to the chunk of the section before it when it is nested in the
 * parent of the first section of the chunk (a subsection of it, a following sibling, or a subsection of one) and the
 * chunk still fits; so sections of different branches are never merged. A section without heading of its own (the text
 * after a group or macro content with headings) starts a chunk, which takes only sections nested in its path.</li>
 * <li>Each chunk starts with a breadcrumb: the breadcrumb of the document followed by the headings all sections of
 * the chunk are nested in, separated by {@code >}, then an empty line. The headings of the sections below these
 * common headings are lines of the text. A breadcrumb longer than a quarter of the maximum size is shortened by
 * replacing elements after the first one by an ellipsis, and cut at that length when this is not enough.</li>
 * <li>A section that does not fit into a chunk on its own is split between its blocks, and a block that does not fit
 * is split by {@link BlockSplitter}.</li>
 * </ul>
 * The maximum size applies to the whole text of a chunk, breadcrumb included, as that is the text that is embedded.
 *
 * @version $Id$
 * @since 1.0.1
 */
final class SectionPacker
{
    private static final String EMPTY_LINE = "\n\n";

    private static final String BREADCRUMB_SEPARATOR = " > ";

    private static final String ELLIPSIS = "…";

    private final IndexTextRenderer renderer;

    private final List<String> documentBreadcrumb;

    private final int maxSize;

    private final int overlap;

    private final Locale locale;

    /**
     * @param renderer the renderer of split blocks
     * @param documentBreadcrumb the breadcrumb of the document
     * @param maxSize the maximum size of a chunk, at least 10
     * @param overlap the overlap between the pieces of a text that is split, smaller than half the maximum size
     * @param locale the language of the document
     */
    SectionPacker(IndexTextRenderer renderer, List<String> documentBreadcrumb, int maxSize, int overlap,
        Locale locale)
    {
        this.renderer = renderer;
        this.documentBreadcrumb = documentBreadcrumb;
        this.maxSize = maxSize;
        this.overlap = overlap;
        this.locale = locale;
    }

    /**
     * @param sections the sections of the document, in order
     * @return the chunks, in order
     */
    List<ChunkText> pack(List<Section> sections)
    {
        List<ChunkText> result = new ArrayList<>();
        List<Section> group = new ArrayList<>();
        for (Section section : sections) {
            if (!group.isEmpty() && canJoin(group.get(0), section) && fits(with(group, section))) {
                group.add(section);
            } else {
                render(group).ifPresent(result::add);
                group = new ArrayList<>(List.of(section));
                if (!fits(group)) {
                    result.addAll(split(section));
                    group = new ArrayList<>();
                }
            }
        }
        render(group).ifPresent(result::add);
        return result;
    }

    private static boolean canJoin(Section first, Section section)
    {
        // See the class description for sections without heading of their own.
        if (section.heading() == null) {
            return false;
        }
        List<Heading> parent = first.heading() == null ? first.path()
            : first.path().subList(0, first.path().size() - 1);
        return section.path().size() >= parent.size()
            && section.path().subList(0, parent.size()).equals(parent);
    }

    private static List<Section> with(List<Section> group, Section section)
    {
        List<Section> result = new ArrayList<>(group);
        result.add(section);
        return result;
    }

    private boolean fits(List<Section> group)
    {
        return render(group).map(chunk -> chunk.content().length() <= this.maxSize).orElse(true);
    }

    /**
     * @return the chunk of the given sections, or nothing when there are none or they contain only headings
     */
    private Optional<ChunkText> render(List<Section> group)
    {
        if (group.isEmpty()) {
            return Optional.empty();
        }
        List<Heading> commonPath = getCommonPath(group);
        List<Part> parts = new ArrayList<>();
        boolean hasContent = false;
        for (Section section : group) {
            if (section.heading() != null && section.path().size() > commonPath.size()) {
                parts.add(section.heading());
            }
            parts.addAll(section.parts());
            hasContent |= !section.parts().isEmpty();
        }
        if (!hasContent) {
            return Optional.empty();
        }
        return Optional.of(toChunk(getBreadcrumb(commonPath), parts));
    }

    private static List<Heading> getCommonPath(List<Section> group)
    {
        List<Heading> result = group.get(0).path();
        for (Section section : group) {
            int length = 0;
            while (length < result.size() && length < section.path().size()
                && result.get(length).equals(section.path().get(length))) {
                length++;
            }
            result = result.subList(0, length);
        }
        return result;
    }

    /**
     * Split a section that does not fit into a chunk on its own: as many blocks as fit go into one chunk, a block
     * that does not fit by itself is split into several chunks.
     */
    private List<ChunkText> split(Section section)
    {
        String breadcrumb = getBreadcrumb(section.path());
        int maxLength = Math.max(1, this.maxSize - withBreadcrumb(breadcrumb, "").length());
        // The overlap is limited by the space the breadcrumb leaves.
        TextSplitter textSplitter = new TextSplitter(maxLength, Math.min(this.overlap, (maxLength - 1) / 2),
            this.locale);
        BlockSplitter blockSplitter = new BlockSplitter(this.renderer, textSplitter, maxLength);

        List<ChunkText> result = new ArrayList<>();
        List<Part> pending = new ArrayList<>();
        for (Part part : section.parts()) {
            if (part.text().length() > maxLength) {
                addChunk(result, breadcrumb, pending);
                pending.clear();
                for (Piece piece : blockSplitter.split(part)) {
                    result.add(new ChunkText(withBreadcrumb(breadcrumb, piece.text()), piece.start(), piece.end()));
                }
            } else {
                if (!pending.isEmpty() && join(pending).length() + EMPTY_LINE.length() + part.text().length()
                    > maxLength) {
                    addChunk(result, breadcrumb, pending);
                    pending.clear();
                }
                pending.add(part);
            }
        }
        addChunk(result, breadcrumb, pending);
        return result;
    }

    private static void addChunk(List<ChunkText> chunks, String breadcrumb, List<Part> parts)
    {
        if (!parts.isEmpty()) {
            chunks.add(toChunk(breadcrumb, parts));
        }
    }

    private static ChunkText toChunk(String breadcrumb, List<Part> parts)
    {
        return new ChunkText(withBreadcrumb(breadcrumb, join(parts)), parts.get(0).start(),
            parts.get(parts.size() - 1).end());
    }

    private static String join(List<Part> parts)
    {
        return parts.stream().map(Part::text).collect(Collectors.joining(EMPTY_LINE));
    }

    private static String withBreadcrumb(String breadcrumb, String text)
    {
        return breadcrumb.isEmpty() ? text : breadcrumb + EMPTY_LINE + text;
    }

    private String getBreadcrumb(List<Heading> path)
    {
        List<String> elements = new ArrayList<>(this.documentBreadcrumb);
        path.forEach(heading -> elements.add(heading.title()));
        int maxLength = this.maxSize / 4;
        boolean shortened = true;
        while (String.join(BREADCRUMB_SEPARATOR, elements).length() > maxLength && shortened) {
            shortened = shorten(elements);
        }
        String breadcrumb = String.join(BREADCRUMB_SEPARATOR, elements);
        // Very long elements are cut, so that the text of a chunk keeps at least three quarters of the maximum size.
        return breadcrumb.length() > maxLength
            ? StringUtils.removeEnd(breadcrumb.substring(0, Math.max(0, maxLength - ELLIPSIS.length())).stripTrailing(),
                BREADCRUMB_SEPARATOR.strip()).stripTrailing() + ELLIPSIS
            : breadcrumb;
    }

    /**
     * Replace the element after the first one by an ellipsis, or remove the element after the ellipsis.
     *
     * @return {@code false} when the breadcrumb cannot be shortened any more
     */
    private static boolean shorten(List<String> elements)
    {
        if (elements.size() > 2 && !ELLIPSIS.equals(elements.get(1))) {
            elements.set(1, ELLIPSIS);
            return true;
        }
        if (elements.size() > 3) {
            elements.remove(2);
            return true;
        }
        return false;
    }
}
