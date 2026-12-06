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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Calls the MCP endpoint of a wiki the way an MCP client does: JSON-RPC requests posted to the endpoint URL, with
 * the credentials of a wiki user.
 *
 * @version $Id$
 */
final class MCPClient
{
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final HttpClient httpClient = HttpClient.newHttpClient();

    private final String endpointURL;

    /**
     * @param restURL the base URL of the REST API of the wiki under test, as the test reaches it
     * @param wiki the wiki whose endpoint to call
     */
    MCPClient(String restURL, String wiki)
    {
        this.endpointURL = restURL + (restURL.endsWith("/") ? "" : "/") + "wikis/" + wiki + "/aiLLM/mcp";
    }

    /**
     * The answer of the endpoint to one request.
     *
     * @param status the HTTP status
     * @param body the body, a JSON-RPC response when the request was served
     */
    record Answer(int status, String body)
    {
        /**
         * @return the names of the tools of a {@code tools/list} response
         */
        List<String> toolNames() throws IOException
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
    Answer listTools(String user, String password) throws IOException, InterruptedException
    {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(this.endpointURL))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"));
        if (user != null) {
            String credentials = user + ":" + password;
            request.header("Authorization",
                "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8)));
        }
        HttpResponse<String> response = this.httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Answer(response.statusCode(), response.body());
    }
}
