package com.settlex.algorithm;

/**
 * One suggested payment from a debtor to a creditor.
 *
 * @param fromUserId  user who pays (negative net balance)
 * @param toUserId    user who receives (positive net balance)
 * @param amountMinor amount in the smallest currency unit (always &gt; 0)
 */
public record SettlementTransferSuggestion(long fromUserId, long toUserId, long amountMinor) {
}
