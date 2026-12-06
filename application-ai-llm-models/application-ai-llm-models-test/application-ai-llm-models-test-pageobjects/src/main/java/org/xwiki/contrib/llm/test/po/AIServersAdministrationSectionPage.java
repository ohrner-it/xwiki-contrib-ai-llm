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

import org.openqa.selenium.By;
import org.openqa.selenium.WebElement;
import org.xwiki.administration.test.po.AdministrationSectionPage;

/**
 * The "AI LLM Application" section of the wiki administration, where the AI servers are configured.
 *
 * @version $Id$
 * @since 1.0.2
 */
public class AIServersAdministrationSectionPage extends AdministrationSectionPage
{
    /**
     * The notification telling the outcome of the test of a server.
     *
     * @param success whether the notification tells a success, rather than a failure
     * @param text the text of the notification, which starts with the name of the server
     * @version $Id$
     */
    public record TestOutcome(boolean success, String text)
    {
    }

    private static final String DONE = "xnotification-done";

    private static final String SECTION_ID = "AI LLM Application";

    /**
     * Creates the page object of the section shown in the browser.
     */
    public AIServersAdministrationSectionPage()
    {
        super(SECTION_ID);
    }

    /**
     * Opens the section of the current wiki.
     *
     * @return the page object of the section
     */
    public static AIServersAdministrationSectionPage gotoPage()
    {
        getUtil().gotoPage(getURL(SECTION_ID));
        return new AIServersAdministrationSectionPage();
    }

    /**
     * Tests the saved configuration of a server with its Test button and waits for the outcome.
     *
     * @param serverName the name of the server
     * @return the notification telling the outcome
     */
    public TestOutcome testServer(String serverName)
    {
        getDriver().findElement(By.xpath("//tr[.//input[contains(@id, '_Name') and @value='" + serverName
            + "']]//button[contains(@class, 'llm-server-test')]")).click();
        // The notification of the test in progress is replaced by the one of its outcome.
        WebElement notification = getDriver().findElement(By.xpath("//div[contains(@class, '" + DONE + "') or "
            + "contains(@class, 'xnotification-error')][starts-with(normalize-space(.), '" + serverName + ":')]"));
        return new TestOutcome(notification.getAttribute("class").contains(DONE), notification.getText());
    }
}
