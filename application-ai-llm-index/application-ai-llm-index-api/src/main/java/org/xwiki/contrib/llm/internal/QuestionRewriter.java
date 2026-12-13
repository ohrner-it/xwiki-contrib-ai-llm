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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.commons.lang3.function.FailableFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xwiki.contrib.llm.RequestError;
import org.xwiki.contrib.llm.SearchQuestion;
import org.xwiki.contrib.llm.openai.ChatCompletionRequest;
import org.xwiki.contrib.llm.openai.ChatCompletionResult;
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.contrib.llm.openai.ResponseFormat;
import org.xwiki.contrib.llm.rest.RAGTrace.Rewriting;
import org.xwiki.contrib.llm.rest.RAGTrace.Rewriting.Failure;

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

/**
 * Lets the model of the context search rewrite the last message of a conversation into the questions to search for:
 * first the decision whether the message needs a search at all, then standalone questions, at most
 * {@value #MAX_QUESTIONS}, each with the exact terms it needs and alternatives of these terms.
 * <p>
 * The request is short and of its own: the rewriting instruction as system message, {@link #INSTRUCTION} unless another
 * one is configured or given for a trace, then the last messages of the conversation, without the system messages of
 * the client, and the last message. Before the last message, at most {@value #MAX_EARLIER_QUESTIONS} questions with
 * their answers and {@value #MAX_EARLIER_CHARACTERS} characters are sent, the oldest whole messages left out first,
 * starting with a question: follow-up questions almost always refer to the last messages, and what was said earlier
 * is then searched again, which is the safe direction. Its reasoning effort is the one of the settings of the
 * rewriting, which replaces the one of the model, so that a reasoning model can answer it without thinking; without
 * one, the request has the one of the client, as an answer request has.
 * <p>
 * The answer is asked for as JSON following a schema ({@link #RESPONSE_FORMAT}): the boolean {@code search} first,
 * as a model that decides first misses fewer searches, then the questions. As an AI server may ignore the schema, the
 * answer is read with a JSON parser and checked either way. The format is the same whatever the instruction: an
 * answer in another format fails the rewriting. Without a search, questions given anyway are not used; a
 * search without question searches the last message. A term that occurs in no message of the user and not in the
 * system message of the client is the model's own, and is searched as an alternative only.
 * <p>
 * A decision not to search is checked with a second look: the identical request is sent once more, and nothing is
 * searched only when the second answer decides so as well. Otherwise the second answer counts: its questions, the
 * last message when it has none, and the last message as well when the second call fails. A missed search is the
 * worse error, as the model then answers without the wiki; measured with a reasoning model answering without
 * thinking, the second look removed nearly all missed searches, at the price of a second short call for the messages
 * that need no search.
 * <p>
 * A failure is logged at the level warning the first time for a rewriter and the rewriters derived from it with
 * another instruction (see {@link #withInstruction(String)}), and at the level debug afterwards, so that an AI server
 * that refuses every request does not fill the log; a missing model only at the level debug. A failure of an
 * instruction tried in a trace thus uses up the warning of the model's rewriter; the trace shows its failures. The log
 * contains neither the answer nor the conversation, nor the message of an error of the AI server, which can quote
 * them: the trace shows them.
 *
 * @version $Id$
 * @since 1.0.2
 */
final class QuestionRewriter
{
    /**
     * The largest number of questions searched for a message.
     */
    static final int MAX_QUESTIONS = 3;

    /**
     * The longest term or alternative searched, in characters: a longer one is no term, and is left out.
     */
    static final int MAX_TERM_LENGTH = 200;

    /**
     * The largest number of questions of the user sent with their answers before the last message.
     */
    static final int MAX_EARLIER_QUESTIONS = 3;

    /**
     * The largest number of characters of the messages sent before the last message.
     */
    static final int MAX_EARLIER_CHARACTERS = 4000;

