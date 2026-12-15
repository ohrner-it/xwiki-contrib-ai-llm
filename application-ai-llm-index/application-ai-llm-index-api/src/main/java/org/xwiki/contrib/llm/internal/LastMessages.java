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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import org.xwiki.contrib.llm.openai.ChatMessage;

/**
 * The last messages of a conversation that {@link QuestionRewriter} sends to the model with its instruction. Before
 * the last message, at most {@value #MAX_EARLIER_QUESTIONS} earlier questions are sent with their answers, within
 * {@value #MAX_EARLIER_CHARACTERS} characters: each question whole, as the user typed it, each answer without the
 * sources the RAG filter puts before it and, when it is long, cut to its start within {@value #MAX_ANSWER_CHARACTERS}
 * characters. The newest answer may use the room the other earlier messages leave. A question with its answers that
 * does not fit is left out with all older ones. Follow-up questions mostly refer to the last messages, and the start
 * of an answer usually holds the direct answer; what is left out is searched again when a question refers to it, which
 * is the safe direction.
 *
 * @version $Id$
 * @since 1.0.2
 */
final class LastMessages
{
    /**
     * The largest number of questions of the user sent with their answers before the last message.
     */
    private static final int MAX_EARLIER_QUESTIONS = 3;

    /**
     * The largest number of characters of the messages sent before the last message.
     */
    private static final int MAX_EARLIER_CHARACTERS = 4000;

    /**
     * The largest number of characters of an earlier answer, the {@link #CUT_MARKER} included. Three questions with
     * answers of this length leave 1000 of the {@value #MAX_EARLIER_CHARACTERS} characters for the questions, about
     * 330 each, two or three sentences; 1000 characters are about 250 tokens, the first paragraphs of an answer.
     */
    private static final int MAX_ANSWER_CHARACTERS = 1000;

    /**
     * Ends an answer cut to its start.
     */
    private static final String CUT_MARKER = "\n[...]";

    /**
     * The sources text of {@link RAGChatRequestFilter} (see {@link RAGChatRequestFilter#SOURCES_PREFIX}) at the start
     * of an answer, as a client sends the answer back when it keeps the text the answer gave as
     * {@link ChatMessage#getSourcesText()}, such as an external client of the chat completion API. At least one empty
     * line after it is enough, and several blocks are removed: models imitate the block at the start of their answer,
     * as recorded conversations show. A URL with whitespace in it, which the text cannot delimit, makes it not match,
     * and the answer is then sent as it is.
     */
    private static final Pattern SOURCES = Pattern.compile(
        "\\A(?:" + Pattern.quote(RAGChatRequestFilter.SOURCES_PREFIX) + "(?:\\S+ \\r?\\n)+\\r?\\n\\s*)+");

    private static final String USER = "user";

    private static final String SYSTEM = "system";

    private static final String DEVELOPER = "developer";

    private LastMessages()
    {
        // Utility class.
    }

    /**
     * @param messages the messages of the conversation, the last message at the end
     * @return the last message of the conversation, after the earlier questions with their answers within the limits
     *     of questions and characters, each starting with its question (see the class); without the system messages of
     *     the client. Answers that are cut or lose their sources, and questions given with the message XWiki sent for
     *     them ({@link ChatMessage#getSentUserMessage()}), are new messages with only the role and the text.
     */
    static List<ChatMessage> of(List<ChatMessage> messages)
    {
        List<ChatMessage> conversation = messages.stream()
            .filter(message -> !SYSTEM.equals(message.getRole()) && !DEVELOPER.equals(message.getRole())).toList();
        int last = conversation.size() - 1;
        // From the newest to the oldest, each answer cut to the length of an earlier answer: the first question with
        // its answers that does not fit leaves out all older ones. Each question comes with its answers, never an
        // answer without its question: chat templates that require the messages after the system message to start
        // with the user and to alternate would refuse it.
        List<ChatMessage> selected = new ArrayList<>();
        int characters = 0;
        int questions = 0;
        int end = last;
        int question = findQuestion(conversation, end);
        while (question >= 0 && questions < MAX_EARLIER_QUESTIONS) {
            List<ChatMessage> exchange = new ArrayList<>();
            exchange.add(typed(conversation.get(question)));
            conversation.subList(question + 1, end).forEach(answer -> exchange.add(cut(answer, MAX_ANSWER_CHARACTERS)));
            int length = getLength(exchange);
            if (characters + length > MAX_EARLIER_CHARACTERS) {
                break;
            }
            selected.addAll(0, exchange);
            characters += length;
            questions++;
            end = question;
            question = findQuestion(conversation, end);
        }
        // The newest answer gets the room left as well.
        if (questions > 0 && !USER.equals(conversation.get(last - 1).getRole())) {
            ChatMessage newest = selected.remove(selected.size() - 1);
            selected.add(cut(conversation.get(last - 1),
                StringUtils.length(newest.getContent()) + MAX_EARLIER_CHARACTERS - characters));
        }
        selected.add(typed(conversation.get(last)));
        return List.copyOf(selected);
    }

    /**
     * @return the question as the user typed it, without the message XWiki sent for it, which has the documents
     */
    private static ChatMessage typed(ChatMessage question)
    {
        return question.getSentUserMessage() == null ? question
            : new ChatMessage(question.getRole(), question.getContent());
    }

    /**
     * @return the index of the last user message before {@code end}, or -1 when there is none
     */
    private static int findQuestion(List<ChatMessage> conversation, int end)
    {
        int index = end - 1;
        while (index >= 0 && !USER.equals(conversation.get(index).getRole())) {
            index--;
        }
        return index;
    }

    private static int getLength(List<ChatMessage> messages)
    {
        return messages.stream().mapToInt(message -> StringUtils.length(message.getContent())).sum();
    }

    /**
     * @param answer an earlier answer
     * @param maxLength the largest length of the answer to send, the {@link #CUT_MARKER} included
     * @return the answer without the sources before it, cut to its start, followed by the marker, when it is longer
     *     than the maximum length; the answer itself when neither changes it
     */
    private static ChatMessage cut(ChatMessage answer, int maxLength)
    {
        String content = answer.getContent();
        if (content == null) {
            return answer;
        }
        // The sources are the RAG filter's own text, in a format it defines; the client sends the answer back as text
        // only, so the text is the only place to find them.
        String text = SOURCES.matcher(content).replaceFirst("");
        if (text.length() > maxLength) {
            int length = maxLength - CUT_MARKER.length();
            text = StringUtils.stripEnd(text.substring(0, TextSplitter.findCut(text, length, Locale.ROOT)), null)
                + CUT_MARKER;
        }
        return text.equals(content) ? answer : new ChatMessage(answer.getRole(), text);
    }
}
