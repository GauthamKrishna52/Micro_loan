package com.microloan.Micro_loan.balance.service;

import com.microloan.Micro_loan.balance.dto.BalanceResponse.DebtOffset;
import java.math.BigDecimal;
import java.util.*;

// One planner per currency. Positive net means the member owes money.
final class SettlementPlanner {
    record Pair(UUID from, UUID to) {}
    record Payment(Pair pair, BigDecimal amount, List<DebtOffset> offsets) {}
    private final Map<UUID, BigDecimal> remaining;
    private final Map<UUID, Map<UUID, BigDecimal>> debts = new TreeMap<>();
    private final Set<Pair> connected = new HashSet<>();

    SettlementPlanner(Map<UUID, BigDecimal> nets) {
        remaining = new TreeMap<>(nets);
        nets.keySet().forEach(id -> debts.put(id, new TreeMap<>()));
    }

    void connect(UUID a, UUID b) {
        connected.add(new Pair(a,b));
        connected.add(new Pair(b,a));
    }

    void owe(UUID from, UUID to, BigDecimal amount) {
        debts.get(from).merge(to, amount, BigDecimal::add);
        debts.get(to).merge(from, amount.negate(), BigDecimal::add);
    }

    List<Payment> plan() {
        debts.values().forEach(row -> row.values().removeIf(value -> value.signum() <= 0));
        int baseline = 0;
        List<Payment> direct = new ArrayList<>();
        List<Payment> shortcuts = new ArrayList<>();
        // Exhaust actual pairwise debts before considering longer paths.
        for (boolean indirect : List.of(false, true)) {
            for (UUID from : remaining.keySet()) {
                while (remaining.get(from).signum() > 0) {
                    List<Pair> path = findPath(from, indirect);
                    if (path.isEmpty()) break;
                    UUID to = path.getLast().to();
                    BigDecimal amount = remaining.get(from).min(remaining.get(to).negate());
                    for (Pair leg : path) amount = amount.min(debts.get(leg.from()).get(leg.to()));
                    List<DebtOffset> offsets = new ArrayList<>();
                    for (Pair leg : path) {
                        var row = debts.get(leg.from());
                        if (row.merge(leg.to(), amount.negate(), BigDecimal::add).signum() == 0) row.remove(leg.to());
                        offsets.add(new DebtOffset(leg.from(), leg.to(), amount));
                    }
                    remaining.merge(from, amount.negate(), BigDecimal::add);
                    remaining.merge(to, amount, BigDecimal::add);
                    (indirect ? shortcuts : direct).add(new Payment(new Pair(from,to), amount, offsets));
                }
            }
            if (!indirect) baseline = direct.size() + edgeCount();
        }
        // Count residual obligations too, so an incomplete plan cannot look cheaper.
        Map<Pair, Payment> combined = new LinkedHashMap<>();
        direct.forEach(p -> combined.put(p.pair(), new Payment(p.pair(), p.amount(), new ArrayList<>(p.offsets()))));
        for (Payment p : shortcuts) {
            combined.merge(p.pair(), p, (a,b) -> {
                a.offsets().addAll(b.offsets());
                return new Payment(a.pair(), a.amount().add(b.amount()), a.offsets());
            });
        }
        return combined.size() + edgeCount() < baseline ? List.copyOf(combined.values()) : direct;
    }


    private int edgeCount() {
        return debts.values().stream().mapToInt(Map::size).sum();
    }

    private List<Pair> findPath(UUID from, boolean indirect) {
        Map<UUID, UUID> previous = new HashMap<>();
        previous.put(from, from);
        Queue<UUID> queue = new ArrayDeque<>();
        queue.add(from);
        while (!queue.isEmpty()) {
            UUID current = queue.remove();
            for (UUID next : debts.get(current).keySet()) {
                if (previous.putIfAbsent(next, current) != null) continue;
                if (remaining.get(next).signum() < 0 && connected.contains(new Pair(from, next))) {
                    LinkedList<Pair> path = new LinkedList<>();
                    for (UUID id = next; !id.equals(from); id = previous.get(id)) {
                        path.addFirst(new Pair(previous.get(id), id));
                    }
                    return path;
                }
                if (indirect) queue.add(next);
            }
        }
        return List.of();
    }
}
