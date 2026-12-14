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

import org.xwiki.contrib.llm.openai.ChatCompletionRequest;
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.contrib.llm.openai.StreamOptions;

/**
 * Adapts the chat request of a client to the configuration of a model before it is sent to the AI server.
 * <p>
 * The configured reasoning effort replaces the one of the request so that administrators can limit the cost of
 * reasoning models; without one, the request's value is sent. A fixed reasoning effort of a request, which only a
 * filter can set, is sent as it is. The messages are sent with their role and content only: the other properties of a
 * chat message are XWiki's own ({@link ChatMessage#getSentUserMessage()}, for instance), a client may send them back,
 * and AI servers that check the request strictly refuse them.
 *
 * @version $Id$
 * @since 1.0.2
 */
final class ChatRequestAdapter
{
    private final String model;

    private final String reasoningEffort;

    /**
     * @param model the name of the model on the AI server
     * @param reasoningEffort the reasoning effort configured for the model, or {@code null} for none
     */
    ChatRequestAdapter(String model, String reasoningEffort)
    {
        this.model = model;
        this.reasoningEffort = reasoningEffort;
    }

    /**
     * @param request the request of the client, which is not modified
     * @param stream whether the answer is streamed
     * @param supportsUsage whether the AI server accepts the stream option asking for the token usage
     * @return the request to send to the AI server
     */
    ChatCompletionRequest adapt(ChatCompletionRequest request, boolean stream, boolean supportsUsage)
    {
        ChatCompletionRequest.Builder builder = request.but()
            .model(this.model)
            .stream(stream);
        if (request.messages() != null) {
            builder.messages(request.messages().stream()
                .map(message -> new ChatMessage(message.getRole(), message.getContent())).toList());
        }
        boolean fixed = request.fixedReasoningEffort() && request.reasoningEffort() != null;
        if (this.reasoningEffort != null && !fixed) {
            builder.reasoningEffort(this.reasoningEffort);
        }
        if (stream && supportsUsage) {
            // Default usage information to true as it just makes a lot of sense to have it.
            builder.streamOptions(new StreamOptions(true));
        } else {
            // Remove streaming options as they should only be set when stream is set to true.
            builder.streamOptions(null);
        }
        return builder.build();
    }
}
