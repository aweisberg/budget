# 10 Web client

User, 2026-12-14: "start working on a web app version of this. The only browser you should target is Safari because I will be connecting from iOS Safari and MacOS Safari. If we can continue the cert based auth that would be great ... The core should host the app and all I should need to do is navigate to the core. The web app should have complete parity with the terminal app. Everything you can do in one should be possible with the other."

A second generic renderer of the protocol in [05-protocol.md](05-protocol.md). Like the terminal client it knows nothing about budgets: every screen, form, text and workflow comes from the core, so a feature built once is in both clients.

## 1. Decisions

| Question | Decision | Why |
| --- | --- | --- |
| Browsers | Safari on iOS and on macOS, current versions only | The user's two devices. No fallbacks, prefixes or polyfills for anything else. |
| Language and tools | Plain HTML, CSS and JavaScript modules, as the browser runs them. No framework, no package manager, no build step, no third-party file. | The client is a renderer of four blocks and a form. A framework would be the largest thing in it, and the project takes no dependency it can do without. |
| Who serves it | The core, from files inside its own jar, on the port and origin of `/rpc` | "All I should need to do is navigate to the core." One origin also means no cross-origin rules to get right. |
| Who may load it | Whoever passes the checks `/rpc` has: the address filter, then mutual TLS 1.3 with a client certificate of the private CA (06) | The page is no more public than the data. Nothing is added to the protocol for signing in: no password, cookie or session. |
| State in the browser | None that outlives the tab: the stack of screens is the tab's history; nothing is written to local storage | 05 §2: every request stands alone. |
| Home Screen icon | Works as a Safari tab. Whether a Home Screen web app is given the client certificate is not established, so nothing depends on it; the page carries the tags that make "Add to Home Screen" look right, and the first gate tries it. | |

## 2. Certificates on the devices

The PKI tool issues a client certificate per device as it does per terminal install (`scripts/pki issue-client web-phone`). Nothing new is issued or stored by the core.

- **iPhone or iPad:** send `ca.pem` and `clients/<name>.p12` to the device (AirDrop). Opening each offers to install it as a profile (Settings, Profile Downloaded); the `.p12` asks for its password, the fixed `budget` (06 §1). Then Settings, General, About, Certificate Trust Settings: turn on full trust for "Budget Private CA". Safari then presents the identity when the core asks.
- **Mac:** add `ca.pem` to the login keychain and set it to Always Trust; open the `.p12` to add the identity. Safari asks once which identity to use for the core's address and remembers it.
- **The server certificate** already meets what Apple requires of one from a private CA: 825 days, a subject alternative name for each name in `pki.yaml`, the server-authentication usage, P-256 with SHA-256. The device must reach the core by one of those names.
- A lost device is handled as 06 §1 says: a new CA.

**The first try is on a trial core (WP-46).** `scripts/dev/run-core --pki <folder> --client <name> --lan` runs a development core with the user's own PKI folder, changing nothing in it, and listens on every address of the Mac, so a phone on the home network reaches it before anything is installed; the certificates put on the devices are the real ones and serve the install later (09 §5).

Not established before the build, and so tested first (gate G4): that iOS Safari presents a profile-installed identity on every request the page makes (`fetch`), not only on the first navigation; and what a Home Screen web app does.

## 3. What the core serves

