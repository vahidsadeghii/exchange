package com.exchange.coredispatcher.client.coregateway;


import com.exchange.coredispatcher.domain.MatchStatus;
import org.springframework.beans.factory.config.YamlProcessor;

public record MatchInfoResponse(
        String id,
        long executionId,
        long timestamp,
        String makerSide,
        long takerOrderId,
        long makerOrderId,
        long takerUserId,
        long makerUserId,
        double quantity,
        double price,
        double takerOriginalQuantity,
        double takerRemain,
        double makerOriginalQuantity,
        double makerRemain,
        MatchStatus matchStatus
) {
}
