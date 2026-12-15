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

import java.util.List;
import java.util.Locale;

import org.xwiki.component.annotation.Role;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.stability.Unstable;

/**
 * This interface manages collections.
 * 
 * @version $Id$
 */
@Role
public interface CollectionManager
{
    /**
     * Creates a new collection.
     *
     * @param id the id of the collection
     * @return the created collection
     */
    Collection createCollection(String id) throws IndexException;
    
    /**
     * Lists all collections of the current wiki. A collection is the page the extension creates for it; a collections
     * object on any other page is not a collection.
     *
     * @return the ids of all collections
     */
    List<String> getCollections() throws IndexException;
    
    /**
     * Gets a collection by name.
     *
     * @param id the id of the collection
     * @return the collection with the given name
     */
    Collection getCollection(String id) throws IndexException;
    
    /**
     * Deletes a collection.
     * @param id the id of the collection
     * @param deleteDocuments if true, also deletes the documents of the collection. This only applies to a document
     *     store that owns its documents: the wiki pages that a collection indexes are never deleted
     */
    void deleteCollection(String id, boolean deleteDocuments) throws IndexException;

    /**
     * @param id the id of the collection
     * @return the document reference of the collection
     */
    DocumentReference getDocumentReference(String id);

    /**
    * @param collection the collection to check access to
    * @return {@code true} if the user has access to query a collection, {@code false} otherwise.
    */
    boolean hasAccess(Collection collection);

    /**
     * Tells whether a given user may query a collection, as {@link #hasAccess(Collection)} does for the current user.
     * The default implementation answers {@code false}, so that an implementation that does not support the check
     * refuses access rather than grants it.
     *
     * @param collection the collection to check access to
     * @param user the user, {@code null} for the guest user
     * @return {@code true} if the user may query the collection, {@code false} otherwise
     * @since 1.0.2
     */
    @Unstable
    default boolean hasAccess(Collection collection, DocumentReference user)
    {
        return false;
    }

    /**
     * Tells whether a given user is a member of one of the query groups of a collection, directly or through another
     * group. Unlike {@link #hasAccess(Collection, DocumentReference)}, a collection that allows guests does not make
     * every user a member. The default implementation answers {@code false}.
     *
     * @param collection the collection
     * @param user the user, {@code null} for the guest user
     * @return {@code true} if the user is a member of one of the query groups of the collection
     * @since 1.0.2
     */
    @Unstable
    default boolean isQueryGroupMember(Collection collection, DocumentReference user)
    {
        return false;
    }

    /**
     * Remove every chunk indexed for the current wiki. The chunks of the other wikis are kept.
     *
     * @throws IndexException when the chunks could not be removed
     */
    void clearIndexCore() throws IndexException;

    /**
     * @param solrQuery the solr query to use for the search
     * @param limit the maximum number of results to return
     * @param includeVector if true, the vector field of the document will be included in the results
     * @return the results of the search within the aillm core
     */
    List<Context> search(String solrQuery, int limit, boolean includeVector) throws IndexException;

    /**
     * @param textQuery the text query
     * @param collections the collections to search in
     * @param limit the maximum number of results to return
     * @return the context chunks matching the query
     */
    List<Context> similaritySearch(String textQuery, List<String> collections, int limit) throws IndexException;

    /**
     * Perform a hybrid semantic similarity and keyword-based search.
     *
     * @param textQuery the text query
     * @param collections the collections to search in
     * @param limitSemanticSimilarity the maximum number of results to return from a semantic similarity search
     * @param limitKeywordSearch the maximum number of results to return for the keyword search
     * @return the context chunks matching the query, ordered as described in
     *     {@link #hybridSearch(String, List, int, int, Locale)}: best first, and not by {@code similarityScore}
     */
    default List<Context> hybridSearch(String textQuery, List<String> collections, int limitSemanticSimilarity,
        int limitKeywordSearch) throws IndexException
    {
        return hybridSearch(textQuery, collections, limitSemanticSimilarity, limitKeywordSearch, null);
    }

    /**
     * Perform a hybrid semantic similarity and keyword-based search, optionally restricted to chunks stored in a
     * given content language.
     *
     * <p>The default implementation ignores the locale and delegates to
     * {@link #similaritySearch(String, List, int)}; implementations that support the locale filter override it.</p>
     *
     * <p>The implementation shipped with this module orders the results by Reciprocal Rank Fusion of the two
     * searches, best first: a result ranks by its positions in the semantic and in the keyword results. The list is
     * NOT ordered by {@code similarityScore}: each result keeps the score given by the search that found it (the
     * semantic score when both found it), and the two searches score on unrelated scales. A blank query returns no
     * result.</p>
     *
     * @param textQuery the text query
     * @param collections the collections to search in
     * @param limitSemanticSimilarity the maximum number of results to return from a semantic similarity search
     * @param limitKeywordSearch the maximum number of results to return for the keyword search
     * @param locale the content language the returned chunks must be indexed under (exact match on the stored
     *     language field), or {@code null} for the version of each document for the locale of the request, see
     *     {@link CollectionManager#hybridSearch(String, List, HybridSearchParameters)}
     * @return the context chunks matching the query, best first, in the order of the fusion of the two searches and
     *     not in the order of their {@code similarityScore}
     * @since 0.10
     */
    @Unstable
    default List<Context> hybridSearch(String textQuery, List<String> collections, int limitSemanticSimilarity,
        int limitKeywordSearch, Locale locale) throws IndexException
    {
        return similaritySearch(textQuery, collections, limitSemanticSimilarity + limitKeywordSearch);
    }

