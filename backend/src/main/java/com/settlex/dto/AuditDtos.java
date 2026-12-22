package com.settlex.dto;

import java.time.Instant;

/** Audit history payloads. */
public final class AuditDtos {

    private AuditDtos() {
    }

    public record AuditLogResponse(
            Long id,
            Long groupId,
            String entityType,
            Long entityId,
            String action,
            Long actorId,
            String actorName,
            String details,
            Instant createdAt) {
    }
}
