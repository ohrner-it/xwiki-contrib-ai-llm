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
package org.xwiki.contrib.llm.internal.mcp;

import java.util.ArrayList;
import java.util.List;

import javax.inject.Inject;
import javax.inject.Singleton;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.slf4j.Logger;
import org.xwiki.bridge.DocumentAccessBridge;
import org.xwiki.component.annotation.Component;
import org.xwiki.contrib.llm.Collection;
import org.xwiki.contrib.llm.CollectionManager;
import org.xwiki.contrib.llm.IndexException;
import org.xwiki.contrib.llm.internal.xwikistore.XWikiDocumentStore;
import org.xwiki.contrib.llm.mcp.MCPDelegation;
import org.xwiki.model.reference.DocumentReference;

/**
 * Limits the collections a delegated MCP request reaches (see {@link MCPDelegation}). The collection manager already
 * admits only the collections the current user, the AI user, may query; a delegated request additionally needs a
 * collection the principal may query, and either indexes wiki pages, whose view right is checked for each result
 * (for the AI user and the principal), or has the AI user in its query groups: a collection that allows guests is
 * not open to the AI user for that, as a right granted to all users does not reach it either. Outside a delegated
 * request the list is left as it is.
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component(roles = MCPDelegatedCollections.class)
@Singleton
public class MCPDelegatedCollections
{
    @Inject
    private Logger logger;

    @Inject
    private MCPDelegation delegation;

    @Inject
    private CollectionManager collectionManager;

    @Inject
    private DocumentAccessBridge documentAccessBridge;

    /**
     * @param collectionIds the ids of the collections the request asks for
     * @return the ids of those the request may reach, in the same order
     */
    public List<String> filter(List<String> collectionIds)
    {
        if (!this.delegation.isDelegatedRequest()) {
            return collectionIds;
        }
        DocumentReference principal = this.delegation.getPrincipalUser().orElse(null);
        DocumentReference agentUser = this.documentAccessBridge.getCurrentUserReference();
        List<String> reachable = new ArrayList<>();
        for (String collectionId : collectionIds) {
            try {
                Collection collection = this.collectionManager.getCollection(collectionId);
                if (collection != null && this.collectionManager.hasAccess(collection, principal)
                    && (XWikiDocumentStore.NAME.equals(collection.getDocumentStoreHint())
                        || this.collectionManager.isQueryGroupMember(collection, agentUser)))
                {
                    reachable.add(collectionId);
                }
            } catch (IndexException e) {
                this.logger.warn("Failed to check access to collection [{}] for a delegated request, excluding it: "
                    + "[{}]", collectionId, ExceptionUtils.getRootCauseMessage(e));
            }
        }
        return reachable;
    }
}
