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
package org.xwiki.contrib.llm.index.test.ui;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.TimeoutException;
import org.xwiki.contrib.llm.test.AIFixtures;
import org.xwiki.contrib.llm.test.OpenAIStubServer;
import org.xwiki.contrib.llm.test.po.ChatPage;
import org.xwiki.contrib.llm.test.po.ChatWidgetElement;
import org.xwiki.contrib.llm.test.po.RAGTraceFormElement;
import org.xwiki.contrib.llm.test.po.TextWithDefaultPropertyPane;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.test.docker.junit5.TestConfiguration;
import org.xwiki.test.docker.junit5.TestReference;
import org.xwiki.test.docker.junit5.UITest;
import org.xwiki.test.ui.TestUtils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Chats with a model that searches a collection of wiki pages for the context of its answers, against an AI server
 * stub computing the embeddings and answering the chat.
 *
 * @version $Id$
 */
@UITest(sshPorts = { RAGIT.AI_SERVER_PORT })
class RAGIT
{
    /** The port of the AI server stub, which a wiki in a container reaches through the test container network. */
    static final int AI_SERVER_PORT = 8977;

    private static final String SERVER = "Stub";

    private static final String COLLECTION = "RAGTest";

    private static final String ADMIN = "RAGAdmin";

    private static final String PASSWORD = "pass";

    private static final String ALL_USERS = "XWiki.XWikiAllGroup";

    private static final String FACT = "The keeper of the Blauberg lighthouse is called Ottilie.";

    private static final String DUTIES_QUESTION = "What are the duties of the Blauberg lighthouse keeper?";

    private static final String KEEPER_QUESTION = "Who keeps the Blauberg lighthouse?";

    private static final String FOLLOW_UP = "And what is her name?";

    private static final String SAVED_INSTRUCTION = "Write the search questions for the lighthouse wiki.";

    private static final String KEEPING_MODEL = "Keeping model";

    /** The answer of the rewriting that the message needs no search. */
    private static final String NO_SEARCH = "{\"search\": false, \"questions\": []}";

    private static final String SYSTEM = "system";

    private static final String USER = "user";

    /** The start of the search results in a user message. */
    private static final String DOCUMENTS = "<documents>\n";

    /** What the model gets instead of the chunks of a page that the conversation already contains. */
    private static final String IN_CONVERSATION =
        "Passages of this page found for this question are already in the documents of an earlier message.";

    /** The text around the search results in the last user message, before the question. */
    private static final String DOCUMENTS_WRAPPING = "<documents>\n</documents>\n\n";

    private static final List<String> MANUAL_STEPS = List.of(
        "Step 1: the duties of the Blauberg lighthouse keeper include cleaning the lamp.",
        "Step 2: the duties of the Blauberg lighthouse keeper include winding the clock.",
        "Step 3: the duties of the Blauberg lighthouse keeper include logging the ships.",
        "Step 4: the duties of the Blauberg lighthouse keeper include painting the door.",
        "Step 5: the duties of the Blauberg lighthouse keeper include checking the fog horn.",
        "Step 6: the duties of the Blauberg lighthouse keeper include sweeping the stairs.");

    private static OpenAIStubServer aiServer;

    @BeforeAll
    static void startAIServer() throws Exception
    {
        aiServer = new OpenAIStubServer(AI_SERVER_PORT);
    }

    @AfterAll
    static void stopAIServer()
    {
        aiServer.close();
    }

