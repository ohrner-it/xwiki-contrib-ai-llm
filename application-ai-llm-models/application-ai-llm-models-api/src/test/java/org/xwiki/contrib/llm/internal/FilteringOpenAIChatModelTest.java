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
import java.util.Optional;

import javax.inject.Named;
import javax.inject.Provider;

import org.junit.jupiter.api.Test;
import org.xwiki.contrib.llm.AbstractChatRequestFilter;
import org.xwiki.contrib.llm.ChatRequestFilter;
import org.xwiki.contrib.llm.GPTAPIConfigProvider;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectComponentManager;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.test.mockito.MockitoComponentManager;
import org.xwiki.user.UserReferenceSerializer;
import org.xwiki.user.group.GroupManager;

import com.xpn.xwiki.XWikiContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Component test for {@link FilteringOpenAIChatModel}.
 *
 * @version $Id$
 */
@ComponentTest
@ComponentList({ RequestHelper.class })
class FilteringOpenAIChatModelTest
{
    @MockComponent
    private HttpClientFactory httpClientFactory;

    @MockComponent
    private GroupManager groupManager;

    @MockComponent
    @Named("document")
    private UserReferenceSerializer<DocumentReference> userReferenceSerializer;

    @MockComponent
    private GPTAPIConfigProvider configProvider;

    @MockComponent
    private Provider<XWikiContext> contextProvider;

    @InjectComponentManager
    private MockitoComponentManager componentManager;

    /**
     * A filter that shows the filter it passes requests on to.
     */
    private static class FirstFilter extends AbstractChatRequestFilter
    {
        ChatRequestFilter next()
        {
            return getNext();
        }
    }

    /**
     * A filter of another type.
     */
    private static class SecondFilter extends AbstractChatRequestFilter
    {
        ChatRequestFilter next()
        {
            return getNext();
        }
    }

    @Test
    void getFilterReturnsTheFilterOfTheChainConnectedToTheFollowingOne() throws Exception
    {
        FirstFilter first = new FirstFilter();
        SecondFilter second = new SecondFilter();

        FilteringOpenAIChatModel model = createModel(List.of(first, second));

        assertSame(second, model.getFilter(SecondFilter.class).orElseThrow());
        assertSame(second, model.getFilter(FirstFilter.class).orElseThrow().next());
    }

    @Test
    void lastFilterPassesRequestsOnToTheAIServer() throws Exception
    {
        SecondFilter last = new SecondFilter();

        createModel(List.of(new FirstFilter(), last));

        assertEquals(OpenAIChatModel.class, last.next().getClass());
    }

    @Test
    void getFilterOfAMissingTypeIsEmpty() throws Exception
    {
        assertEquals(Optional.empty(), createModel(List.of(new FirstFilter())).getFilter(SecondFilter.class));
    }

    private FilteringOpenAIChatModel createModel(List<ChatRequestFilter> filters) throws Exception
    {
        return new FilteringOpenAIChatModel(new ModelConfiguration(), filters, this.componentManager);
    }
}
