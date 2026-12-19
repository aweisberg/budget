# Running the core

How to install the core on the always-on Mac and keep it running. Commands are typed in this repository's
folder unless a path says otherwise. `<always-on-mac>.local` stands for that Mac's own name (System Settings,
General, Sharing, Local hostname).

## What each Mac needs

- **The always-on Mac**: this repository, JDK 25 with its `jmods` folder (Oracle's has it), and Python 3.15
  (`pyenv install 3.15`) for the scripts. Once installed, the core itself needs none of them: it carries its own
  Java runtime.
- **Each Mac with the client**: this repository and Python 3.15. The system Python is too old and is not used.
  The terminal client is made for a window of 140 columns or more. In a narrower one it still runs: it says
  once how wide it is made for, and what does not fit is cut at the right edge.
- The account on the always-on Mac must be logged in for the core to run: it is a launchd agent of that
  account, started at login. Turn on automatic login so that it comes back after a restart. A Mac that sits at
  the login window would need a LaunchDaemon instead, and that is not built.

## Getting this repository onto another Mac

Clone it from wherever you keep it. Between two Macs of yours it also travels as one file, with no server in
between. On the Mac that has it:

```
git bundle create ~/budget.bundle main
```

Copy `budget.bundle` to the other Mac (AirDrop or a USB stick), then there:

```
git clone ~/budget.bundle ~/repos/budget
```

For a later version, make the bundle again, copy it, and on the other Mac run `git pull ~/budget.bundle main`
in the repository.

## First install, on the always-on Mac

1. Make the certificate authority. It goes to `~/budget-secrets/pki`, which must stay out of any git folder.

   ```
   scripts/pki init
   ```

2. Edit `~/budget-secrets/pki/pki.yaml`: every name a client will use to reach the core, the first being the
   one clients use by default, and a name for each client.

   ```yaml
   server:
     names: [<always-on-mac>.local, localhost]
     port: 8443
   clients: [tui-always-on, tui-laptop]
   ```

3. Issue the server's certificate and one for each client.

   ```
   scripts/pki issue-server
   scripts/pki issue-client tui-always-on
   scripts/pki issue-client tui-laptop
   ```

4. Check, build and install. Commit first: the build records the commit it was made from, and `install-core`
   refuses one made from uncommitted changes.

   ```
   scripts/check
   scripts/build-dist
   scripts/install-core
   ```

   `install-core` copies the build to `~/Library/Application Support/BudgetCore`, removes `dist/budget-core`
   (it holds a copy of the server's key, and every install starts from a new build), makes `~/Budget` with a
   starter `core.yaml`, starts the core, and waits until it answers. The core now starts at every login and is
   started again if it stops. macOS lists it as a background item (System Settings, General, Login Items):
   leave it switched on.

5. **The firewall prompt.** If the macOS firewall is on, the first start asks whether `java` may accept
   incoming connections. Allow it: otherwise only a client on the always-on Mac itself can connect. If the
   prompt was dismissed, allow `java` in System Settings, Network, Firewall, Options. It may ask again after an
   upgrade.

6. Look at `~/Budget/core.yaml`. The accounts in it are the four the core knows how to read; an account's `id`
   is permanent once it has transactions. After changing the file, restart the core:

   ```
   launchctl kickstart -k gui/$(id -u)/local.budget.core
   ```

7. Install the client, on the always-on Mac and on each other Mac (next section), and check that it reaches
   the core:

   ```
   scripts/install-tui tui-always-on
   budget --version
   ```

## Adding a client

1. On the always-on Mac, add the name to `clients` in `~/budget-secrets/pki/pki.yaml`, then:

   ```
   scripts/pki issue-client <client name>
   ```

2. On the client Mac, make the folder the client's files go to, closed to other accounts:

   ```
   mkdir -p ~/budget-secrets/pki/clients && chmod -R 700 ~/budget-secrets
   ```

   Copy four files into it from the always-on Mac's `~/budget-secrets/pki`, keeping the layout (AirDrop or a
   USB stick will do): `pki.yaml`, `ca.pem`, `clients/<client name>.pem` and `clients/<client name>.key.pem`.
   Nothing else in that folder leaves the always-on Mac.

3. On the client Mac:

   ```
   scripts/install-tui <client name>
   budget --version
   ```

   `budget --version` prints the core's version when it reaches the core.

## The web client

The core also serves a page for Safari on an iPhone, an iPad or a Mac: the same screens as the terminal client,
at the core's own address. Everything the terminal client does can be done from the page with taps: every
form, every action of a screen, of a row and of marked rows, importing files and saving what the core exports.
On a Mac the keys of the terminal client do the same. "What the page does, and what to try" below says how.

Safari reaches the core as the terminal client does: with a certificate of its own, from the same certificate
authority. There is no password and nothing to sign in to.

### A certificate for each device

On the always-on Mac, add a name for the device to `clients` in `~/budget-secrets/pki/pki.yaml` (say
`web-phone`), then:

```
scripts/pki issue-client web-phone
```

The device needs two files from `~/budget-secrets/pki`: `ca.pem` and `clients/web-phone.p12`. The password of
the `.p12` is `budget`. Each device gets a certificate of its own. A device that is lost is handled as a lost
Mac is: a new `scripts/pki init`, and every client issued again.

### On an iPhone or iPad

1. AirDrop `ca.pem` to the device. It says a profile was downloaded. Open Settings, tap Profile Downloaded,
   and install it.
2. Settings, General, About, Certificate Trust Settings: turn on full trust for "Budget Private CA".
3. AirDrop `clients/web-phone.p12` to the device and install it the same way. It asks for the password:
   `budget`.
4. In Safari, open the address below. If Safari asks which certificate to use, choose `web-phone`.

### On a Mac

1. Open `ca.pem`: Keychain Access adds it to the login keychain. Find "Budget Private CA" there, open it, and
   under Trust set "When using this certificate" to Always Trust.
2. Open `clients/<client name>.p12` and give the password `budget`: Keychain Access adds the certificate and
   its key to the login keychain.
3. In Safari, open the address below. Safari asks once which certificate to use and remembers it; macOS asks
   once whether Safari may use the key, which Always Allow settles.

### The first try, on a trial core (gate G4)

This is the first version of the page, built to find out what Safari does with the certificate before the
rest is built on it. It is tried on a core that runs from this repository on this Mac for as long as its
command runs (`scripts/dev/run-core`), not on an installed one. The certificates are the real ones all the
same: they are made in `~/budget-secrets/pki`, the trial changes nothing in that folder, and they stay valid
for the install later.

1. If `~/budget-secrets/pki` does not exist yet, make the certificate authority:

   ```
   scripts/pki init
   ```

2. Edit `~/budget-secrets/pki/pki.yaml`. The server's names: this Mac's `.local` name first, `localhost` (this
   Mac calls the trial core by it), and the always-on Mac's name, so that the same certificates serve the
   install later; where this Mac is the always-on Mac, that is one name. The clients: one for the terminal
   client, and one for each device that opens the page in Safari, this Mac included.

   ```yaml
   server:
     names: [<this-mac>.local, localhost, <always-on-mac>.local]
     port: 8443
   clients: [tui-trial, web-mac, web-phone]
   ```

3. Issue the server's certificate and one for each client. A server certificate that was issued before with
   other names is issued again with these.

   ```
   scripts/pki issue-server
   scripts/pki issue-client tui-trial
   scripts/pki issue-client web-mac
   scripts/pki issue-client web-phone
   ```

4. Put `ca.pem` and each device's `.p12` on the device, as the two sections above say.
5. Start the trial core, with the folder that holds the trial's data as its home:

   ```
   scripts/dev/run-core --home <the trial home> --pki ~/budget-secrets/pki --client tui-trial --lan --port 8443 --claude
   ```

   `--lan` has it listen on the home network, and `--port 8443` keeps its address the same from run to run.
   It prints an address for Safari for each name of the certificate, of which the one to open is

   ```
   https://<this-mac>.local:8443/
   ```

   and the command that opens the terminal client against the same core. Its log is what it prints in that
   terminal; where the table below says `core.log`, look there. Ctrl-C stops it. While it runs, the home's
   `core.yaml` says to listen on `0.0.0.0`; when it stops, `run-core` writes `127.0.0.1` back, so the same
   home runs again with `--lan` or without.
6. The first time, macOS asks whether `java` may accept incoming network connections. Allow it: without that
   the phone cannot reach the core.
7. On the Mac and on the phone, which has to be on the home network, open the address in Safari, go through
   this list and note what does not hold:

   1. The page loads and shows the dashboard.
   2. The dashboard, a list of transactions, one transaction (tap a row), the budget and the spending screens
      read correctly. On the phone a list is two lines to a transaction. On the Mac, make the window narrow, then
      wide: under 640 points a list is two-line records, from there it has columns, and more columns join as the
      window grows.
   3. Back works: Safari's Back button, the swipe from the left edge on the phone, the page's own Back button,
      and Esc on the Mac. The screen it returns to is where it was left.
   4. The previous and next arrows beside the title change the month, and a long list of transactions brings
      more rows as it is scrolled.
   5. Loading the page a second time asks for nothing: no certificate to choose, no password.
   6. An action that needs a form, such as searching the transactions, opens the form over the screen, and
      Cancel puts it away. The list after this one is for what forms and actions do.
   7. Light and dark follow the system's setting.
   8. On the phone: Share, Add to Home Screen. Does the page open from its icon, or does it fail to connect?
      Either answer is useful; nothing depends on it yet.

### What the page does, and what to try (gate G5)

- **A form** opens as a sheet over the screen: text and amounts are typed (an amount with the number pad), a
  month and a date come from the system's calendar, a short choice is the system's menu and a long one
  (categories) shows what is picked and, tapped, lists every option under a field that narrows them as you
  type. Typing only narrows: what is picked changes by a tap on an option, or by Enter in that field once
  something is typed, which takes the first option shown (it has a bar at its left edge) and puts the list
  away; with nothing typed Enter puts the list away and what was picked stays. A yes or no is a switch; a
  file comes from the system's file picker. Errors are said beside their fields. Enter in a field submits.
  Esc puts away a list of options that is showing, and otherwise closes the form; Cancel, Safari's Back and
  the swipe from the edge close the form and nothing else.
- **A row** is opened by a tap. The `…` at its end, or a finger or pen resting on it (not a mouse held down:
  that is a click), opens a menu of everything that can be done with it. In a list whose rows can be marked
  each row has a checkbox, and while any is marked a bar at the lower edge says how many and what can be done
  with them all; no screen of this version has such a list, in either client.
- **A list's columns**, from 640 points: each row is one line. A column is as wide as its longest text and is
  never cut, but for the columns of free text (a merchant's name, a statement's text, a note, a file's name, a
  rule's conditions): those share the width that is left and are cut with an ellipsis, and a cell shows its
  whole text while the pointer rests on it. Two neighbouring columns stand the same distance apart whichever
  way each is aligned. A list whose columns need more than the window has scrolls sideways by itself, and
  while it does its header and its total do not stay in view.
- **The order of the transactions** is chosen by a click on a column's header: the first click sorts by that
  column in its first direction (the date newest first, the amount with the largest charge first, the kind
  with spends first, any other from A to Z, a category before what has none), and a click on the header the
  list is sorted by turns it the other way round. That header has an arrow, and each header says what a click
  on it does while the pointer rests on it. Rows that are equal in the column stay newest first. Under 640
  points a list has no header: `Sort` among the actions (`o`) opens a form with the column and the direction,
  which is also how the terminal client sorts; its header marks the sorted column with the same arrow.
- **A sheet is put away** by its Cancel or Close, by Esc, by Safari's Back, and, but for a form, by a tap or a
  click on the dimmed screen beside it.
- **A file the core sends** (the export of the settings) is handed to Safari, which saves it in its downloads
  under the core's name for it.
- **A message** stays until the next action or until its `×` is tapped.
- **The actions of a screen** are buttons under its title: on a phone the first three, in a window from 640
  points wide the first six, from 1100 all of them. The others are behind `More`, which lists them in a sheet.
  `Help` is the last entry there, and where every action is shown the last button: it lists everything the
  screen can do, for the screen, for a row and for marked rows, and its last line says the core's version,
  which is the page's too, and the protocol. On a Mac it also says each action's key, and the page's own keys.
- **What an action does** is said in one sentence, which the core writes: it shows when the pointer rests on
  the action's button, and it is written under the action's label in `More`, in a row's menu and in `Help`,
  which is where a phone reads it. The terminal client's `?` lists the same sentences beside the keys. A
  tile says what its figure counts in the same way, while the pointer rests on it.
- **What stays in view** while a long list is scrolled: the title; from 640 points the header of the list's
  columns under it; and at the lower edge the list's total rows, with the bar of marked rows above them. On
  a phone only the first of a list's totals stays there: the others end the list and scroll with it. From 640
  points the title and what is beside it are one line, cut with an ellipsis where the window is too narrow for
  both. The screen under a sheet does not move.
- **The keys on a Mac** are the terminal client's. A row has the cursor, which is gone at a click. While it
  is not shown, the first key that needs it (one that moves, Tab, Enter, Space, the key of an action for a
  row) only shows it where it is and brings it into view; nothing is done to a row that is not highlighted.
  The next key acts:

  | Key | What it does |
  | --- | --- |
  | Up, Down, `k`, `j` | a row up or down, on into the next list from the edge of one |
  | Page Up, Page Down, Shift with Up or Down, `K`, `J` | a page |
  | `g`, `G`, Home, End | the first and the last row of the list; `G` and End fetch what is left of it first |
  | Tab | the first row of the next list |
  | Enter | opens the cursor's row |
  | an action's key (Help lists them) | that action: for the cursor's row, or for the marked rows |
  | Space | marks the cursor's row, in a list whose rows can be marked |
  | `r` | loads the screen again |
  | `q`, Esc | back |
  | `?` | Help |

  Where the cursor has no further row to go to, the window scrolls. With Command, Control or Option held a
  key is Safari's, and in a field of a form every key but Enter and Esc is the field's. While a form is open
  the keys above do nothing; a row's menu, `More` and Help take the keys of the actions they list. A row's
  menu names its row, so a key there acts at once; the key of a row's action in Help puts Help away and, like
  any other, first shows the cursor's row. An action for the marked rows acts at once while rows are marked.

To try, on the phone unless it says the Mac, noting what does not hold:

1. Import a file: `Import files` on the dashboard, choose one or several exports from Files, `Import`. The
   report of the import follows. Choosing files of more than 32 MB together is refused beside the field
   before anything is sent.
2. Categorise a transaction: open the transactions, tap `…` on a row (or rest a finger on the row), `Categorize`;
   tap the category shown, type a few letters, tap one, save. A finger resting on a row must open the page's
   menu, not select text or open a menu of Safari's own.
3. Set a budget: `Budget`, then `New budget`. The amount shows the number pad and the months show a calendar
   of months. Leave the amount empty and save: the form comes back with the error beside the amount, scrolled
   to it, and what was entered in the other fields is still there.
4. Answer one of Claude's questions, where its suggestions wait: open them from the dashboard, and use the
   menu of a question's row.
5. Exclude a transaction and include it again, from its row's menu in the list of transactions. The reason is
   asked for in a sheet.
6. With a form open, go back each way in turn: Cancel, the swipe from the left edge, Safari's Back button.
   Each closes the form and leaves the screen under it where it was.
7. On the Mac: `Export` on the dashboard. Safari saves a `.yaml` file under the name the core gave it. On the
   Mac a month is typed as `2026-03`, since Safari there has no calendar of months.
8. On the Mac: Enter in a field submits the form, Esc closes it. In a long choice, type a few letters and press
   Enter: the first option shown is picked and the form stays open; Enter again saves. With the list showing,
   Esc puts the list away and a second Esc closes the form. Open the list and press Enter with nothing typed:
   what was picked stays. A slow click on a row opens it, not its menu.
9. On the phone, the dashboard: `Import files`, `Budget`, `All transactions` and `More` are under the title,
   and the figures follow without scrolling. `More` lists the others; one tapped there does what it says;
   `Help` is the last and lists every action without keys. Back, by the swipe or the button, closes each sheet
   and nothing else. Tell the lead if three is the wrong number.
10. On the phone, a long list of transactions: the total stays at the lower edge while the rows scroll under
    it, clear of the bar Safari draws at the bottom, and goes with the list when what follows it comes up.
    Where a list ends in several totals only the first stays; the others are under it at the list's end. With
    a sheet open (a row's menu, a form, `More`), drag on the sheet and beside it: the screen under it stays
    where it is.
11. On the Mac, a long list of transactions in a wide window: the title, the header of the columns under it
    and the total at the lower edge stay while the rows scroll between them, and no row shows through or
    between them. Make the window narrow enough that the title and the period beside it do not both fit: they
    are cut with an ellipsis and stay one line.
12. On the Mac, the keys. Press `j` once: the first row is highlighted and nothing else happens. Press it again and
    the highlight moves down; hold it and the list scrolls to keep the row in view, clear of the header and the
    total, and more rows arrive as the end comes near. `J` and Page Down move by about a window's rows. `G` goes to
    the last row, `g` to the first. On the dashboard `j` walks from one list into the next and Tab jumps to the next
    list. At the last row of the last list Down and `j` scroll the window. Enter opens the row, `q` or Esc returns
    with the cursor where it was. An action's key (`?` lists them) does what its button does, and one for a row acts
    on the highlighted row. Click anywhere: the highlight is gone. Scroll away and press Enter, or the key of a
    row's action: the row the cursor was on comes into view highlighted and nothing is opened or changed; the same
    key again acts. Command with a key (Command-R, Command-F) is still Safari's.
13. On the Mac: `?` opens Help with the keys beside the actions and the page's own keys under them; the last
    line is `budget core`, with the version that `budget --version` shows for the core, and the protocol, for
    example `budget core 0.1.0 · protocol 1`. If Help is taller than the window, the arrow keys scroll it.
14. On the Mac, the columns of the lists of transactions, accounts and rules, in a wide window and in one of
    about 800 points: no cell is on two lines, no word or date is broken, and every column stands apart from
    its neighbours, a right-aligned one from the left-aligned one after it too.
15. On the Mac: rest the pointer on a merchant's name that ends in an ellipsis. Its whole text shows.
16. On the Mac, the budget screen of a month with an overspent budget: the wheel or the trackpad scrolls the
    window as on any other screen, and the red bar of that budget is in its row.
17. Open a row's menu, `More` and Help, and tap or click the dimmed screen beside each: it closes. Beside a
    form the same does nothing, and what was typed is still there.
18. On the Mac, rest the pointer on `Import files`, then on `‹` beside the title: each says in a sentence what
    it does. On the phone, open `More`, a row's menu and Help: the same sentences are under the labels, and
    on a filled button they can be read. Tell the lead of a sentence that does not explain its action.
19. All transactions of a month in which a card was paid: under the list, `Card payments (not counted)` is
    what the cards were paid in the month, each payment once, and `Total` is as before. Search that month
    with Kind set to `Card payment`: both sides of each payment are listed, the row is the same sum, and a
    line under the list says that each payment is summed once.
20. On the Mac, the transactions of a month: click `Category`. The list is by category from A to Z with the
    uncategorized after them, the header has an arrow, and the status says `by category`. Click it again: the
    other way round. Do the same with `Amount`, `Kind` and `Account`, then rest the pointer on a header and
    on a tile of the dashboard: each says what it does or counts. On the phone, `Sort` (behind `More`) does
    the same from a form.
21. With Claude set up and transactions without a category: the dashboard has `Ask Claude` after
    `Uncategorized` and `Review with Claude` after `Rules`, a line under its tiles says where the
    uncategorized get a category, and the list `Uncategorized` opens has `Ask Claude` too. Each opens the
    form the patterns screen's does.

### The address of an installed core

```
https://<always-on-mac>.local:8443/
```

The name has to be one the server's certificate carries (`scripts/pki show` ends with them), the port is the
one in `core.yaml`, and the device has to be on a network in `allowed_networks`. Type the address or keep it
as a bookmark. A link to it on a page of another site does not open it: the core refuses whatever a browser
asks for on behalf of another site, so that no other page open in the same Safari can reach the budget.

After an upgrade of the core, loading the page again brings the new page.

### What each failure looks like

Safari's own words differ a little between versions; these are the cases.

| What Safari shows | What it means | What to do |
| --- | --- | --- |
| It cannot open the page, or says it could not make a secure connection; nothing of the page appears | The device has no certificate for the core, or another was chosen. The core closed the connection before any request, so `core.log` has no line for it. | Install the `.p12` as above. On a Mac, if the wrong certificate was chosen once, remove the identity preference for the address in Keychain Access and load the page again. |
| "This Connection Is Not Private", about a certificate that is not trusted | The certificate authority is not trusted on the device | Do not continue past the warning. Install `ca.pem` and, on an iPhone, turn on full trust for it. |
| "This Connection Is Not Private", about a certificate that is not valid for the address | The address uses a name the server's certificate does not carry | Use a name that `scripts/pki show` lists, or add the name to `pki.yaml`, renew the server's certificate and install the core again. |
| An empty page | The core refused the request: the device is on a network outside `allowed_networks`, or the address was opened from a link on another site. `core.log` has a line `web … status=403`. | Join the home network; type the address. |
| The page appears and says it could not reach the core | The page loaded but its calls do not arrive. On an iPhone this would mean Safari gives the certificate to the page's first load and not to its calls. | Note it for the gate below, with the lines of `core.log` that begin `web` and `rpc` from that minute. |

Each request of the page is a line in `core.log`: `web cn=<client name> … path=/ status=200` for the page and
its files, `rpc cn=<client name> … method=…` for its calls. A request that was refused as made for another
site is a line that begins `refused a request made for another site`.

## Upgrading

With the new version of this repository committed on the always-on Mac:

```
scripts/check
scripts/build-dist
scripts/install-core
```

`install-core` stops the core, swaps the program folder and starts the new one. The version it replaced is kept
in `~/Library/Application Support/BudgetCore.previous` until the next upgrade. If the new one does not start,
the script prints the log and the three commands that put the previous one back. A new version that changes the
database takes a snapshot first (`backups/budget-…-migration.sqlite3`).

Upgrade the clients with `scripts/install-tui <client name>` on each Mac.

## Where things are

| What | Where |
| --- | --- |
| The data: database, imported files, snapshots | `~/Budget` (`budget.sqlite3`, `archive/`, `backups/`) |
| Settings | `~/Budget/core.yaml` |
| The log | `~/Budget/logs/core.log` |
| The program | `~/Library/Application Support/BudgetCore` |
| The launchd agent | `~/Library/LaunchAgents/local.budget.core.plist` |
| The certificates and their keys | `~/budget-secrets/pki` |

`~/Budget` is readable by your account only.

**Back up two folders**: `~/Budget` and `~/budget-secrets/pki`. Time Machine or any copy tool will do; both are
plain files. Without the PKI folder you cannot renew the server's certificate or add a client, and have to
start again from `scripts/pki init` and reinstall the core and every client.

The core takes a snapshot of the database into `~/Budget/backups` each night at 3 if anything changed, with the
rules, budgets and decisions beside it as a `.yaml` file, and before an upgrade that changes the database, an
apply and a reparse. It keeps 14 daily and 24 monthly nightly snapshots (`backup` in `core.yaml`) and never
deletes the others.

## Claude

After an import the core can ask Claude to categorise what the import left without a category. It asks by
running Claude Code (`claude`) on the Mac that runs the core. `core.yaml` names the program:

```yaml
assistant: {program: /Users/you/.local/bin/claude, model: opus, effort: high, timeout_seconds: 600, max_transactions: 100}
```

Only `program` is needed: the other four are these when a key is left out.

- **Setting it up.** `scripts/install-core` writes that line into a new `core.yaml`, with the `claude` it
  finds on your `PATH`. `--claude PROGRAM` names another program, and `--no-claude` writes no line. A
  `core.yaml` that is already there is never changed: where it has no `assistant` line, or you gave
  `--claude`, install-core prints the line for you to put in. Without a program there is no line, and
  nothing is ever asked. Restart the core after changing the file
  (`launchctl kickstart -k gui/$(id -u)/local.budget.core`).
- **Signed in.** The core runs the program under your account, as you would in Terminal, and it uses that
  account's sign-in and plan. Run `claude` there once and sign in before the first import.
- **The model and the effort.** The core has the program use Opus at high effort (`--model opus --effort
  high`) unless the entry says otherwise. `model:` takes whatever the program's `--model` takes, an alias such
  as `sonnet` or a full model name; `effort:` is one of `low`, `medium`, `high`, `xhigh` and `max`, and the
  core does not start with any other. A higher effort answers more slowly.
- **Choosing them when you ask.** Every form that has Claude asked holds a Model and an Effort: the import
  form, Ask again, Ask Claude on the patterns screen and the review of the rules. The models offered are
  `opus`, `sonnet`, `haiku` and `fable`, and the one in `core.yaml` if it is another. Each form starts with
  what was chosen last, on any of them and from any client; `budget import FILE...` chooses nothing and uses
  it too. The line that says Claude is looking names both. The choice is kept in the core's memory: after a
  restart it is what `core.yaml` says again.
- **The time limit.** Each run of the program is stopped when it has run for its time limit, and the screen
  then says that it did not answer within that many seconds. `timeout_seconds:` is the limit a core starts
  with, a whole number from 1 to 3600, 600 unless the entry says otherwise. The same forms hold it as
  **Time limit (seconds)**, after Effort, and what is typed there is the limit of every run from then on, as
  the model and the effort are chosen. A job that looks further back runs the program again, and each run has
  the whole limit.
- **How many transactions.** One job that categorises is about the newest transactions without a category,
  `max_transactions:` of them at most: a whole number from 1 to 1000, 100 unless the entry says otherwise.
  The import form and Ask Claude on the patterns screen hold it as **Transactions at most**, after the time
  limit, and what is typed there holds from then on. Ask again is about its questions' transactions and the
  review of the rules reads a period, so neither has it. Where there are more, the screens say how many more
  wait.
- **Raise the two together.** More transactions take longer to answer: with the real program about 100 took
  a minute, and 400 did not answer in five. Before asking about several hundred, give it a time limit to
  match. A number that is no whole number in its range is answered with the error beside the field, and
  nothing is imported, asked or chosen; the core does not start with one in `core.yaml`.
- **What you see.** The report of an import says that Claude is looking at the transactions without a
  category, and `X` stops it. When it has answered, its suggestions open: rules to add, rules to put in place
  of one of yours, and transactions to categorise once. Nothing is written until you apply them, and each
  line can be left out first. Suggestions that wait are in the core's memory only, so a restart drops them.
- **Where the transactions went.** Claude is asked about the newest without a category, 100 at most unless
  another number was chosen, and the suggestions list far fewer rows. Their first lines count all that were
  asked about: how many the suggested rules would decide, how many are categorised once, how many the
  questions are about, and how many have no suggestion. The four add up. Those without a suggestion stay
  without a category, and `T` on the patterns screen asks about them again. A line says `Saved` when its rule
  is there already and `Has a category` when its transaction has one, which is then the category the line
  shows.
- **Questions.** Where a category would be a guess Claude asks instead, and its questions follow the
  suggestions, each with the newest five of its transactions, the category each has now, and a count of the
  rest. `N` (Answer a question) opens the next question that has no answer, wherever the cursor is, and
  again after each answer, so that key and the form take you through all of them. The form gives every
  transaction of the question that is still without a category the one you choose, once or as a rule, or
  takes your answer in words; it lists five of them and says how many there are. An answer in words waits
  until `T` (Ask again) sends it. Ask again sends only the questions you answered in words, with their
  transactions; what comes back takes their place and joins the suggestions. A question you leave alone is
  not sent and stays, and the suggestions with it, until its transactions have a category or you dismiss
  them.
- **One transaction by itself.** `c` (Categorize) on a transaction under a question gives that one a
  category alone, with the form the list of transactions has. Its row shows the category at once, and the
  question reads as answered when each of its transactions has one. Enter on the row opens the question's
  form instead. An answer that gives a question's transactions one category turns it into lines that
  categorise once: `c` on one of those lines corrects that transaction, and the line then says `Has a
  category`.
- **Moving.** In the terminal the arrow keys, `j` and `k` go from the last row of one list into the first of
  the next and back, here as on every screen, and so does a page (`J`, `K`, Shift with an arrow) from the
  edge of a list: Down takes you from the suggestions through each question's transactions. `g` and `G`
  stay in the list the cursor is in, and Tab goes to the next list.
- **Asking by hand.** `T` (Ask Claude) on the dashboard, on a list of the uncategorized and on the patterns
  screen asks about everything that has no category, in every account, the newest of them as many as
  Transactions at most says, without an import. It is offered while Claude is set up, something has no
  category and Claude is not being asked already. Suggestions that wait give way to what comes back, as
  after an import, and the form says so when questions of theirs are still open. On the patterns screen `I`
  (What Claude would be sent) shows the two texts exactly as they would be sent now, and sends nothing.
- **Reviewing the rules.** `V` (Review with Claude) on the rules screen and on the dashboard has Claude read
  every rule against
  the posted transactions of the last 3, 6 or 12 months, or of all time, and suggest rules to remove, to
  merge and to put right. The rules screen says that it is reviewing and `X` stops it. When it has answered
  the review opens, and `L` on the rules screen opens it again while it waits. Each suggestion says what it
  does, why, and how many transactions would get another category and how many another merchant name,
  counted over every transaction and not only the period; one that changes a category says so in its
  state. **None is accepted until you accept it:** `o` accepts a suggestion or not, Enter shows its rules
  and the transactions it would change, each as it is and as it would be, and `y` applies what is accepted,
  after a confirmation with the counts of all of it together. What is applied are ordinary rule edits, and a
  new rule's note says that Claude suggested it and why. `D` dismisses the review. A suggestion that names
  a rule you changed or deleted since says that it no longer fits and cannot be accepted. A review waits in
  the core's memory only, and a new review takes its place.
- **One at a time.** Claude is asked one thing at a time: while it looks at an import, is asked again or
  reviews the rules, the forms that would ask it say that it is being asked already, and an import started
  meanwhile says in its report that Claude was not asked about it.
- **Looking further.** Before it answers, Claude may ask the core for earlier transactions that hold a text,
  at most three times for one question; the program is run again each time, and the screen says so.
- **What is sent:** dates, amounts, account names, your categories and your rules, and the descriptions and
  merchant texts of the transactions asked about. In a description, a merchant text, a rule's condition and a
  rule's merchant name, every run of letters and digits that holds a digit is sent as `#`: account, card and
  reference numbers, phone and store numbers. Names stay as they are. **Not sent:** transaction ids, account
  ids, budgets, the plan, notes. Earlier transactions that Claude asks to see are sent the same way, at most
  50 for each text, with what decides each and its category. A review is sent every rule with how many
  transactions it decides and names, and the period's transactions, the newest 3,000 of more, each with
  what decides it. **An answer you write to a question is sent as
  you write it,** digits included, so leave out a number you would not send. The program runs in an empty
  temporary folder with no tools, no MCP servers and no session kept, and each run is stopped when it has
  run for its time limit.
- **When it fails,** the report of the import and the dashboard say "Claude could not be asked." and why: the
  program could not be started, ended with an error, did not answer in time, or answered something the core
  could not read. `D` on the dashboard clears the line. A review that failed is said on the rules screen
  and the dashboard, and `D` on the rules screen clears it. The log (`~/Budget/logs/core.log`) then holds the
  reason, everything the program printed and the prompt that was sent, which is masked statement text and
  any answers of yours; the log is readable by your account only. A run that works leaves counts and the
  time it took, nothing else.
- **Switching it off.** Take the `assistant` line out of `core.yaml` and restart the core. Nothing is asked
  then, and the report of an import that leaves transactions without a category says that Claude is not set
  up.

## Restoring from a snapshot

Stop the core, put the damaged database aside, copy a snapshot into its place, start the core:

```
launchctl bootout gui/$(id -u)/local.budget.core
cd ~/Budget
mkdir damaged && mv budget.sqlite3* damaged/
cp backups/budget-<date>-<time>-<reason>.sqlite3 budget.sqlite3
launchctl bootstrap gui/$(id -u) ~/Library/LaunchAgents/local.budget.core.plist
```

Everything done after that snapshot is gone: import again the files imported since (`budget import FILE...`).
On a new Mac, restore `~/Budget` and `~/budget-secrets/pki` from the backup first, then build and install as in
the first install, from step 4. If the new Mac has another name, put it in `pki.yaml` and run
`scripts/pki issue-server` before building.

## Renewing the server's certificate

It lasts 825 days, and it is the only certificate that ends: the certificate authority and each client's
certificate last 100 years, so no device ever needs a new one. The server's cannot last as long, because Safari,
on the phone and on the Mac, refuses a server's certificate that is valid for more than 825 days, whatever
authority signed it. Once it has ended neither client connects, so from 60 days before, the dashboard of both
clients begins with a line that says how many days are left, the day it ends on, and to come here; the core's log
says the same each time it starts. `scripts/pki show` says what is left of each certificate at any time, in days
for the server's. `build-dist` refuses to build with fewer than 7 left. On the always-on Mac:

```
scripts/pki issue-server
scripts/build-dist
scripts/install-core
```

The clients need nothing: they trust the certificate authority, which has not changed.

## When the client cannot connect

1. Is the core running? On the always-on Mac:

   ```
   launchctl print gui/$(id -u)/local.budget.core | grep -E 'state|last exit'
   tail -n 30 ~/Budget/logs/core.log
   ```

   A core that started says `listening on https://…` in the log. One that refused to start says why in a line
   that begins `budget-core:` (a mistake in `core.yaml` is named with its line), and launchd tries again every
   ten seconds.
2. Does the client Mac reach it?

   ```
   nc -vz <always-on-mac>.local 8443
   ```

   If not: the two Macs are not on the same network, the always-on Mac is asleep, or its firewall blocks
   `java` (see the firewall prompt above).
3. Is the client using a name the certificate has? `scripts/pki show` on the always-on Mac ends with the
   server's names; the client's is the `url` in `~/.local/share/budget-tui/client.json`. To add a name, put it
   in `pki.yaml` and renew the server's certificate as above.
4. Is the client on a network the core answers? `allowed_networks` in `core.yaml` lists them: home networks by
   default, so not a connection through a VPN or a public address.
5. Has the server's certificate ended? `scripts/pki show`.
6. Is the client's certificate from this certificate authority? After a new `scripts/pki init`, every client
   has to be issued and installed again.

## Removing it

```
scripts/uninstall-core
```

This stops the core and removes the program and the agent. `~/Budget` is left as it is: it holds the data.
