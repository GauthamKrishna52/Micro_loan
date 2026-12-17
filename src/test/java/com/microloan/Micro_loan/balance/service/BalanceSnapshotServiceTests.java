package com.microloan.Micro_loan.balance.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.microloan.Micro_loan.balance.dto.BalanceResponse.SuggestedPayment;
import com.microloan.Micro_loan.balance.entity.BalanceSnapshot;
import com.microloan.Micro_loan.balance.repository.BalanceRefreshLockRepository;
import com.microloan.Micro_loan.balance.repository.BalanceSnapshotRepository;
import com.microloan.Micro_loan.connection.entity.ConnectionRequest;
import com.microloan.Micro_loan.connection.repository.ConnectionRequestRepository;
import com.microloan.Micro_loan.transaction.entity.MoneyTransaction;
import com.microloan.Micro_loan.transaction.entity.MoneyTransaction.Status;
import com.microloan.Micro_loan.transaction.entity.MoneyTransaction.Visibility;
import com.microloan.Micro_loan.transaction.repository.MoneyTransactionRepository;
import com.microloan.Micro_loan.user.entity.User;
import com.microloan.Micro_loan.user.repository.UserRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class BalanceSnapshotServiceTests {
    @Test void rebuildsOldSnapshotsWithTheSharedTenRupeeSuggestionAndSeparatePrivateLoans() {
        var connections = mock(ConnectionRequestRepository.class);
        var transactions = mock(MoneyTransactionRepository.class);
        var snapshots = mock(BalanceSnapshotRepository.class);
        var users = mock(UserRepository.class);
        var service = new BalanceSnapshotService(connections, transactions, snapshots,
                mock(BalanceRefreshLockRepository.class), users);
        User a = user("A"), b = user("B"), c = user("C");
        var members = Set.of(a.getId(), b.getId(), c.getId());
        for (User user : List.of(a, b, c)) {
            when(users.findByEmail(user.getEmail())).thenReturn(Optional.of(user));
        }
        when(users.findAllById(any())).thenAnswer(call -> {
            Iterable<UUID> ids = call.getArgument(0);
            Set<UUID> requested = new HashSet<>();
            ids.forEach(requested::add);
            return List.of(a, b, c).stream().filter(user -> requested.contains(user.getId())).toList();
        });
        when(connections.findConnectedUserIds(a.getId())).thenReturn(List.copyOf(members));
        when(connections.findConnectionsWithinNetwork(members, ConnectionRequest.Status.ACCEPTED))
                .thenReturn(List.of(link(a, b), link(a, c), link(c, b)));
        when(transactions.findNetworkTransactions(members, Status.CONFIRMED, Visibility.SHARED))
                .thenReturn(List.of(loan(c, a, 10), loan(b, c, 100)));
        var privateLoans = List.of(loan(b, a, 500), loan(b, a, 450));
        privateLoans.forEach(loan -> loan.setVisibility(Visibility.INCOGNITO));
        for (User user : List.of(a, b)) {
            when(transactions.findPersonalEntries(user.getId(), Visibility.INCOGNITO,
                    Set.of(Status.CONFIRMED, Status.REPORTED_PAID))).thenReturn(privateLoans);
        }

        Map<UUID, BalanceSnapshot> stored = new HashMap<>();
        var stale = new BalanceSnapshot();
        stale.setUserId(a.getId());
        stale.setSnapshotJson("{\"settlementVersion\":2,\"balance\":null}");
        stored.put(a.getId(), stale);
        when(snapshots.findByUserId(any())).thenAnswer(call -> Optional.ofNullable(stored.get(call.getArgument(0))));
        when(snapshots.findAllByUserIdIn(members)).thenReturn(List.of(stale));
        when(snapshots.saveAll(any())).thenAnswer(call -> {
            List<BalanceSnapshot> saved = call.getArgument(0);
            saved.forEach(snapshot -> stored.put(snapshot.getUserId(), snapshot));
            return saved;
        });

        var aBalance = service.getBalance(a.getEmail()).currencies().getFirst();
        var bBalance = service.getBalance(b.getEmail()).currencies().getFirst();
        var cBalance = service.getBalance(c.getEmail()).currencies().getFirst();
        var aToB = new SuggestedPayment(a.getId(), "A", b.getId(), "B", BigDecimal.TEN);
        var cToB = new SuggestedPayment(c.getId(), "C", b.getId(), "B", BigDecimal.valueOf(90));
        assertEquals(BigDecimal.valueOf(960), aBalance.netAmount());
        assertEquals(List.of(aToB), aBalance.suggestedPayments().stream().filter(p -> !p.privatePayment()).toList());
        assertEquals(List.of(450, 500), aBalance.suggestedPayments().stream().filter(SuggestedPayment::privatePayment)
                .map(p -> p.amount().intValueExact()).sorted().toList());
        assertEquals(Set.of(aToB, cToB), Set.copyOf(bBalance.suggestedPayments().stream()
                .filter(p -> !p.privatePayment()).toList()));
        assertEquals(List.of(cToB), cBalance.suggestedPayments());
    }

    private static User user(String name) {
        var user = new User();
        user.setId(UUID.randomUUID());
        user.setName(name);
        user.setEmail(name + "@example.com");
        return user;
    }

    private static ConnectionRequest link(User from, User to) {
        var link = new ConnectionRequest();
        link.setRequester(from);
        link.setRecipient(to);
        link.setStatus(ConnectionRequest.Status.ACCEPTED);
        return link;
    }

    private static MoneyTransaction loan(User payer, User recipient, int amount) {
        var loan = new MoneyTransaction();
        ReflectionTestUtils.setField(loan, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(loan, "createdAt", Instant.EPOCH);
        loan.setPayer(payer);
        loan.setRecipient(recipient);
        loan.setCurrency("INR");
        loan.setAmount(BigDecimal.valueOf(amount));
        loan.setTrackedLoan(true);
        loan.setStatus(Status.CONFIRMED);
        return loan;
    }
}
