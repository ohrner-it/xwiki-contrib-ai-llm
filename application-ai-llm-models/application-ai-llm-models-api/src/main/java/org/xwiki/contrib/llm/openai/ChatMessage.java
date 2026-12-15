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

import org.apache.commons.lang3.builder.EqualsBuilder;
import org.apache.commons.lang3.builder.HashCodeBuilder;
import org.xwiki.stability.Unstable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * A chat message.
 *
 * @version $Id$
 * @since 0.3
 */
@Unstable
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ChatMessage
{
    private String role;

    // Always include content in the JSON representation, even if it's null.
    @JsonInclude()
    private String content;

    private List<Context> context;

    private String memory;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String sentUserMessage;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String sourcesText;

    /**
     * Creates a new chat message.
     */
    public ChatMessage()
    {
    }

    /**
     * Creates a new chat message.
     *
     * @param role the role of the message author, e.g., user, assistant, system or tool.
     * @param content the content of the message
     */
    public ChatMessage(String role, String content)
    {
        this.role = role;
        this.content = content;
    }

    /**
     * Creates a new chat message.
     *
     * @param role the role of the message author, e.g., user, assistant, system or tool.
     * @param content the content of the message
     * @param context the context of the message
     */
    public ChatMessage(String role, String content, List<Context> context)
    {
        this.role = role;
        this.content = content;
        this.context = context;
    }

    /**
     * Creates a new chat message.
     *
     * @param role the role of the message author, e.g., user, assistant, system or tool.
     * @param content the content of the message
     * @param context the context of the message
     * @param memory full memory of the LLM based on which the response was generated
     */
    public ChatMessage(String role, String content, List<Context> context, String memory)
    {
        this.role = role;
        this.content = content;
        this.context = context;
        this.memory = memory;
    }

    /**
     * @return the role of the message author, e.g., user, assistant, system or tool.
     */
    public String getRole()
    {
        return this.role;
    }

    /**
     * @param role the role of the message, user, assistant, system or tool.
     */
    public void setRole(String role)
    {
        this.role = role;
    }

    /**
     * @return the content of the message
     */
    public String getContent()
    {
        return this.content;
    }

    /**
     * @return the context of the message
     */
    public List<Context> getContext()
    {
        return this.context;
    }

    /**
     * Sets the context of the message.
     *
     * @param context the context of the message
     */
    public void setContext(List<Context> context)
    {
        this.context = context;
    }
    
    /**
     * Sets the content of the message.
     *
     * @param content the content of the message
     */
    public void setContent(String content)
    {
        this.content = content;
    }
    
    /**
     * @return the memory associated with this message
     */
    public String getMemory()
    {
        return this.memory;
    }

    /**
     * Sets the memory associated with this message.
     *
     * @param memory the memory to set
     */
    public void setMemory(String memory)
    {
        this.memory = memory;
    }

    /**
     * A user message as XWiki sent it to the model of a context search that keeps the search results in the
     * conversation: the question with the documents found for it in front. An answer of such a model has the last user
     * message of its request here. A client that gives it back here, on that user message of its following requests,
     * makes each request start with the previous one, which AI servers with prefix caching can then reuse whole, and
     * lets the model see the documents of the earlier questions. The content of a user message stays the question as
     * typed: the context search sends the message given here to the model in its place, for the user messages before
     * the last one. Without context search, or when it does not keep the search results, the model gets the content.
     * JSON {@code sent_user_message}.
     *
     * @return the user message as XWiki sent it to the model, or {@code null} in an answer whose request did not keep
     *     its search results or did not end with a question, and in a request for a message not given back
     * @since 1.0.2
     */
    public String getSentUserMessage()
    {
        return this.sentUserMessage;
    }

    /**
     * @param sentUserMessage the user message as XWiki sent it to the model, see {@link #getSentUserMessage()}
     * @since 1.0.2
     */
    public void setSentUserMessage(String sentUserMessage)
    {
        this.sentUserMessage = sentUserMessage;
    }

    /**
     * The text XWiki put in front of the answer of the model, in an answer of a model with a context search: the
     * sources of the answer. The content of the answer starts with it; in a streamed answer, it is the content of the
     * first chunk. A client that keeps the conversation stores the answer without exactly this text at its start, so
     * that the model neither gets the sources again with the following questions nor imitates them. JSON
     * {@code sources_text}.
     *
     * @return the text XWiki put in front of the answer, or {@code null} when it put nothing there
     * @since 1.0.2
     */
    public String getSourcesText()
    {
        return this.sourcesText;
    }

    /**
     * @param sourcesText the text XWiki put in front of the answer, see {@link #getSourcesText()}
     * @since 1.0.2
     */
    public void setSourcesText(String sourcesText)
    {
        this.sourcesText = sourcesText;
    }

    @Override
    public boolean equals(Object o)
    {
        if (this == o) {
            return true;
        }

        if (o == null || getClass() != o.getClass()) {
            return false;
        }

        ChatMessage that = (ChatMessage) o;

        return new EqualsBuilder()
            .append(getRole(), that.getRole())
            .append(getContent(), that.getContent())
            .append(getContext(), that.getContext())
            .isEquals();
    }

    @Override
    public int hashCode()
    {
        return new HashCodeBuilder(17, 37).append(getRole()).append(getContent()).append(getContext()).toHashCode();
    }
}
