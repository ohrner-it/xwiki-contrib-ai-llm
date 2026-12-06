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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import org.apache.commons.lang3.StringUtils;
import org.xwiki.component.annotation.Component;
import org.xwiki.configuration.ConfigurationSource;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.DocumentReferenceResolver;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.wiki.descriptor.WikiDescriptorManager;

/**
 * The configuration of delegated MCP access, read from {@code xwiki.properties}: what an administrator of the server
 * sets once. The settings of the MCP server that apply to both endpoints, such as the tools offered, stay in the MCP
 * configuration of the wiki. In delegated access, the delegated MCP endpoint runs each request as a dedicated AI
 * user (called the agent in the configuration keys and identifiers), and the rights of the user on whose behalf it
 * acts (the principal) further restrict what it may do.
 *
 * <p>Delegation is requested as soon as any property starting with {@value #PREFIX} is set; then the mandatory
 * properties have to be complete and valid, or the delegated endpoint refuses every request (see
 * {@link #getProblems()}). The properties are read once, on first use: changing them needs a restart, like every
 * change of {@code xwiki.properties}.</p>
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component(roles = DelegationConfiguration.class)
@Singleton
public class DelegationConfiguration
{
    /**
     * How content is rendered for the AI user in a delegated request.
     */
    public enum RenderingMode
    {
        /** No script runs; content is rendered in XWiki's restricted mode. */
        STRICT,

        /**
         * Scripts run with their authors' script right; what they reach with their authors' rights is limited to what
         * the AI user and the principal may both reach (see {@link DelegationAccessPolicy}); programming right is
         * refused to everyone.
         */
        PROGRAMMING;

        private String getValue()
        {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * The prefix of all delegation properties.
     */
    public static final String PREFIX = "mcp.delegation.";

    private static final String AGENT_USER = PREFIX + "agentUser";

    private static final String RENDERING_MODE = PREFIX + "renderingMode";

    private static final String GUEST = "XWikiGuest";

    private static final String SUPERADMIN = "superadmin";

    /**
     * The settings, read from {@code xwiki.properties} on first use.
     */
    private record Settings(boolean requested, DocumentReference agentUser, RenderingMode renderingMode,
        List<String> problems)
    {
    }

    @Inject
    @Named("xwikiproperties")
    private ConfigurationSource properties;

    @Inject
    private DocumentReferenceResolver<String> referenceResolver;

    @Inject
    private WikiDescriptorManager wikiDescriptorManager;

    private volatile Settings settings;

    /**
     * @return whether any delegation property is set: then the delegated endpoint is served, and the endpoint
     *     without delegation is not
     */
    public boolean isRequested()
    {
        return getSettings().requested();
    }

    /**
     * @return the problems of the configuration, each a sentence saying what to fix, or an empty list when
     *     delegation is not requested or configured completely and validly
     */
    public List<String> getProblems()
    {
        return getSettings().problems();
    }

    /**
     * @return the AI user, as whom delegated requests run, or {@code null} when it is not configured
     */
    public DocumentReference getAgentUser()
    {
        return getSettings().agentUser();
    }

    /**
     * @return how content is rendered in delegated requests; {@link RenderingMode#STRICT} by default
     */
    public RenderingMode getRenderingMode()
    {
        return getSettings().renderingMode();
    }

    private Settings getSettings()
    {
        Settings current = this.settings;
        if (current == null) {
            current = readSettings();
            this.settings = current;
        }
        return current;
    }

    private Settings readSettings()
    {
        List<String> problems = new ArrayList<>();
        boolean requested = this.properties.getKeys().stream().anyMatch(key -> key.startsWith(PREFIX));

        DocumentReference agentUser = null;
        String agentUserValue = getString(AGENT_USER);
        if (agentUserValue.isEmpty()) {
            problems.add(String.format("[%s] is missing: set it to the reference of the AI user.", AGENT_USER));
        } else {
            agentUser = this.referenceResolver.resolve(agentUserValue,
                new WikiReference(this.wikiDescriptorManager.getMainWikiId()));
            if (GUEST.equals(agentUser.getName()) || SUPERADMIN.equalsIgnoreCase(agentUser.getName())) {
                problems.add(String.format("[%s] must name a dedicated user, not [%s].", AGENT_USER, agentUserValue));
                agentUser = null;
            }
        }

        RenderingMode renderingMode = readRenderingMode(problems);

        return new Settings(requested, agentUser, renderingMode, requested ? List.copyOf(problems) : List.of());
    }

    private RenderingMode readRenderingMode(List<String> problems)
    {
        String value = getString(RENDERING_MODE);
        if (value.isEmpty()) {
            return RenderingMode.STRICT;
        }
        for (RenderingMode mode : RenderingMode.values()) {
            if (mode.getValue().equalsIgnoreCase(value)) {
                return mode;
            }
        }
        problems.add(String.format("[%s] must be one of [strict, programming], not [%s]. To refuse rendered content, "
            + "turn it off in the MCP administration of the wiki instead.", RENDERING_MODE, value));
        // The stricter mode, should the problem be overlooked; the endpoint refuses every request anyway.
        return RenderingMode.STRICT;
    }

    private String getString(String key)
    {
        return StringUtils.trimToEmpty(this.properties.getProperty(key, String.class));
    }
}
