package com.settlex.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.settlex.entity.AuditLog;
import com.settlex.repository.AuditLogRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * Writes append-only audit entries inside the caller's transaction, so the audit row
 * commits or rolls back together with the financial change it describes.
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    private final AuditLogRepository auditLogRepository;
    private final ObjectMapper objectMapper;

    public AuditService(AuditLogRepository auditLogRepository, ObjectMapper objectMapper) {
        this.auditLogRepository = auditLogRepository;
        this.objectMapper = objectMapper;
    }

    public void log(Long groupId, String entityType, Long entityId, String action, Long actorId, Map<String, Object> details) {
        AuditLog entry = new AuditLog();
        entry.setGroupId(groupId);
        entry.setEntityType(entityType);
        entry.setEntityId(entityId);
        entry.setAction(action);
        entry.setActorId(actorId);
        entry.setDetails(serialize(details));
        auditLogRepository.save(entry);
    }

    private String serialize(Map<String, Object> details) {
        if (details == null || details.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(details);
        } catch (JsonProcessingException ex) {
            log.warn("Could not serialize audit details: {}", ex.getMessage());
            return "{\"error\":\"details serialization failed\"}";
        }
    }
}
