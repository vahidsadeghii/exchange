package com.exchange.me.service;

import com.exchange.me.domain.EngineSnapshot;
import com.exchange.me.domain.MatchInfo;
import com.exchange.me.domain.Order;
import com.exchange.me.domain.OrderBookDepth;
import com.exchange.me.domain.PriceLevel;
import com.exchange.me.exception.InvalidTradPairException;
import com.exchange.me.exception.NotFoundOrderBookHandlerException;
import com.exchange.me.handler.OrderBookHandler;
import com.exchange.me.handler.OrderHandlerFactory;
import com.exchange.me.sbe.MarketType;
import com.exchange.me.sbe.MatchStatus;
import com.exchange.me.sbe.OrderType;
import com.exchange.me.sbe.TradePair;
import com.exchange.me.sbe.TradeSide;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Owns the engine state on the clustered service thread. */
@Slf4j
public class EngineService {
    private final Map<TradePair, OrderBookHandler> orderBooks = new EnumMap<>(TradePair.class);
    private final OrderHandlerFactory handlerFactory = OrderHandlerFactory.createFactory();

    public Order createUpdateOrder(
            Long oldOrderId,
            long orderId,
            long userId,
            long timestamp,
            TradeSide tradeSide,
            TradePair tradePair,
            OrderType orderType,
            MarketType marketType,
            long quantity,
            long price) {
        return createUpdateOrder(oldOrderId, orderId, userId, timestamp, tradeSide, tradePair,
                orderType, marketType, quantity, price, System.currentTimeMillis());
    }

    public Order createUpdateOrder(
            Long oldOrderId,
            long orderId,
            long userId,
            long timestamp,
            TradeSide tradeSide,
            TradePair tradePair,
            OrderType orderType,
            MarketType marketType,
            long quantity,
            long price,
            long executionTimestamp) {
        validatePair(tradePair);
        OrderBookHandler book = oldOrderId == null
                ? orderBooks.computeIfAbsent(tradePair, this::newBook)
                : requireBook(tradePair);

        Order order = Order.builder()
                .id(orderId)
                .userId(userId)
                .tradeSide(tradeSide)
                .orderType(orderType)
                .tradePair(tradePair)
                .marketType(marketType)
                .quantity(quantity)
                .price(price)
                .timestamp(timestamp)
                .matchStatus(MatchStatus.SUBMITED)
                .build();

        book.matchOrder(executionTimestamp, oldOrderId, order);
        return order;
    }

    public Order cancelOrder(long orderId, TradePair tradePair) {
        return requireBook(tradePair).cancelOrder(orderId);
    }

    public void deleteOrder(long timestamp, Order order) {
        if (order != null) {
            OrderBookHandler book = orderBooks.get(order.getTradePair());
            if (book != null) {
                book.deleteOrder(timestamp, order);
            }
        }
    }

    public Order getOrder(TradePair pair, long orderId) {
        return requireBook(pair).getOrder(orderId).orElseThrow(NotFoundOrderBookHandlerException::new);
    }

    /** Returns the fills held in memory for this pair in execution order. */
    public List<MatchInfo> getMatchHistory(TradePair pair) {
        OrderBookHandler book = getOrderBook(pair);
        return book == null ? List.of() : book.getMatchHistory();
    }

    public OrderBookHandler.MarketDepth getMarketDepth(TradePair pair, int levels) {
        OrderBookHandler book = getOrderBook(pair);
        return book == null ? null : book.getMarketDepth(levels);
    }

    public OrderBookHandler getOrderBook(TradePair pair) {
        return orderBooks.get(pair);
    }

    public OrderBookDepth getOrderBookDepth(TradePair pair, int depth) {
        OrderBookHandler.MarketDepth marketDepth = getMarketDepth(pair, depth);
        if (marketDepth == null) {
            return null;
        }
        return new OrderBookDepth(toPriceLevels(marketDepth.bids()), toPriceLevels(marketDepth.asks()));
    }

