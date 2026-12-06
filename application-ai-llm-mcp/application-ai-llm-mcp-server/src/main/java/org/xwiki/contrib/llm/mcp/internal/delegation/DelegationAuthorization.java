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
import org.xwiki.model.reference.EntityReference;
import org.xwiki.security.authorization.Right;

/**
 * The authorization manager (see {@link org.xwiki.security.authorization.AuthorizationManager}) that answers rights
 * checks as {@link DelegationAccessPolicy} decides. It is provided by the extension "MCP Server - Delegated Access";
 * the self-test of delegated access ({@link DelegationSelfTest}) recognizes it by this interface.
 *
 * @version $Id$
 * @since 1.0.2
 */
public interface DelegationAuthorization
{
    /**
     * Answers a rights check as XWiki does without delegation, from the rights objects alone: the self-test uses it
     * to check what the rights of the AI user are, which the policy would hide.
     *
     * @param right the right to check
     * @param user the user, {@code null} for the guest user
     * @param entity the entity on which to check the right
     * @return whether XWiki grants the right
     */
    boolean hasAccessWithoutDelegation(Right right, DocumentReference user, EntityReference entity);
}
