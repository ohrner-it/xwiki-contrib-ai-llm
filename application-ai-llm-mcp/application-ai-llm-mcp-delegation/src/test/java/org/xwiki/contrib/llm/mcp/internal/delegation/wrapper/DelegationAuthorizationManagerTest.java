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

import javax.inject.Provider;
import javax.inject.Singleton;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xwiki.component.annotation.Component;
import org.xwiki.component.descriptor.ComponentDescriptor;
import org.xwiki.component.manager.ComponentManager;
import org.xwiki.component.util.ReflectionUtils;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationAccessPolicy;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationAccessPolicy.Decision;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationAccessPolicy.Verdict;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationAuthorization;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationPrincipal;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationSelfTest;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.rendering.async.AsyncContext;
import org.xwiki.security.authorization.AccessDeniedException;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.DefaultAuthorizationManager;
import org.xwiki.security.authorization.Right;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.XWikiTempDir;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectComponentManager;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.test.mockito.MockitoComponentManager;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link DelegationAuthorizationManager}. XWiki's own evaluation, which the wrapper calls for the checks
 * the policy passes on, is exercised on its two paths that need no rights data: the superadmin user, who has every
 * right, and the illegal right, which nobody has.
 *
 * @version $Id$
 */
@ComponentTest
class DelegationAuthorizationManagerTest
{
    private static final DocumentReference SUPERADMIN = new DocumentReference("xwiki", "XWiki", "superadmin");

    private static final DocumentReference ALICE = new DocumentReference("xwiki", "XWiki", "Alice");

