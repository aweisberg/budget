# WP-18C handoff

Branch `wp/18c-client-polish`. Complete: every acceptance command passes. Client only: no Java, protocol or
golden file changed.

## Done
- **1. A total row is one line under 60 columns.** `views.list_lines`: in the two-line record layout a total
  row whose second line shows nothing is drawn as its first line alone. Three pinned totals take three lines.
  Group rows already took one line. Tests: `PinTest.test_under_60_columns_a_total_row_takes_one_line`,
  `ScrollTest.test_two_line_records_keep_three_totals_on_three_lines_under_the_cursor_row`.
- **2. The title line keeps the subtitle's end.** `views.title_lines`: a subtitle that does not fit beside the
  title goes on a line of its own under it, and one too long for its line is cut in the middle
  (`layout.truncate_middle`, which never splits a character). `views.body_height` is what `render` and `page`
  both use, so the body is one line shorter exactly when the subtitle took one. Tests: four in `ChromeTest`,
  two in `test_layout.WidthTest`.
- The tiny-terminal test of `ScrollTest` now has a long subtitle and three totals. `Base.run_keys` lets a
  failure inside the client end a healthy test: it used to look for "The client failed" in the frames, which a
  terminal of 10 columns cuts to "The clien…".
- **3. A cut title comes before the extras.** `layout.fit_columns` (the rule is its docstring and the
  paragraph below). `layout.roles` now returns only the fields a two-line record shows, as its docstring
  always said. Tests: four in `test_layout.FitTest`, three in `test_views.ColumnTest` over the golden lists
  (the rules list at 80, every transactions list at 80, every list at 140).
