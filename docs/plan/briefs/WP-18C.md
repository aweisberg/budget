# WP-18C: Client polish for narrow terminals and forms

Branch: `wp/18c-client-polish`. Not `real-data`. Do not open `~/budget-data` or `~/budget-secrets`.

## Goal

The categorisation screens showed a few places where the terminal client draws a correct screen badly. This package fixes them in the client only; the core, the protocol and the golden files do not change.

## Read

- `docs/design/07-tui.md` §3
- `docs/plan/handoff/WP-16A.md`, `WP-18A.md` ("Snapshots at 50, 80 and 140 columns"), `WP-18B.md` (the same section)
- `tui/budget_tui/views.py`, `layout.py`, `app.py`, the tests and `tui/tests/snapshots/`

## Deliver

1. **A total row is one line under 60 columns.** In the two-line record layout a `total` row (and a `group` row) has nothing for its second line, so it takes one line, pinned or not. Three pinned totals then take three lines, not five.
2. **The title line never loses the subtitle's end.** When the title and subtitle do not fit on one line, the subtitle goes on a line of its own under the title; if it is still too long it is shortened in the middle, keeping its start and its end (the end holds the filters: "· statement text", "· with hidden"). The body gives up the line only when it is needed.
3. **A list's title column is not starved.** At 80 columns the rules list shows its conditions (the `title` field) cut to 26 characters while a lower field beside it is given 30, because the title is given a small share before the other fields join. Change the column fitting in `layout.py` so that a truncated title takes width before lower-priority fields are added or widened: lower fields are dropped, lowest priority first, while the title is cut and the list still shows the fields 05 §7 names for that width (for the transactions list at 80 columns: merchant, amount, category, date). State the rule you settle on in one paragraph in the handoff note and in the docstring; it must stay one rule for every list, with no knowledge of any screen. Look at every list snapshot at 80 and 140 columns before and after and list the ones that change, saying for each whether it reads better.
4. **Items listed for this package in `docs/plan/handoff/WP-18B.md`** under the heading for the lead about what the client draws badly, where they can be fixed without changing the protocol. If one needs a protocol change, leave it and say so.
5. Paging, pinned lines and "nothing is unreachable" (WP-16A) keep working with the changed heights: the page size and the pins count the real lines.

## Tests

- Under 60 columns: a list with three total rows shows each on one line; pinned, they take three lines; the cursor row is never under them.
- Column fitting: the rules list at 80 columns shows its conditions whole or nearly so; the transactions list at 80 columns keeps merchant, amount, category and date; at 140 columns nothing that fitted before is dropped; a list whose title fits is drawn as before.
- Title: fits on one line (unchanged output); needs two lines; needs shortening; a terminal three lines tall still draws without raising.
- Every existing snapshot whose frame changes is listed in the handoff note with the reason; frames at 80 and 140 columns change only where the subtitle did not fit.
- Tiny terminals (down to 10 by 3) never raise and never draw a line wider than the terminal.

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-snapshots` reports no change after your last commit.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards.

## Out of scope

Any change to Java code, the protocol or the golden files.

## Notes

- There are no size targets: aim for clean design and implementation.
