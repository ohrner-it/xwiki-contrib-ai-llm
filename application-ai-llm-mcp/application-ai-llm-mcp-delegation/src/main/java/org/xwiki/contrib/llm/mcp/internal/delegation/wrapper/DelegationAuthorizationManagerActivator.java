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
package org.xwiki.contrib.llm.mcp.internal.delegation.wrapper;

import java.util.List;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import org.xwiki.component.annotation.Component;
import org.xwiki.observation.AbstractEventListener;
import org.xwiki.observation.event.Event;
import org.xwiki.security.authorization.AuthorizationManager;

/**
 * Creates the authorization manager of delegated access as soon as its extension is loaded: XWiki creates every event
 * listener when it is registered, and with it the components the listener needs. Only a created component is disposed
 * when it is unregistered, and disposing {@link DelegationAuthorizationManager} registers XWiki's authorization manager
 * again; otherwise, an extension reloaded without a restart would leave no authorization manager when it is unloaded
 * the next time. The listener listens to no event.
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component
@Named(DelegationAuthorizationManagerActivator.NAME)
@Singleton
public class DelegationAuthorizationManagerActivator extends AbstractEventListener
{
    /**
     * The name of the listener.
     */
    public static final String NAME =
        "org.xwiki.contrib.llm.mcp.internal.delegation.wrapper.DelegationAuthorizationManagerActivator";

    // Injected only to create it, see the class comment.
    @Inject
    private AuthorizationManager authorizationManager;

    /**
     * Default constructor.
     */
    public DelegationAuthorizationManagerActivator()
    {
        super(NAME, List.of());
    }

    @Override
    public void onEvent(Event event, Object source, Object data)
    {
        // Listens to no event.
    }
}
