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
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.slf4j.LoggerFactory;
import org.xwiki.component.util.ReflectionUtils;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReferenceSerializer;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link DelegationAuditLog}, reading the lines from an appender of the audit logger, as a logging
 * configuration routing them to a file of their own would.
 *
 * @version $Id$
 */
@ComponentTest
class DelegationAuditLogTest
{
    private static final DocumentReference AGENT = new DocumentReference("xwiki", "XWiki", "MCPAgent");

    private static final DocumentReference ALICE = new DocumentReference("xwiki", "XWiki", "Alice");

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private static final String NOT_AT_INFO = "The audit logger [org.xwiki.contrib.llm.mcp.delegation.audit] does not "
        + "log at INFO level, so delegated MCP access refuses every request: set its level to INFO (Administration "
        + "> Logging, or the logging configuration of XWiki).";

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.ERROR);

    @InjectMockComponents
    private DelegationAuditLog auditLog;

    @MockComponent
    private DelegationConfiguration configuration;

    @MockComponent
    private DelegationContext context;

    @MockComponent
    private EntityReferenceSerializer<String> serializer;

    private Logger auditLogger;

    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() throws Exception
    {
        when(this.configuration.getAgentUser()).thenReturn(AGENT);
        when(this.serializer.serialize(AGENT)).thenReturn("xwiki:XWiki.MCPAgent");
        when(this.serializer.serialize(ALICE)).thenReturn("xwiki:XWiki.Alice");
        when(this.context.getPrincipal()).thenReturn(Optional.of(new DelegationPrincipal(ALICE)));
        ReflectionUtils.setFieldValue(this.auditLog, "clock",
            Clock.fixed(Instant.parse("2026-12-06T03:00:00Z"), ZoneOffset.UTC));

        this.auditLogger = (Logger) LoggerFactory.getLogger(DelegationAuditLog.LOGGER_NAME);
        this.appender = new ListAppender<>();
        this.appender.start();
        this.auditLogger.addAppender(this.appender);
        this.auditLogger.setLevel(Level.INFO);
        // The capture of the test framework, on the root logger, would otherwise get the lines as unexpected output.
        this.auditLogger.setAdditive(false);
    }

    @AfterEach
    void tearDown()
    {
        this.auditLogger.detachAppender(this.appender);
        this.auditLogger.setLevel(null);
        this.auditLogger.setAdditive(true);
    }

    private List<JsonNode> readLines()
    {
        return this.appender.list.stream().map(event -> {
            assertEquals(Level.INFO, event.getLevel());
            try {
                return OBJECT_MAPPER.readTree(event.getFormattedMessage());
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
    void theGuestPrincipalIsNamedGuest()
    {
        when(this.context.getPrincipal()).thenReturn(Optional.of(DelegationPrincipal.guest()));

        this.auditLog.record("get_document", Map.of("reference", "Main.WebHome"), "ok", 1);

        assertEquals("guest", readLines().get(0).get("principal").asText());
    }

    @Test
    void longReferencesAreCut()
    {
        this.auditLog.record("get_document", Map.of("reference", "x".repeat(600)), "ok", 1);

        assertEquals("reference=" + "x".repeat(497) + "...", readLines().get(0).get("references").get(0).asText());
    }

    @Test
    void theAuditLoggerLoggingAtInfoIsNoProblem()
    {
        assertNull(this.auditLog.checkEnabled());
    }

    @Test
    void theAuditLoggerNotLoggingAtInfoIsAProblemLoggedOnceUntilItLogsAgain()
    {
        this.auditLogger.setLevel(Level.WARN);

        assertEquals(NOT_AT_INFO, this.auditLog.checkEnabled());
        assertEquals(NOT_AT_INFO, this.auditLog.checkEnabled());
        assertEquals(NOT_AT_INFO, this.logCapture.getMessage(0));
        assertEquals(1, this.logCapture.size());

        this.auditLogger.setLevel(Level.INFO);
        assertNull(this.auditLog.checkEnabled());
        this.auditLogger.setLevel(Level.OFF);
        assertEquals(NOT_AT_INFO, this.auditLog.checkEnabled());
        assertEquals(NOT_AT_INFO, this.logCapture.getMessage(1));
    }
}
