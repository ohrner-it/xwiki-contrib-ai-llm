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
package org.xwiki.contrib.llm.mcp.internal.access;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.slf4j.Logger;
import org.xwiki.component.annotation.Component;
import org.xwiki.contrib.llm.mcp.MCPToolSupport;
import org.xwiki.contrib.llm.mcp.internal.server.MCPServerConfiguration;
import org.xwiki.contrib.llm.mcp.internal.server.MCPServerConfiguration.CallerRules;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.DocumentReferenceResolver;
import org.xwiki.model.reference.EntityReferenceSerializer;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.Right;
import org.xwiki.user.group.GroupException;
import org.xwiki.user.group.GroupManager;
import org.xwiki.wiki.descriptor.WikiDescriptorManager;
import org.xwiki.wiki.manager.WikiManagerException;

/**
 * Decides whether an authenticated user may use the MCP endpoint of a wiki, by the caller rules of the wiki's MCP
 * configuration (see {@link MCPServerConfiguration#getCallerRules(String)}): an endpoint may refuse the users with
 * administration right on a wiki its tools act on (its own wiki, or with cross-wiki reach every wiki of the farm),
 * refuse the members of some groups, and admit only the members of other groups. A right granted on single spaces or
 * pages is not checked. Membership counts groups of groups, and the groups of the user's wiki as well as those of the
 * endpoint's wiki. A refused group wins over an allowed one. The rules are those of the endpoint called: an endpoint
 * with cross-wiki reach does not apply the rules of the wikis it reaches. The rules decide which users may use the
 * endpoint, not which content their agents receive. Every refusal is logged, and a rule that cannot be checked
 * refuses the user: the rules are an access boundary, so they fail closed.
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component(roles = MCPCallerAccess.class)
@Singleton
public class MCPCallerAccess
{
    private static final String REFUSED = "The MCP request of user [{}] on wiki [{}] is refused: ";

    @Inject
    private MCPServerConfiguration configuration;

    @Inject
    private AuthorizationManager authorizationManager;

    @Inject
    private GroupManager groupManager;

    @Inject
    private WikiDescriptorManager wikiDescriptorManager;

    @Inject
    @Named("current")
    private DocumentReferenceResolver<String> resolver;

    @Inject
    private EntityReferenceSerializer<String> serializer;

    @Inject
    private Logger logger;

    /**
     * Why a user may not use the MCP endpoint of a wiki.
     *
     * @version $Id$
     */
    public enum Refusal
    {
        /** The wiki refuses users with administration right on it, and the user has it. */
        ADMINISTRATOR("The MCP server of this wiki refuses users with administration right on the wiki. Connect "
            + "with an account without administration right."),

        /** The user is a member of a refused group, or of none of the allowed groups. */
        GROUP("The MCP server of this wiki does not serve this account. Ask the wiki administrator for access."),

        /** The rules could not be checked, so the user is refused. */
        UNVERIFIED("The MCP server of this wiki could not check whether this account may use it. Try again, and "
            + "report it to the wiki administrator if it persists.");

        private final String callerMessage;

        Refusal(String callerMessage)
        {
            this.callerMessage = callerMessage;
        }

        /**
         * @return what the refused caller is told: why, without naming groups, and what to do about it
         */
        public String getCallerMessage()
        {
            return this.callerMessage;
        }
    }

    /**
     * Checks the caller rules of an endpoint for a user. Never throws: a rule that cannot be checked yields
     * {@link Refusal#UNVERIFIED}.
     *
     * @param wikiId the wiki whose MCP endpoint the user calls
     * @param user the authenticated user
     * @return why the user may not use the endpoint, or nothing when the user may
     */
    public Optional<Refusal> check(String wikiId, DocumentReference user)
    {
        String loggedUser = this.serializer.serialize(user);
        try {
            CallerRules rules = this.configuration.getCallerRules(wikiId);
            WikiReference wiki = new WikiReference(wikiId);
            Optional<String> administeredWiki =
                rules.refuseAdmins() ? findAdministeredWiki(wikiId, user) : Optional.empty();
            if (administeredWiki.isPresent()) {
                this.logger.info(REFUSED + "the user has administration right on the wiki [{}]", loggedUser, wikiId,
                    administeredWiki.get());
                return Optional.of(Refusal.ADMINISTRATOR);
            }
            return checkGroups(rules, user, wiki, loggedUser);
        } catch (GroupException | WikiManagerException | RuntimeException e) {
            this.logger.warn(REFUSED + "its access rules could not be checked: [{}]", loggedUser, wikiId,
                MCPToolSupport.stripLineBreaks(ExceptionUtils.getRootCauseMessage(e)));
            this.logger.debug("MCP caller rules check failure for wiki [{}]", wikiId, e);
            return Optional.of(Refusal.UNVERIFIED);
        }
    }

    /**
     * @param wikiId the wiki whose endpoint the user calls
     * @param user the authenticated user
     * @return a wiki the endpoint's tools act on, on which the user has administration right: the endpoint's own
     *     wiki, or with cross-wiki reach any wiki of the farm
     * @throws WikiManagerException if the wikis of the farm cannot be listed
     */
    private Optional<String> findAdministeredWiki(String wikiId, DocumentReference user) throws WikiManagerException
    {
        List<String> wikis = this.configuration.isCrossWikiReachAllowed(wikiId)
            ? this.wikiDescriptorManager.getAllIds().stream().toList() : List.of(wikiId);
        return wikis.stream()
            .filter(wiki -> this.authorizationManager.hasAccess(Right.ADMIN, user, new WikiReference(wiki)))
            .findFirst();
    }

    private Optional<Refusal> checkGroups(CallerRules rules, DocumentReference user, WikiReference wiki,
        String loggedUser) throws GroupException
    {
        if (rules.allowedGroups().isEmpty() && rules.refusedGroups().isEmpty()) {
            return Optional.empty();
        }
        // The user's wiki and the endpoint's wiki are often the same.
        Set<String> wikis = new HashSet<>(List.of(user.getWikiReference().getName(), wiki.getName()));
        Collection<DocumentReference> groups = this.groupManager.getGroups(user, wikis, true);
        Optional<DocumentReference> refusedGroup =
            resolve(rules.refusedGroups(), wiki).stream().filter(groups::contains).findFirst();
        if (refusedGroup.isPresent()) {
            this.logger.info(REFUSED + "the user is a member of the refused group [{}]", loggedUser, wiki.getName(),
                this.serializer.serialize(refusedGroup.get()));
            return Optional.of(Refusal.GROUP);
        }
        if (!rules.allowedGroups().isEmpty()
            && resolve(rules.allowedGroups(), wiki).stream().noneMatch(groups::contains))
        {
            this.logger.info(REFUSED + "the user is a member of none of the allowed groups", loggedUser,
                wiki.getName());
            return Optional.of(Refusal.GROUP);
        }
        return Optional.empty();
    }

    private List<DocumentReference> resolve(List<String> groups, WikiReference wiki)
    {
        return groups.stream().map(group -> this.resolver.resolve(group, wiki)).toList();
    }
}
