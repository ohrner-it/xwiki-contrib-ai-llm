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
package org.xwiki.contrib.llm.mcp.test.ui.delegation;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.mcp.test.po.MCPAdministrationSectionPage;
import org.xwiki.contrib.llm.mcp.test.ui.MCPClient;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.LocalDocumentReference;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.rendering.syntax.Syntax;
import org.xwiki.rest.model.jaxb.Page;
import org.xwiki.test.docker.junit5.UITest;
import org.xwiki.test.ui.TestUtils;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Calls the delegated MCP endpoint as users with different rights, and checks that each answer holds only what both
 * the AI user and the calling user may see. Each protected page carries a keyword of its own, which no answer for a
 * user lacking the right on it may contain.
 *
 * <p>The rights: the wiki grants view, edit and comment to {@code XWikiAllGroup}, of which the AI user is no member.
 * The space {@code Shared} is viewable and editable by the AI user's group and by Alice, {@code AliceOnly} viewable by
 * Alice, {@code AgentOnly} by the AI user's group; {@code NoRules} has no rights of its own. Bob is a plain user.</p>
 *
 * @version $Id$
 */
@UITest
class DelegationIT
{
    static final String AGENT = "MCPAgent";

    // Written by the appender set up in setUpRightsAndPages and read by the test: works with the servlet engine running
    // on the host (the default of the tests).
    private static final String AUDIT_LOG = "/tmp/xwiki-mcp-delegation-it-audit.log";

    private static final String AUDIT_LOGGER = "org.xwiki.contrib.llm.mcp.delegation.audit";

    private static final String ALICE = "Alice";

    private static final String BOB = "Bob";

    private static final String CAROL = "Carol";

    private static final String PASSWORD = "pass";

    private static final String WIKI = "xwiki";

    private static final String GET_DOCUMENT = "get_document";

    private static final String WRITE_DOCUMENT = "write_document";

    private static final String WRITE_DOCUMENT_WITH_SCRIPT = "write_document_with_script";

    private static final String EDIT_DOCUMENT = "edit_document";

    private static final String EDIT_DOCUMENT_WITH_SCRIPT = "edit_document_with_script";

    private static final String WRITE_OBJECT = "write_object";

    private static final String WRITE_OBJECT_WITH_SCRIPT = "write_object_with_script";

    private static final String GET_HISTORY = "get_history";

    private static final String DELETE_DOCUMENT = "delete_document";

    private static final String NEEDS_WITH_SCRIPT = "only write_document_with_script";

    private static final String REFERENCE = "reference";

    private static final String SHARED_PAGE = "Shared.Page";

    private static final String ALICE_PAGE = "AliceOnly.Page";

    private static final String AGENT_PAGE = "AgentOnly.Page";

    private static final String NO_RULES_PAGE = "NoRules.Page";

    private static final String SCRIPT_PAGE = "Scripts.Page";

    private static final String PLAIN_PAGE = "Scripts.Plain";

    private static final String SHARED_KEYWORD = "zebrashared";

    private static final String ALICE_KEYWORD = "zebraalice";

    private static final String AGENT_KEYWORD = "zebraagent";

    private static final String NO_RULES_KEYWORD = "zebranorules";

    private static final String SCRIPT_KEYWORD = "zebrascriptran";

    private static MCPClient delegated;

