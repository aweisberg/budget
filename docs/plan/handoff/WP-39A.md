# WP-39A handoff: the mask takes an e-mail address

Branch `wp/39a-mask-email`, from `main` at c3965ed. There is no brief: the lead's message is the brief.

## Done

- `Mask.of` masks an e-mail address, or what a bank left of one, as the name mark `@`: a local part of one
  character or more (letters, digits and `._%+-`), the `@`, and whatever follows up to the next space, which
  may be nothing. The whole run is one mark. It runs after the name fields and the Zelle name and before the
  digits, so an address with digits in it is `@` and not `#@#`.
- The mask's own marks are no address: a `:`, a space or the start of the text before an `@` is no local part,
  and neither is `#`. So `INDN:@ CO ID:#`, `Zelle payment to @ Conf# #` and `BNF:@ ID:#` stay as they are, and
  masking a masked text still changes nothing.
- `Mask.mayHoldName` is also true for a text with a local part before an `@`.
- `MaskTest`: rows for an address whole, cut off after the `@` and in the domain, with digits, first and last
  in a text, two in one text, in brackets, as the value of `INDN:`, and the three masked forms unchanged; rows
  for `mayHoldName`; and the samples test now also says that some sample texts hold an address before masking.
- The real-data item `mask` counts an address left with the names, since it reads `mayHoldName`; its sentence
  says so. Not run by me.

## What changed outside the mask

- **No golden file and no snapshot changed.** The fixtures of the `suggest.*` golden cases (kinds, patterned)
  have no `@` in a text.
- The invented samples do: 42 rows of the Robinhood samples hold a run with an `@` after a local part, in
  four spellings. Two are a lower-case local part and a cut-off domain run into a state; the other
  two, 32 of the rows, are capitals before the `@` and two letters after it, which reads as a merchant "at"
  a place (see the decisions). All are masked now. `SuggestServiceTest` and `scripts/e2e` pass unchanged,
  since neither names such a text. A pattern whose key holds such a run now has `@` for it.

## Decisions

- **Whatever stands before an `@` and is of the local part's characters is taken**, also one character of
  punctuation (`-@`): the mark then takes more, never less.
- **`NAME@TOWN`**, a merchant written with an `@` for "at", is masked as an address is. The mask cannot tell
  them apart, and a pattern masked whole is left alone by a suggestion rather than sent.

## Open questions

None.

## Slowest test classes

Unchanged: `MaskTest` is under 0.1 s, and the core suite is as it was (30.7 s).
