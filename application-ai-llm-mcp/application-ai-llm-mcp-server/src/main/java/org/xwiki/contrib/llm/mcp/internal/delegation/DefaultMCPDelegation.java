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

import javax.inject.Inject;
import javax.inject.Singleton;

import org.xwiki.component.annotation.Component;
import org.xwiki.contrib.llm.mcp.MCPDelegation;
import org.xwiki.model.reference.DocumentReference;

/**
 * Default implementation of {@link MCPDelegation}, answering from {@link DelegationContext} and
 * {@link DelegationConfiguration}.
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component
@Singleton
public class DefaultMCPDelegation implements MCPDelegation
{
    @Inject
    private DelegationContext context;

    @Inject
    private DelegationConfiguration configuration;

    @Override
    public boolean isDelegatedRequest()
    {
        return this.context.isDelegatedRequest();
    }

    @Override
    public Optional<DocumentReference> getPrincipalUser()
    {
        if (!isDelegatedRequest()) {
            return Optional.empty();
        }
        return this.context.getPrincipal().map(DelegationPrincipal::user);
    }

    @Override
    public boolean isUnprotectedCollectionAllowed(String collectionId)
    {
        return !isDelegatedRequest() || this.configuration.getPublicCollections().contains(collectionId);
    }
}
