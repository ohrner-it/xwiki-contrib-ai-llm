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
package org.xwiki.contrib.llm.mcp.internal.write;

import javax.inject.Inject;
import javax.inject.Singleton;

import org.xwiki.bridge.DocumentAccessBridge;
import org.xwiki.component.annotation.Component;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationConfiguration;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationContext;
import org.xwiki.contrib.llm.mcp.internal.server.MCPCallContext;
import org.xwiki.model.EntityType;
import org.xwiki.platform.security.requiredrights.RequiredRight;
import org.xwiki.platform.security.requiredrights.RequiredRightAnalysisResult;
import org.xwiki.platform.security.requiredrights.RequiredRightAnalyzer;
import org.xwiki.platform.security.requiredrights.RequiredRightsException;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.Right;

import com.xpn.xwiki.doc.XWikiDocument;

/**
 * Decides whether a save of an MCP tool call may proceed, on the endpoint without delegation and on the delegated one.
 * The saving user becomes the author whose rights the scripts of the document run with afterwards, so a change that
 * adds or touches a script is made only on purpose, through a tool with script, and a document that needs more than
 * script right is never changed through MCP. XWiki's required rights analysis of the document before and after the
 * change decides:
 * <ul>
 *   <li>A document that needs programming or administration right before or after the change is read-only.</li>
 *   <li>A document that needs script right before or after the change can be changed only through the tools with
 *       script ({@link MCPCallContext#runAsScriptWrite}), and only where the current user has script right; in a
 *       delegated request, that check is answered for the AI user and the principal together. An analysis that
 *       cannot tell script from programming right (a script macro such as Velocity, or an analysis that failed)
 *       counts as needing script right: should the document need programming right after all, the save makes it
 *       stop working, but grants nothing.</li>
 *   <li>The content and the title count only when the save changes them, as XWiki changes the content author only
 *       then; the objects count on every save, which makes the saving user their metadata author.</li>
 *   <li>The profile of the AI user is never changed, nor deleted ({@link #checkDeletion}); other deletions follow the
 *       rights.</li>
 * </ul>
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component(roles = MCPWriteGuard.class)
@Singleton
public class MCPWriteGuard
{
    /**
     * What a document needs, as far as the guard is concerned.
     */
    private enum Need
    {
        /** No right the guard is concerned with. */
        NOTHING,

        /** Script right. */
        SCRIPT,

        /** Programming or administration right. */
        PROGRAMMING
    }

    private static final String AGENT_PROFILE =
        "The profile of the AI user cannot be changed or deleted through this endpoint.";

    @Inject
    private RequiredRightAnalyzer<XWikiDocument> analyzer;

    @Inject
    private MCPCallContext callContext;

    @Inject
    private DelegationContext delegationContext;

    @Inject
    private DelegationConfiguration delegationConfiguration;

    @Inject
    private AuthorizationManager authorization;

    @Inject
    private DocumentAccessBridge documentAccessBridge;

    /**
     * Checks a save of the current tool call or delegated request.
     *
     * @param document the document about to be saved, carrying the document before the change as its original
     * @return the reason to refuse the save, or {@code null} when it may proceed
     */
    public String check(XWikiDocument document)
    {
        if (document.getDocumentReference().equals(this.delegationConfiguration.getAgentUser())) {
            return AGENT_PROFILE;
        }
        Need need;
        try {
            need = getNeed(document);
        } catch (RequiredRightsException e) {
            return "The rights this page needs could not be analyzed, so it cannot be changed through this endpoint.";
        }
        return switch (need) {
            case PROGRAMMING -> "This page needs programming or administration right, so it is read-only through "
                + "this endpoint. Ask a user with that right to change it.";
            case SCRIPT -> checkScriptWrite(document);
            default -> null;
        };
    }

    /**
     * Checks a deletion of the current delegated request. Deleting creates no script, so it follows the rights like
     * any deletion; only the profile of the AI user is never deleted.
     *
     * @param document the document about to be deleted; only its reference is used
     * @return the reason to refuse the deletion, or {@code null} when it may proceed
     */
    public String checkDeletion(XWikiDocument document)
    {
        return document.getDocumentReference().equals(this.delegationConfiguration.getAgentUser()) ? AGENT_PROFILE
            : null;
    }

    /**
     * @return what the document needs before or after the change, whichever is more
     */
    private Need getNeed(XWikiDocument document) throws RequiredRightsException
    {
        boolean contentChanged = document.isContentDirty();
        XWikiDocument before = document.getOriginalDocument();
        // A document that did not exist before needed nothing; the document being saved is always analyzed.
        Need beforeNeed = before == null || before.isNew() ? Need.NOTHING : analyze(before, contentChanged);
        return max(beforeNeed, analyze(document, contentChanged));
    }

    private String checkScriptWrite(XWikiDocument document)
    {
        boolean delegated = this.delegationContext.isDelegatedRequest();
        if (!this.callContext.isScriptWrite()) {
            return "This page contains scripts or needs script right: only write_document_with_script, "
                + "edit_document_with_script and write_object_with_script can change it, where "
                + (delegated ? "both you and the AI user have" : "you have") + " script right.";
        }
        if (!this.authorization.hasAccess(Right.SCRIPT, this.documentAccessBridge.getCurrentUserReference(),
            document.getDocumentReference()))
        {
            return "Changing this page needs script right on it, which "
                + (delegated ? "the AI user or you do" : "you do") + " not have.";
        }
        return null;
    }

    private Need analyze(XWikiDocument document, boolean contentChanged) throws RequiredRightsException
    {
        Need need = Need.NOTHING;
        for (RequiredRightAnalysisResult result : this.analyzer.analyze(document)) {
            // The results of the content and the title are reported on the document itself.
            if (contentChanged || result.getEntityReference().getType() != EntityType.DOCUMENT) {
                for (RequiredRight right : result.getRequiredRights()) {
                    need = max(need, toNeed(right));
                }
            }
        }
        return need;
    }

    private Need toNeed(RequiredRight right)
    {
        if (right.getRight() == Right.ADMIN) {
            return Need.PROGRAMMING;
        }
        if (right.getRight() == Right.SCRIPT) {
            return Need.SCRIPT;
        }
        if (right.getRight() == Right.PROGRAM) {
            // A result that needs a review (a script macro such as Velocity, or an analysis that failed) cannot tell
            // script from programming right.
            return right.isManualReviewNeeded() ? Need.SCRIPT : Need.PROGRAMMING;
        }
        return Need.NOTHING;
    }

    private static Need max(Need first, Need second)
    {
        return first.compareTo(second) >= 0 ? first : second;
    }
}
