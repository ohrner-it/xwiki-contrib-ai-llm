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
package org.xwiki.contrib.llm.rest;

import java.util.List;

import org.xwiki.contrib.llm.openai.ChatCompletionRequest;
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.stability.Unstable;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * A request to trace the RAG filter of a model, see {@link RAGTraceResource}. The settings of the filter given in the
 * request replace those of the filter for this trace only.
 *
 * @param model the identifier of the model, as in a chat completion request
 * @param messages the messages of the chat request, as in a chat completion request
 * @param limitSemanticResults the number of pages the semantic search contributes, or {@code null} for the one of the
 *     filter
 * @param limitKeywordResults the number of pages the keyword search contributes, or {@code null} for the one of the
 *     filter
 * @param minSemanticScore the minimum similarity score of a result of the semantic search, between 0 and 1, or
 *     {@code null} for the one of the filter
 * @param maxSearchResultsLength the maximum length of the search results in characters, 0 for no maximum, or
 *     {@code null} for the one of the filter
 * @param rewriteQuestions whether the model rewrites the last message into search questions before the search, or
 *     {@code null} for the setting of the filter
 * @param rewritingInstruction the rewriting instruction, blank for the default one, or {@code null} for the one of
 *     the filter
 * @version $Id$
 * @since 1.0.2
 */
@Unstable
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonAutoDetect(creatorVisibility = JsonAutoDetect.Visibility.ANY)
public record RAGTraceRequest(String model, List<ChatMessage> messages, Integer limitSemanticResults,
    Integer limitKeywordResults, Double minSemanticScore, Integer maxSearchResultsLength, Boolean rewriteQuestions,
    String rewritingInstruction)
{
    /**
     * @return the chat request to trace
     */
    public ChatCompletionRequest toChatCompletionRequest()
    {
        return ChatCompletionRequest.builder().model(this.model).messages(this.messages).build();
    }
}
