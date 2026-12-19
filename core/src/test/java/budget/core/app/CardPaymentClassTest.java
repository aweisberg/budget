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

import static budget.core.app.Pipeline.citi;
import static budget.core.app.Pipeline.description;
import static budget.core.app.Pipeline.rule;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import budget.core.classify.CardPayments;
import budget.core.ingest.Status;
import budget.core.ingest.formats.bofa.BofaCheckingCsv;
import budget.core.ingest.formats.citi.CitiCardCsv;
import budget.core.store.Stored;
import budget.core.store.TxnVersion;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Card payments in {@code txn_class} (03 §2, §5.1): told by the format, paired with checking, and found again
 * after everything that changes the ledger or a decision. The ledger is invented: checking pays the card's
 * 500.00 two days after the card receives it.
 */
class CardPaymentClassTest {
    private static final String CHK = "chk";
    private static final String CARD = "card";
    private static final String RECEIVED = "AUTOPAY 480922317745013RAUTOPAY AUTO-PMT";
    private static final String PAID = "PINEGATE AUTOPAY DES:PAYMENT ID:1 INDN:JORDAN SAMPLE CO ID:2 WEB";
    /** The payment's name on the card, as the normaliser makes it of the description. */
    private static final String AUTOPAY = "Autopay 480922317745013rautopay Auto-PMT";
    private static final String CARD_SIDE = cardSide("-");
    private static final String BANK_SIDE = bankSide("-");
    private static final byte[] CHECKING = ("""
            Description,,Summary Amt.
            Beginning balance as of 03/01/2026,,"5,000.00"
            Total credits,,"0.00"
            Total debits,,"-1,330.00"
            Ending balance as of 03/31/2026,,"3,670.00"

            Date,Description,Amount,Running Bal.
            03/01/2026,Beginning balance as of 03/01/2026,,"5,000.00"
            03/05/2026,"HARBOR RENT","-800.00","4,200.00"
            03/12/2026,"%s","-500.00","3,700.00"
            03/20/2026,"Check 1041","-30.00","3,670.00"
            """.formatted(PAID)).getBytes(StandardCharsets.UTF_8);
    private static final byte[] ON_CARD = citi("Cleared,03/14/2026,CAFE,4.00,",
            "Cleared,03/10/2026,\"" + RECEIVED + "\",,-500.00", "Cleared,03/02/2026,GROCER,25.00,");

    /** The two sides as {@link Pipeline#classified} gives them, with the rule that is not asked. */
    private static String cardSide(Object rule) {
        return "none | " + AUTOPAY + " | payment of card | " + rule;
    }

    private static String bankSide(Object rule) {
        return "none | Pinegate Autopay | payment of card | " + rule;
    }

    @TempDir
    Path home;

    Pipeline p;

    @AfterEach
    void close() {
        p.close();
    }

    /** A new home with the two accounts and the default categories. */
    private void open() {
        p = new Pipeline(home);
        p.accounts(CHK + ":" + BofaCheckingCsv.ID, CARD + ":" + CitiCardCsv.ID);
        p.categories.seedDefaults();
    }

    private long card() {
        return p.upload("2026-04-01T10:00:00Z", ON_CARD, "card.csv").file().id();
    }

    private long checking() {
        return p.upload("2026-04-02T10:00:00Z", CHECKING, "checking.csv").file().id();
    }

    /** The two sides as {@link Pipeline#classified} gives them: the card's, then checking's. */
    private List<String> sides() {
        return List.of(String.valueOf(p.classified(CARD).get(RECEIVED)), String.valueOf(p.classified(CHK).get(PAID)));
    }

