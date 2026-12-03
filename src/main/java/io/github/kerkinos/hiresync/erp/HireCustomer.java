package io.github.kerkinos.hiresync.erp;

/** The customer of a hire, as the ERP shows it inside the hire. */
public record HireCustomer(String accountNo, String name) {

    // The name is personal data and must stay out of logs, so only the account number is shown.
    @Override
    public String toString() {
        return "HireCustomer[accountNo=" + accountNo + "]";
    }
}
