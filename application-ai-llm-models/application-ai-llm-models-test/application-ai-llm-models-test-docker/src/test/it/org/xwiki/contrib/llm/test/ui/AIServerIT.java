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
package org.xwiki.contrib.llm.test.ui;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.test.AIFixtures;
import org.xwiki.contrib.llm.test.OpenAIStubServer;
import org.xwiki.contrib.llm.test.po.AIServersAdministrationSectionPage;
import org.xwiki.contrib.llm.test.po.AIServersAdministrationSectionPage.TestOutcome;
import org.xwiki.test.docker.junit5.TestConfiguration;
import org.xwiki.test.docker.junit5.UITest;
import org.xwiki.test.ui.TestUtils;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Tests the connection to the AI servers configured in the administration.
 *
 * @version $Id$
 */
@UITest(sshPorts = { AIServerIT.AI_SERVER_PORT })
class AIServerIT
{
    /** The port of the AI server stub, which a wiki in a container reaches through the test container network. */
    static final int AI_SERVER_PORT = 8978;

    private static OpenAIStubServer aiServer;

    @BeforeAll
    static void startAIServer() throws Exception
    {
        aiServer = new OpenAIStubServer(AI_SERVER_PORT);
    }

    @AfterAll
    static void stopAIServer()
    {
        aiServer.close();
    }

    @Test
    @Order(1)
    void testTheConnectionToAnAIServer(TestUtils setup, TestConfiguration configuration)
    {
        setup.loginAsSuperAdmin();
        AIFixtures.addAIServer(setup, "Working", AIFixtures.stubURL(configuration, AI_SERVER_PORT), false);
        // Nothing listens on port 1.
        AIFixtures.addAIServer(setup, "Unreachable", "http://localhost:1/v1/", false);

        AIServersAdministrationSectionPage administration = AIServersAdministrationSectionPage.gotoPage();

        // The stub lists one model.
        assertEquals(new TestOutcome(true, "Working: The connection works: the server answered and offers one model."),
            administration.testServer("Working"));
        TestOutcome unreachable = administration.testServer("Unreachable");
        assertFalse(unreachable.success());
        assertThat(unreachable.text(), startsWith("Unreachable: The server could not be reached."));
    }
}
