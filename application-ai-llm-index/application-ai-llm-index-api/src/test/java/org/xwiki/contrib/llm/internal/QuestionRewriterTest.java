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

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import org.apache.commons.lang3.function.FailableFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.xwiki.contrib.llm.RequestError;
import org.xwiki.contrib.llm.SearchQuestion;
import org.xwiki.contrib.llm.openai.ChatCompletionChoice;
import org.xwiki.contrib.llm.openai.ChatCompletionRequest;
import org.xwiki.contrib.llm.openai.ChatCompletionResult;
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.contrib.llm.openai.ResponseFormat;
import org.xwiki.contrib.llm.rest.RAGTrace.Rewriting;
import org.xwiki.contrib.llm.rest.RAGTrace.Rewriting.Failure;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import ch.qos.logback.classic.Level;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit test for {@link QuestionRewriter}.
 *
 * @version $Id$
 */
class QuestionRewriterTest
{
    private static final String USER = "user";

    private static final String SYSTEM = "system";

    private static final String ASSISTANT = "assistant";

    private static final String MODEL = "AI.Models.Assistant";

    private static final String QUESTION = "How do I configure XWiki 17.4 with LDAP?";

    /**
     * The messages of the rewriting of {@link #QUESTION} alone.
     */
    private static final List<ChatMessage> QUESTION_REQUEST =
        List.of(new ChatMessage(SYSTEM, QuestionRewriter.INSTRUCTION), new ChatMessage(USER, QUESTION));

    private static final String ONE_QUESTION =
        "{\"search\":true,\"questions\":[{\"question\":\"How to configure LDAP in XWiki 17.4?\",\"terms\":[\"XWiki 17.4\",\"LDAP\"],"
            + "\"alternatives\":[\"Active Directory\"]}]}";

    private static final String NO_SEARCH = "{\"search\": false, \"questions\": []}";

    private static final String CONFIGURED_INSTRUCTION = "Write the search questions for the latest message.";

