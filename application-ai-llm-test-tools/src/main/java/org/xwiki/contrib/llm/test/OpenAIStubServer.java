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
package org.xwiki.contrib.llm.test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

/**
 * An AI server speaking the OpenAI API, standing in for a real one in the functional tests. It answers every chat
 * request with {@link #ANSWER_PREFIX} followed by the last user message, as a single JSON response or as a stream of
 * server-sent events, and keeps the requests it received. A request asking for a response format can be answered
 * with given texts instead, see {@link #setStructuredAnswers(List)}. It lists one model, and computes
 * embeddings of {@link #EMBEDDING_DIMENSIONS} dimensions from the words of a text, so that texts sharing words are
 * similar.
 *
 * @version $Id$
 * @since 1.0.2
 */
public final class OpenAIStubServer implements AutoCloseable
{
    /** The beginning of every answer. */
    public static final String ANSWER_PREFIX = "Stub answer to: ";


    /** The number of dimensions of the embeddings. */
    public static final int EMBEDDING_DIMENSIONS = 64;

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private static final String CHOICES = "choices";

    private final HttpServer server;

    private final List<JsonNode> chatRequests = new CopyOnWriteArrayList<>();

    private final AtomicReference<List<String>> structuredAnswers = new AtomicReference<>();

    private final AtomicInteger structuredRequests = new AtomicInteger();

    /**
     * Starts the server.
     *
     * @param port the port to listen on, on the loopback interface: a wiki in a container reaches it through the
     *     test container network, which forwards the port to the loopback interface of the host
     * @throws IOException if the server cannot listen on the port
     */
    public OpenAIStubServer(int port) throws IOException
    {
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        this.server.createContext("/v1/chat/completions", exchange -> answer(exchange, this::answerChat));
        this.server.createContext("/v1/embeddings", exchange -> answer(exchange, this::answerEmbeddings));
        this.server.createContext("/v1/models", exchange -> answer(exchange, OpenAIStubServer::answerModels));
        this.server.start();
    }

