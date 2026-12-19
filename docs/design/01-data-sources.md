# 01 Data sources

Every example on this page is invented. It keeps the real structure and nothing else. Never paste real rows into this repo, including into docs, tests, commit messages and handoff notes.

## 1. Common canonical form

Each source format turns one file into a `ParsedFile`:

```java
record ParsedFile(String formatId, int parserVersion,
                  List<RawRecord> records,      // every data line, in file order
                  List<Observation> observations, // one per RawRecord of kind TXN, in chronological order
                  List<Check> checks,           // self-checks, see §6
                  Map<String,String> fileFacts) // e.g. beginning/ending balance and dates

record RawRecord(int lineNo, RecordKind kind /* TXN, VOID, META */, Map<String,String> fields)

record Observation(int lineNo, Status status /* POSTED, PENDING */,
                   LocalDate date, long amountCents,   // signed: negative = money out of your pocket
                   String description,                 // statement text, verbatim after CSV unquoting
                   String merchantHint,                // best name the source gives, may equal description
                   String identity,                    // see §1.1
                   Map<String,String> attrs)           // source-specific extras, string values
```

Rules that hold for all formats:
- **Amount** is signed integer cents. A purchase is negative on every account; a refund, payment received or deposit is positive.
- **Date** is the date the source prints, with no time zone.
- **`fields`** in `RawRecord` are the column values exactly as parsed, keyed by the header name, so the raw table can answer "what did the file say".
- **VOID** records (declined, zero-value notices) are kept as raw records and never become transactions.
- **META** records are non-transaction lines such as the BofA beginning-balance row.
- Text is never trimmed, case-folded or otherwise normalised before it goes into `description` or `identity`.

### 1.1 Identity string
`identity` is the string that says "this is the same real-world transaction if seen again in another export". It is the version tag `v1` and the listed fields joined with the unit separator `U+001F`. Dates are ISO (`2026-03-09`), amounts are signed cents (`-1234`).

The identity definitions below are **frozen once real data has been imported**. Changing one changes transaction keys and detaches manual decisions, so it needs a migration, not an edit.

## 2. Bank of America checking: `bofa-checking-csv`

ASCII, CRLF line ends, final newline.

```
Description,,Summary Amt.
Beginning balance as of 03/01/2026,,"4,210.55"
Total credits,,"3,000.00"
Total debits,,"-1,156.17"
Ending balance as of 03/31/2026,,"6,054.38"

Date,Description,Amount,Running Bal.
03/01/2026,Beginning balance as of 03/01/2026,,"4,210.55"
03/03/2026,"HEARTHSTONE MUTUAL DES:debitpmt ID:#771203388 INDN:Jordan Q Sample CO ID:F900112233 PPD","-306.17","3,904.38"
03/09/2026,"Check 1041","-850.00","3,054.38"
03/15/2026,"NORTHWIND LABS DES:PAYROLL ID:604411 INDN:Jordan Q Sample CO ID:1900220033 PPD","3,000.00","6,054.38"
```

| Aspect | Rule |
| --- | --- |
| Detect | Line 1 is exactly `Description,,Summary Amt.` and a later line is exactly `Date,Description,Amount,Running Bal.` |
| Preamble | Four summary lines in the order shown, then one empty line, then the header |
| First data row | The beginning-balance row: unquoted description, empty amount. Kind `META` |
| Other rows | `MM/DD/YYYY`, quoted description, quoted amount, quoted balance. Oldest first |
| Numbers | Always two decimals, `,` thousands separators, leading `-` when negative |
| Amount | Used as is |
| Status | Always `POSTED` |
| Identity | `v1`, date, description, amount |
| `merchantHint` | Text before ` DES:` if present; `Check` for `Check <n>`; otherwise the description |
| `attrs` | `balance_after` (cents), and when present `check_number`, `ach_des`, `ach_id`, `ach_indn`, `ach_co_id`, `ach_class` |

Description shapes seen (the parser must not depend on them; the normaliser and rules do):
- ACH: `<NAME> DES:<text> ID:<id, may be empty> INDN:<person> CO ID:<id> <PPD|WEB|CCD>`
- `Check <number>`
- `BKOFAMERICA ATM MM/DD #<digits> WITHDRWL <place> <ST>`
- `BKOFAMERICA MOBILE MM/DD <digits> DEPOSIT *MOBILE <ST>`
- `Zelle payment to <NAME> Conf# <code>`
- `WIRE TYPE:<t> DATE:<yymmdd> TIME:<hhmm> ET TRN:<digits> RELATED REF:<code> BNF:<name> ID:<digits>` and `Wire Transfer Fee`
- `RETURN OF POSTED CHECK / ITEM (RECEIVED ON MM-DD) ELECTRONIC TRANSACTION`