    @BeforeAll
    static void setUpRightsAndPages(TestUtils setup) throws Exception
    {
        setup.loginAsSuperAdmin();
        // What the documented logging configuration does: the audit lines, and only they, go to a file of their own.
        assertEquals("configured", setup.executeWikiPlain("{{groovy}}import ch.qos.logback.classic.Logger\n"
            + "import ch.qos.logback.classic.encoder.PatternLayoutEncoder\n"
            + "import ch.qos.logback.core.FileAppender\n"
            + "def context = org.slf4j.LoggerFactory.getILoggerFactory()\n"
            + "def encoder = new PatternLayoutEncoder(context: context, pattern: '%msg%n')\n"
            + "encoder.start()\n"
            + "def appender = new FileAppender(name: 'mcpDelegationAudit', context: context, file: '" + AUDIT_LOG
            + "', append: false, "
            + "encoder: encoder)\n"
            + "appender.start()\n"
            + "Logger audit = context.getLogger('" + AUDIT_LOGGER + "')\n"
            + "audit.addAppender(appender)\n"
            + "audit.additive = false\n"
            + "audit.level = ch.qos.logback.classic.Level.INFO\n"
            + "print 'configured'{{/groovy}}", Syntax.XWIKI_2_1).trim());
        setup.createUser(AGENT, PASSWORD, null);
        setup.createUser(ALICE, PASSWORD, null);
        setup.createUser(BOB, PASSWORD, null);
        // New users join XWikiAllGroup; the AI user must not, so that a page without rights of its own stays closed
        // to it.
        setup.executeWikiPlain("{{velocity}}#set ($group = $xwiki.getDocument('XWiki.XWikiAllGroup'))"
            + "#set ($member = $group.getObject('XWiki.XWikiGroups', 'member', 'XWiki." + AGENT + "'))"
            + "#set ($discard = $group.removeObject($member))$group.save(){{/velocity}}", Syntax.XWIKI_2_1);
        LocalDocumentReference agentGroup = new LocalDocumentReference("XWiki", "MCPAgentGroup");
        setup.createPage(agentGroup, "", "MCP agent group");
        setup.addObject(agentGroup, "XWiki.XWikiGroups", "member", "XWiki." + AGENT);
        // XWiki grants view, edit and comment to everyone as long as no rule of the wiki mentions them.
        setup.setGlobalRights("XWiki.XWikiAllGroup", "", "view,edit,comment", true);

        WikiReference wiki = new WikiReference(WIKI);
        setup.setRightsOnSpace(new SpaceReference("Shared", wiki), "XWiki.MCPAgentGroup", "XWiki." + ALICE,
            "view,edit", true);
        setup.setRightsOnSpace(new SpaceReference("AliceOnly", wiki), "", "XWiki." + ALICE, "view", true);
        setup.setRightsOnSpace(new SpaceReference("AgentOnly", wiki), "XWiki.MCPAgentGroup", "", "view", true);

        setup.rest().savePage(page(SHARED_PAGE), "Shared content " + SHARED_KEYWORD, "Shared");
        setup.rest().savePage(page(ALICE_PAGE), "Alice content " + ALICE_KEYWORD, "Alice");
        setup.rest().savePage(page(AGENT_PAGE), "Agent content " + AGENT_KEYWORD, "Agent");
        setup.rest().savePage(page(NO_RULES_PAGE), "Open content " + NO_RULES_KEYWORD, "Open");
        setup.rest().savePage(page("Shared.Includer"),
            "Before the include.\n\n{{include reference=\"AliceOnly.Page\"/}}\n\nAfter the include.", "Includer");
        setup.rest().savePage(page("Shared.AgentIncluder"),
            "Before the include.\n\n{{include reference=\"AgentOnly.Page\"/}}\n\nAfter the include.", "Includer");
        // Saved by superadmin, who has script right: the script would run in a normal view.
        setup.rest().savePage(page("Shared.Script"),
            "Before the script.\n\n{{velocity}}" + SCRIPT_KEYWORD + "$foo{{/velocity}}", "Script");

        delegated = new MCPClient(setup.rest().getBaseURL(), WIKI, "aiLLM/delegated/mcp");
    }

    private static DocumentReference page(String fullName)
    {
        String[] parts = fullName.split("\\.");
        return new DocumentReference(WIKI, parts[0], parts[1]);
    }

    private static String content(TestUtils setup, DocumentReference reference) throws Exception
    {
        Page page = setup.rest().get(reference);
        return page.getContent();
    }

    private static MCPClient.Answer read(String user, String reference) throws Exception
    {
        return delegated.callTool(user, PASSWORD, GET_DOCUMENT, Map.of(REFERENCE, reference));
    }

    private static void assertRefused(String user, String reference, String keyword) throws Exception
    {
        MCPClient.Answer answer = read(user, reference);
        assertEquals(200, answer.status(), answer.body());
        assertTrue(answer.isToolError(), answer.body());
        assertThat(answer.body(), not(containsString(keyword)));
    }

