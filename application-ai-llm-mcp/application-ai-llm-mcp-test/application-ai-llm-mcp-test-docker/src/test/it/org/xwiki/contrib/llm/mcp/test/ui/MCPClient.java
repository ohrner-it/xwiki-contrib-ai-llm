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
package org.xwiki.contrib.llm.mcp.test.ui;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Calls the MCP endpoint of a wiki the way an MCP client does: JSON-RPC requests posted to the endpoint URL, with
 * the credentials of a wiki user.
 *
 * @version $Id$
 */
public final class MCPClient
{
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final HttpClient httpClient = HttpClient.newHttpClient();

    private final String endpointURL;

    /**
     * @param restURL the base URL of the REST API of the wiki under test, as the test reaches it
     * @param wiki the wiki whose endpoint to call
     */
    public MCPClient(String restURL, String wiki)
    {
        this(restURL, wiki, "aiLLM/mcp");
    }

    /**
     * @param restURL the base URL of the REST API of the wiki under test, as the test reaches it
     * @param wiki the wiki whose endpoint to call
     * @param endpointPath the path of the endpoint below the wiki, e.g. {@code aiLLM/delegated/mcp}
     */
    public MCPClient(String restURL, String wiki, String endpointPath)
    {
        this.endpointURL = restURL + (restURL.endsWith("/") ? "" : "/") + "wikis/" + wiki + "/" + endpointPath;
    }

    /**
     * The answer of the endpoint to one request.
     *
     * @param status the HTTP status
     * @param body the body, a JSON-RPC response when the request was served
     */
    public record Answer(int status, String body)
    {
        /**
         * @return the text of the first content block of a {@code tools/call} response
         */
        public String toolText() throws IOException
        {
            return OBJECT_MAPPER.readTree(this.body).path("result").path("content").path(0).path("text").asText();
        }

        /**
         * @return whether a {@code tools/call} response is an error result
         */
        public boolean isToolError() throws IOException
        {
            return OBJECT_MAPPER.readTree(this.body).path("result").path("isError").asBoolean(false);
        }

        /**
         * @return the names of the tools of a {@code tools/list} response
         */
        public List<String> toolNames() throws IOException
        {
            List<String> names = new ArrayList<>();
            for (JsonNode tool : OBJECT_MAPPER.readTree(this.body).path("result").path("tools")) {
                names.add(tool.path("name").asText());
            }
            return names;
        }
    }

    /**
     * Lists the tools of the endpoint.
     *
     * @param user the user to authenticate as, or {@code null} to call as a guest
     * @param password the password of the user
     * @return the answer of the endpoint
     */
    public Answer listTools(String user, String password) throws IOException, InterruptedException
    {
        return post(user, password, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}");
    }

    /**
     * Calls a tool of the endpoint.
     *
     * @param user the user to authenticate as, or {@code null} to call as a guest
     * @param password the password of the user
     * @param tool the tool name
     * @param arguments the arguments of the call
     * @return the answer of the endpoint
     */
    public Answer callTool(String user, String password, String tool, Map<String, Object> arguments)
        throws IOException, InterruptedException
    {
        Map<String, Object> request = Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/call",
            "params", Map.of("name", tool, "arguments", arguments));
        return post(user, password, OBJECT_MAPPER.writeValueAsString(request));
    }

    private Answer post(String user, String password, String body) throws IOException, InterruptedException
    {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(this.endpointURL))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (user != null) {
            String credentials = user + ":" + password;
            request.header("Authorization",
                "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8)));
        }
        HttpResponse<String> response = this.httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Answer(response.statusCode(), response.body());
    }
}