Seen in the samples (2026-12-07): an ACH row whose class code is not `PPD`, `WEB` or `CCD` and is followed by more text. It gets the merchant hint (text before ` DES:`) and no `ach_*` attrs.

Decided when the parser was built (2026-12-07): zero amounts are ordinary `TXN` rows; thousands grouping, CRLF, ASCII and quoting are not enforced, because identity is built from parsed values; a description containing `U+001F` is an `ERROR`; amounts and balances must be under 10^12 cents.

Self-checks (all `ERROR` unless noted):
1. Beginning balance plus the sum of all amounts equals the ending balance.
2. Sum of positive amounts equals `Total credits`; sum of negative amounts equals `Total debits`.
3. For every row, previous balance plus amount equals the row's balance.
4. The META row's balance and date equal the preamble's beginning balance and date.
5. Dates never decrease (`WARN`).

## 3. Citi credit card: `citi-card-csv`

ASCII in the samples; read as UTF-8. LF line ends, final newline.

```
Status,Date,Description,Debit,Credit
Cleared,03/30/2026,"WILLOW KETTLE CAFE BRAMBLETON OH",14.25,
Cleared,03/30/2026,"WILLOW KETTLE CAFE BRAMBLETON OH",14.25,
Cleared,03/28/2026,"Fernway* Membership Larkspur CA null XXXXXXXXXXXX4417",5.00,
Cleared,03/27/2026,"PINEGATE, INC. 8005550142 NJ null XXXXXXXXXXXX9030",27.60,
Cleared,03/10/2026,"AUTOPAY 480922317745013RAUTOPAY AUTO-PMT",,-612.09
Cleared,03/04/2026,"HARBOR OUTFITTERS DOVER DE",,-44.10
```

| Aspect | Rule |
| --- | --- |
| Detect | Line 1 is exactly `Status,Date,Description,Debit,Credit` |
| Rows | Exactly 5 fields. Newest first. Description always quoted and may contain commas |
| Numbers | Unquoted, two decimals, no thousands separators |
| `Debit` | Positive: a charge. Canonical amount is `-Debit` |
| `Credit` | Negative in the file (`-44.10`): a refund, payment or reward. Canonical amount is `-Credit`, so `+44.10` |
| Status | `Cleared` is `POSTED`. Any other value is `PENDING` and adds a `WARN` check naming the value, because none has been seen yet |
| Identity | `v1`, date, description, `Debit` text, `Credit` text |
| `merchantHint` | Description with the trailing ` null XXXXXXXXXXXX<4 digits>` removed |
| `attrs` | `token_last4` when the suffix is present |

Things to know:
- **Identical rows are real.** One merchant bills the same amount two to four times on the same day. They become one transaction with a count; see [02-ingest-ledger.md](02-ingest-ledger.md) §3.
- The ` null XXXXXXXXXXXX1234` suffix (the word `null`, twelve `X`, four digits) appears on about 42% of rows. The same merchant appears with and without it, and with different digits.
- Payments read `AUTOPAY <digits>RAUTOPAY AUTO-PMT`. Reward redemptions read `Thankyou Points Redeemed TY OR<digits>`. Refunds are ordinary merchant descriptions in the `Credit` column.
- There is no balance and no account identifier in the file.

Self-checks: header exact (`ERROR`); 5 fields per row (`ERROR`); exactly one of `Debit` and `Credit` is present (`ERROR`); `Debit` not negative and `Credit` not positive (`WARN`); dates never increase (`WARN`).

## 4. Robinhood Gold Card: `robinhood-card-csv`

UTF-8 (merchant names contain `’`, U+2019). LF line ends, final newline.

```
Date,Time,Cardholder,Amount,Points,Balance,Status,Type,Merchant,Description
2026-03-30,"8:40 AM","Jordan Quinn Sample",6.49,19,,Pending,Purchase,Orchard,
2026-03-29,"7:12 PM","Riley Sample",18.25,55,1310.42,Posted,Purchase,Craftly,"Craftly.com*LUMENBEADS BROOKLYN NY"
2026-03-28,"3:00 PM","Riley Sample",-12.40,-37,1292.17,Posted,Refund,"Refund: Dellwood Drug","DELLWOOD DRUG #3318 BRAMBLETON OH"
2026-03-27,"9:05 AM","Jordan Quinn Sample",940.00,0,,Declined,Purchase,"Tessel Official Store",
2026-03-22,"4:51 AM","Jordan Quinn Sample",-3200.00,0,1304.57,Posted,Payment,Payment,"PAYMENT - THANK YOU"
2026-03-16,"3:00 PM","Jordan Quinn Sample",50.00,0,4504.57,Posted,Fee,"Gold Annual Subscription","GOLD ANNUAL SUBSCRIPTIO"
```

