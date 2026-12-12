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
     * The system message of the answer for the context prompt "Answer.".
     */
    private static final String INSTRUCTIONS = "Answer.\n\n" + RAGPromptMessages.REFERENCE;

    private static final String ONE_QUESTION =
        "{\"questions\":[{\"question\":\"How to configure LDAP in XWiki 17.4?\",\"terms\":[\"XWiki 17.4\",\"LDAP\"],"
            + "\"alternatives\":[\"Active Directory\"]}]}";

    private static final SearchQuestion EXPECTED = new SearchQuestion("How to configure LDAP in XWiki 17.4?",
        List.of("XWiki 17.4", "LDAP"), List.of("Active Directory"));

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.DEBUG);

    private final List<ChatCompletionRequest> sent = new ArrayList<>();

    private final AtomicLong nanoTime = new AtomicLong();

    private final QuestionRewriter rewriter =
        new QuestionRewriter(new RAGPromptMessages("Answer."), this.nanoTime::get);

    private static ChatCompletionRequest request(ChatMessage... messages)
    {
        return ChatCompletionRequest.builder().model(MODEL).messages(List.of(messages)).build();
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
     * @return a model that records the requests and answers with the given content
     */
    private FailableFunction<ChatCompletionRequest, ChatCompletionResult, IOException> answering(String content)
    {
        return request -> {
            this.sent.add(request);
            return result(content);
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
    void requestHasTheSystemMessageOfTheAnswerAndTheInstructionAfterTheQuestion()
    {
        ChatMessage system = new ChatMessage(SYSTEM, "Be brief.");
        ChatMessage first = new ChatMessage(USER, "What is XWiki?");
        ChatMessage answer = new ChatMessage(ASSISTANT, "A wiki.");
        ChatCompletionRequest request = request(system, first, answer, new ChatMessage(USER, QUESTION));

        rewrite(request, ONE_QUESTION);

        List<ChatMessage> expected = List.of(new ChatMessage(SYSTEM, INSTRUCTIONS + "\n\nBe brief."), first, answer,
            new ChatMessage(USER, QUESTION + "\n\n" + QuestionRewriter.INSTRUCTION));
        assertEquals(expected, this.sent.get(0).messages());
        // Everything before the last message is what the answer request starts with.
        assertEquals(new RAGPromptMessages("Answer.").withInstructions(request.messages()).subList(0, 3),
            expected.subList(0, 3));
    }

    @Test
    void requestAsksForTheSchemaWithTheReasoningEffortOfTheClientAndNothingElse()
    {
        ChatCompletionRequest request = question().but().temperature(0.2).topP(0.9).n(2).stream(true)
            .stop(List.of("END")).maxTokens(10).presencePenalty(0.1).frequencyPenalty(0.1).logitBias(Map.of("1", 2))
            .reasoningEffort("low").build();

        rewrite(request, ONE_QUESTION);

        assertEquals(ChatCompletionRequest.builder().model(MODEL)
            .messages(List.of(new ChatMessage(SYSTEM, INSTRUCTIONS),
                new ChatMessage(USER, QUESTION + "\n\n" + QuestionRewriter.INSTRUCTION)))
            .reasoningEffort("low").responseFormat(QuestionRewriter.RESPONSE_FORMAT).build(), this.sent.get(0));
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
              "type": "object", "additionalProperties": false, "required": ["questions"],
              "properties": {"questions": {"type": "array", "maxItems": 3, "items": {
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
        assertEquals(new Rewriting(List.of(EXPECTED), 0, null, null, ONE_QUESTION, 0), rewrite(ONE_QUESTION));
    }

    @Test
    void emptyListMeansNothingToSearch()
    {
        Rewriting rewriting = rewrite("{\"questions\": []}");

        assertEquals(List.of(), rewriting.questions());
        assertNull(rewriting.failure());
    }

    @Test
    void moreThanThreeQuestionsAreCut()
    {
        Rewriting rewriting = rewrite("{\"questions\":[{\"question\":\"one\"},{\"question\":\"two\"},"
            + "{\"question\":\"three\"},{\"question\":\"four\"},{\"question\":\"five\"}]}");

        assertEquals(List.of("one", "two", "three"), rewriting.questions().stream().map(SearchQuestion::text).toList());
        assertEquals(2, rewriting.droppedQuestions());
    }

    @Test
    void missingListsAreEmptyAndUnknownFieldsAreIgnored()
    {
        Rewriting rewriting = rewrite("{\"reasoning\":\"none\",\"questions\":[{\"question\":\"one\",\"terms\":null,"
            + "\"weight\":3}]}");

        assertEquals(List.of(question("one", List.of(), List.of())), rewriting.questions());
    }

    @Test
    void blankAndDuplicateEntriesAreLeftOut()
    {
        Rewriting rewriting = rewrite("{\"questions\":[{\"question\":\" LDAP in XWiki? \","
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

        Rewriting rewriting = rewrite(request, "{\"questions\":[{\"question\":\"q\",\"terms\":[\"" + longest + "\",\""
            + tooLong + "\"],\"alternatives\":[\"" + tooLong + "\"]}]}");

        assertEquals(List.of(question("q", List.of(longest), List.of())), rewriting.questions());
    }

    @Test
    void termOnlyInAnAssistantMessageBecomesAnAlternative()
    {
        ChatCompletionRequest request = request(new ChatMessage(USER, "Which authenticator do I need?"),
            new ChatMessage(ASSISTANT, "The LDAP authenticator."), new ChatMessage(USER, "How do I install it?"));

        Rewriting rewriting = rewrite(request, "{\"questions\":[{\"question\":\"How to install the LDAP "
            + "authenticator?\",\"terms\":[\"LDAP\",\"Authenticator\"],\"alternatives\":[\"Active Directory\"]}]}");

        assertEquals(List.of(question("How to install the LDAP authenticator?", List.of("Authenticator"),
            List.of("Active Directory", "LDAP"))), rewriting.questions());
    }

    @Test
    void termInTheSystemMessageOfTheClientStaysATerm()
    {
        ChatCompletionRequest request =
            request(new ChatMessage(SYSTEM, "The user runs XWiki 17.4."), new ChatMessage(USER, "How do I upgrade?"));

        Rewriting rewriting = rewrite(request,
            "{\"questions\":[{\"question\":\"How to upgrade XWiki 17.4?\",\"terms\":[\"xwiki 17.4\"]}]}");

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
            Arguments.of("[]", "The answer is not an object with the array \"questions\"."),
            Arguments.of("{}", "The answer is not an object with the array \"questions\"."),
            Arguments.of("{\"questions\":{}}", "The answer is not an object with the array \"questions\"."),
            Arguments.of("{\"questions\":[1]}", "questions[0] is not an object."),
            Arguments.of("{\"questions\":[{\"question\":5}]}", "questions[0].question is not a text."),
            Arguments.of("{\"questions\":[{\"terms\":[]}]}", "questions[0].question is not a text."),
            Arguments.of("{\"questions\":[{\"question\":\" \"}]}", "questions[0].question is blank."),
            Arguments.of("{\"questions\":[{\"question\":\"q\"},{\"question\":\"r\",\"terms\":\"x\"}]}",
                "questions[1].terms is not an array."),
            Arguments.of("{\"questions\":[{\"question\":\"q\",\"alternatives\":[\"a\",1]}]}",
                "questions[0].alternatives[1] is not a text."));
    }

    @ParameterizedTest
    @MethodSource("wrongStructures")
    void wrongStructureFailsWithItsPath(String answer, String detail)
    {
        Rewriting rewriting = rewrite(answer);

        assertEquals(new Rewriting(null, 0, Failure.INVALID_RESULT, detail, answer, 0), rewriting);
        assertTrue(this.logCapture.getMessage(0).contains(detail), this.logCapture.getMessage(0));
    }

    @Test
    void modelErrorFailsAndOnlyItsStatusIsLogged()
    {
        Rewriting rewriting = this.rewriter.rewrite(question(), request -> {
            throw new RequestError(400, "response_format is not supported for: secret question");
        });

        // The trace has the whole error, the log only the HTTP status: the error of the server can quote the input.
        assertEquals(new Rewriting(null, 0, Failure.MODEL_ERROR,
            "RequestError: 400: response_format is not supported for: secret question", null, 0), rewriting);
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
        assertEquals(new Rewriting(null, 0, Failure.MODEL_UNAVAILABLE, "No access to the model.", null, 0),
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
