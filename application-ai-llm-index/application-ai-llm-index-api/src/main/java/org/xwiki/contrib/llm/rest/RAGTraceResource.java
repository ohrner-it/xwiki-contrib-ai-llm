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

import javax.ws.rs.Consumes;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;

import org.xwiki.rest.XWikiRestException;
import org.xwiki.stability.Unstable;

/**
 * Traces how the RAG filter of a model handles a chat request, without the answer of the model: the rewriting of the
 * question when it is on, which calls the model, the search in the collections of the filter step by step, and the
 * messages the model would receive. For checking the configuration of the filter and of its collections.
 *
 * @version $Id$
 * @since 1.0.2
 */
@Unstable
@Path("/wikis/{wikiName}/aiLLM/v1/rag-trace")
public interface RAGTraceResource
{
    /**
     * Trace the RAG filter of a model for a chat request. Requires edit right on the page of the model and on the
     * pages of the existing collections of the filter. The search runs with the rights of the current user, like the
     * search of the filter during a chat. The rewriting of the question uses the running model, as the current user,
     * who must be allowed to use it; otherwise the rewriting fails and the last message is searched, as in a chat
     * when the rewriting fails. The trace fails when the search throws an exception or when an embedding
     * model of the collections cannot be loaded, where the chat goes on without the results of that search. Errors
     * that the Solr connector only logs, e.g. an unreachable embedding server or Solr, show up as missing results, as
     * in the chat.
     *
     * @param wikiName the wiki in which the model is configured
     * @param request the model, the messages of the chat request and, optionally, other settings of the filter
     * @return a {@link RAGTrace} with status 200; otherwise an object with a {@code message}: with status 400 for an
     *     invalid request, 403 without edit right on the model or on one of its collections, 404 when the model has
     *     no active RAG filter, 500 when the search fails
     * @throws XWikiRestException if the page of the model cannot be loaded
     */
    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    Response trace(@PathParam("wikiName") String wikiName, RAGTraceRequest request) throws XWikiRestException;
}