- `GET /` answers the page; `GET /web/<file>` its scripts, style sheet and icons. The files are resources in the server's jar under `web/`, read once at start into a fixed table of path to bytes and media type: a path that is not in the table is 404, so no request reaches the file system.
- The checks come in this order, for `/rpc` and the files alike: peer address (403), a request made for another site (403), path (404), method (405; `HEAD` too). A path is compared as the request wrote it, with nothing decoded, so no encoding of a path reaches the table or `/rpc` (WP-46).
- Each answer carries `Cache-Control: no-cache` and an `ETag` that is the hash of its bytes, so an upgraded core's page is picked up on the next load and an unchanged one costs a 304.
- Each answer carries `Content-Security-Policy: default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; manifest-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'`, `X-Content-Type-Options: nosniff` and `Referrer-Policy: no-referrer`. The page has no inline script or style.
- **Requests made for another site are refused (new for `/rpc` too).** A client certificate is sent by the browser to the core whichever page asks, so a page of any other site open in the same Safari could otherwise call the core. `/rpc` already requires `Content-Type: application/json`, which a page of another origin cannot send without a preflight that the core never grants. As a second check, a request that carries an `Origin` header naming another origin than the one it was sent to, or `Sec-Fetch-Site` other than `same-origin` or `none`, is 403 and logged. The terminal client sends neither header and is unaffected. As built (WP-46): the origin a request was sent to is `https://` and its `Host`, compared without case and with `:443` the same as no port. A link to the core on a page of another site is refused with the rest (lead, WP-46): the address is typed or kept as a bookmark.
- A `download` is saved through a link to a `blob:` address that the page makes and follows once (WP-47). The policy has no directive that governs it and is not widened for it.
- Served requests are logged as `/rpc` is: client CN, path, status, duration, bytes.

## 4. Structure

```
web/
  index.html      the one page: a root element, the style sheet, the module
  app.css         layout and the semantic styles of 05 §5.1; light and dark from the system setting
  rpc.js          call(method, params): one fetch to /rpc; the only code that touches the network
  controller.js   the stack, UiResult's five nav values, the three merges, refresh, paging, marks
  layout.js       pure: which fields of a list a width shows, the size word for a width
  forms.js        pure: the state of the form that is open, and the values a submit sends
  files.js        a name's last part, what is too much for one call, base64 to and fro
  views.js        pure: a Screen or Form and the state beside it → a tree of plain nodes {tag, attrs, children}
  dom.js          turns that tree into elements and keeps them in step; the only code that touches the document
  keys.js         pure: the keys as the terminal names them, where one that moves takes the cursor
  input.js        keys, taps and gestures → the controller's operations
  main.js         wires them together
web/tests/        run by the system's JavaScriptCore; no browser
```

- `controller.js`, `layout.js` and `views.js` take values and return values, as their Python counterparts do, and are what the tests exercise. `dom.js`, `rpc.js` and `input.js` are thin.
- **Every text from the core is set as text, never as markup.** A bank's description is written by a stranger; no string from a `Cell`, label, message or option is ever parsed as HTML. `views.js` has no way to express raw markup, and a test holds that.
- The controller is a port of the terminal client's, not a rethink: the rules of 07 §3 for reload, going back, catching up after a reload, and paging hold here word for word.

## 5. Parity: what the terminal client does itself, and its equal here

Everything the core sends is drawn by construction. What a client adds of its own is this list, and each line is a requirement:

