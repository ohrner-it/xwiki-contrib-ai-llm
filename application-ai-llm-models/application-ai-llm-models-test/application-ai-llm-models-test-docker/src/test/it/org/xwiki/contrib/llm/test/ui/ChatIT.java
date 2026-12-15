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
package org.xwiki.contrib.llm.test.ui;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.test.AIFixtures;
import org.xwiki.contrib.llm.test.OpenAIStubServer;
import org.xwiki.contrib.llm.test.po.ChatWidgetElement;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.test.docker.junit5.TestConfiguration;
import org.xwiki.test.docker.junit5.TestReference;
import org.xwiki.test.docker.junit5.UITest;
import org.xwiki.test.ui.TestUtils;

import com.fasterxml.jackson.databind.JsonNode;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Chats with a model through the chat widget, against an AI server stub standing in for a real AI server.
 *
 * @version $Id$
 */
@UITest(sshPorts = { ChatIT.AI_SERVER_PORT })
class ChatIT
{
    /** The port of the AI server stub, which a wiki in a container reaches through the test container network. */
    static final int AI_SERVER_PORT = 8976;

    private static final String MODEL_NAME = "Stub chat model";

    private static final String SHARED_MODEL_NAME = "Shared chat model";

    private static final String SMALL_MODEL_NAME = "Small chat model";

    private static final String SERVER = "Stub";

    private static final String CHAT_USER = "ChatUser";

    private static final String OTHER_USER = "OtherUser";

    private static final String PASSWORD = "pass";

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

    /**
     * @return the page of a model of this test class: a sibling of the page of the test method
     */
    private static DocumentReference modelPage(TestReference testReference, String name)
    {
        return new DocumentReference(name, (SpaceReference) testReference.getLastSpaceReference().getParent());
    }

    @Test
    @Order(1)
    void chatWithAModel(TestUtils setup, TestConfiguration configuration, TestReference testReference)
    {
        setup.loginAsSuperAdmin();
        AIFixtures.addAIServer(setup, SERVER, AIFixtures.stubURL(configuration, AI_SERVER_PORT), true);
        setup.createUser(CHAT_USER, PASSWORD, null);
        DocumentReference chatGroup =
            new DocumentReference(testReference.getWikiReference().getName(), "XWiki", "ChatTestGroup");
        setup.addObject(chatGroup, "XWiki.XWikiGroups", "member", "XWiki." + CHAT_USER);
        AIFixtures.addChatModel(setup, modelPage(testReference, "ChatModel"), MODEL_NAME, SERVER, "stub-model",
            "XWiki.ChatTestGroup");
        AIFixtures.addChatModel(setup, modelPage(testReference, "SharedModel"), SHARED_MODEL_NAME, SERVER,
            "stub-model", "XWiki.XWikiAllGroup");
        setup.updateObject(List.of("AI", "Code"), "ChatWidgetConfig", "AI.Code.ChatWidgetConfigClass", 0,
            "isEnabled", "1");

        setup.login(CHAT_USER, PASSWORD);
        setup.gotoPage(testReference);
        ChatWidgetElement chat = new ChatWidgetElement().open();
        // Opened with its button, the widget moves the keyboard focus to its message field.
        assertTrue(chat.isMessageFieldFocused(), "The message field should have the keyboard focus after opening");
        assertThat(chat.getModels(), hasItem(MODEL_NAME));

        // The answer is streamed in two parts.
        chat.selectModel(MODEL_NAME).setStream(true).send("Hello wiki");
        assertEquals(OpenAIStubServer.ANSWER_PREFIX + "Hello wiki", chat.getLastAnswer());
        JsonNode request = aiServer.getChatRequests().get(0);
        assertEquals("stub-model", request.path("model").asText());
        assertTrue(request.path("stream").asBoolean());

        chat.setStream(false).send("Hello again");
        assertEquals(OpenAIStubServer.ANSWER_PREFIX + "Hello again", chat.getLastAnswer());
        assertEquals(List.of(), chat.getErrors());
        // The conversation so far goes with the second message. The widget keeps a streamed answer as the text it
        // shows, which ends with a line break.
        JsonNode secondRequest = aiServer.getChatRequests().get(1);
        assertFalse(secondRequest.path("stream").asBoolean());
        assertEquals(List.of("user: Hello wiki", "assistant: " + OpenAIStubServer.ANSWER_PREFIX + "Hello wiki",
            "user: Hello again"), conversation(secondRequest));
    }

    @Test
    @Order(2)
    void modelIsHiddenFromUsersOutsideItsGroups(TestUtils setup, TestReference testReference) throws Exception
    {
        setup.createUserAndLogin(OTHER_USER, PASSWORD);
        setup.gotoPage(testReference);

        List<String> models = new ChatWidgetElement().open().getModels();
        assertThat(models, hasItem(SHARED_MODEL_NAME));
        assertThat(models, not(hasItem(MODEL_NAME)));

        // The model cannot be used either: the request does not reach the AI server.
        int requests = aiServer.getChatRequests().size();
        HttpResponse<String> response = chat(setup, testReference, OTHER_USER, "{\"model\":\""
            + setup.serializeLocalReference(modelPage(testReference, "ChatModel"))
            + "\",\"stream\":false,\"messages\":[{\"role\":\"user\",\"content\":\"Hello\"}]}");
        assertNotEquals(200, response.statusCode(), response.body());
        assertEquals(requests, aiServer.getChatRequests().size());
    }

