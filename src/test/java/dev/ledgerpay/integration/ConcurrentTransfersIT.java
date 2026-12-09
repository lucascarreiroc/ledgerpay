package dev.ledgerpay.integration;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ledgerpay.application.LedgerIntegrityService;
import dev.ledgerpay.application.TransferCommand;
import dev.ledgerpay.application.TransferService;
import dev.ledgerpay.domain.InsufficientFundsException;
import dev.ledgerpay.domain.Money;
import dev.ledgerpay.domain.TransferKind;
import dev.ledgerpay.persistence.AccountRepository;
import dev.ledgerpay.persistence.TransferRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Hammers the same accounts from many threads at once. Without correct locking these tests would
 * expose lost updates, negative balances, deadlocks or duplicated transfers.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ConcurrentTransfersIT extends ApiTestSupport {

    @Autowired
    TransferService transfers;

    @Autowired
    AccountRepository accounts;

    @Autowired
    TransferRepository transferRepository;

    @Autowired
    LedgerIntegrityService integrity;

    @Test
    void bidirectionalConcurrentTransfersNeitherDeadlockNorLoseMoney() throws Exception {
        String a = registerAndLogin();
        String b = registerAndLogin();
        UUID aliceId = userId(a);
        UUID bobId = userId(b);
        UUID aliceAcc = UUID.fromString(openAccount(a, "BRL"));
        UUID bobAcc = UUID.fromString(openAccount(b, "BRL"));
        deposit(a, aliceAcc.toString(), "1000.00");
        deposit(b, bobAcc.toString(), "1000.00");

        int perDirection = 50;
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < perDirection; i++) {
            tasks.add(() -> transfers.execute(cmd(aliceId, aliceAcc, bobAcc, "3.00", UUID.randomUUID().toString())));
            tasks.add(() -> transfers.execute(cmd(bobId, bobAcc, aliceAcc, "1.00", UUID.randomUUID().toString())));
        }
        runConcurrently(tasks);

        // alice: 1000 - 50*3 + 50*1 = 900 ; bob: 1000 + 150 - 50 = 1100
        assertThat(accounts.findById(aliceAcc).orElseThrow().balance()).isEqualTo(new Money(90_000, "BRL"));
        assertThat(accounts.findById(bobAcc).orElseThrow().balance()).isEqualTo(new Money(110_000, "BRL"));
        assertThat(integrity.check().healthy()).isTrue();
    }

    @Test
    void concurrentWithdrawalsNeverOverdraw() throws Exception {
        String a = registerAndLogin();
        String b = registerAndLogin();
        UUID aliceId = userId(a);
        UUID aliceAcc = UUID.fromString(openAccount(a, "BRL"));
        UUID bobAcc = UUID.fromString(openAccount(b, "BRL"));
        deposit(a, aliceAcc.toString(), "100.00");

        AtomicInteger rejected = new AtomicInteger();
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            tasks.add(() -> {
                try {
                    return transfers.execute(cmd(aliceId, aliceAcc, bobAcc, "10.00", UUID.randomUUID().toString()));
                } catch (InsufficientFundsException e) {
                    rejected.incrementAndGet();
                    return null;
                }
            });
        }
        runConcurrently(tasks);

        assertThat(rejected.get()).isEqualTo(20);
        assertThat(accounts.findById(aliceAcc).orElseThrow().balance().amountMinor()).isZero();
        assertThat(accounts.findById(bobAcc).orElseThrow().balance().amountMinor()).isEqualTo(10_000);
    }

    @Test
    void concurrentDuplicatesWithSameIdempotencyKeyExecuteExactlyOnce() throws Exception {
        String a = registerAndLogin();
        String b = registerAndLogin();
        UUID aliceId = userId(a);
        UUID aliceAcc = UUID.fromString(openAccount(a, "BRL"));
        UUID bobAcc = UUID.fromString(openAccount(b, "BRL"));
        deposit(a, aliceAcc.toString(), "100.00");

        String key = UUID.randomUUID().toString();
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            tasks.add(() -> transfers.execute(cmd(aliceId, aliceAcc, bobAcc, "7.00", key)).transfer().getId());
        }
        List<Object> ids = runConcurrently(tasks);

        assertThat(ids).allMatch(id -> id.equals(ids.getFirst()));
        assertThat(transferRepository.findByInitiatedByAndIdempotencyKey(aliceId, key)).isPresent();
        assertThat(accounts.findById(aliceAcc).orElseThrow().balance().amountMinor()).isEqualTo(9_300);
    }

    /**
     * Every deposit debits the same system settlement account, so concurrent deposits from different
     * customers all contend for that one row. Regression: the system account used to be loaded into the
     * persistence context before being locked, so the lock returned a stale {@code @Version} and the
     * update failed with an optimistic-locking error (HTTP 500) whenever two deposits overlapped.
     */
    @Test
    void concurrentDepositsFromManyCustomersAllSucceed() throws Exception {
        int customers = 8;
        int depositsEach = 5;
        List<UUID> accountIds = new ArrayList<>();
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int c = 0; c < customers; c++) {
            String token = registerAndLogin();
            UUID owner = userId(token);
            UUID account = UUID.fromString(openAccount(token, "BRL"));
            accountIds.add(account);
            for (int i = 0; i < depositsEach; i++) {
                tasks.add(() -> transfers.execute(new TransferCommand(owner, TransferKind.DEPOSIT, null, account,
                        Money.of(new java.math.BigDecimal("2.00"), "BRL"), null, UUID.randomUUID().toString())));
            }
        }

        runConcurrently(tasks);

        for (UUID account : accountIds) {
            assertThat(accounts.findById(account).orElseThrow().balance()).isEqualTo(new Money(1_000, "BRL"));
        }
        assertThat(integrity.check().healthy()).isTrue();
    }

    private static TransferCommand cmd(UUID user, UUID from, UUID to, String amount, String key) {
        return new TransferCommand(user, TransferKind.TRANSFER, from, to,
                Money.of(new java.math.BigDecimal(amount), "BRL"), null, key);
    }

    private UUID userId(String token) throws Exception {
        String payload = new String(java.util.Base64.getUrlDecoder().decode(token.split("\\.")[1]));
        return UUID.fromString(json.readTree(payload).get("sub").asText());
    }

    /** Releases all tasks at the same instant to maximize contention. */
    private static List<Object> runConcurrently(List<Callable<Object>> tasks) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(16)) {
            List<Future<Object>> futures = tasks.stream()
                    .map(t -> pool.submit(() -> {
                        start.await();
                        return t.call();
                    }))
                    .toList();
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> f : futures) {
                results.add(f.get());
            }
            return results;
        }
    }
}
