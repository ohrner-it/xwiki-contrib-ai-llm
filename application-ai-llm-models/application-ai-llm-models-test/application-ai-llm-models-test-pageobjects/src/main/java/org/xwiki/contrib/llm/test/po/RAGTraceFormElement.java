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
package org.xwiki.contrib.llm.test.po;

import java.util.List;

import org.openqa.selenium.By;
import org.openqa.selenium.WebElement;
import org.xwiki.test.ui.po.BaseElement;

/**
 * The form "Test the search" on the page of a model with a context configuration: it traces the search of the model
 * for a question and shows its steps.
 *
 * @version $Id$
 * @since 1.0.2
 */
public class RAGTraceFormElement extends BaseElement
{
    private static final By FORM = By.cssSelector("form.llm-rag-trace-form");

    private static final By TRACE = By.cssSelector(".llm-rag-trace-output .llm-rag-trace");

    private static final By SIMILARITY_SEARCH =
        By.cssSelector(".llm-rag-trace-output details.llm-rag-trace-semantic");

    /**
     * Fills in the limit of the similarity search, which replaces the one of the model in the following searches.
     *
     * @param limit the number of pages, or of chunks when the limits of the model count chunks
     * @return this form
     */
    public RAGTraceFormElement setSimilarityLimit(int limit)
    {
        WebElement form = getDriver().findElement(FORM);
        WebElement field = getDriver().findElementWithoutWaiting(form, By.name("limitSemanticResults"));
        field.clear();
        field.sendKeys(String.valueOf(limit));
        return this;
    }

    /**
     * Searches a question as the chat would, and waits until the trace is shown.
     *
     * @param question the question to search
     * @return this form
     */
    public RAGTraceFormElement search(String question)
    {
        waitUntilPageIsReady();
        WebElement form = getDriver().findElement(FORM);
        getDriver().findElementWithoutWaiting(form, By.name("question")).sendKeys(question);
        getDriver().findElementWithoutWaiting(form, By.cssSelector("button[type=submit]")).click();
        getDriver().waitUntilElementIsVisible(TRACE);
        return this;
    }

    /**
     * Switches the rewriting of the question for the next search on or off.
     *
     * @param rewrite whether the model rewrites the question for the search
     * @return this form
     */
    public RAGTraceFormElement setRewriteQuestions(boolean rewrite)
    {
        waitUntilPageIsReady();
        WebElement checkbox = getDriver().findElement(FORM).findElement(By.name("rewriteQuestions"));
        if (checkbox.isSelected() != rewrite) {
            checkbox.click();
        }
        return this;
    }

    /**
     * @return {@code true} if the rewriting instruction can be changed, which it can while the rewriting is on
     */
    public boolean isRewritingInstructionEnabled()
    {
        return getDriver().findElement(FORM).findElement(By.name("rewritingInstruction")).isEnabled();
    }

    /**
     * Replaces the rewriting instruction for the next search.
     *
     * @param instruction the instruction; empty for the default one
     * @return this form
     */
    public RAGTraceFormElement setRewritingInstruction(String instruction)
    {
        waitUntilPageIsReady();
        WebElement field = getDriver().findElement(FORM).findElement(By.name("rewritingInstruction"));
        field.clear();
        field.sendKeys(instruction);
        return this;
    }

    /**
     * @return the questions the model wrote for the search, as the trace lists them in its step of the rewriting,
     *     which is closed; none without rewriting
     */
    public List<String> getRewrittenQuestions()
    {
        // The text content, as the text of an element in a closed step is not displayed.
        return getDriver()
            .findElementsWithoutWaiting(By.cssSelector(".llm-rag-trace-output .llm-rag-trace-questions > li > div"))
            .stream().filter(text -> !text.getAttribute("class").contains("xHint"))
            .map(text -> text.getAttribute("textContent")).toList();
    }

    /**
     * @return what became of each passage of the search results, in the order shown: used, cut or left out, as the
     *     trace words it
     */
    public List<String> getPassageUses()
    {
        return getDriver().findElementsWithoutWaiting(By.cssSelector(".llm-rag-trace-output .llm-rag-trace-use"))
            .stream().map(WebElement::getText).toList();
    }

    /**
     * @return the chunks of each passage of the search results, in the order shown, as the trace words them
     */
    public List<String> getPassageChunks()
    {
        return getDriver()
            .findElementsWithoutWaiting(By.cssSelector(".llm-rag-trace-output .llm-rag-trace-passage-chunks"))
            .stream().map(WebElement::getText).toList();
    }

    /**
     * @return the summary of the step "Search results", as the trace words it
     */
    public String getSearchResultsSummary()
    {
        return getDriver().findElementWithoutWaiting(By.cssSelector(
            ".llm-rag-trace-output .llm-rag-trace-search-results .llm-rag-trace-step-summary")).getText();
    }

    /**
     * Opens the step of the similarity search, unless it is open, and reads the position of each hit in its page.
     *
     * @return the position in its page of each hit of the similarity search, in the order shown, as the trace words
     *     it
     */
    public List<String> getSimilarityHitChunks()
    {
        return getSimilarityHitTexts(By.className("llm-rag-trace-chunk-number"));
    }

    /**
     * Opens the step of the similarity search, unless it is open, and reads the rank of each hit.
     *
     * @return the rank of each hit of the similarity search, in the order shown, empty for a hit without rank
     */
    public List<String> getSimilarityHitRanks()
    {
        return getSimilarityHitTexts(By.cssSelector("td.llm-rag-trace-rank"));
    }

    private List<String> getSimilarityHitTexts(By selector)
    {
        WebElement similaritySearch = getDriver().findElementWithoutWaiting(SIMILARITY_SEARCH);
        if (similaritySearch.getAttribute("open") == null) {
            getDriver().findElementWithoutWaiting(similaritySearch, By.tagName("summary")).click();
        }
        return getDriver().findElementsWithoutWaiting(similaritySearch, selector).stream().map(WebElement::getText)
            .toList();
    }
}
