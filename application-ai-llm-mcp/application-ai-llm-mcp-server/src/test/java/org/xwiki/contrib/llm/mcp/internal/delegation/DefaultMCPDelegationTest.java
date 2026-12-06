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
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link DefaultMCPDelegation}.
 *
 * @version $Id$
 */
@ComponentTest
class DefaultMCPDelegationTest
{
    private static final DocumentReference ALICE = new DocumentReference("xwiki", "XWiki", "Alice");

    @InjectMockComponents
    private DefaultMCPDelegation delegation;

    @MockComponent
    private DelegationContext context;

    @MockComponent
    private DelegationConfiguration configuration;

    @Test
    void outsideADelegatedRequestThereIsNoPrincipalAndNoLimit()
    {
        when(this.context.getPrincipal()).thenReturn(Optional.of(new DelegationPrincipal(ALICE)));

        assertFalse(this.delegation.isDelegatedRequest());
        assertEquals(Optional.empty(), this.delegation.getPrincipalUser());
        assertTrue(this.delegation.isUnprotectedCollectionAllowed("uploads"));
    }

    @Test
    void aDelegatedRequestNamesItsPrincipalAndReachesOnlyListedUnprotectedCollections()
    {
        when(this.context.isDelegatedRequest()).thenReturn(true);
        when(this.context.getPrincipal()).thenReturn(Optional.of(new DelegationPrincipal(ALICE)));
        when(this.configuration.getPublicCollections()).thenReturn(Set.of("handbook"));

        assertTrue(this.delegation.isDelegatedRequest());
        assertEquals(Optional.of(ALICE), this.delegation.getPrincipalUser());
        assertTrue(this.delegation.isUnprotectedCollectionAllowed("handbook"));
        assertFalse(this.delegation.isUnprotectedCollectionAllowed("uploads"));
    }

    @Test
    void theGuestPrincipalHasNoUser()
    {
        when(this.context.isDelegatedRequest()).thenReturn(true);
        when(this.context.getPrincipal()).thenReturn(Optional.of(DelegationPrincipal.guest()));

        assertEquals(Optional.empty(), this.delegation.getPrincipalUser());
    }
}
