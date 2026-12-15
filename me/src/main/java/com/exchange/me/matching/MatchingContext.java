package com.exchange.me.matching;


import com.exchange.me.domain.Order;
import com.exchange.me.handler.OrderBookHandler;
import com.exchange.me.sbe.TradeSide;
import lombok.Getter;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.TreeMap;


@Getter
public class MatchingContext {

    private static final int QUEUE_INITIAL_CAPACITY = 100;

    private final TreeMap<Long, Deque<Order>> bids;
    private final TreeMap<Long, Deque<Order>> asks;
    private final Map<Long, OrderBookHandler.OrderLocation> orderIndex;

    public MatchingContext(
            TreeMap<Long, Deque<Order>> bids,
            TreeMap<Long, Deque<Order>> asks,
            Map<Long, OrderBookHandler.OrderLocation> orderIndex) {

        this.bids = bids;
        this.asks = asks;
        this.orderIndex = orderIndex;
    }

    TreeMap<Long, Deque<Order>> opposingBook(TradeSide side) {
        return side == TradeSide.BUY ? asks : bids;
    }

    void removeFilledOrder(Deque<Order> queue) {
        orderIndex.remove(queue.removeFirst().getId());
    }

    public void addOrder(Order incoming) {
        Order order = incoming.toBuilder().build();
        if (orderIndex.containsKey(order.getId())) {
            throw new IllegalArgumentException("Order already rests in the book: " + order.getId());
        }
        TreeMap<Long, Deque<Order>> book =
                order.getTradeSide() == TradeSide.BUY ? bids : asks;

        long price = order.getPrice();

        Deque<Order> queue =
                book.computeIfAbsent(price,
                        p -> new ArrayDeque<>(QUEUE_INITIAL_CAPACITY));

        queue.addLast(order);

        orderIndex.put(order.getId(),
                new OrderBookHandler.OrderLocation(
                        order.getPrice(),
                        order.getTradeSide(),
                        order));
    }
}
