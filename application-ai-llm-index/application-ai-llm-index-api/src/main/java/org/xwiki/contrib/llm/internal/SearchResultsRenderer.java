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
 * The passages are chosen by rank: the pages in their order, the passages of a page by their best chunk. As many
 * passages are taken as fit into the maximum length, in this order, so the passages of lower-ranked pages are left out
 * first. When the best passage alone is too long, its start is taken. The chosen passages are rendered page by page,
 * the passages of a page in the order of the page.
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

    private static final String NO_RESULTS = "No similar content found.";

    /**
     * The start of an opening or closing tag in a chunk template, with the name of its element.
     */
    private static final Pattern TAG = Pattern.compile("<\\s*/?\\s*([A-Za-z_][\\w.:-]*)");

    private static final String URL_PLACEHOLDER = "{{url}}";

    private static final String INDEX_PLACEHOLDER = "{{index}}";

    private static final String CONTENT_PLACEHOLDER = "{{content}}";

    private static final String NL = "\n";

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
        // The content of each chosen passage, cut for the cut one.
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
            ContextPassages.MAX_CHUNKS_PER_PAGE, tracedPages, sent));
    }

    /**
     * @return the passages in the search results, in the order of the pages, with their content
     */
    private Map<JoinedPassage, String> choose(List<PagePassages> pages)
    {
        Map<JoinedPassage, String> chosen = new HashMap<>();
        boolean fits = true;
        for (JoinedPassage passage : getRankOrder(pages)) {
            if (fits) {
                chosen.put(passage, passage.context().content());
                fits = this.maxLength == null
                    || renderResults(getChosenContexts(pages, chosen)).length() <= this.maxLength;
                if (!fits) {
                    chosen.remove(passage);
                    if (chosen.isEmpty()) {
                        chosen.put(passage, cut(passage.context()));
                    }
                }
            }
        }
        return chosen;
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
     * @param passage the best passage, which does not fit alone
     * @return the start of the content that fits with the chunk template, or the start as long as the maximum when the
     *     template alone does not fit; never a part of a character outside the basic multilingual plane
     */
    private String cut(Context passage)
    {
        String content = passage.content();
        int templateLength = renderResult(1, passage.url(), "").length();
        int length = this.maxLength - templateLength;
        int cutLength = Math.min(length > 0 ? length : this.maxLength, content.length());
        if (cutLength > 0 && Character.isHighSurrogate(content.charAt(cutLength - 1))) {
            cutLength--;
        }
        return content.substring(0, cutLength);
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
        return this.structureTagStart.matcher(text).replaceAll("&lt;");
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
