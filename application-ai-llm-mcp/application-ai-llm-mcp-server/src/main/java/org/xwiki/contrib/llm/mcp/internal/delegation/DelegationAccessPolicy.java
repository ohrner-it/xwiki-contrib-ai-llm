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

import java.util.Objects;
import java.util.Optional;

import javax.inject.Inject;
import javax.inject.Singleton;

import org.xwiki.component.annotation.Component;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationConfiguration.RenderingMode;
import org.xwiki.contrib.llm.mcp.internal.server.MCPCallContext;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.security.authorization.Right;

/**
 * Decides how the delegation wrapper of the authorization manager (see {@link DelegationAuthorization}) answers a
 * rights check. The rules, in this order:
 * <ol>
 *   <li>When no AI user is configured (missing, or the guest user or superadmin), every check is left to XWiki.</li>
 *   <li>While a self-test probe runs in the thread, every check is counted and refused.</li>
 *   <li>The AI user never has administration or programming right, whatever the rights objects of the wiki say.</li>
 *   <li>When the current user is the AI user: without principal, every check is refused (a thread that lost the
 *       principal must not act with the AI user's rights alone); programming right is refused to every user, and
 *       script right too unless the rendering mode is {@code programming}, or the check is the one of the AI user or
 *       of the principal during a save through a tool with script ({@link MCPCallContext#runAsScriptWrite}); a check
 *       of the AI user's own rights needs the right for the principal as well. A check of any other user's right,
 *       such as the view right of a script's author with which it reads another page, needs the right for the AI user
 *       and for the principal as well, so that a script cannot reach content with its author's rights beyond what
 *       both may view or change. Left to XWiki are only the rights that are capabilities of an author rather than
 *       access to content: script right (where not refused) and administration right (e.g. the trust check of the MCP
 *       configuration's author).</li>
 *   <li>Otherwise, XWiki decides.</li>
 * </ol>
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component(roles = DelegationAccessPolicy.class)
@Singleton
public class DelegationAccessPolicy
{
    /**
     * How a rights check is answered.
     */
    public enum Verdict
    {
        /** XWiki decides as without delegation. */
        PASS,

        /** The right is refused. */
        DENY,

        /**
         * The right is granted only if XWiki grants it to the checked user, to the principal, and, when the decision
         * names it, to the AI user.
         */
        INTERSECT
    }

    /**
     * The answer to a rights check.
     *
     * @param verdict how the check is answered
     * @param principal the principal whose right is checked as well, for {@link Verdict#INTERSECT}
     * @param agentUser the AI user, whose right is checked as well for {@link Verdict#INTERSECT} when the checked user
     *     is another user; {@code null} otherwise
     */
    public record Decision(Verdict verdict, DelegationPrincipal principal, DocumentReference agentUser)
    {
    }

    private static final Decision PASS = new Decision(Verdict.PASS, null, null);

    private static final Decision DENY = new Decision(Verdict.DENY, null, null);

    @Inject
    private DelegationConfiguration configuration;

    @Inject
    private DelegationContext context;

    @Inject
    private MCPCallContext callContext;

    /**
     * Decides how a rights check is answered.
     *
     * @param right the right checked
     * @param user the user whose right is checked, {@code null} for the guest user
     * @return the decision
     */
    public Decision decide(Right right, DocumentReference user)
    {
        DocumentReference agentUser = this.configuration.getAgentUser();
        if (agentUser == null) {
            return PASS;
        }
        DelegationSelfTestProbe probe = this.context.getProbe();
        if (probe != null) {
            probe.count();
            return DENY;
        }
        if (agentUser.equals(user) && (right == Right.ADMIN || right == Right.PROGRAM)) {
            return DENY;
        }
        DocumentReference currentUser = this.context.getCurrentUser();
        if (agentUser.equals(currentUser)) {
            return decideForAgent(right, user, agentUser);
        }
        return PASS;
    }

    private Decision decideForAgent(Right right, DocumentReference user, DocumentReference agentUser)
    {
        Optional<DelegationPrincipal> principal = this.context.getPrincipal();
        if (principal.isEmpty()) {
            return DENY;
        }
        if (right == Right.PROGRAM) {
            return DENY;
        }
        boolean agentChecked = agentUser.equals(user);
        if (right == Right.SCRIPT && this.configuration.getRenderingMode() != RenderingMode.PROGRAMMING
            && !isScriptWriteCheck(user, agentChecked, principal.get()))
        {
            return DENY;
        }
        if (agentChecked) {
            return new Decision(Verdict.INTERSECT, principal.get(), null);
        }
        // Script right reaches this point only where it is not refused (see above).
        return right == Right.SCRIPT || right == Right.ADMIN ? PASS
            : new Decision(Verdict.INTERSECT, principal.get(), agentUser);
    }

    /**
     * A save through a tool with script checks the script right of the AI user and of the principal; XWiki checks the
     * principal's itself as well for a page that enforces required rights.
     */
    private boolean isScriptWriteCheck(DocumentReference user, boolean agentChecked, DelegationPrincipal principal)
    {
        return (agentChecked || Objects.equals(user, principal.user())) && this.callContext.isScriptWrite();
    }
}
