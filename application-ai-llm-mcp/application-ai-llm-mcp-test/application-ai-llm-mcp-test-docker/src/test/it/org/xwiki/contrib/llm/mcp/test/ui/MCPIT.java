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

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.mcp.test.po.MCPAdministrationSectionPage;
import org.xwiki.model.reference.DocumentReference;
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

    private static final String WIKI_NODE = "wiki:xwiki";

    private static final int PICKER_SPACES = 20;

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
