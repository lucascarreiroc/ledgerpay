package dev.ledgerpay.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.ledgerpay.domain.Account;
import dev.ledgerpay.domain.AccountNotFoundException;
import dev.ledgerpay.persistence.AccountRepository;
import dev.ledgerpay.persistence.LedgerEntryRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

@ExtendWith(MockitoExtension.class)
class AccountServiceTest {

    @Mock AccountRepository accounts;
    @Mock LedgerEntryRepository entries;
    @InjectMocks AccountService service;

    final UUID owner = UUID.randomUUID();

    @Test
    void hidesAccountsOwnedBySomeoneElse() {
        Account foreign = Account.openCustomerAccount(UUID.randomUUID(), "BRL");
        when(accounts.findById(foreign.getId())).thenReturn(Optional.of(foreign));

        // 404 instead of 403: does not reveal that the account exists
        assertThatThrownBy(() -> service.getOwned(owner, foreign.getId()))
                .isInstanceOf(AccountNotFoundException.class);
    }

    @Test
    void statementPageSizeIsCappedAndSortedNewestFirst() {
        Account mine = Account.openCustomerAccount(owner, "BRL");
        when(accounts.findById(mine.getId())).thenReturn(Optional.of(mine));
        when(entries.findByAccountId(eq(mine.getId()), any())).thenReturn(Page.empty());

        service.statement(owner, mine.getId(), 0, 10_000);

        var pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(entries).findByAccountId(eq(mine.getId()), pageable.capture());
        assertThat(pageable.getValue().getPageSize()).isEqualTo(100);
        assertThat(pageable.getValue().getSort().getOrderFor("createdAt").isDescending()).isTrue();
    }

    @Test
    void statementOfForeignAccountNeverQueriesEntries() {
        Account foreign = Account.openCustomerAccount(UUID.randomUUID(), "BRL");
        when(accounts.findById(foreign.getId())).thenReturn(Optional.of(foreign));

        assertThatThrownBy(() -> service.statement(owner, foreign.getId(), 0, 20))
                .isInstanceOf(AccountNotFoundException.class);
        verify(entries, never()).findByAccountId(any(), any());
    }
}