    @Test
    @Order(1)
    void answerWithTheContextOfACollection(TestUtils setup, TestConfiguration configuration,
        TestReference testReference) throws Exception
    {
        // The models and the collection are used with the rights of the users who saved them: an administrator who,
        // unlike the super administrator, is a member of the groups allowed to use the models.
        setup.loginAsSuperAdmin();
        setup.createUser(ADMIN, PASSWORD, null);
        setup.setGlobalRights(null, "XWiki." + ADMIN, "admin", true);
        setup.login(ADMIN, PASSWORD);
        AIFixtures.addAIServer(setup, SERVER, AIFixtures.stubURL(configuration, AI_SERVER_PORT), true);
        SpaceReference testSpace = testReference.getLastSpaceReference();
        DocumentReference embeddingModel = new DocumentReference("Embeddings", testSpace);
        AIFixtures.addEmbeddingModel(setup, embeddingModel, "Stub embeddings", SERVER, "stub-embeddings", ALL_USERS);
        // A collection of the pages of one space, which the test fills.
        SpaceReference contentSpace = new SpaceReference("Content", testSpace);
        DocumentReference collection = new DocumentReference("WebHome",
            new SpaceReference(COLLECTION, new SpaceReference("Collections", new SpaceReference("AI",
                testReference.getWikiReference()))));
        setup.createPage(collection, "", "RAG test");
        setup.addObject(collection, "AI.Collections.Code.CollectionsClass", "id", COLLECTION, "documentStore",
            "xwiki", "embeddingModel", setup.serializeLocalReference(embeddingModel), "documentSpaces",
            setup.serializeLocalReference(contentSpace), "chunkingMethod", "maxChars", "chunkingMaxSize", "1000",
            "chunkingOverlapOffset", "0", "rightsCheckMethod", "public", "queryGroups", ALL_USERS);
        DocumentReference lighthouse = new DocumentReference("Lighthouse", contentSpace);
        // The sources of a streamed answer carry the content of the page found, so "data: " also occurs inside a JSON
        // string of an event, where the chat widget must not take it for the start of the next event.
        setup.createPage(lighthouse, FACT + "\n\ndata: the value of the field", "Lighthouse");
        waitUntilIndexed(setup, testReference.getWikiReference().getName(), COLLECTION, "Blauberg lighthouse keeper");

        DocumentReference ragModel = new DocumentReference("RAGModel", testSpace);
        AIFixtures.addChatModel(setup, ragModel, "RAG model", SERVER, "stub-chat", ALL_USERS);
        setup.addObject(ragModel, "AI.Code.RAGChatRequestFilterClass", "collections", COLLECTION, "maxResults", "3");

        setup.createUserAndLogin("RAGUser", PASSWORD);
        setup.gotoPage(testReference);
        ChatWidgetElement chat = new ChatWidgetElement().open();
        chat.selectModel("RAG model").setStream(true).send(KEEPER_QUESTION);
        assertEquals(List.of(), chat.getErrors());

        // The page found is shown as the source of the answer...
        assertThat(chat.getLastAnswerSources(), hasItem(containsString("/Content/Lighthouse")));
        // (The AI server stub answers with the last user message, which starts with the search results.)
        assertThat(chat.getLastAnswer(), endsWith(KEEPER_QUESTION));
        // ... and its content was sent to the model with the question, after the instructions in a system message.
        List<JsonNode> messages = lastRequestMessages();
        assertEquals(List.of(SYSTEM, USER), messages.stream().map(message -> message.path("role").asText()).toList());
        assertThat(messages.get(0).path("content").asText(), not(containsString(FACT)));
        assertThat(lastUserMessage(), allOf(startsWith(DOCUMENTS), containsString(FACT),
            endsWith("</documents>\n\n" + KEEPER_QUESTION)));
    }

    @Test
    @Order(2)
    void similaritySearchDropsResultsBelowTheMinimumScore(TestUtils setup, TestReference testReference)
        throws Exception
    {
        // Two models searching the collection of the first scenario by similarity only, with different minimum
        // scores: the score of the page for the question is between them.
        setup.login(ADMIN, PASSWORD);
        SpaceReference testSpace = testReference.getLastSpaceReference();
        addSimilarityOnlyModel(setup, new DocumentReference("StrictModel", testSpace), "Strict model", "0.99");
        addSimilarityOnlyModel(setup, new DocumentReference("LenientModel", testSpace), "Lenient model", "0.5");

        setup.login("RAGUser", PASSWORD);
        setup.gotoPage(testReference);
        ChatWidgetElement chat = new ChatWidgetElement().open();
        chat.selectModel("Strict model").setStream(true).send(KEEPER_QUESTION);
        // The model answers without the page as context.
        assertThat(chat.getLastAnswer(), endsWith(KEEPER_QUESTION));
        assertEquals(List.of(), chat.getErrors());
        assertThat(lastUserMessage(), not(containsString(FACT)));

        chat.selectModel("Lenient model").send(KEEPER_QUESTION);
        assertThat(lastUserMessage(), containsString(FACT));
    }

    private static void addSimilarityOnlyModel(TestUtils setup, DocumentReference page, String title,
        String minimumScore)
    {
        AIFixtures.addChatModel(setup, page, title, SERVER, "stub-chat", ALL_USERS);
        setup.addObject(page, "AI.Code.RAGChatRequestFilterClass", "collections", COLLECTION, "maxResults", "3",
            "maxKeywordResults", "0", "minSemanticScore", minimumScore);
    }

    /**
     * @return the messages of the last chat request the AI server received
     */
    private static List<JsonNode> lastRequestMessages()
    {
        List<JsonNode> requests = aiServer.getChatRequests();
        return messages(requests.get(requests.size() - 1));
    }

    private static List<JsonNode> messages(JsonNode request)
    {
        List<JsonNode> messages = new ArrayList<>();
        request.path("messages").forEach(messages::add);
        return messages;
    }

    /**
     * @return the content of the last message of the last chat request the AI server received, which carries the
     *     search results before the question
     */
    private static String lastUserMessage()
    {
        List<JsonNode> messages = lastRequestMessages();
        JsonNode last = messages.get(messages.size() - 1);
        assertEquals(USER, last.path("role").asText(), messages.toString());
        return last.path("content").asText();
    }

