package com.settlex.repository;

import com.settlex.entity.ExpensePayer;
import com.settlex.entity.ExpenseStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface ExpensePayerRepository extends JpaRepository<ExpensePayer, Long> {

    List<ExpensePayer> findByExpenseId(Long expenseId);

    List<ExpensePayer> findByExpenseIdIn(Collection<Long> expenseIds);

    @Modifying
    @Query("delete from ExpensePayer p where p.expenseId = :expenseId")
    void deleteByExpenseId(@Param("expenseId") Long expenseId);

    @Query("""
            select distinct p.userId from ExpensePayer p
            where p.expenseId in (
                select e.id from Expense e where e.groupId = :groupId and e.status = :status
            )
            """)
    List<Long> findUserIdsByGroupAndExpenseStatus(@Param("groupId") Long groupId,
                                                  @Param("status") ExpenseStatus status);
}
