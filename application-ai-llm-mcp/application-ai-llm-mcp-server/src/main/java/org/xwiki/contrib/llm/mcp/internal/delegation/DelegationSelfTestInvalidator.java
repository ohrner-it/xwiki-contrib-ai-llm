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

import java.util.List;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.xwiki.component.annotation.Component;
import org.xwiki.component.event.ComponentDescriptorAddedEvent;
import org.xwiki.component.event.ComponentDescriptorRemovedEvent;
import org.xwiki.component.manager.ComponentManager;
import org.xwiki.observation.AbstractEventListener;
import org.xwiki.observation.event.Event;

/**
 * Drops the result of the self-test of delegated MCP access whenever a component is registered or unregistered:
 * a newly installed extension may replace a component the rights checks rely on.
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component
@Named(DelegationSelfTestInvalidator.NAME)
@Singleton
public class DelegationSelfTestInvalidator extends AbstractEventListener
{
    /**
     * The name of the listener.
     */
    public static final String NAME = "org.xwiki.contrib.llm.mcp.internal.delegation.DelegationSelfTestInvalidator";

    // A provider: the self-test and its dependencies are created on the first component event, not with this listener.
    @Inject
    private Provider<DelegationSelfTest> selfTest;

    @Inject
    private ComponentManager componentManager;

    /**
     * Default constructor.
     */
    public DelegationSelfTestInvalidator()
    {
        super(NAME, List.of(new ComponentDescriptorAddedEvent(), new ComponentDescriptorRemovedEvent()));
    }

    @Override
    public void onEvent(Event event, Object source, Object data)
    {
        // While the JAR extensions of the farm are unloaded, the self-test may be gone before this listener. They are
        // unloaded in a single thread, so the self-test cannot go between the check and the lookup.
        if (this.componentManager.hasComponent(DelegationSelfTest.class)) {
            this.selfTest.get().invalidate();
        }
    }
}
