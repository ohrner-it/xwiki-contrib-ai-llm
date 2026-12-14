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
import org.xwiki.contrib.llm.openai.ChatMessage;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.contrib.llm.rest.RAGTrace.Page;
import org.xwiki.contrib.llm.rest.RAGTrace.Passage;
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
        HybridSearchTrace search = new HybridSearchTrace("question", new HybridSearchParameters(3, 7, null, 0.5, false),
            List.of("handbook"), List.of("missing"),
            new SemanticSearch(List.of(new SemanticQuery("model", List.of("handbook"), "query: question")),
                List.of(new Hit(chunk, LeftOut.BELOW_MINIMUM_SCORE, null)), 1, 3),
            new KeywordSearch("question", List.of(new Hit(chunk, null, 1)), 2, 7),
            List.of(new Result(chunk, 0.5, null, null, 1, 0.5)), null);

        Context passage = new Context("handbook", "doc", "en", "https://wiki/page", "content", 0.75, null, 2, 0, null);
        Page page = new Page("handbook", "doc", "https://wiki/page",
            List.of(new Passage(passage, List.of(chunk), Separation.NOT_CONTINUED, Use.CUT, 3)), List.of(chunk));
        SearchResults searchResults = new SearchResults(100, 40, 5, 500, List.of(page), List.of(passage));

        JsonNode json = this.objectMapper.readTree(this.objectMapper.writeValueAsString(
            new RAGTrace(search, searchResults, List.of(new ChatMessage("system", "prompt")))));

        assertEquals("""
            {"text_query":"question","parameters":{"limit_semantic_similarity":3,"limit_keyword_search":7,\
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
            json.get("search").toString());
        assertEquals("""
            {"max_length":100,"length":40,"max_chunks_per_page":5,"min_cut_length":500,"pages":[\
            {"collection_id":"handbook","document_id":"doc","url":"https://wiki/page","passages":[{"context":\
            {"collection_id":"handbook","document_id":"doc",\
            "language":"en","url":"https://wiki/page","content":"content","similarity_score":0.75,"chunk_index":2,\
            "prefix_length":0},"chunks":[{"collection_id":"handbook","document_id":"doc","language":"en",\
            "url":"https://wiki/page","content":"content","similarity_score":0.75}],"separation":"NOT_CONTINUED",\
            "use":"CUT","sent_length":3}],"left_out_chunks":[{"collection_id":"handbook","document_id":"doc",\
            "language":"en","url":"https://wiki/page","content":"content","similarity_score":0.75}]}],\
            "sent":[{"collection_id":"handbook","document_id":"doc","language":"en","url":"https://wiki/page",\
            "content":"content","similarity_score":0.75,"chunk_index":2,"prefix_length":0}]}""",
            json.get("search_results").toString());
        assertEquals("system", json.get("messages").get(0).get("role").asText());
        assertEquals("prompt", json.get("messages").get(0).get("content").asText());
        assertFalse(json.get("search").has("contexts"));
    }

    @Test
    void requestIsReadFromTheFieldNamesOfTheDisplay() throws Exception
    {
        RAGTraceRequest request = this.objectMapper.readValue("""
            {"model":"AI.Models.Assistant","messages":[{"role":"user","content":"question"}],
            "limit_semantic_results":5,"limit_keyword_results":0,"min_semantic_score":0.6,
            "max_search_results_length":2000}""", RAGTraceRequest.class);

        assertEquals(new RAGTraceRequest("AI.Models.Assistant", List.of(new ChatMessage("user", "question")), 5, 0,
            0.6, 2000), request);
    }
}
