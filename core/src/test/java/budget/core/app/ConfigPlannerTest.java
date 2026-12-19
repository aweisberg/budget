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

import static org.junit.jupiter.api.Assertions.assertEquals;

import budget.core.app.ConfigDocument.CategoryEntry;
import budget.core.app.ConfigPlan.CategoryChange;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import budget.core.classify.InventedCategory;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The check that no planned change takes a name another category still has. What the planner works out from
 * a file never does, which {@code ConfigApplyServiceTest} shows for names that change places; so the changes
 * here are written by hand.
 */
class ConfigPlannerTest {
    private static final Category FOOD = saved(1, "Food");
    private static final Category FUEL = saved(2, "Fuel");
    private static final Category FUN = saved(3, "Fun");
    private static final List<Category> SAVED = List.of(FOOD, FUEL, FUN);

    private static Category saved(long id, String name) {
        return InventedCategory.of(id, name, CategoryKind.EXPENSE);
    }

    private static CategoryEntry named(String name) {
        return new CategoryEntry(new CategorySpec(name, "Group", CategoryKind.EXPENSE, 0), false);
    }

    private static CategoryChange renamed(Category was, String name) {
        return new CategoryChange.Alter(was, named(name));
    }

    private static Optional<String> refused(CategoryChange... changes) {
        return ConfigPlanner.takesAHeldName(SAVED, List.of(changes)).map(CategoryEntry::name);
    }

    @Test
    void twoCategoriesThatTakeEachOthersNamesAreRefusedAtTheFirst() {
        assertEquals(Optional.of("Fuel"), refused(renamed(FOOD, "Fuel"), renamed(FUEL, "Food")));
        assertEquals(Optional.of("FOOD"), refused(renamed(FUEL, "FOOD"), renamed(FOOD, "fuel")));
    }

    @Test
    void aChainIsRefusedWhereItTakesANameItsHolderHasNotLeftYet() {
        assertEquals(Optional.of("Fuel"), refused(renamed(FOOD, "Fuel"), renamed(FUEL, "Fares")));
        assertEquals(Optional.empty(), refused(renamed(FUEL, "Fares"), renamed(FOOD, "Fuel")));
        assertEquals(Optional.of("Fun"), refused(renamed(FUEL, "Fares"), renamed(FOOD, "Fuel"), renamed(FUEL, "Fun")));
    }

    @Test
    void aNewCategoryCannotHaveANameThatIsHeldAlsoByAnArchivedOne() {
        assertEquals(Optional.of("fun"), refused(new CategoryChange.Archive(FUN), new CategoryChange.Add(named("fun"))));
        assertEquals(Optional.of("Fares"), refused(new CategoryChange.Add(named("Fares")), renamed(FUN, "Fares")));
        assertEquals(Optional.empty(), refused(renamed(FUN, "Fares"), new CategoryChange.Add(named("Fun"))));
    }

    @Test
    void whatTakesNoOthersNameIsNotRefused() {
        assertEquals(Optional.empty(), refused());
        assertEquals(Optional.empty(), refused(renamed(FOOD, "FOOD"), renamed(FUEL, "Fuel"),
                new CategoryChange.Add(named("Fares")), new CategoryChange.Archive(FUN)));
    }
}
