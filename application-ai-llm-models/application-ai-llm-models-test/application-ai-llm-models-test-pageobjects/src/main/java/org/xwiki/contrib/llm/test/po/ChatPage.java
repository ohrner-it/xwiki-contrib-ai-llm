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
import org.openqa.selenium.support.ui.Select;
import org.xwiki.test.ui.po.BaseElement;

/**
 * The chat page of the LLM application ({@code AI.WebHome}): a model selector, a message input and the conversation.
 *
 * @version $Id$
 * @since 1.0.2
 */
public class ChatPage extends BaseElement
{
    private static final By MODEL_MENU = By.id("model-menu");

    private static final By INPUT = By.id("txt-input");

    private static final By SUBMIT_BUTTON = By.id("subButton");

    private static final By CONVERSATION = By.id("chatContent");

    private static final By ANSWER = By.cssSelector("#chatContent .assistant-message .message-content");

    private static final By QUESTION = By.cssSelector("#chatContent .user-message [id^='user-content-']");

    private static final By TRACE_PANEL = By.cssSelector("#chatContent details.llm-rag-trace-chat");

    /**
     * Opens the chat page as the current user and waits until it has loaded the models the user may chat with.
     *
     * @return the chat page
     */
    public static ChatPage gotoPage()
    {
        getUtil().gotoPage("AI", "WebHome");
        ChatPage chatPage = new ChatPage();
        chatPage.waitUntilReady();
        return chatPage;
    }

    // The page lists the models, reports their loading in the conversation, then empties it and enables the form.
    private void waitUntilReady()
    {
        getDriver().waitUntilCondition(driver -> !getModelMenu().getOptions().isEmpty()
            && getDriver().findElementWithoutWaiting(CONVERSATION).findElements(By.xpath("*")).isEmpty()
            && getDriver().findElementWithoutWaiting(SUBMIT_BUTTON).isEnabled());
    }

    /**
     * @param modelName the name of the model to chat with, as shown in the model selector
     * @return this page
     */
    public ChatPage selectModel(String modelName)
    {
        getModelMenu().selectByVisibleText(modelName);
        return this;
    }

    /**
     * Sends a message and waits until the answer is complete.
     *
     * @param message the message to send
     * @return this page
     */
    public ChatPage send(String message)
    {
        int answers = getDriver().findElementsWithoutWaiting(ANSWER).size();
        WebElement input = getDriver().findElement(INPUT);
        input.clear();
        input.sendKeys(message);
        getDriver().findElement(SUBMIT_BUTTON).click();
        // The submit button is disabled while the request runs; a new answer element appears when it starts.
        getDriver().waitUntilCondition(driver -> getDriver().findElementsWithoutWaiting(ANSWER).size() > answers
            && getDriver().findElementWithoutWaiting(SUBMIT_BUTTON).isEnabled());
        return this;
    }

    /**
     * @return the messages the user sent, as shown in the conversation
     */
    public List<String> getQuestions()
    {
        return getDriver().findElementsWithoutWaiting(QUESTION).stream().map(WebElement::getText).toList();
    }

    /**
     * Opens the trace of the search for the last answer, which the chat shows to administrators of the models for
     * answers of a model with a context search, and waits until it is shown. All answers of the conversation must be
     * answers of such a model.
     *
     * @return what the trace says about each page whose chunks were left out because the conversation already contains
     *     them, in the order shown
     */
    public List<String> getLastAnswerTraceNotices()
    {
        // Each answer of a model with a context search gets a panel when it is complete.
        getDriver().waitUntilCondition(driver -> getDriver().findElementsWithoutWaiting(TRACE_PANEL).size()
            == getDriver().findElementsWithoutWaiting(ANSWER).size());
        List<WebElement> panels = getDriver().findElementsWithoutWaiting(TRACE_PANEL);
        WebElement panel = panels.get(panels.size() - 1);
        getDriver().findElementWithoutWaiting(panel, By.tagName("summary")).click();
        getDriver().waitUntilCondition(
            driver -> !getDriver().findElementsWithoutWaiting(panel, By.className("llm-rag-trace")).isEmpty());
        // The text content, as the text of an element in a closed step is not displayed.
        return getDriver().findElementsWithoutWaiting(panel, By.className("llm-rag-trace-in-conversation")).stream()
            .map(notice -> notice.getAttribute("textContent")).toList();
    }

    private Select getModelMenu()
    {
        return new Select(getDriver().findElementWithoutWaiting(MODEL_MENU));
    }
}
