package io.github.kerkinos.hiresync.erp;

/**
 * A customer account in the hire ERP: the party that hires the machines.
 *
 * <p>The ERP sends more fields than these, for example a contact and an address. The connector does not need them, so
 * the record does not name them, and the JSON library ignores every property the record does not name.
 *
 * <p>{@code accountType} and {@code currencyCode} are null when the ERP leaves them out.
 */
public record Account(String accountNo, String name, AccountType accountType, String currencyCode) {

    public enum AccountType {
        TRADE, PRIVATE, INTERNAL, SUPPLIER
    }

    // A customer's name is personal data and must stay out of logs, so only the account number is shown.
    @Override
    public String toString() {
        return "Account[accountNo=" + accountNo + "]";
    }
}