    @Test
    @Order(1)
    void onlyTheDelegatedEndpointIsServed(TestUtils setup) throws Exception
    {
        assertEquals(404, new MCPClient(setup.rest().getBaseURL(), WIKI).listTools(ALICE, PASSWORD).status());

        MCPClient.Answer tools = delegated.listTools(ALICE, PASSWORD);
        assertEquals(200, tools.status(), tools.body());
        assertThat(tools.toolNames(), hasItem(GET_DOCUMENT));
        // Only the read tools are enabled by default.
        assertThat(tools.toolNames(), not(hasItem("write_document")));
    }

    @Test
    @Order(2)
    void contentNeedsTheRightOfTheAIUserAndOfTheCaller() throws Exception
    {
        MCPClient.Answer shared = read(ALICE, SHARED_PAGE);
        assertFalse(shared.isToolError(), shared.body());
        assertThat(shared.toolText(), containsString(SHARED_KEYWORD));

        // Alice may view it, the AI user may not.
        assertRefused(ALICE, ALICE_PAGE, ALICE_KEYWORD);
        // The AI user may view it, Alice may not.
        assertRefused(ALICE, AGENT_PAGE, AGENT_KEYWORD);
        // No rights of its own: open to XWikiAllGroup, closed to the AI user.
        assertRefused(ALICE, NO_RULES_PAGE, NO_RULES_KEYWORD);
        // Bob is refused what the AI user may view, as he may not.
        assertRefused(BOB, SHARED_PAGE, SHARED_KEYWORD);
        assertRefused(BOB, AGENT_PAGE, AGENT_KEYWORD);
    }

    @Test
    @Order(3)
    void renderedContentIncludesNothingTheAIUserMayNotView() throws Exception
    {
        MCPClient.Answer answer = delegated.callTool(ALICE, PASSWORD, GET_DOCUMENT,
            Map.of(REFERENCE, "Shared.Includer", "rendered", true));

        assertFalse(answer.isToolError(), answer.body());
        assertThat(answer.toolText(), containsString("After the include."));
        assertThat(answer.body(), not(containsString(ALICE_KEYWORD)));

        // The other way around: the AI user may view the included page, Alice may not.
        answer = delegated.callTool(ALICE, PASSWORD, GET_DOCUMENT,
            Map.of(REFERENCE, "Shared.AgentIncluder", "rendered", true));
        assertFalse(answer.isToolError(), answer.body());
        assertThat(answer.toolText(), containsString("After the include."));
        assertThat(answer.body(), not(containsString(AGENT_KEYWORD)));
    }

    @Test
    @Order(4)
    void noScriptRunsInTheStrictMode(TestUtils setup) throws Exception
    {
        // Outside delegated access the script runs: it is saved by superadmin, who has script right.
        setup.loginAsSuperAdmin();
        assertThat(setup.executeWikiPlain("{{include reference=\"Shared.Script\"/}}", Syntax.XWIKI_2_1),
            containsString(SCRIPT_KEYWORD));

        MCPClient.Answer answer = delegated.callTool(ALICE, PASSWORD, GET_DOCUMENT,
            Map.of(REFERENCE, "Shared.Script", "rendered", true));

        assertFalse(answer.isToolError(), answer.body());
        assertThat(answer.toolText(), containsString("Before the script."));
        assertThat(answer.body(), not(containsString(SCRIPT_KEYWORD)));
    }

    @Test
    @Order(5)
    void searchFindsOnlyWhatBothMayView() throws Exception
    {
        // The search index is updated asynchronously: wait until the shared page is found.
        Instant deadline = Instant.now().plus(Duration.ofMinutes(2));
        MCPClient.Answer shared;
        do {
            shared = delegated.callTool(ALICE, PASSWORD, "query_documents", Map.of("query", SHARED_KEYWORD));
            if (shared.toolText().contains(SHARED_PAGE)) {
                break;
            }
            Thread.sleep(2000);
        } while (Instant.now().isBefore(deadline));
        assertThat(shared.toolText(), containsString(SHARED_PAGE));
        // No count taken before the rights check.
        assertThat(shared.toolText(), not(containsString("Found")));

        for (String keyword : List.of(ALICE_KEYWORD, AGENT_KEYWORD, NO_RULES_KEYWORD)) {
            MCPClient.Answer answer =
                delegated.callTool(ALICE, PASSWORD, "query_documents", Map.of("query", keyword));
            assertEquals("No documents found matching \"" + keyword + "\".", answer.toolText());
        }
    }