    @Test
    @Order(2)
    void answerWithTheContextOfASectionAndItsHeadings(TestUtils setup, TestReference testReference) throws Exception
    {
        setup.login(ADMIN, PASSWORD);
        SpaceReference testSpace = testReference.getLastSpaceReference();
        DocumentReference embeddingModel = new DocumentReference("Embeddings", testSpace);
        AIFixtures.addEmbeddingModel(setup, embeddingModel, "Stub embeddings", SERVER, "stub-embeddings", ALL_USERS);
        // A collection chunking its pages by their sections.
        SpaceReference contentSpace = new SpaceReference("Content", testSpace);
        String sectionsCollection = "Sections";
        DocumentReference collection = new DocumentReference("WebHome",
            new SpaceReference(sectionsCollection, new SpaceReference("Collections", new SpaceReference("AI",
                testReference.getWikiReference()))));
        setup.createPage(collection, "", "Sections");
        setup.addObject(collection, "AI.Collections.Code.CollectionsClass", "id", sectionsCollection,
            "documentStore", "xwiki", "embeddingModel", setup.serializeLocalReference(embeddingModel),
            "documentSpaces", setup.serializeLocalReference(contentSpace), "chunkingMethod", "sections",
            "chunkingMaxSize", "1000", "chunkingOverlapOffset", "0", "rightsCheckMethod", "public", "queryGroups",
            ALL_USERS);
        setup.createPage(new DocumentReference("Lighthouse", contentSpace), "= Keepers =\n\n" + FACT, "Lighthouse");
        waitUntilIndexed(setup, testReference.getWikiReference().getName(), sectionsCollection,
            "Blauberg lighthouse keeper");
        DocumentReference ragModel = new DocumentReference("RAGModel", testSpace);
        AIFixtures.addChatModel(setup, ragModel, "Sections model", SERVER, "stub-chat", ALL_USERS);
        setup.addObject(ragModel, "AI.Code.RAGChatRequestFilterClass", "collections", sectionsCollection,
            "maxResults", "3");

        setup.login("RAGUser", PASSWORD);
        setup.gotoPage(testReference);
        new ChatWidgetElement().open().selectModel("Sections model").setStream(true).send("Who is the keeper?");

        // The chunk sent as context starts with where it is: the title of the page and the heading of the section.
        assertThat(lastUserMessage(), allOf(containsString("Lighthouse > Keepers"), containsString(FACT)));
    }

    @Test
    @Order(3)
    void pagesFoundInManyChunksLeaveRoomForOtherPages(TestUtils setup, TestReference testReference) throws Exception
    {
        setup.login(ADMIN, PASSWORD);
        SpaceReference testSpace = testReference.getLastSpaceReference();
        DocumentReference embeddingModel = new DocumentReference("Embeddings", testSpace);
        AIFixtures.addEmbeddingModel(setup, embeddingModel, "Stub embeddings", SERVER, "stub-embeddings", ALL_USERS);
        // A collection of its own pages, in small overlapping chunks.
        SpaceReference pagesSpace = new SpaceReference("Pages", testSpace);
        String pagesCollection = "Pages";
        DocumentReference collection = new DocumentReference("WebHome",
            new SpaceReference(pagesCollection, new SpaceReference("Collections", new SpaceReference("AI",
                testReference.getWikiReference()))));
        setup.createPage(collection, "", "Pages");
        setup.addObject(collection, "AI.Collections.Code.CollectionsClass", "id", pagesCollection, "documentStore",
            "xwiki", "embeddingModel", setup.serializeLocalReference(embeddingModel), "documentSpaces",
            setup.serializeLocalReference(pagesSpace), "chunkingMethod", "maxChars", "chunkingMaxSize", "200",
            "chunkingOverlapOffset", "60", "rightsCheckMethod", "public", "queryGroups", ALL_USERS);
        // Every chunk of the manual is more similar to the question than the page with the fact: with a limit of 2
        // chunks, both would come from the manual. The manual has at most 5 chunks, which a page contributes at most.
        setup.createPage(new DocumentReference("Manual", pagesSpace), String.join("\n\n", MANUAL_STEPS), "Manual");
        setup.createPage(new DocumentReference("Keeper", pagesSpace), FACT, "Keeper");
        waitUntilIndexed(setup, testReference.getWikiReference().getName(), pagesCollection, MANUAL_STEPS.get(5),
            MANUAL_STEPS.get(5));
        waitUntilIndexed(setup, testReference.getWikiReference().getName(), pagesCollection, FACT, FACT);
        DocumentReference pagesModel = new DocumentReference("PagesModel", testSpace);
        addPagesModel(setup, pagesModel, "Pages model", null);
        DocumentReference shortModel = new DocumentReference("ShortModel", testSpace);
        addPagesModel(setup, shortModel, "Short model", "400");

        setup.login("RAGUser", PASSWORD);
        setup.gotoPage(testReference);
        ChatWidgetElement chat = new ChatWidgetElement().open();
        chat.selectModel("Pages model").setStream(true).send(DUTIES_QUESTION);

        // Both pages are in the context, each as one search result: the chunks of the manual are joined, and each
        // step is there once, in the order of the page.
        String searchResults = lastUserMessage();
        assertThat(searchResults, containsString(FACT));
        assertEquals(2, searchResults.split("<document index=", -1).length - 1, searchResults);
        int previous = -1;
        for (String manualStep : MANUAL_STEPS) {
            assertEquals(1, searchResults.split(Pattern.quote(manualStep), -1).length - 1, searchResults);
            assertTrue(searchResults.indexOf(manualStep) > previous, searchResults);
            previous = searchResults.indexOf(manualStep);
        }

        // With a maximum length, too little room is left to cut the joined passage of the manual: it is left out, and
        // the shorter page after it is still used.
        chat.selectModel("Short model").send(DUTIES_QUESTION);
        searchResults = lastUserMessage();
        assertThat(searchResults.length(),
            lessThanOrEqualTo(400 + DOCUMENTS_WRAPPING.length() + DUTIES_QUESTION.length()));
        assertThat(searchResults, allOf(containsString(FACT), not(containsString(MANUAL_STEPS.get(0)))));

        // The trace of the search shows the pages and what became of their passages.
        setup.login(ADMIN, PASSWORD);
        JsonNode trace = traceSearch(setup, testReference.getWikiReference().getName(), shortModel, Map.of());
        // The system message of the request follows the instructions in one system message.
        JsonNode traced = trace.path("messages");
        assertEquals(2, traced.size(), traced.toString());
        assertEquals(SYSTEM, traced.get(0).path("role").asText());
        assertThat(traced.get(0).path("content").asText(), endsWith("\n\nBe brief."));
        JsonNode pages = trace.path("search_results").path("pages");
        assertEquals(List.of("Manual", "Keeper"), List.of(pageName(pages.get(0)), pageName(pages.get(1))));
        JsonNode manual = pages.get(0).path("passages");
        assertEquals(1, manual.size(), pages.toString());
        int manualChunks = manual.get(0).path("chunks").size();
        assertThat(manualChunks, greaterThan(1));
        assertEquals("LEFT_OUT", manual.get(0).path("use").asText());
        assertEquals("USED", pages.get(1).path("passages").get(0).path("use").asText());

        // The trace display counts the chunks of a page from 1, in the passages as in the hits.
        setup.gotoPage(shortModel);
        RAGTraceFormElement traceForm = new RAGTraceFormElement().search(DUTIES_QUESTION);
        List<String> uses = traceForm.getPassageUses();
        assertEquals(2, uses.size(), uses.toString());
        assertThat(uses.get(0), startsWith("Left out"));
        assertEquals("Used", uses.get(1));
        assertThat(traceForm.getSearchResultsSummary(), containsString("left out for the maximum length: 1"));
        String manualChunkNumbers =
            IntStream.rangeClosed(1, manualChunks).mapToObj(String::valueOf).collect(Collectors.joining(", "));
        assertEquals(List.of("Chunks of the page: " + manualChunkNumbers, "Chunks of the page: 1"),
            traceForm.getPassageChunks());
        List<String> hitChunks = new ArrayList<>();
        // The model does not rewrite the question: the trace has one search, for the last message.
        JsonNode hits = trace.path("search").path("searches").get(0).path("semantic_search").path("results");
        assertFalse(hits.isEmpty(), trace.toString());
        hits.forEach(
            hit -> hitChunks.add("Chunk " + (hit.path("context").path("chunk_index").asInt() + 1) + " of the page"));
        assertEquals(hitChunks, traceForm.getSimilarityHitChunks());

        // Only the hits a search uses have a rank: with a limit of one page, the hit of the page with the fact is left
        // out and has no rank, while the chunks of the manual, all more similar, are ranked from 1.
        JsonNode onePage = traceSearch(setup, testReference.getWikiReference().getName(), shortModel,
            Map.of("limit_semantic_results", 1));
        List<String> expectedRanks = new ArrayList<>(
            IntStream.rangeClosed(1, manualChunks).mapToObj(String::valueOf).toList());
        expectedRanks.add("");
        List<String> ranks = new ArrayList<>();
        onePage.path("search").path("searches").get(0).path("semantic_search").path("results")
            .forEach(hit -> ranks.add(hit.path("rank").asText("")));
        assertEquals(expectedRanks, ranks, onePage.path("search").toString());
        setup.gotoPage(shortModel);
        traceForm = new RAGTraceFormElement().setSimilarityLimit(1).search(DUTIES_QUESTION);
        assertEquals(expectedRanks, traceForm.getSimilarityHitRanks());
    }

