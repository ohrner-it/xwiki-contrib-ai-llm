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
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.xwiki.contrib.llm.internal.ContextPassages.JoinedPassage;
import org.xwiki.contrib.llm.internal.ContextPassages.PagePassages;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.contrib.llm.rest.RAGTrace.Page;
import org.xwiki.contrib.llm.rest.RAGTrace.Passage;
import org.xwiki.contrib.llm.rest.RAGTrace.SearchResults;
import org.xwiki.contrib.llm.rest.RAGTrace.Use;

/**
 * Renders the passages found by a search as the search results sent with the question, each passage with the chunk
 * template, within the maximum length of the search results.
 * <p>
 * The search results are text written by the editors of the indexed pages, sent between {@code <documents>} and
 * {@code </documents>}, each one in the elements of the chunk template. The boundaries of this structure are text as
 * well: the AI servers of the various models have no common control tokens for them. So that no page can change the
 * structure, for instance close {@code <document_content>} or {@code <documents>} and pass the rest of its text off as
 * something else, the {@code <} of every opening or closing tag of {@code documents} or of an element of the chunk
 * template, in the URL and the text of a passage, is replaced by {@code &lt;}. Nothing else is escaped: escaping all
 * of the text as XML would make the models decode every code sample ({@code List<String>}, {@code <div>}), which small
 * models handle poorly. This happens before the length is counted; the passages sent are the protected ones.
 * <p>
 * The passages are chosen in the order of their rank: the pages in their order, the passages of a page by their best
 * chunk. Each passage that fits into the maximum length is chosen whole. A passage that does not fit is cut to the
 * room left for it when that is at least {@link #MIN_CUT_LENGTH} characters, at the end of a paragraph, line, sentence
 * or word where possible, and left out otherwise; later passages can still be chosen. When no passage fits, the best
 * one is cut to fit. The chosen passages are rendered page by page, the passages of a page in the order of the page.
 *
 * @version $Id$
 * @since 1.0.2
 */
final class SearchResultsRenderer
{
    /**
     * The chunk template when the configured one is blank.
     */
    static final String DEFAULT_CHUNK_TEMPLATE = """
        <document index="{{index}}">
        <source>{{url}}</source>
        <document_content>
        {{content}}
        </document_content>
        </document>
        """;

    /**
     * The smallest number of characters left within the maximum length for which a passage that does not fit is cut
     * rather than left out. 500 characters are about 120 to 170 tokens of a European language, a paragraph of three to
     * five sentences: the shortest start of a passage that is still useful on its own. Less than that would be a
     * sentence or two torn out of their context; the room is better left to a later, shorter passage.
     */
    static final int MIN_CUT_LENGTH = 500;

    private static final String NO_RESULTS = "No similar content found.";

    /**
     * The start of an opening or closing tag in a chunk template, with the name of its element.
     */
    private static final Pattern TAG = Pattern.compile("<\\s*/?\\s*([A-Za-z_][\\w.:-]*)");

    private static final String URL_PLACEHOLDER = "{{url}}";

    private static final String INDEX_PLACEHOLDER = "{{index}}";

    private static final String CONTENT_PLACEHOLDER = "{{content}}";

    private static final String NL = "\n";

    private static final String ESCAPED_TAG_START = "&lt;";

    /**
     * Stands for the content of a passage when measuring the room left for it. Like the content of a cut passage, which
     * has no whitespace at its end, it does not end with a line break, so {@link #renderResult(int, String, String)}
     * adds the same line break after it.
     */
    private static final String ROOM_PLACEHOLDER = "x";

    /**
     * The search results.
     *
     * @param text the text of the search results
     * @param searchResults how the passages became the search results
     */
    record Rendering(String text, SearchResults searchResults)
    {
    }

    private final String chunkTemplate;

    private final Integer maxLength;

    /**
     * The {@code <} of a tag of the structure of the search results.
     */
    private final Pattern structureTagStart;

