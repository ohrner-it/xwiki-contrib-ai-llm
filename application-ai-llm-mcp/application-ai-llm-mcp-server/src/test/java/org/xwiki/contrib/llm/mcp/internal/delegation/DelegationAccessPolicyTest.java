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
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationAccessPolicy.Decision;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationAccessPolicy.Verdict;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationConfiguration.RenderingMode;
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

    private static final Decision PASS = new Decision(Verdict.PASS, null);

    private static final Decision DENY = new Decision(Verdict.DENY, null);

    @InjectMockComponents
    private DelegationAccessPolicy policy;

    @MockComponent
    private DelegationConfiguration configuration;

    @MockComponent
    private DelegationContext context;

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

        assertEquals(new Decision(Verdict.INTERSECT, ON_BEHALF_OF_ALICE), this.policy.decide(Right.VIEW, AGENT));
        assertEquals(new Decision(Verdict.INTERSECT, ON_BEHALF_OF_ALICE), this.policy.decide(Right.EDIT, AGENT));
    }

    @Test
    void theGuestPrincipalIsIntersectedLikeAUser()
    {
        delegatedRequest(DelegationPrincipal.guest());

        assertEquals(new Decision(Verdict.INTERSECT, DelegationPrincipal.guest()),
            this.policy.decide(Right.VIEW, AGENT));
    }

    @Test
    void checksForOtherUsersAreLeftToXWikiInADelegatedRequest()
    {
        delegatedRequest(ON_BEHALF_OF_ALICE);

        assertEquals(PASS, this.policy.decide(Right.VIEW, AUTHOR));
        assertEquals(PASS, this.policy.decide(Right.ADMIN, AUTHOR));
    }

    @ParameterizedTest
    @EnumSource(value = RenderingMode.class, names = { "STRICT", "OFF" })
    void scriptAndProgrammingRightAreRefusedToEveryAuthorUnlessTheModeIsProgramming(RenderingMode mode)
    {
        when(this.configuration.getRenderingMode()).thenReturn(mode);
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
        assertEquals(new Decision(Verdict.INTERSECT, ON_BEHALF_OF_ALICE), this.policy.decide(Right.SCRIPT, AGENT));
        assertEquals(DENY, this.policy.decide(Right.PROGRAM, AUTHOR));
    }

    @Test
    void aScriptWriteChecksTheScriptRightOfTheAIUserAndThePrincipalInsteadOfRefusingIt()
    {
        delegatedRequest(ON_BEHALF_OF_ALICE);
        when(this.context.isScriptWrite()).thenReturn(true);

        assertEquals(new Decision(Verdict.INTERSECT, ON_BEHALF_OF_ALICE), this.policy.decide(Right.SCRIPT, AGENT));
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
    void anotherCurrentUserIsRefusedTheirOwnChecksOnAnMCPEndpoint()
    {
        when(this.context.getCurrentUser()).thenReturn(ALICE);
        when(this.context.isMCPRequest()).thenReturn(true);

        assertEquals(DENY, this.policy.decide(Right.VIEW, ALICE));
        // Checks for other users, e.g. the trust check of the MCP configuration's author, still work.
        assertEquals(PASS, this.policy.decide(Right.ADMIN, AUTHOR));
    }

    @Test
    void theGuestIsRefusedTheirOwnChecksOnAnMCPEndpoint()
    {
        when(this.context.isMCPRequest()).thenReturn(true);

        assertEquals(DENY, this.policy.decide(Right.VIEW, null));
    }

    @Test
    void anotherCurrentUserIsLeftToXWikiOutsideMCPEndpoints()
    {
        when(this.context.getCurrentUser()).thenReturn(ALICE);
        when(this.context.isMCPRequest()).thenReturn(false);

        assertEquals(PASS, this.policy.decide(Right.VIEW, ALICE));
        assertEquals(PASS, this.policy.decide(Right.VIEW, AGENT));
    }
}
