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
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.contrib.llm.rest.RAGTrace;
import org.xwiki.contrib.llm.rest.RAGTrace.Separation;

/**
 * Turns the chunks found by a hybrid search whose limits count pages into the passages of the search results: the
 * best chunks of each page, the neighbouring ones joined with {@link ChunkJoiner}.
 * <p>
 * The same content found on several pages is used at most once, as {@link RAGTrace.Page} describes. Chunks that the
 * conversation already contains are left out before the best chunks of a page are chosen: they do not count towards
 * {@link #MAX_CHUNKS_PER_PAGE}, so the next best chunks of the page take their place. A page with such chunks gets a
 * notice instead of them, which tells the model where they are.
 *
 * @version $Id$
 * @since 1.0.2
 */
final class ContextPassages
{
    /**
     * The largest number of chunks of a page in the search results, so that a page found in many places does not take
     * all of them.
     */
    static final int MAX_CHUNKS_PER_PAGE = 5;

    /**
     * The text of the notice sent instead of the chunks of a page that the conversation already contains.
     */
    static final String IN_CONVERSATION = "Passages of this page found for this question are already in the "
        + "documents of an earlier message.";

    /**
     * The order of the chunks of a page. Chunks without position, which no search of this application returns, stay in
     * the order of their rank.
     */
    private static final Comparator<Context> IN_PAGE_ORDER =
        Comparator.comparing(Context::chunkIndex, Comparator.nullsLast(Comparator.naturalOrder()));

    /**
     * The passages of a page.
     *
     * @param collectionId the collection of the page
     * @param documentId the identifier of the page in the collection
     * @param url the URL of the page
     * @param passages the passages, in the order of the page
     * @param leftOutChunks the chunks of the page beyond its best ones that the conversation does not contain yet,
     *     best first, except those whose content a page before it uses
     * @param inConversation the notice sent instead of the chunks of the page that the conversation already contains,
     *     as {@link RAGTrace.Page#inConversation()} describes, ranked by its best chunk; {@code null} when there are
     *     none
     */
    record PagePassages(String collectionId, String documentId, String url, List<JoinedPassage> passages,
        List<Context> leftOutChunks, JoinedPassage inConversation)
    {
    }

    /**
     * Neighbouring chunks of a page joined into one text.
     *
     * @param context the passage, see {@link org.xwiki.contrib.llm.rest.RAGTrace.Passage#context()}
     * @param chunks the chunks of the passage, in the order of the page
     * @param separation why the passage is not joined to the passage before it although their chunks are neighbours,
     *     or {@code null}
     * @param rank the position of the best chunk of the passage among the chunks found, starting at 0
     */
    record JoinedPassage(Context context, List<Context> chunks, Separation separation, int rank)
    {
    }

    private ContextPassages()
    {
        // Utility class.
    }

    /**
     * @param chunks the chunks found, ordered by page, best first; the same content can be found on several pages
     * @param inConversation whether the conversation already contains a chunk
     * @return the pages of the chunks, in the order of their first chunk, each with the passages made of its best
     *     chunks that the conversation does not contain yet, and the notice for those it contains, both without the
     *     chunks whose content a page before it uses; a page whose chunks are all used by pages before it is left out
     */
    static List<PagePassages> of(List<Context> chunks, Predicate<Context> inConversation)
    {
        Map<List<String>, List<Context>> chunksByPage = new LinkedHashMap<>();
        for (Context chunk : chunks) {
            chunksByPage.computeIfAbsent(PageLimit.getPage(chunk), page -> new ArrayList<>()).add(chunk);
        }
        Set<String> usedContents = new HashSet<>();
        List<PagePassages> result = new ArrayList<>();
        for (List<Context> foundChunks : chunksByPage.values()) {
            List<Context> pageChunks =
                foundChunks.stream().filter(chunk -> !usedContents.contains(chunk.content())).toList();
            if (!pageChunks.isEmpty()) {
                Map<Boolean, List<Context>> byConversation =
                    pageChunks.stream().collect(Collectors.partitioningBy(inConversation));
                List<Context> newChunks = byConversation.get(false);
                List<Context> best = newChunks.subList(0, Math.min(MAX_CHUNKS_PER_PAGE, newChunks.size()));
                best.forEach(chunk -> usedContents.add(chunk.content()));
                byConversation.get(true).forEach(chunk -> usedContents.add(chunk.content()));
                Context first = pageChunks.get(0);
                result.add(new PagePassages(first.collectionId(), first.documentId(), first.url(),
                    join(best, chunks), List.copyOf(newChunks.subList(best.size(), newChunks.size())),
                    getNotice(byConversation.get(true), chunks)));
            }
        }
        return result;
    }

