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

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.xwiki.contrib.llm.ChunkText;
import org.xwiki.contrib.llm.ChunkingMethod;
import org.xwiki.contrib.llm.Collection;
import org.xwiki.contrib.llm.Document;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.rendering.block.RawBlock;
import org.xwiki.rendering.block.XDOM;
import org.xwiki.rendering.parser.Parser;
import org.xwiki.rendering.syntax.Syntax;
import org.xwiki.test.annotation.AllComponents;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectComponentManager;
import org.xwiki.test.mockito.MockitoComponentManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * Checks that what the real chunking methods record about their chunks joins them exactly with {@link ChunkJoiner}, as
 * {@link ContextPassages} uses it:
 * the passages of a document hold each part of its text once, with its structure intact.
 *
 * @version $Id$
 */
@ComponentTest
@AllComponents
class ChunkJoinerChunkingContractTest
{
    private static final String TEXT = """
        # Handbook

        The first paragraph is here. It has two sentences.

        The second paragraph follows, a little longer than the first one, and ends here.

        Words without end: aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.
        Last line.""";

    private static final String TABLE = "| H1 | H2 |\n| --- | --- |\n| a1 | b1 |\n| a2 | b2 |\n| a3 | b3 |";

    private static final String TABLE_SOURCE = "|=H1|=H2\n|a1|b1\n|a2|b2\n|a3|b3";

    private static final String CHINESE = "这是第一句话，它说明了文档的目的。这是第二句话，它描述了安装的步骤。"
        + "这是第三句话，它解释了配置的方法。这是第四句话，它总结了全部内容。";

    /**
     * A page title longer than a quarter of the maximum size of 200 used with it, so that every breadcrumb that starts
     * with it is cut to the same prefix, {@link #CUT_TITLE}.
     */
    private static final String LONG_TITLE = "Handbook of the rules for working with coding assistants in projects";

    private static final String CUT_TITLE = "Handbook of the rules for working with coding ass…";

    private static final String RULE = "The rule below applies to every project.";

    private static final String INTRO = "Intro text of the section.";

    @InjectComponentManager
    private MockitoComponentManager componentManager;

    @Mock
    private Collection collection;

    @Mock
    private Document document;

    @BeforeEach
    void setUp()
    {
        when(this.document.getBreadcrumb()).thenReturn(List.of("Page"));
        when(this.document.getLanguage()).thenReturn("en");
    }

    @Test
    void maxCharsWithOverlap() throws Exception
    {
        assertMaxCharsPassages(80, 30);
    }

    @Test
    void maxCharsWithoutOverlap() throws Exception
    {
        assertMaxCharsPassages(60, 0);
    }

    @Test
    void maxCharsWithAnOverlapStartingInAWord() throws Exception
    {
        // The long word has no boundary to start the overlap at.
        assertMaxCharsPassages(40, 15);
    }

    @Test
    void sectionsWithALongParagraph() throws Exception
    {
        String paragraph = "The first sentence is here. The second one follows now. The third ends it.";

        assertSectionsPassages("= A =\n\nShort one.\n\n" + paragraph + "\n\nShort two.", 50, 12,
            List.of("Page > A\n\nShort one.\n\n" + paragraph + "\n\nShort two."));
        assertSectionsPassages("= A =\n\nShort one.\n\n" + paragraph + "\n\nShort two.", 50, 0,
            List.of("Page > A\n\nShort one.\n\n" + paragraph + "\n\nShort two."));
    }

    @Test
    void sectionsWithLeadsOfWholeParagraphs() throws Exception
    {
        String source = "= A =\n\nA one.\n\nB two.\n\nC three.\n\nLong paragraph number 1 goes here. Long paragraph "
            + "number 2 goes here. Long paragraph number 3 goes here.";

        assertSectionsPassages(source, 80, 30, List.of("Page > A\n\nA one.\n\nB two.\n\nC three.\n\nLong paragraph "
            + "number 1 goes here. Long paragraph number 2 goes here. Long paragraph number 3 goes here."));
    }

    @Test
    void sectionsWithChineseText() throws Exception
    {
        when(this.document.getLanguage()).thenReturn("zh");

        assertSectionsPassages("= 标题 =\n\n" + CHINESE, 50, 0, List.of("Page > 标题\n\n" + CHINESE));
        assertSectionsPassages("= 标题 =\n\n" + CHINESE, 50, 10, List.of("Page > 标题\n\n" + CHINESE));
    }