    @Test
    @Order(6)
    void guestsAreRefusedWithoutGuestAccess() throws Exception
    {
        assertEquals(401, delegated.listTools(null, null).status());
    }

    @Test
    @Order(7)
    void everyToolCallIsAuditedWithoutContent() throws Exception
    {
        List<String> lines = Files.readAllLines(Path.of(AUDIT_LOG), StandardCharsets.UTF_8);

        assertTrue(lines.stream().anyMatch(line -> line.contains("\"principal\":\"xwiki:XWiki.Alice\"")
            && line.contains("\"agent\":\"xwiki:XWiki.MCPAgent\"") && line.contains("\"tool\":\"get_document\"")
            && line.contains("\"reference=" + ALICE_PAGE + "\"")), String.join("\n", lines));
        assertTrue(lines.stream().anyMatch(line -> line.contains("\"principal\":\"xwiki:XWiki.Bob\"")),
            String.join("\n", lines));
        assertTrue(lines.stream().noneMatch(line -> line.contains("zebra")), String.join("\n", lines));
    }

    @Test
    @Order(8)
    void writesAreMadeByTheAIUserOnBehalfOfTheCallerAndMarked(TestUtils setup) throws Exception
    {
        setup.loginAsSuperAdmin();
        MCPAdministrationSectionPage.gotoPage().setToolEnabled(WRITE_DOCUMENT, true)
            .setToolEnabled(WRITE_DOCUMENT_WITH_SCRIPT, true).clickSave();

        MCPClient.Answer written = delegated.callTool(ALICE, PASSWORD, WRITE_DOCUMENT,
            Map.of(REFERENCE, "Shared.Written", "content", "Written on behalf of Alice.", "comment", "First draft"));
        assertFalse(written.isToolError(), written.body());
        // The history shows Alice; the AI user is the author whose rights the scripts of the page run with.
        assertEquals("xwiki:XWiki.Alice|XWiki.MCPAgent|XWiki.MCPAgent|[AI] First draft", setup.executeWikiPlain(
            "{{velocity}}#set ($written = $xwiki.getDocument('Shared.Written'))"
            + "$written.getRevisionInfo($written.version).author|$written.author|$written.contentAuthor"
            + "|$written.comment{{/velocity}}", Syntax.XWIKI_2_1).trim());

        // A script needs a tool with script, and script right of both, which neither Alice nor the AI user has here.
        Map<String, Object> script = Map.of(REFERENCE, "Shared.Scripted", "content", "{{velocity}}1{{/velocity}}");
        assertThat(delegated.callTool(ALICE, PASSWORD, WRITE_DOCUMENT, script).toolText(),
            containsString(NEEDS_WITH_SCRIPT));
        assertThat(delegated.callTool(ALICE, PASSWORD, WRITE_DOCUMENT_WITH_SCRIPT, script).toolText(),
            containsString("which the AI user or you do not have"));

        // Alice may edit there, the AI user may not.
        MCPClient.Answer refused = delegated.callTool(ALICE, PASSWORD, WRITE_DOCUMENT,
            Map.of(REFERENCE, "AliceOnly.New", "content", "Must not be saved."));
        assertTrue(refused.isToolError(), refused.body());
        assertFalse(setup.rest().exists(page("AliceOnly.New")));

        // The AI user may edit there, Bob may not.
        refused = delegated.callTool(BOB, PASSWORD, WRITE_DOCUMENT,
            Map.of(REFERENCE, "Shared.ByBob", "content", "Must not be saved."));
        assertTrue(refused.isToolError(), refused.body());
        assertFalse(setup.rest().exists(page("Shared.ByBob")));
    }

