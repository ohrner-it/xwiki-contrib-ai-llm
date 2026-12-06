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

import java.util.ArrayList;
import java.util.List;

import javax.inject.Inject;
import javax.inject.Singleton;

import org.xwiki.component.annotation.Component;
import org.xwiki.platform.security.requiredrights.RequiredRight;
import org.xwiki.platform.security.requiredrights.RequiredRightAnalysisResult;
import org.xwiki.platform.security.requiredrights.RequiredRightAnalyzer;
import org.xwiki.platform.security.requiredrights.RequiredRightsException;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.Right;

import com.xpn.xwiki.doc.XWikiDocument;

/**
 * Decides whether a delegated request may save or delete a document. The AI user saves as itself, so it becomes the
 * author whose rights the scripts of the document run with afterwards; a document that needs more than the AI user may
 * grant would lose rights or break. XWiki's required rights analysis of the document before and after the change
 * decides:
 * <ul>
 *   <li>A document that needs programming or administration right before or after the change is read-only.</li>
 *   <li>A document that needs script right before or after the change can be changed only through the tools with script
 *       ({@link DelegationContext#runAsScriptWrite}), and only where the AI user and the principal both have script
 *       right. An analysis that needs a review (it cannot tell whether script right is needed, or whether script
 *       right is enough) refuses the change, unless the configuration counts such a result as needing script right
 *       ({@link DelegationConfiguration#isAmbiguousAnalysisScript}).</li>
 *   <li>The profile of the AI user is never changed, nor deleted ({@link #checkDeletion}); other deletions follow the
 *       rights of the AI user and the principal.</li>
 * </ul>
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component(roles = DelegationWriteGuard.class)
@Singleton
public class DelegationWriteGuard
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

        /** Script right according to an analysis that needs a review. */
        UNCLEAR_SCRIPT,

        /** Programming or administration right. */
        PROGRAMMING
    }

    private static final String AGENT_PROFILE =
        "The profile of the AI user cannot be changed or deleted through this endpoint.";

    @Inject
    private RequiredRightAnalyzer<XWikiDocument> analyzer;

    @Inject
    private DelegationContext context;

    @Inject
    private DelegationConfiguration configuration;

    @Inject
    private AuthorizationManager authorization;

    /**
     * Checks a save of the current delegated request.
     *
     * @param document the document about to be saved, carrying the document before the change as its original
     * @return the reason to refuse the save, or {@code null} when it may proceed
     */
    public String check(XWikiDocument document)
    {
        if (document.getDocumentReference().equals(this.configuration.getAgentUser())) {
            return AGENT_PROFILE;
        }
        Need need;
        try {
            need = getNeed(document);
        } catch (RequiredRightsException e) {
            return "The rights this page needs could not be analyzed, so it cannot be changed through this endpoint.";
        }
        return switch (need) {
            case UNCLEAR_SCRIPT -> "It cannot be determined whether this page needs script right, so it cannot be "
                + "changed through this endpoint. Ask a user with script right to change it.";
            case PROGRAMMING -> "This page needs programming or administration right, so it is read-only through "
                + "this endpoint. Ask a user with that right to change it.";
            case SCRIPT -> checkScriptWrite(document);
            default -> null;
        };
    }

    /**
     * Checks a deletion of the current delegated request. Deleting creates no script, so it follows the rights of the
     * AI user and the principal like any deletion; only the profile of the AI user is never deleted.
     *
     * @param document the document about to be deleted; only its reference is used
     * @return the reason to refuse the deletion, or {@code null} when it may proceed
     */
    public String checkDeletion(XWikiDocument document)
    {
        return document.getDocumentReference().equals(this.configuration.getAgentUser()) ? AGENT_PROFILE : null;
    }

    /**
     * @return what the document needs before or after the change, whichever is more; an analysis needing a review
     *     counts as needing script right when the configuration says so
     */
    private Need getNeed(XWikiDocument document) throws RequiredRightsException
    {
        XWikiDocument before = document.getOriginalDocument();
        // A document that did not exist before needed nothing; the document being saved is always analyzed.
        Need need = max(before == null || before.isNew() ? Need.NOTHING : analyze(before), analyze(document));
        if (need == Need.UNCLEAR_SCRIPT && this.configuration.isAmbiguousAnalysisScript()) {
            need = Need.SCRIPT;
        }
        return need;
    }

    private String checkScriptWrite(XWikiDocument document)
    {
        if (!this.context.isScriptWrite()) {
            return "This page contains scripts or needs script right: only write_document_with_script, "
                + "edit_document_with_script and write_object_with_script can change it, where both you and the AI "
                + "user have script right.";
        }
        // Within a script write, the check of the AI user's script right also checks the principal's.
        if (!this.authorization.hasAccess(Right.SCRIPT, this.configuration.getAgentUser(),
            document.getDocumentReference()))
        {
            return "Changing this page needs script right on it, which the AI user or you do not have.";
        }
        return null;
    }

    private Need analyze(XWikiDocument document) throws RequiredRightsException
    {
        List<RequiredRight> rights = new ArrayList<>();
        for (RequiredRightAnalysisResult result : this.analyzer.analyze(document)) {
            rights.addAll(result.getRequiredRights());
        }
        Need need = Need.NOTHING;
        for (RequiredRight right : rights) {
            need = max(need, toNeed(right));
        }
        return need;
    }

    private Need toNeed(RequiredRight right)
    {
        if (right.getRight() == Right.ADMIN) {
            return Need.PROGRAMMING;
        }
        if (right.getRight() == Right.PROGRAM || right.getRight() == Right.SCRIPT) {
            // The analysis cannot always tell script from programming right (Velocity), nor whether script right is
            // needed at all: such a result needs a review, which the configuration may settle as script right.
            if (right.isManualReviewNeeded()) {
                return Need.UNCLEAR_SCRIPT;
            }
            return right.getRight() == Right.PROGRAM ? Need.PROGRAMMING : Need.SCRIPT;
        }
        return Need.NOTHING;
    }

    private static Need max(Need first, Need second)
    {
        return first.compareTo(second) >= 0 ? first : second;
    }
}
