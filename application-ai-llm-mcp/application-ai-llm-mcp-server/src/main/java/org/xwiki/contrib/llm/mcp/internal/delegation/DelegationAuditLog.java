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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.EntityReferenceSerializer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The audit log of delegated MCP access: one line per tool call, in a file outside the wiki
 * ({@link DelegationConfiguration#getAuditLog()}), which no MCP tool can read. Each line is a JSON object with the
 * time, the principal ({@code guest} for the guest user), the AI user, the tool, the references the call named, the
 * outcome and the duration. It records no content: of the arguments, only those naming wikis, pages, classes,
 * objects, attachments, versions or collections, each cut to {@value #MAX_VALUE_LENGTH} characters.
 *
 * <p>The file is created readable and writable by its owner only, where the file system supports it. A line that
 * cannot be written is logged as an error and drops the result of the self-test; until a line can be written again,
 * the self-test reports the log as not writable, so that the delegated endpoint refuses every request. The line is
 * written after the tool call: a call during which the log fails is carried out unaudited.</p>
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component(roles = DelegationAuditLog.class)
@Singleton
public class DelegationAuditLog
{
    private static final int MAX_VALUE_LENGTH = 500;

    private static final String GUEST = "guest";

    private static final String REFERENCES = "references";

    private static final String TIME = "time";

    private static final Set<String> REFERENCE_ARGUMENTS = Set.of("reference", REFERENCES, "root", "wiki", "space",
        "class", "object", "attachment", "filename", "target", "source", "collections", "version");

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Inject
    private Logger logger;

    @Inject
    private DelegationConfiguration configuration;

    @Inject
    private DelegationContext context;

    @Inject
    private EntityReferenceSerializer<String> serializer;

    // A provider, as the self-test depends on this log.
    @Inject
    private Provider<DelegationSelfTest> selfTest;

    private Clock clock = Clock.systemUTC();

    private volatile boolean writeFailed;

    /**
     * @return the name of the principal of the current request as the audit log records it: the serialized user
     *     reference, {@code guest} for the guest user, or an empty string outside a delegated request
     */
    public String getPrincipalName()
    {
        return this.context.getPrincipal().map(this::toName).orElse("");
    }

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
            append(OBJECT_MAPPER.writeValueAsString(line));
            this.writeFailed = false;
        } catch (IOException e) {
            this.writeFailed = true;
            this.logger.error("Failed to write the audit log of delegated MCP access [{}]: the next request checks "
                + "it again and is refused if it still cannot be written.", this.configuration.getAuditLog(), e);
            this.selfTest.get().invalidate();
        }
    }

    /**
     * Checks that the audit log can be written: the file exists and is writable, or can be created. After a failed
     * write, a line recording the check itself has to be written, so that a full disk is noticed as well.
     *
     * @return the problem, a sentence saying what to fix, or {@code null} when the log can be written
     */
    String checkWritable()
    {
        Path file = this.configuration.getAuditLog();
        String problem = String.format("The audit log [%s] cannot be written: create its directory, let the user "
            + "running XWiki write to it, and make sure there is space left.", file);
        if (this.writeFailed) {
            try {
                ObjectNode line = OBJECT_MAPPER.createObjectNode();
                line.put(TIME, Instant.now(this.clock).toString());
                line.put("event", "writable again");
                append(OBJECT_MAPPER.writeValueAsString(line));
                this.writeFailed = false;
            } catch (IOException e) {
                return problem;
            }
        }
        Path directory = file.toAbsolutePath().getParent();
        boolean writable = Files.exists(file) ? Files.isWritable(file)
            : directory != null && Files.isDirectory(directory) && Files.isWritable(directory);
        return writable ? null : problem;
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

    private synchronized void append(String line) throws IOException
    {
        Path file = this.configuration.getAuditLog();
        if (!Files.exists(file)) {
            createOwnerOnly(file);
        }
        Files.writeString(file, line + '\n', StandardCharsets.UTF_8, StandardOpenOption.APPEND);
    }

    private void createOwnerOnly(Path file) throws IOException
    {
        try {
            if (file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                Files.createFile(file,
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            } else {
                Files.createFile(file);
            }
        } catch (FileAlreadyExistsException e) {
            // Created in the meantime, by another XWiki instance sharing the file: append to it.
        }
    }
}
