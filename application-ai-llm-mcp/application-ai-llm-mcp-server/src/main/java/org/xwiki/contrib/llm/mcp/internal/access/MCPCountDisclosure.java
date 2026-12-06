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

import javax.inject.Inject;
import javax.inject.Singleton;

import org.xwiki.bridge.DocumentAccessBridge;
import org.xwiki.component.annotation.Component;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationContext;

/**
 * Decides whether a tool may report counts taken before the rights check, such as Solr's match count or the number
 * of objects of a class. Such a count tells the caller how much matching content exists that they cannot view. It
 * is withheld from unauthenticated (guest) callers, and from delegated requests, whose answers reach a service
 * outside the wiki.
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component(roles = MCPCountDisclosure.class)
@Singleton
public class MCPCountDisclosure
{
    @Inject
    private DocumentAccessBridge documentAccessBridge;

    @Inject
    private DelegationContext delegationContext;

    /**
     * @return whether counts taken before the rights check are withheld from the current caller
     */
    public boolean isWithheld()
    {
        return this.documentAccessBridge.getCurrentUserReference() == null
            || this.delegationContext.isDelegatedRequest();
    }
}
