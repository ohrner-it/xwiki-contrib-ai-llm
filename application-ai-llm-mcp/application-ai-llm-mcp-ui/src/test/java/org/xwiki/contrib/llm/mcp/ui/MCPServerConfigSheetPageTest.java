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
package org.xwiki.contrib.llm.mcp.ui;

import java.util.List;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.mcp.script.MCPFarmScriptService;
import org.xwiki.edit.Editor;
import org.xwiki.edit.EditorManager;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.rendering.RenderingScriptServiceComponentList;
import org.xwiki.rendering.configuration.ExtendedRenderingConfiguration;
import org.xwiki.rendering.internal.macro.message.ErrorMessageMacro;
import org.xwiki.rendering.internal.macro.message.InfoMessageMacro;
import org.xwiki.rendering.syntax.Syntax;
import org.xwiki.rendering.syntax.SyntaxContent;
import org.xwiki.script.service.ScriptService;
import org.xwiki.security.SecurityConfiguration;
import org.xwiki.security.script.SecurityScriptService;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.test.page.HTML50ComponentList;
import org.xwiki.test.page.PageTest;
import org.xwiki.test.page.XWikiSyntax21ComponentList;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Page test of the MCP server configuration sheet, {@code AI.MCP.Code.MCPServerConfigSheet}.
 *
 * @version $Id$
 */
@HTML50ComponentList
@XWikiSyntax21ComponentList
@RenderingScriptServiceComponentList
@ComponentList({ InfoMessageMacro.class, ErrorMessageMacro.class, SecurityScriptService.class })
class MCPServerConfigSheetPageTest extends PageTest
{
    private static final List<String> CODE_SPACE = List.of("AI", "MCP", "Code");

    private static final DocumentReference SHEET = new DocumentReference("xwiki", CODE_SPACE, "MCPServerConfigSheet");

    private static final DocumentReference CONFIG = new DocumentReference("xwiki", CODE_SPACE, "MCPServerConfig");

    private static final DocumentReference CONFIG_CLASS =
        new DocumentReference("xwiki", CODE_SPACE, "MCPServerConfigClass");

    private static final String FIELD_PREFIX = "AI.MCP.Code.MCPServerConfigClass_0_";

    // The text area of the server description is rendered by the configured editor.
    @MockComponent
    private EditorManager editorManager;

    // Needed by the rendering script service.
    @MockComponent
    private ExtendedRenderingConfiguration extendedRenderingConfiguration;

    // Backs $services.security; returns 0, i.e. no query items limit.
    @MockComponent
    private SecurityConfiguration securityConfiguration;

    private MCPFarmScriptService mcpService;

    @BeforeEach
    void setUp() throws Exception
    {
        setOutputSyntax(Syntax.HTML_5_0);
        Editor<SyntaxContent> textEditor = mock();
        when(textEditor.render(any(), any())).thenReturn("<textarea></textarea>");
        when(this.editorManager.<SyntaxContent>getDefaultEditor(eq(SyntaxContent.class), any())).thenReturn(textEditor);
        this.mcpService = mock();
        this.componentManager.registerComponent(ScriptService.class, "mcp", this.mcpService);
        // The form is shown only for a trusted configuration page.
        when(this.mcpService.isConfigurationTrusted(any())).thenReturn(true);
        loadPage(CONFIG_CLASS);
        loadPage(CONFIG);
    }

    private void configure(int refuseAdmins, String allowedGroups, String refusedGroups) throws Exception
    {
        XWikiDocument config = this.xwiki.getDocument(CONFIG, this.context);
        BaseObject object = config.getXObject(CONFIG_CLASS);
        object.setIntValue("refuseAdmins", refuseAdmins);
        object.setLargeStringValue("allowedGroups", allowedGroups);
        object.setLargeStringValue("refusedGroups", refusedGroups);
        this.xwiki.saveDocument(config, this.context);
    }

    /**
     * @return the form field the label of the given property is bound to
     */
    private Element fieldOf(Document page, String property)
    {
        Element label = page.selectFirst("label[for=" + FIELD_PREFIX + property + "]");
        assertNotNull(label, "No label for the property " + property);
        Element field = page.getElementById(FIELD_PREFIX + property);
        assertNotNull(field, "The label of the property " + property + " is bound to no field");
        return field;
    }

    @Test
    void callerRulesShowTheStoredValues() throws Exception
    {
        configure(1, "XWiki.PilotGroup", "XWiki.ProjectGroup,XWiki.OtherGroup");

        Document page = renderHTMLPage(SHEET);

        assertEquals("checked", fieldOf(page, "refuseAdmins").attr("checked"));
        assertEquals("XWiki.PilotGroup", fieldOf(page, "allowedGroups").val());
        assertEquals("XWiki.ProjectGroup,XWiki.OtherGroup", fieldOf(page, "refusedGroups").val());
    }

    @Test
    void callerRulesShowNoRestrictionByDefault() throws Exception
    {
        Document page = renderHTMLPage(SHEET);

        assertNull(fieldOf(page, "refuseAdmins").attribute("checked"));
        assertEquals("", fieldOf(page, "allowedGroups").val());
        assertEquals("", fieldOf(page, "refusedGroups").val());
    }

    @Test
    void theNoticeExplainsDelegatedAccessWhenItIsConfigured() throws Exception
    {
        assertEquals(List.of("AI.MCP.Code.security.notice"), notices(renderHTMLPage(SHEET)));

        when(this.mcpService.getDelegationAgentUser()).thenReturn(new DocumentReference("xwiki", "XWiki", "MCPAgent"));

        assertEquals(List.of("AI.MCP.Code.security.notice.delegated [xwiki:XWiki.MCPAgent]"),
            notices(renderHTMLPage(SHEET)));
    }

    /**
     * @return the first paragraph of the notice of the administration section: what the agent acts as
     */
    private List<String> notices(Document page)
    {
        return page.getElementsContainingOwnText("AI.MCP.Code.security.notice").stream().map(Element::ownText)
            .map(String::trim).filter(text -> !text.contains(".reach") && !text.contains(".filters")).toList();
    }

    @Test
    void theProblemsOfDelegatedAccessAreShown() throws Exception
    {
        when(this.mcpService.getDelegationProblems())
            .thenReturn(List.of("The AI user [xwiki:XWiki.MCPAgent] does not exist: create it."));

        Document page = renderHTMLPage(SHEET);

        Element error = page.selectFirst(".box.errormessage");
        assertNotNull(error, "No error box");
        assertEquals("AI.MCP.Code.delegation.problems", error.selectFirst("p").text());
        assertEquals("The AI user [xwiki:XWiki.MCPAgent] does not exist: create it.", error.selectFirst("li").text());
    }
}
