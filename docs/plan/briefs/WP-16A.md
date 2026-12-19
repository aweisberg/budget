# WP-16A: Totals and headers stay on screen (G2 finding)

Branch: `wp/16a-pinned-totals`. Not `real-data`. Do not open `~/budget-data` or `~/budget-secrets`.

## Goal

At gate G2 the user browsed their own data and found that a long transactions list never shows its total. This is a defect, not only a layout choice: `views.render` scrolls just far enough to keep the cursor row visible, the cursor stops on the last data row, and the `total` row after it can therefore never be scrolled into view. The same holds for anything else that follows the last selectable row of a long screen. The user's requirement: **the total is always displayed at the bottom of whatever is being displayed.** This is a rendering rule of the terminal client; the core and the protocol do not change.

## Read

- `docs/design/07-tui.md` §3 and `docs/design/05-protocol.md` §5.2 (`group` and `total` rows)
- `tui/budget_tui/views.py`, `app.py`, `layout.py`, the tests and `tui/tests/snapshots/`
- `docs/plan/handoff/WP-15.md` and `WP-15A.md`

## Deliver

In the terminal client only:

1. **Pinned totals.** When the body of a screen is taller than the space for it, the `total` rows of the list the cursor is in (or, with no cursor, the last list on the screen that has any) stay on the last lines of the body, directly above the footer, and the rest scrolls above them. When everything fits, nothing changes: the total sits where it is today, at the end of its list.
2. **Pinned column header.** In the same situation the column header of that list stays on the first line of the body once it would otherwise scroll off, so the columns of a long list are always labelled. Two-line records (under 60 columns) have no header and pin only the total.
3. Scrolling, paging, Home and End, and "keep the cursor row visible" all work in the reduced space: the cursor row is never hidden behind a pinned line. On a terminal too short to hold a pinned header, a pinned total and at least one row, pin the total only, then nothing.
4. The pinned total keeps its style and its column alignment with the rows above it.
5. **Nothing is unreachable.** Whatever follows the last cursor row of a screen (a `text` block, a second list without a cursor) can be scrolled into view: moving down from the last cursor row scrolls the body to its end.

Keep the rule in one place, and keep `render` readable: if this is the moment to give the scrolling body its own small type or function, do that rather than threading more arguments through.

## Tests

- A list longer than the screen: the total is on the last body line at the top, in the middle and at the end of the scroll; the header is on the first body line once scrolled; the cursor row is always visible and never under a pinned line, through Down, PageDown, End, Home.
- A regression test for the defect: on a list longer than the screen, pressing Down or End until the cursor is on the last row shows the total; before this package it did not.
- A long screen whose last block has no cursor row: Down from the last cursor row reaches its last line.
- A list that fits: output identical to before (the existing snapshots for short screens must not change).
- A screen with two lists: the pinned total belongs to the list holding the cursor; Tab to the other list changes which total is pinned.
- Under 60 columns: total pinned, no header.
- Tiny terminals (down to 10 by 3) never raise and never draw a line wider than the terminal.
- New snapshots for a long golden transactions screen at 24 rows, scrolled to the top, the middle and the end, at 50, 80 and 140 columns. Regenerate with `scripts/dev/update-snapshots`; list which existing snapshots changed and why (only ones whose body did not fit should).

## Acceptance

1. `scripts/check` exits 0 with five summary lines.
2. `scripts/dev/update-snapshots` reports no change after your last commit.
3. `scripts/e2e` exits 0.
4. `git status --short` is empty afterwards.

## Out of scope

Any change to Java code, the protocol or the golden files; what the total contains (spending, income and transfers shown separately arrive with categorisation screens).

## Notes

- There are no size targets: aim for clean design and implementation.
