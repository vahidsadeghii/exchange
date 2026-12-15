package com.exchange.me.handler;

import com.exchange.me.domain.MatchInfo;
import com.exchange.me.domain.Order;
import com.exchange.me.exception.FokOrderPriceCanNotBeNullException;
import com.exchange.me.matching.MatchingContext;
import com.exchange.me.matching.MatchingEngine;
import com.exchange.me.sbe.OrderType;
import lombok.RequiredArgsConstructor;

import java.util.List;

@RequiredArgsConstructor
public class FokOrderHandler implements OrderHandler {
    private final MatchingEngine matchingEngine;

    @Override
    public OrderType supports() {
        return OrderType.FOK;
    }

    @Override
    public void validate(Order order) {
        OrderHandler.super.validate(order);
        if (order.getPrice() <= 0) {
            throw new FokOrderPriceCanNotBeNullException();
        }
    }

    @Override
    public List<MatchInfo> execute(long timestamp, Order order, MatchingContext context) {
        if (!matchingEngine.canFullyFill(order, context)) {
            return List.of();
        }
        return matchingEngine.execute(timestamp, order, context);
    }
}
