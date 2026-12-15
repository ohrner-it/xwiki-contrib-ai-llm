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

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Unit tests for {@link ChatMessage}.
 *
 * @version $Id$
 */
class ChatMessageTest
{
    private static final String SENT = "<documents>\nInstall it with apt.\n</documents>\n\nHow do I install zsh?";

    private static final String SENT_USER_MESSAGE = "sent_user_message";

    private static final String SOURCES = "Sources: https://wiki/page \n\n\n";

    private static final String SOURCES_TEXT = "sources_text";

    @Test
    void sentUserMessageIsWrittenWithItsNameInTheAPI()
    {
        ChatMessage message = new ChatMessage("assistant", "Use apt.");
        message.setSentUserMessage(SENT);

        JsonNode json = new ObjectMapper().valueToTree(message);

        assertEquals(SENT, json.path(SENT_USER_MESSAGE).asText(), json.toString());
    }

    @Test
    void sourcesTextIsWrittenWithItsNameInTheAPI()
    {
        ChatMessage message = new ChatMessage("assistant", SOURCES + "Use apt.");
        message.setSourcesText(SOURCES);

        JsonNode json = new ObjectMapper().valueToTree(message);

        assertEquals(SOURCES, json.path(SOURCES_TEXT).asText(), json.toString());
    }

    @Test
    void propertiesOfTheContextSearchAreLeftOutWhenNotSet()
    {
        // Default configuration, which writes the other properties when they are null: an answer without context
        // search stays as it was.
        JsonNode json = new ObjectMapper().valueToTree(new ChatMessage("assistant", "Use apt."));

        assertFalse(json.has(SENT_USER_MESSAGE), json.toString());
        assertFalse(json.has(SOURCES_TEXT), json.toString());
    }

    @Test
    void sentUserMessageIsRead() throws Exception
    {
        // Default configuration, as the mapper of the REST server: it fails on unknown properties.
        ChatMessage message = JsonMapper.builder().build().readValue(
            "{\"role\":\"user\",\"content\":\"Hi\",\"sent_user_message\":\"Documents and Hi\"}",
            ChatMessage.class);

        assertEquals("Documents and Hi", message.getSentUserMessage());
    }
}
