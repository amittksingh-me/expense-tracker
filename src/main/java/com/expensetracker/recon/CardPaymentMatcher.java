package com.expensetracker.recon;

import com.expensetracker.config.Account;

import java.util.List;

/**
 * Resolves which credit card a {@code cc-payment} bank debit pays, using the mandate (paying
 * bank) plus each card's payment-identification pattern. Shared by transaction processing (to
 * label the System Note) and by reconciliation — one place for the matching logic.
 */
public final class CardPaymentMatcher {

    private final List<Account> cards;

    public CardPaymentMatcher(List<Account> cards) {
        this.cards = cards;
    }

    /** The matched card, or {@code null} if none; fails loud if it matches more than one. */
    public Account match(String bank, String description) {
        String desc = squash(description);
        List<Account> hits = cards.stream()
                .filter(c -> !c.skip())
                .filter(c -> c.mandateBank() != null && c.mandateBank().equalsIgnoreCase(bank))
                .filter(c -> c.paymentPattern() != null && desc.contains(squash(c.paymentPattern())))
                .toList();
        if (hits.size() > 1) {
            throw new IllegalStateException("cc-payment matches multiple cards: \"" + description
                    + "\" -> " + hits.stream().map(Account::label).toList());
        }
        return hits.isEmpty() ? null : hits.get(0);
    }

    /**
     * Lower-case and strip all whitespace, mirroring {@code Rule}'s whitespace-insensitive match.
     * Statement narrations run words together at column boundaries ({@code Axis Ba} →
     * {@code AxisBankCre}) or split one word apart ({@code AxisBank} → {@code Axi sBank}), so a
     * raw substring test would miss the very debits this matcher exists to resolve.
     */
    private static String squash(String s) {
        return s.toLowerCase().replaceAll("\\s+", "");
    }
}
