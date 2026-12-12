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

import org.apache.commons.lang3.StringUtils;

/**
 * The settings of the rewriting of the question of the context search, see {@link QuestionRewriter}.
 *
 * @param enabled whether the model rewrites the last message into search questions before the search
 * @param reasoningEffort the reasoning effort of the rewriting request, which replaces the one configured for the
 *     model, e.g. {@code none} for no thinking where the AI server supports it; {@code null} for the one of the model
 * @version $Id$
 * @since 1.0.2
 */
public record QuestionRewriting(boolean enabled, String reasoningEffort)
{
    /**
     * No rewriting.
     */
    public static final QuestionRewriting OFF = new QuestionRewriting(false, null);

    /**
     * @param enabled whether the model rewrites the last message into search questions before the search
     * @param reasoningEffort the reasoning effort of the rewriting request; blank for the one of the model
     */
    public QuestionRewriting
    {
        reasoningEffort = StringUtils.trimToNull(reasoningEffort);
    }

    /**
     * @param enable whether the model rewrites the last message into search questions
     * @return these settings, with the rewriting on or off
     */
    public QuestionRewriting withEnabled(boolean enable)
    {
        return new QuestionRewriting(enable, this.reasoningEffort);
    }
}
