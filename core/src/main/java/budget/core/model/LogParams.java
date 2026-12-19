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

package budget.core.model;

import java.util.Arrays;

/** The parameters of a log line. */
public final class LogParams {
    private LogParams() {}

    /**
     * The parameters as text, which is how every log line passes them. A logger formats a number it is
     * given with the digits grouped as the machine's locale groups them, so {@code change {0}} would read
     * {@code change 1,234} from the thousandth change on; as text it reads {@code change 1234} everywhere.
     */
    public static Object[] plain(Object... params) {
        return Arrays.stream(params).map(String::valueOf).toArray();
    }
}
