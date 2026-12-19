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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A form shown over the current screen (05 §6). No fields makes it a confirmation. */
public record Form(String title, List<Cell> text, List<Field> fields, Call submit, String submitLabel,
        @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean destructive) {
    public Form {
        Need.present(title, "form title");
        text = Need.listOrNull(text, "form text");
        fields = Need.list(fields, "form fields");
        Need.present(submit, "form submit");
        Need.present(submitLabel, "form submit_label");
        Set<String> names = new HashSet<>();
        for (Field f : fields) {
            Need.rule(names.add(f.name()), "form field names must be distinct");
        }
    }

    /**
     * {@code value} is a string, or a boolean for {@code toggle}; a {@code file} field has none.
     * {@code options} belong to {@code choice} fields only, which must have them.
     */
    public record Field(String name, String label, Type type, Object value, List<Option> options, boolean required,
            String error) {
        public enum Type { TEXT, CHOICE, TOGGLE, MONEY, MONTH, DATE, FILE, FILES }

        public Field {
            Need.present(name, "form field name");
            Need.present(label, "form field label");
            Need.present(type, "form field type");
            options = Need.listOrNull(options, "form field options");
            Need.rule((type == Type.CHOICE) == (options != null), "options belong to choice fields, which need them");
            Need.rule(value == null || switch (type) {
                case TOGGLE -> value instanceof Boolean;
                case FILE, FILES -> false;
                default -> value instanceof String;
            }, "form field value must be a string, a boolean for toggle, and absent for file and files");
        }
    }

    public record Option(String value, String label, String hint) {
        public Option {
            Need.present(value, "option value");
            Need.present(label, "option label");
        }
    }
}
