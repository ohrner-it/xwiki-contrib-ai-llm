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

import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.openai.ChatCompletionRequest;
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.contrib.llm.openai.StreamOptions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link ChatRequestAdapter}.
 *
 * @version $Id$
 */
class ChatRequestAdapterTest
{
    private static final String PROVIDER_MODEL = "gpt-5";

    private static final String LOW = "low";

    private static final String HIGH = "high";

    private static ChatCompletionRequest request(String reasoningEffort)
    {
        return ChatCompletionRequest.builder()
            .model("AI.Models.GPT5")
            .messages(List.of())
            .reasoningEffort(reasoningEffort)
            .build();
    }

    @Test
    void modelIsTheOneOfTheAIServer()
    {
        assertEquals(PROVIDER_MODEL, new ChatRequestAdapter(PROVIDER_MODEL, null).adapt(request(null), false, false)
            .model());
    }

    @Test
    void configuredReasoningEffortReplacesTheRequestValue()
    {
        assertEquals(LOW, new ChatRequestAdapter(PROVIDER_MODEL, LOW).adapt(request(HIGH), false, false)
            .reasoningEffort());
    }

    @Test
    void requestReasoningEffortIsKeptWithoutConfiguredValue()
    {
        assertEquals(HIGH, new ChatRequestAdapter(PROVIDER_MODEL, null).adapt(request(HIGH), false, false)
            .reasoningEffort());
    }

    @Test
    void fixedReasoningEffortOfTheRequestReplacesTheConfiguredOne()
    {
        ChatCompletionRequest fixed = request("none").but().fixedReasoningEffort(true).build();

        assertEquals("none", new ChatRequestAdapter(PROVIDER_MODEL, LOW).adapt(fixed, false, false).reasoningEffort());
    }

    @Test
    void fixedRequestWithoutReasoningEffortGetsTheConfiguredOne()
    {
        ChatCompletionRequest fixed = request(null).but().fixedReasoningEffort(true).build();

        assertEquals(LOW, new ChatRequestAdapter(PROVIDER_MODEL, LOW).adapt(fixed, false, false).reasoningEffort());
    }

    @Test
    void messagesKeepTheirRoleAndContentOnly()
    {
        // A client can send back an answer with the properties XWiki added to it, which strict AI servers refuse.
        ChatMessage echoed = new ChatMessage("assistant", "Hello",
            List.of(new Context("c", "d", "en", "url", "text", 1.0, null)), "Role: user");
        echoed.setSentUserMessage("<documents>\ntext\n</documents>\n\nHi");
        ChatCompletionRequest request = request(null).but().messages(List.of(echoed, new ChatMessage("user", "Hi")))
            .build();

        List<ChatMessage> messages = new ChatRequestAdapter(PROVIDER_MODEL, null).adapt(request, false, false)
            .messages();

        assertEquals(List.of(new ChatMessage("assistant", "Hello"), new ChatMessage("user", "Hi")), messages);
        assertNull(messages.get(0).getMemory());
        assertNull(messages.get(0).getSentUserMessage());
        // The request of the client is not modified.
        assertEquals("Role: user", request.messages().get(0).getMemory());
    }

    @Test
    void usageIsAskedForOnlyWhenStreamingFromAServerThatSupportsIt()
    {
        ChatRequestAdapter adapter = new ChatRequestAdapter(PROVIDER_MODEL, null);
        ChatCompletionRequest withOptions = request(null).but().streamOptions(new StreamOptions(true)).build();

        ChatCompletionRequest streamed = adapter.adapt(request(null), true, true);
        assertTrue(streamed.stream());
        assertEquals(new StreamOptions(true), streamed.streamOptions());
        assertNull(adapter.adapt(withOptions, true, false).streamOptions());
        ChatCompletionRequest notStreamed = adapter.adapt(withOptions, false, true);
        assertFalse(notStreamed.stream());
        assertNull(notStreamed.streamOptions());
    }
}
