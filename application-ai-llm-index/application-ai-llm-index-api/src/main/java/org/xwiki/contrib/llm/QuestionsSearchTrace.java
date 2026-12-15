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

import org.xwiki.contrib.llm.HybridSearchTrace.LeftOut;
import org.xwiki.contrib.llm.openai.Context;
import org.xwiki.stability.Unstable;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * The search for several questions in collections, see
 * {@link CollectionManager#searchQuestions(List, List, HybridSearchParameters)}: the hybrid search of each question
 * and how their results were merged.
 *
 * @param searches the hybrid search of each question, in the order of the questions
 * @param pages when the limits count pages, the pages of the searches of all questions, best first, ranked by the sum
 *     of their scores in the searches of the questions; {@code null} otherwise
 * @param results the chunks found: when the limits count pages, the chunks of the pages that are not left out,
 *     ordered by page and then by the sum of the scores of their content in the searches of the questions; the same
 *     content found on several of these pages is included once for each of them. Otherwise ordered by that sum
 *     only; the same content found several times is included once, as the instance met first.
 * @version $Id$
 * @since 1.0.2
 */
@Unstable
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record QuestionsSearchTrace(List<HybridSearchTrace> searches, List<MergedPage> pages, List<Context> results)
{
    /**
     * A page of the searches of all questions.
     *
     * @param collectionId the collection of the page
     * @param documentId the identifier of the page in the collection
     * @param url the URL of the page
     * @param score the sum of the scores of the page in the searches of the questions, which orders the pages; as the
     *     score of a page in the search of a question is a reciprocal rank fusion of its ranks in the semantic and the
     *     keyword search, this is the reciprocal rank fusion of its ranks in all these searches
     * @param scores the score of the page in the search of each question, in the order of the questions, {@code null}
     *     where the search of a question did not find it
     * @param leftOut {@link LeftOut#PAGE_LIMIT} when the page is not among the best pages, as many as the limits of
     *     the semantic and the keyword search together, so that several questions do not find more pages than one;
     *     {@code null} otherwise
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record MergedPage(String collectionId, String documentId, String url, double score, List<Double> scores,
        LeftOut leftOut)
    {
    }
}
