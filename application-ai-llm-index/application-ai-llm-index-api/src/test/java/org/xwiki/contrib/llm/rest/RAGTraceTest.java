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
package org.xwiki.contrib.llm.rest;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.HybridSearchParameters;
import org.xwiki.contrib.llm.HybridSearchTrace;
import org.xwiki.contrib.llm.HybridSearchTrace.Hit;
import org.xwiki.contrib.llm.HybridSearchTrace.KeywordSearch;
import org.xwiki.contrib.llm.HybridSearchTrace.LeftOut;
import org.xwiki.contrib.llm.HybridSearchTrace.Result;
import org.xwiki.contrib.llm.HybridSearchTrace.SemanticQuery;
import org.xwiki.contrib.llm.HybridSearchTrace.SemanticSearch;
import org.xwiki.contrib.llm.QuestionsSearchTrace;
import org.xwiki.contrib.llm.QuestionsSearchTrace.MergedPage;
import org.xwiki.contrib.llm.SearchQuestion;
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.contrib.llm.rest.RAGTrace.Page;
import org.xwiki.contrib.llm.rest.RAGTrace.Passage;
import org.xwiki.contrib.llm.rest.RAGTrace.Rewriting;
import org.xwiki.contrib.llm.rest.RAGTrace.SearchResults;
import org.xwiki.contrib.llm.rest.RAGTrace.Separation;
import org.xwiki.contrib.llm.rest.RAGTrace.Use;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Tests the JSON form of {@link RAGTrace} and {@link RAGTraceRequest}, which the display of the trace relies on.
 *
 * @version $Id$
 */
