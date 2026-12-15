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
package org.xwiki.contrib.llm.mcp.test.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.mcp.test.po.MCPAdministrationSectionPage;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.rest.model.jaxb.Page;
import org.xwiki.test.docker.junit5.TestReference;
import org.xwiki.test.docker.junit5.UITest;
import org.xwiki.test.ui.TestUtils;
import org.xwiki.tree.test.po.TreeNodeElement;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Configures the MCP server of a wiki in its administration and calls it as an MCP client does.
 *
 * @version $Id$
 */
@UITest
class MCPIT
{
    private static final String USER = "McpUser";

    private static final String PASSWORD = "pass";

    private static final String WRITE_TOOL = "write_document";

    private static final String EDIT_TOOL = "edit_document";

    private static final String ADMIN_USER = "McpAdmin";

    private static final String PROJECT_USER = "McpProjectMember";

    private static final String TEAM_USER = "McpTeamMember";

    private static final String WIKI_NODE = "wiki:xwiki";

    private static final int PICKER_SPACES = 20;

    private static String content(TestUtils setup, DocumentReference reference) throws Exception
    {
        Page page = setup.rest().get(reference);
        return page.getContent();
    }

    @Test
    @Order(1)
    void toolsFollowTheAdministration(TestUtils setup) throws Exception
    {
        setup.loginAsSuperAdmin();
        setup.createUser(USER, PASSWORD, null);
        MCPClient client = new MCPClient(setup.rest().getBaseURL(), "xwiki");

        // By default the read tools are exposed and the authoring tools are not.
        MCPClient.Answer answer = client.listTools(USER, PASSWORD);
        assertEquals(200, answer.status());
        assertThat(answer.toolNames(), hasItem("get_document"));
        assertThat(answer.toolNames(), not(hasItem(WRITE_TOOL)));

        MCPAdministrationSectionPage administration = MCPAdministrationSectionPage.gotoPage();
        administration.setToolEnabled(WRITE_TOOL, true).clickSave();

        assertThat(client.listTools(USER, PASSWORD).toolNames(), hasItem(WRITE_TOOL));
        assertTrue(MCPAdministrationSectionPage.gotoPage().isToolEnabled(WRITE_TOOL));
    }

    @Test
    @Order(2)
    void guestsAreRefusedByDefault(TestUtils setup) throws Exception
    {
        MCPClient client = new MCPClient(setup.rest().getBaseURL(), "xwiki");

        assertEquals(401, client.listTools(null, null).status());
        // Credentials that do not authenticate are refused as well, rather than served as a guest.
        assertEquals(401, client.listTools(USER, "wrong").status());
    }

    @Test
    @Order(3)
    void callerRulesRefuseUsers(TestUtils setup, TestReference testReference) throws Exception
    {
        setup.loginAsSuperAdmin();
        setup.createUser(ADMIN_USER, PASSWORD, null);
        setup.setGlobalRights(null, "XWiki." + ADMIN_USER, "admin", true);
        setup.createUser(PROJECT_USER, PASSWORD, null);
        String wiki = testReference.getWikiReference().getName();
        DocumentReference projectGroup = new DocumentReference(wiki, "XWiki", "MCPProjectGroup");
        setup.createPage(projectGroup, "", "MCP project group");
        setup.addObject(projectGroup, "XWiki.XWikiGroups", "member", "XWiki." + PROJECT_USER);
        setup.createUser(TEAM_USER, PASSWORD, null);
        DocumentReference teamGroup = new DocumentReference(wiki, "XWiki", "MCPTeamGroup");
        setup.createPage(teamGroup, "", "MCP team group");
        setup.addObject(teamGroup, "XWiki.XWikiGroups", "member", "XWiki." + TEAM_USER);
        // The pilot group has the team group and the project group as members, and through them their users.
        DocumentReference pilotGroup = new DocumentReference(wiki, "XWiki", "MCPPilotGroup");
        setup.createPage(pilotGroup, "", "MCP pilot group");
        setup.addObject(pilotGroup, "XWiki.XWikiGroups", "member", "XWiki." + USER);
        setup.addObject(pilotGroup, "XWiki.XWikiGroups", "member", "XWiki.MCPTeamGroup");
        setup.addObject(pilotGroup, "XWiki.XWikiGroups", "member", "XWiki.MCPProjectGroup");

        MCPAdministrationSectionPage administration = MCPAdministrationSectionPage.gotoPage();
        administration.setRefuseAdministrators(true).addRefusedGroup("XWiki.MCPProjectGroup").clickSave();

        MCPClient client = new MCPClient(setup.rest().getBaseURL(), wiki);
        MCPClient.Answer administrator = client.listTools(ADMIN_USER, PASSWORD);
        assertEquals(403, administrator.status());
        assertEquals("The MCP server of this wiki refuses users with administration right on the wiki. Connect "
            + "with an account without administration right.", administrator.body());
        MCPClient.Answer projectMember = client.listTools(PROJECT_USER, PASSWORD);
        assertEquals(403, projectMember.status());
        assertEquals("The MCP server of this wiki does not serve this account. Ask the wiki administrator for "
            + "access.", projectMember.body());
        assertEquals(200, client.listTools(USER, PASSWORD).status());

        administration = MCPAdministrationSectionPage.gotoPage();
        administration.setRefuseAdministrators(false).clickSave();
        assertEquals(200, client.listTools(ADMIN_USER, PASSWORD).status());

        // Only the members of the pilot group may connect, except the members of the refused project group.
        administration = MCPAdministrationSectionPage.gotoPage();
        administration.addAllowedGroup("XWiki.MCPPilotGroup").clickSave();

        assertEquals(200, client.listTools(USER, PASSWORD).status());
        // A member of a member group of the pilot group.
        assertEquals(200, client.listTools(TEAM_USER, PASSWORD).status());
        // A member of the pilot group through the refused project group.
        assertEquals(403, client.listTools(PROJECT_USER, PASSWORD).status());
        // The administrator is no member of the pilot group.
        MCPClient.Answer notPilot = client.listTools(ADMIN_USER, PASSWORD);
        assertEquals(403, notPilot.status());
        assertEquals("The MCP server of this wiki does not serve this account. Ask the wiki administrator for "
            + "access.", notPilot.body());
    }

