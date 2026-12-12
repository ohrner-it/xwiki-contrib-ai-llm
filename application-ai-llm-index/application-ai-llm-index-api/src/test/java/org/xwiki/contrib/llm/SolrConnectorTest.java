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
package org.xwiki.contrib.llm;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.inject.Provider;

import org.apache.solr.client.solrj.SolrClient;
import org.apache.solr.client.solrj.SolrQuery;
import org.apache.solr.client.solrj.SolrServerException;
import org.apache.solr.client.solrj.response.QueryResponse;
import org.apache.solr.client.solrj.SolrRequest;
import org.apache.solr.common.SolrDocument;
import org.apache.solr.common.SolrDocumentList;
import org.apache.solr.common.SolrInputDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.xwiki.contrib.llm.HybridSearchTrace.SemanticQuery;
import org.xwiki.contrib.llm.internal.AiLLMSolrCoreInitializer;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.contrib.llm.openai.Context.Continuation;
import org.xwiki.search.solr.Solr;
import org.xwiki.search.solr.SolrUtils;
import org.xwiki.search.solr.XWikiSolrCore;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.user.CurrentUserReference;

import com.xpn.xwiki.XWikiContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link SolrConnector}.
 *
 * @version $Id$
 */
@ComponentTest
class SolrConnectorTest
{
    private static final String DOC_ID = "mywiki:AI.Documents.MyDocument;fr";

    private static final String DOC_URL = "https://wiki.example.com/MyDocument";

    private static final String CONTENT = "Contenu";

    private static final String QUERY = "query";

    private static final String MODEL = "model1";

    private static final String INTERNAL_COLLECTION = "internalCol";

    private static final String XWIKI_COLLECTION = "xwikiCol";

    private static final String INTERNAL_STORE = "internal";

    private static final String XWIKI_STORE = "xwiki";

    private static final String STORE_HINT_FIELD = "storeHint";

    // The German translation, otherwise the default version; chunks without translation fields match.
    private static final String GERMAN_VERSION_FILTER = "(isTranslation:true AND language:escaped(de))"
        + " OR (isTranslation:false AND -translations:(escaped(de))) OR (*:* AND -isTranslation:[* TO *])";

