package com.microloan.Micro_loan.support;

import org.hibernate.resource.jdbc.spi.StatementInspector;

/** Adapt PostgreSQL syntax only for the in-memory H2 test profile. */
public class H2StatementInspector implements StatementInspector {
    @Override
    public String inspect(String sql) {
        if (sql.startsWith("WITH RECURSIVE network(user_id) AS (")) {
            // H2 does not eliminate cycles during recursive UNION. Track each path explicitly.
            return sql.replace("network(user_id)", "network(user_id, visited)")
                    .replace("AS UUID) UNION ", "AS UUID), CAST('' AS VARCHAR) UNION ALL ")
                    .replace("END FROM connection_request", "END, n.visited || n.user_id FROM connection_request")
                    .replace(") SELECT user_id FROM network",
                            " AND LOCATE(CAST(n.user_id AS VARCHAR), n.visited) = 0) SELECT DISTINCT CAST(user_id AS VARCHAR) FROM network");
        }
        // H2 accepts ON CONFLICT without the target. This table has only its primary key.
        return sql.replace("insert into balance_refresh_lock (id) values (1) on conflict (id) do nothing",
                "insert into balance_refresh_lock (id) values (1) on conflict do nothing");
    }
}