    @Test
    void theCardSideIsAPaymentByItselfAndCheckingsSideOnceTheCardSideIsThere() {
        open();
        checking();
        assertEquals(Map.of("HARBOR RENT", "none | Harbor Rent | none | -", PAID, "none | Pinegate Autopay | none | -",
                "Check 1041", "none | Check | none | -"), p.classified(CHK));

        card();
        assertEquals(List.of(CARD_SIDE, BANK_SIDE), sides());
        assertEquals(Map.of("CAFE", "none | Cafe | none | -", RECEIVED, CARD_SIDE,
                "GROCER", "none | Grocer | none | -"), p.classified(CARD));
        assertEquals("none | Harbor Rent | none | -", p.classified(CHK).get("HARBOR RENT"));
        Map<String, CardPayments.Payment> payments = p.db.read(p.categorizer::payments);
        assertEquals(Map.of(p.key(CARD, RECEIVED), new CardPayments.Payment(CARD, List.of(p.key(CHK, PAID))),
                p.key(CHK, PAID), new CardPayments.Payment(CARD, List.of(p.key(CARD, RECEIVED)))), payments);
    }

    @Test
    void withdrawingAFileUndoesThePairingAndBringingItBackPairsAgain() {
        open();
        long card = card();
        assertEquals(List.of(CARD_SIDE, "null"), sides());
        long checking = checking();
        assertEquals(List.of(CARD_SIDE, BANK_SIDE), sides());

        p.ingest.withdraw(card);
        assertEquals(List.of("null", "none | Pinegate Autopay | none | -"), sides());
        assertEquals(3, p.classes().size());

        p.upload("2026-04-03T10:00:00Z", ON_CARD, "card again.csv");
        assertEquals(List.of(CARD_SIDE, BANK_SIDE), sides());

        p.ingest.withdraw(checking);
        assertEquals(List.of(CARD_SIDE, "null"), sides());
    }

    @Test
    void aFileAssignedToTheCardLaterPairsThen() {
        p = new Pipeline(home);
        p.accounts(CHK + ":" + BofaCheckingCsv.ID, CARD + ":" + CitiCardCsv.ID, "card-two:" + CitiCardCsv.ID);
        checking();
        long waiting = card();
        assertEquals(List.of("null", "none | Pinegate Autopay | none | -"), sides());

        p.ingest.assign(waiting, CARD);
        assertEquals(List.of(CARD_SIDE, BANK_SIDE), sides());
    }

    @Test
    void aRuleDecidesNeitherSideAndStillNamesThem() {
        open();
        long transfers = p.category("Account Transfers");
        long byBank = p.rules.add(rule(transfers, "Pinegate", description("PINEGATE AUTOPAY"))).rule().id();
        checking();
        assertEquals("Account Transfers | Pinegate | rule | " + byBank, p.classified(CHK).get(PAID));

        card();
        long byCard = p.rules.add(rule(transfers, null, description("AUTO-PMT"))).rule().id();
        assertEquals(List.of(cardSide(byCard), "none | Pinegate | payment of card | " + byBank), sides());
        assertEquals(Map.of(), p.browse.ruleStanding().entrySet().stream()
                .filter(e -> e.getValue().decides() > 0).collect(LinkedHashMap::new,
                        (m, e) -> m.put(e.getKey(), e.getValue()), Map::putAll));
    }

    @Test
    void aDecisionOnEitherSideIsNoPaymentAndFreesTheOtherUntilItIsCleared() {
        open();
        card();
        checking();
        long transfers = p.category("Account Transfers");
        long rule = p.rules.add(rule(transfers, null, description("AUTOPAY"))).rule().id();
        String received = p.key(CARD, RECEIVED);
        String paid = p.key(CHK, PAID);
        String cardSide = cardSide(rule);
        String bankSide = bankSide(rule);
        assertEquals(List.of(cardSide, bankSide), sides());

        // A note, a name and hiding nothing decide no category: the pair stands.
        p.decisions.setNote(received, "paid in full");
        p.decisions.setMerchant(paid, "Pinegate");
        assertEquals(List.of(cardSide, bankSide.replace("Pinegate Autopay", "Pinegate")), sides());
        p.decisions.setMerchant(paid, null);

        long shopping = p.category("Shopping");
        p.decisions.setCategory(received, shopping);
        assertEquals(List.of("Shopping | " + AUTOPAY + " | manual | " + rule,
                "Account Transfers | Pinegate Autopay | rule | " + rule), sides());
        p.decisions.setCategory(received, null);
        assertEquals(List.of(cardSide, bankSide), sides());

        // The card's side is told by its format, so it stays a payment, now without its other side.
        p.decisions.setCategory(paid, shopping);
        assertEquals(List.of(cardSide, "Shopping | Pinegate Autopay | manual | " + rule), sides());
        assertEquals(new CardPayments.Payment(CARD, List.of()), p.db.read(p.categorizer::payments).get(received));
        p.decisions.setCategory(paid, null);
        assertEquals(List.of(cardSide, bankSide), sides());

        // With its one copy hidden checking's side is in no list, and is left to the rules.
        p.decisions.setHiddenCount(paid, 1);
        assertEquals(List.of(cardSide, "Account Transfers | Pinegate Autopay | rule | " + rule), sides());
    }

