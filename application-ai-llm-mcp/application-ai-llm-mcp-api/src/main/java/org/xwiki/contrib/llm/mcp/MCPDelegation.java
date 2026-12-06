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
package org.xwiki.contrib.llm.mcp;

import java.util.Optional;

import org.xwiki.component.annotation.Role;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.stability.Unstable;

/**
 * Tells tools about delegated access: whether the current MCP request is a delegated one, which runs as a dedicated
 * AI user on behalf of the calling user (the principal). XWiki's rights checks of a delegated request already need
 * the right of both; a tool needs this only for access decisions XWiki's rights do not cover, such as group based
 * access to its own data, which it then also checks for the principal.
 *
 * @version $Id$
 * @since 1.0.2
 */
@Role
@Unstable
public interface MCPDelegation
{
    /**
     * @return whether the current request is a delegated request
     */
    boolean isDelegatedRequest();

    /**
     * @return the principal of the current delegated request, empty for the guest user and outside a delegated
     *     request
     */
    Optional<DocumentReference> getPrincipalUser();

    /**
     * Tells whether a delegated request may reach a collection of the semantic search whose documents are not
     * authorized through page rights: only when the delegation configuration lists it.
     *
     * @param collectionId the id of the collection
     * @return {@code true} outside a delegated request, and in a delegated request when the collection is listed
     */
    boolean isUnprotectedCollectionAllowed(String collectionId);
}
