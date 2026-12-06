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

import javax.inject.Provider;

import org.junit.jupiter.api.Test;
import org.xwiki.component.event.ComponentDescriptorRemovedEvent;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectComponentManager;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.test.mockito.MockitoComponentManager;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link DelegationSelfTestInvalidator}.
 *
 * @version $Id$
 */
@ComponentTest
class DelegationSelfTestInvalidatorTest
{
    @InjectMockComponents
    private DelegationSelfTestInvalidator invalidator;

    @InjectComponentManager
    private MockitoComponentManager componentManager;

    @MockComponent
    private DelegationSelfTest selfTest;

    @MockComponent
    private Provider<DelegationSelfTest> selfTestProvider;

    @Test
    void aComponentEventDropsTheResultOfTheSelfTest()
    {
        when(this.selfTestProvider.get()).thenReturn(this.selfTest);

        this.invalidator.onEvent(new ComponentDescriptorRemovedEvent(), null, null);

        verify(this.selfTest).invalidate();
    }

    @Test
    void aComponentEventAfterTheSelfTestWasUnregisteredIsIgnored()
    {
        // As while the JAR extensions of the farm are unloaded: the self-test is gone before this listener.
        this.componentManager.unregisterComponent(DelegationSelfTest.class, "default");

        this.invalidator.onEvent(new ComponentDescriptorRemovedEvent(), null, null);

        verifyNoInteractions(this.selfTestProvider);
    }
}
