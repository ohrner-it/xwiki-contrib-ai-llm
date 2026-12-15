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
import org.xwiki.contrib.llm.script.CollectionManagerScriptService;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.rendering.syntax.Syntax;
import org.xwiki.script.service.ScriptService;
import org.xwiki.test.page.HTML50ComponentList;
import org.xwiki.test.page.PageTest;
import org.xwiki.test.page.XWikiSyntax21ComponentList;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.plugin.skinx.SkinExtensionPluginApi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Page test of the display of the context prompt and the chunk template of the context search settings, which have a
 * default when they are blank: the custom display of these properties in {@code AI.Code.RAGChatRequestFilterClass},
 * with the displayer {@code AI.Code.TextWithDefaultDisplayer}. The properties are displayed as XWiki displays them
 * everywhere, e.g. for editing a property in place: through the object.
 *
 * @version $Id$
 */
@HTML50ComponentList
@XWikiSyntax21ComponentList
class TextWithDefaultDisplayerPageTest extends PageTest
{
    private static final List<String> CODE_SPACE = List.of("AI", "Code");

    private static final DocumentReference DISPLAYER =
        new DocumentReference("xwiki", CODE_SPACE, "TextWithDefaultDisplayer");

    private static final String DISPLAYER_PAGE = "AI.Code.TextWithDefaultDisplayer";

    private static final DocumentReference FILTER_CLASS =
        new DocumentReference("xwiki", CODE_SPACE, "RAGChatRequestFilterClass");

    private static final DocumentReference MODEL = new DocumentReference("xwiki", List.of("AI", "Models"), "Test");

    private static final String CONTEXT_PROMPT = "contextPrompt";

    private static final String CHUNK_TEMPLATE = "chunkTemplate";

    private static final String DEFAULT_CONTEXT_PROMPT = "Answer with:\n{{search_results}}";

    private static final String DEFAULT_CHUNK_TEMPLATE = "<document>{{content}}</document>";

    private static final String FIELD = "AI.Code.RAGChatRequestFilterClass_0_contextPrompt";

    private static final String VIEW = "view";

    private static final String EDIT = "edit";

    private static final String DEFAULT_MARK = ".llm-default-value";

    private static final String BUTTON = "button[data-default-for]";

    private final SkinExtensionPluginApi jsx = mock();

    private final SkinExtensionPluginApi ssx = mock();

    @BeforeEach
    void setUp() throws Exception
    {
        setOutputSyntax(Syntax.HTML_5_0);
        // The page test framework gives the script and the style sheet extensions the same mock: one each tells them
        // apart.
        doReturn(this.jsx).when(this.xwiki).getPluginApi("jsx", this.context);
        doReturn(this.ssx).when(this.xwiki).getPluginApi("ssx", this.context);
        CollectionManagerScriptService collectionManagerService = mock();
        when(collectionManagerService.getDefaultContextPrompt()).thenReturn(DEFAULT_CONTEXT_PROMPT);
        when(collectionManagerService.getDefaultChunkTemplate()).thenReturn(DEFAULT_CHUNK_TEMPLATE);
        this.componentManager.registerComponent(ScriptService.class, "collectionManager", collectionManagerService);
        loadPage(FILTER_CLASS);
        loadPage(DISPLAYER);
    }

    private Document display(String property, String mode, String value) throws Exception
    {
        XWikiDocument model = new XWikiDocument(MODEL);
        BaseObject filter = model.newXObject(FILTER_CLASS, this.context);
        if (value != null) {
            filter.setLargeStringValue(property, value);
        }
        return display(model, property, mode);
    }

    /**
     * Displays a property of the first context search settings of a model page as the in-place editing of a property
     * does it: {@code $object.display(property, mode)}.
     */
    private Document display(XWikiDocument model, String property, String mode) throws Exception
    {
        model.setContent("{{velocity}}$doc.getObject('AI.Code.RAGChatRequestFilterClass').display('" + property
            + "', '" + mode + "'){{/velocity}}");
        this.xwiki.saveDocument(model, this.context);
        this.context.setDoc(model);
        return renderHTMLPage(model);
    }

    private static Element find(Document page, String selector)
    {
        Element element = page.selectFirst(selector);
        assertNotNull(element, "Nothing matches [" + selector + "] in " + page.body().html());
        return element;
    }

    private static Element findField(Document page, String id)
    {
        return find(page, "#" + id.replace(".", "\\."));
    }

    @Test
    void viewShowsTheDefaultOfAnEmptyValueMarkedAsDefault() throws Exception
    {
        Element shownDefault = find(display(CONTEXT_PROMPT, VIEW, null), DEFAULT_MARK);

        assertEquals(DEFAULT_CONTEXT_PROMPT, shownDefault.selectFirst("pre").wholeText());
        // Without translations, the keys are rendered.
        assertEquals("llm.textWithDefault.defaultValue", shownDefault.selectFirst(".xHint").text());
    }

    @Test
    void viewLoadsTheStyleThatWrapsTheLinesOfTheDefault() throws Exception
    {
        display(CONTEXT_PROMPT, VIEW, null);

        verify(this.ssx).use(DISPLAYER_PAGE);
    }

