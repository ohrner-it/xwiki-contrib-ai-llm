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

/**
 * Counts the rights checks that reach the delegation wrapper while a self-test runs, so that the self-test can tell
 * whether a rights API goes through the wrapper.
 *
 * @version $Id$
 * @since 1.0.2
 */
class DelegationSelfTestProbe
{
    private int checks;

    /**
     * Counts one rights check.
     */
    void count()
    {
        this.checks++;
    }

    /**
     * @return the number of rights checks counted so far
     */
    int getChecks()
    {
        return this.checks;
    }
}
