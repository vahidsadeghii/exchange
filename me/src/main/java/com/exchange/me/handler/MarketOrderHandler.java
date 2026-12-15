package com.exchange.me.handler;

import com.exchange.me.domain.MatchInfo;
import com.exchange.me.domain.Order;
import com.exchange.me.matching.MatchingContext;
import com.exchange.me.matching.MatchingEngine;
import com.exchange.me.sbe.OrderType;
import lombok.RequiredArgsConstructor;

import java.util.List;

@RequiredArgsConstructor
public class MarketOrderHandler implements OrderHandler {
    private final MatchingEngine matchingEngine;

    @Override
    public OrderType supports() {
        return OrderType.MARKET;
    }

    @Override
    public List<MatchInfo> execute(long timestamp, Order order, MatchingContext context) {
        return matchingEngine.execute(timestamp, order, context);
    }
}
