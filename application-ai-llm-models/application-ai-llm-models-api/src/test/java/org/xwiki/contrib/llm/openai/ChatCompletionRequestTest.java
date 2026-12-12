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
package org.xwiki.contrib.llm.openai;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link ChatCompletionRequest}.
 *
 * @version $Id$
 */
class ChatCompletionRequestTest
{
    private static final String MODEL = "gpt-5";

    private static final String LOW = "low";

    private static final ResponseFormat RESPONSE_FORMAT = new ResponseFormat("json_schema",
        new ResponseFormat.JsonSchema("answer", null, Map.of("type", "object", "properties",
            Map.of("answer", Map.of("type", "string")), "required", List.of("answer")), true));

    private static final String RESPONSE_FORMAT_JSON = """
        {"type":"json_schema","json_schema":{"name":"answer","strict":true,"schema":{"type":"object",\
        "properties":{"answer":{"type":"string"}},"required":["answer"]}}}""";

    @Test
    void readsReasoningEffort() throws Exception
    {
        // Default configuration, as the mapper of the REST server (RestletJacksonContextResolver in XWiki): it fails on
        // unknown properties.
        ObjectMapper objectMapper = JsonMapper.builder().build();

        ChatCompletionRequest request = objectMapper.readValue(
            "{\"model\":\"gpt-5\",\"messages\":[],\"reasoning_effort\":\"low\"}", ChatCompletionRequest.class);

        assertEquals(LOW, request.reasoningEffort());
    }

    @Test
    void butKeepsReasoningEffort()
    {
        ChatCompletionRequest request = ChatCompletionRequest.builder().model(MODEL).reasoningEffort(LOW).build();

        ChatCompletionRequest copy = request.but().model("other").build();

        assertEquals(LOW, copy.reasoningEffort());
    }

    @Test
    void readsResponseFormatWithJSONSchema() throws Exception
    {
        // The mapper of the REST server fails on unknown properties: a client's response_format used to be refused.
        ChatCompletionRequest request = JsonMapper.builder().build().readValue(
            "{\"model\":\"gpt-5\",\"messages\":[],\"response_format\":" + RESPONSE_FORMAT_JSON + "}",
            ChatCompletionRequest.class);

        assertEquals(RESPONSE_FORMAT, request.responseFormat());
    }

    @Test
    void readsResponseFormatWithoutSchema() throws Exception
    {
        ChatCompletionRequest request = JsonMapper.builder().build().readValue(
            "{\"model\":\"gpt-5\",\"messages\":[],\"response_format\":{\"type\":\"json_object\"}}",
            ChatCompletionRequest.class);

        assertEquals("json_object", request.responseFormat().type());
        assertNull(request.responseFormat().jsonSchema());
    }

    @Test
    void writesResponseFormatWithTheNamesOfTheAPI() throws Exception
    {
        // Configured as the request helper that sends requests to the AI server.
        ObjectMapper objectMapper =
            JsonMapper.builder().serializationInclusion(JsonInclude.Include.NON_NULL).build();

        JsonNode json = objectMapper.valueToTree(
            ChatCompletionRequest.builder().model(MODEL).responseFormat(RESPONSE_FORMAT).build());

        assertEquals(objectMapper.readTree(RESPONSE_FORMAT_JSON), json.get("response_format"));
    }

    @Test
    void butKeepsResponseFormat()
    {
        ChatCompletionRequest request =
            ChatCompletionRequest.builder().model(MODEL).responseFormat(RESPONSE_FORMAT).build();

        assertEquals(RESPONSE_FORMAT, request.but().model("other").build().responseFormat());
    }

    @Test
    void fixedReasoningEffortIsNeitherReadNorWritten() throws Exception
    {
        // A client cannot fix the reasoning effort against the one configured for the model.
        ChatCompletionRequest read = JsonMapper.builder().build().readValue(
            "{\"model\":\"gpt-5\",\"messages\":[],\"reasoning_effort\":\"high\",\"fixed_reasoning_effort\":true}",
            ChatCompletionRequest.class);
        JsonNode written = JsonMapper.builder().serializationInclusion(JsonInclude.Include.NON_NULL).build()
            .valueToTree(ChatCompletionRequest.builder().model(MODEL).reasoningEffort(LOW).fixedReasoningEffort(true)
                .build());

        assertFalse(read.fixedReasoningEffort());
        assertEquals("high", read.reasoningEffort());
        assertFalse(written.has("fixed_reasoning_effort"), written.toString());
        assertEquals(LOW, written.path("reasoning_effort").asText());
    }

    @Test
    void butKeepsTheFixedReasoningEffort()
    {
        ChatCompletionRequest request =
            ChatCompletionRequest.builder().model(MODEL).reasoningEffort(LOW).fixedReasoningEffort(true).build();

        assertTrue(request.but().model("other").build().fixedReasoningEffort());
    }
}
