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

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.slf4j.Logger;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.EntityType;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReferenceSerializer;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.ContextualAuthorizationManager;
import org.xwiki.security.authorization.DocumentAuthorizationManager;
import org.xwiki.security.authorization.Right;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.api.Document;
import com.xpn.xwiki.doc.XWikiDocument;

/**
 * The self-test of delegated MCP access: the delegated endpoint serves requests only while it
 * passes. It checks that the configuration is complete and valid, that the audit logger logs at INFO level, that the
 * registered authorization manager is the delegation wrapper ({@link DelegationAuthorization}) and overrides every
 * method of {@link AuthorizationManager}, that every rights API of XWiki reaches the wrapper (which fails while
 * XWiki was not restarted after installing it), and that the AI user exists, has none of the rights XWiki grants by
 * default (view, edit, comment) on a page without rights objects in the main wiki, and that the rights objects of the
 * main wiki grant it neither administration nor programming right on the wiki.
 *
 * <p>A passed result is kept for {@value #MAX_AGE_MINUTES} minutes, a failed one for a minute, and both are dropped
 * whenever a component is registered or unregistered (see {@link DelegationSelfTestInvalidator}), so the next request
 * runs the test again. Whether the audit logger logs is checked on every request, as its level can change at any time
 * ({@link DelegationAuditLog#checkEnabled()}).</p>
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component(roles = DelegationSelfTest.class)
@Singleton
public class DelegationSelfTest
{
    private static final int MAX_AGE_MINUTES = 10;

    private static final Duration MAX_AGE = Duration.ofMinutes(MAX_AGE_MINUTES);

    /**
     * A failed result is kept shortly only, so that a fixed problem is noticed soon.
     */
    private static final Duration MAX_AGE_OF_FAILURE = Duration.ofMinutes(1);

    private static final String VIEW = "view";

    /**
     * The rights of pages that XWiki grants to everyone as long as no rule of the wiki mentions them.
     */
    private static final List<Right> DEFAULT_ALLOWED_RIGHTS = List.of(Right.VIEW, Right.EDIT, Right.COMMENT);

    private static final String NOT_THROUGH_WRAPPER = "The %s does not reach the delegation wrapper of the "
        + "authorization manager: restart XWiki (needed after any change of the JAR extensions of the farm).";

    /**
     * A self-test result.
     *
     * @param time when the test ran
     * @param problems the problems found, each a sentence saying what to fix
     */
    private record Result(Instant time, List<String> problems)
    {
    }

    /**
     * A call of a rights API to check under the self-test probe.
     */
    @FunctionalInterface
    private interface RightsCall
    {
        boolean call() throws Exception;
    }

    @Inject
    private Logger logger;

    @Inject
    private DelegationConfiguration configuration;

    @Inject
    private DelegationContext context;

    // Providers, so that each run checks the components registered at that time, not those of the first run.
    @Inject
    private Provider<AuthorizationManager> authorization;

    @Inject
    private Provider<ContextualAuthorizationManager> contextualAuthorization;

    @Inject
    private Provider<DocumentAuthorizationManager> documentAuthorization;

    @Inject
    private EntityReferenceSerializer<String> serializer;

    @Inject
    private DelegationAuditLog auditLog;

    @Inject
    private Provider<XWikiContext> xcontextProvider;

    private Clock clock = Clock.systemUTC();

    private volatile Result last;

    /**
     * Returns the problems found by the last run of the test, running it first if it never ran, its result was
     * dropped, or is older than {@value #MAX_AGE_MINUTES} minutes (a minute for a failed result); the audit logger is
     * checked on every call ({@link DelegationAuditLog#checkEnabled()}).
     *
     * @return the problems, each a sentence saying what to fix; empty when the test passes
     */
    public List<String> check()
    {
        Result result = this.last;
        Instant now = this.clock.instant();
        if (result == null
            || result.time().plus(result.problems().isEmpty() ? MAX_AGE : MAX_AGE_OF_FAILURE).isBefore(now))
        {
            List<String> problems = run();
            if (problems.isEmpty()) {
                this.logger.debug("The self-test of delegated MCP access passed.");
            } else {
                this.logger.error("Delegated MCP access refuses every request, its self-test failed: {}",
                    String.join(" ", problems));
            }
            result = new Result(now, problems);
            this.last = result;
        }
        String auditProblem = this.auditLog.checkEnabled();
        if (auditProblem == null) {
            return result.problems();
        }
        List<String> problems = new ArrayList<>(result.problems());
        problems.add(0, auditProblem);
        return problems;
    }

    /**
     * Drops the last result, so that the next {@link #check()} runs the test again.
     */
    public void invalidate()
    {
        this.last = null;
    }

    /**
     * Lists the methods of a type that an implementation does not declare itself: a method it inherits instead is
     * not adapted to delegation.
     *
     * @param type the interface whose methods have to be overridden
     * @param implementation the implementation
     * @return the signatures of the methods not overridden, empty if there are none
     */
    public static List<String> findMethodsNotOverridden(Class<?> type, Class<?> implementation)
    {
        List<String> missing = new ArrayList<>();
        for (Method method : type.getMethods()) {
            if (Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            try {
                implementation.getDeclaredMethod(method.getName(), method.getParameterTypes());
            } catch (NoSuchMethodException e) {
                missing.add(method.getName() + Arrays.stream(method.getParameterTypes()).map(Class::getSimpleName)
                    .collect(Collectors.joining(", ", "(", ")")));
            }
        }
        return missing;
    }

    private List<String> run()
    {
        List<String> problems = new ArrayList<>(this.configuration.getProblems());
        if (!problems.isEmpty()) {
            return problems;
        }
        AuthorizationManager registered = this.authorization.get();
        if (!(registered instanceof DelegationAuthorization)) {
            problems.add(String.format("The authorization manager is [%s], not the delegation wrapper: install the "
                + "extension \"MCP Server - Delegated Access\" on the farm and restart XWiki.",
                registered.getClass().getName()));
            return problems;
        }
        List<String> notOverridden = findMethodsNotOverridden(AuthorizationManager.class, registered.getClass());
        if (!notOverridden.isEmpty()) {
            problems.add(String.format("The delegation wrapper does not override the methods %s of the "
                + "authorization manager: this version of delegated access does not support this XWiki version.",
                notOverridden));
        }

        XWikiContext xcontext = this.xcontextProvider.get();
        DocumentReference agentUser = this.configuration.getAgentUser();
        WikiReference mainWiki = new WikiReference(xcontext.getMainXWiki());
        // A page in a space of its own, which no rights object can have targeted.
        DocumentReference freshPage =
            new DocumentReference("WebHome", new SpaceReference(
                "MCPDelegationSelfTest-" + UUID.randomUUID(), mainWiki));

        try {
            checkWiring(xcontext, agentUser, freshPage, problems);
            checkAgentUser(xcontext, (DelegationAuthorization) registered, agentUser, freshPage, mainWiki, problems);
        } catch (Exception e) {
            this.logger.debug("The self-test of delegated MCP access failed", e);
            problems.add(String.format("The self-test could not complete: %s", e.getMessage()));
        }
        return problems;
    }

    private void checkWiring(XWikiContext xcontext, DocumentReference agentUser, DocumentReference page,
        List<String> problems) throws Exception
    {
        String agent = this.serializer.serialize(agentUser);
        String pageName = this.serializer.serialize(page);
        Document document = new Document(new XWikiDocument(page), xcontext);

        checkReachesWrapper("authorization manager",
            () -> this.authorization.get().hasAccess(Right.VIEW, agentUser, page), problems);
        checkReachesWrapper("contextual authorization manager",
            () -> this.contextualAuthorization.get().hasAccess(Right.VIEW, page), problems);
        checkReachesWrapper("document authorization manager", () -> this.documentAuthorization.get()
            .hasAccess(Right.SCRIPT, EntityType.DOCUMENT, agentUser, page), problems);
        checkReachesWrapper("legacy rights service",
            () -> xcontext.getWiki().getRightService().hasAccessLevel(VIEW, agent, pageName, xcontext), problems);
        checkReachesWrapper("document API", () -> document.hasAccessLevel(VIEW, agent), problems);
    }

    private void checkReachesWrapper(String api, RightsCall call, List<String> problems) throws Exception
    {
        DelegationSelfTestProbe probe = this.context.startProbe();
        try {
            boolean allowed = call.call();
            if (allowed || probe.getChecks() == 0) {
                problems.add(String.format(NOT_THROUGH_WRAPPER, api));
            }
        } finally {
            this.context.stopProbe();
        }
    }

    /**
     * Checks the AI user and its rights as the rights objects grant them, which the policy would hide.
     */
    private void checkAgentUser(XWikiContext xcontext, DelegationAuthorization wrapper, DocumentReference agentUser,
        DocumentReference freshPage, WikiReference mainWiki, List<String> problems) throws Exception
    {
        if (!xcontext.getWiki().exists(agentUser, xcontext)) {
            problems.add(String.format("The AI user [%s] does not exist: create it, or correct "
                + "[mcp.delegation.agentUser].", agentUser));
        }
        for (Right right : DEFAULT_ALLOWED_RIGHTS) {
            if (wrapper.hasAccessWithoutDelegation(right, agentUser, freshPage)) {
                problems.add(String.format("The AI user [%s] has the %s right on a page without rights objects, so "
                    + "every new page would be open to it: remove it from XWiki.XWikiAllGroup and grant the view, "
                    + "edit and comment rights on the wiki to XWiki.XWikiAllGroup.", agentUser, right.getName()));
            }
        }
        if (wrapper.hasAccessWithoutDelegation(Right.ADMIN, agentUser, mainWiki)
            || wrapper.hasAccessWithoutDelegation(Right.PROGRAM, agentUser, mainWiki))
        {
            problems.add(String.format("The rights objects of the main wiki give the AI user [%s] administration or "
                + "programming right: delegation refuses both to it, but remove these rights.", agentUser));
        }
    }
}
