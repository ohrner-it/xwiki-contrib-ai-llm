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

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.inject.Provider;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xwiki.component.util.ReflectionUtils;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReferenceSerializer;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.XWikiTempDir;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link DelegationAuditLog}.
 *
 * @version $Id$
 */
@ComponentTest
class DelegationAuditLogTest
{
    private static final DocumentReference AGENT = new DocumentReference("xwiki", "XWiki", "MCPAgent");

    private static final DocumentReference ALICE = new DocumentReference("xwiki", "XWiki", "Alice");

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.ERROR);

    @XWikiTempDir
    private File tempDir;

    @InjectMockComponents
    private DelegationAuditLog auditLog;

    @MockComponent
    private DelegationConfiguration configuration;

    @MockComponent
    private DelegationContext context;

    @MockComponent
    private EntityReferenceSerializer<String> serializer;

    @MockComponent
    private Provider<DelegationSelfTest> selfTestProvider;

    @MockComponent
    private DelegationSelfTest selfTest;

    private Path file;

    @BeforeEach
    void setUp() throws Exception
    {
        this.file = this.tempDir.toPath().resolve("mcp-delegation.log");
        when(this.configuration.getAuditLog()).thenReturn(this.file);
        when(this.configuration.getAgentUser()).thenReturn(AGENT);
        when(this.serializer.serialize(AGENT)).thenReturn("xwiki:XWiki.MCPAgent");
        when(this.serializer.serialize(ALICE)).thenReturn("xwiki:XWiki.Alice");
        when(this.context.getPrincipal()).thenReturn(Optional.of(new DelegationPrincipal(ALICE)));
        when(this.selfTestProvider.get()).thenReturn(this.selfTest);
        ReflectionUtils.setFieldValue(this.auditLog, "clock",
            Clock.fixed(Instant.parse("2026-12-06T03:00:00Z"), ZoneOffset.UTC));
    }

    private List<JsonNode> readLines() throws Exception
    {
        return Files.readAllLines(this.file, StandardCharsets.UTF_8).stream().map(line -> {
            try {
                return OBJECT_MAPPER.readTree(line);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }).toList();
    }

    @Test
    void recordsOneLinePerCallWithTheReferencesAndNoContent() throws Exception
    {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("reference", "Main.WebHome");
        arguments.put("content", "Secret text that must not be logged");
        arguments.put("query", "secret search terms");
        arguments.put("class", "XWiki.TagClass");
        arguments.put("collections", List.of("handbook", "faq"));

        this.auditLog.record("write_object", arguments, "ok", 42);
        this.auditLog.record("man", null, "error", 3);

        List<JsonNode> lines = readLines();
        assertEquals(2, lines.size());
        assertEquals(OBJECT_MAPPER.readTree("{\"time\":\"2026-12-06T03:00:00Z\",\"principal\":\"xwiki:XWiki.Alice\","
            + "\"agent\":\"xwiki:XWiki.MCPAgent\",\"tool\":\"write_object\",\"references\":[\"reference=Main.WebHome\","
            + "\"class=XWiki.TagClass\",\"collections=handbook\",\"collections=faq\"],\"outcome\":\"ok\","
            + "\"durationMs\":42}"), lines.get(0));
        assertEquals("man", lines.get(1).get("tool").asText());
        assertEquals(0, lines.get(1).get("references").size());
    }

    @Test
    void theGuestPrincipalIsNamedGuest() throws Exception
    {
        when(this.context.getPrincipal()).thenReturn(Optional.of(DelegationPrincipal.guest()));

        this.auditLog.record("get_document", Map.of("reference", "Main.WebHome"), "ok", 1);

        assertEquals("guest", readLines().get(0).get("principal").asText());
        assertEquals("guest", this.auditLog.getPrincipalName());
    }

    @Test
    void longReferencesAreCut() throws Exception
    {
        this.auditLog.record("get_document", Map.of("reference", "x".repeat(600)), "ok", 1);

        assertEquals("reference=" + "x".repeat(497) + "...", readLines().get(0).get("references").get(0).asText());
    }

    @Test
    void theFileIsCreatedReadableByItsOwnerOnly() throws Exception
    {
        this.auditLog.record("man", Map.of(), "ok", 1);

        assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(this.file));
    }

    @Test
    void aLineThatCannotBeWrittenIsLoggedAndDropsTheSelfTestResult()
    {
        Path unwritable = this.tempDir.toPath().resolve("missing-directory").resolve("mcp-delegation.log");
        when(this.configuration.getAuditLog()).thenReturn(unwritable);

        this.auditLog.record("man", Map.of(), "ok", 1);

        verify(this.selfTest).invalidate();
        assertEquals(String.format("Failed to write the audit log of delegated MCP access [%s]: the next request "
            + "checks it again and is refused if it still cannot be written.", unwritable),
            this.logCapture.getMessage(0));
    }

    @Test
    void checkWritable() throws Exception
    {
        assertNull(this.auditLog.checkWritable());

        Files.writeString(this.file, "");
        assertNull(this.auditLog.checkWritable());

        Path unwritable = this.tempDir.toPath().resolve("missing-directory").resolve("mcp-delegation.log");
        when(this.configuration.getAuditLog()).thenReturn(unwritable);
        assertEquals(String.format("The audit log [%s] cannot be written: create its directory, let the user "
            + "running XWiki write to it, and make sure there is space left.", unwritable),
            this.auditLog.checkWritable());
    }

    @Test
    void afterAFailedWriteTheLogCountsAsNotWritableUntilALineCanBeWrittenAgain() throws Exception
    {
        Path missingDirectory = this.tempDir.toPath().resolve("later");
        Path file = missingDirectory.resolve("mcp-delegation.log");
        when(this.configuration.getAuditLog()).thenReturn(file);
        this.auditLog.record("man", Map.of(), "ok", 1);
        this.logCapture.getMessage(0);

        // The directory exists again, but no line could be written yet: checking writes one.
        Files.createDirectory(missingDirectory);
        assertNull(this.auditLog.checkWritable());

        assertEquals(1, Files.readAllLines(file).size());
        assertEquals("writable again", OBJECT_MAPPER.readTree(Files.readAllLines(file).get(0)).get("event").asText());
    }

    @Test
    void noPrincipalNameOutsideADelegatedRequest()
    {
        when(this.context.getPrincipal()).thenReturn(Optional.empty());

        assertEquals("", this.auditLog.getPrincipalName());
    }
}
