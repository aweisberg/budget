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

import java.util.Base64;

/** A file the client saves (05 §4). */
public record Download(String name, String mediaType, String dataB64) {
    public Download {
        Need.present(name, "download name");
        Need.present(mediaType, "download media_type");
        Need.present(dataB64, "download data_b64");
    }

    public static Download of(String name, String mediaType, byte[] data) {
        return new Download(name, mediaType, Base64.getEncoder().encodeToString(data));
    }
}
