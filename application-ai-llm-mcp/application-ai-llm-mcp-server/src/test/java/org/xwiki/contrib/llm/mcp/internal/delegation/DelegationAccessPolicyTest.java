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
package org.xwiki.contrib.llm.mcp.internal.delegation;

import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationAccessPolicy.Decision;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationAccessPolicy.Verdict;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationConfiguration.RenderingMode;
import org.xwiki.contrib.llm.mcp.internal.server.MCPCallContext;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.security.authorization.Right;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link DelegationAccessPolicy}.
 *
 * @version $Id$
 */
@ComponentTest
class DelegationAccessPolicyTest
{
    private static final DocumentReference AGENT = new DocumentReference("xwiki", "XWiki", "MCPAgent");

    private static final DocumentReference ALICE = new DocumentReference("xwiki", "XWiki", "Alice");

    private static final DocumentReference AUTHOR = new DocumentReference("xwiki", "XWiki", "Author");

    private static final DelegationPrincipal ON_BEHALF_OF_ALICE = new DelegationPrincipal(ALICE);

    private static final Decision PASS = new Decision(Verdict.PASS, null, null);

    private static final Decision DENY = new Decision(Verdict.DENY, null, null);

    /**
     * The checked user's right is needed by Alice as well.
     */
    private static final Decision WITH_ALICE = new Decision(Verdict.INTERSECT, ON_BEHALF_OF_ALICE, null);

    /**
     * The checked user's right is needed by the AI user and by Alice as well.
     */
    private static final Decision WITH_AGENT_AND_ALICE = new Decision(Verdict.INTERSECT, ON_BEHALF_OF_ALICE, AGENT);

    @InjectMockComponents
    private DelegationAccessPolicy policy;

    @MockComponent
    private DelegationConfiguration configuration;

    @MockComponent
    private DelegationContext context;

    @MockComponent
    private MCPCallContext callContext;

    @BeforeEach
    void setUp()
    {
        when(this.configuration.getAgentUser()).thenReturn(AGENT);
        when(this.configuration.getRenderingMode()).thenReturn(RenderingMode.STRICT);
        when(this.context.getPrincipal()).thenReturn(Optional.empty());
    }

    private void delegatedRequest(DelegationPrincipal principal)
    {
        when(this.context.getCurrentUser()).thenReturn(AGENT);
        when(this.context.getPrincipal()).thenReturn(Optional.of(principal));
    }

    @Test
    void everyCheckIsLeftToXWikiWithoutDelegation()
    {
        when(this.configuration.getAgentUser()).thenReturn(null);
        when(this.context.getCurrentUser()).thenReturn(AGENT);

        assertEquals(PASS, this.policy.decide(Right.PROGRAM, AGENT));
    }

    @Test
    void aRunningProbeCountsAndRefusesEveryCheck()
    {
        DelegationSelfTestProbe probe = new DelegationSelfTestProbe();
        when(this.context.getProbe()).thenReturn(probe);

        assertEquals(DENY, this.policy.decide(Right.VIEW, ALICE));
        assertEquals(DENY, this.policy.decide(Right.VIEW, null));
        assertEquals(2, probe.getChecks());
    }

    static Stream<Right> administrationAndProgramming()
    {
        return Stream.of(Right.ADMIN, Right.PROGRAM);
    }

    @ParameterizedTest
    @MethodSource("administrationAndProgramming")
    void theAgentUserNeverHasAdministrationOrProgrammingRightEvenOutsideADelegatedRequest(Right right)
    {
        when(this.context.getCurrentUser()).thenReturn(ALICE);

        assertEquals(DENY, this.policy.decide(right, AGENT));
    }

    @Test
    void theAgentUserWithoutPrincipalIsRefusedEverythingForEveryUser()
    {
        when(this.context.getCurrentUser()).thenReturn(AGENT);

        assertEquals(DENY, this.policy.decide(Right.VIEW, AGENT));
        assertEquals(DENY, this.policy.decide(Right.VIEW, AUTHOR));
        assertEquals(DENY, this.policy.decide(Right.VIEW, null));
    }

    @Test
    void theAgentUsersOwnRightsAreIntersectedWithThePrincipalsInADelegatedRequest()
    {
        delegatedRequest(ON_BEHALF_OF_ALICE);

        assertEquals(WITH_ALICE, this.policy.decide(Right.VIEW, AGENT));
        assertEquals(WITH_ALICE, this.policy.decide(Right.EDIT, AGENT));
    }

