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
import java.util.Map;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.edit.Editor;
import org.xwiki.edit.EditorManager;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.query.Query;
import org.xwiki.query.QueryBuilder;
import org.xwiki.rendering.internal.macro.message.InfoMessageMacro;
import org.xwiki.rendering.syntax.Syntax;
import org.xwiki.rendering.syntax.SyntaxContent;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.test.page.HTML50ComponentList;
import org.xwiki.test.page.PageTest;
import org.xwiki.test.page.XWikiSyntax21ComponentList;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.classes.DBListClass;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.in;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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

    private static final DocumentReference FILTER_CLASS =
        new DocumentReference("xwiki", CODE_SPACE, "RAGChatRequestFilterClass");

    private static final DocumentReference MODEL = new DocumentReference("xwiki", List.of("AI", "Models"), "Test");

    private static final List<String> PROPERTIES =
        List.of("collections", "maxResults", "minSemanticScore", "maxKeywordResults", "contextPrompt", "chunkTemplate");

    // The collections are chosen from a list of the collections of the wiki.
    @MockComponent
    private QueryBuilder<DBListClass> dbListQueryBuilder;

    // The text areas are rendered by the configured editor.
    @MockComponent
    private EditorManager editorManager;

    @BeforeEach
    void setUp() throws Exception
    {
        setOutputSyntax(Syntax.HTML_5_0);
        Query collectionsQuery = mock();
        when(this.dbListQueryBuilder.build(any())).thenReturn(collectionsQuery);
        when(collectionsQuery.execute()).thenReturn(List.of());
        Editor<SyntaxContent> textEditor = mock();
        when(textEditor.render(any(), any())).thenAnswer(invocation -> "<textarea id=\""
            + invocation.<Map<String, Object>>getArgument(1).get("id") + "\"></textarea>");
        when(this.editorManager.<SyntaxContent>getDefaultEditor(eq(SyntaxContent.class), any()))
            .thenReturn(textEditor);
        loadPage(FILTER_CLASS);
        loadPage(SHEET);
    }

    private Document renderModel(boolean editing, boolean withFilter) throws Exception
    {
        XWikiDocument model = new XWikiDocument(MODEL);
        if (withFilter) {
            model.newXObject(FILTER_CLASS, this.context);
        }
        // The model sheet includes this sheet, with $editing telling whether the page is edited.
        model.setContent("{{velocity}}#set ($editing = " + editing + "){{/velocity}}"
            + "{{include reference=\"AI.Code.RAGChatRequestFilterSheet\" /}}");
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
