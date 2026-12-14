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
import org.xwiki.contrib.llm.openai.Context.Continuation;

/**
 * Packs the sections of a document into chunks for {@link SectionsChunkingMethod}.
 * <ul>
 * <li>Sections are kept whole as far as they fit. A section is added to the chunk of the section before it when it is
 * nested in the parent of the first section of the chunk (a subsection of it, a following sibling, or a subsection of
 * one) and the chunk still fits; so sections of different branches are never merged. A section without heading of its
 * own (the text after a group or macro content with headings) starts a chunk, which takes only sections nested in its
 * path. The last chunk of a section that is split, too, takes only sections nested in that section.</li>
 * <li>When a direct subsection of the last section of a chunk (a subsection not nested in another one of it; the
 * sections of the top level count as subsections of the text before the first heading) does not fit into that chunk as
 * a whole, even when it would fit into a chunk of its own, its start fills the chunk, as a word processor keeps a
 * heading with the lines after it ("keep with next"): its heading, its first blocks as far as they fit and, when the
 * next block is a table, list or code block, the first rows, items or lines of it that fit. This is done only when
 * the chunk has text, and when both the moved blocks (without the heading) and the first chunk of the rest of the
 * subsection (with the text it repeats from the chunk before, without its breadcrumb) have at least a minimum length
 * (the minimum): 250 characters, or a quarter of the maximum size when that is less. The rest is packed as a section
 * without heading of its own.</li>
 * <li>When neither such a subsection nor its start is added to the chunk, and the text of its parent, the last section
 * of the chunk, is shorter than the minimum, such as a line that introduces the subsection, the chunk is closed before
 * the parent: the parent starts the next chunk (its heading in the breadcrumb, its text, if any, as the first lines),
 * followed by the subsection, whole or its start as above. This is done only when the subsection has text, when the
 * next chunk takes the subsection or its start, when the chunk keeps text without the parent, and when the parent is
 * not itself a subsection of the section before it in the chunk, whose text it would be cut off from.</li>
 * <li>Each chunk starts with a breadcrumb: the breadcrumb of the document followed by the headings all sections of
 * the chunk are nested in, separated by {@code >}, then an empty line. The headings of the sections below these
 * common headings are lines of the text. A breadcrumb longer than a quarter of the maximum size is shortened by
 * replacing elements after the first one by an ellipsis, and cut at that length when this is not enough.</li>
 * <li>A section that does not fit into a chunk on its own is split between its blocks, and a block that does not fit
 * is split by {@link BlockSplitter}. When such a block is a table, list or code block that follows whole blocks in the
 * chunk being filled, its first rows, items or lines fill that chunk when they have at least the minimum; its rest is
 * packed as the rest of a subsection whose start was moved. The chunks of a split section overlap by up to the
 * overlap length, and so do the chunk with the start of a subsection and the first chunk of its rest; other chunks of
 * different sections do not overlap, as each starts with the headings it belongs to.</li>
 * </ul>
 * The maximum size applies to the whole text of a chunk, breadcrumb included, as that is the text that is embedded.
 * <p>
 * The breadcrumb and the empty line after it are the prefix of a chunk. Every chunk after the first one continues the
 * chunk before it (see {@link ChunkText#continuation()}): a chunk that starts with a lead repeats it, any other one
 * starts a new block after an empty line, except for the pieces of a split block, see {@link BlockSplitter}. Only
 * chunks with the same breadcrumb can be joined, so the continuation of a chunk of another section is not used; this
 * includes the chunk with the start of a subsection and the first chunk of its rest, whose overlap is kept in both.
 * When two different paths of headings are shortened to the same breadcrumb, which is rare, their chunks are joined,
 * and the joined text is still the text of both chunks.
 *
 * @version $Id$
 * @since 1.0.2
 */
final class SectionPacker
{
    private static final String EMPTY_LINE = "\n\n";

    private static final String BREADCRUMB_SEPARATOR = " > ";

    private static final String ELLIPSIS = "…";

    /**
     * The minimum of the class description: the length of a meaningful piece of text, which does not grow with the
     * maximum size, as widow and orphan control keeps at least two lines together at a page break. A quarter of the
     * maximum size when that is less.
     */
    private static final int MINIMUM_SPLIT_LENGTH = 250;

    private static final Continuation AFTER_EMPTY_LINE = new Continuation(EMPTY_LINE, 0);

