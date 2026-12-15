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
package org.xwiki.contrib.llm.ui;

import java.util.List;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.xwiki.contrib.llm.script.CollectionManagerScriptService;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.query.Query;
import org.xwiki.query.QueryBuilder;
import org.xwiki.rendering.internal.macro.message.InfoMessageMacro;
import org.xwiki.rendering.syntax.Syntax;
import org.xwiki.script.service.ScriptService;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.test.page.HTML50ComponentList;
import org.xwiki.test.page.PageTest;
import org.xwiki.test.page.XWikiSyntax21ComponentList;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.objects.classes.DBListClass;
import com.xpn.xwiki.plugin.skinx.SkinExtensionPluginApi;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.in;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Page test of the sheet of the context search settings of a model, {@code AI.Code.RAGChatRequestFilterSheet}, which
 * the model sheet includes.
 *
 * @version $Id$
 */
@HTML50ComponentList
@XWikiSyntax21ComponentList
@ComponentList({ InfoMessageMacro.class })
class RAGChatRequestFilterSheetPageTest extends PageTest
{
    private static final List<String> CODE_SPACE = List.of("AI", "Code");

    private static final DocumentReference SHEET =
        new DocumentReference("xwiki", CODE_SPACE, "RAGChatRequestFilterSheet");

    private static final DocumentReference DISPLAYER =
        new DocumentReference("xwiki", CODE_SPACE, "TextWithDefaultDisplayer");

    private static final DocumentReference FILTER_CLASS =
        new DocumentReference("xwiki", CODE_SPACE, "RAGChatRequestFilterClass");

    private static final DocumentReference MODEL = new DocumentReference("xwiki", List.of("AI", "Models"), "Test");

    private static final String FIELD = "AI.Code.RAGChatRequestFilterClass_0_";

    private static final String DEFAULT_CONTEXT_PROMPT = "Answer with:\n{{search_results}}";

    private static final String DEFAULT_CHUNK_TEMPLATE = "<document>{{content}}</document>";

    private static final String DEFAULT_REWRITING_INSTRUCTION = "Write the search questions.";

    private static final String INSTRUCTION_FIELD = "form.llm-rag-trace-form textarea[name=rewritingInstruction]";

    private static final String INSTRUCTION_BUTTON = "form.llm-rag-trace-form button[data-default-for]";

    private static final List<String> PROPERTIES = List.of("collections", "maxResults", "minSemanticScore",
        "maxKeywordResults", "maxSearchResultsLength", "rewriteQuestions", "rewriteReasoningEffort",
        "rewritingInstruction", "keepSearchResults", "contextPrompt", "chunkTemplate");

    private final SkinExtensionPluginApi jsx = mock();

    // The collections are chosen from a list of the collections of the wiki.
    @MockComponent
    private QueryBuilder<DBListClass> dbListQueryBuilder;

    @BeforeEach
    void setUp() throws Exception
    {
        setOutputSyntax(Syntax.HTML_5_0);
        // The page test framework gives the script and the style sheet extensions the same mock, and the sheet also
        // loads style sheets.
        doReturn(this.jsx).when(this.xwiki).getPluginApi("jsx", this.context);
        Query collectionsQuery = mock();
        when(this.dbListQueryBuilder.build(any())).thenReturn(collectionsQuery);
        when(collectionsQuery.execute()).thenReturn(List.of());
        CollectionManagerScriptService collectionManagerService = mock();
        when(collectionManagerService.getDefaultContextPrompt()).thenReturn(DEFAULT_CONTEXT_PROMPT);
        when(collectionManagerService.getDefaultChunkTemplate()).thenReturn(DEFAULT_CHUNK_TEMPLATE);
        when(collectionManagerService.getDefaultRewritingInstruction()).thenReturn(DEFAULT_REWRITING_INSTRUCTION);
        this.componentManager.registerComponent(ScriptService.class, "collectionManager", collectionManagerService);
        loadPage(FILTER_CLASS);
        loadPage(DISPLAYER);
        loadPage(SHEET);
    }

    private Document renderModel(boolean editing, boolean withFilter) throws Exception
    {
        return renderModel(editing, withFilter, false);
    }

    private Document renderModel(boolean editing, boolean withFilter, boolean hasEdit) throws Exception
    {
        XWikiDocument model = new XWikiDocument(MODEL);
        if (withFilter) {
            BaseObject filter = model.newXObject(FILTER_CLASS, this.context);
            filter.setIntValue("maxSearchResultsLength", 4000);
        }
        return render(model, editing, hasEdit);
    }

