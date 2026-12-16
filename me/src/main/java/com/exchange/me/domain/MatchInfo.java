package com.exchange.me.domain;

import com.exchange.me.sbe.MatchStatus;
import com.exchange.me.sbe.TradeSide;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Value;

@Value
@Builder
@AllArgsConstructor
public class MatchInfo {
    String id;
    long executionId;
    long timestamp;
    TradeSide makerSide;
    long takerOrderId;
    long makerOrderId;
    long takerUserId;
    long makerUserId;
    long quantity;
    long price;
    long takerOriginalQuantity;
    long takerRemain;
    long makerOriginalQuantity;
    long makerRemain;
    MatchStatus matchStatus;

}
