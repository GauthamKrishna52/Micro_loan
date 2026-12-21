package com.microloan.Micro_loan.balance.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microloan.Micro_loan.balance.dto.BalanceResponse;
import com.microloan.Micro_loan.balance.dto.BalanceResponse.CurrencyBalance;
import com.microloan.Micro_loan.balance.dto.BalanceResponse.Direction;
import com.microloan.Micro_loan.balance.dto.BalanceResponse.IncludedTransaction;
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
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
public class BalanceSnapshotService {

    private static final int SETTLEMENT_VERSION = 4;

    private final ConnectionRequestRepository connectionRepository;
    private final MoneyTransactionRepository transactionRepository;
    private final BalanceSnapshotRepository snapshotRepository;
    private final BalanceRefreshLockRepository refreshLockRepository;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public BalanceSnapshotService(ConnectionRequestRepository connectionRepository,
                                  MoneyTransactionRepository transactionRepository,
                                  BalanceSnapshotRepository snapshotRepository,
                                  BalanceRefreshLockRepository refreshLockRepository,
                                  UserRepository userRepository) {
        this.connectionRepository = connectionRepository;
        this.transactionRepository = transactionRepository;
        this.snapshotRepository = snapshotRepository;
        this.refreshLockRepository = refreshLockRepository;
        this.userRepository = userRepository;
    }

    // Serialize validation and reservation with snapshot refreshes, including legacy repayments.
    public void lockBalances() {
        refreshLockRepository.acquire();
    }

    public BalanceResponse getBalance(String email) {
        User currentUser = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        BalanceSnapshot snapshot = snapshotRepository.findByUserId(currentUser.getId()).orElse(null);
        if (snapshot == null || !snapshot.getSnapshotJson().startsWith(
                "{\"settlementVersion\":" + SETTLEMENT_VERSION + ",")) {
            refreshForUser(currentUser.getId());
            snapshot = snapshotRepository.findByUserId(currentUser.getId())
                    .orElseThrow(() -> new IllegalStateException("Balance snapshot was not created"));
        }
        BalanceResponse shared = withCurrentNames(deserialize(snapshot.getSnapshotJson()), currentUser.getId());
        var personal = transactionRepository.findPersonalEntries(currentUser.getId(), Visibility.INCOGNITO,
                Set.of(Status.CONFIRMED, Status.REPORTED_PAID));
        return PrivateBalances.include(shared, personal);
    }

    // Reserve each reported payment against its own suggestion first. If a new loan
    // reroutes a debt, the same money must not become payable to another friend.
    private List<SuggestedPayment> reservePending(List<SuggestedPayment> payments, Map<UUID, BigDecimal> nets,
                                                   List<MoneyTransaction> pending) {
        if (pending.isEmpty()) return payments;
        var outgoing = new HashMap<>(nets);
        Map<UUID, BigDecimal> incoming = new HashMap<>();
        nets.forEach((id, net) -> incoming.put(id, net.negate()));
        Map<SettlementPlanner.Pair, BigDecimal> reserved = new HashMap<>();
        for (var tx : pending) {
            UUID from = tx.getPayer().getId();
            UUID to = tx.getRecipient().getId();
            outgoing.merge(from, tx.getAmount().negate(), BigDecimal::add);
            incoming.merge(to, tx.getAmount().negate(), BigDecimal::add);
            reserved.merge(new SettlementPlanner.Pair(from, to), tx.getAmount(), BigDecimal::add);
        }
        var available = new ArrayList<SuggestedPayment>();
        for (var payment : payments) {
            UUID from = payment.fromUserId();
            UUID to = payment.toUserId();
            var pair = new SettlementPlanner.Pair(from, to);
            var amount = payment.amount().subtract(reserved.getOrDefault(pair, BigDecimal.ZERO))
                    .min(outgoing.get(from)).min(incoming.get(to));
            if (amount.signum() <= 0) continue;
            available.add(new SuggestedPayment(from, payment.fromName(), to, payment.toName(), amount));
            outgoing.merge(from, amount.negate(), BigDecimal::add);
            incoming.merge(to, amount.negate(), BigDecimal::add);
        }
        return available;
    }

    public void refreshForUser(UUID userId) {
        refreshLockRepository.acquire();
        Set<UUID> component = new LinkedHashSet<>(connectionRepository.findConnectedUserIds(userId));
        rebuildComponent(component);
    }

    public void refreshComponentsFor(Collection<UUID> seedUserIds) {
        if (seedUserIds.isEmpty()) return;
        refreshLockRepository.acquire();
        Set<UUID> remainingSeeds = new LinkedHashSet<>(seedUserIds);
        while (!remainingSeeds.isEmpty()) {
            UUID seed = remainingSeeds.iterator().next();
            Set<UUID> component = new LinkedHashSet<>(connectionRepository.findConnectedUserIds(seed));
            if (component.isEmpty()) component.add(seed);
            remainingSeeds.removeAll(component);
            rebuildComponent(component);
        }
    }

