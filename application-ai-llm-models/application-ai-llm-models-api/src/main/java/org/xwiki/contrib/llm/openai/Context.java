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

import org.xwiki.stability.Unstable;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * The context used for completing the chat: a chunk of a document found by a search, or a passage made of
 * neighbouring chunks of one document.
 *
 * @param collectionId the unique identifier of the collection containing the context document
 * @param documentId the unique identifier of the context document
 * @param language the language of the context document, or {@code null} when unknown
 * @param url the URL of the context document
 * @param content the content of the context document
 * @param similarityScore the similarity score between the conversation and the context document
 * @param vector (optional) the vector embedding of the context document
 * @param chunkIndex the position of the chunk in its document, starting at 0, or {@code null} when unknown; for a
 *     passage, the position of its first chunk (since 1.0.2)
 * @param prefixLength the length of the start of the content that the chunking method puts in front of the text
 *     taken from the document, such as the headings above it, or {@code null} when unknown (since 1.0.2)
 * @param continuation how the chunk continues the chunk before it in its document, or {@code null} when it does
 *     not continue it, or when this is unknown (since 1.0.2)
 *
 * @version $Id$
 * @since 0.3
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonAutoDetect(creatorVisibility = JsonAutoDetect.Visibility.ANY)
@JsonInclude(JsonInclude.Include.NON_NULL)
@Unstable
public record Context(
    String collectionId,
    String documentId,
    String language,
    String url,
    String content,
    Double similarityScore,
    List<Float> vector,
    Integer chunkIndex,
    Integer prefixLength,
    Continuation continuation
)
{
    /**
     * How a chunk continues the chunk before it in its document: the text of both, each part once, is the content of
     * the chunk before, followed by the separator and the content of this chunk without its prefix and its overlap.
     *
     * @param separator the text between the content of the chunk before and the new text of this chunk, often empty
     *     (the new text continues where the chunk before ends) or an empty line (it starts a new paragraph)
     * @param overlapLength the length of the start of the content after the prefix that the chunk before ends with
     * @since 1.0.2
     */
    @Unstable
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Continuation(String separator, int overlapLength)
    {
        /**
         * @param separator the text between the content of the chunk before and the new text of this chunk
         * @param overlapLength the length of the start of the content after the prefix that the chunk before ends
         *     with
         * @throws IllegalArgumentException if the separator is {@code null} or the overlap length negative
         */
        public Continuation
        {
            if (separator == null || overlapLength < 0) {
                throw new IllegalArgumentException(
                    "A continuation needs a separator and an overlap length of at least 0, got [%s] and [%s]"
                        .formatted(separator, overlapLength));
            }
        }
    }

    /**
     * The canonical constructor, which reads the context from JSON.
     *
     * @param collectionId the unique identifier of the collection containing the context document
     * @param documentId the unique identifier of the context document
     * @param language the language of the context document, or {@code null} when unknown
     * @param url the URL of the context document
     * @param content the content of the context document
     * @param similarityScore the similarity score between the conversation and the context document
     * @param vector (optional) the vector embedding of the context document
     * @param chunkIndex the position of the chunk in its document, or {@code null} when unknown
     * @param prefixLength the length of the prefix the chunking method puts in front of the text, or {@code null}
     * @param continuation how the chunk continues the chunk before it, or {@code null}
     * @since 1.0.2
     */
    @JsonCreator
    public Context
    {
        // Only declared to be the creator for JSON: a record with several constructors needs it to be chosen
        // reliably.
    }

    /**
     * A context whose position in its document is unknown.
     *
     * @param collectionId the unique identifier of the collection containing the context document
     * @param documentId the unique identifier of the context document
     * @param language the language of the context document, or {@code null} when unknown
     * @param url the URL of the context document
     * @param content the content of the context document
     * @param similarityScore the similarity score between the conversation and the context document
     * @param vector (optional) the vector embedding of the context document
     */
    public Context(String collectionId, String documentId, String language, String url, String content,
        Double similarityScore, List<Float> vector)
    {
        this(collectionId, documentId, language, url, content, similarityScore, vector, null, null, null);
    }
}
