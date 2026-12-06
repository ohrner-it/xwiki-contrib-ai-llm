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
package org.xwiki.contrib.llm.mcp.internal.server;

import javax.inject.Named;
import javax.ws.rs.core.Response;

import org.xwiki.component.annotation.Component;
import org.xwiki.contrib.llm.mcp.DelegatedMCPResource;
import org.xwiki.rest.XWikiRestException;

/**
 * Default implementation of {@link DelegatedMCPResource}: the MCP endpoint that runs each request as the AI user
 * on behalf of the caller, served while delegated access is configured (see {@link AbstractMCPResource}).
 *
 * @version $Id$
 * @since 1.0.2
 */
@Component
@Named("org.xwiki.contrib.llm.mcp.internal.server.DefaultDelegatedMCPResource")
public class DefaultDelegatedMCPResource extends AbstractMCPResource implements DelegatedMCPResource
{
    @Override
    protected boolean isDelegated()
    {
        return true;
    }

    @Override
    public Response handleGetOAuthMetadata(String wikiName) throws XWikiRestException
    {
        return super.handleGetOAuthMetadata(wikiName);
    }

    @Override
    public void handlePost(String wikiName) throws XWikiRestException
    {
        delegateToMcp(wikiName);
    }

    @Override
    public void handleGet(String wikiName) throws XWikiRestException
    {
        delegateToMcp(wikiName);
    }

    @Override
    public void handleDelete(String wikiName) throws XWikiRestException
    {
        delegateToMcp(wikiName);
    }
}
