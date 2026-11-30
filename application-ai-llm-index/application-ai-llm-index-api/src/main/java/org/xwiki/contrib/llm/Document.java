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

import org.apache.commons.lang3.StringUtils;
import org.xwiki.component.annotation.Role;
import org.xwiki.model.reference.LocalDocumentReference;
import org.xwiki.rendering.block.RawBlock;
import org.xwiki.rendering.block.XDOM;
import org.xwiki.rendering.syntax.Syntax;
import org.xwiki.stability.Unstable;

import com.xpn.xwiki.doc.XWikiDocument;

/**
 * Represents a document within the WAISE collection in the AI-LLM indexing system.
 *
 * @version $Id$
 */
@Role
public interface Document 
{

    /**
     * The name of the XClass that represents a document.
     */
    String XCLASS_NAME = "DocumentsClass";
    /**
     * The space of the XClass that represents a document.
     */
    String XCLASS_SPACE_STRING = "AI.Documents.Code";

    /**
     * Document reference of the XClass that represents a document.
     */
    LocalDocumentReference XCLASS_REFERENCE = new LocalDocumentReference(List.of("AI", "Documents", "Code"),
        XCLASS_NAME);

    /**
     * Get the XWikiDocument that represents the document.
     *
     * @return the XWiki document behind this document, or {@code null} when the caller has no programming right
     * @throws IndexException if the XWiki document cannot be provided
     * @throws UnsupportedOperationException when the document store does not expose a wiki page
     */
    XWikiDocument getXWikiDocument() throws IndexException;

    /**
     * Retrieves the unique identifier of the document.
     *
     * @return the document's ID
     */
    String getID();

    /**
     * Retrieves the title of the document.
     *
     * @return the document's title
     */
    String getTitle();

    /**
     * Retrieves the language of the document.
     *
     * @return the document's language
     */
    String getLanguage();

    /**
     * Tells whether this document is a translation of another document of the store, rather than its default
     * version. Together with {@link #getTranslationLocales()}, it lets a search return, of a document that exists in
     * several languages, only the version for the locale of the request, see
     * {@link CollectionManager#hybridSearch(String, List, HybridSearchParameters)}.
     *
     * @return {@code true} for a translation, {@code false} for the default version or a document without
     *     translations
     * @since 1.0.2
     */
    @Unstable
    default boolean isTranslation()
    {
        return false;
    }

    /**
     * Retrieves the locales of the translations of the document this is a language version of; all its versions
     * have the same translation locales.
     *
     * @return the locales of the translations, empty when the document has none
     * @throws IndexException if the translations cannot be determined
     * @since 1.0.2
     */
    @Unstable
    default List<Locale> getTranslationLocales() throws IndexException
    {
        return List.of();
    }

    /**
     * Retrieves the URL of the document.
     * 
     * @return the document's URL
     */
    String getURL();

    /**
     * Retrieves the collection of the document.
     *
     * @return the document's collection
     */
    String getCollection();

    /**
     * Retrieves the mimetype of the document.
     *
     * @return the document's mimetype
     */
    String getMimetype();

    /**
     * Retrieves the content of the document.
     *
     * @return the document's content
     */
    String getContent();

    /**
     * Retrieves the breadcrumb of the document: where it is, outermost first, ending with its own title. The default
     * is the title alone, or nothing when the title is blank. The breadcrumb can become part of the indexed text, which
     * everybody who may see the document gets: it must not reveal anything about other documents that these readers
     * may not see, e.g. the titles of parent pages. It is called with the wiki of the collection as context wiki.
     *
     * @return the breadcrumb of the document
     * @since 1.0.2
     */
    @Unstable
    default List<String> getBreadcrumb()
    {
        String title = getTitle();
        return StringUtils.isBlank(title) ? List.of() : List.of(title);
    }

    /**
     * Retrieves the body of the document that is indexed, without its title, as a syntax-neutral block tree in which
     * macros are already replaced by their content or removed. The default is the content of the document as plain
     * text.
     *
     * @return the indexed body of the document
     * @since 1.0.2
     */
    @Unstable
    default XDOM getIndexableXDOM()
    {
        return new XDOM(List.of(new RawBlock(StringUtils.defaultString(getContent()), Syntax.PLAIN_1_0)));
    }

    /**
     * Sets the id of the document.
     *
     * @param id The new id
     */
    void setID(String id) throws IndexException;

    /**
     * Sets the title of the document.
     *
     * @param title The new title
     */
    void setTitle(String title) throws IndexException;

    /**
     * Sets the language of the document.
     *
     * @param lang The new language
     */
    void setLanguage(String lang) throws IndexException;

    /**
     * Sets the URL of the document.
     *
     * @param url The new URL
     */
    void setURL(String url) throws IndexException;

    /**
     * Sets the collection of the document.
     *
     * @param collection The name of the new collection
     */
    void setCollection(String collection) throws IndexException;

    /**
     * Sets the mimetype of the document.
     *
     * @param mimetype The new mimetype
     */
    void setMimetype(String mimetype) throws IndexException;

    /**
     * Sets the content of the document.
     * 
     * @param content The new content
     */
    void setContent(String content) throws IndexException;

    /**
     * Process the document and chunk it into smaller pieces.
     *
     * @deprecated since 0.6, use {@link ChunkingUtils#chunkDocument} instead.
     * @return a list of chunks of the document
     */
    @Deprecated(since = "0.6")
    List<Chunk> chunkDocument();

}