    @Test
    @Order(4)
    void followUpQuestionsReuseTheBeginningOfTheRequest(TestUtils setup, TestReference testReference)
    {
        // The model of the first scenario, in one conversation.
        setup.login("RAGUser", PASSWORD);
        setup.gotoPage(testReference);
        ChatWidgetElement chat = new ChatWidgetElement().open().selectModel("RAG model").setStream(true);
        List<String> questions = List.of(KEEPER_QUESTION, DUTIES_QUESTION, "Is the Blauberg lighthouse still lit?");
        int before = aiServer.getChatRequests().size();
        for (String question : questions) {
            chat.send(question);
        }

        List<JsonNode> requests = aiServer.getChatRequests();
        assertEquals(before + questions.size(), requests.size());
        List<List<JsonNode>> stable = new ArrayList<>();
        for (int i = 0; i < questions.size(); i++) {
            List<JsonNode> messages = messages(requests.get(before + i));
            JsonNode last = messages.get(messages.size() - 1);
            assertThat(last.path("content").asText(), allOf(startsWith(DOCUMENTS), endsWith(questions.get(i))));
            stable.add(messages.subList(0, messages.size() - 1));
            // The search results are only in the last message: the chat sends its earlier questions without them.
            // (The answers of the AI server stub repeat the questions with their search results; the system message
            // names the <documents> element.)
            for (JsonNode message : stable.get(i)) {
                if (!"assistant".equals(message.path("role").asText())) {
                    assertThat(message.toString(), message.path("content").asText(), not(containsString(DOCUMENTS)));
                }
            }
        }
        // Everything before the last user message is the beginning of the next request.
        for (int i = 1; i < questions.size(); i++) {
            List<JsonNode> previous = stable.get(i - 1);
            List<JsonNode> current = stable.get(i);
            assertEquals(previous, current.subList(0, previous.size()), "Request " + (i + 1));
            assertEquals(USER, current.get(previous.size()).path("role").asText());
            assertEquals(questions.get(i - 1), current.get(previous.size()).path("content").asText());
        }
        assertEquals(SYSTEM, stable.get(0).get(0).path("role").asText());
    }