    @Test
    void sectionsWithATableWithHeaderRow() throws Exception
    {
        assertSectionsPassages("= T =\n\n" + TABLE_SOURCE, 60, 15, List.of("Page > T\n\n" + TABLE));
        assertSectionsPassages("= T =\n\n" + TABLE_SOURCE, 60, 0, List.of("Page > T\n\n" + TABLE));
    }

    @Test
    void sectionsWithATableWithoutHeaderRow() throws Exception
    {
        assertSectionsPassages("= T =\n\n|a0|b0\n|a1|b1\n|a2|b2\n|a3|b3", 40, 15,
            // As the whole table renders: without a header row, there is no separator line.
            List.of("Page > T\n\n| a0 | b0 |\n| a1 | b1 |\n| a2 | b2 |\n| a3 | b3 |"));
    }

    @Test
    void sectionsWithATableWhoseHeaderRowIsNotRepeated() throws Exception
    {
        String header = "|=%s|=%s".formatted("x".repeat(20), "y".repeat(20));

        assertSectionsPassages("= T =\n\n" + header + "\n|a1|b1\n|a2|b2\n|a3|b3", 80, 0,
            List.of("Page > T\n\n| %s | %s |\n| --- | --- |\n| a1 | b1 |\n| a2 | b2 |\n| a3 | b3 |"
                .formatted("x".repeat(20), "y".repeat(20))));
    }

    @Test
    void sectionsWithAParagraphFollowedByALongTable() throws Exception
    {
        assertSectionsPassages("= T =\n\nIntro text. Last bit.\n\n" + TABLE_SOURCE + "\n\nAfter the table.", 60, 15,
            List.of("Page > T\n\nIntro text. Last bit.\n\n" + TABLE + "\n\nAfter the table."));
    }

    @Test
    void sectionsWithALongList() throws Exception
    {
        String list = "1. first item\n1. second item\n1. third item";
        String rendered = "Page > L\n\n1. first item\n2. second item\n3. third item";

        assertSectionsPassages("= L =\n\n" + list, 40, 15, List.of(rendered));
        assertSectionsPassages("= L =\n\n" + list, 40, 0, List.of(rendered));
    }

    @Test
    void sectionsWithAListItemSplitAsText() throws Exception
    {
        assertSectionsPassages(
            "= A =\n\n* (((\nFirst paragraph of the item is here.\n\nSecond paragraph of the item is here.\n)))", 80,
            15,
            List.of("Page > A\n\n- First paragraph of the item is here.\n\n  Second paragraph of the item is here."));
    }

    @Test
    void sectionsWithALongCodeBlock() throws Exception
    {
        // Each piece is a fenced block of its own: they are not joined, and each passage holds whole lines once.
        assertSectionsPassages("= C =\n\n{{{\nline one\nline two\nline three\n}}}", 40, 10,
            List.of("Page > C\n\n```\nline one\nline two\n```", "Page > C\n\n```\nline two\nline three\n```"));
        assertSectionsPassages("= C =\n\n{{{\nline one\nline two\nline three\n}}}", 40, 0,
            List.of("Page > C\n\n```\nline one\nline two\n```", "Page > C\n\n```\nline three\n```"));
    }

    @Test
    void sectionsWithDifferentBreadcrumbs() throws Exception
    {
        assertSectionsPassages("= A =\n\nFirst paragraph here. It has two sentences.\n\n= B =\n\nSecond one.", 60, 30,
            List.of("Page > A\n\nFirst paragraph here. It has two sentences.", "Page > B\n\nSecond one."));
    }

    @Test
    void sectionsWithTheStartOfASubsectionListInTheChunkOfItsParent() throws Exception
    {
        // Cut to the same breadcrumb, the chunks of both sections are joined.
        when(this.document.getBreadcrumb()).thenReturn(List.of(LONG_TITLE));
        List<String> items = IntStream.rangeClosed(1, 10).mapToObj("Item number %02d"::formatted).toList();
        String source = "= A =\n\n%s\n\n== A1 ==\n\n* %s\n\nAfter the list.".formatted(RULE,
            String.join("\n* ", items));
        String expected = "%s\n\n%s\n\n## A1\n\n- %s\n\nAfter the list.".formatted(CUT_TITLE, RULE,
            String.join("\n- ", items));

        // 5 items fit into the chunk of the parent; with an overlap, the rest repeats the fifth one.
        assertSectionsPassages(source, 200, 20, List.of(expected));
        assertSectionsPassages(source, 200, 0, List.of(expected));
    }

