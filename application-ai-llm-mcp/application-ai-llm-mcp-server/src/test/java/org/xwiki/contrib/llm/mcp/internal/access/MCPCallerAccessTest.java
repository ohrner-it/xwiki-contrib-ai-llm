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
package org.xwiki.contrib.llm.mcp.internal.access;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xwiki.contrib.llm.mcp.internal.access.MCPCallerAccess.Refusal;
import org.xwiki.contrib.llm.mcp.internal.server.MCPServerConfiguration;
import org.xwiki.contrib.llm.mcp.internal.server.MCPServerConfiguration.CallerRules;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.Right;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.user.group.GroupException;
import org.xwiki.user.group.GroupManager;
import org.xwiki.wiki.descriptor.WikiDescriptorManager;
import org.xwiki.wiki.manager.WikiManagerException;

import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link MCPCallerAccess}.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
class MCPCallerAccessTest
{
    private static final String MAIN_WIKI = "xwiki";

    private static final String SUB_WIKI = "sub";

    private static final DocumentReference USER = new DocumentReference(MAIN_WIKI, "XWiki", "Alice");

    private static final DocumentReference PROJECT_GROUP = new DocumentReference(SUB_WIKI, "XWiki", "ProjectGroup");

    private static final DocumentReference PILOT_GROUP = new DocumentReference(MAIN_WIKI, "XWiki", "PilotGroup");

    private static final DocumentReference OTHER_GROUP = new DocumentReference(SUB_WIKI, "XWiki", "OtherGroup");