    private Document render(XWikiDocument model, boolean editing, boolean hasEdit) throws Exception
    {
        // The model sheet includes this sheet, with $editing telling whether the page is edited; the skin sets
        // $hasEdit.
        model.setContent("{{velocity}}#set ($editing = " + editing + ")#set ($hasEdit = " + hasEdit
            + "){{/velocity}}{{include reference=\"AI.Code.RAGChatRequestFilterSheet\" /}}");
        this.xwiki.saveDocument(model, this.context);
        this.context.setDoc(model);
        // The edit action has the fields displayed for editing.
        this.context.setAction(editing ? "edit" : "view");
        this.context.put("display", editing ? "edit" : "view");
        return renderHTMLPage(model);
    }

    @Test
    void everyLabelIsBoundToItsFieldWhenEditing() throws Exception
    {
        Document page = renderModel(true, true);

        List<Element> labels = page.select("label[for]");
        // Every property has a label, in this order, bound to the field $doc.display() generates for it.
        assertEquals(PROPERTIES.stream().map(property -> "AI.Code.RAGChatRequestFilterClass_0_" + property).toList(),
            labels.stream().map(label -> label.attr("for")).toList());
        for (Element label : labels) {
            Element field = page.getElementById(label.attr("for"));
            assertNotNull(field, "The label [" + label.text() + "] is bound to no field");
            assertThat(field.tagName(), in(List.of("input", "select", "textarea")));
        }
    }

    @Test
    void limitsAndTheMaximumLengthOfTheSearchResultsAreExplained() throws Exception
    {
        Document page = renderModel(true, true);

        for (String property : List.of("maxResults", "maxKeywordResults", "maxSearchResultsLength")) {
            Element label = page.selectFirst("label[for=AI.Code.RAGChatRequestFilterClass_0_" + property + "]");
            // Without translations, the keys are rendered.
            assertEquals("AI.Code.RAGChatRequestFilterClass_" + property + "_hint",
                label.parent().selectFirst(".xHint").text());
        }
    }

    @Test
    void rewritingOfTheQuestionIsExplained() throws Exception
    {
        Document page = renderModel(true, true);

        Element label = page.selectFirst("label[for=AI.Code.RAGChatRequestFilterClass_0_rewriteQuestions]");
        assertEquals("AI.Code.RAGChatRequestFilterClass_rewriteQuestions_hint",
            label.parent().selectFirst(".xHint").text());
        assertEquals("checkbox", page.getElementById(FIELD + "rewriteQuestions").attr("type"));
    }

    @Test
    void reasoningEffortOfTheRewritingIsAnExplainedTextField() throws Exception
    {
        Document page = renderModel(true, true);

        Element label = page.selectFirst("label[for=AI.Code.RAGChatRequestFilterClass_0_rewriteReasoningEffort]");
        assertEquals("AI.Code.RAGChatRequestFilterClass_rewriteReasoningEffort_hint",
            label.parent().selectFirst(".xHint").text());
        assertEquals("text", page.getElementById(FIELD + "rewriteReasoningEffort").attr("type"));
    }

    @Test
    void instructionOfTheRewritingIsAnExplainedTextArea() throws Exception
    {
        Document page = renderModel(true, true);

        Element label = page.selectFirst("label[for=AI.Code.RAGChatRequestFilterClass_0_rewritingInstruction]");
        assertEquals("AI.Code.RAGChatRequestFilterClass_rewritingInstruction_hint",
            label.parent().selectFirst(".xHint").text());
        assertEquals("textarea", page.getElementById(FIELD + "rewritingInstruction").tagName());
    }

    @Test
    void searchTestOffersTheSavedInstructionOfTheRewriting() throws Exception
    {
        XWikiDocument model = new XWikiDocument(MODEL);
        model.newXObject(FILTER_CLASS, this.context)
            .setLargeStringValue("rewritingInstruction", "Saved <instruction>.");

        Document page = render(model, false, true);

        Element field = page.selectFirst(INSTRUCTION_FIELD);
        assertNotNull(field, "The search test has no field for the rewriting instruction");
        assertEquals("Saved <instruction>.", field.val());
        assertEquals(DEFAULT_REWRITING_INSTRUCTION, field.attr("placeholder"));
        assertEquals("llm.rag.trace.form.rewritingInstruction",
            page.selectFirst("label[for=" + field.id() + "]").text());
        // The default can only replace a blank field.
        assertTrue(page.selectFirst(INSTRUCTION_BUTTON).hasAttr("disabled"));
    }

