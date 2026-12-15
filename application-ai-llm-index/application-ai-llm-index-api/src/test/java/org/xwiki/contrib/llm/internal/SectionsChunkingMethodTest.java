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
import java.util.Arrays;
import java.util.Collections;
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
import org.xwiki.contrib.llm.openai.Context.Continuation;
import org.xwiki.rendering.block.HeaderBlock;
import org.xwiki.rendering.block.ParagraphBlock;
import org.xwiki.rendering.block.WordBlock;
import org.xwiki.rendering.block.XDOM;
import org.xwiki.rendering.listener.HeaderLevel;
import org.xwiki.rendering.parser.Parser;
import org.xwiki.rendering.syntax.Syntax;
import org.xwiki.test.annotation.AllComponents;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectComponentManager;
import org.xwiki.test.mockito.MockitoComponentManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

/**
 * Component test for {@link SectionsChunkingMethod}, on documents parsed from XWiki 2.1 sources and rendered with the
 * real {@link IndexTextRenderer}.
 *
 * @version $Id$
 */
@ComponentTest
@AllComponents
class SectionsChunkingMethodTest
{
    private static final String P1 = "Alpha " + "a".repeat(34);

    private static final String P2 = "Beta " + "b".repeat(35);

    private static final String P3 = "Gamma " + "c".repeat(34);

    private static final String S1 = "First paragraph here. It has two sentences.";

    private static final String S2 = "Second paragraph is short.";

    private static final String S3 = "Third paragraph closes the section now.";

    private static final String VIDEO = "Video: APPROVED (under the following conditions)";

    private static final String INTRO = "Intro text of the section.";

    private static final String LONG_PARAGRAPH =
        "Long paragraph number 1 goes here. Long paragraph number 2 goes here. Long paragraph number 3 goes here.";

    @InjectComponentManager
    private MockitoComponentManager componentManager;

    @Mock
    private Collection collection;

    @Mock
    private Document document;

    private ChunkingMethod chunkingMethod;

    @BeforeEach
    void setUp() throws Exception
    {
        this.chunkingMethod = this.componentManager.getInstance(ChunkingMethod.class, "sections");
        when(this.document.getBreadcrumb()).thenReturn(List.of("Page"));
        when(this.document.getLanguage()).thenReturn("en");
        when(this.collection.getChunkingOverlapOffset()).thenReturn(0);
    }

    @Test
    void smallDocumentIsOneChunkWithItsHeadings() throws Exception
    {
        setUpDocument("Intro text.\n\n= A =\n\nText A.\n\n== A1 ==\n\nText A1.", 1000);
        when(this.document.getBreadcrumb()).thenReturn(List.of("Space", "Page"));

        assertChunks(List.of("Space > Page\n\nIntro text.\n\n# A\n\nText A.\n\n## A1\n\nText A1."));
    }