    private static final List<String> NONE = List.of();

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.INFO);

    @InjectMockComponents
    private MCPCallerAccess callerAccess;

    @MockComponent
    private MCPServerConfiguration configuration;

    @MockComponent
    private GroupManager groupManager;

    @MockComponent
    private AuthorizationManager authorizationManager;

    @MockComponent
    private WikiDescriptorManager wikiDescriptorManager;

    @BeforeEach
    void setUp() throws Exception
    {
        // The user is a member of the project group of the subwiki and, through it, of the pilot group of the
        // main wiki; groups are looked up in the user's wiki and in the wiki of the endpoint.
        when(this.groupManager.getGroups(eq(USER), eq(Set.of(MAIN_WIKI, SUB_WIKI)), eq(true)))
            .thenReturn(List.of(PROJECT_GROUP, PILOT_GROUP));
    }

    private void rules(List<String> allowedGroups, List<String> refusedGroups, boolean refuseAdmins)
    {
        when(this.configuration.getCallerRules(SUB_WIKI))
            .thenReturn(new CallerRules(allowedGroups, refusedGroups, refuseAdmins));
    }

    @Test
    void refusalMessagesTellTheCallerWhatToDo()
    {
        assertEquals("The MCP server of this wiki refuses users with administration right on the wiki. Connect "
            + "with an account without administration right.", Refusal.ADMINISTRATOR.getCallerMessage());
        assertEquals("The MCP server of this wiki does not serve this account. Ask the wiki administrator for "
            + "access.", Refusal.GROUP.getCallerMessage());
        assertEquals("The MCP server of this wiki could not check whether this account may use it. Try again, and "
            + "report it to the wiki administrator if it persists.", Refusal.UNVERIFIED.getCallerMessage());
    }

    @Test
    void checkAllowsEveryUserWithoutRules()
    {
        rules(NONE, NONE, false);

        assertEquals(Optional.empty(), this.callerAccess.check(SUB_WIKI, USER));
    }

    @Test
    void checkRefusesAnAdministratorWhenAdministratorsAreRefused()
    {
        rules(NONE, NONE, true);
        when(this.authorizationManager.hasAccess(Right.ADMIN, USER, new WikiReference(SUB_WIKI))).thenReturn(true);

        assertEquals(Optional.of(Refusal.ADMINISTRATOR), this.callerAccess.check(SUB_WIKI, USER));
        assertEquals("The MCP request of user [xwiki:XWiki.Alice] on wiki [sub] is refused: the user has "
            + "administration right on the wiki [sub]", this.logCapture.getMessage(0));
    }

    @Test
    void checkAllowsAUserWithoutAdministrationRightWhenAdministratorsAreRefused()
    {
        rules(NONE, NONE, true);

        assertEquals(Optional.empty(), this.callerAccess.check(SUB_WIKI, USER));
    }

    @Test
    void checkRefusesAnAdministratorOfAWikiTheEndpointReaches() throws Exception
    {
        // With cross-wiki reach, the endpoint's tools act on every wiki of the farm.
        rules(NONE, NONE, true);
        when(this.configuration.isCrossWikiReachAllowed(SUB_WIKI)).thenReturn(true);
        when(this.wikiDescriptorManager.getAllIds()).thenReturn(List.of(MAIN_WIKI, SUB_WIKI));
        when(this.authorizationManager.hasAccess(Right.ADMIN, USER, new WikiReference(MAIN_WIKI))).thenReturn(true);

        assertEquals(Optional.of(Refusal.ADMINISTRATOR), this.callerAccess.check(SUB_WIKI, USER));
        assertEquals("The MCP request of user [xwiki:XWiki.Alice] on wiki [sub] is refused: the user has "
            + "administration right on the wiki [xwiki]", this.logCapture.getMessage(0));
    }

    @Test
    void checkAllowsAnAdministratorOfAWikiTheEndpointDoesNotReach() throws Exception
    {
        rules(NONE, NONE, true);
        when(this.wikiDescriptorManager.getAllIds()).thenReturn(List.of(MAIN_WIKI, SUB_WIKI));
        when(this.authorizationManager.hasAccess(Right.ADMIN, USER, new WikiReference(MAIN_WIKI))).thenReturn(true);

        assertEquals(Optional.empty(), this.callerAccess.check(SUB_WIKI, USER));
    }

    @Test
    void checkRefusesWhenTheReachedWikisCannotBeListed() throws Exception
    {
        rules(NONE, NONE, true);
        when(this.configuration.isCrossWikiReachAllowed(SUB_WIKI)).thenReturn(true);
        when(this.wikiDescriptorManager.getAllIds()).thenThrow(new WikiManagerException("no descriptors"));

        assertEquals(Optional.of(Refusal.UNVERIFIED), this.callerAccess.check(SUB_WIKI, USER));
        assertEquals("The MCP request of user [xwiki:XWiki.Alice] on wiki [sub] is refused: its access rules could "
            + "not be checked: [WikiManagerException: no descriptors]", this.logCapture.getMessage(0));
    }

    @Test
    void checkAllowsAnAdministratorWhenAdministratorsAreNotRefused()
    {
        rules(NONE, NONE, false);
        when(this.authorizationManager.hasAccess(Right.ADMIN, USER, new WikiReference(SUB_WIKI))).thenReturn(true);

        assertEquals(Optional.empty(), this.callerAccess.check(SUB_WIKI, USER));
    }

    @Test
    void checkRefusesAMemberOfARefusedGroupStoredWithoutWiki()
    {
        // A group of the endpoint's wiki is stored without its wiki.
        rules(NONE, List.of("XWiki.OtherGroup", "XWiki.ProjectGroup"), false);

        assertEquals(Optional.of(Refusal.GROUP), this.callerAccess.check(SUB_WIKI, USER));
        assertEquals("The MCP request of user [xwiki:XWiki.Alice] on wiki [sub] is refused: the user is a member "
            + "of the refused group [sub:XWiki.ProjectGroup]", this.logCapture.getMessage(0));
    }

    @Test
    void checkRefusesAMemberOfARefusedGroupEvenWhenTheUserIsInAnAllowedGroup()
    {
        rules(List.of("xwiki:XWiki.PilotGroup"), List.of("XWiki.ProjectGroup"), false);

        assertEquals(Optional.of(Refusal.GROUP), this.callerAccess.check(SUB_WIKI, USER));
        assertEquals("The MCP request of user [xwiki:XWiki.Alice] on wiki [sub] is refused: the user is a member "
            + "of the refused group [sub:XWiki.ProjectGroup]", this.logCapture.getMessage(0));
    }

    @Test
    void checkAllowsAMemberOfAnAllowedGroupOfAnotherWiki()
    {
        rules(List.of("XWiki.OtherGroup", "xwiki:XWiki.PilotGroup"), NONE, false);

        assertEquals(Optional.empty(), this.callerAccess.check(SUB_WIKI, USER));
    }

    @Test
    void checkRefusesAUserOutsideTheAllowedGroups()
    {
        // A group of the same name in the endpoint's wiki is another group.
        rules(List.of("XWiki.OtherGroup", "XWiki.PilotGroup"), NONE, false);

        assertEquals(Optional.of(Refusal.GROUP), this.callerAccess.check(SUB_WIKI, USER));
        assertEquals("The MCP request of user [xwiki:XWiki.Alice] on wiki [sub] is refused: the user is a member "
            + "of none of the allowed groups", this.logCapture.getMessage(0));
    }

    @Test
    void checkRefusesAMemberOfARefusedGroupOfTheUsersOwnWiki() throws Exception
    {
        // The endpoint is on the wiki of the user: the groups are looked up in that one wiki.
        when(this.configuration.getCallerRules(MAIN_WIKI))
            .thenReturn(new CallerRules(NONE, List.of("XWiki.PilotGroup"), false));
        when(this.groupManager.getGroups(USER, Set.of(MAIN_WIKI), true)).thenReturn(List.of(PILOT_GROUP));

        assertEquals(Optional.of(Refusal.GROUP), this.callerAccess.check(MAIN_WIKI, USER));
        assertEquals("The MCP request of user [xwiki:XWiki.Alice] on wiki [xwiki] is refused: the user is a member "
            + "of the refused group [xwiki:XWiki.PilotGroup]", this.logCapture.getMessage(0));
    }

    @Test
    void checkAllowsAUserOutsideTheRefusedGroups()
    {
        rules(NONE, List.of("XWiki.OtherGroup"), false);

        assertEquals(Optional.empty(), this.callerAccess.check(SUB_WIKI, USER));
    }

    @Test
    void checkRefusesWhenTheRulesCannotBeRead()
    {
        when(this.configuration.getCallerRules(SUB_WIKI)).thenThrow(new IllegalStateException("store down"));

        assertEquals(Optional.of(Refusal.UNVERIFIED), this.callerAccess.check(SUB_WIKI, USER));
        assertEquals("The MCP request of user [xwiki:XWiki.Alice] on wiki [sub] is refused: its access rules could "
            + "not be checked: [IllegalStateException: store down]", this.logCapture.getMessage(0));
    }

    @Test
    void checkRefusesWhenTheGroupsOfTheUserCannotBeRead() throws Exception
    {
        rules(NONE, List.of("XWiki.OtherGroup"), false);
        when(this.groupManager.getGroups(eq(USER), any(), eq(true))).thenThrow(new GroupException("cache broken"));

        assertEquals(Optional.of(Refusal.UNVERIFIED), this.callerAccess.check(SUB_WIKI, USER));
        assertEquals("The MCP request of user [xwiki:XWiki.Alice] on wiki [sub] is refused: its access rules could "
            + "not be checked: [GroupException: cache broken]", this.logCapture.getMessage(0));
    }
}
