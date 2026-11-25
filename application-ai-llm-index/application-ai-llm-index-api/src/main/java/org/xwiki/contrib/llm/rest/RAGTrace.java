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

import org.xwiki.contrib.llm.HybridSearchTrace;
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.stability.Unstable;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * How the RAG filter of a model handles a chat request, see {@link RAGTraceResource}.
 *
 * @param search the search in the collections of the filter for the content of the last message of the request, or
 *     {@code null} when the request has no message or the last message has no text
 * @param messages the messages of the request after the RAG filter: the messages of the request with the context
 *     prompt and the search results as first message; this is what the model receives, unless other filters follow
 *     the RAG filter
 * @version $Id$
 * @since 1.0.2
 */
@Unstable
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record RAGTrace(HybridSearchTrace search, List<ChatMessage> messages)
{
}