| Terminal client | Web client |
| --- | --- |
| `budget` opens `ui.home` | Loading the page calls `system.hello`, then `ui.home` |
| `budget import FILE...` | The `Import files` action and its `files` field, which opens the system's file picker for several files |
| `budget --version` | The help's last line: the core's version, which is the page's too since they ship as one, and the protocol (WP-48) |
| The stack; `q` or Esc goes back and reloads what it returns to | The same stack, mirrored in the tab's history: Back (the button, the edge swipe, Esc, `q`) pops it |
| Arrows, `j` `k`, paging keys, `g` `G`, Tab between lists | The same keys on a Mac. The cursor's row is shown once a key has needed it and is gone at the next click or touch, so a phone never sees one. While it is not shown, the first key that needs it (one that moves, Tab, Enter, Space, the key of an action for a row) only shows it where it is: nothing acts on a row the user cannot see marked. Where there is no further row the window scrolls. A row is no tab stop (WP-48). |
| Enter and an action's key | The same keys on a Mac, with the terminal's precedence; a held key acts once; `r` reloads. Every action is also a button, so nothing needs a keyboard |
| Screen actions in the footer, as many as fit | A toolbar: `primary` first and prominent, `previous` and `next` as chevrons beside the title (no sideways swipe: the swipe from the edge is Safari's Back, and the chevrons are enough; lead, WP-48), the rest in order up to 3 at `compact`, 6 at `regular` and all at `wide`, the others behind `More`; `destructive` in the warning colour |
| Row actions act on the cursor's row | Tap a row: the action keyed `enter`. Press and hold, or the `…` at the row's end: a menu of the row's actions, as a sheet that is its own step back. The `…` is there only where the menu has more than `enter`, and where the screen has no `enter` a tap opens the menu (WP-47). On a Mac the cursor row and the keys work as in the terminal. |
| Space marks rows of a `multi` list; selection actions act on the marks | A checkbox per row; while any is marked the selection actions are in a bar at the lower edge, and while none is they are in a row's menu, for that row (WP-47) |
| Forms: every field type of 05 §6, errors beside fields, Enter submits, Esc cancels | A sheet over the screen with the platform's control per type: number pad for `money`, month and date pickers, for `choice` the system's menu up to 10 options and beyond that a list that narrows as letters are typed and is picked from by a tap, or by Enter, which takes the first shown once something is typed and does not submit, a switch for `toggle`, the file picker for `file` and `files` (read in the page when chosen, refused there when more than one call takes, sent as base64). A form is its own step back: Cancel, Esc, Back and the swipe close it and nothing else. A form the core answers is drawn with new controls holding what the core sent (WP-47) |
| Esc puts a menu or the help away | The same, and a click or tap on the dimmed screen beside a row's menu, `More` or the help. Not beside a form: what was typed is not thrown away by a slip (WP-53) |
| A form with no fields confirms | A confirmation sheet; destructive ones say so in colour |
| `message` on the status line until the next call | A banner by level, until the next call or dismissed; on the sheet while one is open |
| `download` saved to the folder | Handed to Safari as a file download under the name the core gave |
| `refresh` (05 §5) | The same timer, stopped while a form is open or the tab is hidden, and run at once when the tab comes back |
| Paging by `more` near the end of what is loaded (05 §12) | The same, on scrolling near the end |
| Pinned totals and column header | From 640 pixels the title is one line and a table's header stays under it; the total rows that end a list stay at the lower edge, with the bar of marks above them. In two-line records only the first of those totals stays, so a phone keeps its screen for the rows (WP-48) |
| Lists: fields by priority as the width allows; two-line records when narrow | Two-line records under 640 CSS pixels; from there one column for each 160 pixels of width (130 until WP-53, when cells still wrapped), by priority, and the title always (WP-46: a page cannot measure text in a pure function, so the terminal's fitting by measured widths has no equal) |
| A column too narrow for its text cuts it | From 640 pixels a row is one line. A column is as wide as its longest text and is never cut or wrapped, unless the core calls it `elastic` (05 §5): those share the width the others leave, never under 6rem each, are cut with an ellipsis, and a cut cell says its whole text while the pointer rests on it. Two neighbouring columns stand one rem apart whichever way each is aligned. A table that is still wider than the window scrolls sideways in its own box, and while it does its header and total do not stay in view (WP-53; user, 2026-12-16: "Only merchant name and description should be allowed to not be fully displayed") |
| `stats` as a line, `meter` as a bar | Tiles; the meter as a bar under its text |
| Styles, kinds of transaction, `struck` | Colours with the same meanings; a real line through struck text |
| `size` from the width, reload on crossing a boundary | `compact` under 640 CSS pixels, `regular` under 1100, `wide` from there; the same reload |
| `?` lists the keys, each action with its `hint` beside its label (WP-54) | `?` on a Mac and a Help entry (the last of `More`, or the toolbar's last button) list every action of the screen, with its key where there is a keyboard. A row's menu, `More` and the help take the keys of the actions they list (WP-48) |
| The header marks the sorted column with an arrow; `o` opens the `Sort` form | A column's header is a button that takes the field's `sort` call, with its hint as the title; the sorted one has `aria-sort` and an arrow beside its title; under 640 pixels there is no header and `Sort` is the way (WP-55) |
| No equal | A tile's `hint` is its `title` (WP-55) |
| No equal: a terminal has no pointer at rest | An action's `hint` is its button's `title`, which shows while the pointer rests on it, and a line under its label in a row's menu, `More` and the help, which is where a phone reads it (WP-54) |
| Errors: a failed call says what was tried | The same in a banner; a failed handshake (no certificate, or one the core refuses) cannot reach the page at all, which the operations guide explains |
| Text mode (`budget import` piped) | No equal; it is a shell's feature, not a screen's |

`client.kind` is `web`.

## 6. Tests

- **Pure modules under JavaScriptCore** (`jsc -m`, part of macOS; no dependency): `scripts/check web`, a sixth suite of `scripts/check`.
  - `views`: every golden screen and form in `protocol/golden/` at the three sizes, rendered to the node tree and printed as indented text, compared with committed snapshots, as the terminal client's are. A second check over the same files: every action, field label, option and cell text the core sent appears in what was rendered or in the menu, so nothing is dropped silently. That check is the automated statement of parity.
  - `controller`: a scripted `call`, as in the terminal client's tests, for each `nav`, the three merges, reload and going back, refresh, paging, marks.
  - `layout`: fields for a width; size words.
- **The server's part** (Java): the table of files, the headers, 404 for anything else, and the refusal of another origin's request, against the server the tests already start.
- `main.js`, `input.js` and `dom.js` run in the tests against a stand-in for a window (`web/tests/fakedom.js`) and a scripted core (WP-46).
- **No browser in the committed suite.** Driving Safari needs a setting only the user can switch on and an identity in the user's keychain. What only a real Safari shows (the certificate, the pickers, gestures, the look) is checked by the user at the gates, from a list in the operations guide, and by the lead where a Safari under automation is available.
- The end-to-end test gains one step: it fetches `/` and each file the page names from the core it started, with the client certificate, and fails on anything but 200 with the right type.

## 7. Order of work

1. **WP-46, the thin slice:** the core serves the page; `rpc`, the controller's stack and `push`/`replace`/`pop`/`reload`, and the four blocks drawn read-only with row taps that navigate; the test harness and `scripts/check web`; the device steps in the operations guide. **Gate G4:** the user opens the core in Safari on the Mac and on the phone. This settles §2's open points before the rest is built on them.
2. **WP-47, everything that changes something:** forms of every field type, files, confirmations, all three action scopes, marks, messages, downloads, refresh, paging.
3. **WP-48, the two devices done properly:** keys on a Mac as in the terminal, touch menus and swipes, toolbar and overflow, sticky totals, the three sizes, light and dark, help, the parity check over every golden file. **Gate G5:** the user does on the phone what they do in the terminal.

## 8. Found in Safari on the installed core (WP-53)

- **A class name means one thing.** The meter of an overspent budget and the layer a sheet lies on were both `over`: one overspent budget on the screen stopped the window scrolling by wheel or trackpad and sent the meter to the window's corner. They are `overspent` and `layer`, and a test reads the style sheet for a rule that names both.
- **The lock on the window under a sheet is said on the root element by the page** (`data-sheet`), set and taken away with each drawing. No rule looks for a sheet with `:has()`, so the lock cannot outlive the sheet where a browser is late to look again.
- **The page alone places the window:** `history.scrollRestoration` is `manual`, and bringing a sheet's first field into view puts the window back where it was.
- **An error message** has its red bar and a bold "Error:"; its text is as any message's. (The rule that made it red and bold was the form field's, matching by accident.)
- **How the lead looks at the page:** Playwright's WebKit from a scratch environment outside the repository, against a development core on the samples. It is not Safari and is no test of the repository; what it cannot show (a phone, the keychain, a trackpad's momentum) is still the user's to try.