    @Test
    @Order(9)
    void theCallerRulesSeeTheRightsOfTheCaller(TestUtils setup) throws Exception
    {
        // An administrator who saves the MCP configuration: the caller checks run before the switch to the AI user.
        setup.loginAsSuperAdmin();
        setup.createUser(CAROL, PASSWORD, null);
        setup.setGlobalRights(null, "XWiki." + CAROL, "admin", true);
        setup.login(CAROL, PASSWORD);
        MCPAdministrationSectionPage.gotoPage().setRefuseAdministrators(true).clickSave();

        MCPClient.Answer administrator = delegated.listTools(CAROL, PASSWORD);
        assertEquals(403, administrator.status(), administrator.body());
        assertEquals("The MCP server of this wiki refuses users with administration right on the wiki. Connect "
            + "with an account without administration right.", administrator.body());

        MCPAdministrationSectionPage.gotoPage().setRefuseAdministrators(false).clickSave();
        assertEquals(200, delegated.listTools(CAROL, PASSWORD).status());
        setup.loginAsSuperAdmin();
    }

    @Test
    @Order(10)
    void theContentOfEarlierRevisionsIsRefusedByDefault() throws Exception
    {
        Map<String, Object> earlier = Map.of(REFERENCE, SHARED_PAGE, "version", "1.1");

        assertThat(delegated.callTool(ALICE, PASSWORD, GET_HISTORY, earlier).toolText(),
            containsString("The content of earlier revisions is not available through this endpoint"));
        // The list of revisions, with their comments, is.
        MCPClient.Answer revisions = delegated.callTool(ALICE, PASSWORD, GET_HISTORY, Map.of(REFERENCE, SHARED_PAGE));
        assertFalse(revisions.isToolError(), revisions.body());
        assertThat(revisions.toolText(), containsString("1.1"));
    }

    @Test
    @Order(11)
    void pagesWithScriptsAreChangedOnlyThroughTheToolsWithScript(TestUtils setup) throws Exception
    {
        setup.loginAsSuperAdmin();
        setup.setRightsOnSpace(new SpaceReference("Scripts", new WikiReference(WIKI)), "XWiki.MCPAgentGroup",
            "XWiki." + ALICE, "view,edit,script", true);
        // Writing an object needs the view right on its class for both; an allow rule there closes it to all others.
        setup.setRights(new DocumentReference(WIKI, "XWiki", "XWikiComments"), "XWiki.MCPAgentGroup",
            "XWiki." + ALICE, "view", true);
        // Saved by superadmin, who has script right.
        String scriptContent = "Before.\n\n{{velocity}}1{{/velocity}}";
        setup.rest().savePage(page(SCRIPT_PAGE), scriptContent, "Scripts");
        setup.rest().savePage(page(PLAIN_PAGE), "Plain text.", "Plain");
        MCPAdministrationSectionPage.gotoPage().setToolEnabled(EDIT_DOCUMENT, true)
            .setToolEnabled(EDIT_DOCUMENT_WITH_SCRIPT, true).setToolEnabled(WRITE_OBJECT, true)
            .setToolEnabled(WRITE_OBJECT_WITH_SCRIPT, true).clickSave();

        // The normal tools change no script page, and add no script to a page or as a new page.
        Map<String, Object> edit = Map.of(REFERENCE, SCRIPT_PAGE,
            "edits", List.of(Map.of("old_string", "Before.", "new_string", "After.")));
        assertThat(delegated.callTool(ALICE, PASSWORD, EDIT_DOCUMENT, edit).toolText(),
            containsString(NEEDS_WITH_SCRIPT));
        assertEquals(scriptContent, content(setup, page(SCRIPT_PAGE)));
        Map<String, Object> addScript = Map.of(REFERENCE, PLAIN_PAGE,
            "edits", List.of(Map.of("old_string", "Plain text.", "new_string", "{{velocity}}1{{/velocity}}")));
        assertThat(delegated.callTool(ALICE, PASSWORD, EDIT_DOCUMENT, addScript).toolText(),
            containsString(NEEDS_WITH_SCRIPT));
        assertEquals("Plain text.", content(setup, page(PLAIN_PAGE)));
        assertThat(delegated.callTool(ALICE, PASSWORD, WRITE_DOCUMENT,
            Map.of(REFERENCE, "Scripts.New", "content", "{{velocity}}1{{/velocity}}")).toolText(),
            containsString(NEEDS_WITH_SCRIPT));
        assertFalse(setup.rest().exists(page("Scripts.New")));

        // A comment leaves the content and its author as they are, so it needs no tool with script.
        String version = setup.executeWikiPlain("{{velocity}}$xwiki.getDocument('" + SCRIPT_PAGE
            + "').version{{/velocity}}", Syntax.XWIKI_2_1).trim();
        MCPClient.Answer commented = delegated.callTool(ALICE, PASSWORD, WRITE_OBJECT, Map.of(REFERENCE,
            SCRIPT_PAGE, "class", "XWiki.XWikiComments", "fields", Map.of("comment", "Noted."), "base_version",
            version));
        assertFalse(commented.isToolError(), commented.body());
        assertEquals("XWiki.superadmin|1", setup.executeWikiPlain("{{velocity}}#set ($page = $xwiki.getDocument('"
            + SCRIPT_PAGE + "'))$page.contentAuthor|$page.getObjects('XWiki.XWikiComments').size(){{/velocity}}",
            Syntax.XWIKI_2_1).trim());

        // The tool with script changes the Velocity page, where both have script right.
        MCPClient.Answer edited = delegated.callTool(ALICE, PASSWORD, EDIT_DOCUMENT_WITH_SCRIPT, edit);
        assertFalse(edited.isToolError(), edited.body());
        assertEquals("After.\n\n{{velocity}}1{{/velocity}}", content(setup, page(SCRIPT_PAGE)));
        // The AI user is the author whose script right the script runs with now.
        assertEquals("XWiki.MCPAgent", setup.executeWikiPlain("{{velocity}}$xwiki.getDocument('" + SCRIPT_PAGE
            + "').contentAuthor{{/velocity}}", Syntax.XWIKI_2_1).trim());
    }