    @Test
    void sectionsThatDoNotFitTogetherHaveTheirHeadingsAsBreadcrumb() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s\n\n= B =\n\n%s".formatted(P1, P2, P3), 80);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The text of the document is "# A", P1, "## A1", P2, "# B", P3, separated by empty lines.
        assertEquals(List.of(first("Page > A\n\n" + P1, 10, 5, 45),
            afterEmptyLine("Page > A > A1\n\n" + P2, 15, 54, 94), afterEmptyLine("Page > B\n\n" + P3, 10, 101, 141)),
            chunks);
    }

    @Test
    void flatHeadingsAreSectionsToo() throws Exception
    {
        XDOM xdom = new XDOM(List.of(header(HeaderLevel.LEVEL1, "A"), paragraph(P1), header(HeaderLevel.LEVEL2, "A1"),
            paragraph(P2), header(HeaderLevel.LEVEL1, "B"), paragraph(P3)));
        when(this.document.getIndexableXDOM()).thenReturn(xdom);
        when(this.collection.getChunkingMaxSize()).thenReturn(80);

        assertChunks(List.of("Page > A\n\n" + P1, "Page > A > A1\n\n" + P2, "Page > B\n\n" + P3));
    }

    @Test
    void siblingSectionsAreMergedButNotAcrossBranches() throws Exception
    {
        setUpDocument("= A =\n\n== A1 ==\n\nOne.\n\n== A2 ==\n\nTwo.\n\n= B =\n\n" + P3, 60);

        assertChunks(List.of("Page > A\n\n## A1\n\nOne.\n\n## A2\n\nTwo.", "Page > B\n\n" + P3));
    }

    @Test
    void largeParagraphIsSplitAtSentences() throws Exception
    {
        setUpDocument("= A =\n\nThe first sentence is here. The second one follows now. The third ends it.", 50);

        assertChunks(List.of("Page > A\n\nThe first sentence is here.", "Page > A\n\nThe second one follows now.",
            "Page > A\n\nThe third ends it."));
    }

    @Test
    void partsOfASplitParagraphOverlap() throws Exception
    {
        setUpDocument("= A =\n\nThe first sentence is here. The second one follows now. The third ends it.", 50);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(10);

        assertChunks(List.of("Page > A\n\nThe first sentence is here.",
            "Page > A\n\nis here. The second one follows now.", "Page > A\n\nnow. The third ends it."));
    }

    @Test
    void chunksOfASectionSplitBetweenBlocksOverlapByWholeLines() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n%s\n\n%s".formatted(S1, S2, S3), 100);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(30);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The text of the document is "# A", S1, S2, S3, separated by empty lines: S1 is at 5 to 48, S2 at 50 to 76,
        // S3 at 78 to 117. S2 is shorter than the overlap and starts a line, so the second chunk repeats it whole.
        assertEquals(List.of(first("Page > A\n\n" + S1 + "\n\n" + S2, 10, 5, 76),
            repeating("Page > A\n\n" + S2 + "\n\n" + S3, S2, 50, 117)), chunks);
    }

    @Test
    void chunksOfASectionSplitBetweenBlocksOverlapBySentences() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n%s".formatted(S1, S2), 70);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(30);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // S1 is longer than the overlap: the second chunk repeats its last sentence, which starts at 48 - 21.
        assertEquals(List.of(first("Page > A\n\n" + S1, 10, 5, 48),
            repeating("Page > A\n\nIt has two sentences.\n\n" + S2, "It has two sentences.", 27, 76)), chunks);
    }

    @Test
    void chunksBeforeAndAfterABlockSplitOnItsOwnOverlapToo() throws Exception
    {
        setUpDocument("= A =\n\nShort one.\n\nThe first sentence is here. The second one follows now. The third ends "
            + "it.\n\nShort two.", 50);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(12);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The text of the document is "# A", "Short one." at 5 to 15, the paragraph at 17 to 91 and "Short two." at
        // 93 to 103. "Short one." has neither a line nor a sentence start after its beginning, so only its last word is
        // repeated.
        assertEquals(List.of(first("Page > A\n\nShort one.", 10, 5, 15),
            repeating("Page > A\n\none.\n\nThe first sentence is here.", "one.", 11, 45),
            repeating("Page > A\n\nis here. The second one follows now.", "is here.", 36, 73),
            repeating("Page > A\n\nfollows now. The third ends it.", "follows now.", 60, 91),
            repeating("Page > A\n\nends it.\n\nShort two.", "ends it.", 83, 103)), chunks);
    }

    @Test
    void leadIsNotAChunkOfItsOwn() throws Exception
    {
        setUpDocument("= A =\n\nIntro. Nineteen chars yes.\n\nAlpha beta gamma delta. Epsilon zeta eta theta iota.",
            50);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(19);

        // Each piece takes more than half of the new text that fits beside its overlap.
        assertChunks(List.of("Page > A\n\nIntro. Nineteen chars yes.",
            "Page > A\n\nNineteen chars yes.\n\nAlpha beta gamma", "Page > A\n\nAlpha beta gamma delta. Epsilon zeta",
            "Page > A\n\nEpsilon zeta eta theta iota."));
    }

    @Test
    void piecesOfAParagraphWithAnEmptyLineOverlap() throws Exception
    {
        setUpDocument(
            "= A =\n\n* (((\nFirst paragraph of the item is here.\n\nSecond paragraph of the item is here.\n)))", 80);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(15);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The item is split as text after the empty line; the overlap is counted from the end of its first paragraph.
        assertEquals(List.of(first("Page > A\n\n- First paragraph of the item is here.", 10, 5, 84),
            repeating("Page > A\n\nitem is here.\n\n  Second paragraph of the item is here.", "item is here.", 5, 84)),
            chunks);
    }

    @Test
    void tableAfterALeadStillRepeatsItsRows() throws Exception
    {
        setUpDocument("= T =\n\nIntro text. Last bit.\n\n|=H1|=H2\n|a1|b1\n|a2|b2\n|a3|b3\n\nAfter the table.", 60);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(15);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The paragraph is at 5 to 26, its last sentence from 17, the table at 28 to 89 and the last paragraph at 91 to
        // 107. The rows of the table are no text to take a lead from.
        assertEquals(List.of(first("Page > T\n\nIntro text. Last bit.", 10, 5, 26),
            repeating("Page > T\n\nLast bit.\n\n| H1 | H2 |\n| --- | --- |\n| a1 | b1 |", "Last bit.", 17, 89),
            // The header row and the repeated row are already in the chunk before.
            repeating("Page > T\n\n| H1 | H2 |\n| --- | --- |\n| a1 | b1 |\n| a2 | b2 |",
                "| H1 | H2 |\n| --- | --- |\n| a1 | b1 |", 28, 89),
            repeating("Page > T\n\n| H1 | H2 |\n| --- | --- |\n| a2 | b2 |\n| a3 | b3 |",
                "| H1 | H2 |\n| --- | --- |\n| a2 | b2 |", 28, 89),
            afterEmptyLine("Page > T\n\nAfter the table.", 10, 91, 107)), chunks);
    }

    @Test
    void leadTakesTheLastWholeParagraphsThatFitButNotAllOfThem() throws Exception
    {
        setUpDocument("= A =\n\nA one.\n\nB two.\n\nC three.\n\n" + LONG_PARAGRAPH, 80);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(30);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // "A one." is at 5 to 11, "B two." at 13 to 19, "C three." at 21 to 29 and the long paragraph at 31 to 135. All
        // three short paragraphs would fit into the overlap, but the lead never repeats a whole chunk.
        assertEquals(List.of(first("Page > A\n\nA one.\n\nB two.\n\nC three.", 10, 5, 29),
            repeating("Page > A\n\nB two.\n\nC three.\n\nLong paragraph number 1 goes here.", "B two.\n\nC three.",
                13, 66),
            repeating("Page > A\n\nparagraph number 1 goes here. Long paragraph number 2 goes here.",
                "paragraph number 1 goes here.", 36, 101),
            repeating("Page > A\n\nparagraph number 2 goes here. Long paragraph number 3 goes here.",
                "paragraph number 2 goes here.", 71, 135)),
            chunks);
    }

    @Test
    void codeBlockGivesNoLead() throws Exception
    {
        setUpDocument("= C =\n\n{{{\nline one\nline two\nline three\n}}}\n\nAfter the code block here.", 50);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(20);

        assertChunks(List.of("Page > C\n\n```\nline one\nline two\nline three\n```",
            "Page > C\n\nAfter the code block here."));
    }

    @Test
    void chunksOfDifferentSectionsDoNotOverlap() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n= B =\n\n%s".formatted(S1, S2), 60);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(30);

        assertChunks(List.of("Page > A\n\n" + S1, "Page > B\n\n" + S2));
    }

    @Test
    void piecesOfATableOverlapByWholeRows() throws Exception
    {
        setUpDocument("= T =\n\n|=H1|=H2\n|a1|b1\n|a2|b2\n|a3|b3", 60);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(15);

        assertChunks(List.of("Page > T\n\n| H1 | H2 |\n| --- | --- |\n| a1 | b1 |\n| a2 | b2 |",
            "Page > T\n\n| H1 | H2 |\n| --- | --- |\n| a2 | b2 |\n| a3 | b3 |"));
    }

    @Test
    void piecesOfAListOverlapByWholeItemsKeepingTheNumbers() throws Exception
    {
        setUpDocument("= L =\n\n1. first item\n1. second item\n1. third item", 40);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(15);

        assertChunks(List.of("Page > L\n\n1. first item\n2. second item", "Page > L\n\n2. second item\n3. third item"));
    }

    @Test
    void piecesOfACodeBlockOverlapByWholeLines() throws Exception
    {
        setUpDocument("= C =\n\n{{{\nline one\nline two\nline three\n}}}", 40);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(10);

        assertChunks(List.of("Page > C\n\n```\nline one\nline two\n```", "Page > C\n\n```\nline two\nline three\n```"));
    }

    @Test
    void largeTableIsSplitBetweenRowsRepeatingItsHeaderRow() throws Exception
    {
        setUpDocument("= T =\n\n|=H1|=H2\n|a1|b1\n|a2|b2\n|a3|b3", 60);

        assertChunks(List.of("Page > T\n\n| H1 | H2 |\n| --- | --- |\n| a1 | b1 |\n| a2 | b2 |",
            "Page > T\n\n| H1 | H2 |\n| --- | --- |\n| a3 | b3 |"));
    }

    @Test
    void largeNumberedListIsSplitBetweenItemsKeepingTheNumbers() throws Exception
    {
        setUpDocument("= L =\n\n1. first item\n1. second item\n1. third item", 40);

        assertChunks(List.of("Page > L\n\n1. first item\n2. second item", "Page > L\n\n3. third item"));
    }

    @Test
    void largeCodeBlockIsSplitBetweenLinesAndFencedAgain() throws Exception
    {
        setUpDocument("= C =\n\n{{{\nline one\nline two\nline three\n}}}", 40);

        assertChunks(List.of("Page > C\n\n```\nline one\nline two\n```", "Page > C\n\n```\nline three\n```"));
    }

    @Test
    void longBreadcrumbIsShortenedInTheMiddle() throws Exception
    {
        setUpDocument("Text.", 80);
        when(this.document.getBreadcrumb())
            .thenReturn(List.of("Wiki", "Very long space name", "Another long space", "Page"));

        assertChunks(List.of("Wiki > … > Page\n\nText."));
    }

    @Test
    void headingWithoutTextOrSubsectionsIsLeftOut() throws Exception
    {
        // The image has no alternative text, so the Poster section has no text, and no section is nested in it.
        setUpDocument(
            "= Movie =\n\nA film.\n\n== Poster ==\n\n[[image:poster.png||width=\"64\"]]\n\n== Runtime ==\n\n87", 1000);

        assertChunks(List.of("Page > Movie\n\nA film.\n\n## Runtime\n\n87"));
    }

    @Test
    void headingWhoseNestedSectionsAreAllWithoutTextIsLeftOutToo() throws Exception
    {
        setUpDocument("= A =\n\nText A.\n\n= B =\n\n== B1 ==\n\n[[image:b1.png]]\n\n= C =\n\nText C.", 1000);

        assertChunks(List.of("Page\n\n# A\n\nText A.\n\n# C\n\nText C."));
    }

    @Test
    void documentWithoutTextHasNoChunks() throws Exception
    {
        setUpDocument("= Only a heading =", 80);

        assertChunks(List.of());
    }

    @Test
    void tableWithoutRepeatedRowsContinuesAfterItsHeaderRow() throws Exception
    {
        setUpDocument("= T =\n\n|=H1|=H2\n|a1|b1\n|a2|b2\n|a3|b3", 60);

        assertContinuations(Arrays.asList(null, new Continuation("", "| H1 | H2 |\n| --- | --- |".length())));
    }

    @Test
    void tableWhoseHeaderRowIsNotRepeatedContinuesOnTheNextLine() throws Exception
    {
        setUpDocument("= T =\n\n|=%s|=%s\n|a1|b1\n|a2|b2\n|a3|b3".formatted("x".repeat(20), "y".repeat(20)), 80);

        // See longHeaderRowIsNotRepeated: the second chunk has the rows after the header row.
        assertContinuations(Arrays.asList(null, new Continuation("\n", 0)));
    }

    @Test
    void listPiecesContinueWithoutTheRepeatedItems() throws Exception
    {
        setUpDocument("= L =\n\n1. first item\n1. second item\n1. third item", 40);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(15);

        assertContinuations(Arrays.asList(null, new Continuation("", "2. second item".length())));
    }

    @Test
    void listPiecesWithoutRepeatedItemsContinueOnTheNextLine() throws Exception
    {
        setUpDocument("= L =\n\n1. first item\n1. second item\n1. third item", 40);

        assertContinuations(Arrays.asList(null, new Continuation("\n", 0)));
    }

    @Test
    void codeBlockPiecesDoNotContinueEachOther() throws Exception
    {
        // Each piece is fenced: joined, the fence would close the block in the middle.
        setUpDocument("= C =\n\n{{{\nline one\nline two\nline three\n}}}", 40);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(10);

        assertContinuations(Arrays.asList(null, null));
    }

    @Test
    void textPiecesWithoutOverlapContinueAfterTheWhitespaceBetweenThem() throws Exception
    {
        String first = "h".repeat(30);
        String second = "k".repeat(30);
        setUpDocument("= T =\n\n|=%s|=%s".formatted(first, second), 60);

        // See tableWithOnlyAHeaderRowIsSplitAsText: the row is cut at the space between its cells.
        assertContinuations(Arrays.asList(null, new Continuation(" ", 0)));
    }

    private void assertContinuations(List<Continuation> expected) throws Exception
    {
        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        assertEquals(expected, chunks.stream().map(ChunkText::continuation).toList());
    }

    private static ChunkText first(String content, int prefixLength, int start, int end)
    {
        return ChunkText.notContinuing(content, prefixLength, start, end);
    }

    private static ChunkText afterEmptyLine(String content, int prefixLength, int start, int end)
    {
        return new ChunkText(content, prefixLength, new Continuation("\n\n", 0), start, end);
    }

    /**
     * @return a chunk with a breadcrumb of one heading, such as "Page > A", that starts with the given end of the
     *     chunk before
     */
    private static ChunkText repeating(String content, String overlap, int start, int end)
    {
        return new ChunkText(content, "Page > A\n\n".length(), new Continuation("", overlap.length()), start, end);
    }

    private void setUpDocument(String source, int maxSize) throws Exception
    {
        Parser parser = this.componentManager.getInstance(Parser.class, Syntax.XWIKI_2_1.toIdString());
        when(this.document.getIndexableXDOM()).thenReturn(parser.parse(new StringReader(source)));
        when(this.collection.getChunkingMaxSize()).thenReturn(maxSize);
    }

    private void assertChunks(List<String> expected) throws Exception
    {
        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        assertEquals(expected, chunks.stream().map(ChunkText::content).toList());
    }

    private static HeaderBlock header(HeaderLevel level, String title)
    {
        return new HeaderBlock(List.of(new WordBlock(title)), level);
    }

    private static ParagraphBlock paragraph(String text)
    {
        return new ParagraphBlock(List.of(new WordBlock(text)));
    }

    @Test
    void sectionsOfDifferentBranchesAreNotMergedEvenWhenTheyFit() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\nOne.\n\n= B =\n\nTwo.".formatted(P1), 60);

        assertChunks(List.of("Page > A\n\n" + P1, "Page > A > A1\n\nOne.", "Page > B\n\nTwo."));
    }

    @Test
    void largeSectionIsSplitBetweenBlocks() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n%s\n\n%s".formatted(P1, P2, P3), 100);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The text of the document is "# A", P1, P2, P3, separated by empty lines.
        assertEquals(List.of(first("Page > A\n\n" + P1 + "\n\n" + P2, 10, 5, 87),
            afterEmptyLine("Page > A\n\n" + P3, 10, 89, 129)), chunks);
    }

    @Test
    void blockTooLargeForAChunkIsSplitOnItsOwn() throws Exception
    {
        setUpDocument("= A =\n\nShort one.\n\nThe first sentence is here. The second one follows now. The third ends "
            + "it.\n\nShort two.", 50);

        assertChunks(List.of("Page > A\n\nShort one.", "Page > A\n\nThe first sentence is here.",
            "Page > A\n\nThe second one follows now.", "Page > A\n\nThe third ends it.", "Page > A\n\nShort two."));
    }

    @Test
    void headingInsideAGroupDoesNotApplyAfterTheGroup() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n(((\n== B ==\n\nIn B.\n)))\n\nAfter.\n\n= C =\n\nx".formatted(P1), 60);

        assertChunks(List.of("Page > A\n\n" + P1, "Page > A > B\n\nIn B.", "Page > A\n\nAfter.", "Page > C\n\nx"));
    }

    @Test
    void tableWithOnlyAHeaderRowIsSplitAsText() throws Exception
    {
        String first = "h".repeat(30);
        String second = "k".repeat(30);
        setUpDocument("= T =\n\n|=%s|=%s".formatted(first, second), 60);

        assertChunks(List.of("Page > T\n\n| %s |".formatted(first),
            "Page > T\n\n%s |\n| --- | --- |".formatted(second)));
    }

    @Test
    void breadcrumbWithAVeryLongElementIsCut() throws Exception
    {
        setUpDocument("Text.", 40);
        when(this.document.getBreadcrumb()).thenReturn(List.of("Page", "A very long page title that goes on and on"));

        assertChunks(List.of("Page > A…\n\nText."));
    }

    @Test
    void headingInsideAGroupIsNestedInTheHeadingsAroundTheGroup() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n(((\n= C =\n\nIn C.\n)))".formatted(P1), 60);

        assertChunks(List.of("Page > A\n\n" + P1, "Page > A > C\n\nIn C."));
    }

    @Test
    void longHeaderRowIsNotRepeated() throws Exception
    {
        setUpDocument("= T =\n\n|=%s|=%s\n|a1|b1\n|a2|b2\n|a3|b3".formatted("x".repeat(20), "y".repeat(20)), 80);

        assertChunks(List.of("Page > T\n\n| %s | %s |\n| --- | --- |".formatted("x".repeat(20), "y".repeat(20)),
            "Page > T\n\n| a1 | b1 |\n| a2 | b2 |\n| a3 | b3 |"));
    }

    @Test
    void startOfASubsectionListIsKeptWithTheTextOfItsParent() throws Exception
    {
        setUpDocument("= Extension =\n\n* Mode: allowed under the following conditions.\n\n== Conditions ==\n\n"
            + listSource(1, 14), 1000);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(250);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The text of the document is "# Extension" (0 to 11), the bullet line of 47 characters (13 to 60),
        // "## Conditions" (62 to 75) and the list of 14 items of 100 characters (77 to 1490). The first chunk takes
        // the heading and items 1 to 9: 990 characters, a tenth item would make 1091. The rest repeats items 8 and 9
        // (201 characters; with item 7, 302 would exceed the overlap of 250).
        assertEquals(List.of(
            first("Page > Extension\n\n- Mode: allowed under the following conditions.\n\n## Conditions\n\n"
                + renderedItems(1, 9), 18, 13, 1490),
            new ChunkText("Page > Extension > Conditions\n\n" + renderedItems(8, 14), 31, new Continuation("", 201),
                77, 1490)),
            chunks);
    }

    @Test
    void subsectionThatFitsIntoAChunkOfItsOwnStillMovesItsStart() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s".formatted(paragraph(500), listSource(1, 7)), 1000);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The paragraph is at 5 to 505, "## A1" at 507 to 512 and the list of 706 characters at 514 to 1220. 10 + 500
        // + 7 for the heading line leave room for 4 items (922 characters); the 302 characters of the 3 others reach
        // the minimum of 250. Without overlap, the rest continues the list on the next line.
        assertEquals(List.of(
            first("Page > A\n\n%s\n\n## A1\n\n%s".formatted(paragraph(500), renderedItems(1, 4)), 10, 5, 1220),
            new ChunkText("Page > A > A1\n\n" + renderedItems(5, 7), 15, new Continuation("\n", 0), 514, 1220)),
            chunks);
    }

    @Test
    void movedTextBelowTheMinimumMovesNothing() throws Exception
    {
        // 10 + 1750 + 7 leave room for 2 items: 201 characters, less than 250.
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s".formatted(paragraph(1750), listSource(1, 5)), 2000);

        assertChunks(List.of("Page > A\n\n" + paragraph(1750), "Page > A > A1\n\n" + renderedItems(1, 5)));
    }

    @Test
    void minimumDoesNotGrowWithTheMaximumSize() throws Exception
    {
        // 10 + 1650 + 7 leave room for 3 items: 302 characters, more than 250 but less than a quarter of the maximum
        // size. The rest has 403 characters.
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s".formatted(paragraph(1650), listSource(1, 7)), 2000);

        assertChunks(List.of("Page > A\n\n%s\n\n## A1\n\n%s".formatted(paragraph(1650), renderedItems(1, 3)),
            "Page > A > A1\n\n" + renderedItems(4, 7)));
    }

    @Test
    void restBelowTheMinimumMovesNothing() throws Exception
    {
        // 4 items would move, but the 2 others have only 201 characters.
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s".formatted(paragraph(500), listSource(1, 6)), 1000);

        assertChunks(List.of("Page > A\n\n" + paragraph(500), "Page > A > A1\n\n" + renderedItems(1, 6)));
    }

    @Test
    void restReachesTheMinimumWithTheItemsItRepeats() throws Exception
    {
        // As restBelowTheMinimumMovesNothing, but the rest repeats item 4 (100 characters, the overlap): 302.
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s".formatted(paragraph(500), listSource(1, 6)), 1000);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(100);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The list is at 514 to 1119.
        assertEquals(List.of(
            first("Page > A\n\n%s\n\n## A1\n\n%s".formatted(paragraph(500), renderedItems(1, 4)), 10, 5, 1119),
            new ChunkText("Page > A > A1\n\n" + renderedItems(4, 6), 15, new Continuation("", 100), 514, 1119)),
            chunks);
    }

    @Test
    void restReachesTheMinimumWithItsLead() throws Exception
    {
        String lead = "The last sentence is the lead.";
        String second = "Second paragraph, " + "s".repeat(50) + ". " + lead;
        String third = paragraph("Third ", 70);
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s\n\n%s\n\n%s".formatted(paragraph(150), paragraph("First ", 100),
            second, third), 400);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(50);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The minimum is 100. The paragraphs are at 5 to 155, 164 to 264, 266 to 366 and 368 to 438. The first two of
        // the subsection fit (371 characters). The third one has only 70 characters, but the rest starts with the
        // last sentence of the second one (30 characters, at 336), which fits into the overlap: 102.
        assertEquals(List.of(
            first("Page > A\n\n%s\n\n## A1\n\n%s\n\n%s".formatted(paragraph(150), paragraph("First ", 100), second),
                10, 5, 366),
            new ChunkText("Page > A > A1\n\n" + lead + "\n\n" + third, 15, new Continuation("", 30), 336, 438)),
            chunks);
    }

    @Test
    void minimumIsAQuarterOfASmallMaximumSize() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s\n\n%s\n\n%s".formatted(paragraph(150), paragraph("First ", 100),
            paragraph("Second ", 100), paragraph("Third ", 120)), 400);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The moved paragraphs have 202 characters, less than 250 but more than 400 / 4. The third paragraph is at
        // 368 to 488; without overlap, the rest starts a new block.
        assertEquals(List.of(first("Page > A\n\n%s\n\n## A1\n\n%s\n\n%s".formatted(paragraph(150),
            paragraph("First ", 100), paragraph("Second ", 100)), 10, 5, 366),
            afterEmptyLine("Page > A > A1\n\n" + paragraph("Third ", 120), 15, 368, 488)), chunks);
    }

    @Test
    void movedTextOfExactlyTheMinimumMoves() throws Exception
    {
        // 167 characters before the first paragraph of the subsection, the second one does not fit after it.
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s\n\n%s".formatted(paragraph(150), paragraph("First ", 100),
            paragraph("Rest ", 200)), 400);

        assertChunks(List.of("Page > A\n\n%s\n\n## A1\n\n%s".formatted(paragraph(150), paragraph("First ", 100)),
            "Page > A > A1\n\n" + paragraph("Rest ", 200)));
    }

    @Test
    void movedTextOfOneCharacterLessThanTheMinimumMovesNothing() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s\n\n%s".formatted(paragraph(150), paragraph("First ", 99),
            paragraph("Rest ", 200)), 400);

        assertChunks(List.of("Page > A\n\n" + paragraph(150),
            "Page > A > A1\n\n%s\n\n%s".formatted(paragraph("First ", 99), paragraph("Rest ", 200))));
    }

    @Test
    void restOfExactlyTheMinimumMoves() throws Exception
    {
        String moved = paragraph("First ", 100) + "\n\n" + paragraph("Second ", 100);
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s\n\n%s".formatted(paragraph(150), moved, paragraph("Rest ", 100)),
            400);

        assertChunks(List.of("Page > A\n\n%s\n\n## A1\n\n%s".formatted(paragraph(150), moved),
            "Page > A > A1\n\n" + paragraph("Rest ", 100)));
    }

    @Test
    void restOfOneCharacterLessThanTheMinimumMovesNothing() throws Exception
    {
        String moved = paragraph("First ", 100) + "\n\n" + paragraph("Second ", 100);
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s\n\n%s".formatted(paragraph(150), moved, paragraph("Rest ", 99)),
            400);

        assertChunks(List.of("Page > A\n\n" + paragraph(150),
            "Page > A > A1\n\n%s\n\n%s".formatted(moved, paragraph("Rest ", 99))));
    }

    @Test
    void siblingOfTheLastSectionIsNeverMoved() throws Exception
    {
        String sibling = "%s\n\n%s\n\n%s".formatted(paragraph("First ", 100), paragraph("Second ", 100),
            paragraph("Third ", 120));
        setUpDocument("= A =\n\n== A1 ==\n\n%s\n\n== A2 ==\n\n%s".formatted(paragraph(150), sibling), 400);

        assertChunks(List.of("Page > A\n\n## A1\n\n" + paragraph(150), "Page > A > A2\n\n" + sibling));
    }

    @Test
    void sectionOfAnotherBranchIsNeverMoved() throws Exception
    {
        String other = "%s\n\n%s\n\n%s".formatted(paragraph("First ", 100), paragraph("Second ", 100),
            paragraph("Third ", 120));
        setUpDocument("= A =\n\n== A1 ==\n\n%s\n\n= B =\n\n%s".formatted(paragraph(150), other), 400);

        assertChunks(List.of("Page > A\n\n## A1\n\n" + paragraph(150), "Page > B\n\n" + other));
    }

    @Test
    void paragraphTooLargeForTheRoomLeftIsNotCut() throws Exception
    {
        String sentences = String.join(" ", Collections.nCopies(10, "A sentence of the paragraph."));
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s".formatted(paragraph(150), sentences), 400);

        assertChunks(List.of("Page > A\n\n" + paragraph(150), "Page > A > A1\n\n" + sentences));
    }

    @Test
    void listWhoseFirstItemDoesNotFitMovesNothing() throws Exception
    {
        // 400 - 167 - 2 leave room for 231 characters, an item has 250.
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n* %s\n* %s".formatted(paragraph(150), paragraph("One ", 248),
            paragraph("Two ", 248)), 400);

        assertChunks(List.of("Page > A\n\n" + paragraph(150), "Page > A > A1\n\n- " + paragraph("One ", 248),
            "Page > A > A1\n\n- " + paragraph("Two ", 248)));
    }

    @Test
    void itemTooLargeForTheRoomLeftStaysWithTheRest() throws Exception
    {
        // After the first paragraph of the subsection, 129 characters are left: the list does not start there. Its
        // first item is the first chunk of the rest.
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s\n\n* %s\n* %s".formatted(paragraph(150), paragraph("First ", 100),
            paragraph("One ", 248), paragraph("Two ", 248)), 400);

        assertChunks(List.of("Page > A\n\n%s\n\n## A1\n\n%s".formatted(paragraph(150), paragraph("First ", 100)),
            "Page > A > A1\n\n- " + paragraph("One ", 248), "Page > A > A1\n\n- " + paragraph("Two ", 248)));
    }

    @Test
    void startOfATableKeepsItsHeaderRow() throws Exception
    {
        StringBuilder source = new StringBuilder("= T =\n\n%s\n\n== Data ==\n\n|=Name|=Value".formatted(paragraph(60)));
        for (int i = 1; i <= 8; i++) {
            source.append("\n|k0%d|value 0%d".formatted(i, i));
        }
        setUpDocument(source.toString(), 200);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The header row has 30 characters, each row 18; the table is at 76 to 258. 200 - 79 - 2 leave room for the
        // header row and 4 rows (106 characters, the minimum is 50); the rest repeats the header row.
        String header = "| Name | Value |\n| --- | --- |";
        assertEquals(List.of(
            first("Page > T\n\n%s\n\n## Data\n\n%s\n%s".formatted(paragraph(60), header, rows(1, 4)), 10, 5, 258),
            new ChunkText("Page > T > Data\n\n%s\n%s".formatted(header, rows(5, 8)), 17,
                new Continuation("", header.length()), 76, 258)),
            chunks);
    }

    @Test
    void startOfANumberedListKeepsTheNumbers() throws Exception
    {
        StringBuilder list = new StringBuilder();
        for (int i = 1; i <= 5; i++) {
            list.append("1. ").append(paragraph("Step %d ".formatted(i), 97)).append('\n');
        }
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s".formatted(paragraph(150), list), 400);

        // An item has 100 characters: 2 of them fit into 400 - 167 - 2.
        assertChunks(List.of(
            "Page > A\n\n%s\n\n## A1\n\n1. %s\n2. %s".formatted(paragraph(150), paragraph("Step 1 ", 97),
                paragraph("Step 2 ", 97)),
            "Page > A > A1\n\n3. %s\n4. %s\n5. %s".formatted(paragraph("Step 3 ", 97), paragraph("Step 4 ", 97),
                paragraph("Step 5 ", 97))));
    }

    @Test
    void startOfACodeBlockIsFencedAndTheRestDoesNotContinueIt() throws Exception
    {
        List<String> lines = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            lines.add(paragraph("Line %d ".formatted(i), 50));
        }
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n{{{\n%s\n}}}".formatted(paragraph(150), String.join("\n", lines)),
            400);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // A fenced block of n lines of 50 characters has 51 n + 7 characters: 4 lines fit into 400 - 167 - 2. The
        // block is at 164 to 477.
        assertEquals(List.of(
            first("Page > A\n\n%s\n\n## A1\n\n```\n%s\n```".formatted(paragraph(150),
                String.join("\n", lines.subList(0, 4))), 10, 5, 477),
            new ChunkText("Page > A > A1\n\n```\n%s\n```".formatted(String.join("\n", lines.subList(4, 6))), 15,
                null, 164, 477)),
            chunks);
    }

    @Test
    void startOfASubsectionOfTheLastOfSeveralSiblingsIsMoved() throws Exception
    {
        setUpDocument("= A =\n\n== A1 ==\n\nOne.\n\n== A2 ==\n\nTwo.\n\n=== A2a ===\n\n%s\n\n%s\n\n%s".formatted(
            paragraph("First ", 150), paragraph("Second ", 150), paragraph("Third ", 150)), 400);

        assertChunks(List.of(
            "Page > A\n\n## A1\n\nOne.\n\n## A2\n\nTwo.\n\n### A2a\n\n%s\n\n%s".formatted(paragraph("First ", 150),
                paragraph("Second ", 150)),
            "Page > A > A2 > A2a\n\n" + paragraph("Third ", 150)));
    }

    @Test
    void restOfAListIsPackedWithTheBlocksAfterIt() throws Exception
    {
        String after = "Short paragraph after the list.";
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s\n\n%s".formatted(paragraph(500), listSource(1, 7), after), 1000);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // As subsectionThatFitsIntoAChunkOfItsOwnStillMovesItsStart; the paragraph is at 1222 to 1253.
        assertEquals(List.of(
            first("Page > A\n\n%s\n\n## A1\n\n%s".formatted(paragraph(500), renderedItems(1, 4)), 10, 5, 1220),
            new ChunkText("Page > A > A1\n\n%s\n\n%s".formatted(renderedItems(5, 7), after), 15,
                new Continuation("\n", 0), 514, 1253)),
            chunks);
    }

    @Test
    void restOfALargeListIsSplitAsAnyLargeList() throws Exception
    {
        // 2 items fit after the heading; the 8 others are split into pieces of 3 items (385 characters at most).
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s\n\n=== A1a ===\n\nShort.".formatted(paragraph(150),
            listSource(1, 10)), 400);

        assertChunks(List.of("Page > A\n\n%s\n\n## A1\n\n%s".formatted(paragraph(150), renderedItems(1, 2)),
            "Page > A > A1\n\n" + renderedItems(3, 5), "Page > A > A1\n\n" + renderedItems(6, 8),
            "Page > A > A1\n\n" + renderedItems(9, 10), "Page > A > A1 > A1a\n\nShort."));
    }

    @Test
    void blocksAfterTheSplitRestOfAListStartANewChunk() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s\n\nParagraph after.".formatted(paragraph(150),
            listSource(1, 10)), 400);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The list is at 164 to 1173, the paragraph at 1175 to 1191. The pieces of the list continue each other on the
        // next line; the paragraph follows the last one after an empty line, without lead.
        Continuation nextLine = new Continuation("\n", 0);
        assertEquals(List.of(
            first("Page > A\n\n%s\n\n## A1\n\n%s".formatted(paragraph(150), renderedItems(1, 2)), 10, 5, 1173),
            new ChunkText("Page > A > A1\n\n" + renderedItems(3, 5), 15, nextLine, 164, 1173),
            new ChunkText("Page > A > A1\n\n" + renderedItems(6, 8), 15, nextLine, 164, 1173),
            new ChunkText("Page > A > A1\n\n" + renderedItems(9, 10), 15, nextLine, 164, 1173),
            afterEmptyLine("Page > A > A1\n\nParagraph after.", 15, 1175, 1191)), chunks);
    }

    @Test
    void subsectionWithOnlyAHeadingMovesNothing() throws Exception
    {
        // The heading line of A1 alone does not fit after the paragraph (402 characters).
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n=== A1a ===\n\nShort.".formatted(paragraph(385)), 400);

        assertChunks(List.of("Page > A\n\n" + paragraph(385), "Page > A > A1\n\n### A1a\n\nShort."));
    }

    @Test
    void restOfASubsectionIsNotMergedWithItsSiblings() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s\n\n== A2 ==\n\nShort.".formatted(paragraph(500), listSource(1, 7)),
            1000);

        assertChunks(List.of("Page > A\n\n%s\n\n## A1\n\n%s".formatted(paragraph(500), renderedItems(1, 4)),
            "Page > A > A1\n\n" + renderedItems(5, 7), "Page > A > A2\n\nShort."));
    }

    @Test
    void ruleAppliesAgainBetweenTheRestAndItsFirstSubsection() throws Exception
    {
        String nested = "%s\n\n%s\n\n%s".formatted(paragraph("First ", 300), paragraph("Second ", 300),
            paragraph("Third ", 300));
        setUpDocument("= A =\n\n%s\n\n== A1 ==\n\n%s\n\n=== A1a ===\n\n%s".formatted(paragraph(500), listSource(1, 7),
            nested), 1000);

        // The rest of the list (317 characters with its breadcrumb) leaves room for the heading and two paragraphs.
        assertChunks(List.of("Page > A\n\n%s\n\n## A1\n\n%s".formatted(paragraph(500), renderedItems(1, 4)),
            "Page > A > A1\n\n%s\n\n### A1a\n\n%s\n\n%s".formatted(renderedItems(5, 7), paragraph("First ", 300),
                paragraph("Second ", 300)),
            "Page > A > A1 > A1a\n\n" + paragraph("Third ", 300)));
    }

    @Test
    void startOfTheFirstSectionIsKeptWithTheTextBeforeIt() throws Exception
    {
        setUpDocument("%s\n\n= A =\n\n%s".formatted(paragraph(500), listSource(1, 7)), 1000);

        assertChunks(List.of("Page\n\n%s\n\n# A\n\n%s".formatted(paragraph(500), renderedItems(1, 4)),
            "Page > A\n\n" + renderedItems(5, 7)));
    }

    @Test
    void nothingMovesIntoAChunkWithoutText() throws Exception
    {
        setUpDocument("= A =\n\n== A1 ==\n\n" + listSource(1, 5), 400);

        assertChunks(List.of("Page > A > A1\n\n" + renderedItems(1, 3), "Page > A > A1\n\n" + renderedItems(4, 5)));
    }

    @Test
    void startOfASubsectionIsMovedIntoTheLastChunkOfItsSplitParent() throws Exception
    {
        String split = "%s\n\n%s\n\n%s".formatted(paragraph("First ", 100), paragraph("Second ", 100),
            paragraph("Third ", 120));
        setUpDocument("= A =\n\n%s\n\n%s\n\n== A1 ==\n\n%s\n\n%s\n\n%s".formatted(split, paragraph("Fourth ", 100),
            paragraph("One ", 100), paragraph("Two ", 100), paragraph("Three ", 120)), 400);

        assertChunks(List.of("Page > A\n\n" + split,
            "Page > A\n\n%s\n\n## A1\n\n%s\n\n%s".formatted(paragraph("Fourth ", 100), paragraph("One ", 100),
                paragraph("Two ", 100)),
            "Page > A > A1\n\n" + paragraph("Three ", 120)));
    }

    @Test
    void subsectionThatFitsJoinsTheLastChunkOfItsSplitParent() throws Exception
    {
        String split = "%s\n\n%s\n\n%s".formatted(paragraph("First ", 100), paragraph("Second ", 100),
            paragraph("Third ", 120));
        setUpDocument("= A =\n\n%s\n\n%s\n\n== A1 ==\n\nShort.".formatted(split, paragraph("Fourth ", 100)), 400);

        assertChunks(List.of("Page > A\n\n" + split,
            "Page > A\n\n%s\n\n## A1\n\nShort.".formatted(paragraph("Fourth ", 100))));
    }

    @Test
    void parentLineStartsTheNextChunkWithTheStartOfItsSubsection() throws Exception
    {
        setUpDocument(approvals(paragraph("Recorder ", 600), "* " + VIDEO, listSource(1, 11)), 1000);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The text of the document is "# Approvals" (0 to 11), "## Recorder" (13 to 24), the paragraph (26 to 626),
        // "## Video" (628 to 636), the bullet line of 50 characters (638 to 688), "### Conditions" (690 to 704) and
        // the list of 11 items (706 to 1816). The chunk with Recorder and Video has 693 characters: with the heading
        // of Conditions, room is left for 2 items (201 characters), less than 250. Started with the bullet line
        // (76 characters with its breadcrumb), the next chunk takes the heading and 8 items (807 characters), and the
        // 3 items left have 302.
        assertEquals(List.of(
            first("Page > Approvals\n\n## Recorder\n\n" + paragraph("Recorder ", 600), 18, 13, 626),
            afterEmptyLine("Page > Approvals > Video\n\n- %s\n\n### Conditions\n\n%s".formatted(VIDEO,
                renderedItems(1, 8)), 26, 638, 1816),
            new ChunkText("Page > Approvals > Video > Conditions\n\n" + renderedItems(9, 11), 39,
                new Continuation("\n", 0), 706, 1816)),
            chunks);
    }

    @Test
    void parentLineStartsTheNextChunkWithItsWholeSubsection() throws Exception
    {
        // As parentLineStartsTheNextChunkWithTheStartOfItsSubsection, with 8 items: the bullet line, the heading and
        // the whole list fit into one chunk (901 characters).
        setUpDocument(approvals(paragraph("Recorder ", 600), "* " + VIDEO, listSource(1, 8)), 1000);

        assertChunks(List.of("Page > Approvals\n\n## Recorder\n\n" + paragraph("Recorder ", 600),
            "Page > Approvals > Video\n\n- %s\n\n### Conditions\n\n%s".formatted(VIDEO, renderedItems(1, 8))));
    }

    @Test
    void parentWithTextOfItsOwnStaysInItsChunk() throws Exception
    {
        // The chunk with Recorder and Video has 743 characters and leaves room for 2 items. Started with the text of
        // Video, a chunk would take 3 items (302 characters), but that text has 600 characters, more than 250: it is
        // not a line cut off from its subsection.
        setUpDocument(approvals(paragraph("Recorder ", 100), paragraph("Video ", 600), listSource(1, 11)), 1000);

        assertChunks(List.of(
            "Page > Approvals\n\n## Recorder\n\n%s\n\n## Video\n\n%s".formatted(paragraph("Recorder ", 100),
                paragraph("Video ", 600)),
            "Page > Approvals > Video > Conditions\n\n" + renderedItems(1, 9),
            "Page > Approvals > Video > Conditions\n\n" + renderedItems(10, 11)));
    }

    @Test
    void parentLineStaysWhenItsSubsectionCannotStartAfterIt() throws Exception
    {
        // The first paragraph of Conditions (960 characters) fits neither after the 92 characters of the bullet line
        // and the heading, nor into the room left in the chunk of Video; paragraphs are not cut for this.
        setUpDocument(approvals(paragraph("Recorder ", 600), "* " + VIDEO,
            paragraph("First ", 960) + "\n\n" + paragraph("Second ", 100)), 1000);

        assertChunks(List.of(
            "Page > Approvals\n\n## Recorder\n\n%s\n\n## Video\n\n- %s".formatted(paragraph("Recorder ", 600), VIDEO),
            "Page > Approvals > Video > Conditions\n\n" + paragraph("First ", 960),
            "Page > Approvals > Video > Conditions\n\n" + paragraph("Second ", 100)));
    }

    @Test
    void parentLineIsNotSeparatedFromTheTextOfItsOwnParent() throws Exception
    {
        String conditions = "The conditions below apply to every team.";
        setUpDocument("= Approvals =\n\n== Recorder ==\n\n%s\n\n== Video ==\n\n* %s\n\n=== Conditions ===\n\n%s\n\n"
            .formatted(paragraph("Recorder ", 600), VIDEO, conditions) + "==== Details ====\n\n"
            + listSource(1, 11), 1000);

        // The chunk ends with Video and Conditions (752 characters) and leaves room for 2 items of Details. Closing it
        // before Conditions would leave the bullet line of Video at its end, cut off from Conditions.
        assertChunks(List.of(
            "Page > Approvals\n\n## Recorder\n\n%s\n\n## Video\n\n- %s\n\n### Conditions\n\n%s".formatted(
                paragraph("Recorder ", 600), VIDEO, conditions),
            "Page > Approvals > Video > Conditions > Details\n\n" + renderedItems(1, 9),
            "Page > Approvals > Video > Conditions > Details\n\n" + renderedItems(10, 11)));
    }

    @Test
    void startOfALargeListFillsTheChunkOfTheTextBeforeIt() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n%s".formatted(paragraph(150), listSource(1, 14)), 1000);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The paragraph is at 5 to 155 and the list of 14 items (1413 characters, more than the 990 a chunk holds) at
        // 157 to 1570. 10 + 150 leave room for 8 items (807 characters); the 6 others fit into the next chunk, which
        // continues the list on the next line.
        assertEquals(List.of(
            first("Page > A\n\n%s\n\n%s".formatted(paragraph(150), renderedItems(1, 8)), 10, 5, 1570),
            new ChunkText("Page > A\n\n" + renderedItems(9, 14), 10, new Continuation("\n", 0), 157, 1570)),
            chunks);
    }

    @Test
    void restOfALargeListAfterItsStartRepeatsItems() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n%s".formatted(paragraph(150), listSource(1, 14)), 1000);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(250);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // As startOfALargeListFillsTheChunkOfTheTextBeforeIt; the rest repeats items 7 and 8 (201 characters; with
        // item 6, 302 would exceed the overlap of 250).
        assertEquals(List.of(
            first("Page > A\n\n%s\n\n%s".formatted(paragraph(150), renderedItems(1, 8)), 10, 5, 1570),
            new ChunkText("Page > A\n\n" + renderedItems(7, 14), 10, new Continuation("", 201), 157, 1570)),
            chunks);
    }

    @Test
    void shortRestOfALargeListDoesNotKeepTheTextBeforeItAlone() throws Exception
    {
        // The list of 10 items (1009 characters) is split anyway: 8 items fill the chunk of the paragraph, the last 2
        // (201 characters) are the next chunk. Without filling the chunk, the paragraph would be a chunk of its own,
        // followed by items 1 to 9 and item 10.
        setUpDocument("= A =\n\n%s\n\n%s".formatted(paragraph(150), listSource(1, 10)), 1000);

        assertChunks(List.of("Page > A\n\n%s\n\n%s".formatted(paragraph(150), renderedItems(1, 8)),
            "Page > A\n\n" + renderedItems(9, 10)));
    }

    @Test
    void startOfALargeListBelowTheMinimumDoesNotFillTheChunk() throws Exception
    {
        // 10 + 800 leave room for 1 item (100 characters), less than 250.
        setUpDocument("= A =\n\n%s\n\n%s".formatted(paragraph(800), listSource(1, 14)), 1000);

        assertChunks(List.of("Page > A\n\n" + paragraph(800), "Page > A\n\n" + renderedItems(1, 9),
            "Page > A\n\n" + renderedItems(10, 14)));
    }

    @Test
    void listThatFitsIntoAChunkOfItsOwnIsNotSplitForTheTextBeforeIt() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n%s".formatted(paragraph(500), listSource(1, 6)), 1000);

        assertChunks(List.of("Page > A\n\n" + paragraph(500), "Page > A\n\n" + renderedItems(1, 6)));
    }

    @Test
    void chunkStartedByAParentLineTakesTheSiblingsOfTheParent() throws Exception
    {
        setUpDocument(
            approvals(paragraph("Recorder ", 600), "* " + VIDEO, listSource(1, 8)) + "\n\n== Other ==\n\nShort.", 1000);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // As parentLineStartsTheNextChunkWithItsWholeSubsection; the list is at 706 to 1513, "## Other" at 1515 to 1523
        // and "Short." at 1525 to 1531. The sibling of Video joins the chunk of Video (921 characters): the breadcrumb
        // goes back to Approvals, and the heading of Video becomes a line again.
        assertEquals(List.of(
            first("Page > Approvals\n\n## Recorder\n\n" + paragraph("Recorder ", 600), 18, 13, 626),
            afterEmptyLine("Page > Approvals\n\n## Video\n\n- %s\n\n### Conditions\n\n%s\n\n## Other\n\nShort."
                .formatted(VIDEO, renderedItems(1, 8)), 18, 628, 1531)),
            chunks);
    }

    @Test
    void parentWithOnlyAHeadingStartsTheNextChunk() throws Exception
    {
        // The chunk with Recorder and the heading of Video has 741 characters and leaves room for 2 items. Without
        // the rule, it would end with the heading "## Video".
        setUpDocument("= Approvals =\n\n== Recorder ==\n\n%s\n\n== Video ==\n\n=== Conditions ===\n\n%s".formatted(
            paragraph("Recorder ", 700), listSource(1, 8)), 1000);

        assertChunks(List.of("Page > Approvals\n\n## Recorder\n\n" + paragraph("Recorder ", 700),
            "Page > Approvals > Video\n\n### Conditions\n\n" + renderedItems(1, 8)));
    }

    @Test
    void restOfAVeryLargeListIsSplitAndTheBlocksAfterItStartANewChunk() throws Exception
    {
        setUpDocument("= A =\n\n%s\n\n%s\n\nAfter.".formatted(paragraph(150), listSource(1, 25)), 1000);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The list of 25 items is at 157 to 2681, the last paragraph at 2683 to 2689. 8 items fill the chunk of the
        // first paragraph; the 17 others are split into pieces of 9 and 8 items, which continue each other on the
        // next line.
        Continuation nextLine = new Continuation("\n", 0);
        assertEquals(List.of(
            first("Page > A\n\n%s\n\n%s".formatted(paragraph(150), renderedItems(1, 8)), 10, 5, 2681),
            new ChunkText("Page > A\n\n" + renderedItems(9, 17), 10, nextLine, 157, 2681),
            new ChunkText("Page > A\n\n" + renderedItems(18, 25), 10, nextLine, 157, 2681),
            afterEmptyLine("Page > A\n\nAfter.", 10, 2683, 2689)), chunks);
    }

    @Test
    void startOfALargeListFillsAChunkThatStartsWithALead() throws Exception
    {
        String lead = "The last sentence is the lead.";
        String firstParagraph = "First " + "x".repeat(543) + ". " + lead;
        setUpDocument("= A =\n\n%s\n\n%s\n\n%s".formatted(firstParagraph, paragraph("Second ", 450), listSource(1, 14)),
            1000);
        when(this.collection.getChunkingOverlapOffset()).thenReturn(50);

        List<ChunkText> chunks = this.chunkingMethod.chunk(this.collection, this.document);

        // The first paragraph (581 characters) is at 5 to 586, its last sentence from 556, the second one at 588 to
        // 1038 and the list at 1040 to 2453. The second chunk repeats the last sentence: 10 + 30 + 2 + 450 leave room
        // for 5 items (504 characters). An item is longer than the overlap: the rest repeats none.
        assertEquals(List.of(first("Page > A\n\n" + firstParagraph, 10, 5, 586),
            new ChunkText("Page > A\n\n%s\n\n%s\n\n%s".formatted(lead, paragraph("Second ", 450), renderedItems(1, 5)),
                10, new Continuation("", lead.length()), 556, 2453),
            new ChunkText("Page > A\n\n" + renderedItems(6, 14), 10, new Continuation("\n", 0), 1040, 2453)),
            chunks);
    }

    @Test
    void startOfALargeTableFillsTheChunkOfTheTextBeforeIt() throws Exception
    {
        String header = "| Name | Value |\n| --- | --- |";
        setUpDocument("= T =\n\n%s\n\n|=Name|=Value\n%s".formatted(INTRO, IntStream.rangeClosed(1, 12)
            .mapToObj(i -> "|k%02d|value %02d".formatted(i, i)).collect(Collectors.joining("\n"))), 200);

        // The table has 258 characters, more than the 190 a chunk holds. 10 + 26 leave room for the header row and 6
        // rows (144 characters, the minimum is 50); the rest repeats the header row.
        assertChunks(List.of("Page > T\n\n%s\n\n%s\n%s".formatted(INTRO, header, twoDigitRows(1, 6)),
            "Page > T\n\n%s\n%s".formatted(header, twoDigitRows(7, 12))));
    }

    @Test
    void startOfALargeCodeBlockFillsTheChunkOfTheTextBeforeIt() throws Exception
    {
        List<String> lines = IntStream.rangeClosed(1, 14).mapToObj("line number %02d"::formatted).toList();
        setUpDocument("= C =\n\n%s\n\n{{{\n%s\n}}}".formatted(INTRO, String.join("\n", lines)), 200);

        // The fenced block has 217 characters. 10 + 26 leave room for 10 lines (157 characters); the rest is fenced
        // again.
        assertChunks(List.of("Page > C\n\n%s\n\n```\n%s\n```".formatted(INTRO, String.join("\n", lines.subList(0, 10))),
            "Page > C\n\n```\n%s\n```".formatted(String.join("\n", lines.subList(10, 14)))));
    }

    /**
     * @return a page with the sections Approvals, Recorder and Video, and Conditions in Video, with the given texts
     */
    private static String approvals(String recorder, String video, String conditions)
    {
        return "= Approvals =\n\n== Recorder ==\n\n%s\n\n== Video ==\n\n%s\n\n=== Conditions ===\n\n%s"
            .formatted(recorder, video, conditions);
    }

    /**
     * @return a paragraph of the given length, starting with "Intro "
     */
    private static String paragraph(int length)
    {
        return paragraph("Intro ", length);
    }

    private static String paragraph(String start, int length)
    {
        return start + "x".repeat(length - start.length());
    }

    /**
     * @return the text of a list item, which is rendered with its marker to exactly 100 characters
     */
    private static String item(int number)
    {
        return paragraph("Condition %02d: ".formatted(number), 98);
    }

    private static String listSource(int first, int last)
    {
        return IntStream.rangeClosed(first, last).mapToObj(i -> "* " + item(i)).collect(Collectors.joining("\n"));
    }

    private static String renderedItems(int first, int last)
    {
        return IntStream.rangeClosed(first, last).mapToObj(i -> "- " + item(i)).collect(Collectors.joining("\n"));
    }

    private static String twoDigitRows(int first, int last)
    {
        return IntStream.rangeClosed(first, last).mapToObj(i -> "| k%02d | value %02d |".formatted(i, i))
            .collect(Collectors.joining("\n"));
    }

    private static String rows(int first, int last)
    {
        return IntStream.rangeClosed(first, last).mapToObj(i -> "| k0%d | value 0%d |".formatted(i, i))
            .collect(Collectors.joining("\n"));
    }
}
