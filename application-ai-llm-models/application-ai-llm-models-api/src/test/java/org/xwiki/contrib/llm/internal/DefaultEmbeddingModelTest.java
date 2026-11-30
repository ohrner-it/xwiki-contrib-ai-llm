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
package org.xwiki.contrib.llm.internal;

import java.util.List;

import javax.inject.Named;
import javax.inject.Provider;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.xwiki.component.manager.ComponentManager;
import org.xwiki.contrib.llm.EmbeddingModel.EmbeddingPurpose;
import org.xwiki.contrib.llm.GPTAPIConfigProvider;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectComponentManager;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.test.mockito.MockitoComponentManager;
import org.xwiki.user.UserReferenceSerializer;
import org.xwiki.user.group.GroupManager;

import com.xpn.xwiki.XWikiContext;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

/**
 * Unit test for {@link DefaultEmbeddingModel}.
 *
 * @version $Id$
 */
@ComponentTest
class DefaultEmbeddingModelTest
{
    private static final String SERVER = "server";

    private static final String MODEL = "embedding-model";

    @InjectComponentManager
    private MockitoComponentManager componentManager;

    @MockComponent
    private GroupManager groupManager;

    @MockComponent
    @Named("document")
    private UserReferenceSerializer<DocumentReference> userReferenceSerializer;

    @MockComponent
    private GPTAPIConfigProvider configProvider;

    @MockComponent
    private Provider<XWikiContext> contextProvider;

    @MockComponent
    @Named("context")
    private Provider<ComponentManager> contextComponentManagerProvider;

    @Mock
    private GPTAPIServer server;

    private DefaultEmbeddingModel model;

    @BeforeEach
    void setUp() throws Exception
    {
        when(this.contextComponentManagerProvider.get()).thenReturn(this.componentManager);
        this.componentManager.registerComponent(GPTAPIServer.class, SERVER, this.server);
        ModelConfiguration configuration = new ModelConfiguration();
        configuration.setServerName(SERVER);
        configuration.setModel(MODEL);
        configuration.setEmbeddingIndexPrefix("passage: ");
        configuration.setEmbeddingQueryPrefix("query: ");
        this.model = new DefaultEmbeddingModel(configuration, this.componentManager);
    }

    @Test
    void getTextToEmbedAddsThePrefixOfThePurpose()
    {
        assertEquals("passage: text", this.model.getTextToEmbed("text", EmbeddingPurpose.INDEX));
        assertEquals("query: text", this.model.getTextToEmbed("text", EmbeddingPurpose.QUERY));
        assertEquals("text", this.model.getTextToEmbed("text", EmbeddingPurpose.OTHER));
    }

    @Test
    void embedSendsTheTextToEmbed() throws Exception
    {
        double[] embedding = { 0.5, 0.25 };
        when(this.server.embed(MODEL, List.of("query: question"))).thenReturn(List.of(embedding));

        assertArrayEquals(embedding, this.model.embed("question", EmbeddingPurpose.QUERY));
    }
}