    @Test
    void searchTestWithTheDefaultInstructionOfTheRewritingOffersToStartFromIt() throws Exception
    {
        Document page = renderModel(false, true, true);

        Element field = page.selectFirst(INSTRUCTION_FIELD);
        assertEquals("", field.val());
        assertEquals(DEFAULT_REWRITING_INSTRUCTION, field.attr("placeholder"));
        Element button = page.selectFirst(INSTRUCTION_BUTTON);
        assertEquals(field.id(), button.attr("data-default-for"));
        assertEquals(DEFAULT_REWRITING_INSTRUCTION, button.attr("data-default"));
        assertEquals("llm.rag.filter.rewritingInstruction.startFromDefault", button.text());
        assertFalse(button.hasAttr("disabled"));
        verify(this.jsx).use("AI.Code.TextWithDefaultDisplayer");
    }

    @Test
    void keepingTheSearchResultsIsAnExplainedCheckbox() throws Exception
    {
        Document page = renderModel(true, true);

        Element label = page.selectFirst("label[for=AI.Code.RAGChatRequestFilterClass_0_keepSearchResults]");
        assertEquals("AI.Code.RAGChatRequestFilterClass_keepSearchResults_hint",
            label.parent().selectFirst(".xHint").text());
        assertEquals("checkbox", page.getElementById(FIELD + "keepSearchResults").attr("type"));
    }

    @Test
    void searchTestHasARewritingSwitchSetLikeTheSetting() throws Exception
    {
        for (boolean rewrite : List.of(true, false)) {
            XWikiDocument model = new XWikiDocument(MODEL);
            model.newXObject(FILTER_CLASS, this.context).setIntValue("rewriteQuestions", rewrite ? 1 : 0);

            Element field = render(model, false, true)
                .selectFirst("form.llm-rag-trace-form input[type=checkbox][name=rewriteQuestions]");

            assertNotNull(field, "The search test has no switch for the rewriting of the question");
            assertEquals(rewrite, field.hasAttr("checked"));
            // Also after reloading the page, as the state of the rewriting instruction depends on it.
            assertEquals("off", field.attr("autocomplete"));
            assertEquals("llm.rag.trace.form.rewriteQuestions", field.parent().text());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void searchTestDisablesTheRewritingInstructionWhileTheRewritingIsOff(boolean rewrite) throws Exception
    {
        XWikiDocument model = new XWikiDocument(MODEL);
        model.newXObject(FILTER_CLASS, this.context).setIntValue("rewriteQuestions", rewrite ? 1 : 0);

        Document page = render(model, false, true);

        // A disabled group disables the field and its button.
        Element group = page.selectFirst(INSTRUCTION_FIELD).closest("fieldset");
        assertNotNull(group, "The rewriting instruction of the search test is not in a group");
        assertSame(group, page.selectFirst(INSTRUCTION_BUTTON).closest("fieldset"));
        assertEquals(!rewrite, group.hasAttr("disabled"));
    }

    @Test
    void searchTestReplacesTheMaximumLengthOfTheSearchResults() throws Exception
    {
        Document page = renderModel(false, true, true);

        Element field = page.selectFirst("form.llm-rag-trace-form input[name=maxSearchResultsLength]");
        assertNotNull(field, "The search test has no field for the maximum length of the search results");
        assertEquals("4000", field.attr("placeholder"));
        assertEquals("llm.rag.trace.form.maxSearchResultsLength", field.parent().ownText());
    }

    @Test
    void fieldsAreNamedAfterTheNumberOfTheObject() throws Exception
    {
        XWikiDocument model = new XWikiDocument(MODEL);
        BaseObject removed = model.newXObject(FILTER_CLASS, this.context);
        model.newXObject(FILTER_CLASS, this.context);
        model.removeXObject(removed);

        Document page = render(model, true, false);

        List<String> fields = PROPERTIES.stream().map(property -> "AI.Code.RAGChatRequestFilterClass_1_" + property)
            .toList();
        assertEquals(fields, page.select("label[for]").stream().map(label -> label.attr("for")).toList());
        for (String field : fields) {
            assertNotNull(page.getElementById(field), field);
        }
    }

    @Test
    void textsWithADefaultAreDisplayedByTheirProperties() throws Exception
    {
        Document page = renderModel(false, true);

        // The display of the properties shows the defaults of the empty texts (see TextWithDefaultDisplayerPageTest).
        assertEquals(List.of(DEFAULT_REWRITING_INSTRUCTION, DEFAULT_CONTEXT_PROMPT, DEFAULT_CHUNK_TEMPLATE),
            page.select("dd .llm-default-value pre").stream().map(Element::wholeText).toList());
    }

    @Test
    void labelsAreNotBoundInView() throws Exception
    {
        assertEquals(0, renderModel(false, true).select("label[for]").size());
    }

    @Test
    void pageWithoutSettingsIsReported() throws Exception
    {
        Document page = renderModel(false, false);

        assertEquals("This sheet needs to be applied on a document with a AI.Code.RAGChatRequestFilterClass object.",
            page.selectFirst(".box.infomessage").text());
    }
}
