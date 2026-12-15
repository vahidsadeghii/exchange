package com.exchange.me.handler;

import com.exchange.me.domain.MatchInfo;
import com.exchange.me.domain.Order;
import com.exchange.me.exception.InvalidTradePairException;
import com.exchange.me.exception.NotFoundOrderBookHandlerException;
import com.exchange.me.exception.OrderCanNotBeNullException;
import com.exchange.me.matching.MatchingContext;
import com.exchange.me.sbe.TradePair;
import com.exchange.me.sbe.TradeSide;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;


public class OrderBookHandler {
    private final TradePair tradePair;

    private final TreeMap<Long, Deque<Order>> bids;
    private final TreeMap<Long, Deque<Order>> asks;
    private final Map<Long, OrderLocation> orderIndex;

    private final MatchingContext matchingContext;
    private final OrderHandlerFactory handlerFactory;
    private final List<MatchInfo> matchHistory = new ArrayList<>();

    public OrderBookHandler(
            TradePair tradePair,
            OrderHandlerFactory handlerFactory) {

        if (tradePair == null) {
            throw new IllegalArgumentException("TradePair cannot be null");
        }

        if (handlerFactory == null) {
            throw new IllegalArgumentException("OrderHandlerFactory cannot be null");
        }

        this.tradePair = tradePair;
        this.handlerFactory = handlerFactory;

        this.bids = new TreeMap<>(Collections.reverseOrder());
        this.asks = new TreeMap<>();
        this.orderIndex = new HashMap<>();

        this.matchingContext =
                new MatchingContext(
                        bids,
                        asks,
                        orderIndex);

    }

    public List<MatchInfo> matchOrder(long timestamp, Order incomingOrder) {
        return matchOrder(timestamp, null, incomingOrder);
    }

    public List<MatchInfo> matchOrder(long timestamp, Long oldOrderId, Order incomingOrder) {
        validatePair(incomingOrder);
        OrderHandler handler = handlerFactory.get(incomingOrder.getOrderType());
        handler.validate(incomingOrder);

        long incomingId = incomingOrder.getId();
        if ((oldOrderId == null || oldOrderId != incomingId) && orderIndex.containsKey(incomingId)) {
            throw new IllegalArgumentException("Order already rests in the book: " + incomingId);
        }

        if (oldOrderId != null) {
            cancelOrder(oldOrderId);
        }

        List<MatchInfo> fills = handler.execute(timestamp, incomingOrder, matchingContext);
        if (!fills.isEmpty()) {
            matchHistory.addAll(fills);
        }
        return fills;
    }

    public List<MatchInfo> getMatchHistory() {
        return List.copyOf(matchHistory);
    }

    public Order cancelOrder(long orderId) {
        return removeOrder(orderId).orElseThrow(NotFoundOrderBookHandlerException::new);
    }

    public void deleteOrder(long timestamp, Order order) {
        removeOrder(order.getId());
    }

    private Optional<Order> removeOrder(long orderId) {
        OrderLocation location = orderIndex.remove(orderId);
        if (location == null) {
            return Optional.empty();
        }

        TreeMap<Long, Deque<Order>> book = location.side() == TradeSide.BUY ? bids : asks;
        Deque<Order> queue = book.get(location.price());
        queue.remove(location.order());
        if (queue.isEmpty()) {
            book.remove(location.price());
        }
        return Optional.of(location.order());
    }

    public Optional<Order> getOrder(long orderId) {
        return Optional.ofNullable(orderIndex.get(orderId))
                .map(location -> location.order().toBuilder().build());
    }

    public void reset() {
        bids.clear();
        asks.clear();
        orderIndex.clear();
        matchHistory.clear();
    }

    public Long getBestBid() {

        return bids.isEmpty()
                ? null
                : bids.firstKey();
    }

    public Long getBestAsk() {

        return asks.isEmpty()
                ? null
                : asks.firstKey();
    }

    public Long getSpread() {

        if (bids.isEmpty() || asks.isEmpty()) {
            return null;
        }

        return asks.firstKey() - bids.firstKey();
    }

    public int getTotalOrders() {

        return orderIndex.size();
    }

    public MarketDepth getMarketDepth(int depth) {

        return new MarketDepth(
                buildLevels(bids, depth),
                buildLevels(asks, depth));
    }

    public List<PriceLevel> getBidsList(int depth) {

        return buildLevels(bids, depth);
    }

    public List<PriceLevel> getAsksList(int depth) {

        return buildLevels(asks, depth);
    }

    private List<PriceLevel> buildLevels(TreeMap<Long, Deque<Order>> book, int depth) {
        List<PriceLevel> result = new ArrayList<>();
        int count = 0;

        for (Map.Entry<Long, Deque<Order>> entry : book.entrySet()) {

            if (count++ >= depth) {
                break;
            }

            double volume = entry.getValue()
                    .stream()
                    .mapToDouble(Order::getRemainingQuantity)
                    .sum();

            result.add(new PriceLevel(entry.getKey(), volume, entry.getValue().size()));
        }

        return result;
    }

    public List<Order> getAllOrders() {
        List<Order> orders = new ArrayList<>(orderIndex.size());
        bids.values().forEach(queue -> queue.forEach(order -> orders.add(order.toBuilder().build())));
        asks.values().forEach(queue -> queue.forEach(order -> orders.add(order.toBuilder().build())));
        return orders;
    }

    public TreeMap<Long, Deque<Order>> getBids() {
        return copyLevels(bids);
    }

    public TreeMap<Long, Deque<Order>> getAsks() {
        return copyLevels(asks);
    }

    private TreeMap<Long, Deque<Order>> copyLevels(TreeMap<Long, Deque<Order>> book) {
        TreeMap<Long, Deque<Order>> copy = new TreeMap<>(book.comparator());
        book.forEach((price, queue) -> {
            Deque<Order> orders = new ArrayDeque<>(queue.size());
            queue.forEach(order -> orders.addLast(order.toBuilder().build()));
            copy.put(price, orders);
        });
        return copy;
    }

    public record OrderLocation(
            long price,
            TradeSide side,
            Order order) {
    }

    public record MarketDepth(
            List<PriceLevel> bids,
            List<PriceLevel> asks) {
    }

    public record PriceLevel(
            long price,
            double volume,
            int orderCount) {
    }

    public void restoreOrder(Order order) {
        validatePair(order);
        matchingContext.addOrder(order);
    }

    private void validatePair(Order order) {
        if (order == null) {
            throw new OrderCanNotBeNullException();
        }
        if (tradePair != order.getTradePair()) {
            throw new InvalidTradePairException();
        }
    }

}
