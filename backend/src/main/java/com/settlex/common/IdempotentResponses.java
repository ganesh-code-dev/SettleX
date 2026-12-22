package com.settlex.common;

import com.settlex.service.IdempotencyService;
import org.springframework.http.ResponseEntity;

/** Builds responses for idempotent controller actions. */
public final class IdempotentResponses {

    /** Header that tells the client whether the body came from a stored idempotent response. */
    public static final String REPLAYED_HEADER = "X-Idempotent-Replayed";

    private IdempotentResponses() {
    }

    public static <T> ResponseEntity<T> of(IdempotencyService.IdempotentResult<T> result, int successStatus) {
        return ResponseEntity.status(successStatus)
                .header(REPLAYED_HEADER, Boolean.toString(result.replayed()))
                .body(result.body());
    }
}