    private List<PriceLevel> toPriceLevels(List<OrderBookHandler.PriceLevel> levels) {
        return levels.stream()
                .map(level -> new PriceLevel(level.price(), level.volume(), level.orderCount()))
                .toList();
    }

    public void resetAll() {
        orderBooks.values().forEach(OrderBookHandler::reset);
    }

    public EngineSnapshot createSnapshot() {
        List<Order> orders = new ArrayList<>();
        Map<TradePair, Map<Long, Deque<Order>>> bids = new EnumMap<>(TradePair.class);
        Map<TradePair, Map<Long, Deque<Order>>> asks = new EnumMap<>(TradePair.class);
        orderBooks.forEach((pair, book) -> {
            var bookBids = book.getBids();
            var bookAsks = book.getAsks();
            bids.put(pair, bookBids);
            asks.put(pair, bookAsks);
            bookBids.values().forEach(orders::addAll);
            bookAsks.values().forEach(orders::addAll);
        });
        return new EngineSnapshot(orders, bids, asks);
    }

    public List<Order> getAllOrders() {
        List<Order> orders = new ArrayList<>();
        orderBooks.values().forEach(book -> orders.addAll(book.getAllOrders()));
        return orders;
    }

    public void restoreOrders(List<Order> orders) {
        Map<TradePair, OrderBookHandler> restored = new EnumMap<>(TradePair.class);
        for (Order order : orders) {
            restored.computeIfAbsent(order.getTradePair(), this::newBook).restoreOrder(order);
        }
        replaceBooks(restored);
    }

    public void restoreOrderBooks(List<Order> orders, Map<TradePair, Map<Long, Deque<Long>>> bids,
                                  Map<TradePair, Map<Long, Deque<Long>>> asks) {
        Map<TradePair, Map<Long, Order>> ordersByPair = new EnumMap<>(TradePair.class);
        for (Order order : orders) {
            Map<Long, Order> ordersById = ordersByPair.computeIfAbsent(order.getTradePair(), pair -> new HashMap<>());
            if (ordersById.putIfAbsent(order.getId(), order) != null) {
                throw new IllegalArgumentException("Duplicate snapshot order: " + order.getId());
            }
        }

        Map<TradePair, OrderBookHandler> restored = new EnumMap<>(TradePair.class);
        restoreLevels(restored, ordersByPair, bids);
        restoreLevels(restored, ordersByPair, asks);
        replaceBooks(restored);
    }

    private void restoreLevels(Map<TradePair, OrderBookHandler> restored, Map<TradePair, Map<Long, Order>> ordersByPair,
                               Map<TradePair, Map<Long, Deque<Long>>> bookLevels) {
        bookLevels.forEach((pair, levels) -> {
            OrderBookHandler book = restored.computeIfAbsent(pair, this::newBook);
            Map<Long, Order> orders = ordersByPair.getOrDefault(pair, Map.of());
            for (Deque<Long> orderIds : levels.values()) {
                for (long orderId : orderIds) {
                    Order order = orders.get(orderId);
                    if (order != null) {
                        book.restoreOrder(order);
                    } else {
                        log.warn("Order not found during snapshot restore: pair={}, orderId={}", pair, orderId);
                    }
                }
            }
        });
    }

    private void replaceBooks(Map<TradePair, OrderBookHandler> restored) {
        orderBooks.clear();
        orderBooks.putAll(restored);
    }

    private OrderBookHandler newBook(TradePair pair) {
        return new OrderBookHandler(pair, handlerFactory);
    }

    private OrderBookHandler requireBook(TradePair pair) {
        validatePair(pair);
        OrderBookHandler book = orderBooks.get(pair);
        if (book == null) {
            throw new NotFoundOrderBookHandlerException();
        }
        return book;
    }

    private void validatePair(TradePair pair) {
        if (pair == null) {
            throw new InvalidTradPairException();
        }
    }
}