    @Test
    void sectionsWithTheStartOfASubsectionInTheChunkOfItsParentAndALead() throws Exception
    {
        when(this.document.getBreadcrumb()).thenReturn(List.of(LONG_TITLE));
        String paragraphs = "First paragraph of the subsection is here.\n\nSecond one. It ends with this sentence."
            + "\n\nThird paragraph of the subsection, after the lead.";

        // The first two paragraphs fit into the chunk of the parent; the rest repeats the last sentence of the second.
        assertSectionsPassages("= A =\n\n%s\n\n== A1 ==\n\n%s".formatted(RULE, paragraphs), 200, 30,
            List.of("%s\n\n%s\n\n## A1\n\n%s".formatted(CUT_TITLE, RULE, paragraphs)));
    }

    @Test
    void sectionsWithTheStartOfASubsectionInTheLastChunkOfItsSplitParent() throws Exception
    {
        when(this.document.getBreadcrumb()).thenReturn(List.of(LONG_TITLE));
        String parent = IntStream.rangeClosed(1, 3).mapToObj(i -> "Parent paragraph %d ".formatted(i)
            + "p".repeat(41)).collect(Collectors.joining("\n\n"));
        String subsection = IntStream.rangeClosed(1, 2).mapToObj(i -> "Subsection paragraph %d ".formatted(i)
            + "s".repeat(37)).collect(Collectors.joining("\n\n"));

        // The parent is split after its second paragraph; its third one and the first one of the subsection fill the
        // second chunk.
        assertSectionsPassages("= A =\n\n%s\n\n== A1 ==\n\n%s".formatted(parent, subsection), 200, 0,
            List.of("%s\n\n%s\n\n## A1\n\n%s".formatted(CUT_TITLE, parent, subsection)));
    }

    @Test
    void sectionsWithTheStartOfASubsectionInTheLastChunkOfItsSplitParentAndLeads() throws Exception
    {
        when(this.document.getBreadcrumb()).thenReturn(List.of(LONG_TITLE));
        String parent = IntStream.rangeClosed(1, 4)
            .mapToObj("Parent %d starts here. Its lead sentence is here."::formatted)
            .collect(Collectors.joining("\n\n"));
        String subsection = "Subsection starts with this sentence. Then a short one.\n\nSubsection paragraph 2 "
            + "s".repeat(37);

        // The parent is split after its third paragraph; the second chunk repeats its last sentence, and has the
        // fourth paragraph and the first one of the subsection. The third chunk repeats the last sentence of that one.
        assertSectionsPassages("= A =\n\n%s\n\n== A1 ==\n\n%s".formatted(parent, subsection), 200, 30,
            List.of("%s\n\n%s\n\n## A1\n\n%s".formatted(CUT_TITLE, parent, subsection)));
    }

    @Test
    void sectionsWithAParagraphFollowedByALongTableThatStartsInItsChunk() throws Exception
    {
        // The header row and 6 rows fill the chunk of the paragraph; the rest repeats the header row and takes the
        // paragraph after the table.
        String rows = IntStream.rangeClosed(1, 12).mapToObj(i -> "|k%02d|value %02d".formatted(i, i))
            .collect(Collectors.joining("\n"));
        String renderedRows = IntStream.rangeClosed(1, 12).mapToObj(i -> "| k%02d | value %02d |".formatted(i, i))
            .collect(Collectors.joining("\n"));
        String source = "= T =\n\n%s\n\n|=Name|=Value\n%s\n\nAfter the table.".formatted(INTRO, rows);
        String expected = "Page > T\n\n%s\n\n| Name | Value |\n| --- | --- |\n%s\n\nAfter the table.".formatted(INTRO,
            renderedRows);

        assertSectionsPassages(source, 200, 15, List.of(expected));
        assertSectionsPassages(source, 200, 0, List.of(expected));
    }

