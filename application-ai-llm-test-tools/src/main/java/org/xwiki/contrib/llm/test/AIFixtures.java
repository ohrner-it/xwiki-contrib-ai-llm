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
package org.xwiki.contrib.llm.test;

import java.util.List;

import org.xwiki.model.reference.EntityReference;
import org.xwiki.model.reference.LocalDocumentReference;
import org.xwiki.test.docker.junit5.TestConfiguration;
import org.xwiki.test.ui.TestUtils;

/**
 * Creates the AI servers and models the functional tests need, pointing to an {@link OpenAIStubServer}. The calls
 * need a user who may administer the wiki, such as the super administrator.
 *
 * @version $Id$
 * @since 1.0.2
 */
public final class AIFixtures
{
    private static final String MODELS_CLASS = "AI.Models.Code.ModelsClass";

    private static final String SERVER_NAME = "serverName";

    private static final String MODEL = "model";

    private static final String GROUPS = "groups";

    private static final String TYPE = "type";

    private AIFixtures()
    {
    }

    /**
     * @param configuration the configuration of the test, telling where the wiki runs
     * @param port the port of the AI server stub
     * @return the URL prefix of the OpenAI API of the AI server stub, as the wiki under test reaches it: a wiki in a
     *     container reaches the host through the test container network, provided the port is in the
     *     {@code sshPorts} of the test
     */
    public static String stubURL(TestConfiguration configuration, int port)
    {
        String host = configuration.getServletEngine().isOutsideDocker() ? "localhost" : "host.testcontainers.internal";
        return "http://" + host + ":" + port + "/v1/";
    }

    /**
     * Adds an AI server to the configuration of the AI servers of the wiki.
     *
     * @param setup the test utilities
     * @param name the name of the server, which the models refer to
     * @param url the URL prefix of its OpenAI API
     * @param stream whether the server can stream its answers
     */
    public static void addAIServer(TestUtils setup, String name, String url, boolean stream)
    {
        setup.addObject(new LocalDocumentReference(List.of("AI", "Code"), "AIConfig"), "AI.Code.AIConfigClass", "Name",
            name, "url", url, "Requestmode", stream ? "1" : "0");
    }

    /**
     * Creates a page defining a large language model.
     *
     * @param setup the test utilities
     * @param page the page to create
     * @param title the title of the page, which is the name of the model shown to the users
     * @param serverName the AI server of the model
     * @param model the id of the model on the AI server
     * @param groups the groups whose members may use the model, comma separated
     */
    public static void addChatModel(TestUtils setup, EntityReference page, String title, String serverName,
        String model, String groups)
    {
        setup.createPage(page, "", title);
        setup.addObject(page, MODELS_CLASS, TYPE, "llm", SERVER_NAME, serverName, MODEL, model, "contextSize", "4096",
            GROUPS, groups);
    }

    /**
     * Creates a page defining an embeddings model of {@link OpenAIStubServer#EMBEDDING_DIMENSIONS} dimensions.
     *
     * @param setup the test utilities
     * @param page the page to create
     * @param title the title of the page
     * @param serverName the AI server of the model
     * @param model the id of the model on the AI server
     * @param groups the groups whose members may use the model, comma separated
     */
    public static void addEmbeddingModel(TestUtils setup, EntityReference page, String title, String serverName,
        String model, String groups)
    {
        setup.createPage(page, "", title);
        setup.addObject(page, MODELS_CLASS, TYPE, "emb", SERVER_NAME, serverName, MODEL, model, "dimensions",
            String.valueOf(OpenAIStubServer.EMBEDDING_DIMENSIONS), "maximumParallelism", "1", GROUPS, groups);
    }
}
