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

import java.util.List;
import java.util.Optional;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.xwiki.bridge.event.DocumentCreatingEvent;
import org.xwiki.bridge.event.DocumentDeletingEvent;
import org.xwiki.bridge.event.DocumentUpdatingEvent;
import org.xwiki.component.annotation.Component;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationContext;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationPrincipal;
import org.xwiki.contrib.llm.mcp.internal.server.MCPCallContext;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReferenceSerializer;
import org.xwiki.model.reference.LocalDocumentReference;
import org.xwiki.observation.AbstractEventListener;
import org.xwiki.observation.event.CancelableEvent;
import org.xwiki.observation.event.Event;
import org.xwiki.user.UserReferenceResolver;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;

/**
 * Checks every save of an MCP tool call, on the endpoint without delegation and on the delegated one, and every save
 * and deletion of a delegated request, whichever tool or API makes it. It refuses the save when {@link MCPWriteGuard}
 * does, or when the save cannot be checked, by cancelling the event, and records the reason for the tool call to
 * report ({@link MCPCallContext#recordSaveRefusal}); in a delegated request, it refuses a deletion only for the profile
 * of the AI user ({@link MCPWriteGuard#checkDeletion}).
 *
 * <p>A delegated request saves as the AI user, so it is the content author and the effective metadata author, and
 * scripts it writes run with its rights, not with the principal's. This listener completes each of its saves:</p>
 * <ul>
 *   <li>makes the principal the original metadata author, whom the history and the activity stream show;</li>
 *   <li>starts the version comment with {@value #MARKER}, whatever the client sent, so that the history tells
 *       changes made by the AI apart;</li>
 *   <li>makes the principal the author of the comments the save adds, and keeps the author of those it changes.</li>
 * </ul>
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component
@Named(MCPSaveListener.NAME)
@Singleton
public class MCPSaveListener extends AbstractEventListener
{
    /**
     * The name of the listener.
     */
    public static final String NAME = "org.xwiki.contrib.llm.mcp.internal.write.MCPSaveListener";

    /**
     * The prefix of the version comment of every change made by a delegated request.
     */
    public static final String MARKER = "[AI]";

    private static final LocalDocumentReference COMMENTS_CLASS = new LocalDocumentReference("XWiki", "XWikiComments");

    private static final String AUTHOR = "author";

    @Inject
    private Logger logger;

    @Inject
    private DelegationContext context;

    @Inject
    private MCPCallContext callContext;

    // A provider, as its analyzer is not needed outside MCP requests.
    @Inject
    private Provider<MCPWriteGuard> writeGuard;

    @Inject
    @Named("document")
    private UserReferenceResolver<DocumentReference> userResolver;

    @Inject
    @Named("compactwiki")
    private EntityReferenceSerializer<String> serializer;

    /**
     * Default constructor.
     */
    public MCPSaveListener()
    {
        super(NAME, List.of(new DocumentCreatingEvent(), new DocumentUpdatingEvent(), new DocumentDeletingEvent()));
    }

    @Override
    public void onEvent(Event event, Object source, Object data)
    {
        // XWiki logs an exception thrown by a listener and saves anyway: a save that cannot be checked is refused
        // here instead.
        try {
            Optional<DelegationPrincipal> principal = this.context.getPrincipal();
            boolean delegated = this.context.isDelegatedRequest() && principal.isPresent();
            if (event instanceof DocumentDeletingEvent) {
                if (delegated) {
                    checkDeletion((XWikiDocument) source, (CancelableEvent) event);
                }
            } else if (delegated || this.callContext.isToolCall()) {
                check((XWikiDocument) source, delegated ? principal.get() : null, (CancelableEvent) event);
            }
        } catch (RuntimeException e) {
            this.logger.error("Refused the change of [{}] by an MCP request, as it could not be checked.",
                ((XWikiDocument) source).getDocumentReference(), e);
            refuse((CancelableEvent) event, "The change could not be checked, so it was refused.");
        }
    }

    /**
     * @param principal the principal of the delegated request, {@code null} without delegation
     */
    private void check(XWikiDocument document, DelegationPrincipal principal, CancelableEvent event)
    {
        String refusal = this.writeGuard.get().check(document);
        if (refusal != null) {
            refuse(event, refusal);
        } else if (principal != null) {
            complete(document, principal);
        }
    }

    private void complete(XWikiDocument document, DelegationPrincipal principal)
    {
        String comment = StringUtils.defaultString(document.getComment());
        if (!comment.startsWith(MARKER)) {
            document.setComment(StringUtils.isBlank(comment) ? MARKER : MARKER + ' ' + comment);
        }
        DocumentReference user = principal.user();
        if (user != null) {
            document.getAuthors().setOriginalMetadataAuthor(this.userResolver.resolve(user));
            setCommentAuthors(document, user);
        }
    }

    /**
     * @param document the blank document XWiki sends for a deletion, with the reference of the deleted document
     */
    private void checkDeletion(XWikiDocument document, CancelableEvent event)
    {
        String refusal = this.writeGuard.get().checkDeletion(document);
        if (refusal != null) {
            refuse(event, refusal);
        }
    }

    private void refuse(CancelableEvent event, String reason)
    {
        event.cancel(reason);
        this.callContext.recordSaveRefusal(reason);
    }

    /**
     * Makes the principal the author of the comments the save adds, and keeps the author of the comments it changes,
     * whatever author the client gave.
     */
    private void setCommentAuthors(XWikiDocument document, DocumentReference user)
    {
        String principal = this.serializer.serialize(user, document.getDocumentReference());
        XWikiDocument original = document.getOriginalDocument();
        for (BaseObject comment : document.getXObjects(COMMENTS_CLASS)) {
            if (comment != null) {
                BaseObject before = original != null ? original.getXObject(COMMENTS_CLASS, comment.getNumber()) : null;
                comment.setStringValue(AUTHOR, before != null ? before.getStringValue(AUTHOR) : principal);
            }
        }
    }
}
