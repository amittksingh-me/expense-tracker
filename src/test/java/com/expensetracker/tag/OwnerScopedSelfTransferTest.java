package com.expensetracker.tag;

import com.expensetracker.config.ConfigLoader;
import com.expensetracker.parser.model.Sign;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static com.expensetracker.tag.Tag.EXPENSE;
import static com.expensetracker.tag.Tag.INTEREST;
import static com.expensetracker.tag.Tag.REFUND;
import static com.expensetracker.tag.Tag.SELF_TRANSFER;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Self-transfers are identified by matching the <b>counterparty</b>, and the counterparty rule is
 * scoped to the account's owner. This avoids the old failure mode where a merchant/insurer
 * narration that merely mentions the account holder's own name (a refund from a merchant, or an
 * FD redemption) was mis-tagged as a transfer.
 *
 * <p>All data here is invented. HDFC belongs to "Sample Owner"; YES belongs to "Sample Spouse".
 * The rule set mirrors the recommended production config, including rule order and sign scoping.
 */
class OwnerScopedSelfTransferTest {

    private static final String HDFC = "HDFC";
    private static final String YES = "YES";
    private static final LocalDate ANY_DATE = LocalDate.of(2026, 10, 11);
    private static final BigDecimal AMOUNT = new BigDecimal("100.00");

    /** Sanitized mirror of the recommended rules — no real names, accounts, or merchant list. */
    private static final String CONFIG = """
            keychainService: test
            masterSheet: Expenses
            inputWorkbook: /tmp/in.xlsx
            outputWorkbook: /tmp/out.xlsx
            workingDir: /tmp
            accounts:
              - { label: HDFC, type: bank, format: HDFC_BANK, pdf: 'h\\.pdf' }
              - { label: NIYO, type: bank, format: NIYO_BANK, pdf: 'n\\.pdf' }
              - { label: 'YES', type: bank, format: YES_BANK, pdf: 'y\\.pdf' }
            rules:
              - { pattern: 'CAMS', tag: INVESTMENT }
              - { pattern: 'Interest paid', sign: CREDIT, tag: INTEREST }
              - { pattern: 'auto_redemption', sign: CREDIT, tag: INTEREST }
              - { account: HDFC, pattern: 'SAMPLEINSURER', sign: DEBIT, tag: EXPENSE }
              # Counterparty rules: in the owner's accounts match the spouse; in the spouse's
              # accounts match the owner. Never match the holder's own name in their own account.
              - { account: HDFC, pattern: 'Sample Spouse', tag: SELF_TRANSFER }
              - { account: HDFC, pattern: 'Sample Owner Other', tag: SELF_TRANSFER }
              - { account: NIYO, pattern: 'Sample Spouse', tag: SELF_TRANSFER }
              # The incoming self-transfer leg names the owner as the sender at his other bank.
              - { account: NIYO, pattern: 'Sample Owner', tag: SELF_TRANSFER }
              - { account: 'YES', pattern: 'Sample Owner', tag: SELF_TRANSFER }
              - { account: 'YES', pattern: 'From:samplespouse@', sign: CREDIT, tag: SELF_TRANSFER }
            """;

    private static final TaggingEngine ENGINE = new TaggingEngine(
            new ConfigLoader()
                    .load(new ByteArrayInputStream(CONFIG.getBytes(StandardCharsets.UTF_8)))
                    .rules());

    /** Insurance premium debit: the policyholder's name appears, but the specific rule is above it. */
    @Test
    void insurerDebitNamingTheSpouseIsExpense() {
        assertTag(HDFC, Sign.DEBIT,
                "ACH DR TP ACH SAMPLEINSURER 2 000000000000 000000000 SAMPLE SPOUSE 10",
                EXPENSE);
    }

    /** FD auto-redemption credit mentions the account holder twice — it is interest, not a transfer. */
    @Test
    void autoRedemptionCreditIsInterest() {
        assertTag(YES, Sign.CREDIT,
                "int. auto_redemption SAMPLE SPOUSE 000000000000000 -11-OCT-2026 -SAMPLE SPOUSE",
                INTEREST);
    }

    /** Merchant refund in the spouse's own account: her name is the beneficiary, not the counterparty. */
    @Test
    void merchantRefundNamingTheAccountHolderIsRefund() {
        assertTag(YES, Sign.CREDIT,
                "000000000000000/CT0000000000/SAMPLE SPOUSE/SAMPLE MERCHANT",
                REFUND);
    }

    /** Owner's account → spouse's name is the counterparty. */
    @Test
    void transferToSpouseIsSelfTransfer() {
        assertTag(HDFC, Sign.DEBIT,
                "IMPS-000000000000-Sample Spouse-STCB-xxxxxxxxxx0000-IMPS transaction "
                        + "Value Dt 16/10/2026 Ref 000000000000",
                SELF_TRANSFER);
    }

    /** Spouse's account → owner's name is the counterparty. */
    @Test
    void transferToOwnerFromSpousesAccountIsSelfTransfer() {
        assertTag(YES, Sign.DEBIT,
                "IMPS/NA/XXXX0000/RRN:000000000000/00000000000000000000/"
                        + "HDFC BANK/SAMPLE OWNER/for tickets",
                SELF_TRANSFER);
    }

    /** The same own VPA appears in {@code From:} on every debit — without sign scoping it over-matches. */
    @Test
    void ownVpaOnFromInADebitIsNotASelfTransfer() {
        assertTag(YES, Sign.DEBIT,
                "UPI/000000000001/From:samplespouse@okhdfcbank/To:randommerchant@ybl/UPI",
                EXPENSE);
    }

    /** A third party paying into the spouse's account is not a transfer between own accounts. */
    @Test
    void thirdPartyCreditToSpouseIsRefund() {
        assertTag(YES, Sign.CREDIT,
                "UPI/000000000002/From:randomperson@oksbi/To:samplespouse@oksbi/UPI",
                REFUND);
    }

    /** A credit from the spouse's own VPA (her other account) is a self-transfer. */
    @Test
    void creditFromOwnVpaIsSelfTransfer() {
        assertTag(YES, Sign.CREDIT,
                "UPI/000000000003/From:samplespouse@okone/To:samplespouse@oktwo/UPI",
                SELF_TRANSFER);
    }

    /** The incoming leg of an own-account transfer names the owner as the sender. */
    @Test
    void incomingCreditFromOwnOtherBankIsSelfTransfer() {
        assertTag("NIYO", Sign.CREDIT,
                "IMPS/P2A/INET/000000000000/SAMPLE OWNER/STCB00",
                SELF_TRANSFER);
    }

    /** Bank interest using the word form (not the {@code Int.Pd} abbreviation). */
    @Test
    void bankInterestCreditIsInterest() {
        assertTag(HDFC, Sign.CREDIT,
                "Interest paid till 30-SEP-2026 Value Dt 30/09/2026",
                INTEREST);
    }

    private static void assertTag(String bank, Sign sign, String description, Tag expected) {
        BankTxn txn = new BankTxn(bank, ANY_DATE, description, AMOUNT, sign);
        assertEquals(expected, ENGINE.tag(List.of(txn)).get(0).tag(), description);
    }
}
