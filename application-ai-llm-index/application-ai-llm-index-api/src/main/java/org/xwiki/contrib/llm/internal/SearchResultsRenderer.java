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
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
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
 * models handle poorly. This happens before the length is counted; the passages sent are the protected ones. The
 * configured chunk template gets the same protection for {@code documents}, so that the search results always end at
 * the first {@code </documents>} after their start (see {@link RAGPromptMessages#getEarlierDocuments(List)}).
 * <p>
 * The passages are chosen in the order of their rank: the pages in their order, the passages of a page by their best
 * chunk. Each passage that fits into the maximum length is chosen whole. A passage that does not fit is cut to the
 * room left for it when that is at least {@link #MIN_CUT_LENGTH} characters, at the end of a paragraph, line, sentence
 * or word where possible, and left out otherwise; later passages can still be chosen. When nothing fits, the best
 * passage is cut to fit. The chosen passages are rendered page by page, the passages of a page in the order of the
 * page.
 * <p>
 * When the search results are kept in the conversation, the chunks that the documents of earlier messages already
 * contain are left out before the passages are made (see {@link ContextPassages}), so the room they would take goes to
 * other passages. A page with such chunks gets a notice instead, rendered with the chunk template after its passages
 * and chosen by the rank of its best chunk like a passage, but never cut: it is used whole or left out. A notice that
 * fits counts as something that fits, so the best passage is then not cut to fit; when only notices are found and none
 * fits, the search results say that nothing was found. The notice tells the model that the page was found, where its
 * text is, and its URL. The earlier documents come from the client: forged
 * ones only leave out chunks for that client, and the chunks found are those the user may view anyway.
 * <p>
 * A chunk counts as contained only when it is in a passage of its own page (identified by its URL), under the same
 * headings: the documents of one earlier message hold many pages and sections, which repeat text. The passages are
 * found by the text the chunk template renders around their content, so only with templates that allow this, such as
 * the default template (see {@link #getPassageFrame()}); with another template, every chunk is sent.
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
     * The shortest new text of a chunk that counts as already in the conversation when the documents of an earlier
     * message contain it, about one short sentence: a shorter text may occur elsewhere by chance, and leaving it out
     * would save next to nothing.
     */
    private static final int MIN_NEW_TEXT_LENGTH = 40;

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
     * has no whitespace at its end, it does not end with a line break, so {@link #renderResult(String, String, String)}
     * adds the same line break after it.
     */
    private static final String ROOM_PLACEHOLDER = "x";

    /**
     * Rendered in place of the placeholders, the markers show where the chunk template puts the index, the URL and the
     * content of a passage. They are delimited by NUL characters, which a template cannot contain, as XML cannot.
     */
    private static final String INDEX_MARKER = "\0index\0";

    private static final String URL_MARKER = "\0url\0";

    private static final String CONTENT_MARKER = "\0content\0";

    private static final Pattern INDEX_OR_URL_MARKER =
        Pattern.compile(Pattern.quote(INDEX_MARKER) + '|' + Pattern.quote(URL_MARKER));

    /**
     * A URL marker without a double quote, an angle bracket or white space right before or after it: characters that
     * are not allowed in a URL, so that the URL of a page cannot be taken for the start or the end of a longer one.
     */
    private static final Pattern URL_MARKER_NOT_DELIMITED = Pattern.compile(
        "(?<![\"<>\\s])" + Pattern.quote(URL_MARKER) + '|' + Pattern.quote(URL_MARKER) + "(?![\"<>\\s])");

    /**
     * The {@code <} of an opening or closing tag of {@code documents}.
     */
    private static final Pattern DOCUMENTS_TAG_START = getTagStart(Set.of(RAGPromptMessages.DOCUMENTS_ELEMENT));

    /**
     * The search results.
     *
     * @param text the text of the search results
     * @param searchResults how the passages became the search results
     */
    record Rendering(String text, SearchResults searchResults)
    {
    }

    /**
     * The text the chunk template renders around the content of every passage.
     *
     * @param head the text before the content, with the markers of the placeholders
     * @param end the text after the content, up to the next placeholder: the same for every passage
     */
    private record PassageFrame(String head, String end)
    {
    }

    private final String chunkTemplate;

    private final Integer maxLength;

    /**
     * The {@code <} of a tag of the structure of the search results.
     */
    private final Pattern structureTagStart;

    /**
     * The text around the content of a passage, or {@code null} when the passages of the chunk template cannot be found
     * in earlier documents.
     */
    private final PassageFrame passageFrame;

    /**
     * @param chunkTemplate the template of a search result, with the placeholders {@code {{url}}}, {@code {{index}}}
     *     and {@code {{content}}}; blank for the default template
     * @param maxLength the maximum length of the search results, or {@code null} for none
     */
    SearchResultsRenderer(String chunkTemplate, Integer maxLength)
    {
        String template = StringUtils.isBlank(chunkTemplate) ? DEFAULT_CHUNK_TEMPLATE : chunkTemplate;
        // Before the placeholders are replaced: the search results cannot end the documents they are sent in.
        this.chunkTemplate = DOCUMENTS_TAG_START.matcher(template).replaceAll(ESCAPED_TAG_START);
        this.maxLength = maxLength;
        this.structureTagStart = getStructureTagStart(this.chunkTemplate);
        this.passageFrame = getPassageFrame();
    }

    /**
     * @param chunks the chunks found, ordered by page, see {@link ContextPassages#of(List, Predicate)}
     * @param earlierDocuments the documents of earlier messages of the conversation, see
     *     {@link RAGPromptMessages#getEarlierDocuments(List)}; the chunks they contain are left out, and their pages
     *     get a notice instead
     * @return the search results made of the passages of the chunks
     */
    Rendering renderChunks(List<Context> chunks, List<String> earlierDocuments)
    {
        return render(ContextPassages.of(chunks, chunk -> isInConversation(chunk, earlierDocuments)));
    }

    /**
     * A chunk is in the conversation when the documents of one earlier message hold a passage of its page whose content
     * starts with the prefix of the chunk (the page and the headings above it, which every passage of the chunk starts
     * with; empty when unknown) and contains the text the chunk adds to a passage
     * ({@link ChunkJoiner#getNewText(Context)}), both protected as in the search results. A chunk without URL is never
     * in the conversation, nor any chunk when the passages of the chunk template cannot be found (see
     * {@link #getPassageFrame()}). The documents are searched for the text instead of recording which chunks were
     * sent before, so a chunk the documents lack, e.g. because its passage was cut, is sent again.
     *
     * @param chunk a chunk found
     * @param earlierDocuments the documents of earlier messages
     * @return whether one of the documents contains the chunk
     */
    private boolean isInConversation(Context chunk, List<String> earlierDocuments)
    {
        String newText = ChunkJoiner.getNewText(chunk);
        String url = renderUrl(chunk.url());
        if (this.passageFrame == null || url.isBlank() || newText.length() < MIN_NEW_TEXT_LENGTH) {
            return false;
        }
        String text = protectStructure(newText);
        String prefix = protectStructure(ChunkJoiner.getPrefix(chunk));
        Pattern head = getHeadPattern(url);
        return earlierDocuments.stream().filter(documents -> documents.contains(text))
            .anyMatch(documents -> containsPassage(documents, head, prefix, text));
    }

    /**
     * @param documents the documents of an earlier message
     * @param head the text before the content of a passage of the page
     * @param prefix the start of the content
     * @param text the text to find in the content
     * @return whether the documents hold a passage whose content, from the head to the next occurrence of the end of
     *     the passage frame, starts with the prefix and contains the text; content that has a tag of the chunk template
     *     runs across passages, e.g. of documents rendered with another template, and does not count
     */
    private boolean containsPassage(String documents, Pattern head, String prefix, String text)
    {
        boolean found = false;
        Matcher passage = head.matcher(documents);
        while (!found && passage.find()) {
            int contentEnd = documents.indexOf(this.passageFrame.end(), passage.end());
            found = contentEnd >= 0 && isContent(documents.substring(passage.end(), contentEnd), prefix, text);
        }
        return found;
    }

    private boolean isContent(String content, String prefix, String text)
    {
        return content.startsWith(prefix) && content.contains(text) && !this.structureTagStart.matcher(content).find();
    }

    /**
     * @param url the URL of a page, as rendered
     * @return the pattern of the text before the content of a passage of the page: any number as index
     */
    private Pattern getHeadPattern(String url)
    {
        String head = this.passageFrame.head();
        StringBuilder regex = new StringBuilder();
        Matcher marker = INDEX_OR_URL_MARKER.matcher(head);
        int literalStart = 0;
        while (marker.find()) {
            regex.append(Pattern.quote(head.substring(literalStart, marker.start())));
            regex.append(INDEX_MARKER.equals(marker.group()) ? "\\d+" : Pattern.quote(url));
            literalStart = marker.end();
        }
        regex.append(Pattern.quote(head.substring(literalStart)));
        return Pattern.compile(regex.toString());
    }

    /**
     * The text around the content of a passage, from the rendering of the chunk template with markers. The passages of
     * the template can only be found in earlier documents when
     * <ul>
     * <li>the template has the content once;</li>
     * <li>the text before the content has a tag of the template, and the text after it, up to the next placeholder, as
     * well: page text cannot contain these tags, so it can neither start a passage nor end one;</li>
     * <li>the text before the content has the URL, each time between double quotes, angle brackets or white space,
     * which are not allowed in a URL.</li>
     * </ul>
     *
     * @return the text around the content, or {@code null} when the passages cannot be found
     */
    private PassageFrame getPassageFrame()
    {
        String rendered = renderResult(INDEX_MARKER, URL_MARKER, CONTENT_MARKER);
        int content = rendered.indexOf(CONTENT_MARKER);
        if (content < 0 || content != rendered.lastIndexOf(CONTENT_MARKER)) {
            return null;
        }
        String head = rendered.substring(0, content);
        String tail = rendered.substring(content + CONTENT_MARKER.length());
        Matcher placeholder = INDEX_OR_URL_MARKER.matcher(tail);
        String end = placeholder.find() ? tail.substring(0, placeholder.start()) : tail;
        boolean hasTags = this.structureTagStart.matcher(head).find() && this.structureTagStart.matcher(end).find();
        boolean hasUrl = head.contains(URL_MARKER) && !URL_MARKER_NOT_DELIMITED.matcher(head).find();
        return hasTags && hasUrl ? new PassageFrame(head, end) : null;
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
        for (PagePassages page : pages) {
            List<Passage> passages = page.passages().stream().map(passage -> trace(passage, chosen)).toList();
            Passage inConversation = page.inConversation() == null ? null : trace(page.inConversation(), chosen);
            tracedPages.add(new Page(page.collectionId(), page.documentId(), page.url(), passages,
                page.leftOutChunks(), inConversation));
        }
        List<Context> sent = getChosenContexts(pages, chosen);
        String text = sent.isEmpty() ? NO_RESULTS : renderResults(sent);
        return new Rendering(text, new SearchResults(this.maxLength, text.length(),
            ContextPassages.MAX_CHUNKS_PER_PAGE, MIN_CUT_LENGTH, tracedPages, sent));
    }

    /**
     * @return the passages and notices in the search results, with their content, cut for the cut passages
     */
    private Map<JoinedPassage, String> choose(List<PagePassages> pages)
    {
        Map<JoinedPassage, String> chosen = new HashMap<>();
        Set<JoinedPassage> notices = getNotices(pages);
        List<JoinedPassage> rankOrder = getRankOrder(pages);
        for (JoinedPassage passage : rankOrder) {
            chosen.put(passage, passage.context().content());
            if (this.maxLength != null && !fits(pages, chosen)) {
                int room = getRoom(pages, chosen, passage);
                if (room >= MIN_CUT_LENGTH && !notices.contains(passage)) {
                    chosen.put(passage, cut(passage.context(), room));
                } else {
                    chosen.remove(passage);
                }
            }
        }
        Optional<JoinedPassage> best = chosen.isEmpty()
            ? rankOrder.stream().filter(passage -> !notices.contains(passage)).findFirst() : Optional.empty();
        if (best.isPresent()) {
            int room = getRoom(pages, chosen, best.get());
            // When the chunk template alone is longer than the maximum, the search results are longer as well.
            chosen.put(best.get(), cut(best.get().context(), room > 0 ? room : this.maxLength));
        }
        return chosen;
    }

    /**
     * @return the notices sent instead of the chunks that the conversation already contains, which are never cut
     */
    private static Set<JoinedPassage> getNotices(List<PagePassages> pages)
    {
        return pages.stream().map(PagePassages::inConversation).filter(Objects::nonNull).collect(Collectors.toSet());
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
            getResults(page).stream().sorted(Comparator.comparingInt(JoinedPassage::rank)).forEach(result::add);
        }
        return result;
    }

    /**
     * @return the chosen results, in the order of the search results, with their content
     */
    private static List<Context> getChosenContexts(List<PagePassages> pages, Map<JoinedPassage, String> chosen)
    {
        return pages.stream().flatMap(page -> getResults(page).stream()).filter(chosen::containsKey)
            .map(passage -> withContent(passage.context(), chosen.get(passage))).toList();
    }

    /**
     * @return the search results of a page, in the order they are rendered: its passages, then its notice that the
     *     conversation contains its other chunks, if any
     */
    private static List<JoinedPassage> getResults(PagePassages page)
    {
        List<JoinedPassage> results = new ArrayList<>(page.passages());
        if (page.inConversation() != null) {
            results.add(page.inConversation());
        }
        return results;
    }

    /**
     * @return what became of the passage
     */
    private static Passage trace(JoinedPassage passage, Map<JoinedPassage, String> chosen)
    {
        String content = chosen.get(passage);
        Context context = passage.context();
        return new Passage(context, passage.chunks(), passage.separation(), getUse(context, content),
            content == null ? 0 : content.length());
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
        int end = TextSplitter.findCut(content, length, TextSplitter.getLocale(passage.language()));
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
            result.append(renderResult(String.valueOf(i + 1), passages.get(i).url(), passages.get(i).content()));
        }
        return result.toString();
    }

    private String renderResult(String index, String url, String content)
    {
        // In one pass, so that a placeholder in the content or the URL is kept as it is.
        String result = StringUtils.replaceEach(this.chunkTemplate,
            new String[] { URL_PLACEHOLDER, CONTENT_PLACEHOLDER, INDEX_PLACEHOLDER },
            new String[] { renderUrl(url), content, index });
        return result.endsWith(NL) ? result : result + NL;
    }

    private String renderUrl(String url)
    {
        return protectStructure(Objects.toString(url, ""));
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
        return getTagStart(names);
    }

    /**
     * @param names the names of the elements, in lower case
     * @return the pattern of the {@code <} of an opening or closing tag of one of the elements: the whole name, in any
     *     case, with spaces and attributes
     */
    private static Pattern getTagStart(Set<String> names)
    {
        String nameAlternatives = names.stream().map(Pattern::quote).collect(Collectors.joining("|"));
        return Pattern.compile("<(?=\\s*/?\\s*(?:" + nameAlternatives + ")(?:[\\s/>]|$))", Pattern.CASE_INSENSITIVE);
    }

    private String protectStructure(String text)
    {
        return this.structureTagStart.matcher(text).replaceAll(ESCAPED_TAG_START);
    }

    private PagePassages withProtectedStructure(PagePassages page)
    {
        List<JoinedPassage> passages = page.passages().stream().map(this::withProtectedContent).toList();
        // The notice has no text of the page to protect.
        return new PagePassages(page.collectionId(), page.documentId(), page.url(), passages, page.leftOutChunks(),
            page.inConversation());
    }

    private JoinedPassage withProtectedContent(JoinedPassage passage)
    {
        return new JoinedPassage(withContent(passage.context(), protectStructure(passage.context().content())),
            passage.chunks(), passage.separation(), passage.rank());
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
