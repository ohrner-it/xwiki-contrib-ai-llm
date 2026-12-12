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

import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.openai.Context.Continuation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Unit tests for {@link Context}.
 *
 * @version $Id$
 */
class ContextTest
{
    // Default configuration, as the mapper of the REST server: it fails on unknown properties.
    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    @Test
    void constructorWithoutThePositionInThePageLeavesItUnknown()
    {
        Context context = new Context("collection", "document", "en", "url", "content", 0.5, null);

        assertNull(context.chunkIndex());
        assertNull(context.prefixLength());
        assertNull(context.continuation());
    }

    @Test
    void jsonKeepsThePositionInThePage() throws Exception
    {
        Context context = new Context("collection", "document", "en", "url", "Page\n\ntext", 0.5, null, 3, 6,
            new Continuation("", 4));

        String json = this.objectMapper.writeValueAsString(context);

        assertEquals("{\"collection_id\":\"collection\",\"document_id\":\"document\",\"language\":\"en\","
            + "\"url\":\"url\","
            + "\"content\":\"Page\\n\\ntext\",\"similarity_score\":0.5,\"chunk_index\":3,\"prefix_length\":6,"
            + "\"continuation\":{\"separator\":\"\",\"overlap_length\":4}}", json);
        assertEquals(context, this.objectMapper.readValue(json, Context.class));
    }

    @Test
    void chatMessageWithAContextWithoutThePositionInThePageIsRead() throws Exception
    {
        ChatMessage message = this.objectMapper.readValue("{\"role\":\"assistant\",\"content\":\"Answer\","
            + "\"context\":[{\"collection_id\":\"c\",\"document_id\":\"d\",\"url\":\"u\",\"content\":\"text\","
            + "\"similarity_score\":0.25,\"vector\":[0.5]}]}", ChatMessage.class);

        assertEquals(List.of(new Context("c", "d", null, "u", "text", 0.25, List.of(0.5f))), message.getContext());
    }

    @Test
    void continuationNeedsASeparatorAndNoNegativeOverlap()
    {
        assertThrows(IllegalArgumentException.class, () -> new Continuation(null, 0));
        assertThrows(IllegalArgumentException.class, () -> new Continuation("", -1));
    }
}
