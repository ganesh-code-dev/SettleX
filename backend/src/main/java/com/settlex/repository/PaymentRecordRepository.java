package com.settlex.repository;

import com.settlex.entity.PaymentRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface PaymentRecordRepository extends JpaRepository<PaymentRecord, Long> {

    List<PaymentRecord> findBySettlementIdOrderByIdAsc(Long settlementId);

    List<PaymentRecord> findBySettlementIdInOrderByIdAsc(Collection<Long> settlementIds);

    boolean existsByTransferId(Long transferId);
}