    /**
     * Perform a hybrid semantic similarity and keyword-based search, as
     * {@link #hybridSearch(String, List, int, int, Locale)} with the limits and the content language of the given
     * parameters. Results of the semantic search below the minimum semantic score are left out before the results
     * are merged, so a chunk below it can still be found by the keyword search.
     *
     * <p>When the limits count pages ({@link HybridSearchParameters#limitsCountPages()}), the implementation shipped
     * with this module asks each search for more chunks than its limit, keeps the chunks of its best pages (a page
     * ranks by its best chunk), merges the chunks of both searches as above and returns them ordered by page: the
     * pages are ranked by the same fusion of their positions among the pages of each search, and the chunks of a page
     * follow each other in the order of their own rank.</p>
     *
     * <p>The default implementation supports neither a minimum semantic score nor limits that count pages: without
     * them, it delegates to {@link #hybridSearch(String, List, int, int, Locale)}; implementations that support them
     * override it.</p>
     *
     * <p>Without a content language, the implementation shipped with this module returns, of each document indexed in
     * several languages, only the language version for the locale of the current request, as
     * {@code XWikiDocument#getTranslatedDocument} chooses it: the translation in that locale, otherwise in a more
     * general locale of it ({@code de} for {@code de_AT}), otherwise the default version (see
     * {@link Document#isTranslation()} and {@link Document#getTranslationLocales()}). Chunks indexed before this
     * version of the application are returned in every language until they are indexed again, and so are all versions
     * when the request has no locale.</p>
     *
     * @param textQuery the text query
     * @param collections the collections to search in
     * @param parameters the limits, the content language and the minimum semantic score of the search
     * @return the context chunks matching the query, best first, in the order of the fusion of the two searches and
     *     not in the order of their {@code similarityScore}
     * @throws IndexException if the search fails, or, in the default implementation, if the parameters have a
     *     minimum semantic score or limits that count pages
     * @since 1.0.2
     */
    @Unstable
    default List<Context> hybridSearch(String textQuery, List<String> collections, HybridSearchParameters parameters)
        throws IndexException
    {
        if (parameters.minSemanticScore() > 0) {
            throw new IndexException("This collection manager supports no minimum semantic score.");
        }
        if (parameters.limitsCountPages()) {
            throw new IndexException("This collection manager supports no limits that count pages.");
        }
        return hybridSearch(textQuery, collections, parameters.limitSemanticSimilarity(),
            parameters.limitKeywordSearch(), parameters.locale());
    }

    /**
     * Search for several questions, as {@link #hybridSearch(String, List, HybridSearchParameters)} searches for a
     * text, and merge the results. The texts of all questions are embedded together, the keyword search of each
     * question looks for its words, its exact terms and, with a lower weight, their alternatives, and the results the
     * current user may not view are left out for all questions at once.
     * <p>
     * When the limits count pages, the pages of all questions are ranked by the sum of their scores in the search of
     * each question, and only the best pages are kept, as many as the limits of the semantic and the keyword search
     * together: the most one question can find, so that several questions do not make the results longer. The chunks
     * of these pages are returned ordered by page; the same content found on several of these pages is returned
     * once for each of them (see {@link QuestionsSearchTrace#results()}).
     * <p>
     * The searches are described as {@link HybridSearchTrace}, with their queries, for checking the configuration of
     * a search.
     *
     * @param questions the questions to search for, at least one
     * @param collections the collections to search in
     * @param parameters the limits, the content language and the minimum semantic score of the search of each question
     * @return the searches of the questions, how they were merged, and the chunks found
     * @throws IndexException if a search fails or the text embedded for the semantic search cannot be determined; the
     *     default implementation, which cannot search for questions, always throws it
     * @since 1.0.2
     */
    @Unstable
    default QuestionsSearchTrace searchQuestions(List<SearchQuestion> questions, List<String> collections,
        HybridSearchParameters parameters) throws IndexException
    {
        throw new IndexException("This collection manager cannot search for questions.");
    }

    /**
     * @param collections the collections to filter
     * @return a list of collections that the user has access to
     */
    List<String> filterCollectionbasedOnUserAccess(List<String> collections);
    
}
