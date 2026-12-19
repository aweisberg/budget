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

/**
 * How a cell's text is emphasised (05 §5.1). {@code PAYMENT} to {@code EXCLUDED} are for the kind of a
 * transaction (03 §5.5); {@code STRUCK} is struck through, for what is listed and counts for nothing.
 */
public enum Style {
    NORMAL, MUTED, STRONG, ACCENT, GOOD, WARN, BAD, PAYMENT, TRANSFER, MONEY_IN, EXCLUDED, STRUCK
}