    /**
     * The default rewriting instruction, as system message before the conversation: rules in plain language and
     * examples, as measured with a reasoning model answering without reasoning.
     * <p>
     * Its length matters as well: AI servers that cache prompt prefixes in blocks (vLLM, for instance in blocks of
     * 896 tokens for hybrid models) reuse the instruction only when it fills at least one block. This text is
     * slightly longer than 896 tokens, which made the rewriting about twice as fast on such a server; check the
     * cached tokens of the rewriting request after changing it.
     */
    static final String INSTRUCTION = """
        You help an assistant that answers questions about the content of a wiki. Before the assistant answers the \
        user's latest message, the wiki is searched for pages that help with the answer. Your job is to write what to \
        search for. Do not answer the message yourself.

        1. First decide if a search is needed. It is not needed only when the latest message asks for nothing new, for \
        example "thanks", "hello", or "please make your answer shorter" or "translate it". Everything else needs a \
        search, follow-up questions too. If you are unsure, search.
        2. Write one search question for each thing the user wants to know. Two different things: two questions. One \
        thing: exactly one question, even if the message is long. Never write the same question again in other words. \
        At most 3 questions. Write questions only for what the latest message asks. Do not repeat questions from \
        earlier in the chat; they have already been answered. If two questions would find the same wiki pages, write \
        only one.
        3. Each question must make sense on its own, without the chat. When the user refers to something from earlier \
        in the chat ("the first tool", "the second one", "it"), find exactly that thing in the chat and name it. If \
        the user accepts questions that the assistant offered to look up ("yes, please", "the second one"), write the \
        questions the user accepted.
        4. Write the questions in the language of the user.
        5. In "terms", copy the important words exactly as the user wrote them: names, product names, error codes, \
        serial numbers, technical terms.
        6. In "alternatives", put other words the wiki might use for them, if you can think of any. Otherwise leave it \
        empty.

        Examples (the chat, then your answer):
        1. user: Which database does the CRM use? / assistant: PostgreSQL 15. / user: How do I back it up?
        {"search": true, "questions": [{"question": "How do I back up the PostgreSQL database of the CRM?", "terms": \
        ["CRM"], "alternatives": ["PostgreSQL"]}]}
        2. user: Where do I request a parking permit, and when is the canteen open?
        {"search": true, "questions": [{"question": "Where do I request a parking permit?", "terms": ["parking \
        permit"], "alternatives": []}, {"question": "When is the canteen open?", "terms": ["canteen"], "alternatives": \
        []}]}
        3. user: Great, thank you!
        {"search": false, "questions": []}
        4. user: Can you translate your answer into German?
        {"search": false, "questions": []}
        5. user: The backup log says "job 17 failed: ERR-4711 quota exceeded". What does ERR-4711 mean?
        {"search": true, "questions": [{"question": "What does the backup error ERR-4711 quota exceeded mean?", \
        "terms": ["ERR-4711"], "alternatives": ["quota exceeded"]}]}
        6. user: We moved our team to the new office in March. Since then the displays next to the meeting rooms show \
        the wrong calendar, and some colleagues cannot book rooms at all. We already restarted the displays twice. How \
        do we connect the room displays to the right calendar?
        {"search": true, "questions": [{"question": "How do I connect the meeting room displays to the right \
        calendar?", "terms": ["room displays", "calendar"], "alternatives": ["room booking display"]}]}
        7. user: Can I book a desk? / assistant: Nothing found. Shall I look up "How do I book a meeting room?" / \
        user: Yes, please.
        {"search": true, "questions": [{"question": "How do I book a meeting room?", "terms": ["meeting room"], \
        "alternatives": []}]}
        8. user: Can I use my phone abroad? / assistant: I can look up: 1. Who pays roaming? 2. How do I get a travel \
        SIM? 3. Which countries are included? / user: The second one.
        {"search": true, "questions": [{"question": "How do I get a travel SIM?", "terms": ["travel SIM"], \
        "alternatives": []}]}
        Reply only with JSON in this form, nothing else:
        {"search": true, "questions": [{"question": "...", "terms": ["..."], "alternatives": ["..."]}]}""";

    /**
     * The format of the answer: a JSON object following {@link #SCHEMA}.
     */
    static final ResponseFormat RESPONSE_FORMAT =
        new ResponseFormat("json_schema", new ResponseFormat.JsonSchema("search_questions", null, readSchema(), true));

