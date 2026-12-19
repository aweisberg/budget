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

package budget.core.view.screens;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import budget.core.model.ChangeKind;
import budget.core.model.FileStatus;
import budget.core.model.TxnOp;
import java.util.HashSet;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class LabelsTest {
    /**
     * A constant that is given no case does not compile, since the switches have no default. This is for
     * what the compiler lets through: a label left empty, and one given to two constants.
     */
    @Test
    void everyStatusChangeKindAndOpHasALabelOfItsOwn() {
        own(FileStatus.values(), s -> Labels.fileStatus(s).text());
        own(ChangeKind.values(), Labels::change);
        own(TxnOp.values(), Labels::op);
    }

    private static <E extends Enum<E>> void own(E[] constants, Function<E, String> label) {
        List<String> labels = List.of(constants).stream().map(label).toList();
        labels.forEach(l -> assertFalse(l.isBlank(), labels.toString()));
        assertEquals(labels.size(), new HashSet<>(labels).size(), labels.toString());
    }
}
