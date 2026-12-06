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

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Enumeration;
import java.util.List;
import java.util.Optional;

import javax.inject.Singleton;

import org.junit.jupiter.api.Test;
import org.xwiki.component.annotation.Component;
import org.xwiki.component.descriptor.ComponentDescriptor;
import org.xwiki.security.authorization.DefaultAuthorizationManager;
import org.xwiki.test.junit5.XWikiTempDir;
import org.xwiki.test.junit5.mockito.ComponentTest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link XWikiAuthorizationManagerDescriptor}, with class loaders that see only the component list the test
 * writes.
 *
 * @version $Id$
 */
@ComponentTest
class XWikiAuthorizationManagerDescriptorTest
{
    /**
     * An authorization manager declared with a low priority.
     */
    @Component
    @Singleton
    public static class LowPriorityAuthorizationManager extends DefaultAuthorizationManager
    {
    }

    /**
     * An authorization manager declared with a high priority.
     */
    @Component
    @Singleton
    public static class HighPriorityAuthorizationManager extends DefaultAuthorizationManager
    {
    }

    @XWikiTempDir
    private File tempDir;

    /**
     * @return a class loader whose only component list has the given lines, and which loads classes like the test
     */
    private URLClassLoader withComponentList(List<String> lines) throws IOException
    {
        File list = new File(this.tempDir, "META-INF/components.txt");
        Files.createDirectories(list.getParentFile().toPath());
        Files.write(list.toPath(), lines, StandardCharsets.UTF_8);
        return new URLClassLoader(new URL[] { this.tempDir.toURI().toURL() }, getClass().getClassLoader())
        {
            @Override
            public Enumeration<URL> getResources(String name) throws IOException
            {
                return findResources(name);
            }
        };
    }

    @Test
    void findsTheAuthorizationManagerWithTheHighestPriorityExceptTheExcludedOne() throws IOException
    {
        try (URLClassLoader classLoader = withComponentList(List.of(
            "0:" + DelegationAuthorizationManager.class.getName(),
            "700:" + LowPriorityAuthorizationManager.class.getName(),
            "600:" + HighPriorityAuthorizationManager.class.getName(),
            // Neither a class that cannot be loaded nor a component of another role stops the search.
            "org.xwiki.does.not.Exist",
            "org.xwiki.security.authorization.internal.DefaultAuthorizationManagerConfiguration")))
        {
            ComponentDescriptor<?> descriptor =
                XWikiAuthorizationManagerDescriptor.find(classLoader, DelegationAuthorizationManager.class).orElseThrow();

            assertEquals(HighPriorityAuthorizationManager.class, descriptor.getImplementation());
            assertEquals(600, descriptor.getRoleHintPriority());
        }
    }

    @Test
    void ofEqualPrioritiesTheFirstDeclaredAuthorizationManagerIsFound() throws IOException
    {
        try (URLClassLoader classLoader = withComponentList(List.of(
            "600:" + LowPriorityAuthorizationManager.class.getName(),
            "600:" + HighPriorityAuthorizationManager.class.getName())))
        {
            assertEquals(LowPriorityAuthorizationManager.class, XWikiAuthorizationManagerDescriptor
                .find(classLoader, DelegationAuthorizationManager.class).orElseThrow().getImplementation());
        }
    }

    @Test
    void findsNothingWithoutAnAuthorizationManagerDeclared() throws IOException
    {
        try (URLClassLoader classLoader = withComponentList(List.of(DelegationAuthorizationManager.class.getName()))) {
            Optional<ComponentDescriptor<?>> descriptor =
                XWikiAuthorizationManagerDescriptor.find(classLoader, DelegationAuthorizationManager.class);

            assertTrue(descriptor.isEmpty(), "Found " + descriptor);
        }
    }
}