    private void rebuildComponent(Set<UUID> componentIds) {
        if (componentIds.isEmpty()) return;
        var personalCurrencies = calculateComponent(componentIds);
        String calculatedAt = Instant.now().toString();
        Map<UUID, BalanceSnapshot> existingSnapshots = snapshotRepository.findAllByUserIdIn(componentIds).stream()
                .collect(Collectors.toMap(BalanceSnapshot::getUserId, snapshot -> snapshot));
        List<BalanceSnapshot> snapshots = new ArrayList<>();
        for (UUID memberId : personalCurrencies.keySet()) {
            BalanceResponse response = new BalanceResponse(memberId, calculatedAt,
                    personalCurrencies.getOrDefault(memberId, List.of()));
            BalanceSnapshot snapshot = existingSnapshots.getOrDefault(memberId, new BalanceSnapshot());
            snapshot.setUserId(memberId);
            snapshot.setSnapshotJson(serialize(response));
            snapshots.add(snapshot);
        }
        snapshotRepository.saveAll(snapshots);
    }

    // Preview must never create a snapshot or acquire a write lock on a cache miss.
    @Transactional(readOnly = true)
    public BalanceResponse previewBalance(UUID userId) {
        var snapshot = snapshotRepository.findByUserId(userId)
                .filter(s -> s.getSnapshotJson().startsWith("{\"settlementVersion\":" + SETTLEMENT_VERSION + ","));
        BalanceResponse shared = snapshot.map(s -> deserialize(s.getSnapshotJson())).orElseGet(() -> {
            var ids = new LinkedHashSet<>(connectionRepository.findConnectedUserIds(userId));
            ids.add(userId);
            return new BalanceResponse(userId, Instant.now().toString(), calculateComponent(ids).get(userId));
        });
        return PrivateBalances.include(shared, transactionRepository.findPersonalEntries(userId, Visibility.INCOGNITO,
                Set.of(Status.CONFIRMED, Status.REPORTED_PAID)));
    }