    @Test
    void viewShowsTheDefaultOfAValueWithOnlyWhitespace() throws Exception
    {
        Element shownDefault = find(display(CONTEXT_PROMPT, VIEW, " \n\t"), DEFAULT_MARK);

        assertEquals(DEFAULT_CONTEXT_PROMPT, shownDefault.selectFirst("pre").wholeText());
    }

    @Test
    void viewShowsAValueAsItIs() throws Exception
    {
        String value = "Be <brief>. {{/html}} </dd>";

        Document page = display(CONTEXT_PROMPT, VIEW, value);

        assertEquals(value, page.body().text());
        assertNull(page.selectFirst(DEFAULT_MARK));
    }

    @Test
    void viewShowsTheDefaultOfTheChunkTemplate() throws Exception
    {
        Element shownDefault = find(display(CHUNK_TEMPLATE, VIEW, ""), DEFAULT_MARK);

        assertEquals(DEFAULT_CHUNK_TEMPLATE, shownDefault.selectFirst("pre").wholeText());
    }

    @Test
    void editHasTheDefaultAsPlaceholderOfTheEmptyField() throws Exception
    {
        Document page = display(CONTEXT_PROMPT, EDIT, null);

        Element field = findField(page, FIELD);
        assertEquals("textarea", field.tagName());
        assertEquals(FIELD, field.attr("name"));
        assertEquals("", field.val());
        assertEquals(DEFAULT_CONTEXT_PROMPT, field.attr("placeholder"));
        // The size of the field is the one of the property.
        assertEquals("40", field.attr("cols"));
        assertEquals("5", field.attr("rows"));
    }

    @Test
    void editOffersToStartFromTheDefault() throws Exception
    {
        Element button = find(display(CONTEXT_PROMPT, EDIT, null), BUTTON);

        assertEquals("button", button.attr("type"));
        assertEquals(FIELD, button.attr("data-default-for"));
        assertEquals(DEFAULT_CONTEXT_PROMPT, button.attr("data-default"));
        assertEquals("llm.rag.filter.contextPrompt.startFromDefault", button.text());
        assertFalse(button.hasAttr("disabled"));
    }

    @Test
    void editLoadsTheScriptOfTheButton() throws Exception
    {
        display(CONTEXT_PROMPT, EDIT, null);

        verify(this.jsx).use(DISPLAYER_PAGE);
    }

    @Test
    void editKeepsTheDefaultAsPlaceholderOfAValue() throws Exception
    {
        Document page = display(CONTEXT_PROMPT, EDIT, "Be <brief>.\nAnd {{search_results}}");

        // The placeholder shows when the field is cleared.
        Element field = findField(page, FIELD);
        assertEquals("Be <brief>.\nAnd {{search_results}}", field.val());
        assertEquals(DEFAULT_CONTEXT_PROMPT, field.attr("placeholder"));
        // The default can only replace a blank value.
        assertTrue(find(page, BUTTON).hasAttr("disabled"));
    }

    @Test
    void editOffersTheDefaultForAValueWithOnlyWhitespace() throws Exception
    {
        assertFalse(find(display(CONTEXT_PROMPT, EDIT, "  \n"), BUTTON).hasAttr("disabled"));
    }

    @Test
    void editKeepsAValueThatLooksLikeTheEndOfTheFieldOrOfAnHTMLMacro() throws Exception
    {
        String value = "a {{/html}} b </textarea> c </p> d";

        Document page = display(CONTEXT_PROMPT, EDIT, value);

        assertEquals(value, findField(page, FIELD).val());
        assertEquals(1, page.select("textarea").size());
        assertEquals(1, page.select(BUTTON).size());
    }

    @Test
    void editHasTheDefaultOfTheChunkTemplate() throws Exception
    {
        Document page = display(CHUNK_TEMPLATE, EDIT, null);

        String field = "AI.Code.RAGChatRequestFilterClass_0_chunkTemplate";
        assertEquals(DEFAULT_CHUNK_TEMPLATE, findField(page, field).attr("placeholder"));
        Element button = find(page, BUTTON);
        assertEquals(field, button.attr("data-default-for"));
        assertEquals(DEFAULT_CHUNK_TEMPLATE, button.attr("data-default"));
        assertEquals("llm.rag.filter.chunkTemplate.startFromDefault", button.text());
    }

    @Test
    void editNamesTheFieldAfterTheNumberOfTheObject() throws Exception
    {
        XWikiDocument model = new XWikiDocument(MODEL);
        BaseObject removed = model.newXObject(FILTER_CLASS, this.context);
        model.newXObject(FILTER_CLASS, this.context);
        model.removeXObject(removed);

        Document page = display(model, CONTEXT_PROMPT, EDIT);

        String field = "AI.Code.RAGChatRequestFilterClass_1_contextPrompt";
        assertEquals(field, findField(page, field).attr("name"));
        assertEquals(field, find(page, BUTTON).attr("data-default-for"));
    }

    @Test
    void hiddenKeepsTheValue() throws Exception
    {
        Element field = findField(display(CONTEXT_PROMPT, "hidden", "Be brief."), FIELD);

        assertEquals("hidden", field.attr("type"));
        assertEquals("Be brief.", field.val());
    }
}