    private static final Before NOTHING_BEFORE = new Before(List.of(), AFTER_EMPTY_LINE);

    private final IndexTextRenderer renderer;

    private final List<String> documentBreadcrumb;

    private final int maxSize;

    private final int overlap;

    private final Locale locale;

    /**
     * The sections of the chunk being filled.
     *
     * @param sections the sections, in order
     * @param lead the lead the chunk starts with (the end of the chunk before it), or {@code null}
     * @param continuation how the chunk continues the chunk before it
     */
    private record Group(List<Section> sections, Part lead, Continuation continuation)
    {
        Group with(Section section)
        {
            List<Section> result = new ArrayList<>(this.sections);
            result.add(section);
            return new Group(result, this.lead, this.continuation);
        }

        Section first()
        {
            return this.sections.get(0);
        }

        Section last()
        {
            return this.sections.get(this.sections.size() - 1);
        }
    }

    /**
     * The chunks completed by adding a section, and the chunk being filled after it.
     *
     * @param chunks the complete chunks
     * @param open the chunk still being filled, see the class description for the sections that can be added to it;
     *     {@code null} when the section ends with the pieces of a split block
     */
    private record Packed(List<ChunkText> chunks, Group open)
    {
    }

    /**
     * What the first chunk of a section continues when the chunk before it holds the start of the section.
     *
     * @param previous the blocks of the section in the chunk before, which the lead of the first chunk is taken from;
     *     empty for none
     * @param continuation how the first chunk continues the chunk before when it does not start with a lead
     */
    private record Before(List<Part> previous, Continuation continuation)
    {
    }

    /**
     * The blocks of a section split into their start, which fills the chunk before them (whole blocks and the first
     * rows, items or lines of a table, list or code block), and the rest.
     *
     * @param moved the moved blocks
     * @param pieces the pieces of the rest of a table, list or code block whose start is moved, when that rest does not
     *     fit into one chunk, as chunks; empty otherwise
     * @param rest the blocks that are not moved, after these pieces
     * @param before what the first chunk of these blocks continues
     */
    private record Start(List<Part> moved, List<ChunkText> pieces, List<Part> rest, Before before)
    {
    }

    /**
     * The limits of the text below a breadcrumb.
     *
     * @param breadcrumb the breadcrumb
     * @param maxLength the maximum length of the text after the breadcrumb
     * @param maxOverlap the maximum overlap
     * @param textSplitter the splitter of text for these limits
     * @param blockSplitter the splitter of blocks for these limits
     */
    private record Limits(String breadcrumb, int maxLength, int maxOverlap, TextSplitter textSplitter,
        BlockSplitter blockSplitter)
    {
    }

    /**
     * @param renderer the renderer of split blocks
     * @param documentBreadcrumb the breadcrumb of the document
     * @param maxSize the maximum size of a chunk, at least 10
     * @param overlap the maximum overlap between the chunks of a section that is split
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
        Group group = null;
        for (Section section : sections) {
            group = add(group, section, result);
        }
        if (group != null) {
            render(group).ifPresent(result::add);
        }
        if (!result.isEmpty()) {
            ChunkText first = result.get(0);
            result.set(0, ChunkText.notContinuing(first.content(), first.prefixLength(), first.posFirstChar(),
                first.posLastChar()));
        }
        return result;
    }

    /**
     * Add a section to the chunk being filled, or complete that chunk and start the next one.
     *
     * @param group the chunk being filled, or {@code null} for none
     * @param result the complete chunks, which the chunks completed by the section are added to
     * @return the chunk being filled after the section, or {@code null} for none
     */
    private Group add(Group group, Section section, List<ChunkText> result)
    {
        Packed next = group != null
            ? joinOrMove(group, section).or(() -> keepWithParent(group, section)).orElse(null) : null;
        if (next == null) {
            if (group != null) {
                render(group).ifPresent(result::add);
            }
            next = pack(section, NOTHING_BEFORE);
        }
        result.addAll(next.chunks());
        return next.open();
    }

    /**
     * Add a section to the chunk being filled when it can be added to it (see the class description), otherwise move
     * its start there, see {@link #move(Group, Section)}.
     *
     * @return the chunk being filled with the section, or the chunk with the start of the section and the chunks of its
     *     rest; empty when the section neither fits nor its start is moved
     */
    private Optional<Packed> joinOrMove(Group group, Section section)
    {
        if (canJoin(group.first(), section) && fits(group.with(section))) {
            return Optional.of(new Packed(List.of(), group.with(section)));
        }
        return move(group, section);
    }