    @Test
    @Order(5)
    void questionsRewrittenByTheModelAreSearched(TestUtils setup, TestReference testReference) throws Exception
    {
        // Models of the collection of the first scenario that rewrite the question: a strict one, which finds the page
        // only for a text close to its own, and a lenient one, which finds it for the question of the first scenario.
        setup.login(ADMIN, PASSWORD);
        SpaceReference testSpace = testReference.getLastSpaceReference();
        DocumentReference strictModel = new DocumentReference("RewritingStrictModel", testSpace);
        // The strict model rewrites with a reasoning effort of its own, the lenient one with the one of the model.
        // The lenient one has an instruction of its own.
        addRewritingModel(setup, strictModel, "Rewriting strict model", "0.95", "none", "");
        addRewritingModel(setup, new DocumentReference("RewritingLenientModel", testSpace), "Rewriting lenient model",
            "0.5", "", SAVED_INSTRUCTION);
        try {
            setup.login("RAGUser", PASSWORD);
            setup.gotoPage(testReference);
            ChatWidgetElement chat = new ChatWidgetElement().open().selectModel("Rewriting strict model")
                .setStream(true);
            // The model rewrites every message into the text of the page, which the strict model finds.
            aiServer.setStructuredAnswer(questions(FACT));
            chat.send(KEEPER_QUESTION);
            int before = aiServer.getChatRequests().size();
            chat.send(FOLLOW_UP);

            // A follow-up question naming neither the lighthouse nor its keeper: it is searched as rewritten.
            List<JsonNode> requests = aiServer.getChatRequests().subList(before, aiServer.getChatRequests().size());
            assertEquals(2, requests.size(), requests.toString());
            JsonNode rewriting = requests.get(0);
            assertEquals("json_schema", rewriting.path("response_format").path("type").asText());
            assertFalse(rewriting.has("max_tokens"), rewriting.toString());
            assertFalse(rewriting.has("temperature"), rewriting.toString());
            // The rewriting has its instruction as system message, then the conversation and the follow-up question,
            // and its own reasoning effort; the answer keeps the one of the model (none configured).
            // (The chat keeps the conversation of the earlier scenarios: at most 3 earlier questions are sent.)
            List<JsonNode> rewritingMessages = messages(rewriting);
            List<String> roles = rewritingMessages.stream().map(message -> message.path("role").asText()).toList();
            assertEquals(SYSTEM, roles.get(0));
            assertThat(rewritingMessages.get(0).path("content").asText(),
                startsWith("You help an assistant that answers questions about the content of a wiki."));
            assertFalse(roles.subList(1, roles.size()).contains(SYSTEM), roles.toString());
            assertThat(roles.subList(1, roles.size() - 1).stream().filter(USER::equals).count(),
                lessThanOrEqualTo(3L));
            int last = rewritingMessages.size() - 1;
            assertEquals(KEEPER_QUESTION, rewritingMessages.get(last - 2).path("content").asText());
            assertEquals(FOLLOW_UP, rewritingMessages.get(last).path("content").asText());
            assertEquals("none", rewriting.path("reasoning_effort").asText());
            assertFalse(requests.get(1).has("reasoning_effort"), requests.get(1).toString());
            assertThat(lastUserMessage(), allOf(startsWith(DOCUMENTS), containsString(FACT), endsWith(FOLLOW_UP)));

            // A message that needs no search is sent without search results, once a second look with the identical
            // request confirms it.
            aiServer.setStructuredAnswer(NO_SEARCH);
            int beforeThanks = aiServer.getChatRequests().size();
            chat.send("Thanks!");
            assertEquals("Thanks!", lastUserMessage());
            List<JsonNode> thanks = aiServer.getChatRequests().subList(beforeThanks, aiServer.getChatRequests().size());
            assertEquals(3, thanks.size(), thanks.toString());
            assertEquals(thanks.get(0), thanks.get(1));

            // When the second look decides to search, its questions are searched.
            aiServer.setStructuredAnswers(List.of(NO_SEARCH, questions(FACT)));
            chat.send(FOLLOW_UP);
            assertThat(lastUserMessage(), allOf(startsWith(DOCUMENTS), containsString(FACT), endsWith(FOLLOW_UP)));

            // When the answer of the model is not valid, here with an instruction of the model's settings, the last
            // message is searched as it is.
            aiServer.setStructuredAnswer("This is not JSON.");
            int beforeLenient = aiServer.getChatRequests().size();
            chat.selectModel("Rewriting lenient model").send(KEEPER_QUESTION);
            assertEquals(SAVED_INSTRUCTION,
                messages(aiServer.getChatRequests().get(beforeLenient)).get(0).path("content").asText());
            assertThat(lastUserMessage(), allOf(containsString(FACT), endsWith(KEEPER_QUESTION)));
            // Without a reasoning effort of its own, the rewriting has the one of the model: none here.
            assertFalse(aiServer.getChatRequests().get(beforeLenient).has("reasoning_effort"));
            assertEquals(List.of(), chat.getErrors());

            // The trace shows the failure and the answer of the model.
            setup.login(ADMIN, PASSWORD);
            JsonNode trace = traceSearch(setup, testReference.getWikiReference().getName(), strictModel,
                List.of(Map.of("role", USER, "content", FOLLOW_UP)), Map.of());
            assertEquals("INVALID_JSON", trace.path("rewriting").path("failure").asText(), trace.toString());
            assertEquals("This is not JSON.", trace.path("rewriting").path("answer").asText());
            assertEquals(FOLLOW_UP, trace.path("search").path("searches").get(0).path("question").path("text")
                .asText());

            // The search test shows the questions of the model, also those of a second look, and can do without them.
            aiServer.setStructuredAnswer(questions(FACT));
            setup.gotoPage(strictModel);
            RAGTraceFormElement form = new RAGTraceFormElement();
            assertEquals(List.of(FACT), form.setRewriteQuestions(true).search(FOLLOW_UP).getRewrittenQuestions());
            aiServer.setStructuredAnswers(List.of(NO_SEARCH, questions(FACT)));
            setup.gotoPage(strictModel);
            assertEquals(List.of(FACT), new RAGTraceFormElement().setRewriteQuestions(true).search(FOLLOW_UP)
                .getRewrittenQuestions());
            int beforeSearch = aiServer.getChatRequests().size();
            setup.gotoPage(strictModel);
            RAGTraceFormElement withoutRewriting = new RAGTraceFormElement().setRewriteQuestions(false);
            // The rewriting instruction can be changed only while the rewriting is on.
            assertFalse(withoutRewriting.isRewritingInstructionEnabled());
            assertEquals(List.of(), withoutRewriting.search(FOLLOW_UP).getRewrittenQuestions());
            assertEquals(beforeSearch, aiServer.getChatRequests().size());
            assertTrue(withoutRewriting.setRewriteQuestions(true).isRewritingInstructionEnabled());

            // The search test can try another instruction of the rewriting.
            aiServer.setStructuredAnswer(questions(FACT));
            setup.gotoPage(strictModel);
            new RAGTraceFormElement().setRewriteQuestions(true).setRewritingInstruction("Tried instruction.")
                .search(FOLLOW_UP);
            assertEquals("Tried instruction.",
                messages(aiServer.getChatRequests().get(beforeSearch)).get(0).path("content").asText());
        } finally {
            aiServer.setStructuredAnswer(null);
        }
    }

