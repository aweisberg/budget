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
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * An assistant a test holds: it keeps what it is asked, and answers when the test says what. Nothing here
 * waits for time to pass: a question is waited for until it is asked, and an answer until it is given.
 */
public final class HeldAssistant implements Assistant {
    /** What a run is made with where no form chose. */
    public static final With STANDARD = new With("opus", "high", Duration.ofSeconds(600), USUAL_TRANSACTIONS);

    /** {@link #STANDARD} with another model and effort. */
    public static With with(String model, String effort) {
        return new With(model, effort, STANDARD.limit(), STANDARD.most());
    }

    public record Question(String system, String prompt, String schema, With with) {}

    private final BlockingQueue<Question> questions = new LinkedBlockingQueue<>();
    private final BlockingQueue<Object> answers = new LinkedBlockingQueue<>();

    @Override
    public With standard() {
        return STANDARD;
    }

    @Override
    public String ask(String system, String prompt, String schema, With with)
            throws AssistFailed, InterruptedException {
        questions.add(new Question(system, prompt, schema, with));
        return switch (answers.take()) {
            case AssistFailed failed -> throw failed;
            case RuntimeException failed -> throw failed;
            case Object answer -> (String) answer;
        };
    }

    /** The next question, once it is asked. */
    public Question question() {
        try {
            Question q = questions.poll(30, TimeUnit.SECONDS);
            if (q == null) {
                throw new AssertionError("nothing was asked");
            }
            return q;
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    /** Whether nothing was asked that {@link #question} has not taken. */
    public boolean unasked() {
        return questions.isEmpty();
    }

    /** What the question being asked, or the next one, is answered: the structured answer as JSON. */
    public void answer(String json) {
        answers.add(json);
    }

    /** The same for a question that fails, with an {@link AssistFailed} or with what a fault would throw. */
    public void fail(Exception failure) {
        answers.add(failure);
    }
}