    /**
     * Close the chunk being filled before its last section, the parent of the next section, so that the text of the
     * parent starts the next chunk together with that section, whole or its start, see the class description.
     *
     * @param group the chunk being filled, which neither the next section nor its start was added to
     * @param section the next section
     * @return the chunk without the parent, followed by the chunks of the parent and the section; empty when this does
     *     not apply
     */
    private Optional<Packed> keepWithParent(Group group, Section section)
    {
        List<Section> sections = group.sections();
        Section parent = group.last();
        if (sections.size() < 2 || section.parts().isEmpty() || !isDirectSubsection(section, parent)
            || !isKeptWithNext(parent, sections.get(sections.size() - 2))) {
            return Optional.empty();
        }
        Group closed = new Group(sections.subList(0, sections.size() - 1), group.lead(), group.continuation());
        Group fromParent = new Group(List.of(parent), null, AFTER_EMPTY_LINE);
        return render(closed).flatMap(closedChunk -> joinOrMove(fromParent, section)
            .map(next -> withFirst(closedChunk, next)));
    }

    /**
     * @return the given chunk followed by the given chunks, with their chunk being filled
     */
    private static Packed withFirst(ChunkText first, Packed packed)
    {
        List<ChunkText> chunks = new ArrayList<>();
        chunks.add(first);
        chunks.addAll(packed.chunks());
        return new Packed(chunks, packed.open());
    }

