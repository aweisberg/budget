# WP-16A handoff

Branch `wp/16a-pinned-totals`.

## Done
- `views.py`: the scrolling body has its own type, `Body`. `Body.of(screen, w, cursor, marked)` lays the blocks
  out; `window(scroll, height)` gives the lines to show and the scroll used; `pins(height)` says how many lines
  are pinned at each end; `page(height)` says how far a page key goes. `render` asks it for its lines and is
  otherwise the title, the footer and the boxes. `list_lines` marks the column header and the total rows that
  end the list (`BodyLine`, `Pin`); that is all a block has to say for the rule to apply to it.
- `app.py`: `move` takes the page from `views.page`; a key that cannot move the cursor scrolls the screen.
- Tests: `PinTest` in `test_views.py`, `ScrollTest` in `test_app.py` (each test of the brief), three snapshots
  of a long transactions screen (`screen.transactions.long.top`, `.middle`, `.end`, each at 50, 80 and 140
  columns by 24 rows).
- The defect test (`ScrollTest.test_down_to_the_last_row_shows_the_total`) was run against the client of
  `main` and fails there.
- Not committed: 1,500 random sessions (one to four lists with and without totals and cursors, text between
  and after, 40 to 120 columns, 3 to 30 rows, random keys) held these: no failure, every line the terminal's
  width, at most one cursor row, the total and the header of the cursor's list each drawn exactly once, the
  cursor row whole and on screen unless it is the last cursor row of the screen.

## Snapshots that changed, and why
- `screen.transactions.compact`, `.regular`, `.wide`: only their 50-column frame, whose body did not fit. The
  total is now on the last body line in place of the eleventh row's first line.
- `screen.transactions.regular.scrolled` (80 by 12 after End): the header is now on the first body line.
- No other snapshot changed. Other frames do not fit either and are the same as before: the demo screens
  (the total is in view, where it belongs), the import and transaction detail screens (no list with a total
  out of view), and `screen.transactions.by-amount` at 50 columns (only a blank line was cut off).

## Existing assertions changed
- `test_scrolling_keeps_the_cursor_visible`, second case: the header is now on the first body line and the
  cursor row under it (scroll 3, not 4).

## Acceptance
- `scripts/check`: pki 50, core 945, server 81, tools 174, tui 165 (141 before), exit 0.
- `scripts/dev/update-snapshots`: "snapshots unchanged".
- `scripts/e2e`: exit 0.
- `git status --short`: empty.

## Next
- Nothing.

## Decisions
- **Pinned in place.** A pinned line is drawn over the edge of the body only while its own place is outside
  it: the header once it has scrolled off the top and for as long as a line of its list shows under it, the
  totals until the scroll reaches them. So a total that is in view sits at the end of its list as before, and
  nothing is drawn twice.
- **Which total rows.** The total rows that end the list. A total row in the middle of a list scrolls with the
  rows around it. Under 60 columns a total row has an empty second line: it is not pinned, and blank lines at
  the very end of the body are dropped, so the total really is the last body line at the end of the scroll.
- **Which list.** The one holding the cursor, with or without totals. With no cursor on the screen, the last
  list that has total rows, header included; its total is pinned from the start, before the list has come
  into view. A long list with neither a cursor nor a total keeps nothing on screen.
- **Short terminals.** Header and totals are pinned when they leave room for one row (two lines under 60
  columns), else the totals alone, else nothing.
- **Keys.** A key moves the cursor within its list when it can. When it cannot (Up on the first row, Down on
  the last, any key on a screen without cursor rows) it scrolls the screen by the same amount. A whole page
  scrolls the screen along with the cursor, as before. Changed from WP-15: Home and End no longer scroll to
  the top and bottom of the screen in the same press; the first press goes to the end of the list (End shows
  the last row and the total), a second press goes on to the end of the screen.
- **Past the last cursor row.** `Body.window` keeps the cursor row in view, except that with the cursor on the
  last cursor row of the screen the body may be scrolled on to its end. The cursor row can then leave the
  screen when what follows is taller than the screen; moving the cursor brings it back. From the last row of
  a list that is not the last with a cursor, the screen scrolls until the cursor row is at the top.
- **Page.** The rows that fit between the pinned lines, less one so that pages overlap by a row. Under 60
  columns it counts two-line rows; before, it counted lines as rows and skipped half of them.
- **The long screen of the snapshots** is `screen.transactions.regular` with its 13 data rows three times over
  (ids made distinct), built in `test_snapshots.py`. No golden file changed. Its total and status line are
  still those of the 13 rows.
- No state was added: the stack still holds the cursor row id and the scroll offset.

## For the lead
- **What precedes the first cursor row** is not covered by the brief and is as before: it can be scrolled to
  only as far as the first cursor row stays on screen, and a pinned total now takes one line from that. The
  mirror of the rule for the last row (from the first cursor row the body may scroll to its start) is one
  condition in `Body.window`; it would also mean a screen with a tall head opens at its top with the cursor
  row below the fold.
- 07 §3 still says of the keys "PageUp, PageDown, Home, End scroll"; the two-press Home and End above are the
  only change to that.

## Follow-up: scroll back to the start (branch `wp/16b-scroll-to-start`)
The lead's answer to "what precedes the first cursor row": add the mirror rule.
- `Body.window`: with the cursor on the first cursor row of the screen the body may be scrolled back to its
  start, as from the last cursor row on to its end (`at_start` beside `at_end`). Nothing changed in `app.py`:
  Up, PageUp and Home on the first row already scrolled.
- A screen whose head is taller than its space opens at line 0 with the cursor row below the fold. Down moves
  the cursor to the second row and brings it into view; Up from there shows the first.
- Pinned lines in that state: the header is pinned only once its own place has scrolled off the top, so it
  is never drawn over the head. The total of the cursor's list is on the last body line from the start, as it
  already was for a list without a cursor that has not come into view.
- Only the first cursor row of the screen lets go: from the first row of a later list, Up scrolls until that
  row reaches the pinned total.
- Tests: `PinTest.test_what_precedes_the_first_cursor_row_can_be_scrolled_to`, three in `ScrollTest` (a tall
  head opens at its top; Up, PageUp and Home reach line 0 and Down brings the cursor row back; a later list
  holds on), and the tiny-terminal test now has a head and the upward keys.
- Snapshot changed: `screen.transaction.removed` at 50 and 80 columns, whose head (the notice and the detail)
  did not fit before the History list. It now opens at the notice; at 140 columns it fits and is unchanged.
- Acceptance: `scripts/check` pki 50, core 945, server 81, tools 174, tui 169, exit 0;
  `scripts/dev/update-snapshots` "snapshots unchanged"; `scripts/e2e` exit 0; `git status --short` empty.
- For the lead, 07 §3 keys: "Home and End go to the first and last row of the list; pressed again there they
  scroll the screen to its start or end. Up, Down, PageUp and PageDown do the same at the ends of the list."

## Open questions
- None that block.