    /**
     * @param chunkTemplate the template of a search result, with the placeholders {@code {{url}}}, {@code {{index}}}
     *     and {@code {{content}}}; blank for the default template
     * @param maxLength the maximum length of the search results, or {@code null} for none
     */
    SearchResultsRenderer(String chunkTemplate, Integer maxLength)
    {
        this.chunkTemplate = StringUtils.isBlank(chunkTemplate) ? DEFAULT_CHUNK_TEMPLATE : chunkTemplate;
        this.maxLength = maxLength;
        this.structureTagStart = getStructureTagStart(this.chunkTemplate);
    }

    /**
     * @param chunks the chunks found, ordered by page, see {@link ContextPassages#of(List)}
     * @return the search results made of the passages of the chunks
     */
    Rendering renderChunks(List<Context> chunks)
    {
        return render(ContextPassages.of(chunks));
    }

    /**
     * @param foundPages the pages found, best first, with their passages
     * @return the search results
     */
    Rendering render(List<PagePassages> foundPages)
    {
        List<PagePassages> pages = foundPages.stream().map(this::withProtectedStructure).toList();
        // The content of each chosen passage, cut for the cut ones.
        Map<JoinedPassage, String> chosen = choose(pages);

        List<Page> tracedPages = new ArrayList<>();
        List<Context> sent = new ArrayList<>();
        for (PagePassages page : pages) {
            List<Passage> passages = new ArrayList<>();
            for (JoinedPassage passage : page.passages()) {
                String content = chosen.get(passage);
                Context context = passage.context();
                if (content != null) {
                    sent.add(withContent(context, content));
                }
                passages.add(new Passage(context, passage.chunks(), passage.separation(), getUse(context, content),
                    content == null ? 0 : content.length()));
            }
            tracedPages.add(new Page(page.collectionId(), page.documentId(), page.url(), passages,
                page.leftOutChunks()));
        }
        String text = sent.isEmpty() ? NO_RESULTS : renderResults(sent);
        return new Rendering(text, new SearchResults(this.maxLength, text.length(),
            ContextPassages.MAX_CHUNKS_PER_PAGE, MIN_CUT_LENGTH, tracedPages, sent));
    }

    /**
     * @return the passages in the search results, with their content, cut for the cut ones
     */
    private Map<JoinedPassage, String> choose(List<PagePassages> pages)
    {
        Map<JoinedPassage, String> chosen = new HashMap<>();
        List<JoinedPassage> rankOrder = getRankOrder(pages);
        for (JoinedPassage passage : rankOrder) {
            chosen.put(passage, passage.context().content());
            if (this.maxLength != null && !fits(pages, chosen)) {
                int room = getRoom(pages, chosen, passage);
                if (room >= MIN_CUT_LENGTH) {
                    chosen.put(passage, cut(passage.context(), room));
                } else {
                    chosen.remove(passage);
                }
            }
        }
        if (chosen.isEmpty() && !rankOrder.isEmpty()) {
            JoinedPassage best = rankOrder.get(0);
            int room = getRoom(pages, chosen, best);
            // When the chunk template alone is longer than the maximum, the search results are longer as well.
            chosen.put(best, cut(best.context(), room > 0 ? room : this.maxLength));
        }
        return chosen;
    }

    private boolean fits(List<PagePassages> pages, Map<JoinedPassage, String> chosen)
    {
        return renderResults(getChosenContexts(pages, chosen)).length() <= this.maxLength;
    }

    /**
     * @return the number of characters of the content of the given passage that fit into the maximum length together
     *     with the other chosen passages
     */
    private int getRoom(List<PagePassages> pages, Map<JoinedPassage, String> chosen, JoinedPassage passage)
    {
        Map<JoinedPassage, String> withPassage = new HashMap<>(chosen);
        withPassage.put(passage, ROOM_PLACEHOLDER);
        int length = renderResults(getChosenContexts(pages, withPassage)).length() - ROOM_PLACEHOLDER.length();
        return this.maxLength - length;
    }

    private static List<JoinedPassage> getRankOrder(List<PagePassages> pages)
    {
        List<JoinedPassage> result = new ArrayList<>();
        for (PagePassages page : pages) {
            page.passages().stream().sorted(Comparator.comparingInt(JoinedPassage::rank)).forEach(result::add);
        }
        return result;
    }

