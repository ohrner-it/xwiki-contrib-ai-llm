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

import org.xwiki.model.reference.DocumentReference;

/**
 * The user on whose behalf the AI user acts in a delegated MCP request. XWiki represents the guest user by a
 * {@code null} reference, so the guest principal is a principal without user: a request with a guest principal is
 * told apart from a request without principal by the presence of this object.
 *
 * @param user the user, or {@code null} for the guest user
 * @version $Id$
 * @since 1.0.2
 */
public record DelegationPrincipal(DocumentReference user)
{
    /**
     * @return the principal of an unauthenticated request
     */
    public static DelegationPrincipal guest()
    {
        return new DelegationPrincipal(null);
    }

    /**
     * @return whether the principal is the guest user
     */
    public boolean isGuest()
    {
        return this.user == null;
    }
}
