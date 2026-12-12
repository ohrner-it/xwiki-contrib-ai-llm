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
package org.xwiki.contrib.llm.openai;

import java.util.Map;

import org.xwiki.stability.Unstable;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * The format the model must answer in, sent as {@code response_format}: e.g. {@code text}, {@code json_object} for
 * any JSON object, or {@code json_schema} for a JSON value that follows the given schema. Which types are supported
 * depends on the AI server; a server may ignore the format.
 *
 * @param type the type of the format, e.g. {@code json_schema}
 * @param jsonSchema the schema the answer must follow, for the type {@code json_schema}; {@code null} otherwise
 * @version $Id$
 * @since 1.0.2
 */
@Unstable
@JsonAutoDetect(creatorVisibility = JsonAutoDetect.Visibility.ANY)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ResponseFormat(String type, JsonSchema jsonSchema)
{
    /**
     * A JSON schema the answer of the model must follow.
     *
     * @param name the name of the schema
     * @param description what the answer is for, which the model may take into account, or {@code null}
     * @param schema the JSON schema, as a JSON object
     * @param strict whether the AI server must follow the schema exactly, which restricts the schema to what the
     *     server supports, or {@code null} for the default of the server
     */
    @JsonAutoDetect(creatorVisibility = JsonAutoDetect.Visibility.ANY)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record JsonSchema(String name, String description, Map<String, Object> schema, Boolean strict)
    {
    }
}
