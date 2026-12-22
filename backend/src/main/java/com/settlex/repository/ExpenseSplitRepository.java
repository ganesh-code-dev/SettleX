package com.settlex.repository;

import com.settlex.entity.ExpenseSplit;
import com.settlex.entity.ExpenseStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface ExpenseSplitRepository extends JpaRepository<ExpenseSplit, Long> {

    List<ExpenseSplit> findByExpenseId(Long expenseId);

    List<ExpenseSplit> findByExpenseIdIn(Collection<Long> expenseIds);

    @Modifying
    @Query("delete from ExpenseSplit s where s.expenseId = :expenseId")
    void deleteByExpenseId(@Param("expenseId") Long expenseId);

    @Query("""
            select distinct s.userId from ExpenseSplit s
            where s.expenseId in (
                select e.id from Expense e where e.groupId = :groupId and e.status = :status
            )
            """)
    List<Long> findUserIdsByGroupAndExpenseStatus(@Param("groupId") Long groupId,
                                                  @Param("status") ExpenseStatus status);
}
