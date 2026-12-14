package com.exchange.me.handler;

import com.exchange.me.domain.MatchInfo;
import com.exchange.me.domain.Order;
import com.exchange.me.matching.MatchingContext;
import com.exchange.me.sbe.OrderType;

import java.util.List;

public interface OrderHandler {
    OrderType supports();

    default void validate(Order order) {
        if (order.getOrderType() != supports()) {
            throw new IllegalArgumentException("Unsupported order type: " + order.getOrderType());
        }
    }

    List<MatchInfo> execute(long timestamp, Order order, MatchingContext context);
}
