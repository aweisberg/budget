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
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * {@code budget-core [--home <folder>] [--pki-dir <folder>]}. The home is {@code --home}, else {@code $BUDGET_HOME},
 * else {@code ~/Budget}. Certificates come from {@code --pki-dir} when given, else from the jar. Exit 2 when the core
 * refuses to start, 1 on an unexpected failure; either is said in full on standard error, which is the log of a
 * core that runs as a service. {@code budget-core --version} prints the version and starts nothing.
 */
public final class Main {
    static final String USAGE = "usage: budget-core [--home <folder>] [--pki-dir <folder>] | --version";

    private Main() {}

    record Options(Path home, Path pkiDir) {}

    static Options parse(List<String> args, Map<String, String> env, Path userHome) throws StartupException {
        Path home = null;
        Path pkiDir = null;
        for (int i = 0; i < args.size(); i++) {
            String arg = args.get(i);
            if ((arg.equals("--home") || arg.equals("--pki-dir")) && i + 1 < args.size()) {
                Path value = Path.of(args.get(++i));
                if (arg.equals("--home")) {
                    home = value;
                } else {
                    pkiDir = value;
                }
            } else {
                throw new StartupException(USAGE);
            }
        }
        if (home == null) {
            String fromEnv = env.get("BUDGET_HOME");
            home = fromEnv != null && !fromEnv.isBlank() ? Path.of(fromEnv) : userHome.resolve("Budget");
        }
        return new Options(home, pkiDir);
    }

    /**
     * The JDK server reads its timeouts once, when its classes load, from system properties: 60 seconds to receive
     * a request and run it, 60 to send the answer, 30 for an idle or newly accepted connection (the JDK default).
     * Values already set win. Also IPv4 only (06 §3), which the JDK likewise reads when its networking classes
     * load, after this; and a one-line log format.
     */
    static void defaults(Properties props) {
        props.putIfAbsent("java.net.preferIPv4Stack", "true");
        props.putIfAbsent("sun.net.httpserver.maxReqTime", "60");
        props.putIfAbsent("sun.net.httpserver.maxRspTime", "60");
        props.putIfAbsent("java.util.logging.SimpleFormatter.format", "%1$tFT%1$tT%1$tz %4$s %3$s: %5$s%6$s%n");
    }

    public static void main(String[] args) {
        if (List.of(args).equals(List.of("--version"))) {
            System.out.println(version());
            return;
        }
        defaults(System.getProperties());
        try {
            Options options = parse(List.of(args), System.getenv(), Path.of(System.getProperty("user.home")));
            PkiSource pki = options.pkiDir() == null ? PkiSource.Baked.load() : PkiSource.Directory.load(options.pkiDir());
            Core core = Core.start(options.home(), pki, Clock.systemDefaultZone());
            Runtime.getRuntime().addShutdownHook(new Thread(core::close, "budget-core-stop"));
            InetSocketAddress at = core.address();
            System.out.println(version() + " listening on https://" + at.getHostString() + ":"
                    + at.getPort() + RpcServer.PATH + ", home " + options.home());
        } catch (StartupException | IOException | RuntimeException e) {
            System.exit(failed(e, System.err));
        }
    }

    /** What {@code --version} prints, and how the line that says where the core listens begins. */
    static String version() {
        return "budget-core " + Core.VERSION;
    }

    /**
     * Says why the core did not start and gives the exit code: a refusal in its own sentence, with the stack
     * trace of what caused it if something did; anything else as its whole stack trace.
     */
    static int failed(Exception e, PrintStream err) {
        if (e instanceof StartupException) {
            err.println("budget-core: " + e.getMessage());
            if (e.getCause() != null) {
                e.getCause().printStackTrace(err);
            }
            return 2;
        }
        err.print("budget-core: ");
        e.printStackTrace(err);
        return 1;
    }
}
