package com.settlex.repository;

import com.settlex.entity.SettlementTransfer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface SettlementTransferRepository extends JpaRepository<SettlementTransfer, Long> {

    List<SettlementTransfer> findBySettlementIdOrderByIdAsc(Long settlementId);

    List<SettlementTransfer> findBySettlementIdInOrderByIdAsc(Collection<Long> settlementIds);
}