    /**
     * @param parent a section of a chunk, followed by a subsection of its own that is not in the chunk
     * @param before the section before it in the chunk
     * @return whether the parent may start the next chunk rather than end this one: its text is shorter than the
     *     minimum, such as a line that introduces the subsection, and it is not a subsection of the section before it,
     *     whose text it would be cut off from
     */
    private boolean isKeptWithNext(Section parent, Section before)
    {
        return join(parent.parts()).length() < getMinimumSplitLength() && !isDirectSubsection(parent, before);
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

    /**
     * @return whether the section is a subsection of the given one, not nested in another subsection of it; the given
     *     parent can be a section without heading of its own, which stands for the section whose text it continues,
     *     while a section without heading of its own is never a subsection
     */
    private static boolean isDirectSubsection(Section section, Section parent)
    {
        List<Heading> path = section.path();
        int parentLength = parent.path().size();
        return section.heading() != null && path.size() == parentLength + 1
            && path.subList(0, parentLength).equals(parent.path());
    }

    /**
     * Move the start of a subsection that does not fit into the chunk being filled to the end of that chunk, see the
     * class description.
     *
     * @param group the chunk being filled
     * @param section the next section, which does not fit into that chunk
     * @return the chunk with the start of the section and the chunks of its rest, see {@link Packed}; empty when
     *     nothing is moved
     */
    private Optional<Packed> move(Group group, Section section)
    {
        // A subsection with only a heading has nothing to move.
        if (!isDirectSubsection(section, group.last()) || section.parts().isEmpty() || render(group).isEmpty()) {
            return Optional.empty();
        }
        // The length of the chunk with the heading of the subsection.
        int length = render(group.with(new Section(section.path(), section.heading(), List.of())))
            .map(chunk -> chunk.content().length()).orElseThrow();
        Start start = getStart(length, section.parts(), getLimits(section.path()));
        int minimum = getMinimumSplitLength();
        if (join(start.moved()).length() < minimum) {
            return Optional.empty();
        }
        Packed rest = packRest(start, section.path());
        ChunkText firstOfRest = getFirst(rest);
        if (firstOfRest.content().length() - firstOfRest.prefixLength() < minimum) {
            return Optional.empty();
        }
        return Optional.of(withFirst(
            render(group.with(new Section(section.path(), section.heading(), start.moved()))).orElseThrow(), rest));
    }

    /**
     * Split blocks of a section that do not all fit into the chunk being filled into their start, which fits at the end
     * of that chunk, and the rest, see {@link Start}.
     *
     * @param chunkLength the length of the chunk before these blocks
     * @param parts the blocks, which do not all fit
     * @param limits the limits of the section
     */
    private Start getStart(int chunkLength, List<Part> parts, Limits limits)
    {
        // The length of the chunk with the blocks that fit.
        int length = chunkLength;
        int count = 0;
        while (count < parts.size()
            && length + EMPTY_LINE.length() + parts.get(count).text().length() <= this.maxSize) {
            length += EMPTY_LINE.length() + parts.get(count).text().length();
            count++;
        }
        // The blocks do not fit as a whole, so a block is left.
        Part next = parts.get(count);
        List<Piece> pieces = BlockSplitter.isStructured(next.block())
            ? limits.blockSplitter().splitStart(next, this.maxSize - length - EMPTY_LINE.length()) : List.of();
        List<Part> moved = new ArrayList<>(parts.subList(0, count));
        List<Part> rest = new ArrayList<>(parts.subList(count, parts.size()));
        Start result;
        // Without a piece, not even the first row, item or line fits. A single piece is the whole block, rendered
        // shorter than its text (e.g. code without its empty lines at the start or end): it is not moved, as the
        // chunk holds the text of the block, which does not fit.
        if (pieces.size() < 2) {
            result = new Start(moved, List.of(), rest, new Before(moved, AFTER_EMPTY_LINE));
        } else {
            moved.add(toPart(next, pieces.get(0)));
            rest.remove(0);
            List<Piece> restOfBlock = pieces.subList(1, pieces.size());
            if (restOfBlock.size() == 1) {
                // The rest of the block is packed with the blocks after it.
                rest.add(0, toPart(next, restOfBlock.get(0)));
                result = new Start(moved, List.of(), rest, new Before(List.of(), restOfBlock.get(0).continuation()));
            } else {
                // A table, list or code block gives no lead, see getLead.
                result = new Start(moved, restOfBlock.stream().map(piece -> toChunk(limits.breadcrumb(), piece))
                    .toList(), rest, NOTHING_BEFORE);
            }
        }
        return result;
    }

    /**
     * @param start the start of blocks of a section, which fills the chunk before them, and their rest
     * @param path the path of the section
     * @return the chunks of the rest: the pieces of a table, list or code block that is split, then the blocks after
     *     them, packed as a section without heading of its own
     */
    private Packed packRest(Start start, List<Heading> path)
    {
        List<ChunkText> chunks = new ArrayList<>(start.pieces());
        Group open = null;
        if (!start.rest().isEmpty()) {
            Packed rest = pack(new Section(path, null, start.rest()), start.before());
            chunks.addAll(rest.chunks());
            open = rest.open();
        }
        return new Packed(chunks, open);
    }

    /**
     * @return the minimum, see {@link #MINIMUM_SPLIT_LENGTH}
     */
    private int getMinimumSplitLength()
    {
        return Math.min(MINIMUM_SPLIT_LENGTH, this.maxSize / 4);
    }

    private ChunkText getFirst(Packed packed)
    {
        return packed.chunks().isEmpty() ? render(packed.open()).orElseThrow() : packed.chunks().get(0);
    }

    /**
     * @return a piece of a block, as a part of the text of the document
     */
    private static Part toPart(Part block, Piece piece)
    {
        return new Part(block.block(), piece.text(), piece.start(), piece.end());
    }

    /**
     * Start a chunk with a section: the section is the chunk being filled when it fits, otherwise it is split.
     *
     * @param before what the first chunk of the section continues
     */
    private Packed pack(Section section, Before before)
    {
        Part lead = before.previous().isEmpty() || section.parts().isEmpty() ? null
            : getLead(before.previous(), section.parts().get(0), getLimits(section.path()));
        Group group = new Group(List.of(section), lead, lead != null ? repeating(lead) : before.continuation());
        return fits(group) ? new Packed(List.of(), group) : split(section, before);
    }

    private boolean fits(Group group)
    {
        return render(group).map(chunk -> chunk.content().length() <= this.maxSize).orElse(true);
    }

    /**
     * @return the chunk of the given sections, or nothing when they contain only headings
     */
    private Optional<ChunkText> render(Group group)
    {
        List<Heading> commonPath = getCommonPath(group.sections());
        List<Part> parts = new ArrayList<>();
        if (group.lead() != null) {
            parts.add(group.lead());
        }
        boolean hasContent = false;
        for (Section section : group.sections()) {
            if (section.heading() != null && section.path().size() > commonPath.size()) {
                parts.add(section.heading());
            }
            parts.addAll(section.parts());
            hasContent |= !section.parts().isEmpty();
        }
        if (!hasContent) {
            return Optional.empty();
        }
        return Optional.of(toChunk(getBreadcrumb(commonPath), parts, group.continuation()));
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
     * that does not fit by itself is split into several chunks; when it is a table, list or code block, its start can
     * fill the chunk of the blocks before it (see the class description). Each chunk starts with a lead, the end of the
     * chunk before (see {@link #getLead(List, int, TextSplitter)}), as far as it fits; the first one only when
     * {@code before} gives the blocks before it.
     *
     * @param before what the first chunk of the section continues
     * @return the chunks; the last one stays open when it holds whole blocks
     */
    private Packed split(Section section, Before before)
    {
        Limits limits = getLimits(section.path());
        List<ChunkText> result = new ArrayList<>();
        // The parts of the chunk being filled, and those of the chunk before, which the lead is taken from.
        List<Part> pending = new ArrayList<>();
        // The lead the pending parts start with, or null, and how they continue the chunk before.
        Part pendingLead = null;
        Continuation pendingContinuation = before.continuation();
        List<Part> previous = before.previous();
        List<Part> parts = section.parts();
        for (int i = 0; i < parts.size(); i++) {
            Optional<Packed> filled = fillWithStart(pending, pendingContinuation, parts.subList(i, parts.size()),
                section.path(), limits);
            if (filled.isPresent()) {
                result.addAll(filled.get().chunks());
                return new Packed(result, filled.get().open());
            }
            Part part = parts.get(i);
            if (!pending.isEmpty() && join(pending).length() + EMPTY_LINE.length() + part.text().length()
                > limits.maxLength()) {
                result.add(toChunk(limits.breadcrumb(), pending, pendingContinuation));
                previous = pending;
                pending = new ArrayList<>();
                pendingLead = null;
                pendingContinuation = AFTER_EMPTY_LINE;
            }
            if (part.text().length() > limits.maxLength()) {
                Part lead = getLead(previous, limits.maxOverlap(), limits.textSplitter());
                List<Piece> pieces = limits.blockSplitter().split(part, lead);
                pieces.forEach(piece -> result.add(toChunk(limits.breadcrumb(), piece)));
                // The last piece of a split table, list or code block is no text to take a lead from.
                previous = pieces.isEmpty() || !isText(part) ? List.of()
                    : List.of(toPart(part, pieces.get(pieces.size() - 1)));
                pendingContinuation = AFTER_EMPTY_LINE;
            } else {
                if (pending.isEmpty()) {
                    pendingLead = getLead(previous, part, limits);
                    if (pendingLead != null) {
                        pending.add(pendingLead);
                        pendingContinuation = repeating(pendingLead);
                    }
                }
                pending.add(part);
            }
        }
        return new Packed(result, toOpenGroup(section, pending, pendingLead, pendingContinuation));
    }

    /**
     * Fill the chunk of the given parts with the start of the next block of the section when it is a table, list or
     * code block too large for a chunk of its own, see the class description.
     *
     * @param chunkParts the parts of the chunk, starting with its lead if it has one; empty for none
     * @param continuation how the chunk continues the chunk before it
     * @param parts the blocks of the section from the next block on
     * @param path the path of the section
     * @param limits the limits of the section
     * @return the chunk with the start of the block and the chunks of the rest of the section; empty when the chunk has
     *     no parts, when the next block is not such a block or when its start is shorter than the minimum
     */
    private Optional<Packed> fillWithStart(List<Part> chunkParts, Continuation continuation, List<Part> parts,
        List<Heading> path, Limits limits)
    {
        Part next = parts.get(0);
        if (chunkParts.isEmpty() || isText(next) || next.text().length() <= limits.maxLength()) {
            return Optional.empty();
        }
        Start start = getStart(getPrefixLength(limits.breadcrumb()) + join(chunkParts).length(), parts, limits);
        if (join(start.moved()).length() < getMinimumSplitLength()) {
            return Optional.empty();
        }
        List<Part> filled = new ArrayList<>(chunkParts);
        filled.addAll(start.moved());
        return Optional.of(withFirst(toChunk(limits.breadcrumb(), filled, continuation), packRest(start, path)));
    }

    /**
     * @param pending the parts of the last chunk of a split section, starting with its lead if it has one
     * @return that chunk as the chunk being filled, or {@code null} when there are no parts
     */
    private static Group toOpenGroup(Section section, List<Part> pending, Part lead, Continuation continuation)
    {
        if (pending.isEmpty()) {
            return null;
        }
        List<Part> parts = pending.subList(lead != null ? 1 : 0, pending.size());
        return new Group(List.of(new Section(section.path(), null, List.copyOf(parts))), lead, continuation);
    }

    /**
     * @return the lead of a chunk that starts with the given block after the given parts; lead and block have to fit
     *     together
     */
    private static Part getLead(List<Part> previous, Part next, Limits limits)
    {
        return getLead(previous,
            Math.min(limits.maxOverlap(), limits.maxLength() - EMPTY_LINE.length() - next.text().length()),
            limits.textSplitter());
    }

    /**
     * Take the lead of the next chunk from the end of a chunk: its last text blocks that fit as a whole, but never all
     * of its blocks; otherwise the end of its last text block (see
     * {@link TextSplitter#getOverlapStart(String, int, int, int)}). A table, list or code block gives no lead: cut out
     * of its rendered text, the lead could be bare markup, and their own pieces already repeat rows, items or lines.
     *
     * @param parts the parts of the chunk
     * @param length the maximum length of the lead
     * @return the lead, or {@code null} for none
     */
    private static Part getLead(List<Part> parts, int length, TextSplitter textSplitter)
    {
        int first = parts.size();
        int leadLength = -EMPTY_LINE.length();
        while (first > 1 && isText(parts.get(first - 1))
            && leadLength + EMPTY_LINE.length() + parts.get(first - 1).text().length() <= length) {
            leadLength += EMPTY_LINE.length() + parts.get(first - 1).text().length();
            first--;
        }
        Part result = null;
        if (first < parts.size()) {
            List<Part> wholeParts = parts.subList(first, parts.size());
            result = new Part(null, join(wholeParts), wholeParts.get(0).start(),
                wholeParts.get(wholeParts.size() - 1).end());
        } else if (!parts.isEmpty() && isText(parts.get(parts.size() - 1))) {
            Part last = parts.get(parts.size() - 1);
            String text = last.text();
            int leadStart = textSplitter.getOverlapStart(text, 0, text.length(), length);
            String lead = text.substring(leadStart).strip();
            if (!lead.isEmpty()) {
                int offset = text.indexOf(lead, leadStart);
                result = new Part(null, lead, last.start() + offset, last.start() + offset + lead.length());
            }
        }
        return result;
    }

    private static boolean isText(Part part)
    {
        return !BlockSplitter.isStructured(part.block());
    }

    /**
     * @return the continuation of a chunk that starts with the given lead
     */
    private static Continuation repeating(Part lead)
    {
        return new Continuation("", lead.text().length());
    }

    private static ChunkText toChunk(String breadcrumb, List<Part> parts, Continuation continuation)
    {
        return new ChunkText(withBreadcrumb(breadcrumb, join(parts)), getPrefixLength(breadcrumb), continuation,
            parts.get(0).start(), parts.get(parts.size() - 1).end());
    }

    private static ChunkText toChunk(String breadcrumb, Piece piece)
    {
        return new ChunkText(withBreadcrumb(breadcrumb, piece.text()), getPrefixLength(breadcrumb),
            piece.continuation(), piece.start(), piece.end());
    }

    private static int getPrefixLength(String breadcrumb)
    {
        return withBreadcrumb(breadcrumb, "").length();
    }

    private static String join(List<Part> parts)
    {
        return parts.stream().map(Part::text).collect(Collectors.joining(EMPTY_LINE));
    }

    private static String withBreadcrumb(String breadcrumb, String text)
    {
        return breadcrumb.isEmpty() ? text : breadcrumb + EMPTY_LINE + text;
    }

    private Limits getLimits(List<Heading> path)
    {
        String breadcrumb = getBreadcrumb(path);
        int maxLength = Math.max(1, this.maxSize - getPrefixLength(breadcrumb));
        // The overlap is limited by the space the breadcrumb leaves.
        int maxOverlap = Math.min(this.overlap, (maxLength - 1) / 2);
        TextSplitter textSplitter = new TextSplitter(maxLength, maxOverlap, this.locale);
        return new Limits(breadcrumb, maxLength, maxOverlap, textSplitter,
            new BlockSplitter(this.renderer, textSplitter, maxLength, maxOverlap));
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