    private static final DocumentReference PAGE = new DocumentReference("xwiki", "Main", "WebHome");

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.INFO);

    @InjectMockComponents
    private DelegationAuthorizationManager authorization;

    @InjectComponentManager
    private MockitoComponentManager componentManager;

    @XWikiTempDir
    private File tempDir;

    @MockComponent
    private Provider<DelegationAccessPolicy> policyProvider;

    @MockComponent
    private DelegationAccessPolicy policy;

    @MockComponent
    private AsyncContext asyncContext;

    @BeforeEach
    void setUp()
    {
        when(this.policyProvider.get()).thenReturn(this.policy);
    }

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

    private void decide(Right right, DocumentReference user, Verdict verdict, DelegationPrincipal principal)
    {
        when(this.policy.decide(right, user)).thenReturn(new Decision(verdict, principal, null));
    }

    @Test
    void passedChecksAreAnsweredByXWikiAndReportedToAsyncRendering()
    {
        decide(Right.VIEW, SUPERADMIN, Verdict.PASS, null);
        decide(Right.ILLEGAL, ALICE, Verdict.PASS, null);

        assertTrue(this.authorization.hasAccess(Right.VIEW, SUPERADMIN, PAGE));
        assertFalse(this.authorization.hasAccess(Right.ILLEGAL, ALICE, PAGE));
        verify(this.asyncContext).useRight(Right.VIEW, SUPERADMIN, PAGE, true);
        verify(this.asyncContext).useRight(Right.ILLEGAL, ALICE, PAGE, false);
    }

    @Test
    void passedSecurityCheckpointsAreAnsweredByXWiki()
    {
        decide(Right.VIEW, SUPERADMIN, Verdict.PASS, null);
        decide(Right.ILLEGAL, ALICE, Verdict.PASS, null);

        assertDoesNotThrow(() -> this.authorization.checkAccess(Right.VIEW, SUPERADMIN, PAGE));
        assertThrows(AccessDeniedException.class, () -> this.authorization.checkAccess(Right.ILLEGAL, ALICE, PAGE));
        // XWiki logs a denied checkpoint; the references are serialized by a mock here.
        assertEquals("[illegal] access has been denied for user [null] on [null]: no such right",
            this.logCapture.getMessage(0));
        verify(this.asyncContext).useRight(Right.VIEW, SUPERADMIN, PAGE, true);
        verify(this.asyncContext).useRight(Right.ILLEGAL, ALICE, PAGE, false);
    }

    @Test
    void deniedChecksAreRefusedWithoutAskingXWiki()
    {
        decide(Right.VIEW, SUPERADMIN, Verdict.DENY, null);

        assertFalse(this.authorization.hasAccess(Right.VIEW, SUPERADMIN, PAGE));
        AccessDeniedException exception = assertThrows(AccessDeniedException.class,
            () -> this.authorization.checkAccess(Right.VIEW, SUPERADMIN, PAGE));
        assertEquals("Access denied when checking [view] access to [xwiki:Main.WebHome] for user "
            + "[xwiki:XWiki.superadmin]", exception.getMessage());
        verify(this.asyncContext, times(2)).useRight(Right.VIEW, SUPERADMIN, PAGE, false);
    }

    @Test
    void intersectedChecksNeedTheRightForTheUserAndThePrincipal()
    {
        decide(Right.VIEW, SUPERADMIN, Verdict.INTERSECT, new DelegationPrincipal(SUPERADMIN));
        decide(Right.ILLEGAL, SUPERADMIN, Verdict.INTERSECT, new DelegationPrincipal(ALICE));

        assertTrue(this.authorization.hasAccess(Right.VIEW, SUPERADMIN, PAGE));
        assertDoesNotThrow(() -> this.authorization.checkAccess(Right.VIEW, SUPERADMIN, PAGE));
        // The superadmin user has every right, even the illegal one; the principal has not.
        assertFalse(this.authorization.hasAccess(Right.ILLEGAL, SUPERADMIN, PAGE));
        verify(this.asyncContext).useRight(Right.ILLEGAL, SUPERADMIN, PAGE, false);
    }

    @Test
    void anIntersectedCheckIsRefusedWhenTheCheckedUserLacksTheRight()
    {
        // The principal has every right; the checked user has not the illegal right.
        decide(Right.ILLEGAL, ALICE, Verdict.INTERSECT, new DelegationPrincipal(SUPERADMIN));

        assertFalse(this.authorization.hasAccess(Right.ILLEGAL, ALICE, PAGE));
        assertThrows(AccessDeniedException.class, () -> this.authorization.checkAccess(Right.ILLEGAL, ALICE, PAGE));
        assertEquals("[illegal] access has been denied for user [null] on [null]: no such right",
            this.logCapture.getMessage(0));
    }

    @Test
    void aCheckOfAnotherUserIsGrantedWhenTheUserTheAIUserAndThePrincipalHaveTheRight()
    {
        when(this.policy.decide(Right.VIEW, SUPERADMIN))
            .thenReturn(new Decision(Verdict.INTERSECT, new DelegationPrincipal(SUPERADMIN), SUPERADMIN));

        assertTrue(this.authorization.hasAccess(Right.VIEW, SUPERADMIN, PAGE));
        assertDoesNotThrow(() -> this.authorization.checkAccess(Right.VIEW, SUPERADMIN, PAGE));
    }

    @Test
    void aCheckOfAnotherUserIsRefusedWhenTheAIUserLacksTheRight()
    {
        // The checked user and the principal have every right; the AI user has not the illegal right.
        when(this.policy.decide(Right.ILLEGAL, SUPERADMIN))
            .thenReturn(new Decision(Verdict.INTERSECT, new DelegationPrincipal(SUPERADMIN), ALICE));

        assertFalse(this.authorization.hasAccess(Right.ILLEGAL, SUPERADMIN, PAGE));
        assertThrows(AccessDeniedException.class,
            () -> this.authorization.checkAccess(Right.ILLEGAL, SUPERADMIN, PAGE));
        assertEquals("[illegal] access has been denied for user [null] on [null]: no such right",
            this.logCapture.getMessage(0));
    }

    @Test
    void anIntersectedCheckpointIsRefusedWhenThePrincipalLacksTheRight()
    {
        decide(Right.ILLEGAL, SUPERADMIN, Verdict.INTERSECT, new DelegationPrincipal(ALICE));

        assertThrows(AccessDeniedException.class,
            () -> this.authorization.checkAccess(Right.ILLEGAL, SUPERADMIN, PAGE));
        assertEquals("[illegal] access has been denied for user [null] on [null]: no such right",
            this.logCapture.getMessage(0));
        verify(this.asyncContext).useRight(Right.ILLEGAL, SUPERADMIN, PAGE, false);
    }

    @Test
    void theAnswerWithoutDelegationIgnoresThePolicyAndThePolicyIsLookedUpOnce()
    {
        decide(Right.VIEW, SUPERADMIN, Verdict.DENY, null);

        assertTrue(this.authorization.hasAccessWithoutDelegation(Right.VIEW, SUPERADMIN, PAGE));
        assertFalse(this.authorization.hasAccessWithoutDelegation(Right.ILLEGAL, ALICE, PAGE));
        assertFalse(this.authorization.hasAccess(Right.VIEW, SUPERADMIN, PAGE));
        assertFalse(this.authorization.hasAccess(Right.VIEW, SUPERADMIN, PAGE));
        verify(this.policyProvider, times(1)).get();
    }

    @Test
    void aFailingPolicyFailsTheCheckAndIsStillReported()
    {
        when(this.policy.decide(Right.VIEW, ALICE)).thenThrow(new IllegalStateException("broken"));

        assertThrows(IllegalStateException.class, () -> this.authorization.hasAccess(Right.VIEW, ALICE, PAGE));
        verify(this.asyncContext).useRight(Right.VIEW, ALICE, PAGE, false);
    }

    @Test
    void itIsRecognizedAsDelegationWrapperAndOverridesEveryMethodOfTheAuthorizationManager()
    {
        assertInstanceOf(DelegationAuthorization.class, this.authorization);
        assertEquals(List.of(), DelegationSelfTest.findMethodsNotOverridden(AuthorizationManager.class, DelegationAuthorizationManager.class));
        assertTrue(this.authorization.isSuperAdmin(SUPERADMIN));
        assertFalse(this.authorization.isSuperAdmin(ALICE));
    }

    @Test
    void unregisteringItRegistersTheAuthorizationManagerOfXWikiAgain()
    {
        // As when its extension is unloaded without a restart: the descriptor it replaced is gone.
        this.componentManager.unregisterComponent(AuthorizationManager.class, "default");

        ComponentDescriptor<AuthorizationManager> descriptor =
            this.componentManager.getComponentDescriptor(AuthorizationManager.class, "default");
        assertNotNull(descriptor, "No authorization manager is registered after unregistering the delegating one");
        // The only authorization manager the libraries of this test declare.
        assertEquals(DefaultAuthorizationManager.class, descriptor.getImplementation());
        assertEquals("The authorization manager of delegated access was unregistered without a restart (the JAR "
            + "extensions of the farm changed): the authorization manager of XWiki "
            + "[org.xwiki.security.authorization.DefaultAuthorizationManager] takes its place. Restart XWiki to complete "
            + "the change.", this.logCapture.getMessage(0));
    }

    @Test
    void anErrorWhileRegisteringTheAuthorizationManagerOfXWikiIsLoggedAndNotThrown() throws Exception
    {
        // As when a class cannot be loaded any more: XWiki would let an Error abort loading the extension again.
        ComponentManager unregistered = mock(ComponentManager.class);
        doThrow(new NoClassDefFoundError("closed class loader")).when(unregistered).registerComponent(any());
        ReflectionUtils.setFieldValue(this.authorization, "componentManager", unregistered);
        try {
            assertDoesNotThrow(() -> this.authorization.dispose());
            assertEquals("The authorization manager of delegated access was unregistered without a restart, and the "
                + "authorization manager of XWiki could not take its place: restart XWiki now.",
                this.logCapture.getMessage(0));
        } finally {
            // The test component manager disposes the instance once more after the test.
            ReflectionUtils.setFieldValue(this.authorization, "componentManager", this.componentManager);
        }
    }

    @Test
    void disposingItWhileItIsStillRegisteredChangesNoRegistration()
    {
        // As when XWiki shuts down or the instance is released: the descriptor stays until then.
        this.authorization.dispose();

        assertEquals(DelegationAuthorizationManager.class,
            this.componentManager.getComponentDescriptor(AuthorizationManager.class, "default").getImplementation());
        assertEquals(0, this.logCapture.size());
    }

    @Test
    void findsTheAuthorizationManagerWithTheHighestPriorityOtherThanTheDelegatingOne() throws IOException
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
                DelegationAuthorizationManager.findXWikiAuthorizationManager(classLoader).orElseThrow();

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
            assertEquals(LowPriorityAuthorizationManager.class, DelegationAuthorizationManager
                .findXWikiAuthorizationManager(classLoader).orElseThrow().getImplementation());
        }
    }

    @Test
    void findsNothingWhenOnlyTheDelegatingOneIsDeclared() throws IOException
    {
        try (URLClassLoader classLoader = withComponentList(List.of(DelegationAuthorizationManager.class.getName()))) {
            Optional<ComponentDescriptor<?>> descriptor =
                DelegationAuthorizationManager.findXWikiAuthorizationManager(classLoader);

            assertTrue(descriptor.isEmpty(), "Found " + descriptor);
        }
    }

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
}
