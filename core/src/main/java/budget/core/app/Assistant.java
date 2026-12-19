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

package budget.core.app;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/** Something that answers a question as Claude would (03 §7.1): the program, or what a test puts in its place. */
public interface Assistant {
    /** The models a form offers, as the program's {@code --model} takes them; core.yaml may name another. */
    List<String> MODELS = List.of("opus", "sonnet", "haiku", "fable");
    /** The efforts the program's {@code --effort} takes. */
    List<String> EFFORTS = List.of("low", "medium", "high", "xhigh", "max");

    /** The seconds one run may be given (03 §7.1). */
    Bounds SECONDS = new Bounds(1, 3600);
    /** How many transactions a job that categorises may be about. */
    Bounds TRANSACTIONS = new Bounds(1, 1000);
    /**
     * As many transactions as such a job is about until another number is chosen. Measured with the program:
     * about 100 took a minute and 400 did not answer in five, and it is as many as a person can be asked about
     * at once.
     */
    int USUAL_TRANSACTIONS = 100;

    /** The whole numbers from {@code least} to {@code most}. */
    record Bounds(int least, int most) {
        public boolean hold(long number) {
            return number >= least && number <= most;
        }
    }

    /**
     * What a job is made with: the model and the effort of each run, the time one run may take, and the most
     * transactions a job that categorises is about, the newest.
     */
    record With(String model, String effort, Duration limit, int most) {
        public With {
            Objects.requireNonNull(model, "model");
            Objects.requireNonNull(effort, "effort");
            Objects.requireNonNull(limit, "limit");
        }

        /** Whether the time limit and the number of transactions are ones that can be chosen. */
        public boolean bounded() {
            return limit.toMillis() % 1000 == 0 && SECONDS.hold(limit.toSeconds()) && TRANSACTIONS.hold(most);
        }
    }

    /** What a run is made with unless a form says otherwise: the values of core.yaml (09 §4). */
    With standard();

    /**
     * Asks, and waits for the answer.
     *
     * @param schema the JSON schema the answer is to follow
     * @param with the model and the effort of this run, and the time it may take
     * @return the structured answer, as JSON
     * @throws AssistFailed when there is no answer
     * @throws InterruptedException when the thread was interrupted, which is how asking is stopped
     */
    String ask(String system, String prompt, String schema, With with) throws AssistFailed, InterruptedException;
}