    /**
     * The JSON schema of the answer. All properties are required and no other is allowed, as servers that follow a
     * schema strictly require.
     */
    private static final String SCHEMA = """
        {"type": "object", "additionalProperties": false, "required": ["search", "questions"],
         "properties": {"search": {"type": "boolean"}, "questions": {"type": "array", "maxItems": 3, "items": {
           "type": "object", "additionalProperties": false, "required": ["question", "terms", "alternatives"],
           "properties": {"question": {"type": "string"},
                          "terms": {"type": "array", "items": {"type": "string"}},
                          "alternatives": {"type": "array", "items": {"type": "string"}}}}}}}""";

    private static final Logger LOGGER = LoggerFactory.getLogger(QuestionRewriter.class);

    private static final String LOG_MESSAGE =
        "The model [{}] did not rewrite the question for the context search ({}{}), the last message is searched "
            + "instead.";

    private static final String DETAIL_SEPARATOR = ": ";

    private static final String USER = "user";

    private static final String SYSTEM = "system";

    private static final String DEVELOPER = "developer";

    private static final String QUESTIONS = "questions";

    private static final String SEARCH = "search";

    private static final String QUESTION = "question";

    private static final String JSON_FENCE_START = "```json";

    private static final String FENCE = "```";

    private static final ObjectMapper OBJECT_MAPPER =
        JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    private final String reasoningEffort;

    private final String instruction;

    private final LongSupplier nanoTime;

    private final AtomicBoolean failureLogged;

    /**
     * @param reasoningEffort the reasoning effort of the rewriting request, which replaces the one of the model, or
     *     {@code null} for the one of the model
     * @param instruction the rewriting instruction; blank or {@code null} for {@link #INSTRUCTION}
     */
    QuestionRewriter(String reasoningEffort, String instruction)
    {
        this(reasoningEffort, instruction, System::nanoTime);
    }

    /**
     * @param reasoningEffort the reasoning effort of the rewriting request, which replaces the one of the model, or
     *     {@code null} for the one of the model
     * @param instruction the rewriting instruction; blank or {@code null} for {@link #INSTRUCTION}
     * @param nanoTime the clock that measures the duration of the rewriting, in nanoseconds
     */
    QuestionRewriter(String reasoningEffort, String instruction, LongSupplier nanoTime)
    {
        this(reasoningEffort, instruction, nanoTime, new AtomicBoolean());
    }

    private QuestionRewriter(String reasoningEffort, String instruction, LongSupplier nanoTime,
        AtomicBoolean failureLogged)
    {
        this.reasoningEffort = reasoningEffort;
        this.instruction = StringUtils.isBlank(instruction) ? INSTRUCTION : instruction;
        this.nanoTime = nanoTime;
        this.failureLogged = failureLogged;
    }

    /**
     * @param otherInstruction the rewriting instruction; blank or {@code null} for {@link #INSTRUCTION}
     * @return a rewriter like this one with the given instruction, sharing the logging of failures of this one (see
     *     the class)
     */
    QuestionRewriter withInstruction(String otherInstruction)
    {
        return new QuestionRewriter(this.reasoningEffort, otherInstruction, this.nanoTime, this.failureLogged);
    }

    /**
     * @param request the request of the client, ending with a user message with text (see
     *     {@link RAGPromptMessages#getQuestion(List)}); it is not modified
     * @param model the model to ask, without the RAG filter, which processes the request without streaming
     * @return the questions to search for, or the failure; after a second look (see the class), with the first
     *     answer
     */
    Rewriting rewrite(ChatCompletionRequest request,
        FailableFunction<ChatCompletionRequest, ChatCompletionResult, IOException> model)
    {
        ChatCompletionRequest rewritingRequest = buildRequest(request);
        Rewriting first = look(request, rewritingRequest, model, null);
        if (!Boolean.FALSE.equals(first.search())) {
            return first;
        }
        // A missed search is the worse error: the model answers without the wiki. "No search" holds only when the
        // same request answered once more says so again.
        return look(request, rewritingRequest, model, first);
    }

