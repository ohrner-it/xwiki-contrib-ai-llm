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

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xwiki.cache.CacheControl;
import org.xwiki.component.util.ReflectionUtils;
import org.xwiki.container.Container;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.rendering.async.AsyncContext;
import org.xwiki.security.authorization.AccessDeniedException;
import org.xwiki.security.authorization.AuthorizationException;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RightDescription;
import org.xwiki.security.authorization.UnableToRegisterRightException;
import org.xwiki.test.LogLevel;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.InjectComponentManager;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.test.mockito.MockitoComponentManager;

import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link DelegationSelfTest}, with the real {@link DelegationContext} and a stand-in for the delegation
 * wrapper that answers like it while a probe runs.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
@ComponentList({ DelegationSelfTest.class, DelegationContext.class })
class DelegationSelfTestTest
{
    private static final DocumentReference AGENT = new DocumentReference("xwiki", "XWiki", "MCPAgent");

    private static final WikiReference MAIN_WIKI = new WikiReference("xwiki");

    private static final String WIRING = "does not reach the delegation wrapper of the authorization manager: "
        + "restart XWiki (needed after any change of the JAR extensions of the farm).";

    /**
     * Stands in for the delegation wrapper: counts and refuses every check while a probe runs and refuses
     * administration and programming right, as the policy does, and otherwise answers with the rights set by the
     * test, which are also what XWiki would answer without delegation.
     */
    private final class WrapperStandIn implements AuthorizationManager, DelegationAuthorization
    {
        private Set<Right> agentRights = Set.of();

        private Set<Right> freshPageRights = Set.of();

        @Override
        public boolean hasAccess(Right right, DocumentReference user, EntityReference entity)
        {
            DelegationSelfTestProbe probe = DelegationSelfTestTest.this.delegationContext.getProbe();
            if (probe != null) {
                probe.count();
                return false;
            }
            // Like the policy: the AI user never has administration or programming right.
            return right != Right.ADMIN && right != Right.PROGRAM && hasAccessWithoutDelegation(right, user, entity);
        }

        @Override
        public boolean hasAccessWithoutDelegation(Right right, DocumentReference user, EntityReference entity)
        {
            if (entity instanceof DocumentReference) {
                return this.freshPageRights.contains(right);
            }
            return AGENT.equals(user) && this.agentRights.contains(right);
        }

        @Override
        public void checkAccess(Right right, DocumentReference user, EntityReference entity)
            throws AccessDeniedException
        {
            if (!hasAccess(right, user, entity)) {
                throw new AccessDeniedException(right, user, entity);
            }
        }

        @Override
        public Right register(RightDescription rightDescription) throws UnableToRegisterRightException
        {
            return null;
        }

        @Override
        public Right register(RightDescription rightDescription, Set<Right> impliedByRights)
            throws UnableToRegisterRightException
        {
            return null;
        }

        @Override
        public void unregister(Right right) throws AuthorizationException
        {
            // Nothing to unregister.
        }

        @Override
        public boolean isSuperAdmin(DocumentReference user)
        {
            return false;
        }
    }

    /**
     * An interface with a method its implementation below does not override.
     */
    interface Extended
    {
        static Extended create()
        {
            return null;
        }

        void kept();

        default void added(String value, int count)
        {
            // A default method.
        }
    }

