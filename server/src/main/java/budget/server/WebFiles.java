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

package budget.server;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The web client's page and its files (10 §3): the {@code web/} resources of the jar, read once into a table
 * of request path to bytes, media type and entity tag. A request is answered from the table or not at all, so
 * no path that a request names is ever looked for in a folder.
 */
public final class WebFiles {
    /** The files of {@code web/} in the repository, apart from its tests; the page is the first. */
    static final List<String> NAMES = List.of("index.html", "app.css", "controller.js", "dom.js", "files.js",
            "forms.js", "icon.png", "input.js", "keys.js", "layout.js", "main.js", "rpc.js", "views.js");
    static final String PAGE = "/";
    static final String FOLDER = "/web/";

    /** The media types the files need, by the ending of their names, and no others. */
    private static final Map<String, String> TYPES = Map.of(
            "html", "text/html; charset=utf-8",
            "css", "text/css; charset=utf-8",
            "js", "text/javascript; charset=utf-8",
            "png", "image/png");

    /** One file as it is answered. The tag is the hash of the bytes, in the quotes an {@code ETag} has. */
    record Entry(byte[] bytes, String type, String tag) {}

    private final Map<String, Entry> byPath;

    private WebFiles(Map<String, Entry> byPath) {
        this.byPath = Map.copyOf(byPath);
    }

    /** The files this build holds: the page under {@code /} and each other file under {@code /web/}. */
    public static WebFiles load() throws StartupException {
        Map<String, Entry> byPath = new LinkedHashMap<>();
        for (String name : NAMES) {
            byte[] bytes;
            try (InputStream in = WebFiles.class.getResourceAsStream(FOLDER + name)) {
                if (in == null) {
                    throw new StartupException("this build has no " + FOLDER.substring(1) + name
                            + ", a file of the web client: build the core again");
                }
                bytes = in.readAllBytes();
            } catch (IOException e) {
                throw new StartupException("cannot read " + FOLDER.substring(1) + name + " of this build: "
                        + e.getMessage(), e);
            }
            String type = TYPES.get(name.substring(name.lastIndexOf('.') + 1));
            if (type == null) {
                throw new IllegalStateException("no media type for " + name);
            }
            byPath.put(byPath.isEmpty() ? PAGE : FOLDER + name, new Entry(bytes, type, tag(bytes)));
        }
        return new WebFiles(byPath);
    }

    /** The file answered at exactly this path, or null. */
    Entry at(String path) {
        return byPath.get(path);
    }

    Set<String> paths() {
        return byPath.keySet();
    }

    private static String tag(byte[] bytes) {
        try {
            return '"' + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)) + '"';
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