    /**
     * Sends the rewriting request to the model once and reads its answer.
     *
     * @param firstLook the first answer when this is the second look, otherwise {@code null}
     */
    private Rewriting look(ChatCompletionRequest request, ChatCompletionRequest rewritingRequest,
        FailableFunction<ChatCompletionRequest, ChatCompletionResult, IOException> model, Rewriting firstLook)
    {
        long start = this.nanoTime.getAsLong();
        ChatCompletionResult result;
        try {
            result = model.apply(rewritingRequest);
        } catch (IOException | RuntimeException e) {
            // The error of the AI server can quote the request: only its status goes to the log.
            String logDetail = e instanceof RequestError requestError ? "HTTP status " + requestError.getCode()
                : e.getClass().getSimpleName();
            return fail(rewritingRequest, new Answer(Failure.MODEL_ERROR, ExceptionUtils.getRootCauseMessage(e),
                logDetail), null, start, firstLook);
        }
        String content = getContent(result);
        if (StringUtils.isBlank(content)) {
            return fail(rewritingRequest, new Answer(Failure.NO_ANSWER, null, null), content, start, firstLook);
        }
        Answer answer = read(content, request.messages());
        if (answer.failure() != null) {
            return fail(rewritingRequest, answer, content, start, firstLook);
        }
        return new Rewriting(answer.search(), answer.questions(), answer.droppedQuestions(), null, null, content,
            elapsed(start), rewritingRequest.messages(), this.reasoningEffort, firstLook);
    }

    /**
     * @param request the request of the client
     * @param reason why there is no model to ask
     * @return the failure of the rewriting
     */
    Rewriting unavailable(ChatCompletionRequest request, String reason)
    {
        // Not a warning: the trace of a model that is not running gets a new rewriter for every request, and shows
        // the reason.
        LOGGER.debug(LOG_MESSAGE, request.model(), Failure.MODEL_UNAVAILABLE, DETAIL_SEPARATOR + reason);
        return new Rewriting(null, null, 0, Failure.MODEL_UNAVAILABLE, reason, null, 0, null, null, null);
    }

    private ChatCompletionRequest buildRequest(ChatCompletionRequest request)
    {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(new ChatMessage(SYSTEM, this.instruction));
        messages.addAll(getLastMessages(request.messages()));
        ChatCompletionRequest.Builder builder = ChatCompletionRequest.builder()
            .model(request.model())
            .messages(messages)
            .responseFormat(RESPONSE_FORMAT);
        if (this.reasoningEffort != null) {
            builder.reasoningEffort(this.reasoningEffort).fixedReasoningEffort(true);
        } else {
            builder.reasoningEffort(request.reasoningEffort());
        }
        return builder.build();
    }

    /**
     * @return the last message of the conversation, after the messages before it within the limits of the earlier
     *     questions and characters, starting with a question; without the system messages of the client
     */
    private static List<ChatMessage> getLastMessages(List<ChatMessage> messages)
    {
        List<ChatMessage> conversation = messages.stream()
            .filter(message -> !SYSTEM.equals(message.getRole()) && !DEVELOPER.equals(message.getRole())).toList();
        List<ChatMessage> selected = new ArrayList<>();
        selected.add(conversation.get(conversation.size() - 1));
        int questions = 0;
        int characters = 0;
        // From the newest to the oldest: the first message that does not fit leaves out all older ones.
        for (int i = conversation.size() - 2; i >= 0 && questions < MAX_EARLIER_QUESTIONS; i--) {
            ChatMessage message = conversation.get(i);
            characters += StringUtils.length(message.getContent());
            if (characters > MAX_EARLIER_CHARACTERS) {
                break;
            }
            if (USER.equals(message.getRole())) {
                questions++;
            }
            selected.add(0, message);
        }
        // Starting with a question: chat templates that require the messages after the system message to start with
        // the user and to alternate would refuse an answer whose question was left out.
        while (selected.size() > 1 && !USER.equals(selected.get(0).getRole())) {
            selected.remove(0);
        }
        return List.copyOf(selected);
    }

