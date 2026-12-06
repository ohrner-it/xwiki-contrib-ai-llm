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
package org.xwiki.contrib.llm.mcp;

import javax.ws.rs.DELETE;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;

import org.xwiki.rest.XWikiRestException;
import org.xwiki.stability.Unstable;

/**
 * The delegated MCP endpoint: like {@link MCPResource}, but each request runs as a dedicated AI user on behalf of
 * the caller, with only the rights both have. It is served instead of {@link MCPResource} when delegated access is
 * configured in {@code xwiki.properties} (properties starting with {@code mcp.delegation.}); otherwise it answers
 * {@code 404}. It refuses every MCP request with {@code 503} while the self-test of delegated access fails.
 *
 * <p>Authentication, guest access and the OAuth protected resource metadata work as for {@link MCPResource}: the
 * caller authenticates as themselves, and an unauthenticated request, when the wiki allows guests, acts on behalf
 * of the guest user.</p>
 *
 * @version $Id$
 * @since 1.0.2
 */
@Unstable
@Path("/wikis/{wikiName}/aiLLM/delegated/mcp")
public interface DelegatedMCPResource
{
    /**
     * RFC 9728 OAuth 2.0 Protected Resource Metadata endpoint. Returns a JSON document that
     * identifies this MCP endpoint as a protected resource and lists the XWiki OIDC Provider as
     * the authorization server. MCP clients use this document to discover where to obtain an
     * access token.
     *
     * @param wikiName the wiki for which metadata is returned
     * @return a {@code 200 OK} response with {@code application/json} body, or {@code 404 Not Found} when
     *     {@code wikiName} is not the canonical id of an existing wiki, when the MCP endpoint of that wiki is
     *     disabled, or when the OIDC Provider is not advertised for that wiki (it is not installed, or the
     *     wiki's active authentication service is not its token bridge, so bearer tokens are not honored there)
     * @throws XWikiRestException if the response cannot be written
     */
    @GET
    @Path(".well-known/oauth-protected-resource")
    @Produces(MediaType.APPLICATION_JSON)
    Response handleGetOAuthMetadata(@PathParam("wikiName") String wikiName) throws XWikiRestException;

    /**
     * Handles MCP POST requests: tool calls, initialization handshakes, and all client-to-server messages.
     *
     * @param wikiName the wiki whose delegated MCP endpoint is called
     * @throws XWikiRestException if the request cannot be processed
     */
    @POST
    void handlePost(@PathParam("wikiName") String wikiName) throws XWikiRestException;

    /**
     * Handles MCP GET requests: SSE streams for server-initiated messages and endpoint discovery.
     *
     * @param wikiName the wiki whose delegated MCP endpoint is called
     * @throws XWikiRestException if the request cannot be processed
     */
    @GET
    void handleGet(@PathParam("wikiName") String wikiName) throws XWikiRestException;

    /**
     * Handles MCP DELETE requests: session termination.
     *
     * @param wikiName the wiki whose delegated MCP endpoint is called
     * @throws XWikiRestException if the request cannot be processed
     */
    @DELETE
    void handleDelete(@PathParam("wikiName") String wikiName) throws XWikiRestException;
}