    @Test
    @Order(12)
    void deletingNeedsTheDeleteRightOfTheAIUserAndOfTheCaller(TestUtils setup) throws Exception
    {
        setup.loginAsSuperAdmin();
        WikiReference wiki = new WikiReference(WIKI);
        SpaceReference agentDeletes = new SpaceReference("AgentDeletes", wiki);
        SpaceReference aliceDeletes = new SpaceReference("AliceDeletes", wiki);
        for (SpaceReference space : List.of(agentDeletes, aliceDeletes)) {
            setup.setRightsOnSpace(space, "XWiki.MCPAgentGroup", "XWiki." + ALICE, "view,edit", true);
        }
        setup.setRightsOnSpace(agentDeletes, "XWiki.MCPAgentGroup", "", "delete", true);
        setup.setRightsOnSpace(aliceDeletes, "", "XWiki." + ALICE, "delete", true);
        setup.rest().savePage(page("AgentDeletes.Page"), "To be deleted.", "Deletable");
        setup.rest().savePage(page("AliceDeletes.Page"), "To be deleted.", "Deletable");
        MCPAdministrationSectionPage.gotoPage().setToolEnabled(DELETE_DOCUMENT, true).clickSave();

        // The AI user may delete there, Alice may not; and the other way round.
        for (String reference : List.of("AgentDeletes.Page", "AliceDeletes.Page")) {
            assertThat(delete(setup, reference).toolText(), containsString("You do not have permission to delete"));
            assertTrue(setup.rest().exists(page(reference)));
        }

        setup.setRightsOnSpace(agentDeletes, "", "XWiki." + ALICE, "delete", true);
        MCPClient.Answer deleted = delete(setup, "AgentDeletes.Page");
        assertFalse(deleted.isToolError(), deleted.body());
        assertFalse(setup.rest().exists(page("AgentDeletes.Page")));
    }

    private static MCPClient.Answer delete(TestUtils setup, String reference) throws Exception
    {
        String version = setup.executeWikiPlain("{{velocity}}$xwiki.getDocument('" + reference
            + "').version{{/velocity}}", Syntax.XWIKI_2_1).trim();
        return delegated.callTool(ALICE, PASSWORD, DELETE_DOCUMENT, Map.of(REFERENCE, reference, "base_version",
            version));
    }
}