    private static String getContent(ChatCompletionResult result)
    {
        if (result == null || result.choices() == null || result.choices().isEmpty()
            || result.choices().get(0).message() == null)
        {
            return null;
        }
        return result.choices().get(0).message().getContent();
    }

    private Rewriting fail(ChatCompletionRequest rewritingRequest, Answer answer, String content, long start,
        Rewriting firstLook)
    {
        log(rewritingRequest, answer.failure(), answer.logDetail());
        return new Rewriting(null, null, 0, answer.failure(), answer.detail(), content, elapsed(start),
            rewritingRequest.messages(), this.reasoningEffort, firstLook);
    }

    private void log(ChatCompletionRequest request, Failure failure, String detail)
    {
        String suffix = detail == null ? "" : DETAIL_SEPARATOR + detail;
        if (this.failureLogged.compareAndSet(false, true)) {
            LOGGER.warn(LOG_MESSAGE, request.model(), failure, suffix);
        } else {
            LOGGER.debug(LOG_MESSAGE, request.model(), failure, suffix);
        }
    }

    private long elapsed(long start)
    {
        return TimeUnit.NANOSECONDS.toMillis(this.nanoTime.getAsLong() - start);
    }

    /**
     * The answer of the model, read.
     *
     * @param search the decision whether to search, or {@code null} on failure
     * @param questions the questions, none when the decision is not to search, or {@code null} on failure or when
     *     the decision is to search but no question was given
     * @param droppedQuestions the number of questions beyond {@link #MAX_QUESTIONS}
     * @param failure why the answer is not valid, or {@code null}
     * @param detail what is not valid, for the trace
     * @param logDetail what is not valid, for the log: without text of the answer
     */
    private record Answer(Boolean search, List<SearchQuestion> questions, int droppedQuestions, Failure failure,
        String detail, String logDetail)
    {
        Answer(Failure failure, String detail, String logDetail)
        {
            this(null, null, 0, failure, detail, logDetail);
        }
    }

    /**
     * Thrown when the JSON of the answer does not have the structure of the questions.
     */
    private static final class InvalidResultException extends Exception
    {
        private static final long serialVersionUID = 1L;

        InvalidResultException(String message)
        {
            super(message);
        }
    }

    private static Answer read(String content, List<ChatMessage> conversation)
    {
        JsonNode root;
        try {
            root = OBJECT_MAPPER.readTree(unwrapFence(content.strip()));
        } catch (JsonProcessingException e) {
            JsonLocation location = e.getLocation();
            String where = location == null ? "unknown location"
                : "line %d, column %d".formatted(location.getLineNr(), location.getColumnNr());
            return new Answer(Failure.INVALID_JSON, e.getOriginalMessage(), "not valid JSON at " + where);
        }
        try {
            return toQuestions(root, getUserText(conversation));
        } catch (InvalidResultException e) {
            return new Answer(Failure.INVALID_RESULT, e.getMessage(), e.getMessage());
        }
    }

    /**
     * @return the JSON inside a single fence of the language {@code json} around the whole content, or the content
     *     when it has no such fence; a content with any other fence remains invalid JSON
     */
    private static String unwrapFence(String content)
    {
        int lineBreak = content.indexOf('\n');
        if (!content.startsWith(JSON_FENCE_START) || lineBreak < 0
            || !content.substring(JSON_FENCE_START.length(), lineBreak).isBlank() || !content.endsWith(FENCE))
        {
            return content;
        }
        String inside = content.substring(lineBreak + 1, content.length() - FENCE.length());
        // Another fence inside: not a single fence; parsing the content as it is fails.
        return inside.contains(FENCE) ? content : inside;
    }

    /**
     * @return the text of the messages of the user and of the system message of the client, in lower case: where the
     *     exact terms of the questions must come from
     */
    private static String getUserText(List<ChatMessage> conversation)
    {
        StringBuilder text = new StringBuilder();
        for (ChatMessage message : conversation) {
            if ((USER.equals(message.getRole()) || SYSTEM.equals(message.getRole())) && message.getContent() != null) {
                text.append(message.getContent().toLowerCase(Locale.ROOT)).append('\n');
            }
        }
        return text.toString();
    }

