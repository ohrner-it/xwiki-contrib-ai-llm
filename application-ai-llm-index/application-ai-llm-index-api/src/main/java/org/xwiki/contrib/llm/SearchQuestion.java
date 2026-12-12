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

import org.apache.commons.lang3.StringUtils;
import org.xwiki.stability.Unstable;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * A question to search for in collections, see
 * {@link CollectionManager#searchQuestions(List, List, HybridSearchParameters)}: the semantic search embeds its text,
 * the keyword search looks for the words of its text, its exact terms, and, with a lower weight, the alternatives of
 * these terms.
 *
 * @param text the text of the question, not blank
 * @param terms the exact terms the question needs, e.g. identifiers or product names, each searched as it is written
 * @param alternatives other spellings or names of the terms that the documents may use
 * @version $Id$
 * @since 1.0.2
 */
@Unstable
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record SearchQuestion(String text, List<String> terms, List<String> alternatives)
{
    /**
     * @param text the text of the question, not blank
     * @param terms the exact terms of the question, {@code null} for none
     * @param alternatives the alternatives of the terms, {@code null} for none
     * @throws IllegalArgumentException if the text is blank
     */
    public SearchQuestion
    {
        if (StringUtils.isBlank(text)) {
            throw new IllegalArgumentException("The text of a search question must not be blank.");
        }
        terms = terms == null ? List.of() : List.copyOf(terms);
        alternatives = alternatives == null ? List.of() : List.copyOf(alternatives);
    }

    /**
     * @param text the text to search for, not blank
     * @return a question with the given text, without exact terms or alternatives
     */
    public static SearchQuestion of(String text)
    {
        return new SearchQuestion(text, List.of(), List.of());
    }
}
