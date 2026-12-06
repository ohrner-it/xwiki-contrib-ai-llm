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
package org.xwiki.contrib.llm.mcp.test.ui.delegation.programming;

import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.mcp.test.ui.MCPClient;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.LocalDocumentReference;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.rendering.syntax.Syntax;
import org.xwiki.test.docker.junit5.UITest;
import org.xwiki.test.ui.TestUtils;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Calls the delegated MCP endpoint in the rendering mode that lets scripts run: what a script reads with the rights of
 * its author is limited to what the AI user and the calling user may both see.
 *
 * <p>The rights: the wiki grants view, edit and comment to {@code XWikiAllGroup}, of which the AI user is no member.
 * The space {@code Shared} is viewable by the AI user's group and by Alice, {@code AliceOnly} by Alice only,
 * {@code AgentOnly} by the AI user's group only.</p>
 *
 * @version $Id$
 */
@UITest
class ProgrammingModeIT
{
    static final String AGENT = "MCPAgent";

    private static final String ALICE = "Alice";

    private static final String PASSWORD = "pass";

    private static final String WIKI = "xwiki";

    private static final String SHARED_KEYWORD = "zebrashared";

    private static final String ALICE_KEYWORD = "zebraalice";

    private static final String AGENT_KEYWORD = "zebraagent";

    private static final DocumentReference AS_AUTHOR_PAGE = new DocumentReference(WIKI, "Shared", "AsAuthor");

    private static MCPClient delegated;

    @BeforeAll
    static void setUpRightsAndPages(TestUtils setup) throws Exception
    {
        setup.loginAsSuperAdmin();
        setup.createUser(AGENT, PASSWORD, null);
        setup.createUser(ALICE, PASSWORD, null);
        // New users join XWikiAllGroup; the AI user must not.
        setup.executeWikiPlain("{{velocity}}#set ($group = $xwiki.getDocument('XWiki.XWikiAllGroup'))"
            + "#set ($member = $group.getObject('XWiki.XWikiGroups', 'member', 'XWiki." + AGENT + "'))"
            + "#set ($discard = $group.removeObject($member))$group.save(){{/velocity}}", Syntax.XWIKI_2_1);
        LocalDocumentReference agentGroup = new LocalDocumentReference("XWiki", "MCPAgentGroup");
        setup.createPage(agentGroup, "", "MCP agent group");
        setup.addObject(agentGroup, "XWiki.XWikiGroups", "member", "XWiki." + AGENT);
        setup.setGlobalRights("XWiki.XWikiAllGroup", "", "view,edit,comment", true);

        WikiReference wiki = new WikiReference(WIKI);
        setup.setRightsOnSpace(new SpaceReference("Shared", wiki), "XWiki.MCPAgentGroup", "XWiki." + ALICE, "view",
            true);
        setup.setRightsOnSpace(new SpaceReference("AliceOnly", wiki), "", "XWiki." + ALICE, "view", true);
        setup.setRightsOnSpace(new SpaceReference("AgentOnly", wiki), "XWiki.MCPAgentGroup", "", "view", true);
        setup.rest().savePage(new DocumentReference(WIKI, "Shared", "Page"), "Shared content " + SHARED_KEYWORD,
            "Shared");
        setup.rest().savePage(new DocumentReference(WIKI, "AliceOnly", "Page"), "Alice content " + ALICE_KEYWORD,
            "Alice");
        setup.rest().savePage(new DocumentReference(WIKI, "AgentOnly", "Page"), "Agent content " + AGENT_KEYWORD,
            "Agent");
        // Saved by superadmin, who may view every page: the script reads the pages with the rights of its author.
        setup.rest().savePage(AS_AUTHOR_PAGE, "{{velocity}}Shared: $!xwiki.getDocumentAsAuthor('Shared.Page').content"
            + "\n\nAlice: $!xwiki.getDocumentAsAuthor('AliceOnly.Page').content"
            + "\n\nAgent: $!xwiki.getDocumentAsAuthor('AgentOnly.Page').content{{/velocity}}", "As author");
        // Outside delegated access, the script reads all of them.
        String outside = setup.executeWikiPlain("{{include reference=\"Shared.AsAuthor\"/}}", Syntax.XWIKI_2_1);
        assertThat(outside, containsString(ALICE_KEYWORD));
        assertThat(outside, containsString(AGENT_KEYWORD));

        delegated = new MCPClient(setup.rest().getBaseURL(), WIKI, "aiLLM/delegated/mcp");
    }

    @Test
    void whatAScriptReadsAsItsAuthorIsLimitedToWhatTheAIUserAndTheCallerMayView() throws Exception
    {
        MCPClient.Answer answer = delegated.callTool(ALICE, PASSWORD, "get_document",
            Map.of("reference", "Shared.AsAuthor", "rendered", true));

        assertFalse(answer.isToolError(), answer.body());
        // The script ran and read the page the AI user and Alice may view.
        assertThat(answer.toolText(), containsString(SHARED_KEYWORD));
        // Alice may view this page, the AI user may not.
        assertThat(answer.body(), not(containsString(ALICE_KEYWORD)));
        // The AI user may view this page, Alice may not.
        assertThat(answer.body(), not(containsString(AGENT_KEYWORD)));
    }
}