    private static final SearchQuestion EXPECTED = new SearchQuestion("How to configure LDAP in XWiki 17.4?",
        List.of("XWiki 17.4", "LDAP"), List.of("Active Directory"));

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.DEBUG);

    private final List<ChatCompletionRequest> sent = new ArrayList<>();

    private final AtomicLong nanoTime = new AtomicLong();

    private final QuestionRewriter rewriter =
        new QuestionRewriter(null, null, this.nanoTime::get);

    private static ChatCompletionRequest request(ChatMessage... messages)
    {
        return ChatCompletionRequest.builder().model(MODEL).messages(List.of(messages)).build();
    }

    /**
     * @return a question as typed, with the message XWiki sent for it, the given documents in front of the question,
     *     as a client that keeps the search results in the conversation gives it back
     */
    private static ChatMessage sentQuestion(String typed, String documents)
    {
        ChatMessage question = new ChatMessage(USER, typed);
        question.setSentUserMessage(documents + typed);
        return question;
    }

    private static ChatCompletionRequest question()
    {
        return request(new ChatMessage(USER, QUESTION));
    }

    private static ChatCompletionResult result(String content)
    {
        return new ChatCompletionResult(null, null, 0, null,
            List.of(new ChatCompletionChoice(0, new ChatMessage(ASSISTANT, content), "stop")), null);
    }

    /**
     * @return a model that records the requests and answers each with the next of the given contents, the last one
     *     with the last content
     */
    private FailableFunction<ChatCompletionRequest, ChatCompletionResult, IOException> answering(String... contents)
    {
        return request -> {
            this.sent.add(request);
            return result(contents[Math.min(this.sent.size(), contents.length) - 1]);
        };
    }

    private Rewriting rewrite(ChatCompletionRequest request, String answer)
    {
        return this.rewriter.rewrite(request, answering(answer));
    }

    private Rewriting rewrite(String answer)
    {
        return rewrite(question(), answer);
    }

    private static SearchQuestion question(String text, List<String> terms, List<String> alternatives)
    {
        return new SearchQuestion(text, terms, alternatives);
    }

    @Test
    void requestHasTheInstructionAsSystemMessageThenTheConversationWithoutItsSystemMessages()
    {
        ChatMessage first = new ChatMessage(USER, "What is XWiki?");
        ChatMessage answer = new ChatMessage(ASSISTANT, "A wiki.");
        ChatMessage last = new ChatMessage(USER, QUESTION);

        rewrite(request(new ChatMessage(SYSTEM, "Be brief."), first, new ChatMessage("developer", "Use Markdown."),
            answer, new ChatMessage(SYSTEM, "Later instructions."), last), ONE_QUESTION);

        assertEquals(List.of(new ChatMessage(SYSTEM, QuestionRewriter.INSTRUCTION), first, answer, last),
            this.sent.get(0).messages());
    }

    @Test
    void configuredInstructionIsTheSystemMessage()
    {
        QuestionRewriter configured = new QuestionRewriter(null, CONFIGURED_INSTRUCTION, this.nanoTime::get);

        Rewriting rewriting = configured.rewrite(question(), answering(ONE_QUESTION));

        List<ChatMessage> expected =
            List.of(new ChatMessage(SYSTEM, CONFIGURED_INSTRUCTION), new ChatMessage(USER, QUESTION));
        assertEquals(expected, this.sent.get(0).messages());
        assertEquals(expected, rewriting.messages());
    }

    @Test
    void blankInstructionIsTheDefaultOne()
    {
        new QuestionRewriter(null, " \n", this.nanoTime::get).rewrite(question(), answering(ONE_QUESTION));

        assertEquals(QUESTION_REQUEST, this.sent.get(0).messages());
    }

    @Test
    void withInstructionReplacesTheInstructionOnly()
    {
        QuestionRewriter withEffort = new QuestionRewriter("none", CONFIGURED_INSTRUCTION, this.nanoTime::get);

        withEffort.withInstruction("Another instruction.").rewrite(question(), answering(ONE_QUESTION));
        withEffort.withInstruction("").rewrite(question(), answering(ONE_QUESTION));
        withEffort.rewrite(question(), answering(ONE_QUESTION));

        assertEquals(List.of("Another instruction.", QuestionRewriter.INSTRUCTION, CONFIGURED_INSTRUCTION),
            this.sent.stream().map(request -> request.messages().get(0).getContent()).toList());
        assertEquals(List.of("none", "none", "none"),
            this.sent.stream().map(ChatCompletionRequest::reasoningEffort).toList());
    }

    @Test
    void rewriterWithAnotherInstructionSharesTheLoggingOfFailures()
    {
        this.rewriter.rewrite(question(), answering("not JSON"));
        this.rewriter.withInstruction(CONFIGURED_INSTRUCTION).rewrite(question(), answering("not JSON either"));

        assertEquals(Level.WARN, this.logCapture.getLogEvent(0).getLevel());
        assertEquals(Level.DEBUG, this.logCapture.getLogEvent(1).getLevel());
        assertLogged(2);
    }

    @Test
    void configuredInstructionKeepsTheFormatOfTheAnswer()
    {
        new QuestionRewriter(null, CONFIGURED_INSTRUCTION, this.nanoTime::get).rewrite(question(),
            answering(ONE_QUESTION));

        assertEquals(QuestionRewriter.RESPONSE_FORMAT, this.sent.get(0).responseFormat());
    }

    @Test
    void atMostThreeEarlierQuestionsAreSentWithTheirAnswers()
    {
        List<ChatMessage> conversation = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            conversation.add(new ChatMessage(USER, "Question " + i));
            conversation.add(new ChatMessage(ASSISTANT, "Answer " + i));
        }
        conversation.add(new ChatMessage(USER, QUESTION));

        rewrite(request(conversation.toArray(ChatMessage[]::new)), ONE_QUESTION);

        List<ChatMessage> expected = new ArrayList<>(List.of(new ChatMessage(SYSTEM, QuestionRewriter.INSTRUCTION)));
        expected.addAll(conversation.subList(2, conversation.size()));
        assertEquals(expected, this.sent.get(0).messages());
    }

    @Test
    void earlierMessagesBeyondTheCharacterLimitAreLeftOutWholeOldestFirst()
    {
        ChatMessage first = new ChatMessage(USER, "x".repeat(100));
        ChatMessage firstAnswer = new ChatMessage(ASSISTANT, "y".repeat(100));
        ChatMessage second = new ChatMessage(USER, "z".repeat(3700));
        ChatMessage secondAnswer = new ChatMessage(ASSISTANT, "w".repeat(150));
        ChatMessage last = new ChatMessage(USER, QUESTION);

        rewrite(request(first, firstAnswer, second, secondAnswer, last), ONE_QUESTION);

        // 3700 + 150, and the 200 of the first question with its answer, are more than 4000: the first question is
        // left out with its answer, not cut.
        assertEquals(List.of(new ChatMessage(SYSTEM, QuestionRewriter.INSTRUCTION), second, secondAnswer, last),
            this.sent.get(0).messages());
    }

    @Test
    void newestAnswerIsCutToItsStartWithinTheRoomTheEarlierMessagesLeave()
    {
        ChatMessage first = new ChatMessage(USER, "Question 1");
        ChatMessage answer = new ChatMessage(ASSISTANT, "a".repeat(2999) + "\n\n" + "b".repeat(2999));
        ChatMessage last = new ChatMessage(USER, QUESTION);

        rewrite(request(first, answer, last), ONE_QUESTION);

        // 4000 characters less the 10 of the question leave 3990 for the answer, the marker included: it is cut at
        // the end of its first paragraph, the last one within them.
        assertEquals(List.of(new ChatMessage(SYSTEM, QuestionRewriter.INSTRUCTION), first,
            new ChatMessage(ASSISTANT, "a".repeat(2999) + "\n[...]"), last), this.sent.get(0).messages());
    }

    @Test
    void newestAnswerWithoutBoundaryIsCutWhereTheEarlierMessagesReachTheCharacterLimit()
    {
        ChatMessage first = new ChatMessage(USER, "Question 1");
        ChatMessage answer = new ChatMessage(ASSISTANT, "x".repeat(5000));
        ChatMessage last = new ChatMessage(USER, QUESTION);

        rewrite(request(first, answer, last), ONE_QUESTION);

        // 4000 characters less the 10 of the question and the 6 of the marker.
        assertEquals(List.of(new ChatMessage(SYSTEM, QuestionRewriter.INSTRUCTION), first,
            new ChatMessage(ASSISTANT, "x".repeat(3984) + "\n[...]"), last), this.sent.get(0).messages());
    }

    @Test
    void ofSeveralAnswersToAQuestionOnlyTheNewestGetsTheRoomLeft()
    {
        ChatMessage first = new ChatMessage(USER, "Question 1");
        ChatMessage firstAnswer = new ChatMessage(ASSISTANT, "x".repeat(3000));
        ChatMessage secondAnswer = new ChatMessage(ASSISTANT, "y".repeat(3000));
        ChatMessage last = new ChatMessage(USER, QUESTION);

        rewrite(request(first, firstAnswer, secondAnswer, last), ONE_QUESTION);

        // The first answer is cut to 1000 characters with the marker; the newest gets the 1000 of an earlier answer
        // and the 1990 that the question and the cut answers leave of 4000.
        assertEquals(List.of(new ChatMessage(SYSTEM, QuestionRewriter.INSTRUCTION), first,
            new ChatMessage(ASSISTANT, "x".repeat(994) + "\n[...]"),
            new ChatMessage(ASSISTANT, "y".repeat(2984) + "\n[...]"), last), this.sent.get(0).messages());
    }

    @Test
    void olderAnswersAreCutToTheirStartSoThatThreeQuestionsFit()
    {
        String text = "s".repeat(599) + "\n\n" + "t".repeat(2000);
        List<ChatMessage> conversation = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            conversation.add(new ChatMessage(USER, "Question " + i));
            conversation.add(new ChatMessage(ASSISTANT, text));
        }
        conversation.add(new ChatMessage(USER, QUESTION));

        rewrite(request(conversation.toArray(ChatMessage[]::new)), ONE_QUESTION);

        // Each of the two older answers is cut after its first paragraph, within 1000 characters with the marker;
        // the 2601 characters of the newest answer fit into the room the three questions and the cut answers leave.
        ChatMessage cut = new ChatMessage(ASSISTANT, "s".repeat(599) + "\n[...]");
        assertEquals(List.of(new ChatMessage(SYSTEM, QuestionRewriter.INSTRUCTION), conversation.get(0), cut,
            conversation.get(2), cut, conversation.get(4), conversation.get(5), conversation.get(6)),
            this.sent.get(0).messages());
    }

    @Test
    void oldestQuestionsAreLeftOutWhenTheCutAnswersDoNotFit()
    {
        ChatMessage first = new ChatMessage(USER, "q".repeat(1990));
        ChatMessage firstAnswer = new ChatMessage(ASSISTANT, "Answer 1");
        ChatMessage second = new ChatMessage(USER, "r".repeat(1990));
        ChatMessage secondAnswer = new ChatMessage(ASSISTANT, "x".repeat(3000));
        ChatMessage third = new ChatMessage(USER, "Question 3");
        ChatMessage thirdAnswer = new ChatMessage(ASSISTANT, "Answer 3");
        ChatMessage last = new ChatMessage(USER, QUESTION);

        rewrite(request(first, firstAnswer, second, secondAnswer, third, thirdAnswer, last), ONE_QUESTION);

        // 18 characters for the third question and its answer, 1990 + 1000 for the second one with its answer cut
        // where it reaches 994 characters, as it has no boundary to cut at: the first one, 1998 more, does not fit.
        assertEquals(List.of(new ChatMessage(SYSTEM, QuestionRewriter.INSTRUCTION), second,
            new ChatMessage(ASSISTANT, "x".repeat(994) + "\n[...]"), third, thirdAnswer, last),
            this.sent.get(0).messages());
    }

    @Test
    void questionsAreSentAsTypedWithoutTheMessageXWikiSentForThem()
    {
        ChatMessage earlier = sentQuestion("Question 1", "<documents>\nDocuments\n</documents>\n\n");
        ChatMessage answer = new ChatMessage(ASSISTANT, "Answer 1");
        ChatMessage last = sentQuestion(QUESTION, "<documents>\nOld documents\n</documents>\n\n");

        rewrite(request(earlier, answer, last), ONE_QUESTION);

        List<ChatMessage> messages = this.sent.get(0).messages();
        assertEquals(List.of(new ChatMessage(SYSTEM, QuestionRewriter.INSTRUCTION), new ChatMessage(USER, "Question 1"),
            answer, new ChatMessage(USER, QUESTION)), messages);
        // The rewriting trace shows the messages sent.
        assertNull(messages.get(1).getSentUserMessage());
        assertNull(messages.get(3).getSentUserMessage());
    }

    @Test
    void messagesBeforeTheFirstQuestionAreNotSent()
    {
        ChatMessage first = new ChatMessage(USER, "Question 1");
        ChatMessage answer = new ChatMessage(ASSISTANT, "Answer 1");
        ChatMessage last = new ChatMessage(USER, QUESTION);

        rewrite(request(new ChatMessage(ASSISTANT, "Hello, how can I help?"), first, answer, last), ONE_QUESTION);

        assertEquals(List.of(new ChatMessage(SYSTEM, QuestionRewriter.INSTRUCTION), first, answer, last),
            this.sent.get(0).messages());
    }

    static Stream<Arguments> answersWithSources()
    {
        return Stream.of(
            Arguments.of("Sources: https://wiki/a \nhttps://wiki/b \n\n\nThe answer.", "The answer."),
            Arguments.of("Sources: https://wiki/a \n\n\nSources: https://wiki/a \n\n\nThe answer.", "The answer."),
            // As written on Windows, where the line break after a URL is the one of the platform.
            Arguments.of("Sources: https://wiki/a \r\n\n\nThe answer.", "The answer."),
            Arguments.of("Sources: https://wiki/a \r\n\r\n\r\nThe answer.", "The answer."),
            Arguments.of("Sources: https://wiki/a \n\n\n", ""));
    }

    @ParameterizedTest
    @MethodSource("answersWithSources")
    void sourcesBeforeAnEarlierAnswerAreNotSent(String answer, String sent)
    {
        rewrite(request(new ChatMessage(USER, "Question 1"), new ChatMessage(ASSISTANT, answer),
            new ChatMessage(USER, QUESTION)), ONE_QUESTION);

        assertEquals(new ChatMessage(ASSISTANT, sent), this.sent.get(0).messages().get(2));
    }

    static Stream<ChatMessage> answersWithoutSourcesToRemove()
    {
        return Stream.of(
            // No empty line after the sources.
            new ChatMessage(ASSISTANT, "Sources: https://wiki/a"),
            // A URL with a space, which the sources cannot delimit.
            new ChatMessage(ASSISTANT, "Sources: https://wiki/my page \n\n\nThe answer."),
            // Not at the start.
            new ChatMessage(ASSISTANT, "The answer.\n\nSources: https://wiki/a \n\n\n"),
            // No text, as an answer with tool calls.
            new ChatMessage(ASSISTANT, null));
    }

    @ParameterizedTest
    @MethodSource("answersWithoutSourcesToRemove")
    void answerWithoutSourcesToRemoveIsSentAsItIs(ChatMessage answer)
    {
        rewrite(request(new ChatMessage(USER, "Question 1"), answer, new ChatMessage(USER, QUESTION)), ONE_QUESTION);

        assertSame(answer, this.sent.get(0).messages().get(2));
    }

    @Test
    void newestEarlierQuestionBeyondTheCharacterLimitLeavesOutAllEarlierMessages()
    {
        ChatMessage first = new ChatMessage(USER, "Question 1");
        ChatMessage firstAnswer = new ChatMessage(ASSISTANT, "Answer 1");
        ChatMessage tooLong = new ChatMessage(USER, "x".repeat(4000));
        ChatMessage longAnswer = new ChatMessage(ASSISTANT, "Answer 2");
        ChatMessage last = new ChatMessage(USER, QUESTION);

        rewrite(request(first, firstAnswer, tooLong, longAnswer, last), ONE_QUESTION);

        assertEquals(List.of(new ChatMessage(SYSTEM, QuestionRewriter.INSTRUCTION), last), this.sent.get(0).messages());
    }

    @Test
    void earlierMessagesStartWithAQuestionWhenTheLimitCutsAPair()
    {
        ChatMessage first = new ChatMessage(USER, "Question 1");
        ChatMessage firstAnswer = new ChatMessage(ASSISTANT, "Answer 1");
        ChatMessage tooLong = new ChatMessage(USER, "x".repeat(4000));
        ChatMessage longAnswer = new ChatMessage(ASSISTANT, "Answer 2");
        ChatMessage third = new ChatMessage(USER, "Question 3");
        ChatMessage thirdAnswer = new ChatMessage(ASSISTANT, "Answer 3");
        ChatMessage last = new ChatMessage(USER, QUESTION);

        rewrite(request(first, firstAnswer, tooLong, longAnswer, third, thirdAnswer, last), ONE_QUESTION);

        // The answer whose question does not fit is left out as well: chat templates that require the messages after
        // the system message to start with the user and alternate would refuse the request.
        assertEquals(List.of(new ChatMessage(SYSTEM, QuestionRewriter.INSTRUCTION), third, thirdAnswer, last),
            this.sent.get(0).messages());
    }

    @Test
    void lastMessageIsSentWholeWhateverItsLength()
    {
        ChatMessage last = new ChatMessage(USER, "w".repeat(10000));

        rewrite(request(new ChatMessage(USER, "Earlier"), new ChatMessage(ASSISTANT, "Answer"), last), ONE_QUESTION);

        assertEquals(last, this.sent.get(0).messages().get(3));
    }

    @Test
    void requestAsksForTheSchemaWithTheReasoningEffortOfTheClientAndNothingElse()
    {
        ChatCompletionRequest request = question().but().temperature(0.2).topP(0.9).n(2).stream(true)
            .stop(List.of("END")).maxTokens(10).presencePenalty(0.1).frequencyPenalty(0.1).logitBias(Map.of("1", 2))
            .reasoningEffort("low").build();

        rewrite(request, ONE_QUESTION);

        // Not fixed: the reasoning effort configured for the model replaces it, as for every request of the client.
        assertEquals(ChatCompletionRequest.builder().model(MODEL).messages(QUESTION_REQUEST).reasoningEffort("low")
            .responseFormat(QuestionRewriter.RESPONSE_FORMAT).build(), this.sent.get(0));
    }

    @Test
    void reasoningEffortOfTheRewritingIsFixed()
    {
        QuestionRewriter withEffort = new QuestionRewriter("none", null, this.nanoTime::get);

        Rewriting rewriting = withEffort.rewrite(question().but().reasoningEffort("high").build(),
            answering(ONE_QUESTION));

        assertEquals("none", this.sent.get(0).reasoningEffort());
        assertTrue(this.sent.get(0).fixedReasoningEffort());
        assertEquals("none", rewriting.reasoningEffort());
    }

    @Test
    void clientResponseFormatIsNotInherited()
    {
        ChatCompletionRequest request =
            question().but().responseFormat(new ResponseFormat("json_object", null)).build();

        rewrite(request, ONE_QUESTION);

        assertEquals(QuestionRewriter.RESPONSE_FORMAT, this.sent.get(0).responseFormat());
    }

    @Test
    void responseFormatIsTheSchemaOfTheQuestions() throws Exception
    {
        ObjectMapper objectMapper =
            JsonMapper.builder().serializationInclusion(JsonInclude.Include.NON_NULL).build();

        assertEquals(objectMapper.readTree("""
            {"type": "json_schema", "json_schema": {"name": "search_questions", "strict": true, "schema": {
              "type": "object", "additionalProperties": false, "required": ["search", "questions"],
              "properties": {"search": {"type": "boolean"}, "questions": {"type": "array", "maxItems": 3, "items": {
                "type": "object", "additionalProperties": false, "required": ["question", "terms", "alternatives"],
                "properties": {"question": {"type": "string"},
                               "terms": {"type": "array", "items": {"type": "string"}},
                               "alternatives": {"type": "array", "items": {"type": "string"}}}}}}}}}"""),
            objectMapper.valueToTree(QuestionRewriter.RESPONSE_FORMAT));
    }

    @Test
    void clientRequestIsNotModified()
    {
        ChatMessage last = new ChatMessage(USER, QUESTION);
        ChatCompletionRequest request = request(last);

        rewrite(request, ONE_QUESTION);

        assertEquals(List.of(new ChatMessage(USER, QUESTION)), request.messages());
        assertEquals(QUESTION, last.getContent());
    }

    @Test
    void validAnswerGivesTheQuestions()
    {
        assertEquals(
            new Rewriting(true, List.of(EXPECTED), 0, null, null, ONE_QUESTION, 0, QUESTION_REQUEST, null, null),
            rewrite(ONE_QUESTION));
    }

    @Test
    void decisionNotToSearchMeansNothingToSearchWhenTheSecondLookAgrees()
    {
        Rewriting rewriting = this.rewriter.rewrite(question(), answering(NO_SEARCH, NO_SEARCH));

        assertEquals(List.of(), rewriting.questions());
        assertEquals(false, rewriting.search());
        assertNull(rewriting.failure());
        assertEquals(new Rewriting(false, List.of(), 0, null, null, NO_SEARCH, 0, QUESTION_REQUEST, null, null),
            rewriting.firstLook());
    }

    @Test
    void secondLookSendsTheIdenticalRequestAgain()
    {
        this.rewriter.rewrite(question().but().reasoningEffort("low").build(), answering(NO_SEARCH, NO_SEARCH));

        assertEquals(2, this.sent.size());
        assertEquals(this.sent.get(0), this.sent.get(1));
    }

    @Test
    void secondLookThatSearchesGivesItsQuestions()
    {
        Rewriting rewriting = this.rewriter.rewrite(question(), answering(NO_SEARCH, ONE_QUESTION));

        assertEquals(new Rewriting(true, List.of(EXPECTED), 0, null, null, ONE_QUESTION, 0, QUESTION_REQUEST, null,
            new Rewriting(false, List.of(), 0, null, null, NO_SEARCH, 0, QUESTION_REQUEST, null, null)), rewriting);
        assertLogged(0);
    }

    @Test
    void secondLookThatSearchesWithoutQuestionSearchesTheLastMessage()
    {
        Rewriting rewriting =
            this.rewriter.rewrite(question(), answering(NO_SEARCH, "{\"search\": true, \"questions\": []}"));

        assertNull(rewriting.questions());
        assertEquals(true, rewriting.search());
        assertNull(rewriting.failure());
        assertEquals(false, rewriting.firstLook().search());
    }

    @Test
    void failedSecondLookSearchesTheLastMessageAndIsLoggedWithoutItsText()
    {
        Rewriting rewriting = this.rewriter.rewrite(question(), answering(NO_SEARCH, "secret answer"));

        assertFailure(Failure.INVALID_JSON, rewriting);
        assertEquals("secret answer", rewriting.answer());
        assertEquals(NO_SEARCH, rewriting.firstLook().answer());
        assertEquals(Level.WARN, this.logCapture.getLogEvent(0).getLevel());
        assertFalse(this.logCapture.getMessage(0).contains("secret"), this.logCapture.getMessage(0));
        assertLogged(1);
    }

    @Test
    void secondLookWithAModelErrorSearchesTheLastMessage()
    {
        Rewriting rewriting = this.rewriter.rewrite(question(), request -> {
            this.sent.add(request);
            if (this.sent.size() > 1) {
                throw new RequestError(503, "overloaded");
            }
            return result(NO_SEARCH);
        });

        assertFailure(Failure.MODEL_ERROR, rewriting);
        assertEquals(false, rewriting.firstLook().search());
        assertLogged(1);
    }

    @Test
    void decisionToSearchMakesNoSecondCall()
    {
        Rewriting rewriting = this.rewriter.rewrite(question(), answering(ONE_QUESTION, NO_SEARCH));

        assertEquals(1, this.sent.size());
        assertEquals(List.of(EXPECTED), rewriting.questions());
        assertNull(rewriting.firstLook());
    }

    @Test
    void failedFirstLookMakesNoSecondCall()
    {
        Rewriting rewriting = this.rewriter.rewrite(question(), answering("not JSON", NO_SEARCH));

        assertEquals(1, this.sent.size());
        assertFailure(Failure.INVALID_JSON, rewriting);
        assertNull(rewriting.firstLook());
        assertLogged(1);
    }

    @Test
    void eachLookHasTheDurationOfItsCall()
    {
        Rewriting rewriting = this.rewriter.rewrite(question(), request -> {
            this.sent.add(request);
            this.nanoTime.addAndGet(this.sent.size() == 1 ? 1_000_000_000L : 500_000_000L);
            return result(this.sent.size() == 1 ? NO_SEARCH : ONE_QUESTION);
        });

        assertEquals(1000, rewriting.firstLook().durationMillis());
        assertEquals(500, rewriting.durationMillis());
    }

    @Test
    void questionsAreIgnoredWhenTheDecisionIsNotToSearch()
    {
        String answer = "{\"search\": false, \"questions\": [{\"question\": \"q\"}, {\"question\": 5}]}";
        Rewriting rewriting = this.rewriter.rewrite(question(), answering(answer, answer));

        assertEquals(List.of(), rewriting.questions());
        assertEquals(false, rewriting.search());
        assertNull(rewriting.failure());
    }

    @Test
    void decisionToSearchWithoutQuestionSearchesTheLastMessage()
    {
        Rewriting rewriting = rewrite("{\"search\": true, \"questions\": []}");

        // No question to search for: the last message is searched, which is no failure.
        assertNull(rewriting.questions());
        assertEquals(true, rewriting.search());
        assertNull(rewriting.failure());
        assertLogged(0);
    }

    @Test
    void moreThanThreeQuestionsAreCut()
    {
        Rewriting rewriting = rewrite("{\"search\":true,\"questions\":[{\"question\":\"one\"},{\"question\":\"two\"},"
            + "{\"question\":\"three\"},{\"question\":\"four\"},{\"question\":\"five\"}]}");

        assertEquals(List.of("one", "two", "three"), rewriting.questions().stream().map(SearchQuestion::text).toList());
        assertEquals(2, rewriting.droppedQuestions());
    }

    @Test
    void missingListsAreEmptyAndUnknownFieldsAreIgnored()
    {
        Rewriting rewriting = rewrite("{\"reasoning\":\"none\",\"search\":true,\"questions\":[{\"question\":\"one\",\"terms\":null,"
            + "\"weight\":3}]}");

        assertEquals(List.of(question("one", List.of(), List.of())), rewriting.questions());
    }

    @Test
    void blankAndDuplicateEntriesAreLeftOut()
    {
        Rewriting rewriting = rewrite("{\"search\":true,\"questions\":[{\"question\":\" LDAP in XWiki? \","
            + "\"terms\":[\" LDAP \",\"ldap\",\" \",\"XWiki\"],\"alternatives\":[\"\",\"xwiki\",\"AD\",\"ad\"]},"
            + "{\"question\":\"ldap   in xwiki?\"}]}");

        assertEquals(List.of(question("LDAP in XWiki?", List.of("LDAP", "XWiki"), List.of("AD"))),
            rewriting.questions());
    }

    @Test
    void overlongTermsAreLeftOut()
    {
        String longest = "X".repeat(200);
        String tooLong = "Y".repeat(201);
        ChatCompletionRequest request = request(new ChatMessage(USER, QUESTION + " " + longest + " " + tooLong));

        Rewriting rewriting = rewrite(request, "{\"search\":true,\"questions\":[{\"question\":\"q\",\"terms\":[\"" + longest + "\",\""
            + tooLong + "\"],\"alternatives\":[\"" + tooLong + "\"]}]}");

        assertEquals(List.of(question("q", List.of(longest), List.of())), rewriting.questions());
    }

    @Test
    void termOnlyInAnAssistantMessageBecomesAnAlternative()
    {
        ChatCompletionRequest request = request(new ChatMessage(USER, "Which authenticator do I need?"),
            new ChatMessage(ASSISTANT, "The LDAP authenticator."), new ChatMessage(USER, "How do I install it?"));

        Rewriting rewriting = rewrite(request, "{\"search\":true,\"questions\":[{\"question\":\"How to install the LDAP "
            + "authenticator?\",\"terms\":[\"LDAP\",\"Authenticator\"],\"alternatives\":[\"Active Directory\"]}]}");

        assertEquals(List.of(question("How to install the LDAP authenticator?", List.of("Authenticator"),
            List.of("Active Directory", "LDAP"))), rewriting.questions());
    }

    @Test
    void termOnlyInTheMessageXWikiSentForAnEarlierQuestionBecomesAnAlternative()
    {
        ChatCompletionRequest request = request(sentQuestion("Which authenticator do I need?",
            "<documents>\n<document>Use the LDAP authenticator.</document>\n</documents>\n\n"),
            new ChatMessage(ASSISTANT, "The one in the documents."), new ChatMessage(USER, "How do I install it?"));

        Rewriting rewriting = rewrite(request, "{\"search\":true,\"questions\":[{\"question\":"
            + "\"How to install the LDAP authenticator?\",\"terms\":[\"LDAP\",\"Authenticator\"],"
            + "\"alternatives\":[]}]}");

        // Typed by the user: a term; only in the documents XWiki sent with the question: an alternative.
        assertEquals(List.of(question("How to install the LDAP authenticator?", List.of("Authenticator"),
            List.of("LDAP"))), rewriting.questions());
    }

    @Test
    void termInTheSystemMessageOfTheClientStaysATerm()
    {
        ChatCompletionRequest request =
            request(new ChatMessage(SYSTEM, "The user runs XWiki 17.4."), new ChatMessage(USER, "How do I upgrade?"));

        Rewriting rewriting = rewrite(request,
            "{\"search\":true,\"questions\":[{\"question\":\"How to upgrade XWiki 17.4?\",\"terms\":[\"xwiki 17.4\"]}]}");

        assertEquals(List.of(question("How to upgrade XWiki 17.4?", List.of("xwiki 17.4"), List.of())),
            rewriting.questions());
    }

    @Test
    void oneJsonFenceIsAccepted()
    {
        assertEquals(List.of(EXPECTED), rewrite("```json\n" + ONE_QUESTION + "\n```\n").questions());
    }

    @Test
    void fenceWithTextAroundItFails()
    {
        assertFailure(Failure.INVALID_JSON, rewrite("Here you are:\n```json\n" + ONE_QUESTION + "\n```"));
        assertLogged(1);
    }

    @Test
    void twoFencesFail()
    {
        assertFailure(Failure.INVALID_JSON,
            rewrite("```json\n" + ONE_QUESTION + "\n```\n```json\n" + ONE_QUESTION + "\n```"));
        assertLogged(1);
    }

    @Test
    void fenceWithoutLanguageFails()
    {
        assertFailure(Failure.INVALID_JSON, rewrite("```\n" + ONE_QUESTION + "\n```"));
        assertLogged(1);
    }

    @Test
    void thinkingBeforeTheJSONFails()
    {
        assertFailure(Failure.INVALID_JSON, rewrite("<think>The user asks about LDAP.</think>\n" + ONE_QUESTION));
        assertLogged(1);
    }

    @Test
    void answerThatIsNoJSONFailsAndIsLoggedWithoutItsText()
    {
        Rewriting rewriting = rewrite("{\"questions\": [secret question");

        assertFailure(Failure.INVALID_JSON, rewriting);
        assertEquals("{\"questions\": [secret question", rewriting.answer());
        assertEquals(Level.WARN, this.logCapture.getLogEvent(0).getLevel());
        String logged = this.logCapture.getMessage(0);
        assertFalse(logged.contains("secret"), logged);
        assertTrue(logged.contains("line 1, column"), logged);
    }

    static Stream<Arguments> wrongStructures()
    {
        return Stream.of(
            Arguments.of("[]", "The answer is not a JSON object."),
            Arguments.of("{\"questions\":[]}", "The answer has no boolean \"search\"."),
            Arguments.of("{\"search\":\"true\",\"questions\":[]}", "The answer has no boolean \"search\"."),
            Arguments.of("{\"search\":true}", "The answer has no array \"questions\"."),
            Arguments.of("{\"search\":true,\"questions\":{}}", "The answer has no array \"questions\"."),
            Arguments.of("{\"search\":true,\"questions\":[1]}", "questions[0] is not an object."),
            Arguments.of("{\"search\":true,\"questions\":[{\"question\":5}]}", "questions[0].question is not a text."),
            Arguments.of("{\"search\":true,\"questions\":[{\"terms\":[]}]}", "questions[0].question is not a text."),
            Arguments.of("{\"search\":true,\"questions\":[{\"question\":\" \"}]}", "questions[0].question is blank."),
            Arguments.of("{\"search\":true,\"questions\":[{\"question\":\"q\"},{\"question\":\"r\",\"terms\":\"x\"}]}",
                "questions[1].terms is not an array."),
            Arguments.of("{\"search\":true,\"questions\":[{\"question\":\"q\",\"alternatives\":[\"a\",1]}]}",
                "questions[0].alternatives[1] is not a text."));
    }

    @ParameterizedTest
    @MethodSource("wrongStructures")
    void wrongStructureFailsWithItsPath(String answer, String detail)
    {
        Rewriting rewriting = rewrite(answer);

        assertEquals(
            new Rewriting(null, null, 0, Failure.INVALID_RESULT, detail, answer, 0, QUESTION_REQUEST, null, null),
            rewriting);
        assertTrue(this.logCapture.getMessage(0).contains(detail), this.logCapture.getMessage(0));
    }

    @Test
    void modelErrorFailsAndOnlyItsStatusIsLogged()
    {
        Rewriting rewriting = this.rewriter.rewrite(question(), request -> {
            throw new RequestError(400, "response_format is not supported for: secret question");
        });

        // The trace has the whole error, the log only the HTTP status: the error of the server can quote the input.
        assertEquals(new Rewriting(null, null, 0, Failure.MODEL_ERROR,
            "RequestError: 400: response_format is not supported for: secret question", null, 0, QUESTION_REQUEST,
            null, null), rewriting);
        assertEquals("The model [AI.Models.Assistant] did not rewrite the question for the context search "
            + "(MODEL_ERROR: HTTP status 400), the last message is searched instead.", this.logCapture.getMessage(0));
    }

    @Test
    void otherModelErrorIsLoggedWithItsClassOnly()
    {
        Rewriting rewriting = this.rewriter.rewrite(question(), request -> {
            throw new IllegalStateException("secret question");
        });

        assertEquals("IllegalStateException: secret question", rewriting.failureDetail());
        assertEquals("The model [AI.Models.Assistant] did not rewrite the question for the context search "
            + "(MODEL_ERROR: IllegalStateException), the last message is searched instead.",
            this.logCapture.getMessage(0));
    }

    @Test
    void missingAnswerFails()
    {
        assertFailure(Failure.NO_ANSWER, this.rewriter.rewrite(question(), request -> null));
        assertFailure(Failure.NO_ANSWER, this.rewriter.rewrite(question(),
            request -> new ChatCompletionResult(null, null, 0, null, List.of(), null)));
        assertFailure(Failure.NO_ANSWER, rewrite(" \n"));
        assertLogged(3);
    }

    @Test
    void unavailableModelFailsWithItsReasonLoggedAsDebug()
    {
        assertEquals(
            new Rewriting(null, null, 0, Failure.MODEL_UNAVAILABLE, "No access to the model.", null, 0, null, null,
                null),
            this.rewriter.unavailable(question(), "No access to the model."));
        // The trace of a model that is not running gets a new rewriter for every request: no warning each time.
        assertEquals(Level.DEBUG, this.logCapture.getLogEvent(0).getLevel());
        assertLogged(1);
    }

    @Test
    void firstFailureIsLoggedAsWarningLaterOnesAsDebug()
    {
        rewrite("not JSON");
        rewrite("not JSON either");

        assertEquals(Level.WARN, this.logCapture.getLogEvent(0).getLevel());
        assertEquals(Level.DEBUG, this.logCapture.getLogEvent(1).getLevel());
        assertLogged(2);
        assertTrue(this.logCapture.getMessage(0).startsWith("The model [AI.Models.Assistant] did not rewrite the "
            + "question for the context search (INVALID_JSON"), this.logCapture.getMessage(0));
    }

    @Test
    void durationIsTheTimeOfTheCallAndTheValidation()
    {
        Rewriting rewriting = this.rewriter.rewrite(question(), request -> {
            this.nanoTime.addAndGet(1_500_000_000L);
            return result(ONE_QUESTION);
        });

        assertEquals(1500, rewriting.durationMillis());
    }

    /**
     * Asserts the number of log messages; their text is asserted where it matters.
     */
    private void assertLogged(int count)
    {
        assertEquals(count, this.logCapture.size());
        for (int i = 0; i < count; i++) {
            this.logCapture.getMessage(i);
        }
    }

    private void assertFailure(Failure failure, Rewriting rewriting)
    {
        assertEquals(failure, rewriting.failure());
        assertNull(rewriting.questions());
    }
}