    /**
     * @param inConversation chunks of one page that the conversation already contains, best first
     * @param chunks the chunks that give the rank of the notice, best first: those found by the search
     * @return the notice that the conversation contains the chunks, or {@code null} when there are none
     */
    private static JoinedPassage getNotice(List<Context> inConversation, List<Context> chunks)
    {
        if (inConversation.isEmpty()) {
            return null;
        }
        Context best = inConversation.get(0);
        Context notice = new Context(best.collectionId(), best.documentId(), best.language(), best.url(),
            IN_CONVERSATION, best.similarityScore(), null);
        List<Context> inPageOrder = new ArrayList<>(inConversation);
        inPageOrder.sort(IN_PAGE_ORDER);
        return new JoinedPassage(notice, List.copyOf(inPageOrder), null, chunks.indexOf(best));
    }

    /**
     * @param best chunks of one page, in any order
     * @param chunks the chunks that give the rank of a passage, best first: those found by the search
     * @return the passages of the given chunks of the page, in the order of the page: the neighbouring chunks that can
     *     be joined, joined
     */
    static List<JoinedPassage> join(List<Context> best, List<Context> chunks)
    {
        List<Context> inPageOrder = new ArrayList<>(best);
        inPageOrder.sort(IN_PAGE_ORDER);

        List<JoinedPassage> result = new ArrayList<>();
        List<Context> passageChunks = new ArrayList<>();
        String text = null;
        Separation separation = null;
        for (Context chunk : inPageOrder) {
            Context previous = passageChunks.isEmpty() ? null : passageChunks.get(passageChunks.size() - 1);
            boolean neighbours = previous != null && areNeighbours(previous, chunk);
            Separation chunkSeparation = neighbours ? ChunkJoiner.getSeparation(previous, chunk) : null;
            if (neighbours && chunkSeparation == null) {
                text = ChunkJoiner.join(text, chunk);
            } else {
                if (previous != null) {
                    result.add(toPassage(passageChunks, text, separation, chunks));
                }
                passageChunks = new ArrayList<>();
                text = chunk.content();
                separation = chunkSeparation;
            }
            passageChunks.add(chunk);
        }
        if (!passageChunks.isEmpty()) {
            result.add(toPassage(passageChunks, text, separation, chunks));
        }
        return result;
    }

    private static boolean areNeighbours(Context previous, Context chunk)
    {
        return previous.chunkIndex() != null && chunk.chunkIndex() != null
            && chunk.chunkIndex() == previous.chunkIndex() + 1;
    }

    private static JoinedPassage toPassage(List<Context> passageChunks, String text, Separation separation,
        List<Context> chunks)
    {
        Context best = passageChunks.stream().min(Comparator.comparingInt(chunks::indexOf)).orElseThrow();
        Context first = passageChunks.get(0);
        Context passage = new Context(first.collectionId(), first.documentId(), first.language(), first.url(), text,
            best.similarityScore(), null, first.chunkIndex(), first.prefixLength(), null);
        return new JoinedPassage(passage, List.copyOf(passageChunks), separation, chunks.indexOf(best));
    }
}
