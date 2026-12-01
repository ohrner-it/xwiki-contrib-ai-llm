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
package org.xwiki.contrib.llm.mcp.internal.server;

import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.mcp.internal.server.MCPServerConfiguration.CallerRules;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

/**
 * Tests how {@link MCPServerConfiguration} reads the caller rules from configuration pages stored in the in-memory
 * document store of the oldcore fixture.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
class MCPServerConfigurationCallerRulesTest
{
    private static final String WIKI = "xwiki";

    private static final DocumentReference CONFIG_REFERENCE =
        new DocumentReference(WIKI, List.of("AI", "MCP", "Code"), "MCPServerConfig");

    private static final DocumentReference CLASS_REFERENCE =
        new DocumentReference(WIKI, List.of("AI", "MCP", "Code"), "MCPServerConfigClass");

    private static final DocumentReference ADMIN = new DocumentReference(WIKI, "XWiki", "Admin");

    private static final String REFUSED_GROUPS = "refusedGroups";

    private static final String REFUSE_ADMINS = "refuseAdmins";

    private static final String PROJECT_GROUP = "XWiki.ProjectGroup";

    private static final CallerRules NO_RULES = new CallerRules(List.of(), List.of(), false);

    @InjectMockComponents
    private MCPServerConfiguration configuration;

    @MockComponent
    private MCPConfigPageAuthorship authorship;

    @MockComponent
    private MCPConfigPageTemplate template;

    private MockitoOldcore oldcore;

    private XWikiContext context;

    @BeforeEach
    void setUp(MockitoOldcore mockitoOldcore)
    {
        this.oldcore = mockitoOldcore;
        this.context = mockitoOldcore.getXWikiContext();
        when(this.authorship.authorOf(any())).thenReturn(ADMIN);
        when(this.authorship.isTrusted(ADMIN, WIKI)).thenReturn(true);
    }

    private void saveConfigObject(Consumer<BaseObject> values) throws XWikiException
    {
        XWikiDocument page = new XWikiDocument(CONFIG_REFERENCE);
        values.accept(page.newXObject(CLASS_REFERENCE, this.context));
        this.oldcore.getSpyXWiki().saveDocument(page, this.context);
    }

    @Test
    void getCallerRulesReadsTheStoredGroupsAndTheAdministratorFlag() throws Exception
    {
        saveConfigObject(object -> {
            // A list of groups is stored comma separated, the way the group picker submits it...
            // ... and a list typed by hand in the object editor may have spaces after the commas.
            object.setLargeStringValue("allowedGroups", "XWiki.PilotGroup, xwiki:XWiki.Trained Users");
            object.setLargeStringValue(REFUSED_GROUPS, PROJECT_GROUP);
            object.setIntValue(REFUSE_ADMINS, 1);
        });

        assertEquals(new CallerRules(List.of("XWiki.PilotGroup", "xwiki:XWiki.Trained Users"),
            List.of(PROJECT_GROUP), true), this.configuration.getCallerRules(WIKI));
    }

    @Test
    void getCallerRulesImposesNoRuleWithoutConfigurationPage()
    {
        assertEquals(NO_RULES, this.configuration.getCallerRules(WIKI));
    }

    @Test
    void getCallerRulesImposesNoRuleForUnsetFields() throws Exception
    {
        saveConfigObject(object -> { });

        assertEquals(NO_RULES, this.configuration.getCallerRules(WIKI));
    }

    @Test
    void getCallerRulesKeepsAdministratorsWhenTheFlagIsOff() throws Exception
    {
        saveConfigObject(object -> object.setIntValue(REFUSE_ADMINS, 0));

        assertEquals(NO_RULES, this.configuration.getCallerRules(WIKI));
    }

    @Test
    void getCallerRulesReadsNoRuleFromAnUntrustedPage() throws Exception
    {
        saveConfigObject(object -> object.setLargeStringValue(REFUSED_GROUPS, PROJECT_GROUP));
        when(this.authorship.isTrusted(ADMIN, WIKI)).thenReturn(false);

        assertEquals(NO_RULES, this.configuration.getCallerRules(WIKI));
    }

    @Test
    void getCallerRulesFailsWhenThePageCannotBeRead() throws Exception
    {
        XWikiException failure = new XWikiException();
        doThrow(failure).when(this.oldcore.getSpyXWiki()).getDocument(eq(CONFIG_REFERENCE), any(XWikiContext.class));

        IllegalStateException exception =
            assertThrows(IllegalStateException.class, () -> this.configuration.getCallerRules(WIKI));
        assertEquals("Could not read the MCP caller rules configuration for wiki [xwiki]", exception.getMessage());
        assertInstanceOf(XWikiException.class, exception.getCause());
    }
}