| Aspect | Rule |
| --- | --- |
| Detect | Line 1 is exactly the header above |
| Rows | Exactly 10 fields. `Time` and `Cardholder` are always quoted; `Merchant` and `Description` are quoted only when they need it |
| `Date`, `Time` | `YYYY-MM-DD` and `h:mm AM` or `h:mm PM`. This is the purchase time, not the posting time |
| Order | Newest first **by posting order**, which is not always date order. Pending rows are at the top. Rows that share a `Date` and `Time` can change places from one export to the next |
| `Amount` | Positive is a charge. Canonical amount is `-Amount` |
| `Points` | Integer; can be negative or 0 |
| `Balance` | Amount owed after the row; empty unless `Posted`. **Not stable between exports**: when same-time rows change places, their balances change with them. The chain still holds inside each file |
| `Status` | `Posted` is `POSTED`; `Pending` is `PENDING`; `Declined` and `Other` are `VOID`. An unknown value is `VOID` plus a `WARN` check |
| `Type` | `Purchase`, `Refund`, `Payment`, `Fee`, `Other`. Stored, not interpreted by the parser |
| `Description` | Statement text. Empty unless `Posted` |
| `description` | `Description` if not empty, otherwise `Merchant` |
| `merchantHint` | `Merchant` with a leading `Refund: ` removed |
| Identity, posted | `v1`, date, time, cardholder, amount, `Type`, `Description` |
| Identity, pending | `v1`, date, time, cardholder, amount, `Merchant` |
| Identical rows | Posted rows can share a whole identity: equal charges at one merchant in the same minute, or batch credits stamped with the same time. They differ only in `Balance`, are all real charges, and become one transaction with a count |
| `attrs` | `time`, `cardholder`, `points`, `type`, `merchant`, and `balance_after` when present |

What two full-history exports taken two days apart showed (2026-12-07):
- All 1,226 posted rows of the first reappear in the second with every field equal except `Balance`, which differs on 16 rows, all of them in groups sharing a timestamp.
- The four pending rows posted with the same `Date`, `Time`, `Cardholder`, `Amount` and `Merchant`.
- `Time` has minute resolution. With it in the identity, 5 of the 8 groups of otherwise identical posted rows become separate transactions; 3 groups (same merchant, same minute) stay tied and are counted.
- `Time` is printed in one time zone for every row, not the zone where the purchase happened. Both exports were made in the same zone, so they cannot show whether that zone follows the phone.

`Balance` must therefore never be in the identity. `Time` is in it (decided 2026-12-07), guarded by the time-shift check below in case times turn out to follow the phone's time zone. `Points` and `Merchant` stay out because they are Robinhood's own derived values.

**Time-shift check** (`ERROR`, cross-file, §6). It compares the incoming file's posted rows with the posted rows of the account's accepted files:
1. Set aside every row whose identity matches on both sides.
2. Pair what is left, incoming with existing, on cardholder, amount, `Type` and `Description`, ignoring date and time, and take the difference between the two date-times.
3. If at least 3 pairs, making up at least 80% of the incoming rows left over inside the dates both sides cover, differ by the same one or two non-zero amounts that are multiples of 15 minutes and at most 26 hours, the check fails.

As built (2026-12-07): leftover incoming rows are paired in date-time order, each with the nearest unused existing row; the dates both sides cover are the overlap of the two files' posted-row date ranges; the check runs against each accepted file in turn and reports the first conflict.

The message gives the shift, the number of rows, and the name of the accepted file they conflict with, for example: "212 rows match `export-a.csv` except that every time is 3:00 earlier. One of the two exports was made in a different time zone. Export again in your usual time zone, or withdraw the other file." The incoming file is archived and contributes nothing. With no accepted file yet, or no overlap, the check passes.

Chronological order for this format is the file reversed.

Self-checks: header exact (`ERROR`); 10 fields per row (`ERROR`); over posted rows in chronological order, previous balance plus `Amount` equals the row's balance (`ERROR`); `Purchase` and `Fee` not negative, `Refund` and `Payment` not positive (`WARN`); posted rows have a description and a balance (`ERROR`). Cross-file: the time-shift check above.

## 5. Apple Card: `apple-card-csv`

