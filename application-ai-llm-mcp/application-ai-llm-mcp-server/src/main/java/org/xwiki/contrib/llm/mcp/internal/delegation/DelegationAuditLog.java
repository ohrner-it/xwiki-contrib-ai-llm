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

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.inject.Inject;
import javax.inject.Singleton;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.EntityReferenceSerializer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The audit log of delegated MCP access: one line per tool call, logged at INFO level to the logger
 * {@value #LOGGER_NAME}, which the logging configuration of XWiki can route to a file of its own, out of the general
 * log; no MCP tool can read the logs. Each line is a JSON object with the time, the principal ({@code guest} for the
 * guest user), the AI user, the tool, the references the call named, the outcome and the duration. It records no
 * content: of the arguments, only those naming wikis, pages, classes, objects, attachments, versions or collections,
 * each cut to {@value #MAX_VALUE_LENGTH} characters.
 *
 * <p>While the logger does not log at INFO level, also when its level is changed at runtime in the logging
 * administration of XWiki, delegated access refuses every request ({@link #checkEnabled()}): turning the audit off
 * turns delegated access off. Whether the logging configuration writes a line successfully cannot be seen from here.
 * The line is logged after the tool call.</p>
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component(roles = DelegationAuditLog.class)
@Singleton
public class DelegationAuditLog
{
    /**
     * The name of the logger the audit lines are logged to.
     */
    public static final String LOGGER_NAME = "org.xwiki.contrib.llm.mcp.delegation.audit";

    private static final int MAX_VALUE_LENGTH = 500;

    private static final String GUEST = "guest";

    private static final String REFERENCES = "references";

    private static final String TIME = "time";

    private static final Set<String> REFERENCE_ARGUMENTS = Set.of("reference", REFERENCES, "root", "wiki", "space",
        "class", "object", "attachment", "filename", "target", "source", "collections", "version");

    private static final Logger AUDIT = LoggerFactory.getLogger(LOGGER_NAME);

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Inject
    private Logger logger;

    @Inject
    private DelegationConfiguration configuration;

    @Inject
    private DelegationContext context;

    @Inject
    private EntityReferenceSerializer<String> serializer;

    private Clock clock = Clock.systemUTC();

    private volatile boolean disabledReported;

    /**
     * Records a tool call of the current delegated request.
     *
     * @param tool the tool name
     * @param arguments the arguments of the call; only the reference arguments are recorded
     * @param outcome the outcome of the call
     * @param durationMs the duration of the call in milliseconds
     */
    public void record(String tool, Map<String, Object> arguments, String outcome, long durationMs)
    {
        ObjectNode line = OBJECT_MAPPER.createObjectNode();
        line.put(TIME, Instant.now(this.clock).toString());
        line.put("principal", getPrincipalName());
        line.put("agent", this.serializer.serialize(this.configuration.getAgentUser()));
        line.put("tool", tool);
        line.set(REFERENCES, toReferences(arguments));
        line.put("outcome", outcome);
        line.put("durationMs", durationMs);
        try {
            AUDIT.info(OBJECT_MAPPER.writeValueAsString(line));
        } catch (JsonProcessingException e) {
            this.logger.error("Failed to serialize the audit line of delegated MCP access for the tool [{}].", tool, e);
        }
    }

    /**
     * Checks that the audit logger logs at INFO level. The first check that finds it disabled logs an error, so that
     * the reason why delegated access refuses every request is in the log once.
     *
     * @return the problem, a sentence saying what to fix, or {@code null} when the audit lines are logged
     */
    String checkEnabled()
    {
        if (AUDIT.isInfoEnabled()) {
            this.disabledReported = false;
            return null;
        }
        String problem = String.format("The audit logger [%s] does not log at INFO level, so delegated MCP access "
            + "refuses every request: set its level to INFO (Administration > Logging, or the logging configuration "
            + "of XWiki).", LOGGER_NAME);
        if (!this.disabledReported) {
            this.disabledReported = true;
            this.logger.error(problem);
        }
        return problem;
    }

    /**
     * @return the name of the principal of the current request: the serialized user reference, {@code guest} for the
     *     guest user, or an empty string outside a delegated request
     */
    private String getPrincipalName()
    {
        return this.context.getPrincipal().map(this::toName).orElse("");
    }

    private String toName(DelegationPrincipal principal)
    {
        return principal.isGuest() ? GUEST : this.serializer.serialize(principal.user());
    }

    private ArrayNode toReferences(Map<String, Object> arguments)
    {
        ArrayNode references = OBJECT_MAPPER.createArrayNode();
        if (arguments == null) {
            return references;
        }
        for (Map.Entry<String, Object> argument : arguments.entrySet()) {
            if (REFERENCE_ARGUMENTS.contains(argument.getKey()) && argument.getValue() != null) {
                for (String value : toValues(argument.getValue())) {
                    references.add(argument.getKey() + '=' + StringUtils.abbreviate(value, MAX_VALUE_LENGTH));
                }
            }
        }
        return references;
    }

    private List<String> toValues(Object value)
    {
        List<String> values = new ArrayList<>();
        if (value instanceof Collection<?> collection) {
            collection.forEach(entry -> values.add(String.valueOf(entry)));
        } else {
            values.add(String.valueOf(value));
        }
        return values;
    }
}