class RAGTraceTest
{
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void traceIsWrittenWithTheFieldNamesOfTheDisplay() throws Exception
    {
        Context chunk = new Context("handbook", "doc", "en", "https://wiki/page", "content", 0.75, null);
        HybridSearchTrace search = new HybridSearchTrace(new SearchQuestion("question", List.of("term"), List.of()),
            new HybridSearchParameters(3, 7, null, 0.5, false),
            List.of("handbook"), List.of("missing"),
            new SemanticSearch(List.of(new SemanticQuery("model", List.of("handbook"), "query: question")),
                List.of(new Hit(chunk, LeftOut.BELOW_MINIMUM_SCORE, null)), 1, 3),
            new KeywordSearch("question", List.of(new Hit(chunk, null, 1)), 2, 7),
            List.of(new Result(chunk, 0.5, null, null, 1, 0.5)), null);

        Context passage = new Context("handbook", "doc", "en", "https://wiki/page", "content", 0.75, null, 2, 0, null);
        Page page = new Page("handbook", "doc", "https://wiki/page",
            List.of(new Passage(passage, List.of(chunk), Separation.NOT_CONTINUED, Use.CUT, 3)), List.of(chunk),
            new Passage(new Context("handbook", "doc", null, "https://wiki/page", "notice", 0.75, null), List.of(chunk),
                null, Use.USED, 6));
        SearchResults searchResults = new SearchResults(100, 40, 5, 500, List.of(page), List.of(passage));

        QuestionsSearchTrace questions = new QuestionsSearchTrace(List.of(search),
            List.of(new MergedPage("handbook", "doc", "https://wiki/page", 0.5, Arrays.asList(0.5, null), null)),
            List.of(chunk));
        List<ChatMessage> rewritingMessages = List.of(new ChatMessage("user", "question"));
        Rewriting firstLook =
            new Rewriting(false, List.of(), 0, null, null, "no search", 9, rewritingMessages, "none", null);
        Rewriting rewriting = new Rewriting(true,
            List.of(new SearchQuestion("question", List.of("term"), List.of("other"))),
            1, null, null, "answer", 12, rewritingMessages, "none", firstLook);

        JsonNode json = this.objectMapper.readTree(this.objectMapper.writeValueAsString(
            new RAGTrace(rewriting, questions, searchResults, List.of(new ChatMessage("system", "prompt")))));

        assertEquals("""
            {"search":true,"questions":[{"text":"question","terms":["term"],"alternatives":["other"]}],\
            "dropped_questions":1,\
            "failure":null,"failure_detail":null,"answer":"answer","duration_millis":12,\
            "messages":[{"role":"user","content":"question","context":null,"memory":null}],"reasoning_effort":"none",\
            "first_look":{"search":false,"questions":[],"dropped_questions":0,"failure":null,"failure_detail":null,\
            "answer":"no search","duration_millis":9,\
            "messages":[{"role":"user","content":"question","context":null,"memory":null}],"reasoning_effort":"none",\
            "first_look":null}}""",
            json.get("rewriting").toString());
        assertEquals("""
            [{"collection_id":"handbook","document_id":"doc","url":"https://wiki/page","score":0.5,\
            "scores":[0.5,null],"left_out":null}]""", json.get("search").get("pages").toString());
        assertEquals("handbook", json.get("search").get("results").get(0).get("collection_id").asText());
        assertEquals("""
            {"question":{"text":"question","terms":["term"],"alternatives":[]},"parameters":{"limit_semantic_similarity":3,"limit_keyword_search":7,\
            "locale":null,"min_semantic_score":0.5,"limits_count_pages":false},"searched_collections":["handbook"],\
            "skipped_collections":["missing"],"semantic_search":{"queries":[{"embedding_model":"model",\
            "collections":["handbook"],"text":"query: question"}],"results":[{"context":{"collection_id":"handbook",\
            "document_id":"doc","language":"en","url":"https://wiki/page","content":"content",\
            "similarity_score":0.75},"left_out":"BELOW_MINIMUM_SCORE","rank":null}],"hidden_results":1,\
            "candidates":3},"keyword_search":{"query":"question","results":[{"context":{"collection_id":"handbook",\
            "document_id":"doc","language":"en","url":"https://wiki/page","content":"content",\
            "similarity_score":0.75},"left_out":null,"rank":1}],"hidden_results":2,"candidates":7},\
            "results":[{"context":{"collection_id":"handbook","document_id":"doc","language":"en",\
            "url":"https://wiki/page","content":"content","similarity_score":0.75},"score":0.5,"semantic_rank":null,\
            "semantic_contribution":null,"keyword_rank":1,"keyword_contribution":0.5}],"pages":null}""",
            json.get("search").get("searches").get(0).toString());
        assertEquals("""
            {"max_length":100,"length":40,"max_chunks_per_page":5,"min_cut_length":500,"pages":[\
            {"collection_id":"handbook","document_id":"doc","url":"https://wiki/page","passages":[{"context":\
            {"collection_id":"handbook","document_id":"doc",\
            "language":"en","url":"https://wiki/page","content":"content","similarity_score":0.75,"chunk_index":2,\
            "prefix_length":0},"chunks":[{"collection_id":"handbook","document_id":"doc","language":"en",\
            "url":"https://wiki/page","content":"content","similarity_score":0.75}],"separation":"NOT_CONTINUED",\
            "use":"CUT","sent_length":3}],"left_out_chunks":[{"collection_id":"handbook","document_id":"doc",\
            "language":"en","url":"https://wiki/page","content":"content","similarity_score":0.75}],\
            "in_conversation":{"context":{"collection_id":"handbook","document_id":"doc","url":"https://wiki/page",\
            "content":"notice","similarity_score":0.75},"chunks":[{"collection_id":"handbook","document_id":"doc",\
            "language":"en","url":"https://wiki/page","content":"content","similarity_score":0.75}],\
            "separation":null,"use":"USED","sent_length":6}}],\
            "sent":[{"collection_id":"handbook","document_id":"doc","language":"en","url":"https://wiki/page",\
            "content":"content","similarity_score":0.75,"chunk_index":2,"prefix_length":0}]}""",
            json.get("search_results").toString());
        assertEquals("system", json.get("messages").get(0).get("role").asText());
        assertEquals("prompt", json.get("messages").get(0).get("content").asText());
        assertFalse(json.get("search").get("searches").get(0).has("contexts"));
    }

    @Test
    void requestIsReadFromTheFieldNamesOfTheDisplay() throws Exception
    {
        RAGTraceRequest request = this.objectMapper.readValue("""
            {"model":"AI.Models.Assistant","messages":[{"role":"user","content":"question"}],
            "limit_semantic_results":5,"limit_keyword_results":0,"min_semantic_score":0.6,
            "max_search_results_length":2000,"rewrite_questions":true,"rewriting_instruction":"Write questions."}""",
            RAGTraceRequest.class);

        assertEquals(new RAGTraceRequest("AI.Models.Assistant", List.of(new ChatMessage("user", "question")), 5, 0,
            0.6, 2000, true, "Write questions."), request);
    }
}