    @Test
    @Order(3)
    void reasoningEffortOfTheModelGoesToTheAIServer(TestUtils setup, TestReference testReference) throws Exception
    {
        setup.loginAsSuperAdmin();
        DocumentReference reasoningModel = modelPage(testReference, "ReasoningModel");
        AIFixtures.addChatModel(setup, reasoningModel, "Reasoning model", SERVER, "stub-reasoning",
            "XWiki.XWikiAllGroup");
        setup.updateObject(reasoningModel, "AI.Models.Code.ModelsClass", 0, "reasoningEffort", "high");

        // The effort configured on the model replaces the one the client asks for.
        int requestCount = aiServer.getChatRequests().size();
        HttpResponse<String> response = chat(setup, testReference, OTHER_USER, "{\"model\":\""
            + setup.serializeLocalReference(reasoningModel) + "\",\"stream\":false,\"reasoning_effort\":\"low\","
            + "\"messages\":[{\"role\":\"user\",\"content\":\"Think\"}]}");

        assertEquals(200, response.statusCode(), response.body());
        List<JsonNode> requests = aiServer.getChatRequests();
        assertEquals(requestCount + 1, requests.size());
        assertEquals("high", requests.get(requestCount).path("reasoning_effort").asText());
    }

    /**
     * Sends a chat request to the OpenAI compatible API of the wiki, as a client application does.
     */
    private static HttpResponse<String> chat(TestUtils setup, TestReference testReference, String user, String body)
        throws Exception
    {
        String credentials = user + ":" + PASSWORD;
        HttpRequest request = HttpRequest.newBuilder(URI.create(setup.rest().getBaseURL() + "/wikis/"
                + testReference.getWikiReference().getName() + "/aiLLM/v1/chat/completions"))
            .header("Content-Type", "application/json")
            .header("Authorization",
                "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8)))
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @Order(4)
    void oldestMessagesAreLeftOutWhenTheConversationNoLongerFits(TestUtils setup, TestReference testReference)
    {
        setup.loginAsSuperAdmin();
        DocumentReference smallModel = modelPage(testReference, "SmallModel");
        AIFixtures.addChatModel(setup, smallModel, SMALL_MODEL_NAME, SERVER, "stub-small", "XWiki.XWikiAllGroup");
        // 150 tokens for the conversation, a quarter of the context size being the margin.
        setup.updateObject(smallModel, "AI.Models.Code.ModelsClass", 0, "contextSize", "200");

        setup.login(CHAT_USER, PASSWORD);
        setup.gotoPage(testReference);
        ChatWidgetElement chat = new ChatWidgetElement().open().startNewConversation();
        chat.selectModel(SMALL_MODEL_NAME).setStream(false);
        int firstRequest = aiServer.getChatRequests().size();
        // Each question of 60 characters is estimated at 20 tokens, its answer of 76 characters at 26 tokens: the
        // fourth question makes 158 tokens, and two questions with their answers are left out, leaving 66 tokens.
        List<String> questions = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            String question = String.format("Question %d %s", i, "x".repeat(49));
            questions.add(question);
            chat.send(question);
        }
        List<JsonNode> requests = aiServer.getChatRequests();
        assertEquals(firstRequest + 5, requests.size());

        assertEquals(List.of("user: " + questions.get(2), "assistant: " + answer(questions.get(2)),
            "user: " + questions.get(3)), conversation(requests.get(firstRequest + 3)));
        // The next question keeps the same beginning, so that an AI server can reuse what it computed for it.
        assertEquals(List.of("user: " + questions.get(2), "assistant: " + answer(questions.get(2)),
            "user: " + questions.get(3), "assistant: " + answer(questions.get(3)), "user: " + questions.get(4)),
            conversation(requests.get(firstRequest + 4)));
        // The user is told once, also through the status message, and still sees the whole conversation.
        String notice = "This conversation has become too long for the model, which no longer receives its "
            + "earliest messages (4 in total). Start a new conversation if the model needs them.";
        assertEquals(List.of(notice), chat.getNotices());
        assertEquals(notice, chat.getStatusMessage());
        assertEquals(questions, chat.getQuestions());
    }

    private static String answer(String question)
    {
        return OpenAIStubServer.ANSWER_PREFIX + question;
    }

    /**
     * @return the messages of a chat request received by the AI server, as "role: content"
     */
    private static List<String> conversation(JsonNode request)
    {
        List<String> conversation = new ArrayList<>();
        for (JsonNode message : request.path("messages")) {
            conversation.add(message.path("role").asText() + ": " + message.path("content").asText().strip());
        }
        return conversation;
    }
}