    @Test
    void sectionsWithAParagraphFollowedByALongListThatStartsInItsChunk() throws Exception
    {
        // 9 items fill the chunk of the paragraph; with an overlap, the rest repeats the ninth one.
        List<String> items = IntStream.rangeClosed(1, 12).mapToObj("Item number %02d"::formatted).toList();
        String source = "= L =\n\n%s\n\n* %s\n\nAfter the list.".formatted(INTRO, String.join("\n* ", items));
        String expected = "Page > L\n\n%s\n\n- %s\n\nAfter the list.".formatted(INTRO, String.join("\n- ", items));

        assertSectionsPassages(source, 200, 20, List.of(expected));
        assertSectionsPassages(source, 200, 0, List.of(expected));
    }

    @Test
    void sectionsWithAParagraphFollowedByALongCodeBlockThatStartsInItsChunk() throws Exception
    {
        // 10 lines fill the chunk of the paragraph. The rest is fenced again: it is a passage of its own.
        List<String> lines = IntStream.rangeClosed(1, 14).mapToObj("line number %02d"::formatted).toList();

        assertSectionsPassages("= C =\n\n%s\n\n{{{\n%s\n}}}".formatted(INTRO, String.join("\n", lines)), 200, 0,
            List.of("Page > C\n\n%s\n\n```\n%s\n```".formatted(INTRO, String.join("\n", lines.subList(0, 10))),
                "Page > C\n\n```\n%s\n```".formatted(String.join("\n", lines.subList(10, 14)))));
    }

    @Test
    void sectionsWithTheTextOfAParentMovedToTheChunkOfItsSubsection() throws Exception
    {
        // Cut to the same breadcrumb, all chunks are joined. The chunk of A1 is closed before A2, whose bullet line
        // starts the next chunk with the heading of A2a and 7 items; the heading of A2 is only in the breadcrumb of
        // that chunk, so the joined text has the text of the chunks, without it.
        when(this.document.getBreadcrumb()).thenReturn(List.of(LONG_TITLE));
        List<String> items = IntStream.rangeClosed(1, 10).mapToObj("Item number %02d"::formatted).toList();
        String text = "Text of A1, " + "x".repeat(48);
        String source = "= A =\n\n== A1 ==\n\n%s\n\n== A2 ==\n\n* Mode: allowed if\n\n=== A2a ===\n\n* %s".formatted(
            text, String.join("\n* ", items));

        assertSectionsPassages(source, 200, 0, List.of("%s\n\n## A1\n\n%s\n\n- Mode: allowed if\n\n### A2a\n\n- %s"
            .formatted(CUT_TITLE, text, String.join("\n- ", items))));
    }

    private void assertMaxCharsPassages(int maxSize, int overlap) throws Exception
    {
        when(this.document.getIndexableXDOM()).thenReturn(new XDOM(List.of(new RawBlock(TEXT, Syntax.PLAIN_1_0))));
        List<ChunkText> chunks = chunk("maxChars", maxSize, overlap);

        assertTrue(chunks.size() > 2, "The text must be split into several chunks to test their joining");
        assertEquals(List.of(TEXT), join(chunks));
    }

    private void assertSectionsPassages(String source, int maxSize, int overlap, List<String> expected)
        throws Exception
    {
        Parser parser = this.componentManager.getInstance(Parser.class, Syntax.XWIKI_2_1.toIdString());
        when(this.document.getIndexableXDOM()).thenReturn(parser.parse(new StringReader(source)));
        List<ChunkText> chunks = chunk("sections", maxSize, overlap);

        assertTrue(chunks.size() > 1, "The text must be split into several chunks to test their joining");
        assertEquals(expected, join(chunks));
    }

    private List<ChunkText> chunk(String method, int maxSize, int overlap) throws Exception
    {
        when(this.collection.getChunkingMaxSize()).thenReturn(maxSize);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(overlap);
        return this.componentManager.<ChunkingMethod>getInstance(ChunkingMethod.class, method)
            .chunk(this.collection, this.document);
    }

    /**
     * @return the passages of the given chunks of one document, all of them, as the context search joins them
     */
    private static List<String> join(List<ChunkText> chunks)
    {
        List<Context> contexts = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            ChunkText text = chunks.get(i);
            contexts.add(new Context("collection", "document", null, "url", text.content(), null, null, i,
                text.prefixLength(), text.continuation()));
        }
        return ContextPassages.join(contexts, contexts).stream().map(passage -> passage.context().content())
            .toList();
    }
}
