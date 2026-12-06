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
import org.xwiki.localization.Translation;
import org.xwiki.localization.script.LocalizationScriptService;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.rendering.RenderingScriptServiceComponentList;
import org.xwiki.rendering.configuration.ExtendedRenderingConfiguration;
import org.xwiki.rendering.syntax.Syntax;
import org.xwiki.script.service.ScriptService;
import org.xwiki.template.script.TemplateScriptService;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.test.page.HTML50ComponentList;
import org.xwiki.test.page.PageTest;
import org.xwiki.test.page.XWikiSyntax21ComponentList;

import com.xpn.xwiki.doc.XWikiDocument;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Page test of the displayer of the collection properties whose value is the hint of a component,
 * {@code AI.Collections.Code.ComponentHintDisplayer}.
 *
 * @version $Id$
 */
@HTML50ComponentList
@XWikiSyntax21ComponentList
@RenderingScriptServiceComponentList
@ComponentList({ TemplateScriptService.class })
class ComponentHintDisplayerPageTest extends PageTest
{
    private static final DocumentReference DISPLAYER =
        new DocumentReference("xwiki", List.of("AI", "Collections", "Code"), "ComponentHintDisplayer");

    private static final DocumentReference PAGE = new DocumentReference("xwiki", "Test", "Displayed");

    private static final String NOT_INSTALLED = "aiLLM.index.componentNotInstalled [removed]";

    // Needed by the rendering script service, which the displayer escapes its output with.
    @MockComponent
    private ExtendedRenderingConfiguration renderingConfiguration;

    @BeforeEach
    void setUp() throws Exception
    {
        setOutputSyntax(Syntax.HTML_5_0);
        loadPage(DISPLAYER);
        // One of the installed chunking methods has a translated name.
        LocalizationScriptService localization =
            (LocalizationScriptService) this.componentManager.getInstance(ScriptService.class, "localization");
        when(localization.get("aiLLM.index.chunkingMethod.maxChars.name")).thenReturn(mock(Translation.class));
    }

    /**
     * Displays a value of a property with the displayer, the way XWiki calls a custom displayer: with the display
     * mode, the value and the prefix and name of the form field in the context.
     */
    private Document display(String type, String value) throws Exception
    {
        XWikiDocument page = new XWikiDocument(PAGE);
        // The skin's macros, such as #setVariable, are defined in every page of a wiki.
        page.setContent("{{velocity output=\"false\"}}#template('macros.vm'){{/velocity}}\n\n"
            + "{{include reference=\"AI.Collections.Code.ComponentHintDisplayer\"/}}\n\n"
            + "{{velocity}}#set ($type = '" + type + "')#set ($value = '" + value + "')#set ($prefix = 'C_0_')"
            + "#set ($name = 'chunkingMethod')"
            + "#_aiLLMComponentHintDisplayer('aiLLM.index.chunkingMethod' ['maxChars', 'structure'] 'maxChars')"
            + "{{/velocity}}");
        this.xwiki.saveDocument(page, this.context);
        this.context.setDoc(page);
        return renderHTMLPage(page);
    }

    private static List<String> options(Document page)
    {
        return page.select("select#C_0_chunkingMethod option").stream()
            .map(option -> option.val() + "=" + option.text() + (option.hasAttr("selected") ? " (selected)" : ""))
            .toList();
    }

    @Test
    void editListsTheInstalledHintsWithTheirNames() throws Exception
    {
        Document page = display("edit", "structure");

        Element select = page.selectFirst("select#C_0_chunkingMethod");
        assertEquals("C_0_chunkingMethod", select.attr("name"));
        assertEquals(List.of("maxChars=aiLLM.index.chunkingMethod.maxChars.name", "structure=structure (selected)"),
            options(page));
    }

    @Test
    void editSelectsTheDefaultHintForAnEmptyValue() throws Exception
    {
        assertEquals(List.of("maxChars=aiLLM.index.chunkingMethod.maxChars.name (selected)", "structure=structure"),
            options(display("edit", "")));
    }

    @Test
    void editKeepsTheStoredHintOfAComponentThatIsNotInstalled() throws Exception
    {
        assertEquals(List.of("maxChars=aiLLM.index.chunkingMethod.maxChars.name", "structure=structure",
            "removed=" + NOT_INSTALLED + " (selected)"), options(display("edit", "removed")));
    }

    @Test
    void viewShowsTheNameOfTheHint() throws Exception
    {
        assertEquals("aiLLM.index.chunkingMethod.maxChars.name", display("view", "maxChars").body().text());
    }

    @Test
    void viewMarksAHintWhoseComponentIsNotInstalled() throws Exception
    {
        assertEquals(NOT_INSTALLED, display("view", "removed").body().text());
    }

    @Test
    void storedHintIsEscaped() throws Exception
    {
        String hint = "<b>&amp;{{/html}}";

        Element option = display("edit", hint).selectFirst("select#C_0_chunkingMethod option[selected]");
        assertEquals(hint, option.val());
        assertEquals("aiLLM.index.componentNotInstalled [" + hint + "]", option.text());
        assertEquals("aiLLM.index.componentNotInstalled [" + hint + "]", display("view", hint).body().text());
    }
}
