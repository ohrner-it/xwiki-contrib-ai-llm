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
package org.xwiki.contrib.llm.mcp.internal.delegation.wrapper;

import java.util.Set;

import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.xwiki.component.annotation.Component;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationAccessPolicy;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationAccessPolicy.Decision;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationAuthorization;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationSelfTest;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReference;
import org.xwiki.rendering.async.AsyncContext;
import org.xwiki.security.authorization.AccessDeniedException;
import org.xwiki.security.authorization.AuthorizationException;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.DefaultAuthorizationManager;
import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RightDescription;
import org.xwiki.security.authorization.UnableToRegisterRightException;

/**
 * The authorization manager of XWiki, extended by delegated MCP access: every rights check is answered as
 * {@link DelegationAccessPolicy} decides. It replaces XWiki's own authorization manager through the highest component
 * priority (0, before any other implementation XWiki or its test framework registers), so it applies to every rights
 * API of XWiki, which all end up in the authorization manager. That only
 * holds when the extension is installed on the farm (root namespace) and XWiki was restarted afterwards; the
 * self-test ({@link DelegationSelfTest}) checks it.
 *
 * <p>The authorization manager XWiki registers itself is an internal subclass of {@link DefaultAuthorizationManager}
 * that reports each check to the asynchronous rendering ({@link AsyncContext#useRight}); this class does the same.
 * Every method of {@link AuthorizationManager} is overridden here, so that a method added to the interface later
 * is noticed by the self-test rather than inherited unchecked.</p>
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component
@Singleton
public class DelegationAuthorizationManager extends DefaultAuthorizationManager implements DelegationAuthorization
{
    // A provider, as the policy's dependencies may need the authorization manager while being created.
    @Inject
    private Provider<DelegationAccessPolicy> policyProvider;

    // Cached, as every rights check of the farm goes through this class.
    private volatile DelegationAccessPolicy policy;

    @Inject
    private AsyncContext asyncContext;

    @Override
    public void checkAccess(Right right, DocumentReference userReference, EntityReference entityReference)
        throws AccessDeniedException
    {
        boolean allowed = false;
        try {
            Decision decision = getPolicy().decide(right, userReference);
            switch (decision.verdict()) {
                case PASS -> super.checkAccess(right, userReference, entityReference);
                case INTERSECT -> {
                    super.checkAccess(right, userReference, entityReference);
                    super.checkAccess(right, decision.principal().user(), entityReference);
                }
                default -> throw new AccessDeniedException(right, userReference, entityReference);
            }
            allowed = true;
        } finally {
            this.asyncContext.useRight(right, userReference, entityReference, allowed);
        }
    }

    @Override
    public boolean hasAccess(Right right, DocumentReference userReference, EntityReference entityReference)
    {
        boolean allowed = false;
        try {
            Decision decision = getPolicy().decide(right, userReference);
            allowed = switch (decision.verdict()) {
                case PASS -> super.hasAccess(right, userReference, entityReference);
                case INTERSECT -> super.hasAccess(right, userReference, entityReference)
                    && super.hasAccess(right, decision.principal().user(), entityReference);
                default -> false;
            };
            return allowed;
        } finally {
            this.asyncContext.useRight(right, userReference, entityReference, allowed);
        }
    }

    @Override
    public boolean hasAccessWithoutDelegation(Right right, DocumentReference user, EntityReference entity)
    {
        return super.hasAccess(right, user, entity);
    }

    private DelegationAccessPolicy getPolicy()
    {
        DelegationAccessPolicy current = this.policy;
        if (current == null) {
            current = this.policyProvider.get();
            this.policy = current;
        }
        return current;
    }

    @Override
    public Right register(RightDescription rightDescription) throws UnableToRegisterRightException
    {
        return super.register(rightDescription);
    }

    @Override
    public Right register(RightDescription rightDescription, Set<Right> impliedByRights)
        throws UnableToRegisterRightException
    {
        return super.register(rightDescription, impliedByRights);
    }

    @Override
    public void unregister(Right right) throws AuthorizationException
    {
        super.unregister(right);
    }

    @Override
    public boolean isSuperAdmin(DocumentReference user)
    {
        return super.isSuperAdmin(user);
    }
}