    /**
     * Answers a request with a handler, or with a 500 status carrying the exception when the handler fails, which
     * the wiki reports: the HTTP server of the JDK would only close the connection.
     */
    private static void answer(HttpExchange exchange, HttpHandler handler) throws IOException
    {
        try {
            handler.handle(exchange);
        } catch (IOException | RuntimeException e) {
            byte[] message = ("The AI server stub failed: " + e).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, message.length);
            try (OutputStream body = exchange.getResponseBody()) {
                body.write(message);
            }
        }
    }

    /**
     * @return the bodies of the chat requests received so far, in the order they arrived
     */
    public List<JsonNode> getChatRequests()
    {
        return List.copyOf(this.chatRequests);
    }

    /**
     * @param answer the content of the answer to every chat request with a {@code response_format}, e.g. the JSON
     *     the request asks for, or {@code null} to answer such a request like any other
     */
    public void setStructuredAnswer(String answer)
    {
        setStructuredAnswers(answer == null ? null : List.of(answer));
    }

    /**
     * @param answers the contents of the answers to the next chat requests with a {@code response_format}, in this
     *     order, the last one also answering all further such requests; {@code null} to answer such a request like
     *     any other
     */
    public void setStructuredAnswers(List<String> answers)
    {
        this.structuredRequests.set(0);
        this.structuredAnswers.set(answers == null ? null : List.copyOf(answers));
    }

    private String nextStructuredAnswer()
    {
        List<String> answers = this.structuredAnswers.get();
        return answers == null ? null
            : answers.get(Math.min(this.structuredRequests.getAndIncrement(), answers.size() - 1));
    }

    private void answerChat(HttpExchange exchange) throws IOException
    {
        JsonNode request = OBJECT_MAPPER.readTree(exchange.getRequestBody());
        this.chatRequests.add(request);
        String structured = request.has("response_format") ? nextStructuredAnswer() : null;
        String answer = structured != null ? structured : ANSWER_PREFIX + lastUserMessage(request);
        String model = request.path("model").asText();
        if (request.path("stream").asBoolean()) {
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream body = exchange.getResponseBody()) {
                // Two chunks, so that the client has to put the answer together.
                int middle = answer.length() / 2;
                writeEvent(body, chunk(model, answer.substring(0, middle), null));
                writeEvent(body, chunk(model, answer.substring(middle), "stop"));
                body.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
            }
        } else {
            ObjectNode response = OBJECT_MAPPER.createObjectNode();
            response.put("id", "stub");
            response.put("object", "chat.completion");
            response.put("model", model);
            ObjectNode choice = response.putArray(CHOICES).addObject();
            choice.put("index", 0);
            choice.putObject("message").put("role", "assistant").put("content", answer);
            choice.put("finish_reason", "stop");
            writeJson(exchange, response);
        }
    }

    private static void answerModels(HttpExchange exchange) throws IOException
    {
        ObjectNode response = OBJECT_MAPPER.createObjectNode();
        response.put("object", "list");
        response.putArray("data").addObject().put("id", "stub-model").put("object", "model");
        writeJson(exchange, response);
    }

    private void answerEmbeddings(HttpExchange exchange) throws IOException
    {
        JsonNode request = OBJECT_MAPPER.readTree(exchange.getRequestBody());
        JsonNode input = request.path("input");
        List<String> texts = new ArrayList<>();
        if (input.isArray()) {
            input.forEach(text -> texts.add(text.asText()));
        } else {
            texts.add(input.asText());
        }
        ObjectNode response = OBJECT_MAPPER.createObjectNode();
        response.put("object", "list");
        response.put("model", request.path("model").asText());
        ArrayNode data = response.putArray("data");
        for (int i = 0; i < texts.size(); i++) {
            ObjectNode embedding = data.addObject();
            embedding.put("object", "embedding");
            embedding.put("index", i);
            ArrayNode vector = embedding.putArray("embedding");
            for (double value : embed(texts.get(i))) {
                vector.add(value);
            }
        }
        writeJson(exchange, response);
    }

    /**
     * @param text a text
     * @return a normalized vector counting the words of the text, each word hashed to one of the dimensions
     */
    private static double[] embed(String text)
    {
        double[] vector = new double[EMBEDDING_DIMENSIONS];
        for (String word : text.toLowerCase(Locale.ROOT).split("\\W+")) {
            if (!word.isEmpty()) {
                vector[Math.floorMod(word.hashCode(), EMBEDDING_DIMENSIONS)]++;
            }
        }
        double norm = Math.sqrt(Arrays.stream(vector).map(value -> value * value).sum());
        if (norm > 0) {
            for (int i = 0; i < vector.length; i++) {
                vector[i] /= norm;
            }
        }
        return vector;
    }

    private static void writeJson(HttpExchange exchange, JsonNode response) throws IOException
    {
        byte[] bytes = OBJECT_MAPPER.writeValueAsBytes(response);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream body = exchange.getResponseBody()) {
            body.write(bytes);
        }
    }

    /**
     * @param request a chat request
     * @return the last message of the user, when its content is a text; the content parts of a multimodal message
     *     are not supported
     */
    private static String lastUserMessage(JsonNode request)
    {
        String message = "";
        for (JsonNode entry : request.path("messages")) {
            if ("user".equals(entry.path("role").asText())) {
                message = entry.path("content").asText();
            }
        }
        return message;
    }

    private static ObjectNode chunk(String model, String content, String finishReason)
    {
        ObjectNode chunk = OBJECT_MAPPER.createObjectNode();
        chunk.put("id", "stub");
        chunk.put("object", "chat.completion.chunk");
        chunk.put("model", model);
        ArrayNode choices = chunk.putArray(CHOICES);
        ObjectNode choice = choices.addObject();
        choice.put("index", 0);
        choice.putObject("delta").put("content", content);
        choice.put("finish_reason", finishReason);
        return chunk;
    }

    private static void writeEvent(OutputStream body, JsonNode event) throws IOException
    {
        body.write(("data: " + OBJECT_MAPPER.writeValueAsString(event) + "\n\n").getBytes(StandardCharsets.UTF_8));
        body.flush();
    }

    @Override
    public void close()
    {
        this.server.stop(0);
    }
}