ASCII in the sample; read as UTF-8. LF line ends, **no final newline**.

```
Transaction Date,Clearing Date,Description,Merchant,Category,Type,Amount (USD),Purchased By
03/31/2026,03/31/2026,"ACH DEPOSIT INTERNET TRANSFER FROM ACCOUNT ENDING IN 0000","Ach Deposit Internet Transfer From Account Ending In 0000","Payment","Payment","-52.75","Jordan Sample"
03/20/2026,03/21/2026,"LANTERN PARKING 12 ELM ST NORTH SUITE 3 BRAMBLETON 43001 OH USA","Lantern Parking","Other","Purchase","52.75","Jordan Sample"
03/14/2026,03/15/2026,"SKYLARK AIR 100 PIER RD DOVER 19901 DE USA","Skylark Airways","Airlines","Purchase","40.00","Jordan Sample"
03/14/2026,03/15/2026,"SKYLARK AIR 100 PIER RD DOVER 19901 DE USA","Skylark Airways","Airlines","Purchase","40.00","Jordan Sample"
03/09/2026,03/09/2026,"DAILY CASH ADJUSTMENT","Daily Cash Adjustment","Debit","Debit","0.84","Jordan Sample"
03/02/2026,03/04/2026,"PINEGATE, INC. 9 MILL LN LARKSPUR 94939 CA USA","Pinegate, Inc.","Shopping","Credit","-120.00","Jordan Sample"
```

| Aspect | Rule |
| --- | --- |
| Detect | Line 1 is exactly the header above |
| Rows | Exactly 8 fields. The two dates are unquoted; every other field is quoted, including the amount |
| Dates | `MM/DD/YYYY`. `Transaction Date` is the purchase; `Clearing Date` is when it posted, 0 to 10 days later |
| Order | Newest first by `Clearing Date`. Chronological order is the file reversed |
| `Amount (USD)` | Two decimals, no thousands separators. Positive is a charge. Canonical amount is `-Amount` |
| `Type` | `Purchase` and `Debit` are positive; `Payment` and `Credit` are negative. `Debit` rows seen are `DAILY CASH ADJUSTMENT`; `Credit` rows are refunds |
| Status | Always `POSTED`: the export lists cleared transactions only |
| `date` | `Transaction Date` |
| Identity | `v1`, transaction date, clearing date, description, `Type`, amount, `Purchased By` |
| `merchantHint` | `Merchant` |
| `attrs` | `clearing_date`, `type`, `apple_category`, `merchant`, `purchased_by` |

- Identical rows are real here too (for example four equal airline charges on one day) and become one transaction with a count.
- `Category` is Apple's own guess. It is stored as `apple_category`, shown nowhere and tested by no rule (rules test description, merchant or account, 03 §2.1), and is not the budget category.
- There is no balance and no account identifier in the file.
- Payments read `ACH DEPOSIT INTERNET TRANSFER FROM ACCOUNT ENDING IN <4 digits>` and reach checking one to three days later.

Self-checks: header exact (`ERROR`); 8 fields per row (`ERROR`); clearing date not before transaction date (`WARN`); sign agrees with `Type` (`WARN`); clearing dates never increase (`WARN`).

## 6. Checks

```java
record Check(String id, Severity severity /* ERROR, WARN */, boolean passed, String message, Integer lineNo)
```
Most checks are **self-checks** that look at one file. A format may also supply **cross-file checks**, which compare the incoming file with the same account's accepted files; the import pipeline runs them after parsing. Both kinds are pure functions.

A check that could not be evaluated, because an earlier structure failure left it nothing to look at, is not reported at all: it is never shown as passed.

A file with a failed `ERROR` check is archived and reported, and contributes nothing to the ledger. `WARN` failures are shown in the import report and on the integrity screen. Check messages may quote line numbers and amounts from the file; they are stored in the database only, never logged at `INFO`.

## 7. Adding a source later

A source is one class implementing:

```java
interface SourceFormat {
    String id();                         // "citi-card-csv"
    int parserVersion();                 // bump when output for the same bytes would change
    boolean detect(FileProbe probe);     // looks at the first bytes and lines only
    ParsedFile parse(byte[] bytes);      // pure: no I/O, no clock
    default List<Check> crossCheck(List<AcceptedFile> existing, ParsedFile incoming) { return List.of(); }
}
```
`AcceptedFile` is an already accepted file of the same account: its original name and its observations. Registered in `FormatRegistry`, plus fixtures and a catalogue section on this page. Nothing else in the core changes. Formats that can identify the account from the file (OFX carries an account ID) may return it in `fileFacts` under `account_hint`.