    private static Answer toQuestions(JsonNode root, String userText) throws InvalidResultException
    {
        if (!root.isObject()) {
            throw new InvalidResultException("The answer is not a JSON object.");
        }
        if (!root.path(SEARCH).isBoolean()) {
            throw new InvalidResultException("The answer has no boolean \"search\".");
        }
        if (!root.path(SEARCH).booleanValue()) {
            // No search: questions given anyway are not used.
            return new Answer(false, List.of(), 0, null, null, null);
        }
        JsonNode items = root.path(QUESTIONS);
        if (!items.isArray()) {
            throw new InvalidResultException("The answer has no array \"questions\".");
        }
        // The distinct questions, by their text in lower case with single spaces.
        Map<String, SearchQuestion> questions = new LinkedHashMap<>();
        for (int i = 0; i < items.size(); i++) {
            SearchQuestion question = toQuestion(items.get(i), QUESTIONS + index(i), userText);
            questions.putIfAbsent(StringUtils.normalizeSpace(question.text()).toLowerCase(Locale.ROOT), question);
        }
        List<SearchQuestion> kept = questions.values().stream().limit(MAX_QUESTIONS).toList();
        // A search without question: the last message is searched.
        return new Answer(true, kept.isEmpty() ? null : kept, questions.size() - kept.size(), null, null, null);
    }

    private static SearchQuestion toQuestion(JsonNode item, String path, String userText)
        throws InvalidResultException
    {
        if (!item.isObject()) {
            throw new InvalidResultException(path + " is not an object.");
        }
        JsonNode text = item.path(QUESTION);
        if (!text.isTextual()) {
            throw new InvalidResultException(path + ".question is not a text.");
        }
        if (text.asText().isBlank()) {
            throw new InvalidResultException(path + ".question is blank.");
        }
        // The texts by their lower case, so that each is kept once, in its first spelling.
        Map<String, String> terms = new LinkedHashMap<>();
        Map<String, String> ownTerms = new LinkedHashMap<>();
        for (String term : toTexts(item.path("terms"), path + ".terms")) {
            // A term that the user did not write is the model's own.
            (userText.contains(term.toLowerCase(Locale.ROOT)) ? terms : ownTerms)
                .putIfAbsent(term.toLowerCase(Locale.ROOT), term);
        }
        Map<String, String> alternatives = new LinkedHashMap<>();
        for (String alternative : toTexts(item.path("alternatives"), path + ".alternatives")) {
            if (!terms.containsKey(alternative.toLowerCase(Locale.ROOT))) {
                alternatives.putIfAbsent(alternative.toLowerCase(Locale.ROOT), alternative);
            }
        }
        // The model's own terms are searched as alternatives, after those it gave as such.
        ownTerms.forEach(alternatives::putIfAbsent);
        return new SearchQuestion(text.asText().strip(), List.copyOf(terms.values()),
            List.copyOf(alternatives.values()));
    }

    /**
     * @return the texts of a list of texts, stripped, without the blank ones and those longer than
     *     {@link #MAX_TERM_LENGTH}; none when the list is missing
     */
    private static List<String> toTexts(JsonNode list, String path) throws InvalidResultException
    {
        if (list.isMissingNode() || list.isNull()) {
            return List.of();
        }
        if (!list.isArray()) {
            throw new InvalidResultException(path + " is not an array.");
        }
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            if (!list.get(i).isTextual()) {
                throw new InvalidResultException(path + index(i) + " is not a text.");
            }
            String text = list.get(i).asText().strip();
            if (!text.isEmpty() && text.length() <= MAX_TERM_LENGTH) {
                texts.add(text);
            }
        }
        return texts;
    }

    /**
     * @return the index of an element of an array in a path, e.g. {@code [1]}
     */
    private static String index(int index)
    {
        return "[%d]".formatted(index);
    }

    private static Map<String, Object> readSchema()
    {
        try {
            return new ObjectMapper().readValue(SCHEMA, new TypeReference<Map<String, Object>>() { });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The JSON schema of the search questions is not valid JSON.", e);
        }
    }
}
