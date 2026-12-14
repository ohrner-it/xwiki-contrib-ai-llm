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
import org.xwiki.contrib.llm.test.po.ChatWidgetElement;
import org.xwiki.contrib.llm.test.po.RAGTraceFormElement;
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
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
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
        setup.createPage(lighthouse, FACT, "Lighthouse");
        waitUntilIndexed(setup, testReference.getWikiReference().getName(), COLLECTION, "Blauberg lighthouse keeper");

        DocumentReference ragModel = new DocumentReference("RAGModel", testSpace);
        AIFixtures.addChatModel(setup, ragModel, "RAG model", SERVER, "stub-chat", ALL_USERS);
        setup.addObject(ragModel, "AI.Code.RAGChatRequestFilterClass", "collections", COLLECTION, "maxResults", "3");

        setup.createUserAndLogin("RAGUser", PASSWORD);
        setup.gotoPage(testReference);
        ChatWidgetElement chat = new ChatWidgetElement().open();
        chat.selectModel("RAG model").setStream(true).send("Who keeps the Blauberg lighthouse?");

        // The page found is shown as the source of the answer...
        assertThat(chat.getLastAnswerSources(), hasItem(containsString("/Content/Lighthouse")));
        assertEquals(OpenAIStubServer.ANSWER_PREFIX + "Who keeps the Blauberg lighthouse?", chat.getLastAnswer());
        // ... and its content was sent to the model as the context of the question.
        assertThat(lastSystemMessages(), hasItem(containsString(FACT)));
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
        chat.selectModel("Strict model").setStream(true).send("Who keeps the Blauberg lighthouse?");
        // The model answers without the page as context.
        assertEquals(OpenAIStubServer.ANSWER_PREFIX + "Who keeps the Blauberg lighthouse?", chat.getLastAnswer());
        assertEquals(List.of(), chat.getErrors());
        assertThat(lastSystemMessages(), not(hasItem(containsString(FACT))));

        chat.selectModel("Lenient model").send("Who keeps the Blauberg lighthouse?");
        assertThat(lastSystemMessages(), hasItem(containsString(FACT)));
    }

    private static void addSimilarityOnlyModel(TestUtils setup, DocumentReference page, String title,
        String minimumScore)
    {
        AIFixtures.addChatModel(setup, page, title, SERVER, "stub-chat", ALL_USERS);
        setup.addObject(page, "AI.Code.RAGChatRequestFilterClass", "collections", COLLECTION, "maxResults", "3",
            "maxKeywordResults", "0", "minSemanticScore", minimumScore);
    }

    /**
     * @return the system messages of the last chat request the AI server received, which carry the context
     */
    private static List<String> lastSystemMessages()
    {
        List<JsonNode> requests = aiServer.getChatRequests();
        List<String> systemMessages = new ArrayList<>();
        for (JsonNode message : requests.get(requests.size() - 1).path("messages")) {
            if ("system".equals(message.path("role").asText())) {
                systemMessages.add(message.path("content").asText());
            }
        }
        return systemMessages;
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
        List<JsonNode> requests = aiServer.getChatRequests();
        List<String> systemMessages = new ArrayList<>();
        for (JsonNode message : requests.get(requests.size() - 1).path("messages")) {
            if ("system".equals(message.path("role").asText())) {
                systemMessages.add(message.path("content").asText());
            }
        }
        assertThat(systemMessages, hasItem(allOf(containsString("Lighthouse > Keepers"), containsString(FACT))));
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
        String searchResults = lastSystemMessages().get(0);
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
        searchResults = lastSystemMessages().get(0);
        assertThat(searchResults.length(), lessThanOrEqualTo(400));
        assertThat(searchResults, allOf(containsString(FACT), not(containsString(MANUAL_STEPS.get(0)))));

        // The trace of the search shows the pages and what became of their passages.
        setup.login(ADMIN, PASSWORD);
        JsonNode trace = traceSearch(setup, testReference.getWikiReference().getName(), shortModel, Map.of());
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
        trace.path("search").path("semantic_search").path("results").forEach(hit -> hitChunks.add(
            "Chunk " + (hit.path("context").path("chunk_index").asInt() + 1) + " of the page"));
        assertEquals(hitChunks, traceForm.getSimilarityHitChunks());

        // Only the hits a search uses have a rank: with a limit of one page, the hit of the page with the fact is left
        // out and has no rank, while the chunks of the manual, all more similar, are ranked from 1.
        JsonNode onePage = traceSearch(setup, testReference.getWikiReference().getName(), shortModel,
            Map.of("limit_semantic_results", 1));
        List<String> expectedRanks = new ArrayList<>(
            IntStream.rangeClosed(1, manualChunks).mapToObj(String::valueOf).toList());
        expectedRanks.add("");
        List<String> ranks = new ArrayList<>();
        onePage.path("search").path("semantic_search").path("results")
            .forEach(hit -> ranks.add(hit.path("rank").asText("")));
        assertEquals(expectedRanks, ranks, onePage.path("search").toString());
        setup.gotoPage(shortModel);
        traceForm = new RAGTraceFormElement().setSimilarityLimit(1).search(DUTIES_QUESTION);
        assertEquals(expectedRanks, traceForm.getSimilarityHitRanks());
    }

    private static void addPagesModel(TestUtils setup, DocumentReference page, String title, String maxLength)
    {
        AIFixtures.addChatModel(setup, page, title, SERVER, "stub-chat", ALL_USERS);
        List<Object> properties = new ArrayList<>(List.of("collections", "Pages", "maxResults", "2",
            "maxKeywordResults", "0", "contextPrompt", "{{search_results}}"));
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
     * @return the trace of the search of the model for {@link #DUTIES_QUESTION}, by the REST resource of the trace
     */
    private static JsonNode traceSearch(TestUtils setup, String wiki, DocumentReference model,
        Map<String, Object> parameters) throws IOException
    {
        HttpClient client = HttpClient.newHttpClient();
        ObjectMapper objectMapper = new ObjectMapper();
        Map<String, Object> traceRequest = new HashMap<>(parameters);
        traceRequest.put("model", setup.serializeLocalReference(model));
        traceRequest.put("messages", List.of(Map.of("role", "user", "content", DUTIES_QUESTION)));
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
