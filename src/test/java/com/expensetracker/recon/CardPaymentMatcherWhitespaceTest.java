package com.expensetracker.recon;

import com.expensetracker.config.Account;
import com.expensetracker.config.AccountType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@code cc-payment} debits frequently run two words together at a column boundary (e.g.
 * {@code Axis Ba} in the config vs {@code AxisBankCre} in the narration), or split one word
 * apart. {@link CardPaymentMatcher} must match as robustly as tagging's {@code Rule}, which is
 * case- <b>and</b> whitespace-insensitive. All data here is invented.
 */
class CardPaymentMatcherWhitespaceTest {

    private static Account card(String label, String bank, String pattern) {
        return new Account(label, AccountType.CREDIT_CARD, "TEST_CARD", "x", bank, pattern, false);
    }

    /** The real failure: pattern has a space, the narration joins the words. */
    @Test
    void matchesWhenNarrationJoinsWordsThePatternSeparates() {
        CardPaymentMatcher matcher = new CardPaymentMatcher(List.of(card("AXIS CC", "HDFC", "Axis Ba")));
        Account hit = matcher.match("HDFC",
                "HGAMP0000C0000000000-AxisBankCre-BI LLPAY-00000000000000 Value Dt 07/10/2026 Ref 000000000000");
        assertEquals("AXIS CC", hit.label());
    }

    /** Column wrapping can insert a space inside a word in the narration; squashing absorbs it. */
    @Test
    void matchesWhenNarrationSplitsAWordThePatternKeepsWhole() {
        CardPaymentMatcher matcher = new CardPaymentMatcher(List.of(card("AXIS CC", "HDFC", "AxisBank")));
        Account hit = matcher.match("HDFC", "SI HGALP0000000000000 Axi sBank-00000000");
        assertEquals("AXIS CC", hit.label());
    }

    /** Extra whitespace in the configured pattern must not stop a match either. */
    @Test
    void matchesWhenPatternHasRedundantWhitespace() {
        CardPaymentMatcher matcher = new CardPaymentMatcher(List.of(card("YES CC", "YES", "Credit  Card")));
        Account hit = matcher.match("YES", "AUTOPAY YBL ... CREDITCARD");
        assertEquals("YES CC", hit.label());
    }

    /** Squashing must not turn an unrelated narration into a match. */
    @Test
    void doesNotMatchUnrelatedNarration() {
        CardPaymentMatcher matcher = new CardPaymentMatcher(List.of(card("AXIS CC", "HDFC", "Axis Ba")));
        assertNull(matcher.match("HDFC",
                "IMPS-000000000000-Some Other Name-STCB-xxxxxxxxxx0000-IMPS transaction"));
    }
}
