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
package org.xwiki.contrib.llm.internal;

import java.util.List;
import java.util.stream.Collectors;

import javax.annotation.Priority;
import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.slf4j.Logger;
import org.xwiki.component.annotation.Component;
import org.xwiki.component.manager.ComponentLookupException;
import org.xwiki.component.manager.ComponentManager;
import org.xwiki.contrib.llm.ChatModelManager;
import org.xwiki.contrib.llm.ChatRequestFilter;
import org.xwiki.contrib.llm.ChatRequestFilterBuilder;
import org.xwiki.contrib.llm.GPTAPIException;
import org.xwiki.contrib.llm.HybridSearchParameters;
import org.xwiki.model.reference.EntityReference;
import org.xwiki.model.reference.LocalDocumentReference;
import org.xwiki.user.CurrentUserReference;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;

/**
 * Builds a {@link ChatRequestFilter} from an object that contains its configuration.
 *
 * @version $Id$
 * @since 0.3
 */
@Component(roles = { ChatRequestFilterBuilder.class, RAGChatRequestFilterBuilder.class })
@Singleton
// The RAG filter should be applied towards the end of the filter chain, so give it a high priority (low values are
// first).
@Priority(10000)
@Named("rag")
public class RAGChatRequestFilterBuilder implements ChatRequestFilterBuilder
{
    private static final List<String> AI_CODE_SPACE = List.of("AI", "Code");

    private static final LocalDocumentReference CLASS_REFERENCE =
        new LocalDocumentReference(AI_CODE_SPACE, "RAGChatRequestFilterClass");

    private static final LocalDocumentReference SHEET_REFERENCE =
        new LocalDocumentReference(AI_CODE_SPACE, "RAGChatRequestFilterSheet");

    private static final String COLLECTIONS_FIELD = "collections";

    private static final String REWRITE_QUESTIONS_FIELD = "rewriteQuestions";

    @Inject
    @Named("context")
    private Provider<ComponentManager> componentManagerProvider;

    @Inject
    private Logger logger;

    // A provider, as the chat models use this builder.
    @Inject
    private Provider<ChatModelManager> chatModelManagerProvider;

    @Override
    public List<ChatRequestFilter> build(BaseObject object)
    {
        RAGChatRequestFilter filter = createFilter(object);
        return filter == null ? List.of() : List.of(filter);
    }

    /**
     * @param model the identifier of the model, as in a chat request
     * @param document the page of the model
     * @return the RAG filter of the model: the one of the running model, which passes requests on to the model and can
     *     have it rewrite questions; when the model is not running or the current user may not use it, the one
     *     configured on the page, whose rewriting of questions fails for that reason; {@code null} when the model has
     *     none, or one without collections or with an invalid configuration
     * @since 1.0.2
     */
    public RAGChatRequestFilter getModelFilter(String model, XWikiDocument document)
    {
        try {
            return this.chatModelManagerProvider.get()
                .getModel(model, CurrentUserReference.INSTANCE,
                    document.getDocumentReference().getWikiReference().getName())
                .getFilter(RAGChatRequestFilter.class).orElse(null);
        } catch (GPTAPIException e) {
            RAGChatRequestFilter filter = buildFilter(document);
            return filter == null ? null : filter.withUnavailableModel(e.getMessage());
        }
    }

    /**
     * @param document the page of a model
     * @return the RAG filter configured on the page, as it is used for the model, or {@code null} when the page has
     *     none, or one without collections or with an invalid configuration
     */
    public RAGChatRequestFilter buildFilter(XWikiDocument document)
    {
        BaseObject object = document.getXObject(CLASS_REFERENCE);
        return object == null ? null : createFilter(object);
    }

    private RAGChatRequestFilter createFilter(BaseObject object)
    {
        List<?> rawCollections = object.getListValue(COLLECTIONS_FIELD);
        // Safe cast since the field is defined as a list of strings.
        List<String> collections = rawCollections.stream()
            .map(o -> (String) o)
            .collect(Collectors.toList());
        String contextPrompt = object.getLargeStringValue("contextPrompt");
        String chunkTemplate = object.getLargeStringValue("chunkTemplate");
        HybridSearchParameters searchParameters;
        try {
            // The limits count pages: the filter sets it whatever is given here.
            searchParameters = new HybridSearchParameters(object.getIntValue("maxResults"),
                object.getIntValue("maxKeywordResults"), null, object.getDoubleValue("minSemanticScore"), false);
        } catch (IllegalArgumentException e) {
            this.logger.error("Invalid configuration of the RAG chat request filter [{}]: [{}]", object.getReference(),
                e.getMessage());
            return null;
        }
        // Only return a filter if there are collections to filter on.
        try {
            return collections.isEmpty() ? null
                : new RAGChatRequestFilter(collections, searchParameters, contextPrompt, chunkTemplate,
                    object.getIntValue("maxSearchResultsLength"), getQuestionRewriting(object),
                    object.getIntValue("keepSearchResults") == 1,
                    object.getDocumentReference().getWikiReference(),
                    this.componentManagerProvider.get());
        } catch (ComponentLookupException e) {
            this.logger.error("Error building RAG chat request filter for [{}]", object.getReference(), e);
        }
        return null;
    }

    private static QuestionRewriting getQuestionRewriting(BaseObject object)
    {
        return new QuestionRewriting(object.getIntValue(REWRITE_QUESTIONS_FIELD) == 1,
            object.getStringValue("rewriteReasoningEffort"), object.getLargeStringValue("rewritingInstruction"));
    }

    @Override
    public EntityReference getClassReference()
    {
        return CLASS_REFERENCE;
    }

    @Override
    public EntityReference getSheetReference()
    {
        return SHEET_REFERENCE;
    }
}
