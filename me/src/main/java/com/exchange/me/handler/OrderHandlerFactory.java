package com.exchange.me.handler;

import com.exchange.me.sbe.OrderType;
import com.exchange.me.matching.MatchingEngine;

import java.util.List;
import java.util.Map;
import java.util.EnumMap;

public class OrderHandlerFactory {
    private final Map<OrderType, OrderHandler> handlers = new EnumMap<>(OrderType.class);

    public static OrderHandlerFactory createFactory() {
        MatchingEngine matchingEngine = new MatchingEngine();
        return new OrderHandlerFactory(List.of(
                new FokOrderHandler(matchingEngine),
                new LimitOrderHandler(matchingEngine),
                new MarketOrderHandler(matchingEngine)));
    }

    public OrderHandlerFactory(List<OrderHandler> handlers) {
        for (OrderHandler handler : handlers) {
            if (this.handlers.putIfAbsent(handler.supports(), handler) != null) {
                throw new IllegalArgumentException("Duplicate handler for " + handler.supports());
            }
        }
    }

    public OrderHandler get(OrderType type) {

        OrderHandler handler = handlers.get(type);

        if (handler == null) {
            throw new IllegalArgumentException(
                    "Unsupported order type : " + type);
        }

        return handler;
    }
}
