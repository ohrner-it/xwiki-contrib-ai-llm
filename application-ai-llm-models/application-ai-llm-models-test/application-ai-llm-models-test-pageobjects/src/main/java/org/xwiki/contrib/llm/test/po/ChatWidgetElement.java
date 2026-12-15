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
 * The chat widget that the LLM application adds to every page when it is enabled: a button opening a chat panel
 * with a model selector, a message input and the conversation.
 *
 * @version $Id$
 * @since 1.0.2
 */
public class ChatWidgetElement extends BaseElement
{
    private static final By TOGGLE_BUTTON = By.id("toggle-chat-button");

    // The script element loading the widget has the same id as the panel it creates.
    private static final By WIDGET = By.cssSelector("div#chat-widget");

    private static final By MODEL_SELECT = By.id("model-select");

    private static final By MESSAGE_FIELD = By.id("chat-input");

    private static final By SEND_BUTTON = By.id("send-button");

    private static final By ANSWER = By.cssSelector("#chat-history .assistant .message-text");

    private static final By ERROR = By.cssSelector("#chat-history .error-message");

    private static final By QUESTION = By.cssSelector("#chat-history .user-message .message-content");

    private static final By NOTICE = By.cssSelector("#chat-history .notice-message");

    // The live region announcing the notices to assistive technologies, which is not visible.
    private static final By STATUS_MESSAGE = By.cssSelector("div#chat-widget [role='status']");

    /**
     * Opens the chat panel, once the widget has loaded the models the current user may chat with: it requests them
     * when the page loads, and the page is ready once no request is pending.
     *
     * @return this widget
     */
    public ChatWidgetElement open()
    {
        waitUntilPageIsReady();
        getDriver().findElement(TOGGLE_BUTTON).click();
        getDriver().waitUntilElementIsVisible(WIDGET);
        return this;
    }

    /**
     * @return whether the keyboard focus is in the message field, so that what the user types goes there
     */
    public boolean isMessageFieldFocused()
    {
        return getDriver().findElement(MESSAGE_FIELD).equals(getDriver().switchTo().activeElement());
    }

    /**
     * Starts a new conversation: the widget forgets the messages of the current one, also those it keeps from earlier
     * visits.
     *
     * @return this widget
     */
    public ChatWidgetElement startNewConversation()
    {
        getDriver().findElement(By.id("new-conv")).click();
        getDriver().waitUntilCondition(driver -> getQuestions().isEmpty());
        return this;
    }

    /**
     * @return the names of the models the user may choose, in the order shown
     */
    public List<String> getModels()
    {
        return getModelSelect().getOptions().stream().map(WebElement::getText).toList();
    }

    /**
     * @param modelName the name of the model to chat with, as shown in the model selector
     * @return this widget
     */
    public ChatWidgetElement selectModel(String modelName)
    {
        getModelSelect().selectByVisibleText(modelName);
        return this;
    }

    /**
     * @param stream whether the answer is requested as a stream, shown while it arrives
     * @return this widget
     */
    public ChatWidgetElement setStream(boolean stream)
    {
        WebElement checkbox = getDriver().findElement(By.id("stream-checkbox"));
        if (checkbox.isSelected() != stream) {
            checkbox.click();
        }
        return this;
    }

    /**
     * Sends a message and waits until the answer or an error is complete.
     *
     * @param message the message to send
     * @return this widget
     */
    public ChatWidgetElement send(String message)
    {
        int answers = getDriver().findElementsWithoutWaiting(ANSWER).size();
        getDriver().findElement(MESSAGE_FIELD).sendKeys(message);
        getDriver().findElement(SEND_BUTTON).click();
        // The send button is disabled while the request runs; a new answer element appears when it starts.
        getDriver().waitUntilCondition(driver -> getDriver().findElementsWithoutWaiting(ANSWER).size() > answers
            && getDriver().findElementWithoutWaiting(SEND_BUTTON).isEnabled());
        return this;
    }

    /**
     * @return the text of the last answer shown in the conversation, or an empty string when there is none
     */
    public String getLastAnswer()
    {
        List<WebElement> answers = getDriver().findElementsWithoutWaiting(ANSWER);
        return answers.isEmpty() ? "" : answers.get(answers.size() - 1).getText();
    }

    /**
     * Expands the sources of the last answer, when they are collapsed, and reads them.
     *
     * @return the links to the sources of the last answer, or an empty list when it has none
     */
    public List<String> getLastAnswerSources()
    {
        List<WebElement> bubbles = getDriver().findElementsWithoutWaiting(By.cssSelector("#chat-history .sources-bubble"));
        if (bubbles.isEmpty()) {
            return List.of();
        }
        WebElement bubble = bubbles.get(bubbles.size() - 1);
        WebElement content = getDriver().findElementWithoutWaiting(bubble, By.className("sources-content"));
        if (!content.isDisplayed()) {
            getDriver().findElementWithoutWaiting(bubble, By.className("sources-header")).click();
            getDriver().waitUntilCondition(driver -> content.isDisplayed());
        }
        return getDriver().findElementsWithoutWaiting(content, By.tagName("a")).stream().map(WebElement::getText)
            .toList();
    }

    /**
     * @return the messages the user sent, as shown in the conversation
     */
    public List<String> getQuestions()
    {
        return getDriver().findElementsWithoutWaiting(QUESTION).stream().map(WebElement::getText).toList();
    }

    /**
     * @return the notices about the conversation shown in it, such as the one saying that earlier messages are no
     *     longer sent to the model
     */
    public List<String> getNotices()
    {
        return getDriver().findElementsWithoutWaiting(NOTICE).stream().map(WebElement::getText).toList();
    }

    /**
     * @return the status message of the widget, which assistive technologies announce when it changes: the last
     *     notice about the conversation, or an empty string
     */
    public String getStatusMessage()
    {
        // The status message is not visible, so its text is not available as visible text.
        return getDriver().findElementWithoutWaiting(STATUS_MESSAGE).getDomProperty("textContent");
    }

    /**
     * @return the error messages shown in the conversation
     */
    public List<String> getErrors()
    {
        return getDriver().findElementsWithoutWaiting(ERROR).stream().map(WebElement::getText).toList();
    }

    private Select getModelSelect()
    {
        return new Select(getDriver().findElementWithoutWaiting(MODEL_SELECT));
    }
}