- **4. Forms (WP-18B's review).** Two things, both in `views.py`:
  - *A form taller than the terminal shows the whole field that has the focus.* `frame` takes the focus as a
    range of lines and scrolls just far enough to show it to its end (from its start if it is itself too
    tall). `FormState.box` gives it the field's lines, and for the last field the submit line with them.
    Before, the frame kept only the field's first line in view, so an open choice below the first screenful
    showed "type to narrow" and none of its options, a field's error could lie under the edge, and the submit
    line was never seen.
  - *A choice's hint is not cut.* `FormState.option_lines`: what does not fit the line beside the label goes
    on under it, indented by two (`layout.wrap` takes the width of a first line). A label too long for its
    column wraps the same way. A hint that fits is drawn as before.
  - Tests: `BoxTest` in `test_views.py` (six), `WrapTest.test_a_first_line_of_its_own_width`.
- **Second pass: a refused form opens on its first error.** `FormState.__init__`: the focus starts on the
  first field that has an error, and the frame (item 4) then shows that field with its error. Without a field
  error, a form answered again after a submit keeps the focus where it was; a form opened fresh starts on its
  first field. "The same form" is one whose fields have the same names, in order, as the form that was open.
  Tests: four in `test_app.FormTest` (a tall form refused on its last field; on two fields; a refusal with
  only a message; terminals of 1 to 8 rows and 10 to 50 columns), two in `test_views.BoxTest`.

## The column rule
Fields join in priority order while they fit beside a title of 20 columns (`TITLE_MIN`), each at its natural
width or at 30 (`FIELD_MAX`) if that is less; this is unchanged. Then the title comes before the extras: while
the title is cut and narrower than 40 columns (`TITLE_ENOUGH`), the shown field of lowest priority that a
two-line record leaves out (a `meta` field, or one with no role) is dropped. The fields a record shows (title,
value, subtitle, status) are never dropped for the title, so a list at 60 columns or more shows at least what
it shows under 60 whenever that fits. Spare width then goes, as before, to the title up to its natural width,
then to each shown field in priority order up to its natural width, and what is left to the title. So a list
whose title fits is drawn as before, and so is a list whose title already has 40 columns.

## Acceptance
1. `scripts/check`: pki 50, core 1168, server 82, tools 174, tui 198 (169 before), five `ok` lines, exit 0.
2. `scripts/dev/update-snapshots`: "snapshots unchanged".
3. `scripts/e2e`: "7 steps, ok", exit 0.
4. `git status --short`: empty.

Not committed: 1,500 random sessions (one to four lists with one, three or no totals, text between, subtitles
from none to 200 characters, 10 to 120 columns, 3 to 30 rows, random keys) and 3,000 random form states (1 to
100 columns, 1 to 30 rows) held these: no failure, every line the terminal's width, at most one cursor row
in a frame; and in each session's last frame the cursor row clear of the pinned lines and a subtitle on its
own line ending as the subtitle ends; in a form's box of 30 by 12 or more, the field with the focus drawn
exactly once.

## Next
- Nothing.

## Existing assertions changed
- `test_layout.FitTest.test_spare_width_goes_to_the_title_…`: its cases at 102 and 112 columns (a title of 20
  and 30 beside a `meta` field) are now cases of the new rule, in
  `test_a_cut_title_takes_width_before_a_field_that_a_record_leaves_out`.
- `test_layout.FitTest.test_roles_for_two_line_records`: `roles` no longer lists the `meta` field.
- `test_app.Base.run_keys` and the tiny-terminal test, as said under item 2.

## Decisions
- **A total row that says something on its second line keeps it.** The brief says a total row has nothing for
  its second line; where the core does send a subtitle or status in one, dropping it would hide what was sent,
  so only a second line that shows nothing is left out. The pins and the page count whatever lines there are.
- **A terminal too short for a second title line** (under five lines, where the body would be left with
  nothing) keeps the subtitle beside the title, cut in the middle to what is left of the line, so its end
  still shows.
- **The subtitle line starts at the first column**, under the title, muted as before.
- **The cut is in the middle of the text**, half of the width to each end, with spaces next to the ellipsis
  dropped. It does not look for the "·" separators.
- **Why 40 columns and not "while the title is cut" alone.** The brief's rule read literally drops every
  `meta` field of any list whose longest title is cut, at any width. At 140 columns that would take the Note
  column from the rules list (its conditions have 59 columns there and the two longest are cut) and the
  Description from a transactions list with one long name, which the brief's own test forbids ("at 140
  columns nothing that fitted before is dropped"). The other reading, a floor that depends on the terminal's
  width ("the fields 05 §7 names for that width": everything from 120 columns, the record's fields below),
  was tried on paper and jumps badly: the rules list would give its conditions 71 columns at 119 and 39 at
  120. A bound on the title itself needs no width class: a field that a record leaves out never costs a cut
  title its first 40 columns, and past 40 the title shares the line as before. At 80 columns the two readings
  give the same frames for every golden list.
- **The core's priority order is kept.** A record's field of lower priority than a dropped `meta` field does
  not take its place: on the rules list at 80 columns State (priority 6) is not shown after Decides and Names
  (4 and 5) are dropped, as it was not shown before. Showing it would cost the conditions 10 columns.
- **Which items of WP-18B are "for this package".** Its note has no heading for the lead; what it says the
  client draws is in "Review at 50, 80 and 140 columns". Taken from there: the rules list at 80 (item 3), the
  cut hints of the field choices, and the form that scrolls with the focus. Left alone, with the reason:
  - *Categories at 50 columns take two lines each* (name and count, then kind and state). That is the
    two-line record of 07 §3 doing what it says; only the core can shorten it, by sending the kind as `meta`.
  - *The name column of the categories list is mostly empty at 140.* 07 §3 gives the title the slack. Packing
    the columns to the left would change every list frame at 140 columns, which this brief rules out.
  - *The preview's statement text is under 30 columns at 80* beside a category change of 25: both are a
    record's fields, so the column rule leaves them.
  None of these needs a protocol change; the first needs a change in the core.
- **A confirmation too tall for the terminal** still shows its end (the submit line), as before.

## Snapshots that changed, and why
- Item 1, 50-column frames only: `demo.screen.*` (six files: the blank line after the total is gone and one
  more line of the screen shows), `screen.transactions.compact`, `.regular`, `.wide`, `.by-amount`, `.hidden`,
  `.statement-text`, `.statement-text-sorted`, `.long.top`, `.long.middle`, `.long.end` (three totals on three
  lines, so one more transaction shows).
- Item 2, 50-column frames only, each because its subtitle did not fit beside its title and is now whole on
  the second line, the body starting one line lower: `screen.import.withdrawn`, `screen.transaction.compact`,
  `.regular`, `.wide`, `.excluded`, `.excluded-by-rule`, `.removed`, `screen.transactions.category`,
  `.filter-submit`, `.hidden`, `.search-empty`, `.statement-text`, `.statement-text-sorted`, `.uncategorized`,
  `.uncategorized-empty`. No frame at 80 or 140 columns changed: every subtitle fits there.
- Item 3, 80-column frames only; no 140-column frame changed. Each is listed with what changed and how it
  reads:
  - `screen.rules.compact`, `.regular`, `.wide`: `#`, When, Sets; Decides and Names are gone and When has 42
    columns, not 26. Seven of the twelve conditions are whole (three before) and the other five show their
    first condition's value at least in part. Better for what the brief asks; what a rule decides is on its
    own screen. The five still cut are the ones longer than 42 (50 to 90 characters): Sets keeps its 30
    because a subtitle is a record's field. As the terminal widens, State joins at 84 columns, Decides comes
    back at 97, Names at 104 and Note at 121.
  - `screen.transactions.compact`, `.regular`, `.wide`, `.filter-submit`, `.hidden`, `.uncategorized`,
    `.long.top`, `.long.middle`, `.long.end`, `.regular.scrolled`: merchant, amount, category, date, the four
    of 05 §7; the Account column is gone and every merchant name is whole (seven of fifteen were cut in
    `.regular`). Better: these views are of one account, which the subtitle names. Account is back from 87
    columns.
  - `screen.transactions.statement-text`, `.statement-text-sorted`: the same, and every statement text is
    whole (ten of fifteen were cut). Better.
  - `screen.transactions.by-amount`: the same four columns; the one long name (a wire's description, 120
    characters) shows 42 columns, not 27. Neutral here, since the subtitle names the account. It shows the
    rule's weak side: one long title in a list of short ones drops the Account column for the whole list.
  - `screen.imports.compact`, `.regular`, `.wide`: File, State, Account; Received is gone and the three file
    names that were cut (by three or four characters, which hid "early" and "late") are whole. Mixed: the
    names read better, a whole column went for four characters, and the File column is now wider than it
    needs. Received is on the import's screen and comes back at 84 columns.
  - `rule.preview.edit-lets-go`: statement text, amount, category, date; the Merchant name column (13 wide) is
    gone and the statement text has 38 columns, not 23, two short of whole. Better: the statement text is what
    the rule's condition is read against.
  - Not changed at 80, though their title is cut: `rule.preview.compact`, `.regular`, `.wide`, `.many` and
    `.disabled`. They show no `meta` field at 80, so the title has nothing to take.
- Item 4:
  - The 50-column frame of the 22 snapshots that open the rule form (`rule.form.*`, the `rule.preview.*` that
    answer the form with an error, `rule.save.archived-category`, `rule.save.sets-nothing`): the options of
    the open Condition choice show their hints whole ("description  the / statement's text"), and the frame
    is scrolled so that the last option is its last line, which takes the form's first lines off the top. In
    `rule.preview.no-values` and `.unknown-field` the field's error is now in view; it was under the edge.
  - `txn.categorize.no-category`, at all three widths: the hint of "No decision (leave it to the rules)" is
    whole on a second line; it was cut ("no rule gi…"). At 50 columns the label wraps too. This is the one
    frame at 80 and 140 columns that changed for a reason other than item 3.
- Second pass, all three widths of eleven snapshots, each a form refused on a field that is not its first:
  the focus mark is on that field, a choice there is open, and the frame shows the field with its error.
  - `rule.preview.bad-values`, `.more-bad-values`, `.bad-conditions`: the first wrong value or condition has
    the focus. In `.bad-values` the 50-column frame showed none of its four errors and now shows the first;
    the 80-column frame shows the first two.
  - `rule.preview.bad-category`, `.archived-category`, `.unknown-category`, `.sets-nothing`,
    `rule.save.archived-category`, `rule.save.sets-nothing`: the Category choice is open with its error under
    its options; at 50 columns the error was under the edge.
  - `category.save.bad-kind-and-order`: the Kind choice is open with its error as the frame's last line; the
    error on Order, the field after it, is still under the edge until the focus moves there.
  - `demo.form`: the focus is on Date, which has the error, and the Note field is closed.
  - Not changed: refused forms whose error is on their first field (`category.save.blank-name`,
    `txn.categorize.no-category` and the like) and `rule.preview.no-values`, `.no-conditions` and
    `.unknown-field`, whose error is on Condition 1.

## For the lead
- 07 §3 "Fitting" could read: "for a `list`, the client adds fields in priority order while they fit the
  terminal width; a title that is cut takes width back from the `meta` fields, lowest priority first, until it
  has 40 columns; the `title` field gets the slack; text is truncated with an ellipsis."

## Open questions
- None that block. The lead may want to look at two frames before accepting the column rule: the imports
  list at 80 columns (Received gone for four characters of file name) and `screen.transactions.by-amount` at
  80 (one long name drops Account).
