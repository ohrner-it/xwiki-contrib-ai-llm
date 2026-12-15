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
package org.xwiki.contrib.llm.mcp.test.po;

import org.openqa.selenium.By;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.WebElement;
import org.xwiki.administration.test.po.AdministrationSectionPage;
import org.xwiki.test.ui.po.SuggestInputElement;
import org.xwiki.tree.test.po.TreeElement;

/**
 * The "MCP Server" section of the wiki administration, where the MCP endpoint of the wiki is configured.
 *
 * @version $Id$
 * @since 1.0.2
 */
public class MCPAdministrationSectionPage extends AdministrationSectionPage
{
    private static final String SECTION_ID = "MCP Server";

    private static final String FIELD_PREFIX = "AI.MCP.Code.MCPServerConfigClass_0_";

    /**
     * Creates the page object of the section shown in the browser.
     */
    public MCPAdministrationSectionPage()
    {
        super(SECTION_ID);
    }

    /**
     * Opens the section of the current wiki.
     *
     * @return the page object of the section
     */
    public static MCPAdministrationSectionPage gotoPage()
    {
        getUtil().gotoPage(getURL(SECTION_ID));
        return new MCPAdministrationSectionPage();
    }

    /**
     * @param toolId the id of an MCP tool, as listed in the tool tree
     * @return whether the tool is ticked
     */
    public boolean isToolEnabled(String toolId)
    {
        return getToolCheckbox(toolId).isSelected();
    }

    /**
     * Ticks or unticks a tool in the tool tree; {@link #clickSave()} saves the choice.
     *
     * @param toolId the id of an MCP tool, as listed in the tool tree
     * @param enabled whether the endpoint exposes the tool
     * @return this page
     */
    public MCPAdministrationSectionPage setToolEnabled(String toolId, boolean enabled)
    {
        WebElement checkbox = getToolCheckbox(toolId);
        if (checkbox.isSelected() != enabled) {
            checkbox.click();
        }
        return this;
    }

    /**
     * Ticks or unticks "Refuse administrators"; {@link #clickSave()} saves the choice.
     *
     * @param refuse whether the users with administration right may not use the MCP server
     * @return this page
     */
    public MCPAdministrationSectionPage setRefuseAdministrators(boolean refuse)
    {
        WebElement checkbox = getDriver().findElement(By.id(FIELD_PREFIX + "refuseAdmins"));
        if (checkbox.isSelected() != refuse) {
            checkbox.click();
        }
        return this;
    }

    /**
     * Adds a group to "Allowed groups" through its picker; {@link #clickSave()} saves the choice.
     *
     * @param groupReference the local reference of the group, e.g. {@code XWiki.PilotGroup}
     * @return this page
     */
    public MCPAdministrationSectionPage addAllowedGroup(String groupReference)
    {
        addGroup("allowedGroups", groupReference);
        return this;
    }

    /**
     * Adds a group to "Refused groups" through its picker; {@link #clickSave()} saves the choice.
     *
     * @param groupReference the local reference of the group, e.g. {@code XWiki.ProjectGroup}
     * @return this page
     */
    public MCPAdministrationSectionPage addRefusedGroup(String groupReference)
    {
        addGroup("refusedGroups", groupReference);
        return this;
    }

    /**
     * Opens the additional filters and returns the tree in which spaces and documents are chosen for the space
     * filter.
     *
     * @return the tree of the space and document picker, once it is loaded
     */
    public TreeElement getSpacePicker()
    {
        WebElement filters = getDriver().findElement(By.className("mcp-additional-filters"));
        if (filters.getDomAttribute("open") == null) {
            filters.findElement(By.tagName("summary")).click();
        }
        return new TreeElement(getDriver().findElement(By.id("mcp-space-picker-tree"))).waitForIt();
    }

    /**
     * @return the hint above the tree of the space picker, telling how hidden pages are shown; call
     *     {@link #getSpacePicker()} first, which opens the section holding it
     */
    public String getSpacePickerHiddenPagesHint()
    {
        return getDriver().findElement(By.className("mcp-hidden-pages-hint")).getText();
    }

    /**
     * Types the name of the group into the picker and selects the group once it is suggested: the picker shows the
     * typed text as a choice of its own before the matching groups arrive.
     */
    private void addGroup(String property, String groupReference)
    {
        SuggestInputElement picker =
            new SuggestInputElement(getDriver().findElement(By.id(FIELD_PREFIX + property)));
        picker.sendKeys(groupReference.substring(groupReference.lastIndexOf('.') + 1));
        getDriver().waitUntilCondition(driver -> {
            try {
                return picker.getSuggestions().stream()
                    .anyMatch(suggestion -> groupReference.equals(suggestion.getValue()));
            } catch (StaleElementReferenceException e) {
                // The suggestions were replaced while being read.
                return false;
            }
        });
        picker.selectByValue(groupReference);
    }

    private WebElement getToolCheckbox(String toolId)
    {
        return getDriver().findElement(By.cssSelector("#mcp-server-config input.mcp-tool[value='" + toolId + "']"));
    }
}
