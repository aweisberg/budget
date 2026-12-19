/*
 * Copyright 2026 Ariel Weisberg
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package budget.core.view;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

/**
 * The protocol's Jackson configuration: snake_case names, absent optionals omitted, enums as lower-case words,
 * a plain {@link Cell} as a bare string, unknown request fields ignored, no coercion of scalars.
 */
public final class ProtocolJson {
    private final JsonMapper mapper;

    public ProtocolJson() {
        SimpleModule cells = new SimpleModule("cells")
                .addSerializer(Cell.class, new CellWriter())
                .addDeserializer(Cell.class, new CellReader());
        mapper = JsonMapper.builder()
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .changeDefaultPropertyInclusion(v -> JsonInclude.Value.construct(
                        JsonInclude.Include.NON_NULL, JsonInclude.Include.NON_NULL))
                .disable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS)
                .enable(EnumFeature.WRITE_ENUMS_TO_LOWERCASE)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .addModule(cells)
                .build();
    }

    public JsonNode readTree(String json) {
        return mapper.readTree(json);
    }

    public <T> T read(String json, Class<T> type) {
        return mapper.readValue(json, type);
    }

    public <T> T fromTree(JsonNode node, Class<T> type) {
        return mapper.treeToValue(node, type);
    }

    public JsonNode toTree(Object value) {
        return mapper.valueToTree(value);
    }

    public String write(Object value) {
        return mapper.writeValueAsString(value);
    }

    public JsonMapper mapper() {
        return mapper;
    }

    private static final class CellWriter extends ValueSerializer<Cell> {
        @Override
        public void serialize(Cell cell, JsonGenerator gen, SerializationContext ctxt) {
            if (cell.bare()) {
                gen.writeString(cell.text());
                return;
            }
            gen.writeStartObject();
            gen.writeStringProperty("text", cell.text());
            if (cell.style() != null) {
                gen.writeName("style");
                ctxt.writeValue(gen, cell.style());
            }
            if (cell.meter() != null) {
                gen.writeNumberProperty("meter", cell.meter());
            }
            gen.writeEndObject();
        }
    }

    private static final class CellReader extends ValueDeserializer<Cell> {
        @Override
        public Cell deserialize(JsonParser p, DeserializationContext ctxt) {
            JsonNode node = ctxt.readTree(p);
            if (node.isString()) {
                return Cell.of(node.stringValue());
            }
            if (!node.isObject() || !node.path("text").isString()) {
                return (Cell) ctxt.reportInputMismatch(this, "a cell is a string or an object with text");
            }
            JsonNode style = node.get("style");
            JsonNode meter = node.get("meter");
            return new Cell(node.get("text").stringValue(),
                    style == null ? null : ctxt.readTreeAsValue(style, Style.class),
                    meter == null ? null : ctxt.readTreeAsValue(meter, Double.class));
        }
    }
}
