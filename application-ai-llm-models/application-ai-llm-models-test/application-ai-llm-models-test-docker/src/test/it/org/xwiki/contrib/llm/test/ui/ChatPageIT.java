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

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.test.AIFixtures;
import org.xwiki.contrib.llm.test.OpenAIStubServer;
import org.xwiki.contrib.llm.test.po.ChatPage;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.test.docker.junit5.TestConfiguration;
import org.xwiki.test.docker.junit5.TestReference;
import org.xwiki.test.docker.junit5.UITest;
import org.xwiki.test.ui.TestUtils;

import com.fasterxml.jackson.databind.JsonNode;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Chats with a model on the chat page of the application, against an AI server stub standing in for a real AI
 * server, and checks which messages of the conversation are sent with each question.
 *
 * @version $Id$
 */
@UITest(sshPorts = { ChatPageIT.AI_SERVER_PORT })
class ChatPageIT
{
    /** The port of the AI server stub, which a wiki in a container reaches through the test container network. */
    static final int AI_SERVER_PORT = 8977;

    private static final String SERVER = "PageStub";

    private static final String USER = "ChatPageUser";

    private static final String PASSWORD = "pass";

    private static final String MODELS_CLASS = "AI.Models.Code.ModelsClass";

    private static final String CONTEXT_SIZE = "contextSize";

    private static final String USER_ROLE = "user: ";

    private static final String ASSISTANT_ROLE = "assistant: ";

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
    void earlierMessagesAreSentWithinTheContextSizeOfTheModel(TestUtils setup, TestConfiguration configuration,
        TestReference testReference)
    {
        setup.loginAsSuperAdmin();
        AIFixtures.addAIServer(setup, SERVER, AIFixtures.stubURL(configuration, AI_SERVER_PORT), true);
        setup.createUser(USER, PASSWORD, null);
        String model = "Large page model";
        addModel(setup, testReference, "LargePageModel", model, "100000");

        // The earlier messages make about 2000 words, more than the chat page used to keep, and 3346 tokens.
        List<JsonNode> requests = chat(setup, model, longQuestion(1), longQuestion(2), longQuestion(3));

        assertEquals(List.of(USER_ROLE + longQuestion(1), ASSISTANT_ROLE + answer(longQuestion(1)),
            USER_ROLE + longQuestion(2), ASSISTANT_ROLE + answer(longQuestion(2)), USER_ROLE + longQuestion(3)),
            conversation(requests.get(2)));
    }

    @Test
    @Order(2)
    void oldestMessagesAreLeftOutForASmallModel(TestUtils setup, TestReference testReference)
    {
        setup.loginAsSuperAdmin();
        String model = "Small page model";
        // 150 tokens for the conversation, a quarter of the context size being the margin.
        addModel(setup, testReference, "SmallPageModel", model, "200");

        // Each question of 60 characters is estimated at 20 tokens, its answer of 76 characters at 26 tokens: the
        // fourth question makes 158 tokens, and two questions with their answers are left out, leaving 66 tokens.
        List<String> questions = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            questions.add(String.format("Question %d %s", i, "x".repeat(49)));
        }
        List<JsonNode> requests = chat(setup, model, questions.toArray(new String[0]));

        assertEquals(List.of(USER_ROLE + questions.get(2), ASSISTANT_ROLE + answer(questions.get(2)),
            USER_ROLE + questions.get(3)), conversation(requests.get(3)));
        // The next question keeps the same beginning, so that an AI server can reuse what it computed for it.
        assertEquals(List.of(USER_ROLE + questions.get(2), ASSISTANT_ROLE + answer(questions.get(2)),
            USER_ROLE + questions.get(3), ASSISTANT_ROLE + answer(questions.get(3)), USER_ROLE + questions.get(4)),
            conversation(requests.get(4)));
    }

    @Test
    @Order(3)
    void aModelWithoutContextSizeGetsAbout2000TokensOfTheConversation(TestUtils setup, TestReference testReference)
    {
        setup.loginAsSuperAdmin();
        String model = "Page model without context size";
        addModel(setup, testReference, "PageModelWithoutContextSize", model, "0");

        // The first question and its answer make 1673 tokens, with the second question 2507: more than 2000, so the
        // first question and its answer are left out.
        List<JsonNode> requests = chat(setup, model, longQuestion(1), longQuestion(2));

        assertEquals(List.of(USER_ROLE + longQuestion(2)), conversation(requests.get(1)));
    }

    private static void addModel(TestUtils setup, TestReference testReference, String page, String title,
        String contextSize)
    {
        DocumentReference modelPage =
            new DocumentReference(page, (SpaceReference) testReference.getLastSpaceReference().getParent());
        AIFixtures.addChatModel(setup, modelPage, title, SERVER, "stub-model", "XWiki.XWikiAllGroup");
        setup.updateObject(modelPage, MODELS_CLASS, 0, CONTEXT_SIZE, contextSize);
    }

    /**
     * Asks the questions on a new chat page, one after the other, as the test user.
     *
     * @return the chat requests the AI server received for the questions
     */
    private static List<JsonNode> chat(TestUtils setup, String model, String... questions)
    {
        setup.login(USER, PASSWORD);
        ChatPage chatPage = ChatPage.gotoPage().selectModel(model);
        int firstRequest = aiServer.getChatRequests().size();
        for (String question : questions) {
            chatPage.send(question);
        }
        List<JsonNode> requests = aiServer.getChatRequests();
        assertEquals(firstRequest + questions.length, requests.size());
        return requests.subList(firstRequest, requests.size());
    }

    /**
     * @return a question of 2501 characters and 500 words, estimated at 834 tokens
     */
    private static String longQuestion(int number)
    {
        return "Question " + number + " " + "word ".repeat(497) + "words";
    }

    private static String answer(String question)
    {
        return OpenAIStubServer.ANSWER_PREFIX + question;
    }

    /**
     * @return the questions and answers of a chat request received by the AI server, as "role: content", without the
     *     system message of the prompt selected on the chat page
     */
    private static List<String> conversation(JsonNode request)
    {
        List<String> conversation = new ArrayList<>();
        for (JsonNode message : request.path("messages")) {
            String role = message.path("role").asText();
            if (!"system".equals(role)) {
                conversation.add(role + ": " + message.path("content").asText().strip());
            }
        }
        return conversation;
    }
}