    @Test
    @Order(6)
    void contextPromptEditedInPlaceShowsItsDefault(TestUtils setup, TestReference testReference)
    {
        setup.login(ADMIN, PASSWORD);
        DocumentReference model = new DocumentReference("SettingsModel", testReference.getLastSpaceReference());
        AIFixtures.addChatModel(setup, model, "Settings model", SERVER, "stub-chat", ALL_USERS);
        // No setting shows a default when the page loads, so that the style of a shown default is loaded only when
        // the context prompt is cleared in place.
        setup.addObject(model, "AI.Code.RAGChatRequestFilterClass", "collections", COLLECTION, "contextPrompt",
            "Be brief.", "chunkTemplate", "{{content}}", "rewritingInstruction", "Write the search questions.");
        setup.gotoPage(model);
        TextWithDefaultPropertyPane contextPrompt =
            new TextWithDefaultPropertyPane("AI.Code.RAGChatRequestFilterClass[0].contextPrompt");
        assertNull(contextPrompt.getShownDefault());

        // Editing the property in view mode and clearing it shows the default at once, without reloading the page.
        contextPrompt.clickEdit();
        contextPrompt.setValue("").clickSave();
        String defaultPrompt = contextPrompt.getShownDefault();
        assertThat(defaultPrompt, containsString("{{search_results}}"));
        // Its long lines wrap, with the style loaded along with the default.
        contextPrompt.waitUntilShownDefaultIsWrapped();

        // Editing it again offers the default.
        contextPrompt.clickEdit();
        assertEquals("", contextPrompt.getValue());
        assertEquals(defaultPrompt, contextPrompt.getPlaceholder());
        assertTrue(contextPrompt.canStartFromTheDefault());
        contextPrompt.startFromTheDefault();
        assertEquals(defaultPrompt, contextPrompt.getValue());
        assertFalse(contextPrompt.canStartFromTheDefault());
        contextPrompt.clickCancel();
    }

