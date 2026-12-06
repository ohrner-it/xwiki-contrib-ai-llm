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
package org.xwiki.contrib.llm.mcp.internal.delegation;

import java.util.Optional;
import java.util.Set;

import javax.inject.Inject;
import javax.inject.Singleton;

import org.xwiki.component.annotation.Component;
import org.xwiki.contrib.llm.mcp.internal.delegation.DelegationConfiguration.RenderingMode;

/**
 * The limits of delegated requests on what the tools return beyond the rights check: rendering, earlier revisions
 * and the classes of objects. Outside a delegated request every method answers as if there were no limit, so a
 * tool can ask unconditionally.
 *
 * <p>The object tools reach only the classes listed in the delegation configuration
 * ({@link DelegationConfiguration#getReadableClasses()}, {@link DelegationConfiguration#getWritableClasses()}),
 * and never the classes of {@link #DENIED_CLASSES}, whatever the configuration lists: they hold rights, accounts,
 * credentials or configuration, or code that runs with its author's rights.</p>
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component(roles = DelegationToolRules.class)
@Singleton
public class DelegationToolRules
{
    /**
     * The classes no delegated request reaches, by wiki-local reference.
     */
    public static final Set<String> DENIED_CLASSES = Set.of(
        // Rights, accounts and configuration.
        "XWiki.XWikiRights", "XWiki.XWikiGlobalRights", "XWiki.XWikiUsers", "XWiki.XWikiGroups",
        "XWiki.XWikiPreferences", "XWiki.XWikiServerClass", "XWiki.RequiredRightClass", "XWiki.ConfigurableClass",
        "XWiki.RedirectClass", "XWiki.XWikiSkins", "XWiki.XWikiSkinFileOverrideClass",
        // Credentials: clients, consents and tokens of the OpenID Connect provider and authenticator, the mail
        // server, the AI servers (API keys); and the configuration of the MCP server.
        "XWiki.OIDC.ConsentClass", "XWiki.OIDC.Provider.ClientClass", "XWiki.OIDC.ClientConfigurationClass",
        "XWiki.OIDC.ClientsConfigurationClass", "XWiki.OIDC.UserClass", "XWiki.OAuth2.TokenClass",
        "Mail.SendMailConfigClass", "Mail.GeneralMailConfigClass", "AI.Code.AIConfigClass",
        "AI.MCP.Code.MCPServerConfigClass",
        // Code that runs with its author's rights.
        "XWiki.JavaScriptExtension", "XWiki.StyleSheetExtension", "XWiki.UIExtensionClass", "XWiki.WikiMacroClass",
        "XWiki.WikiMacroParameterClass", "XWiki.ComponentClass", "XWiki.ComponentMethodClass",
        "XWiki.ComponentInterfaceClass", "XWiki.ComponentDependencyClass", "XWiki.SchedulerJobClass",
        "XWiki.TranslationDocumentClass", "XWiki.EditorClass", "XWiki.GadgetClass", "XWiki.PDFClass",
        "Panels.PanelClass", "IconThemesCode.IconThemeClass", "XWiki.Notifications.Code.NotificationDisplayerClass",
        "XWiki.Notifications.Code.NotificationEmailRendererClass",
        "XWiki.Notifications.Code.NotificationFilterDisplayerClass", "XWiki.DocumentSheetBinding",
        "XWiki.ClassSheetBinding");

    @Inject
    private DelegationContext context;

    @Inject
    private DelegationConfiguration configuration;

    /**
     * @return whether rendered content is refused to the current request
     */
    public boolean isRenderingRefused()
    {
        return this.context.isDelegatedRequest() && this.configuration.getRenderingMode() == RenderingMode.OFF;
    }

    /**
     * @return whether content is rendered in XWiki's restricted mode for the current request
     */
    public boolean isRenderingRestricted()
    {
        return this.context.isDelegatedRequest() && this.configuration.getRenderingMode() != RenderingMode.PROGRAMMING;
    }

    /**
     * @return the agent-facing refusal when the current request may not read the content of earlier revisions,
     *     empty when it may
     */
    public Optional<String> getOldRevisionsRefusal()
    {
        if (this.context.isDelegatedRequest() && !this.configuration.isOldRevisionsAllowed()) {
            return Optional.of("The content of earlier revisions is not available through this endpoint. Read "
                + "the revision list without 'version', 'from' and 'to', or the current content with get_document.");
        }
        return Optional.empty();
    }

    /**
     * @param localClassReference the wiki-local reference of a class, e.g. {@code Blog.BlogPostClass}
     * @return whether the current request may read objects and the definition of that class
     */
    public boolean isClassReadable(String localClassReference)
    {
        return !this.context.isDelegatedRequest() || isListed(localClassReference,
            this.configuration.getReadableClasses());
    }

    /**
     * @param localClassReference the wiki-local reference of a class, e.g. {@code Blog.BlogPostClass}
     * @return whether the current request may write objects and the definition of that class
     */
    public boolean isClassWritable(String localClassReference)
    {
        return !this.context.isDelegatedRequest() || isListed(localClassReference,
            this.configuration.getWritableClasses());
    }

    /**
     * @param localClassReference the wiki-local reference of a class
     * @return the agent-facing refusal for a class the current request may not reach
     */
    public String getClassRefusal(String localClassReference)
    {
        return "Class '" + localClassReference + "' is not available through this endpoint.";
    }

    private boolean isListed(String localClassReference, Set<String> listed)
    {
        return listed.contains(localClassReference) && !DENIED_CLASSES.contains(localClassReference);
    }
}