    private Map<UUID, List<CurrencyBalance>> calculateComponent(Set<UUID> componentIds) {
        Map<UUID, User> members = userRepository.findAllById(componentIds).stream()
                .collect(Collectors.toMap(User::getId, user -> user));
        List<MoneyTransaction> includedTransactions = transactionRepository.findNetworkTransactions(
                componentIds, Status.CONFIRMED, Visibility.SHARED);
        var pendingByCurrency = transactionRepository.findNetworkTransactions(
                componentIds, Status.REPORTED_PAID, Visibility.SHARED).stream()
                .filter(tx -> tx.isSettlement() || tx.getLoanId() != null)
                .collect(Collectors.groupingBy(MoneyTransaction::getCurrency));
        List<ConnectionRequest> networkConnections = connectionRepository.findConnectionsWithinNetwork(
                componentIds, com.microloan.Micro_loan.connection.entity.ConnectionRequest.Status.ACCEPTED);
        Map<String, Map<UUID, BigDecimal>> netsByCurrency = new TreeMap<>();
        for (MoneyTransaction transaction : includedTransactions) {
            Map<UUID, BigDecimal> nets = netsByCurrency.computeIfAbsent(transaction.getCurrency(), ignored -> {
                Map<UUID, BigDecimal> initial = new LinkedHashMap<>();
                members.keySet().stream().sorted(Comparator.comparing(UUID::toString))
                        .forEach(id -> initial.put(id, BigDecimal.ZERO));
                return initial;
            });
            nets.merge(transaction.getPayer().getId(), transaction.getAmount().negate(), BigDecimal::add);
            nets.merge(transaction.getRecipient().getId(), transaction.getAmount(), BigDecimal::add);
        }

        Map<UUID, List<CurrencyBalance>> personalCurrencies = new HashMap<>();
        members.keySet().forEach(id -> personalCurrencies.put(id, new ArrayList<>()));
        for (Map.Entry<String, Map<UUID, BigDecimal>> entry : netsByCurrency.entrySet()) {
            String currency = entry.getKey();
            Map<UUID, BigDecimal> nets = entry.getValue();
            SettlementPlanner planner = new SettlementPlanner(nets);
            for (ConnectionRequest link : networkConnections) {
                planner.connect(link.getRequester().getId(), link.getRecipient().getId());
            }
            Map<UUID, List<MoneyTransaction>> transactionsByMember = new HashMap<>();
            for (MoneyTransaction transaction : includedTransactions) {
                if (!transaction.getCurrency().equals(currency)) continue;
                planner.owe(transaction.getRecipient().getId(), transaction.getPayer().getId(), transaction.getAmount());
                transactionsByMember.computeIfAbsent(transaction.getPayer().getId(), ignored -> new ArrayList<>()).add(transaction);
                transactionsByMember.computeIfAbsent(transaction.getRecipient().getId(), ignored -> new ArrayList<>()).add(transaction);
            }
            var plan = planner.plan();
            List<SuggestedPayment> planned = plan.stream().map(payment -> {
                UUID from = payment.pair().from();
                UUID to = payment.pair().to();
                return new SuggestedPayment(from, members.get(from).getName(), to, members.get(to).getName(), payment.amount());
            }).toList();
            var allPayments = reservePending(planned, nets, pendingByCurrency.getOrDefault(currency, List.of()));
            for (UUID memberId : members.keySet()) {
                var offsets = plan.stream().flatMap(payment -> payment.offsets().stream())
                        .filter(leg -> memberId.equals(leg.debtorId()) || memberId.equals(leg.creditorId())).toList();
                List<MoneyTransaction> memberTransactions = transactionsByMember.getOrDefault(memberId, List.of());
                List<IncludedTransaction> breakdown = memberTransactions.stream()
                        .map(transaction -> toIncludedTransaction(transaction, memberId, members))
                        .toList();
                List<SuggestedPayment> personalPayments = allPayments.stream()
                        .filter(payment -> payment.fromUserId().equals(memberId) || payment.toUserId().equals(memberId))
                        .toList();
                if (breakdown.isEmpty() && personalPayments.isEmpty()) continue;
                BigDecimal paid = breakdown.stream().filter(item -> item.direction() == Direction.PAID)
                        .map(IncludedTransaction::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
                BigDecimal received = breakdown.stream().filter(item -> item.direction() == Direction.RECEIVED)
                        .map(IncludedTransaction::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
                personalCurrencies.get(memberId).add(new CurrencyBalance(currency, nets.get(memberId), paid,
                        received, breakdown, personalPayments, offsets));
            }
        }

        return personalCurrencies;
    }

    private IncludedTransaction toIncludedTransaction(MoneyTransaction transaction, UUID memberId,
                                                       Map<UUID, User> members) {
        boolean paid = transaction.getPayer().getId().equals(memberId);
        User counterparty = members.get(paid ? transaction.getRecipient().getId() : transaction.getPayer().getId());
        return new IncludedTransaction(transaction.getId(), paid ? Direction.PAID : Direction.RECEIVED,
                counterparty.getId(), counterparty.getName(), transaction.getAmount(), transaction.getCreatedAt().toString());
    }

    private BalanceResponse withCurrentNames(BalanceResponse stored, UUID currentUserId) {
        Set<UUID> ids = new LinkedHashSet<>();
        ids.add(currentUserId);
        for (CurrencyBalance currency : stored.currencies()) {
            currency.includedTransactions().forEach(item -> ids.add(item.counterpartyId()));
            currency.suggestedPayments().forEach(payment -> {
                ids.add(payment.fromUserId());
                ids.add(payment.toUserId());
            });
        }
        Map<UUID, User> currentUsers = userRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(User::getId, user -> user));
        List<CurrencyBalance> currentCurrencies = stored.currencies().stream().map(currency -> {
            List<IncludedTransaction> transactions = currency.includedTransactions().stream().map(item ->
                    new IncludedTransaction(item.transactionId(), item.direction(), item.counterpartyId(),
                            currentUsers.containsKey(item.counterpartyId()) ? currentUsers.get(item.counterpartyId()).getName() : item.counterpartyName(),
                            item.amount(), item.recordedAt())).toList();
            List<SuggestedPayment> payments = currency.suggestedPayments().stream().map(payment ->
                    new SuggestedPayment(payment.fromUserId(), currentUsers.containsKey(payment.fromUserId())
                            ? currentUsers.get(payment.fromUserId()).getName() : payment.fromName(),
                            payment.toUserId(), currentUsers.containsKey(payment.toUserId())
                            ? currentUsers.get(payment.toUserId()).getName() : payment.toName(), payment.amount())).toList();
            return new CurrencyBalance(currency.currency(), currency.netAmount(), currency.totalPaid(),
                    currency.totalReceived(), transactions, payments, currency.debtOffsets());
        }).toList();
        return new BalanceResponse(currentUserId, stored.calculatedAt(), currentCurrencies);
    }

    private record CachedBalance(int settlementVersion, BalanceResponse balance) {}

    private BalanceResponse deserialize(String json) {
        try {
            return objectMapper.readValue(json, CachedBalance.class).balance();
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not read stored balance snapshot", exception);
        }
    }

    private String serialize(BalanceResponse response) {
        try {
            return objectMapper.writeValueAsString(new CachedBalance(SETTLEMENT_VERSION, response));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not store balance snapshot", exception);
        }
    }
}