    @Test
    void aPaymentThatHasNotPostedIsNotOne() {
        open();
        checking();
        p.upload("2026-04-01T10:00:00Z", citi("Pending,03/10/2026,\"" + RECEIVED + "\",,-500.00"), "card.csv");
        assertEquals(Status.PENDING, p.current(CARD).getFirst().value().status());
        assertEquals(List.of("none | " + AUTOPAY + " | none | -", "none | Pinegate Autopay | none | -"), sides());
    }

    @Test
    void aReparseFindsThePaymentsAgain() {
        open();
        card();
        checking();

        // The parser fix gives the payment another description that is still a payment's, and so another key.
        String fixed = RECEIVED.replace("480922317745013", "480922317745014");
        String old = p.key(CARD, RECEIVED);
        p.clock.set(p.clock.instant().plusSeconds(3600));
        p.reparse(FixedCiti.registry(RECEIVED, fixed)).reparse();
        assertFalse(p.classes().containsKey(old));
        assertEquals(List.of(CARD_SIDE.replace("480922317745013", "480922317745014"), BANK_SIDE),
                List.of(p.classified(CARD).get(fixed), p.classified(CHK).get(PAID)));
        assertEquals(List.of(p.key(CARD, fixed)), p.db.read(p.categorizer::payments).get(p.key(CHK, PAID)).others());
    }

    /**
     * Over {@link SamplesHome}: for each card, the payments its format identifies, those paired with checking,
     * and those left unpaired although checking's samples cover their date.
     */
    @Test
    void theSamplesPaymentsPairWithCheckingWhereItsFilesReach() {
        p = SamplesHome.imported(home);
        Map<String, CardPayments.Payment> payments = p.db.read(p.categorizer::payments);
        List<TxnVersion> checking = p.current("bofa-checking").stream().map(Stored::value).toList();
        List<LocalDate> covered = checking.stream().map(TxnVersion::date).sorted().toList();
        Map<String, List<Integer>> byCard = new LinkedHashMap<>();
        for (String card : List.of("citi-card", "robinhood-card", "apple-card")) {
            int identified = 0;
            int paired = 0;
            int unpairedInside = 0;
            for (TxnVersion t : p.current(card).stream().map(Stored::value).toList()) {
                CardPayments.Payment payment = payments.get(t.key());
                if (payment == null) {
                    continue;
                }
                identified++;
                boolean inside = !t.date().isBefore(covered.getFirst()) && !t.date().isAfter(covered.getLast());
                paired += payment.others().isEmpty() ? 0 : 1;
                unpairedInside += payment.others().isEmpty() && inside ? 1 : 0;
            }
            byCard.put(card, List.of(identified, paired, unpairedInside));
        }
        assertEquals(Map.of("citi-card", List.of(12, 6, 0), "robinhood-card", List.of(17, 17, 0),
                "apple-card", List.of(26, 8, 0)), byCard);
        // Each pairing is one card side and one debit of checking.
        assertEquals(6 + 17 + 8, checking.stream().filter(t -> payments.containsKey(t.key())).count());
    }
}
