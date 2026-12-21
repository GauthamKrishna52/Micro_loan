package com.microloan.Micro_loan.transaction.repository;

import com.microloan.Micro_loan.transaction.entity.MoneyTransaction;
import com.microloan.Micro_loan.transaction.entity.MoneyTransaction.Status;
import com.microloan.Micro_loan.transaction.entity.MoneyTransaction.Visibility;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MoneyTransactionRepository extends JpaRepository<MoneyTransaction, UUID> {

    boolean existsByPaymentReference(String reference);

    List<MoneyTransaction> findByPayer_IdAndRecipient_IdAndCurrencyAndStatusIn(
            UUID payer, UUID recipient, String currency, Set<Status> statuses);

    interface DirectNetBalance {
        String getCurrency();
        BigDecimal getNetAmount();
    }

    @Query("select t from MoneyTransaction t join fetch t.payer join fetch t.recipient " +
            "where t.payer.id = :userId and t.status = :status order by t.createdAt desc")
    List<MoneyTransaction> findIncoming(@Param("userId") UUID userId, @Param("status") Status status);

    @Query("select t from MoneyTransaction t join fetch t.payer join fetch t.recipient " +
            "where t.recipient.id = :userId and t.status = :status order by t.createdAt desc")
    List<MoneyTransaction> findOutgoing(@Param("userId") UUID userId, @Param("status") Status status);

    @Query("select t from MoneyTransaction t join fetch t.payer join fetch t.recipient " +
            "where (t.payer.id = :userId or t.recipient.id = :userId) order by t.createdAt desc")
    List<MoneyTransaction> findHistory(@Param("userId") UUID userId);

    @Query("select t from MoneyTransaction t join fetch t.payer join fetch t.recipient " +
            "where (t.payer.id = :userId or t.recipient.id = :userId) and t.visibility = :visibility " +
            "and t.status in :statuses order by t.createdAt, t.id")
    List<MoneyTransaction> findPersonalEntries(@Param("userId") UUID userId,
            @Param("visibility") Visibility visibility, @Param("statuses") Set<Status> statuses);

    List<MoneyTransaction> findByLoanId(UUID loanId);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from MoneyTransaction t join fetch t.payer join fetch t.recipient where t.id = :id")
    Optional<MoneyTransaction> findWithUsersById(@Param("id") UUID id);

    @Query("select t from MoneyTransaction t join fetch t.payer join fetch t.recipient " +
            "where t.status = :status and t.visibility = :visibility " +
            "and t.payer.id in :userIds and t.recipient.id in :userIds " +
            "order by t.createdAt asc")
    List<MoneyTransaction> findNetworkTransactions(@Param("userIds") Set<UUID> userIds,
                                                   @Param("status") Status status,
                                                   @Param("visibility") Visibility visibility);

    @Query("select t.currency as currency, " +
            "sum(case when t.payer.id = :firstUserId then -t.amount else t.amount end) as netAmount " +
            "from MoneyTransaction t where t.status = :status and t.visibility = :visibility and " +
            "((t.payer.id = :firstUserId and t.recipient.id = :secondUserId) or " +
            "(t.payer.id = :secondUserId and t.recipient.id = :firstUserId)) group by t.currency")
    List<DirectNetBalance> findDirectNetBalances(@Param("firstUserId") UUID firstUserId,
                                                @Param("secondUserId") UUID secondUserId,
                                                @Param("status") Status status,
                                                @Param("visibility") Visibility visibility);
}
