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

package budget.pki;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** {@code pki [--dir <folder>] init | issue-server | issue-client <name> | show}. */
public final class Main {
    static final String USAGE = "usage: pki [--dir <folder>] init | issue-server | issue-client <name> | show";
    static final String DIR_ENV = "BUDGET_PKI_DIR";

    private final Map<String, String> env;
    private final Path home;
    private final Clock clock;
    private final SecureRandom random;
    private final PrintStream out;
    private final PrintStream err;

    public Main(Map<String, String> env, Path home, Clock clock, SecureRandom random, PrintStream out, PrintStream err) {
        this.env = env;
        this.home = home;
        this.clock = clock;
        this.random = random;
        this.out = out;
        this.err = err;
    }

    public static void main(String[] args) {
        Main main = new Main(System.getenv(), Path.of(System.getProperty("user.home")), Clock.systemUTC(),
                new SecureRandom(), System.out, System.err);
        System.exit(main.run(args));
    }

    public int run(String... args) {
        try {
            String dir = null;
            List<String> words = new ArrayList<>();
            for (int i = 0; i < args.length; i++) {
                if (args[i].equals("--dir")) {
                    if (dir != null || i + 1 >= args.length || args[i + 1].isEmpty()) {
                        throw new PkiException(USAGE);
                    }
                    dir = args[++i];
                } else {
                    words.add(args[i]);
                }
            }
            Pki pki = new Pki(folder(dir), clock, random);
            String command = words.isEmpty() ? "" : words.get(0);
            int arity = command.equals("issue-client") ? 2 : 1;
            if (words.size() != arity) {
                throw new PkiException(USAGE);
            }
            switch (command) {
                case "init" -> pki.init();
                case "issue-server" -> pki.issueServer();
                case "issue-client" -> pki.issueClient(words.get(1));
                case "show" -> pki.show().forEach(out::println);
                default -> throw new PkiException(USAGE);
            }
            out.flush();
            return 0;
        } catch (PkiException e) {
            err.println("pki: " + e.getMessage());
            return 2;
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            err.println("pki: failed: " + e);
            return 1;
        }
    }

    private Path folder(String dir) throws PkiException {
        try {
            if (dir != null) {
                return Path.of(dir);
            }
            String fromEnv = env.get(DIR_ENV);
            if (fromEnv != null && !fromEnv.isEmpty()) {
                return Path.of(fromEnv);
            }
            return home.resolve("budget-secrets").resolve("pki");
        } catch (InvalidPathException e) {
            throw new PkiException("not a folder path: " + e.getInput());
        }
    }
}
