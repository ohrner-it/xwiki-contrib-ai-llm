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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.query.Query;
import org.xwiki.query.QueryBuilder;
import org.xwiki.rendering.internal.macro.message.InfoMessageMacro;
import org.xwiki.rendering.internal.macro.message.WarningMessageMacro;
import org.xwiki.rendering.syntax.Syntax;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.test.page.HTML50ComponentList;
import org.xwiki.test.page.PageTest;
import org.xwiki.test.page.XWikiSyntax21ComponentList;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.classes.DBListClass;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Page test of the sheet of the model pages, {@code AI.Models.Code.ModelsSheet}.
 *
 * @version $Id$
 */
@HTML50ComponentList
@XWikiSyntax21ComponentList
@ComponentList({ WarningMessageMacro.class, InfoMessageMacro.class })
class ModelsSheetPageTest extends PageTest
{
    private static final List<String> CODE_SPACE = List.of("AI", "Models", "Code");

    private static final DocumentReference SHEET = new DocumentReference("xwiki", CODE_SPACE, "ModelsSheet");

    private static final DocumentReference MODELS_CLASS = new DocumentReference("xwiki", CODE_SPACE, "ModelsClass");

    private static final DocumentReference MODEL = new DocumentReference("xwiki", List.of("AI", "Models"), "Test");

    // The AI server of a model is chosen from a list of the AI servers of the wiki, which the sheet displays.
    @MockComponent
    private QueryBuilder<DBListClass> dbListQueryBuilder;

    @BeforeEach
    void setUp() throws Exception
    {
        setOutputSyntax(Syntax.HTML_5_0);
        Query serversQuery = mock();
        when(this.dbListQueryBuilder.build(any())).thenReturn(serversQuery);
        when(serversQuery.execute()).thenReturn(List.of());
        loadPage(MODELS_CLASS);
        loadPage(SHEET);
    }

    private Document renderModel(String type) throws Exception
    {
        XWikiDocument model = new XWikiDocument(MODEL);
        model.newXObject(MODELS_CLASS, this.context).setStringValue("type", type);
        // The sheet is applied to the model page, as its sheet binding does.
        model.setContent("{{include reference=\"AI.Models.Code.ModelsSheet\" /}}");
        this.xwiki.saveDocument(model, this.context);
        this.context.setDoc(model);
        return renderHTMLPage(model);
    }

    /**
     * @return the number of the properties of the given model type that are shown or hidden: a property used by one
     *     type of model only is wrapped in an element marked with that type, hidden for a model of the other type
     */
    private static int count(Document page, String modelType, boolean hidden)
    {
        return page.select("dl [data-model-type=" + modelType + "]" + (hidden ? "[hidden]" : ":not([hidden])")).size();
    }

    @Test
    void largeLanguageModelHidesTheEmbeddingProperties() throws Exception
    {
        Document page = renderModel("llm");

        assertEquals("llm", page.selectFirst(".llm-model-properties").attr("data-saved-model-type"));
        assertEquals(1, count(page, "llm", false));
        assertEquals(4, count(page, "emb", true));
        assertFalse(page.selectFirst(".llm-chat-filters").hasAttr("hidden"));
    }

    @Test
    void embeddingModelHidesTheChatProperties() throws Exception
    {
        Document page = renderModel("emb");

        assertEquals(4, count(page, "emb", false));
        assertEquals(1, count(page, "llm", true));
        // The chat request filters are used by large language models only.
        assertTrue(page.selectFirst(".llm-chat-filters").hasAttr("hidden"));
    }

    @Test
    void modelWithoutTypeShowsEveryProperty() throws Exception
    {
        Document page = renderModel("");

        assertEquals(1, count(page, "llm", false));
        assertEquals(4, count(page, "emb", false));
        assertFalse(page.selectFirst(".llm-chat-filters").hasAttr("hidden"));
    }

    @Test
    void pageWithoutModelObjectIsReported() throws Exception
    {
        XWikiDocument page = new XWikiDocument(MODEL);
        page.setContent("{{include reference=\"AI.Models.Code.ModelsSheet\" /}}");
        this.xwiki.saveDocument(page, this.context);
        this.context.setDoc(page);

        Document html = renderHTMLPage(page);

        assertEquals("models.sheet.noObject", html.selectFirst(".box.warningmessage").text());
    }
}
