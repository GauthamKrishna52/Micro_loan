package com.microloan.Micro_loan.balance.service;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;

class SettlementPlannerTests {
    private final UUID a = new UUID(0, 1), b = new UUID(0, 2), c = new UUID(0, 3);

    @Test void twoDebtorsNeverForwardMoney() {
        var planner = new SettlementPlanner(Map.of(a, money(140), b, money(270), c, money(-410)));
        planner.connect(a,b);
        planner.connect(a,c);
        planner.connect(b,c);
        planner.owe(a,c,money(140));
        planner.owe(b,c,money(270));
        var plan = planner.plan();
        assertEquals(2, plan.size());
        assertEquals(money(140), plan.getFirst().amount());
        assertEquals(money(270), plan.getLast().amount());
        assertTrue(plan.stream().allMatch(p -> p.pair().to().equals(c)));
    }

    @Test void chainRequiresConnectedEndpoints() {
        for (boolean connected : List.of(false,true)) {
            var planner = new SettlementPlanner(Map.of(a,money(100), b,money(0), c,money(-100)));
            planner.connect(a,b);
            planner.connect(b,c);
            if (connected) planner.connect(a,c);
            planner.owe(a,b,money(100));
            planner.owe(b,c,money(100));
            var plan = planner.plan();
            assertEquals(connected ? 1 : 0, plan.size());
            if (connected) {
                assertEquals(new SettlementPlanner.Pair(a,c), plan.getFirst().pair());
                assertEquals(2, plan.getFirst().offsets().size());
            }
        }
    }

    private BigDecimal money(int value) { return BigDecimal.valueOf(value); }
}
