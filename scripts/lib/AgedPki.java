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

import budget.pki.Certificates;
import budget.pki.Pki;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;

/**
 * For scripts/e2e-dist: PKI folders whose server certificate has few days left, or none. The pki tool gives a
 * certificate its whole lifetime from the moment it is made, so each folder's CA and server certificate are made
 * as of that lifetime ago, less the days asked for.
 * Usage: java -cp <the pki module's classpath> AgedPki.java (<folder> <days left>)...
 */
void main(String[] args) throws Exception {
    for (int i = 0; i < args.length; i += 2) {
        Duration left = Duration.ofDays(Long.parseLong(args[i + 1]));
        Clock then = Clock.offset(Clock.systemUTC(), left.minusDays(Certificates.SERVER_LIFETIME.getDays()));
        Pki pki = new Pki(Path.of(args[i]), then, new SecureRandom());
        pki.init();
        pki.issueServer();
    }
}