    @Test
    void theGuestPrincipalIsIntersectedLikeAUser()
    {
        delegatedRequest(DelegationPrincipal.guest());

        assertEquals(new Decision(Verdict.INTERSECT, DelegationPrincipal.guest(), null),
            this.policy.decide(Right.VIEW, AGENT));
    }

    static Stream<Right> accessRights()
    {
        return Stream.of(Right.VIEW, Right.EDIT, Right.COMMENT, Right.DELETE);
    }

    @ParameterizedTest
    @MethodSource("accessRights")
    void theAccessRightsOfOtherUsersAreCappedByTheAIUserAndThePrincipalInADelegatedRequest(Right right)
    {
        delegatedRequest(ON_BEHALF_OF_ALICE);

        // Such as the view right of a script's author, with which it reads another page.
        assertEquals(WITH_AGENT_AND_ALICE, this.policy.decide(right, AUTHOR));
    }

    @Test
    void theRightsOfThePrincipalAreCappedByTheAIUserInADelegatedRequest()
    {
        delegatedRequest(ON_BEHALF_OF_ALICE);

        assertEquals(WITH_AGENT_AND_ALICE, this.policy.decide(Right.VIEW, ALICE));
    }

    @Test
    void theRightsOfTheGuestUserAreCappedInADelegatedRequest()
    {
        delegatedRequest(ON_BEHALF_OF_ALICE);

        assertEquals(WITH_AGENT_AND_ALICE, this.policy.decide(Right.VIEW, null));
    }

    @Test
    void theAdministrationRightOfOtherUsersIsLeftToXWikiInADelegatedRequest()
    {
        delegatedRequest(ON_BEHALF_OF_ALICE);

        // Such as the trust check of the MCP configuration's author: a capability, not access to content.
        assertEquals(PASS, this.policy.decide(Right.ADMIN, AUTHOR));
    }

    @Test
    void scriptAndProgrammingRightAreRefusedToEveryAuthorInTheStrictMode()
    {
        when(this.configuration.getRenderingMode()).thenReturn(RenderingMode.STRICT);
        delegatedRequest(ON_BEHALF_OF_ALICE);

        assertEquals(DENY, this.policy.decide(Right.SCRIPT, AUTHOR));
        assertEquals(DENY, this.policy.decide(Right.PROGRAM, AUTHOR));
        assertEquals(DENY, this.policy.decide(Right.SCRIPT, AGENT));
    }

    @Test
    void theProgrammingModeLetsAuthorsUseTheirScriptRightButNotTheirProgrammingRight()
    {
        when(this.configuration.getRenderingMode()).thenReturn(RenderingMode.PROGRAMMING);
        delegatedRequest(ON_BEHALF_OF_ALICE);

        assertEquals(PASS, this.policy.decide(Right.SCRIPT, AUTHOR));
        assertEquals(WITH_ALICE, this.policy.decide(Right.SCRIPT, AGENT));
        assertEquals(DENY, this.policy.decide(Right.PROGRAM, AUTHOR));
    }

    @Test
    void aScriptWriteChecksTheScriptRightOfTheAIUserAndThePrincipalInsteadOfRefusingIt()
    {
        delegatedRequest(ON_BEHALF_OF_ALICE);
        when(this.callContext.isScriptWrite()).thenReturn(true);

        assertEquals(WITH_ALICE, this.policy.decide(Right.SCRIPT, AGENT));
        // XWiki checks the principal's script right itself for a page that enforces required rights.
        assertEquals(PASS, this.policy.decide(Right.SCRIPT, ALICE));
        // The authors of other pages stay refused theirs.
        assertEquals(DENY, this.policy.decide(Right.SCRIPT, AUTHOR));
        // Programming right stays refused.
        assertEquals(DENY, this.policy.decide(Right.PROGRAM, AGENT));
    }

    @Test
    void thePrincipalsScriptRightIsRefusedOutsideAScriptWrite()
    {
        delegatedRequest(ON_BEHALF_OF_ALICE);

        assertEquals(DENY, this.policy.decide(Right.SCRIPT, ALICE));
    }

    @Test
    void anotherCurrentUserIsLeftToXWiki()
    {
        when(this.context.getCurrentUser()).thenReturn(ALICE);

        assertEquals(PASS, this.policy.decide(Right.VIEW, ALICE));
        assertEquals(PASS, this.policy.decide(Right.VIEW, AGENT));
    }

    @Test
    void theGuestIsLeftToXWiki()
    {
        assertEquals(PASS, this.policy.decide(Right.VIEW, null));
    }
}
