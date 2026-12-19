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

import budget.core.model.AccountConfig;
import java.util.List;

/** {@code core.yaml} (09 §4). {@code assistant} is null when the file has no such entry: nothing is asked. */
public record CoreConfig(Listen listen, AddressFilter allowedNetworks, List<AccountConfig> accounts, Backup backup,
        Assistant assistant) {
    public CoreConfig {
        accounts = List.copyOf(accounts);
    }

    public record Listen(String host, int port) {}

    public record Backup(int hour, int keepDaily, int keepMonthly) {}

    /**
     * The program the core runs to ask Claude (06 §6), the model and the effort it is told to use, how long
     * one run may take, and the most transactions a job that categorises is about. The constants are what an
     * entry that leaves a key out comes to (09 §4).
     */
    public record Assistant(String program, String model, String effort, int timeoutSeconds, int maxTransactions) {
        public static final String MODEL = "opus";
        public static final String EFFORT = "high";
        public static final int TIMEOUT_SECONDS = 600;
        public static final int MAX_TRANSACTIONS = budget.core.app.Assistant.USUAL_TRANSACTIONS;
    }
}