    private static final String MIXED_STORE_FILTER_QUERY =
        "(collection:escaped(internalCol) AND (storeHint:escaped(internal) OR (*:* AND -storeHint:[* TO *])))"
            + " OR (collection:escaped(xwikiCol) AND storeHint:escaped(xwiki))";

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.ERROR);

    @InjectMockComponents
    private SolrConnector solrConnector;

    @MockComponent
    private Solr solr;

    @MockComponent
    private SolrUtils solrUtils;

    @MockComponent
    private EmbeddingsUtils embeddingsUtils;

    @MockComponent
    private Provider<XWikiContext> contextProvider;

    @MockComponent
    private Provider<Chunk> chunkProvider;

    @Mock
    private XWikiContext xcontext;

    @Mock
    private XWikiSolrCore core;

    @Mock
    private SolrClient client;

    @Mock
    private QueryResponse queryResponse;

    @BeforeEach
    void setUp() throws Exception
    {
        when(this.solr.getCore(AiLLMSolrCoreInitializer.DEFAULT_AILLM_SOLR_CORE)).thenReturn(this.core);
        when(this.core.getClient()).thenReturn(this.client);
        when(this.client.query(any(SolrQuery.class), eq(SolrRequest.METHOD.POST)))
            .thenReturn(this.queryResponse);
        when(this.contextProvider.get()).thenReturn(this.xcontext);
        when(this.xcontext.getWikiId()).thenReturn("mywiki");
    }

    @Test
    void keywordSearchMapsTheLanguageField() throws Exception
    {
        SolrDocument document = new SolrDocument();
        document.setField(AiLLMSolrCoreInitializer.FIELD_COLLECTION, "col1");
        document.setField(AiLLMSolrCoreInitializer.FIELD_DOC_ID, DOC_ID);
        document.setField(AiLLMSolrCoreInitializer.FIELD_LANGUAGE, "fr");
        document.setField(AiLLMSolrCoreInitializer.FIELD_DOC_URL, DOC_URL);
        document.setField(AiLLMSolrCoreInitializer.FIELD_CONTENT, CONTENT);
        document.setField("score", 0.42f);
        SolrDocumentList documents = new SolrDocumentList();
        documents.add(document);
        when(this.queryResponse.getResults()).thenReturn(documents);

        List<Context> results = this.solrConnector.keywordSearch("query", List.of("col1"), 5);

        assertEquals(1, results.size());
        Context context = results.get(0);
        assertEquals("col1", context.collectionId());
        assertEquals(DOC_ID, context.documentId());
        assertEquals("fr", context.language());
        assertEquals(DOC_URL, context.url());
        assertEquals(CONTENT, context.content());
        assertEquals(0.42, context.similarityScore(), 0.0001);
        assertNull(context.vector());
        // The platform caches one client per core and owns its lifecycle - the connector must never close it
        // (closing a remote HttpSolrClient destroys the shared connection pool for every later call).
        verify(this.client, never()).close();
    }

    @Test
    void searchResultsCarryThePositionOfTheChunkInItsPage() throws Exception
    {
        SolrDocument document = new SolrDocument();
        document.setField(AiLLMSolrCoreInitializer.FIELD_COLLECTION, "col1");
        document.setField(AiLLMSolrCoreInitializer.FIELD_DOC_ID, DOC_ID);
        document.setField(AiLLMSolrCoreInitializer.FIELD_CONTENT, CONTENT);
        document.setField("score", 0.42f);
        document.setField("index", 3);
        document.setField("prefixLength", 2);
        document.setField("overlapLength", 1);
        document.setField("separator", " ");
        SolrDocumentList documents = new SolrDocumentList();
        documents.add(document);
        when(this.queryResponse.getResults()).thenReturn(documents);

        Context context = this.solrConnector.keywordSearch("query", List.of("col1"), 5).get(0);

        assertEquals(3, context.chunkIndex());
        assertEquals(2, context.prefixLength());
        assertEquals(new Continuation(" ", 1), context.continuation());
        SolrQuery query = capturedQuery();
        assertTrue(Arrays.asList(query.getFields().split(",")).containsAll(
            List.of("index", "prefixLength", "overlapLength", "separator")), query.getFields());
    }

    @Test
    void searchResultsOfChunksIndexedBeforeTheirPrefixWasRecordedHaveNone() throws Exception
    {
        SolrDocument document = new SolrDocument();
        document.setField(AiLLMSolrCoreInitializer.FIELD_COLLECTION, "col1");
        document.setField(AiLLMSolrCoreInitializer.FIELD_DOC_ID, DOC_ID);
        document.setField(AiLLMSolrCoreInitializer.FIELD_CONTENT, CONTENT);
        document.setField("score", 0.42f);
        document.setField("index", 3);
        SolrDocumentList documents = new SolrDocumentList();
        documents.add(document);
        when(this.queryResponse.getResults()).thenReturn(documents);

        Context context = this.solrConnector.keywordSearch("query", List.of("col1"), 5).get(0);

        assertEquals(3, context.chunkIndex());
        assertNull(context.prefixLength());
        assertNull(context.continuation());
    }

    @Test
    void simpleSearchFetchesThePositionOfTheChunks() throws Exception
    {
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.search("*:*", 5, false);

        assertTrue(Arrays.asList(capturedQuery().getFields().split(",")).containsAll(
            List.of("index", "prefixLength", "overlapLength", "separator")));
    }

    @Test
    void keywordSearchLeavesTheLanguageNullWhenTheFieldIsMissing() throws Exception
    {
        SolrDocument document = new SolrDocument();
        document.setField(AiLLMSolrCoreInitializer.FIELD_COLLECTION, "col1");
        document.setField(AiLLMSolrCoreInitializer.FIELD_DOC_ID, "uploaded-doc");
        document.setField(AiLLMSolrCoreInitializer.FIELD_CONTENT, CONTENT);
        document.setField("score", 0.1f);
        SolrDocumentList documents = new SolrDocumentList();
        documents.add(document);
        when(this.queryResponse.getResults()).thenReturn(documents);

        List<Context> results = this.solrConnector.keywordSearch("query", List.of("col1"), 5);

        assertEquals(1, results.size());
        assertNull(results.get(0).language());
    }

    @Test
    void similaritySearchReturnsAsManyRowsAsAsked() throws Exception
    {
        when(this.embeddingsUtils.computeEmbeddings(anyList(), any(), any(), any()))
            .thenReturn(List.of(new double[] { 0.1, 0.2 }));
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.similaritySearch("query", Map.of("col1", "model1"), 25);

        assertEquals(25, capturedQuery().getRows());
    }

    @Test
    void similaritySearchAsksForAtLeastAHundredNearestNeighbors() throws Exception
    {
        when(this.embeddingsUtils.computeEmbeddings(anyList(), any(), any(), any()))
            .thenReturn(List.of(new double[] { 0.1, 0.2 }));
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.similaritySearch("query", Map.of("col1", "model1"), 5);

        SolrQuery query = capturedQuery();
        assertTrue(query.getQuery().startsWith("{!knn f=vector topK=100}"), query.getQuery());
        assertEquals(5, query.getRows());
    }

    @Test
    void similaritySearchAsksForAsManyNearestNeighborsAsResultsAboveAHundred() throws Exception
    {
        when(this.embeddingsUtils.computeEmbeddings(anyList(), any(), any(), any()))
            .thenReturn(List.of(new double[] { 0.1, 0.2 }));
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.similaritySearch("query", Map.of("col1", "model1"), 150);

        SolrQuery query = capturedQuery();
        assertTrue(query.getQuery().startsWith("{!knn f=vector topK=150}"), query.getQuery());
        assertEquals(150, query.getRows());
    }

    @Test
    void similaritySearchAppliesLocaleAsFilterQueryNotInKnnQuery() throws Exception
    {
        when(this.embeddingsUtils.computeEmbeddings(anyList(), any(), any(), any()))
            .thenReturn(List.of(new double[] { 0.1, 0.2 }));
        when(this.solrUtils.toCompleteFilterQueryString("fr")).thenReturn("escaped(fr)");
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.similaritySearch("query", Map.of("col1", "model1"), 5, Locale.FRENCH);

        SolrQuery query = capturedQuery();
        // The locale restriction must be a filter query (a KNN pre-filter), never part of the knn main query.
        assertTrue(Arrays.asList(query.getFilterQueries()).contains("language:escaped(fr)"),
            Arrays.toString(query.getFilterQueries()));
        assertTrue(query.getQuery().startsWith("{!knn"), query.getQuery());
        assertFalse(query.getQuery().contains("language"), query.getQuery());
    }

    @Test
    void similaritySearchLogsAnEmbeddingFailureWithoutTheQuery() throws Exception
    {
        when(this.embeddingsUtils.computeEmbeddings(anyList(), any(), any(), any()))
            .thenThrow(new IndexException("Failed to compute embeddings for [1] texts with model [m]"));

        List<Context> results = this.solrConnector.similaritySearch("secret question", Map.of("col1", MODEL), 5);

        assertTrue(results.isEmpty());
        assertEquals(1, this.logCapture.size());
        assertEquals("Similarity search failed", this.logCapture.getMessage(0));
        // The failure is logged with its exception, whose message names the text count, not the query.
        assertNotNull(this.logCapture.getLogEvent(0).getThrowableProxy());
        assertFalse(this.logCapture.getLogEvent(0).getThrowableProxy().getMessage().contains("secret question"));
    }

    @Test
    void searchLogsAFailureWithItsException() throws Exception
    {
        when(this.client.query(any())).thenThrow(new SolrServerException("Solr down"));

        List<Context> results = this.solrConnector.search("*:*", 5, false);

        assertTrue(results.isEmpty());
        assertEquals(1, this.logCapture.size());
        assertEquals("Search failed", this.logCapture.getMessage(0));
        assertNotNull(this.logCapture.getLogEvent(0).getThrowableProxy());
    }

    @Test
    void similaritySearchWithoutLocaleAddsNoLanguageFilter() throws Exception
    {
        when(this.embeddingsUtils.computeEmbeddings(anyList(), any(), any(), any()))
            .thenReturn(List.of(new double[] { 0.1, 0.2 }));
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.similaritySearch("query", Map.of("col1", "model1"), 5);

        SolrQuery query = capturedQuery();
        assertTrue(Arrays.stream(query.getFilterQueries()).noneMatch(fq -> fq.startsWith("language:")),
            Arrays.toString(query.getFilterQueries()));
    }

    @Test
    void keywordSearchQueriesTheTermsWithoutStopWordsInTheIndexedContent() throws Exception
    {
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.keywordSearch("How do I install zsh?", List.of("col1"), 5);

        SolrQuery query = capturedQuery();
        assertEquals("install zsh", query.getQuery());
        assertEquals("edismax", query.get("defType"));
        assertEquals(AiLLMSolrCoreInitializer.FIELD_CONTENT_INDEX, query.get("qf"));
        assertEquals(AiLLMSolrCoreInitializer.FIELD_CONTENT_INDEX, query.get("pf2"));
        assertEquals("2", query.get("ps2"));
        // No field queries: a term like "title:x" is searched in the content.
        assertEquals("-*", query.get("uf"));
    }

    @Test
    void keywordSearchLeavesOutTheStopWordsOfTheSearchLocaleRatherThanOfTheContextLocale() throws Exception
    {
        when(this.xcontext.getLocale()).thenReturn(Locale.FRENCH);
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.keywordSearch("Wie installiere ich the Software le", List.of("col1"), 5, Locale.GERMAN);

        assertEquals("installiere Software le", capturedQuery().getQuery());
    }

    @Test
    void keywordSearchWithoutLocaleLeavesOutTheStopWordsOfTheContextLocale() throws Exception
    {
        when(this.xcontext.getLocale()).thenReturn(Locale.FRENCH);
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.keywordSearch("Comment installer le logiciel with zsh", List.of("col1"), 5);

        assertEquals("Comment installer logiciel zsh", capturedQuery().getQuery());
    }

    @Test
    void getKeywordQueryIsTheQueryOfTheKeywordSearch()
    {
        when(this.xcontext.getLocale()).thenReturn(Locale.FRENCH);

        assertEquals("Comment installer logiciel zsh",
            this.solrConnector.getKeywordQuery(SearchQuestion.of("Comment installer le logiciel with zsh"), null));
        assertEquals("installiere Software le",
            this.solrConnector.getKeywordQuery(SearchQuestion.of("Wie installiere ich the Software le"),
                Locale.GERMAN));
    }

    @Test
    void getKeywordQueryOfAQuestionHasItsTermsAndAlternatives()
    {
        assertEquals("\"oh-my-zsh\" install zsh \"ohmyzsh\"^0.5", this.solrConnector.getKeywordQuery(
            new SearchQuestion("How do I install zsh?", List.of("oh-my-zsh"), List.of("ohmyzsh")), Locale.ENGLISH));
    }

    @Test
    void keywordSearchOfAQuestionSendsItsQuery() throws Exception
    {
        mockEscaping("col1", XWIKI_STORE);
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.keywordSearch(new SearchQuestion("How do I install zsh?", List.of("oh-my-zsh"), List.of()),
            Map.of("col1", XWIKI_STORE), 5, Locale.ENGLISH);

        SolrQuery query = capturedQuery();
        assertEquals("\"oh-my-zsh\" install zsh", query.getQuery());
        assertEquals("-*", query.get("uf"));
        assertEquals(5, query.getRows());
    }

    @Test
    void severalTextsAreEmbeddedInOneRequestPerEmbeddingModel() throws Exception
    {
        when(this.embeddingsUtils.getMaximumNumberOfTexts(any(), any())).thenReturn(16);
        when(this.embeddingsUtils.computeEmbeddings(anyList(), any(), any(), any())).thenReturn(
            List.of(new double[] { 0.1 }, new double[] { 0.2 }, new double[] { 0.3 }));
        mockEscaping(INTERNAL_COLLECTION, XWIKI_COLLECTION, INTERNAL_STORE, XWIKI_STORE);
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.similaritySearch(List.of("a", "b", "c"),
            Map.of(INTERNAL_COLLECTION, MODEL, XWIKI_COLLECTION, "model2"), mixedStoreHints(), 5, null);

        verify(this.embeddingsUtils).computeEmbeddings(List.of("a", "b", "c"), MODEL, CurrentUserReference.INSTANCE,
            EmbeddingModel.EmbeddingPurpose.QUERY);
        verify(this.embeddingsUtils).computeEmbeddings(List.of("a", "b", "c"), "model2",
            CurrentUserReference.INSTANCE, EmbeddingModel.EmbeddingPurpose.QUERY);
        // One nearest neighbour query for each text and embedding model.
        verify(this.client, times(6)).query(any(SolrQuery.class), eq(SolrRequest.METHOD.POST));
    }

    @Test
    void embeddingRequestsHaveAtMostTheMaximumNumberOfTextsOfTheModel() throws Exception
    {
        when(this.embeddingsUtils.getMaximumNumberOfTexts(MODEL, CurrentUserReference.INSTANCE)).thenReturn(2);
        when(this.embeddingsUtils.computeEmbeddings(eq(List.of("a", "b")), any(), any(), any()))
            .thenReturn(List.of(new double[] { 0.1 }, new double[] { 0.2 }));
        when(this.embeddingsUtils.computeEmbeddings(eq(List.of("c")), any(), any(), any()))
            .thenReturn(List.<double[]>of(new double[] { 0.3 }));
        mockEscaping(XWIKI_COLLECTION, XWIKI_STORE);
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        List<List<Context>> results = this.solrConnector.similaritySearch(List.of("a", "b", "c"),
            Map.of(XWIKI_COLLECTION, MODEL), Map.of(XWIKI_COLLECTION, XWIKI_STORE), 5, null);

        assertEquals(3, results.size());
        verify(this.embeddingsUtils).computeEmbeddings(eq(List.of("a", "b")), any(), any(), any());
        verify(this.embeddingsUtils).computeEmbeddings(eq(List.of("c")), any(), any(), any());
    }

    @Test
    void eachTextGetsTheResultsOfItsOwnEmbedding() throws Exception
    {
        when(this.embeddingsUtils.getMaximumNumberOfTexts(any(), any())).thenReturn(16);
        when(this.embeddingsUtils.computeEmbeddings(anyList(), any(), any(), any()))
            .thenReturn(List.of(new double[] { 0.25 }, new double[] { 0.75 }));
        mockEscaping(XWIKI_COLLECTION, XWIKI_STORE);
        QueryResponse first = mock();
        when(first.getResults()).thenReturn(documents("first"));
        QueryResponse second = mock();
        when(second.getResults()).thenReturn(documents("second"));
        when(this.client.query(any(SolrQuery.class), eq(SolrRequest.METHOD.POST))).thenAnswer(invocation ->
            ((SolrQuery) invocation.getArgument(0)).getQuery().contains("0.25") ? first : second);

        List<List<Context>> results = this.solrConnector.similaritySearch(List.of("a", "b"),
            Map.of(XWIKI_COLLECTION, MODEL), Map.of(XWIKI_COLLECTION, XWIKI_STORE), 5, null);

        assertEquals(List.of(List.of("first"), List.of("second")),
            results.stream().map(list -> list.stream().map(Context::documentId).toList()).toList());
    }

    private static SolrDocumentList documents(String documentId)
    {
        SolrDocument document = new SolrDocument();
        document.setField(AiLLMSolrCoreInitializer.FIELD_COLLECTION, XWIKI_COLLECTION);
        document.setField(AiLLMSolrCoreInitializer.FIELD_DOC_ID, documentId);
        document.setField(AiLLMSolrCoreInitializer.FIELD_CONTENT, CONTENT);
        document.setField("score", 0.5f);
        SolrDocumentList documents = new SolrDocumentList();
        documents.add(document);
        return documents;
    }

    @Test
    void getSemanticQueriesDescribesTheTextEmbeddedForEachEmbeddingModel() throws Exception
    {
        when(this.embeddingsUtils.getTextToEmbed(QUERY, "modelB", CurrentUserReference.INSTANCE,
            EmbeddingModel.EmbeddingPurpose.QUERY)).thenReturn("query: query");
        when(this.embeddingsUtils.getTextToEmbed(QUERY, "modelA", CurrentUserReference.INSTANCE,
            EmbeddingModel.EmbeddingPurpose.QUERY)).thenReturn(QUERY);
        Map<String, String> embeddingModels = new LinkedHashMap<>();
        embeddingModels.put("col3", "modelB");
        embeddingModels.put("col2", "modelA");
        embeddingModels.put("col1", "modelB");

        assertEquals(List.of(new SemanticQuery("modelA", List.of("col2"), QUERY),
            new SemanticQuery("modelB", List.of("col1", "col3"), "query: query")),
            this.solrConnector.getSemanticQueries(QUERY, embeddingModels));
    }

    @Test
    void keywordSearchOfOnlyStopWordsSearchesNothing() throws Exception
    {
        assertEquals(List.of(), this.solrConnector.keywordSearch("What is it?", List.of("col1"), 5));

        verify(this.client, never()).query(any(SolrQuery.class), any(SolrRequest.METHOD.class));
    }

    @Test
    void keywordSearchAppliesLocaleAsFilterQueryNotInMainQuery() throws Exception
    {
        when(this.solrUtils.toCompleteFilterQueryString("fr")).thenReturn("escaped(fr)");
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.keywordSearch("query", List.of("col1"), 5, Locale.FRENCH);

        SolrQuery query = capturedQuery();
        assertTrue(Arrays.asList(query.getFilterQueries()).contains("language:escaped(fr)"),
            Arrays.toString(query.getFilterQueries()));
        assertFalse(query.getQuery().contains("language"), query.getQuery());
    }

    @Test
    void keywordSearchWithoutLocaleAddsNoLanguageFilter() throws Exception
    {
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.keywordSearch("query", List.of("col1"), 5);

        SolrQuery query = capturedQuery();
        assertTrue(Arrays.stream(query.getFilterQueries()).noneMatch(fq -> fq.startsWith("language:")),
            Arrays.toString(query.getFilterQueries()));
    }

    @Test
    void similaritySearchWithoutLocaleKeepsTheVersionOfEachPageForTheRequestLocale() throws Exception
    {
        when(this.embeddingsUtils.computeEmbeddings(anyList(), any(), any(), any()))
            .thenReturn(List.of(new double[] { 0.1, 0.2 }));
        when(this.xcontext.getLocale()).thenReturn(Locale.GERMAN);
        mockEscaping("de");
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.similaritySearch("query", Map.of("col1", MODEL), 5);

        // A filter query, so a pre-filter of the KNN query; chunks indexed without translation fields stay searchable.
        SolrQuery query = capturedQuery();
        assertTrue(Arrays.asList(query.getFilterQueries()).contains(GERMAN_VERSION_FILTER),
            Arrays.toString(query.getFilterQueries()));
    }

    @Test
    void keywordSearchWithoutLocaleLooksTheVersionUpFromTheMostSpecificLocale() throws Exception
    {
        when(this.xcontext.getLocale()).thenReturn(Locale.forLanguageTag("de-AT"));
        mockEscaping("de_AT", "de");
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.keywordSearch("query", List.of("col1"), 5);

        // The de_AT translation, otherwise the de translation of a page without de_AT translation, otherwise the
        // default version of a page with neither.
        SolrQuery query = capturedQuery();
        assertTrue(Arrays.asList(query.getFilterQueries()).contains("(isTranslation:true AND language:escaped(de_AT))"
            + " OR (isTranslation:true AND language:escaped(de) AND -translations:(escaped(de_AT)))"
            + " OR (isTranslation:false AND -translations:(escaped(de_AT) OR escaped(de)))"
            + " OR (*:* AND -isTranslation:[* TO *])"), Arrays.toString(query.getFilterQueries()));
    }

    @Test
    void searchWithoutRequestLocaleKeepsAllVersions() throws Exception
    {
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.keywordSearch("query", List.of("col1"), 5);

        SolrQuery query = capturedQuery();
        assertTrue(Arrays.stream(query.getFilterQueries()).noneMatch(fq -> fq.contains("isTranslation")),
            Arrays.toString(query.getFilterQueries()));
    }

    @Test
    void searchWithALocaleRestrictsTheLanguageInsteadOfTheVersion() throws Exception
    {
        when(this.xcontext.getLocale()).thenReturn(Locale.GERMAN);
        when(this.solrUtils.toCompleteFilterQueryString("fr")).thenReturn("escaped(fr)");
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.keywordSearch("query", List.of("col1"), 5, Locale.FRENCH);

        SolrQuery query = capturedQuery();
        assertTrue(Arrays.asList(query.getFilterQueries()).contains("language:escaped(fr)"),
            Arrays.toString(query.getFilterQueries()));
        assertTrue(Arrays.stream(query.getFilterQueries()).noneMatch(fq -> fq.contains("isTranslation")),
            Arrays.toString(query.getFilterQueries()));
    }

    @Test
    void storeChunksWritesTheTranslationFieldsOfEachChunk() throws Exception
    {
        Chunk chunk = new Chunk();
        chunk.initialize("wiki:Space.Page;de", "col1", "url", "de", 0, 4, "text");
        chunk.setWiki("mywiki");
        chunk.setTranslation(true);
        chunk.setTranslationLocales(List.of("de", "fr"));

        this.solrConnector.storeChunks(List.of(chunk));

        ArgumentCaptor<java.util.Collection<SolrInputDocument>> captor = ArgumentCaptor.captor();
        verify(this.client).add(captor.capture());
        SolrInputDocument document = captor.getValue().iterator().next();
        assertEquals(true, document.getFieldValue("isTranslation"));
        assertEquals(List.of("de", "fr"), List.copyOf(document.getFieldValues("translations")));
    }

    @Test
    void storeChunksWritesThePrefixAndTheContinuationOfEachChunk() throws Exception
    {
        Chunk continuing = new Chunk();
        continuing.initialize("wiki:Space.Page;", "col1", "url", "en", 0, 4, "P\n\ntext");
        continuing.setWiki("mywiki");
        continuing.setPrefixLength(3);
        continuing.setContinuation(new Continuation("\n\n", 0));
        Chunk first = new Chunk();
        first.initialize("wiki:Space.Page;", "col1", "url", "en", 0, 4, "text");
        first.setWiki("mywiki");
        first.setPrefixLength(0);

        this.solrConnector.storeChunks(List.of(continuing, first));

        ArgumentCaptor<java.util.Collection<SolrInputDocument>> captor = ArgumentCaptor.captor();
        verify(this.client).add(captor.capture());
        List<SolrInputDocument> documents = List.copyOf(captor.getValue());
        assertEquals(3, documents.get(0).getFieldValue("prefixLength"));
        assertEquals(0, documents.get(0).getFieldValue("overlapLength"));
        assertEquals("\n\n", documents.get(0).getFieldValue("separator"));
        assertEquals(0, documents.get(1).getFieldValue("prefixLength"));
        // No continuation: neither of its fields.
        assertNull(documents.get(1).getFieldValue("overlapLength"));
        assertNull(documents.get(1).getFieldValue("separator"));
    }

    @Test
    void continuationWithAnEmptySeparatorIsStoredWithoutSeparatorAndReadBack() throws Exception
    {
        Chunk chunk = new Chunk();
        chunk.initialize("wiki:Space.Page;", "col1", "url", "en", 0, 4, "text");
        chunk.setWiki("mywiki");
        chunk.setPrefixLength(0);
        chunk.setContinuation(new Continuation("", 2));

        this.solrConnector.storeChunks(List.of(chunk));

        ArgumentCaptor<java.util.Collection<SolrInputDocument>> captor = ArgumentCaptor.captor();
        verify(this.client).add(captor.capture());
        SolrInputDocument stored = captor.getValue().iterator().next();
        // The stored format: a continuation without separator field has an empty separator.
        assertNull(stored.getFieldValue("separator"));
        assertEquals(2, stored.getFieldValue("overlapLength"));
        SolrDocument read = chunkDocument(0);
        stored.getFieldNames().forEach(name -> read.setField(name, stored.getFieldValue(name)));
        SolrDocumentList documents = new SolrDocumentList();
        documents.add(read);
        when(this.queryResponse.getResults()).thenReturn(documents);
        when(this.chunkProvider.get()).thenAnswer(invocation -> new Chunk());

        assertEquals(new Continuation("", 2),
            this.solrConnector.getChunks("mywiki", "col1", "wiki:Space.Page;", 0, 1).get(0).getContinuation());
    }

    @Test
    void getChunksReadsThePrefixAndTheContinuationBack() throws Exception
    {
        SolrDocument continuing = chunkDocument(0);
        continuing.setField("prefixLength", 3);
        continuing.setField("overlapLength", 2);
        // An empty separator is not stored: the overlap length alone marks a continuation.
        SolrDocument first = chunkDocument(1);
        first.setField("prefixLength", 0);
        SolrDocumentList documents = new SolrDocumentList();
        documents.add(continuing);
        documents.add(first);
        documents.add(chunkDocument(2));
        when(this.queryResponse.getResults()).thenReturn(documents);
        when(this.chunkProvider.get()).thenAnswer(invocation -> new Chunk());

        List<Chunk> chunks = this.solrConnector.getChunks("mywiki", "col1", "wiki:Space.Page;", 0, 3);

        assertEquals(Arrays.asList(3, 0, null), chunks.stream().map(Chunk::getPrefixLength).toList());
        assertEquals(Arrays.asList(new Continuation("", 2), null, null),
            chunks.stream().map(Chunk::getContinuation).toList());
    }

    private static SolrDocument chunkDocument(int index)
    {
        SolrDocument document = new SolrDocument();
        document.setField("docId", "wiki:Space.Page;");
        document.setField("index", index);
        document.setField("posFirstChar", 0);
        document.setField("posLastChar", 4);
        return document;
    }

    @Test
    void getChunksReadsTheTranslationFieldsBack() throws Exception
    {
        SolrDocument document = new SolrDocument();
        document.setField("docId", "wiki:Space.Page;");
        document.setField("index", 0);
        document.setField("posFirstChar", 0);
        document.setField("posLastChar", 4);
        document.setField("isTranslation", true);
        document.setField("translations", List.of("de", "fr"));
        SolrDocumentList documents = new SolrDocumentList();
        documents.add(document);
        when(this.queryResponse.getResults()).thenReturn(documents);
        when(this.chunkProvider.get()).thenAnswer(invocation -> new Chunk());

        List<Chunk> chunks = this.solrConnector.getChunks("mywiki", "col1", "wiki:Space.Page;", 0, 1);

        assertTrue(chunks.get(0).isTranslation());
        assertEquals(List.of("de", "fr"), chunks.get(0).getTranslationLocales());
    }

    @Test
    void keywordSearchAppliesTheWikiFilterLikeTheSemanticPath() throws Exception
    {
        // Collection names in the filter query are not wiki-qualified: without the wiki filter, a
        // same-named collection on another wiki leaked its chunks into keyword results (LLMAI-164).
        when(this.solrUtils.toCompleteFilterQueryString("mywiki")).thenReturn("escaped(mywiki)");
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.keywordSearch("query", List.of("col1"), 5);

        SolrQuery query = capturedQuery();
        assertTrue(Arrays.stream(query.getFilterQueries()).anyMatch(fq -> fq.contains("wiki:escaped(mywiki)")),
            Arrays.toString(query.getFilterQueries()));
    }

    @Test
    void keywordSearchWithStoreHintsRestrictsEachCollectionToItsStore() throws Exception
    {
        mockEscaping(INTERNAL_COLLECTION, XWIKI_COLLECTION, INTERNAL_STORE, XWIKI_STORE);
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.keywordSearch(QUERY, mixedStoreHints(), 5, null);

        SolrQuery query = capturedQuery();
        assertTrue(Arrays.asList(query.getFilterQueries()).contains(MIXED_STORE_FILTER_QUERY),
            Arrays.toString(query.getFilterQueries()));
        assertFalse(query.getQuery().contains(STORE_HINT_FIELD), query.getQuery());
    }

    @Test
    void similaritySearchWithStoreHintsRestrictsEachCollectionToItsStoreAsFilterQuery() throws Exception
    {
        when(this.embeddingsUtils.computeEmbeddings(anyList(), any(), any(), any()))
            .thenReturn(List.of(new double[] { 0.1, 0.2 }));
        mockEscaping(INTERNAL_COLLECTION, XWIKI_COLLECTION, INTERNAL_STORE, XWIKI_STORE);
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());
        Map<String, String> embeddingModels = new LinkedHashMap<>();
        embeddingModels.put(INTERNAL_COLLECTION, MODEL);
        embeddingModels.put(XWIKI_COLLECTION, MODEL);

        this.solrConnector.similaritySearch(QUERY, embeddingModels, mixedStoreHints(), 5, null);

        SolrQuery query = capturedQuery();
        // The store restriction must be a filter query (a KNN pre-filter), never part of the knn main query.
        assertTrue(Arrays.asList(query.getFilterQueries()).contains(MIXED_STORE_FILTER_QUERY),
            Arrays.toString(query.getFilterQueries()));
        assertTrue(query.getQuery().startsWith("{!knn"), query.getQuery());
        assertFalse(query.getQuery().contains(STORE_HINT_FIELD), query.getQuery());
    }

    @Test
    void similaritySearchWithStoreHintsSkipsCollectionsWithoutHint() throws Exception
    {
        when(this.embeddingsUtils.computeEmbeddings(anyList(), any(), any(), any()))
            .thenReturn(List.of(new double[] { 0.1, 0.2 }));
        mockEscaping(XWIKI_COLLECTION, XWIKI_STORE);
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());
        Map<String, String> storeHints = new HashMap<>();
        storeHints.put(XWIKI_COLLECTION, XWIKI_STORE);
        storeHints.put("blankHintCol", " ");
        storeHints.put("nullHintCol", null);

        this.solrConnector.similaritySearch(QUERY,
            Map.of(XWIKI_COLLECTION, MODEL, "blankHintCol", MODEL, "nullHintCol", MODEL, "noHintCol", MODEL),
            storeHints, 5, null);

        SolrQuery query = capturedQuery();
        assertTrue(Arrays.asList(query.getFilterQueries())
                .contains("(collection:escaped(xwikiCol) AND storeHint:escaped(xwiki))"),
            Arrays.toString(query.getFilterQueries()));
        assertTrue(Arrays.stream(query.getFilterQueries()).noneMatch(fq -> fq.contains("HintCol")),
            Arrays.toString(query.getFilterQueries()));
    }

    @Test
    void similaritySearchWithStoreHintsSearchesNothingWhenNoCollectionHasAHint() throws Exception
    {
        assertEquals(List.of(),
            this.solrConnector.similaritySearch(QUERY, Map.of("col1", MODEL), Map.of(), 5, null));

        verify(this.client, never()).query(any());
        verify(this.embeddingsUtils, never()).computeEmbeddings(anyList(), any(), any(), any());
    }

    @Test
    void keywordSearchWithStoreHintsSearchesNothingWhenNoCollectionHasAHint() throws Exception
    {
        Map<String, String> storeHints = new HashMap<>();
        storeHints.put("blankHintCol", "");
        storeHints.put("nullHintCol", null);

        // Without any collection there would be no collection filter at all: the search must not run.
        assertEquals(List.of(), this.solrConnector.keywordSearch(QUERY, storeHints, 5, null));
        assertEquals(List.of(), this.solrConnector.keywordSearch(QUERY, Map.of(), 5, null));

        verify(this.client, never()).query(any());
    }

    @Test
    void searchesWithoutStoreHintsAddNoStoreRestriction() throws Exception
    {
        when(this.embeddingsUtils.computeEmbeddings(anyList(), any(), any(), any()))
            .thenReturn(List.of(new double[] { 0.1, 0.2 }));
        mockEscaping("col1");
        when(this.queryResponse.getResults()).thenReturn(new SolrDocumentList());

        this.solrConnector.keywordSearch(QUERY, List.of("col1"), 5, null);
        this.solrConnector.similaritySearch(QUERY, Map.of("col1", MODEL), 5, null);

        ArgumentCaptor<SolrQuery> captor = ArgumentCaptor.forClass(SolrQuery.class);
        verify(this.client, times(2)).query(
            captor.capture(), eq(SolrRequest.METHOD.POST));
        for (SolrQuery query : captor.getAllValues()) {
            assertTrue(Arrays.asList(query.getFilterQueries()).contains("collection:escaped(col1)"),
                Arrays.toString(query.getFilterQueries()));
            assertTrue(Arrays.stream(query.getFilterQueries()).noneMatch(fq -> fq.contains(STORE_HINT_FIELD)),
                Arrays.toString(query.getFilterQueries()));
        }
    }

    private static Map<String, String> mixedStoreHints()
    {
        Map<String, String> storeHints = new LinkedHashMap<>();
        storeHints.put(INTERNAL_COLLECTION, INTERNAL_STORE);
        storeHints.put(XWIKI_COLLECTION, XWIKI_STORE);
        return storeHints;
    }

    @Test
    void clearIndexCoreDeletesOnlyTheChunksOfTheGivenWiki() throws Exception
    {
        mockEscaping("otherwiki");

        this.solrConnector.clearIndexCore("otherwiki");

        // Chunks stored before version 0.4 have no wiki field and are removed as well.
        verify(this.client).deleteByQuery("((" + AiLLMSolrCoreInitializer.FIELD_WIKI + ":escaped(otherwiki)) OR (*:*"
            + " AND -" + AiLLMSolrCoreInitializer.FIELD_WIKI + ":[* TO *]))");
        assertOnlyHardCommit();
    }

    @Test
    @SuppressWarnings("unchecked")
    void storeChunksHardCommitsTheStoredChunks() throws Exception
    {
        Chunk chunk = mock(Chunk.class);
        when(chunk.getId()).thenReturn("chunk-id");
        when(chunk.getContent()).thenReturn("Some content");

        this.solrConnector.storeChunks(List.of(chunk));

        ArgumentCaptor<Collection<SolrInputDocument>> documents = ArgumentCaptor.forClass(Collection.class);
        InOrder inOrder = inOrder(this.client);
        inOrder.verify(this.client).add(documents.capture());
        // The commit comes after the chunks are sent, or it would not cover them.
        inOrder.verify(this.client).commit();
        assertEquals(1, documents.getValue().size());
        SolrInputDocument document = documents.getValue().iterator().next();
        assertEquals("chunk-id", document.getFieldValue("id"));
        assertEquals("Some content", document.getFieldValue(AiLLMSolrCoreInitializer.FIELD_CONTENT));
        assertOnlyHardCommit();
    }

    /**
     * Asserts that the changes were written to disk by a hard commit. A soft commit, or an update sent with a
     * "commit within" delay, would leave them in the transaction log of Solr only, to be replayed at the next start.
     */
    private void assertOnlyHardCommit() throws Exception
    {
        verify(this.client).commit();
        verify(this.client, never()).commit(any(), anyBoolean(), anyBoolean(), anyBoolean());
        verify(this.client, never()).add(ArgumentMatchers.<Collection<SolrInputDocument>>any(), anyInt());
        verify(this.client, never()).deleteByQuery(anyString(), anyInt());
    }

    private void mockEscaping(String... values)
    {
        for (String value : values) {
            when(this.solrUtils.toCompleteFilterQueryString(value)).thenReturn("escaped(" + value + ")");
        }
    }

    private SolrQuery capturedQuery() throws Exception
    {
        ArgumentCaptor<SolrQuery> captor = ArgumentCaptor.forClass(SolrQuery.class);
        verify(this.client).query(captor.capture(), eq(SolrRequest.METHOD.POST));
        return captor.getValue();
    }
}