    @Test
    @Order(4)
    void pagesWithScriptsAreChangedOnlyThroughTheToolsWithScript(TestUtils setup) throws Exception
    {
        setup.loginAsSuperAdmin();
        setup.setRightsOnSpace(new SpaceReference("Scripts", new WikiReference("xwiki")), "", "XWiki." + USER,
            "script", true);
        DocumentReference scriptPage = new DocumentReference("xwiki", "Scripts", "Page");
        String scriptContent = "Before.\n\n{{velocity}}1{{/velocity}}";
        setup.rest().savePage(scriptPage, scriptContent, "Scripts");
        MCPAdministrationSectionPage.gotoPage().setToolEnabled(EDIT_TOOL, true)
            .setToolEnabled(EDIT_TOOL + "_with_script", true).clickSave();
        MCPClient client = new MCPClient(setup.rest().getBaseURL(), "xwiki");
        Map<String, Object> edit = Map.of("reference", "Scripts.Page",
            "edits", List.of(Map.of("old_string", "Before.", "new_string", "After.")));

        // So that changing a script is always a call of its own, which the MCP client can ask to confirm.
        assertThat(client.callTool(USER, PASSWORD, EDIT_TOOL, edit).toolText(),
            containsString("only write_document_with_script"));
        assertEquals(scriptContent, content(setup, scriptPage));
        assertThat(client.callTool(USER, PASSWORD, WRITE_TOOL,
            Map.of("reference", "Scripts.New", "content", "{{velocity}}1{{/velocity}}")).toolText(),
            containsString("only write_document_with_script"));
        assertFalse(setup.rest().exists(new DocumentReference("xwiki", "Scripts", "New")));

        MCPClient.Answer edited = client.callTool(USER, PASSWORD, EDIT_TOOL + "_with_script", edit);
        assertFalse(edited.isToolError(), edited.body());
        assertEquals("After.\n\n{{velocity}}1{{/velocity}}", content(setup, scriptPage));
    }

    @Test
    @Order(5)
    void theSpacePickerListsEveryTopLevelSpace(TestUtils setup) throws Exception
    {
        setup.loginAsSuperAdmin();
        List<String> expectedNodes = new ArrayList<>();
        for (int i = 1; i <= PICKER_SPACES; i++) {
            String space = String.format("PickerSpace%02d", i);
            setup.rest().savePage(new DocumentReference("xwiki", space, "WebHome"), space, space);
            expectedNodes.add("space:xwiki:" + space);
        }

        // The main wiki reaches across the farm by default, so the picker shows the wiki as the parent of its spaces.
        MCPAdministrationSectionPage administration = MCPAdministrationSectionPage.gotoPage();
        List<String> topLevelNodes = administration.getSpacePicker().getNode(WIKI_NODE)
            .open().waitForIt().getChildren().stream().map(TreeNodeElement::getId).toList();

        assertThat(topLevelNodes, hasItems(expectedNodes.toArray(String[]::new)));
        assertThat(topLevelNodes, everyItem(not(startsWith("pagination:"))));
        // Hidden pages follow the user's preference, which the hint names in the user's language.
        assertThat(administration.getSpacePickerHiddenPagesHint(), containsString("\"Display hidden pages\""));
    }
}
