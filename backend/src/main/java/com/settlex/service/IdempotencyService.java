package com.settlex.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.settlex.entity.IdempotencyRecord;
import com.settlex.exception.BusinessRuleException;
import com.settlex.exception.ConflictException;
import com.settlex.repository.IdempotencyRecordRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.function.Supplier;

/**
 * Idempotency-key support for mutating requests.
 *
 * <h2>Protocol</h2>
 * <ol>
 *   <li>The client sends an {@code Idempotency-Key} header.</li>
 *   <li>The key is reserved in its own committed transaction (unique on user+key+endpoint).
 *       A concurrent duplicate hits the unique constraint and waits for the stored result.</li>
 *   <li>The business action runs in its own transaction. If it fails, the reservation is
 *       released so the client may retry with the same key.</li>
 *   <li>On success the HTTP status and JSON body are stored with the key. A later request
 *       with the same key and the same payload receives the stored response without
 *       running the action again. The same key with a different payload is rejected (422).</li>
 * </ol>
 */
@Service
public class IdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);
    private static final int WAIT_ATTEMPTS = 25;
    private static final long WAIT_MILLIS = 100L;

    private final IdempotencyRecordRepository repository;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate requiresNewTx;
    private final Duration ttl;

    public IdempotencyService(IdempotencyRecordRepository repository,
                              ObjectMapper objectMapper,
                              PlatformTransactionManager transactionManager,
                              @Value("${settlex.idempotency.ttl-hours:24}") long ttlHours) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.ttl = Duration.ofHours(Math.max(1L, ttlHours));
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Runs {@code action} at most once per (user, endpoint, key).
     *
     * @param successStatus HTTP status stored with the response
     * @param responseType  type used to deserialize a replayed response
     * @return the result and whether it was replayed from a previous request
     */
    public <T> IdempotentResult<T> execute(Long userId, String endpoint, String idempotencyKey,
                                           Object requestPayload, int successStatus,
                                           Class<T> responseType, Supplier<T> action) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return new IdempotentResult<>(action.get(), false);
        }
        String key = idempotencyKey.trim();
        if (key.length() > 100) {
            throw new BusinessRuleException("Idempotency-Key must be at most 100 characters long");
        }
        String requestHash = sha256Hex(endpoint + "|" + userId + "|" + toJson(requestPayload));

        Reservation reservation;
        try {
            reservation = requiresNewTx.execute(status -> tryReserve(userId, endpoint, key, requestHash));
        } catch (DataIntegrityViolationException ex) {
            // Another request inserted the same key concurrently and won the race.
            return replay(userId, endpoint, key, requestHash, responseType);
        }
        if (reservation == null) {
            throw new IllegalStateException("Idempotency reservation returned no result");
        }
        if (!reservation.fresh()) {
            IdempotencyRecord existing = reservation.record();
            if (!existing.getRequestHash().equals(requestHash)) {
                throw keyReuseException();
            }
            if (existing.getResponseStatus() == 0) {
                return replay(userId, endpoint, key, requestHash, responseType);
            }
            return new IdempotentResult<>(deserialize(existing, responseType), true);
        }

        T body;
        try {
            body = requiresNewTx.execute(status -> action.get());
        } catch (RuntimeException ex) {
            // Business failure: free the key so the same request can be retried.
            try {
                requiresNewTx.executeWithoutResult(status -> release(userId, endpoint, key));
            } catch (RuntimeException cleanupEx) {
                log.warn("Could not release idempotency key: {}", cleanupEx.getMessage());
            }
            throw ex;
        }

        String responseBody = toJson(body);
        requiresNewTx.executeWithoutResult(status -> complete(userId, endpoint, key, successStatus, responseBody));
        return new IdempotentResult<>(body, false);
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT5M")
    public void purgeExpiredRecords() {
        Integer removed = requiresNewTx.execute(status -> repository.deleteExpired(Instant.now()));
        if (removed != null && removed > 0) {
            log.info("Purged {} expired idempotency records", removed);
        }
    }

    // ------------------------------------------------------------------
    // Transactions
    // ------------------------------------------------------------------

    private Reservation tryReserve(Long userId, String endpoint, String key, String requestHash) {
        IdempotencyRecord existing = repository
                .findByUserIdAndIdempotencyKeyAndEndpoint(userId, key, endpoint)
                .orElse(null);
        Instant now = Instant.now();
        if (existing != null) {
            if (existing.getExpiresAt().isAfter(now)) {
                return new Reservation(existing, false);
            }
            repository.delete(existing);
            repository.flush();
        }
        IdempotencyRecord record = new IdempotencyRecord();
        record.setUserId(userId);
        record.setEndpoint(endpoint);
        record.setIdempotencyKey(key);
        record.setRequestHash(requestHash);
        record.setResponseStatus(0);
        record.setResponseBody("");
        record.setExpiresAt(now.plus(ttl));
        repository.saveAndFlush(record);
        return new Reservation(record, true);
    }

    private void complete(Long userId, String endpoint, String key, int status, String body) {
        repository.findByUserIdAndIdempotencyKeyAndEndpoint(userId, key, endpoint).ifPresent(record -> {
            record.setResponseStatus(status);
            record.setResponseBody(body);
            repository.saveAndFlush(record);
        });
    }

    private void release(Long userId, String endpoint, String key) {
        repository.findByUserIdAndIdempotencyKeyAndEndpoint(userId, key, endpoint).ifPresent(record -> {
            if (record.getResponseStatus() == 0) {
                repository.delete(record);
                repository.flush();
            }
        });
    }

    // ------------------------------------------------------------------
    // Replay
    // ------------------------------------------------------------------

    private <T> IdempotentResult<T> replay(Long userId, String endpoint, String key, String requestHash, Class<T> responseType) {
        IdempotencyRecord existing = waitForCompletedRecord(userId, endpoint, key);
        if (existing == null) {
            throw new ConflictException("A request with this Idempotency-Key is still being processed. Retry shortly.");
        }
        if (!existing.getRequestHash().equals(requestHash)) {
            throw keyReuseException();
        }
        if (existing.getResponseStatus() == 0) {
            throw new ConflictException("A request with this Idempotency-Key is still being processed. Retry shortly.");
        }
        return new IdempotentResult<>(deserialize(existing, responseType), true);
    }

    private IdempotencyRecord waitForCompletedRecord(Long userId, String endpoint, String key) {
        IdempotencyRecord latest = null;
        for (int attempt = 0; attempt < WAIT_ATTEMPTS; attempt++) {
            IdempotencyRecord record = requiresNewTx.execute(status ->
                    repository.findByUserIdAndIdempotencyKeyAndEndpoint(userId, key, endpoint).orElse(null));
            if (record != null) {
                latest = record;
                if (record.getResponseStatus() != 0) {
                    return record;
                }
            }
            try {
                Thread.sleep(WAIT_MILLIS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return latest;
            }
        }
        return latest;
    }

    private BusinessRuleException keyReuseException() {
        return new BusinessRuleException("This Idempotency-Key was already used with a different request payload");
    }

    private <T> T deserialize(IdempotencyRecord record, Class<T> responseType) {
        try {
            return objectMapper.readValue(record.getResponseBody(), responseType);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Stored idempotent response cannot be read", ex);
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Request or response cannot be serialized for idempotency", ex);
        }
    }

    private String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private record Reservation(IdempotencyRecord record, boolean fresh) {
    }

    /** Result of an idempotent call: the body and whether it was served from a previous request. */
    public record IdempotentResult<T>(T body, boolean replayed) {
    }
}
