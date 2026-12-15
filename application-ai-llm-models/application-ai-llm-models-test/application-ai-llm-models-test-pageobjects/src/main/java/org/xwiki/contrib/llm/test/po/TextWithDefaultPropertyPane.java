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
import org.xwiki.test.ui.po.EditablePropertyPane;

/**
 * A text property that has a default when it is blank, such as the context prompt of the context search settings on
 * the page of a model, edited in place in view mode: the view shows the default of a blank value, and the editor has
 * the default as placeholder and a button to start from the default.
 *
 * @version $Id$
 * @since 1.0.2
 */
public class TextWithDefaultPropertyPane extends EditablePropertyPane<String>
{
    private static final By SHOWN_DEFAULT = By.cssSelector(".llm-default-value pre");

    private static final By START_FROM_DEFAULT = By.cssSelector("button[data-default-for]");

    /**
     * @param property the property of an object of the current page, as the sheet of the page identifies it, e.g.
     *     {@code AI.Code.RAGChatRequestFilterClass[0].contextPrompt}
     */
    public TextWithDefaultPropertyPane(String property)
    {
        super(property);
    }

    /**
     * @return the default shown in view mode in place of a blank value, or {@code null} when the value is shown
     */
    public String getShownDefault()
    {
        List<WebElement> shownDefault = getDriver().findElementsWithoutWaiting(this.viewer, SHOWN_DEFAULT);
        // The text content, as the displayed text loses the whitespace at the end of the default.
        return shownDefault.isEmpty() ? null : shownDefault.get(0).getDomProperty("textContent");
    }

    /**
     * Waits until the default shown in view mode has the style that wraps its long lines between words, which is
     * loaded along with the default.
     *
     * @return this property pane
     */
    public TextWithDefaultPropertyPane waitUntilShownDefaultIsWrapped()
    {
        WebElement shownDefault = getDriver().findElementWithoutWaiting(this.viewer, SHOWN_DEFAULT);
        getDriver().waitUntilCondition(driver -> "pre-wrap".equals(shownDefault.getCssValue("white-space"))
            && "normal".equals(shownDefault.getCssValue("word-break")));
        return this;
    }

    /**
     * @return the text shown in the field while the property is being edited and the field is empty
     */
    public String getPlaceholder()
    {
        WebElement field = getDriver().findElementWithoutWaiting(this.editor, By.tagName("textarea"));
        return field.getDomAttribute("placeholder");
    }

    /**
     * @return {@code true} if the button "Start from the default" can be used, i.e. while the property is being edited
     *     and its value is blank
     */
    public boolean canStartFromTheDefault()
    {
        return getDriver().findElementWithoutWaiting(this.editor, START_FROM_DEFAULT).isEnabled();
    }

    /**
     * Clicks the button "Start from the default" while the property is being edited, which copies the default into the
     * blank field.
     *
     * @return this property pane
     */
    public TextWithDefaultPropertyPane startFromTheDefault()
    {
        getDriver().findElementWithoutWaiting(this.editor, START_FROM_DEFAULT).click();
        return this;
    }
}