    /**
     * Overrides only one of the two methods.
     */
    static class Partial implements Extended
    {
        @Override
        public void kept()
        {
            // Overridden.
        }
    }

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.ERROR);

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @InjectComponentManager
    private MockitoComponentManager componentManager;

    private DelegationSelfTest selfTest;

    private DelegationContext delegationContext;

    @MockComponent
    private Container container;

    @MockComponent
    private DelegationConfiguration configuration;

    @MockComponent
    private DelegationAuditLog auditLog;

    @MockComponent
    private AsyncContext asyncContext;

    @MockComponent
    private CacheControl cacheControl;

    private WrapperStandIn wrapper = new WrapperStandIn();

    @BeforeEach
    void setUp() throws Exception
    {
        when(this.configuration.getProblems()).thenReturn(List.of());
        when(this.configuration.getAgentUser()).thenReturn(AGENT);
        this.componentManager.registerComponent(AuthorizationManager.class, this.wrapper);
        this.delegationContext = this.componentManager.getInstance(DelegationContext.class);
        this.selfTest = this.componentManager.getInstance(DelegationSelfTest.class);
        doReturn(true).when(this.oldcore.getSpyXWiki()).exists(eq(AGENT), any());

        // The rights APIs of XWiki all end up in the registered authorization manager.
        when(this.oldcore.getMockContextualAuthorizationManager().hasAccess(any(Right.class), any()))
            .thenAnswer(invocation -> this.wrapper.hasAccess(invocation.getArgument(0), AGENT,
                invocation.getArgument(1)));
        when(this.oldcore.getMockDocumentAuthorizationManager().hasAccess(any(), any(), any(), any()))
            .thenAnswer(invocation -> this.wrapper.hasAccess(invocation.getArgument(0), invocation.getArgument(2),
                invocation.getArgument(3)));
        when(this.oldcore.getMockRightService().hasAccessLevel(anyString(), anyString(), anyString(), any()))
            .thenAnswer(invocation -> this.wrapper.hasAccess(Right.VIEW, AGENT, null));
    }

    /**
     * Checks the problems the self-test reports, and that it logs them as an error.
     */
    private void assertProblems(List<String> expected)
    {
        assertEquals(expected, this.selfTest.check());
        assertEquals("Delegated MCP access refuses every request, its self-test failed: " + String.join(" ", expected),
            this.logCapture.getMessage(this.logCapture.size() - 1));
    }

    @Test
    void passesWhenEveryRightsAPIReachesTheWrapperAndTheAgentUserIsSetUpRight()
    {
        assertEquals(List.of(), this.selfTest.check());
    }

    @Test
    void configurationProblemsAreReportedAlone()
    {
        when(this.configuration.getProblems()).thenReturn(List.of("[mcp.delegation.agentUser] is missing."));

        assertProblems(List.of("[mcp.delegation.agentUser] is missing."));
    }

    @Test
    void anAuditLoggerNotLoggingAtInfoIsAProblemOnEveryCheckEvenWhileAPassedResultIsKept()
    {
        assertEquals(List.of(), this.selfTest.check());

        // Turned off at runtime, e.g. in the logging administration: the next request is refused at once.
        when(this.auditLog.checkEnabled()).thenReturn("The audit logger does not log at INFO level.");

        assertEquals(List.of("The audit logger does not log at INFO level."), this.selfTest.check());
    }

    @Test
    void anotherAuthorizationManagerIsReportedAsMissingWrapper() throws Exception
    {
        this.componentManager.registerComponent(AuthorizationManager.class,
            this.oldcore.getMockAuthorizationManager());

        assertProblems(List.of(String.format("The authorization manager is [%s], not the delegation wrapper: install "
            + "the extension \"MCP Server - Delegated Access\" on the farm and restart XWiki.",
            this.oldcore.getMockAuthorizationManager().getClass().getName())));
    }

    @Test
    void eachRightsAPIThatDoesNotReachTheWrapperIsReported() throws Exception
    {
        // As after installing the wrapper without restart: these components still hold XWiki's own manager.
        when(this.oldcore.getMockContextualAuthorizationManager().hasAccess(any(Right.class), any()))
            .thenReturn(false);
        when(this.oldcore.getMockRightService().hasAccessLevel(anyString(), anyString(), anyString(), any()))
            .thenReturn(true);

        assertProblems(List.of("The contextual authorization manager " + WIRING,
            "The legacy rights service " + WIRING, "The document API " + WIRING));
    }

    @Test
    void theAgentUserMustExistSeeNoPageWithoutRightsObjectsAndHaveNoAdministrationRight() throws Exception
    {
        doReturn(false).when(this.oldcore.getSpyXWiki()).exists(eq(AGENT), any());
        this.wrapper.freshPageRights = Set.of(Right.VIEW, Right.COMMENT);
        this.wrapper.agentRights = Set.of(Right.PROGRAM);

        assertProblems(List.of(
            "The AI user [xwiki:XWiki.MCPAgent] does not exist: create it, or correct [mcp.delegation.agentUser].",
            "The AI user [xwiki:XWiki.MCPAgent] has the view right on a page without rights objects, so every new "
                + "page would be open to it: remove it from XWiki.XWikiAllGroup and grant the view, edit and comment "
                + "rights on the wiki to XWiki.XWikiAllGroup.",
            "The AI user [xwiki:XWiki.MCPAgent] has the comment right on a page without rights objects, so every "
                + "new page would be open to it: remove it from XWiki.XWikiAllGroup and grant the view, edit and "
                + "comment rights on the wiki to XWiki.XWikiAllGroup.",
            "The rights objects of the main wiki give the AI user [xwiki:XWiki.MCPAgent] administration or programming "
                + "right: delegation refuses both to it, but remove these rights."));
    }

    @Test
    void aFailingCheckIsReportedAsIncompleteTest()
    {
        when(this.oldcore.getMockDocumentAuthorizationManager().hasAccess(any(), any(), any(), any()))
            .thenThrow(new IllegalStateException("broken"));

        assertProblems(List.of("The self-test could not complete: broken"));
    }

    @Test
    void aPassedResultIsKeptTenMinutesAndAFailedOneAMinuteUnlessDropped() throws Exception
    {
        Instant start = Instant.parse("2026-12-06T02:00:00Z");
        setClock(start);
        assertEquals(List.of(), this.selfTest.check());

        this.wrapper.freshPageRights = Set.of(Right.EDIT);
        setClock(start.plus(Duration.ofMinutes(10)));
        assertEquals(List.of(), this.selfTest.check());

        this.selfTest.invalidate();
        assertEquals(1, this.selfTest.check().size());
        assertEquals(1, this.logCapture.size());
        this.logCapture.ignoreAllMessages();

        // Fixed: the failed result is kept for a minute only.
        this.wrapper.freshPageRights = Set.of();
        setClock(start.plus(Duration.ofMinutes(11)));
        assertEquals(1, this.selfTest.check().size());
        setClock(start.plus(Duration.ofSeconds(11 * 60 + 1)));
        assertEquals(List.of(), this.selfTest.check());
    }

    private void setClock(Instant instant)
    {
        ReflectionUtils.setFieldValue(this.selfTest, "clock", Clock.fixed(instant, ZoneOffset.UTC));
    }

    @Test
    void methodsNotOverriddenAreFoundAndStaticMethodsIgnored()
    {
        assertEquals(List.of("added(String, int)"), DelegationSelfTest.findMethodsNotOverridden(Extended.class,
            Partial.class));
        assertEquals(List.of(),
            DelegationSelfTest.findMethodsNotOverridden(AuthorizationManager.class, WrapperStandIn.class));
    }

    @Test
    void theProbeIsStoppedAfterEachCheck()
    {
        this.selfTest.check();

        assertNull(this.delegationContext.getProbe());
        this.wrapper.agentRights = Set.of(Right.VIEW);
        assertTrue(this.wrapper.hasAccess(Right.VIEW, AGENT, MAIN_WIKI));
    }
}
