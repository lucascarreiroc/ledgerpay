package dev.ledgerpay.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccountTest {

    private final Account account = Account.openCustomerAccount(UUID.randomUUID(), "BRL");

    @Test
    void creditAndDebitUpdateBalance() {
        account.credit(new Money(1000, "BRL"));
        Money after = account.debit(new Money(300, "BRL"));

        assertThat(after).isEqualTo(new Money(700, "BRL"));
        assertThat(account.balance()).isEqualTo(new Money(700, "BRL"));
    }

    @Test
    void customerAccountCannotGoNegative() {
        account.credit(new Money(100, "BRL"));

        assertThatThrownBy(() -> account.debit(new Money(101, "BRL")))
                .isInstanceOf(InsufficientFundsException.class);
        assertThat(account.balance().amountMinor()).isEqualTo(100);
    }

    @Test
    void rejectsZeroOrNegativeAmounts() {
        assertThatThrownBy(() -> account.credit(new Money(0, "BRL"))).isInstanceOf(InvalidAmountException.class);
        assertThatThrownBy(() -> account.credit(new Money(-5, "BRL"))).isInstanceOf(InvalidAmountException.class);
    }

    @Test
    void rejectsDifferentCurrency() {
        assertThatThrownBy(() -> account.credit(new Money(10, "USD"))).isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void transferRequiresDistinctAccounts() {
        UUID same = UUID.randomUUID();
        assertThatThrownBy(() -> new Transfer(TransferKind.TRANSFER, UUID.randomUUID(), same, same,
                new Money(1, "BRL"), null, "k", "h"))
                .isInstanceOf(InvalidTransferException.class);
    }
}
