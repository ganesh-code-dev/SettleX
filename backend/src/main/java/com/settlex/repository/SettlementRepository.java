package com.settlex.repository;

import com.settlex.entity.Settlement;
import com.settlex.entity.SettlementStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface SettlementRepository extends JpaRepository<Settlement, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Settlement s where s.id = :id")
    Optional<Settlement> findByIdForUpdate(@Param("id") Long id);

    List<Settlement> findByGroupIdOrderByCreatedAtDescIdDesc(Long groupId);

    List<Settlement> findByGroupIdAndStatusOrderByCreatedAtDescIdDesc(Long groupId, SettlementStatus status);

    long countByGroupIdAndStatus(Long groupId, SettlementStatus status);
}