    private static List<Context> getChosenContexts(List<PagePassages> pages, Map<JoinedPassage, String> chosen)
    {
        return pages.stream().flatMap(page -> page.passages().stream()).filter(chosen::containsKey)
            .map(passage -> withContent(passage.context(), chosen.get(passage))).toList();
    }

    /**
     * @param passage a passage to shorten
     * @param length the number of characters of its content that fit
     * @return the start of the content that fits, ending at the end of a paragraph, line, sentence or word where that
     *     keeps more than half of the characters that fit, without whitespace at its end; never a part of a character
     *     outside the basic multilingual plane, nor a part of the {@code &lt;} that replaces the {@code <} of a tag of
     *     the structure
     */
    private static String cut(Context passage, int length)
    {
        String content = passage.content();
        if (length >= content.length()) {
            return content;
        }
        BreakIterator sentences = BreakIterator.getSentenceInstance(TextSplitter.getLocale(passage.language()));
        sentences.setText(content);
        int end = TextSplitter.findEnd(content, 0, length, length / 2, sentences);
        if (end > 0 && Character.isHighSurrogate(content.charAt(end - 1))) {
            end--;
        }
        // The content is protected already: a cut within an escape would leave a stray "&", "&l" or "&lt".
        int escape = end > 0 ? content.lastIndexOf(ESCAPED_TAG_START, end - 1) : -1;
        if (escape >= 0 && escape + ESCAPED_TAG_START.length() > end) {
            end = escape;
        }
        return StringUtils.stripEnd(content.substring(0, end), null);
    }

    private String renderResults(List<Context> passages)
    {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < passages.size(); i++) {
            result.append(renderResult(i + 1, passages.get(i).url(), passages.get(i).content()));
        }
        return result.toString();
    }

    private String renderResult(int index, String url, String content)
    {
        // In one pass, so that a placeholder in the content or the URL is kept as it is.
        String result = StringUtils.replaceEach(this.chunkTemplate,
            new String[] { URL_PLACEHOLDER, CONTENT_PLACEHOLDER, INDEX_PLACEHOLDER },
            new String[] { protectStructure(Objects.toString(url, "")), content, String.valueOf(index) });
        return result.endsWith(NL) ? result : result + NL;
    }

    /**
     * @param chunkTemplate the chunk template
     * @return the pattern of the {@code <} of an opening or closing tag of {@code documents} or of an element of the
     *     template: the whole name, in any case, with spaces and attributes
     */
    private static Pattern getStructureTagStart(String chunkTemplate)
    {
        Set<String> names = new LinkedHashSet<>();
        names.add(RAGPromptMessages.DOCUMENTS_ELEMENT);
        Matcher tag = TAG.matcher(chunkTemplate);
        while (tag.find()) {
            names.add(tag.group(1).toLowerCase(Locale.ROOT));
        }
        String nameAlternatives = names.stream().map(Pattern::quote).collect(Collectors.joining("|"));
        return Pattern.compile("<(?=\\s*/?\\s*(?:" + nameAlternatives + ")(?:[\\s/>]|$))", Pattern.CASE_INSENSITIVE);
    }

    private String protectStructure(String text)
    {
        return this.structureTagStart.matcher(text).replaceAll(ESCAPED_TAG_START);
    }

    private PagePassages withProtectedStructure(PagePassages page)
    {
        List<JoinedPassage> passages = page.passages().stream()
            .map(passage -> new JoinedPassage(
                withContent(passage.context(), protectStructure(passage.context().content())), passage.chunks(),
                passage.separation(), passage.rank()))
            .toList();
        return new PagePassages(page.collectionId(), page.documentId(), page.url(), passages, page.leftOutChunks());
    }

    private static Use getUse(Context passage, String content)
    {
        Use result;
        if (content == null) {
            result = Use.LEFT_OUT;
        } else if (content.length() < passage.content().length()) {
            result = Use.CUT;
        } else {
            result = Use.USED;
        }
        return result;
    }

    private static Context withContent(Context context, String content)
    {
        return new Context(context.collectionId(), context.documentId(), context.language(), context.url(), content,
            context.similarityScore(), context.vector(), context.chunkIndex(), context.prefixLength(),
            context.continuation());
    }
}
