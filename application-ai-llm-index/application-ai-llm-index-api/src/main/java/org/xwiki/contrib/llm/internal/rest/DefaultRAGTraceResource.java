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
package org.xwiki.contrib.llm.internal.rest;

import java.util.List;
import java.util.Map;

import javax.inject.Inject;
import javax.inject.Named;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.xwiki.component.annotation.Component;
import org.xwiki.contrib.llm.CollectionManager;
import org.xwiki.contrib.llm.HybridSearchParameters;
import org.xwiki.contrib.llm.IndexException;
import org.xwiki.contrib.llm.internal.RAGChatRequestFilter;
import org.xwiki.contrib.llm.internal.RAGChatRequestFilterBuilder;
import org.xwiki.contrib.llm.rest.RAGTrace;
import org.xwiki.contrib.llm.rest.RAGTraceRequest;
import org.xwiki.contrib.llm.rest.RAGTraceResource;
import org.xwiki.localization.ContextualLocalizationManager;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.DocumentReferenceResolver;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.rest.XWikiResource;
import org.xwiki.rest.XWikiRestException;
import org.xwiki.security.SecurityConfiguration;
import org.xwiki.security.authorization.ContextualAuthorizationManager;
import org.xwiki.security.authorization.Right;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiDocument;

/**
 * Default implementation of {@link RAGTraceResource}.
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component
@Named("org.xwiki.contrib.llm.internal.rest.DefaultRAGTraceResource")
public class DefaultRAGTraceResource extends XWikiResource implements RAGTraceResource
{
    private static final String TRANSLATION_PREFIX = "llm.rag.trace.error.";

    @Inject
    @Named("rag")
    private RAGChatRequestFilterBuilder filterBuilder;

    @Inject
    private CollectionManager collectionManager;

    @Inject
    private ContextualAuthorizationManager authorization;

    @Inject
    private DocumentReferenceResolver<String> documentReferenceResolver;

    @Inject
    private ContextualLocalizationManager localization;

    @Inject
    // Not named securityConfiguration, which would hide the field of the parent class.
    private SecurityConfiguration llmSecurityConfiguration;

    @Override
    public Response trace(String wikiName, RAGTraceRequest request) throws XWikiRestException
    {
        // The model, its collections and the translations of the messages are in the wiki of the request.
        XWikiContext context = getXWikiContext();
        String currentWiki = context.getWikiId();
        try {
            context.setWikiId(wikiName);
            return traceInWiki(wikiName, request);
        } finally {
            context.setWikiId(currentWiki);
        }
    }

    private Response traceInWiki(String wikiName, RAGTraceRequest request) throws XWikiRestException
    {
        try {
            DocumentReference modelReference = getModelReference(wikiName, request);
            RAGChatRequestFilter filter = getAllowedFilter(modelReference, request);
            HybridSearchParameters parameters = getSearchParameters(filter.getSearchParameters(), request);
            RAGChatRequestFilter traced = filter.withSearchParameters(parameters)
                .withMaxSearchResultsLength(getMaxSearchResultsLength(filter, request));
            if (request.rewriteQuestions() != null) {
                traced = traced.withQuestionRewriting(request.rewriteQuestions());
            }
            if (request.rewritingInstruction() != null) {
                traced = traced.withRewritingInstruction(request.rewritingInstruction());
            }
            return Response.ok(trace(traced, request, modelReference), MediaType.APPLICATION_JSON).build();
        } catch (TraceError error) {
            String message =
                this.localization.getTranslationPlain(TRANSLATION_PREFIX + error.reason, error.parameters);
            return Response.status(error.status)
                .entity(Map.of("reason", error.reason, "message", message != null ? message : error.reason))
                .type(MediaType.APPLICATION_JSON).build();
        }
    }

    private RAGTrace trace(RAGChatRequestFilter filter, RAGTraceRequest request, DocumentReference modelReference)
        throws TraceError
    {
        try {
            return filter.trace(request.toChatCompletionRequest());
        } catch (IndexException e) {
            getLogger().warn("Failed to trace the RAG filter of the model [{}]", modelReference, e);
            throw new TraceError(Response.Status.INTERNAL_SERVER_ERROR, "SEARCH_FAILED",
                ExceptionUtils.getRootCauseMessage(e));
        }
    }

    /**
     * @return the page of the model of the request
     */
    private DocumentReference getModelReference(String wikiName, RAGTraceRequest request) throws TraceError
    {
        if (request == null || request.model() == null || request.model().isBlank() || request.messages() == null) {
            throw new TraceError(Response.Status.BAD_REQUEST, "INVALID_REQUEST");
        }
        return this.documentReferenceResolver.resolve(request.model(), new WikiReference(wikiName));
    }

    /**
     * @return the RAG filter of the model of the request, when the current user may trace it
     */
    private RAGChatRequestFilter getAllowedFilter(DocumentReference modelReference, RAGTraceRequest request)
        throws TraceError, XWikiRestException
    {
        if (!this.authorization.hasAccess(Right.EDIT, modelReference)) {
            throw new TraceError(Response.Status.FORBIDDEN, "FORBIDDEN_MODEL", request.model());
        }
        RAGChatRequestFilter filter = getFilter(request.model(), modelReference);
        if (filter == null) {
            throw new TraceError(Response.Status.NOT_FOUND, "NO_FILTER", request.model());
        }
        String forbiddenCollection = getForbiddenCollection(filter.getCollections());
        if (forbiddenCollection != null) {
            throw new TraceError(Response.Status.FORBIDDEN, "FORBIDDEN_COLLECTION", forbiddenCollection);
        }
        return filter;
    }

    /**
     * @return the search parameters of the filter, with those the request replaces
     */
    private HybridSearchParameters getSearchParameters(HybridSearchParameters filterParameters,
        RAGTraceRequest request) throws TraceError
    {
        int limitSemantic = request.limitSemanticResults() != null ? request.limitSemanticResults()
            : filterParameters.limitSemanticSimilarity();
        int limitKeyword = request.limitKeywordResults() != null ? request.limitKeywordResults()
            : filterParameters.limitKeywordSearch();
        // In this case, a limit of 0 or less means no search, not an unlimited one.
        int configuredLimit = this.llmSecurityConfiguration.getQueryItemsLimit();
        if (configuredLimit > 0 && Math.max(limitSemantic, limitKeyword) > configuredLimit) {
            // As a string, which the message does not format with digit grouping.
            throw new TraceError(Response.Status.BAD_REQUEST, "LIMIT_TOO_HIGH", String.valueOf(configuredLimit));
        }
        double minSemanticScore = request.minSemanticScore() != null ? request.minSemanticScore()
            : filterParameters.minSemanticScore();
        try {
            return new HybridSearchParameters(limitSemantic, limitKeyword, filterParameters.locale(),
                minSemanticScore, filterParameters.limitsCountPages());
        } catch (IllegalArgumentException e) {
            throw new TraceError(Response.Status.BAD_REQUEST, "INVALID_MIN_SCORE");
        }
    }

    /**
     * @return the maximum length of the search results of the filter, or the one of the request; 0 for no maximum
     */
    private static Integer getMaxSearchResultsLength(RAGChatRequestFilter filter, RAGTraceRequest request)
        throws TraceError
    {
        Integer result = request.maxSearchResultsLength();
        if (result == null) {
            result = filter.getMaxSearchResultsLength();
        } else if (result < 0) {
            throw new TraceError(Response.Status.BAD_REQUEST, "INVALID_MAX_LENGTH");
        }
        return result;
    }

    /**
     * @return the RAG filter of the model, see {@link RAGChatRequestFilterBuilder#getModelFilter(String, XWikiDocument)}
     */
    private RAGChatRequestFilter getFilter(String model, DocumentReference modelReference) throws XWikiRestException
    {
        XWikiContext context = getXWikiContext();
        try {
            return this.filterBuilder.getModelFilter(model, context.getWiki().getDocument(modelReference, context));
        } catch (XWikiException e) {
            throw new XWikiRestException(String.format("Failed to load the model page [%s].", modelReference), e);
        }
    }

    /**
     * @return a collection of the given ones whose page exists and that the current user may not edit, or
     *     {@code null} when there is none
     */
    private String getForbiddenCollection(List<String> collections) throws XWikiRestException
    {
        XWikiContext context = getXWikiContext();
        for (String collection : collections) {
            DocumentReference reference = this.collectionManager.getDocumentReference(collection);
            try {
                if (context.getWiki().exists(reference, context)
                    && !this.authorization.hasAccess(Right.EDIT, reference))
                {
                    return collection;
                }
            } catch (XWikiException e) {
                throw new XWikiRestException(String.format("Failed to check the collection page [%s].", reference), e);
            }
        }
        return null;
    }

    /**
     * An error response: a refused request, or a failed search, with the reason that selects the translation of the
     * message.
     */
    private static final class TraceError extends Exception
    {
        private static final long serialVersionUID = 1L;

        private final transient Response.Status status;

        private final String reason;

        private final transient Object[] parameters;

        TraceError(Response.Status status, String reason, Object... parameters)
        {
            super(reason);
            this.status = status;
            this.reason = reason;
            this.parameters = parameters;
        }
    }
}
