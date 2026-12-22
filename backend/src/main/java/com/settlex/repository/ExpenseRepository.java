package com.settlex.repository;

import com.settlex.entity.Expense;
import com.settlex.entity.ExpenseStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ExpenseRepository extends JpaRepository<Expense, Long>, JpaSpecificationExecutor<Expense> {

    List<Expense> findByGroupIdAndStatusOrderByExpenseDateDescIdDesc(Long groupId, ExpenseStatus status);

    List<Expense> findByGroupIdInAndStatusOrderByExpenseDateDescIdDesc(Collection<Long> groupIds, ExpenseStatus status);

    Optional<Expense> findByIdAndGroupId(Long id, Long groupId);

    @Query("select coalesce(sum(e.amountMinor), 0) from Expense e where e.groupId = :groupId and e.status = :status")
    long sumAmountByGroupAndStatus(@Param("groupId") Long groupId, @Param("status") ExpenseStatus status);

    long countByGroupIdAndStatus(Long groupId, ExpenseStatus status);

    @Query("select e.id from Expense e where e.groupId = :groupId and e.status = :status")
    List<Long> findIdsByGroupIdAndStatus(@Param("groupId") Long groupId, @Param("status") ExpenseStatus status);

    @Query("""
            select distinct e.groupId from Expense e
            where e.groupId in :groupIds and e.status = :status
            """)
    List<Long> findGroupIdsWithExpenses(@Param("groupIds") Collection<Long> groupIds,
                                        @Param("status") ExpenseStatus status);
}
