package dev.ledgerpay.application;

import dev.ledgerpay.domain.AccessDeniedToAccountException;
import dev.ledgerpay.domain.Account;
import dev.ledgerpay.domain.AccountNotFoundException;
import dev.ledgerpay.domain.LedgerEntry;
import dev.ledgerpay.persistence.AccountRepository;
import dev.ledgerpay.persistence.LedgerEntryRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {

    private final AccountRepository accounts;
    private final LedgerEntryRepository entries;

    public AccountService(AccountRepository accounts, LedgerEntryRepository entries) {
        this.accounts = accounts;
        this.entries = entries;
    }

    @Transactional
    public Account open(UUID ownerId, String currency) {
        return accounts.save(Account.openCustomerAccount(ownerId, currency));
    }

    @Transactional(readOnly = true)
    public List<Account> listOwnedBy(UUID ownerId) {
        return accounts.findByOwnerIdOrderByCreatedAtAsc(ownerId);
    }

    @Transactional(readOnly = true)
    public Account getOwned(UUID ownerId, UUID accountId) {
        Account account = accounts.findById(accountId).orElseThrow(() -> new AccountNotFoundException(accountId));
        if (!account.isOwnedBy(ownerId)) {
            // Do not reveal whether someone else's account exists.
            throw new AccountNotFoundException(accountId);
        }
        return account;
    }

    @Transactional(readOnly = true)
    public Page<LedgerEntry> statement(UUID ownerId, UUID accountId, int page, int size) {
        getOwned(ownerId, accountId);
        var pageable = PageRequest.of(page, Math.min(size, 100), Sort.by(Sort.Direction.DESC, "createdAt"));
        return entries.findByAccountId(accountId, pageable);
    }

    static void requireOwnership(Account account, UUID userId) {
        if (!account.isOwnedBy(userId)) {
            throw new AccessDeniedToAccountException(account.getId());
        }
    }
}