    @Test
    @Order(7)
    void searchResultsKeptInTheConversationLetEachRequestStartWithThePreviousOne(TestUtils setup,
        TestConfiguration configuration, TestReference testReference)
    {
        // Models of the collection of the first scenario that keep the search results in the conversation, one of
        // them on an AI server without streaming, for the chat page.
        setup.login(ADMIN, PASSWORD);
        SpaceReference testSpace = testReference.getLastSpaceReference();
        addKeepingModel(setup, new DocumentReference("KeepingModel", testSpace), KEEPING_MODEL, SERVER);
        AIFixtures.addAIServer(setup, "StubWithoutStreaming", AIFixtures.stubURL(configuration, AI_SERVER_PORT),
            false);
        addKeepingModel(setup, new DocumentReference("KeepingModelWithoutStreaming", testSpace),
            "Keeping model without streaming", "StubWithoutStreaming");

        // The chat widget, with and without streaming.
        setup.login("RAGUser", PASSWORD);
        setup.gotoPage(testReference);
        ChatWidgetElement chat = new ChatWidgetElement().open().startNewConversation().selectModel(KEEPING_MODEL);
        List<String> questions = List.of(KEEPER_QUESTION, DUTIES_QUESTION, FOLLOW_UP);
        int before = aiServer.getChatRequests().size();
        chat.setStream(true).send(questions.get(0));
        chat.setStream(false).send(questions.get(1));
        chat.setStream(true).send(questions.get(2));
        // The collection has one page: the first question gets its text, the following ones a notice that their
        // documents are already in the conversation.
        assertEachRequestStartsWithThePreviousOne(before, questions, true);
        // The user sees the questions as typed, also after a reload of the page, and the conversation goes on.
        assertEquals(questions, chat.getQuestions());
        setup.gotoPage(testReference);
        chat = new ChatWidgetElement().open();
        assertEquals(questions, chat.getQuestions());
        chat.send("Is the Blauberg lighthouse still lit?");
        assertEachRequestStartsWithThePreviousOne(before + 2,
            List.of(questions.get(2), "Is the Blauberg lighthouse still lit?"), false);

        // The chat page, with and without streaming.
        for (String model : List.of(KEEPING_MODEL, "Keeping model without streaming")) {
            ChatPage chatPage = ChatPage.gotoPage().selectModel(model);
            int beforePage = aiServer.getChatRequests().size();
            chatPage.send(KEEPER_QUESTION).send(FOLLOW_UP);
            assertEachRequestStartsWithThePreviousOne(beforePage, List.of(KEEPER_QUESTION, FOLLOW_UP), true);
            assertEquals(List.of(KEEPER_QUESTION, FOLLOW_UP), chatPage.getQuestions());
        }

        // The trace of an answer, which administrators of the models see on the chat page, shows which chunks the
        // conversation already contains.
        setup.login(ADMIN, PASSWORD);
        ChatPage chatPage = ChatPage.gotoPage().selectModel(KEEPING_MODEL).send(KEEPER_QUESTION).send(FOLLOW_UP);
        List<String> notices = chatPage.getLastAnswerTraceNotices();
        assertEquals(1, notices.size(), notices.toString());
        assertThat(notices.get(0), startsWith(
            "Chunks of the page not sent again, as they are already in the conversation: 1."));
    }

    private static void addKeepingModel(TestUtils setup, DocumentReference page, String title, String server)
    {
        AIFixtures.addChatModel(setup, page, title, server, "stub-chat", ALL_USERS);
        setup.addObject(page, "AI.Code.RAGChatRequestFilterClass", "collections", COLLECTION, "maxResults", "3",
            "keepSearchResults", "1");
    }

    /**
     * Checks the chat requests the AI server received since the given number of requests, one for each question: each
     * ends with the documents found and the question, and starts with all the messages of the one before it. The
     * documents of the first request of a conversation have the page with the fact, those of the following requests
     * a notice that the conversation already contains it. The earlier answers come without the sources XWiki put in
     * front of them.
     *
     * @param newConversation whether the first request starts a conversation
     */
    private static void assertEachRequestStartsWithThePreviousOne(int before, List<String> questions,
        boolean newConversation)
    {
        List<JsonNode> requests = aiServer.getChatRequests();
        assertEquals(before + questions.size(), requests.size());
        for (int i = 0; i < questions.size(); i++) {
            List<JsonNode> messages = messages(requests.get(before + i));
            String last = messages.get(messages.size() - 1).path("content").asText();
            assertThat(last, allOf(startsWith(DOCUMENTS), containsString("/Content/Lighthouse"),
                endsWith(questions.get(i))));
            if (i == 0 && newConversation) {
                assertThat(last, containsString(FACT));
            } else {
                assertThat(last, allOf(not(containsString(FACT)), containsString(IN_CONVERSATION)));
            }
            if (i > 0) {
                List<JsonNode> previous = messages(requests.get(before + i - 1));
                assertEquals(previous, messages.subList(0, previous.size()), "Request " + (i + 1));
            }
            messages.stream().filter(message -> "assistant".equals(message.path("role").asText()))
                .forEach(answer -> assertThat(answer.path("content").asText(), not(startsWith("Sources:"))));
        }
    }

    private static void addRewritingModel(TestUtils setup, DocumentReference page, String title,
        String minimumScore, String reasoningEffort, String instruction)
    {
        AIFixtures.addChatModel(setup, page, title, SERVER, "stub-chat", ALL_USERS);
        setup.addObject(page, "AI.Code.RAGChatRequestFilterClass", "collections", COLLECTION, "maxResults", "3",
            "maxKeywordResults", "0", "minSemanticScore", minimumScore, "rewriteQuestions", "1",
            "rewriteReasoningEffort", reasoningEffort, "rewritingInstruction", instruction);
    }

    /**
     * @return the answer of the rewriting with one question, with the name of the lighthouse as exact term
     */
    private static String questions(String question) throws IOException
    {
        return new ObjectMapper().writeValueAsString(Map.of("search", true, "questions",
            List.of(Map.of("question", question, "terms", List.of("Blauberg"), "alternatives", List.of()))));
    }

