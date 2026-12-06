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

import org.xwiki.component.annotation.ComponentAnnotationLoader;
import org.xwiki.component.annotation.ComponentDeclaration;
import org.xwiki.component.descriptor.ComponentDescriptor;
import org.xwiki.security.authorization.AuthorizationManager;

/**
 * Finds the authorization manager XWiki registers itself, the way XWiki chooses it at startup: among the components
 * a class loader declares ({@code META-INF/components.txt}), the authorization manager with the default hint and the
 * highest priority.
 *
 * @version $Id$
 * @since 1.0.2
 */
final class XWikiAuthorizationManagerDescriptor
{
    private static final String DEFAULT_HINT = "default";

    private XWikiAuthorizationManagerDescriptor()
    {
    }

    /**
     * Searches the component declarations of a class loader for an authorization manager.
     *
     * @param classLoader the class loader whose component declarations to search
     * @param excluded an implementation to leave out, the delegating authorization manager
     * @return the descriptor of the authorization manager, empty when the class loader declares none
     * @throws IOException when the component declarations cannot be read
     */
    static Optional<ComponentDescriptor<?>> find(ClassLoader classLoader, Class<?> excluded) throws IOException
    {
        ComponentAnnotationLoader loader = new ComponentAnnotationLoader();
        ComponentDescriptor<?> found = null;
        for (ComponentDeclaration declaration : loader.getDeclaredComponents(classLoader,
            ComponentAnnotationLoader.COMPONENT_LIST))
        {
            Class<?> implementation = load(classLoader, declaration.getImplementationClassName());
            if (implementation != null && implementation != excluded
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
    private static Class<?> load(ClassLoader classLoader, String className)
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
