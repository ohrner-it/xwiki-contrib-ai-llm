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

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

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
 * The configuration of delegated MCP access, read from {@code xwiki.properties} only, so that neither the wiki nor
 * an MCP client can change it. In delegated access, the delegated MCP endpoint runs each request as a dedicated AI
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

        /** Scripts run with their authors' script right; programming right is refused to everyone. */
        PROGRAMMING,

        /** Rendered content is refused altogether. */
        OFF;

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

    private static final String AUDIT_LOG = PREFIX + "auditLog";

    private static final String RENDERING_MODE = PREFIX + "renderingMode";

    private static final String ENABLED_TOOLS = PREFIX + "enabledTools";

    private static final String READABLE_CLASSES = PREFIX + "readableClasses";

    private static final String WRITABLE_CLASSES = PREFIX + "writableClasses";

    private static final String PUBLIC_COLLECTIONS = PREFIX + "publicCollections";

    private static final String ALLOW_OLD_REVISIONS = PREFIX + "allowOldRevisions";

    private static final String AMBIGUOUS_AS_SCRIPT = PREFIX + "ambiguousAsScript";

    private static final String MCP_PATH_PATTERNS = PREFIX + "mcpPathPatterns";

    private static final List<String> DEFAULT_ENABLED_TOOLS = List.of("get_document", "query_documents", "get_tree",
        "get_links", "get_history", "get_attachment", "get_schema", "query_objects", "list_wikis", "man");

    private static final String COMMENTS_CLASS = "XWiki.XWikiComments";

    private static final List<String> DEFAULT_READABLE_CLASSES = List.of(COMMENTS_CLASS, "XWiki.TagClass");

    private static final List<String> DEFAULT_WRITABLE_CLASSES = List.of(COMMENTS_CLASS);

    /**
     * The MCP endpoint without delegation. The delegated endpoint is not covered: it runs the caller checks with the
     * caller's own rights and only then makes the AI user the current user.
     */
    private static final List<String> DEFAULT_MCP_PATH_PATTERNS = List.of(".*/rest/wikis/[^/]+/aiLLM/mcp(/.*)?");

    private static final String UPSTREAM_SAMPLE_PATH = "/rest/wikis/xwiki/aiLLM/mcp";

    private static final String DELEGATED_SAMPLE_PATH = "/rest/wikis/xwiki/aiLLM/delegated/mcp";

    private static final String GUEST = "XWikiGuest";

    private static final String SUPERADMIN = "superadmin";

    /**
     * The settings, read from {@code xwiki.properties} on first use.
     */
    private record Settings(boolean requested, DocumentReference agentUser, Path auditLog,
        RenderingMode renderingMode, Set<String> enabledTools, Set<String> readableClasses,
        Set<String> writableClasses, Set<String> publicCollections, boolean oldRevisionsAllowed,
        boolean ambiguousAnalysisScript, List<Pattern> mcpPathPatterns,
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
     * @return the audit log file of delegated requests, or {@code null} when it is not configured or invalid
     */
    public Path getAuditLog()
    {
        return getSettings().auditLog();
    }

    /**
     * @return how content is rendered in delegated requests; {@link RenderingMode#STRICT} by default
     */
    public RenderingMode getRenderingMode()
    {
        return getSettings().renderingMode();
    }

    /**
     * @return the names of the tools the delegated endpoint may offer; the wiki's MCP configuration can disable
     *     further tools but not enable others
     */
    public Set<String> getEnabledTools()
    {
        return getSettings().enabledTools();
    }

    /**
     * @return the local references ({@code Space.Page}) of the classes whose objects the object tools may read
     */
    public Set<String> getReadableClasses()
    {
        return getSettings().readableClasses();
    }

    /**
     * @return the local references ({@code Space.Page}) of the classes whose objects the object tools may write
     */
    public Set<String> getWritableClasses()
    {
        return getSettings().writableClasses();
    }

    /**
     * @return the ids of the collections reachable although their documents are not authorized with page rights
     */
    public Set<String> getPublicCollections()
    {
        return getSettings().publicCollections();
    }

    /**
     * @return whether the content of earlier revisions may be returned
     */
    public boolean isOldRevisionsAllowed()
    {
        return getSettings().oldRevisionsAllowed();
    }

    /**
     * @return whether an inconclusive required rights analysis counts as requiring script right rather than as a
     *     refusal
     */
    public boolean isAmbiguousAnalysisScript()
    {
        return getSettings().ambiguousAnalysisScript();
    }

    /**
     * Tells whether a request path is one of the MCP endpoints the safety net of the delegation wrapper covers: by
     * default the MCP endpoint without delegation (see {@link DelegationAccessPolicy}).
     *
     * @param requestPath the decoded path of the request within the web application, e.g.
     *     {@code /rest/wikis/xwiki/aiLLM/mcp}
     * @return {@code true} if one of the configured patterns matches the whole path
     */
    public boolean isMCPPath(String requestPath)
    {
        if (requestPath == null) {
            return false;
        }
        return getSettings().mcpPathPatterns().stream().anyMatch(pattern -> pattern.matcher(requestPath).matches());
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

        Path auditLog = readAuditLog(problems);
        RenderingMode renderingMode = readRenderingMode(problems);
        List<Pattern> mcpPathPatterns = readPatterns(problems);

        return new Settings(requested, agentUser, auditLog, renderingMode,
            getSet(ENABLED_TOOLS, DEFAULT_ENABLED_TOOLS), getSet(READABLE_CLASSES, DEFAULT_READABLE_CLASSES),
            getSet(WRITABLE_CLASSES, DEFAULT_WRITABLE_CLASSES), getSet(PUBLIC_COLLECTIONS, List.of()),
            getBoolean(ALLOW_OLD_REVISIONS), getBoolean(AMBIGUOUS_AS_SCRIPT), mcpPathPatterns,
            requested ? List.copyOf(problems) : List.of());
    }

    private Path readAuditLog(List<String> problems)
    {
        String value = getString(AUDIT_LOG);
        if (value.isEmpty()) {
            problems.add(String.format("[%s] is missing: set it to the absolute path of the audit log file.",
                AUDIT_LOG));
            return null;
        }
        try {
            Path path = Path.of(value);
            if (path.isAbsolute()) {
                return path;
            }
        } catch (InvalidPathException e) {
            // Reported below like a relative path.
        }
        problems.add(String.format("[%s] must be an absolute path, not [%s].", AUDIT_LOG, value));
        return null;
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
        problems.add(String.format("[%s] must be one of [strict, programming, off], not [%s].", RENDERING_MODE,
            value));
        // The strictest mode, should the problem be overlooked; the endpoint refuses every request anyway.
        return RenderingMode.OFF;
    }

    private List<Pattern> readPatterns(List<String> problems)
    {
        List<Pattern> patterns = new ArrayList<>();
        for (String value : getSet(MCP_PATH_PATTERNS, DEFAULT_MCP_PATH_PATTERNS)) {
            try {
                patterns.add(Pattern.compile(value));
            } catch (PatternSyntaxException e) {
                problems.add(String.format("[%s] contains the invalid regular expression [%s].", MCP_PATH_PATTERNS,
                    value));
            }
        }
        if (patterns.stream().noneMatch(pattern -> pattern.matcher(UPSTREAM_SAMPLE_PATH).matches())) {
            problems.add(String.format("[%s] must match the path of the MCP endpoint without delegation, such as [%s].",
                MCP_PATH_PATTERNS, UPSTREAM_SAMPLE_PATH));
        }
        if (patterns.stream().anyMatch(pattern -> pattern.matcher(DELEGATED_SAMPLE_PATH).matches())) {
            problems.add(String.format("[%s] must not match the path of the delegated MCP endpoint, such as [%s]: it "
                + "checks the caller's own rights before acting as the AI user.", MCP_PATH_PATTERNS,
                DELEGATED_SAMPLE_PATH));
        }
        return List.copyOf(patterns);
    }

    private String getString(String key)
    {
        return StringUtils.trimToEmpty(this.properties.getProperty(key, String.class));
    }

    private boolean getBoolean(String key)
    {
        return Boolean.parseBoolean(getString(key));
    }

    /**
     * Reads a list property. {@code xwiki.properties} splits a value at commas into a list; each entry is trimmed,
     * blank entries are dropped.
     */
    private Set<String> getSet(String key, List<String> defaultValue)
    {
        if (!this.properties.containsKey(key)) {
            return Set.copyOf(defaultValue);
        }
        Set<String> values = new LinkedHashSet<>();
        Object value = this.properties.getProperty(key);
        Collection<?> entries = value instanceof Collection<?> collection ? collection : List.of(value);
        for (Object entry : entries) {
            String trimmed = StringUtils.trimToEmpty(String.valueOf(entry));
            if (!trimmed.isEmpty()) {
                values.add(trimmed);
            }
        }
        return Set.copyOf(values);
    }
}