    private static void addPagesModel(TestUtils setup, DocumentReference page, String title, String maxLength)
    {
        AIFixtures.addChatModel(setup, page, title, SERVER, "stub-chat", ALL_USERS);
        List<Object> properties = new ArrayList<>(List.of("collections", "Pages", "maxResults", "2",
            "maxKeywordResults", "0"));
        if (maxLength != null) {
            properties.addAll(List.of("maxSearchResultsLength", maxLength));
        }
        setup.addObject(page, "AI.Code.RAGChatRequestFilterClass", properties.toArray());
    }

    private static String pageName(JsonNode page)
    {
        String documentId = page.path("document_id").asText();
        // The identifier of a page of the wiki ends with its name and, after a semicolon, its language.
        return documentId.substring(documentId.lastIndexOf('.') + 1, documentId.indexOf(';'));
    }

    /**
     * @param parameters the search parameters that replace those of the model, by their name in the request
     * @return the trace of the search of the model for {@link #DUTIES_QUESTION} after a system message, by the REST
     *     resource of the trace
     */
    private static JsonNode traceSearch(TestUtils setup, String wiki, DocumentReference model,
        Map<String, Object> parameters) throws IOException
    {
        return traceSearch(setup, wiki, model, List.of(Map.of("role", SYSTEM, "content", "Be brief."),
            Map.of("role", USER, "content", DUTIES_QUESTION)), parameters);
    }

    /**
     * @param messages the messages of the request, the last one being searched
     * @param parameters the search parameters that replace those of the model, by their name in the request
     * @return the trace of the search of the model for the given messages, by the REST resource of the trace
     */
    private static JsonNode traceSearch(TestUtils setup, String wiki, DocumentReference model,
        List<Map<String, String>> messages, Map<String, Object> parameters) throws IOException
    {
        HttpClient client = HttpClient.newHttpClient();
        ObjectMapper objectMapper = new ObjectMapper();
        Map<String, Object> traceRequest = new HashMap<>(parameters);
        traceRequest.put("model", setup.serializeLocalReference(model));
        traceRequest.put("messages", messages);
        String body = objectMapper.writeValueAsString(traceRequest);
        HttpRequest request = HttpRequest.newBuilder(URI.create(setup.rest().getBaseURL() + "/wikis/" + wiki
                + "/aiLLM/v1/rag-trace"))
            .header("Accept", "application/json").header("Content-Type", "application/json")
            .header("Authorization", credentials()).POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return objectMapper.readTree(send(client, request));
    }

    private static String credentials()
    {
        return "Basic " + Base64.getEncoder().encodeToString((ADMIN + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Waits until a search of the collection finds the page: the pages of a collection are indexed in the background.
     *
     * @param wiki the wiki of the collection
     * @param collectionId the collection to search, as the collection administrator
     * @param query the text to search
     */
    private static void waitUntilIndexed(TestUtils setup, String wiki, String collectionId, String query)
    {
        waitUntilIndexed(setup, wiki, collectionId, query, FACT);
    }

    /**
     * Waits until a search of the collection finds a text: the pages of a collection are indexed in the background.
     *
     * @param wiki the wiki of the collection
     * @param collectionId the collection to search, as the collection administrator
     * @param query the text to search
     * @param expected the text a chunk found must contain
     */
    private static void waitUntilIndexed(TestUtils setup, String wiki, String collectionId, String query,
        String expected)
    {
        HttpClient client = HttpClient.newHttpClient();
        String credentials = credentials();
        String aiLLM = setup.rest().getBaseURL() + "/wikis/" + wiki + "/aiLLM/";
        HttpRequest search = HttpRequest.newBuilder(URI.create(aiLLM + "search?collection=" + collectionId + "&query="
                + URLEncoder.encode(query, StandardCharsets.UTF_8)))
            .header("Accept", "application/json").header("Authorization", credentials)
            .POST(HttpRequest.BodyPublishers.noBody()).build();
        String[] lastResults = { "" };
        try {
            setup.getDriver().waitUntilCondition(driver -> {
                lastResults[0] = send(client, search);
                return found(lastResults[0], expected);
            }, 60);
        } catch (TimeoutException e) {
            HttpRequest collection = HttpRequest.newBuilder(URI.create(aiLLM + "collections/" + collectionId))
                .header("Accept", "application/json").header("Authorization", credentials).GET().build();
            throw new AssertionError("The collection [" + send(client, collection) + "] has not indexed the page; the "
                + "last search found [" + lastResults[0] + "]", e);
        }
    }

    /**
     * @param searchResults the JSON results of a search: a list of contexts, with their content
     * @param expected the text to find
     * @return whether a result holds the text
     */
    private static boolean found(String searchResults, String expected)
    {
        try {
            for (JsonNode result : new ObjectMapper().readTree(searchResults)) {
                if (result.path("content").asText().contains(expected)) {
                    return true;
                }
            }
            return false;
        } catch (IOException e) {
            throw new IllegalStateException("The search answered [" + searchResults + "], which is no JSON", e);
        }
    }

    private static String send(HttpClient client, HttpRequest request)
    {
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofString()).body();
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException("The request [" + request.uri() + "] failed", e);
        }
    }
}
