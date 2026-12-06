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

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.slf4j.Logger;
import org.xwiki.component.annotation.Component;
import org.xwiki.component.annotation.ComponentAnnotationLoader;
import org.xwiki.component.annotation.ComponentDeclaration;
import org.xwiki.component.descriptor.ComponentDescriptor;
import org.xwiki.component.manager.ComponentManager;
import org.xwiki.component.manager.ComponentRepositoryException;
import org.xwiki.component.phase.Disposable;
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
 * <p>Registering this class replaced the descriptor of XWiki's authorization manager, which the component manager does
 * not keep. When this class is unregistered without a restart (the extension is uninstalled, or the JAR extensions of
 * the farm are reloaded because one of them changed), it registers XWiki's authorization manager again, so that the
 * components loaded until the next restart find one. That needs an instance to dispose, which
 * {@link DelegationAuthorizationManagerActivator} creates as soon as the extension is loaded. The class loader of the
 * extension may already be closed when the instance is disposed (on XWiki 17.4, the instance is replaced only when the
 * extension is loaded again), so disposing it must load no class of the extension other than this one, which is loaded
 * already: no other class, nested class, lambda or enum switch (this class already has a switch-map class for its
 * rights checks).</p>
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component
@Singleton
public class DelegationAuthorizationManager extends DefaultAuthorizationManager
    implements DelegationAuthorization, Disposable
{
    private static final String DEFAULT_HINT = "default";

    private static final String UNREGISTERED =
        "The authorization manager of delegated access was unregistered without a restart";

    // A provider, as the policy's dependencies may need the authorization manager while being created.
    @Inject
    private Provider<DelegationAccessPolicy> policyProvider;

    // Cached, as every rights check of the farm goes through this class.
    private volatile DelegationAccessPolicy policy;

    @Inject
    private AsyncContext asyncContext;

    @Inject
    private ComponentManager componentManager;

    // Not named logger: XWiki injects one field per name across the class hierarchy, and the superclass has a logger.
    @Inject
    private Logger restoreLogger;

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
                    if (decision.agentUser() != null) {
                        super.checkAccess(right, decision.agentUser(), entityReference);
                    }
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
                    && super.hasAccess(right, decision.principal().user(), entityReference)
                    && (decision.agentUser() == null || super.hasAccess(right, decision.agentUser(), entityReference));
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

    // Loads no class of the extension: see the class comment.
    @Override
    public void dispose()
    {
        // Still registered: XWiki shuts down, or the instance is released and created again.
        if (this.componentManager.hasComponent(AuthorizationManager.class)) {
            return;
        }
        // Unregistered, or replaced by a new registration, which then replaces XWiki's authorization manager in turn.
        try {
            Optional<ComponentDescriptor<?>> descriptor =
                findXWikiAuthorizationManager(AuthorizationManager.class.getClassLoader());
            if (descriptor.isPresent()) {
                this.componentManager.registerComponent(descriptor.get());
                this.restoreLogger.warn(UNREGISTERED + " (the JAR extensions of the farm changed): the authorization "
                    + "manager of XWiki [{}] takes its place. Restart XWiki to complete the change.",
                    descriptor.get().getImplementation().getName());
            } else {
                this.restoreLogger.error(UNREGISTERED
                    + ", and no authorization manager of XWiki was found to take its place: restart XWiki now.");
            }
        } catch (IOException | ComponentRepositoryException | RuntimeException | LinkageError e) {
            // Not propagated: XWiki catches only an Exception from dispose(), so an Error would abort loading the
            // extension again, of which this unregistration may be part. A RuntimeException is caught too, for the
            // advice to restart.
            this.restoreLogger.error(UNREGISTERED
                + ", and the authorization manager of XWiki could not take its place: restart XWiki now.", e);
        }
    }

    /**
     * Finds the authorization manager XWiki registers itself, the way XWiki chooses it at startup: among the
     * components a class loader declares ({@code META-INF/components.txt}), the authorization manager with the default
     * hint and the highest priority, other than this class.
     *
     * @param classLoader the class loader whose component declarations to search
     * @return the descriptor of the authorization manager, empty when the class loader declares none
     * @throws IOException when the component declarations cannot be read
     */
    static Optional<ComponentDescriptor<?>> findXWikiAuthorizationManager(ClassLoader classLoader) throws IOException
    {
        ComponentAnnotationLoader loader = new ComponentAnnotationLoader();
        ComponentDescriptor<?> found = null;
        for (ComponentDeclaration declaration : loader.getDeclaredComponents(classLoader,
            ComponentAnnotationLoader.COMPONENT_LIST))
        {
            Class<?> implementation = loadOrNull(classLoader, declaration.getImplementationClassName());
            if (implementation != null && implementation != DelegationAuthorizationManager.class
                && AuthorizationManager.class.isAssignableFrom(implementation))
            {
                found = best(found, loader.getComponentsDescriptors(implementation, declaration.getPriority()));
            }
        }
        return Optional.ofNullable(found);
    }

    /**
     * @return the class, or {@code null} when it cannot be loaded: such a component is not registered either
     */
    private static Class<?> loadOrNull(ClassLoader classLoader, String className)
    {
        try {
            return classLoader.loadClass(className);
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
    }

    /**
     * @return the authorization manager with the default hint and the highest priority (the lowest value) among the
     *     current one and the given descriptors; of equal priorities, the first one found, as XWiki keeps it
     */
    private static ComponentDescriptor<?> best(ComponentDescriptor<?> current, List<ComponentDescriptor<?>> candidates)
    {
        ComponentDescriptor<?> best = current;
        for (ComponentDescriptor<?> candidate : candidates) {
            if (AuthorizationManager.class.equals(candidate.getRoleType())
                && DEFAULT_HINT.equals(candidate.getRoleHint())
                && (best == null || candidate.getRoleHintPriority() < best.getRoleHintPriority()))
            {
                best = candidate;
            }
        }
        return best;
    }
}
