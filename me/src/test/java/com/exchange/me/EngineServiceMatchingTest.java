package com.exchange.me;

import com.exchange.me.domain.MatchInfo;
import com.exchange.me.domain.Order;
import com.exchange.me.exception.FokOrderPriceCanNotBeNullException;
import com.exchange.me.exception.NotFoundOrderBookHandlerException;
import com.exchange.me.sbe.MarketType;
import com.exchange.me.sbe.MessageHeaderEncoder;
import com.exchange.me.sbe.OrderType;
import com.exchange.me.sbe.PutOrderEncoder;
import com.exchange.me.sbe.TradePair;
import com.exchange.me.sbe.TradeSide;
import com.exchange.me.service.EngineService;
import com.exchange.me.service.RequestHandlerService;
import org.agrona.ExpandableDirectByteBuffer;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EngineServiceMatchingTest {
    private static final TradePair PAIR = TradePair.BTC_USD;
    private static final long EXECUTION_TIME = 1234;
    private final EngineService engine = new EngineService();

    @Test
    void recordsOneFillPerMakerInPriceTimeOrder() {
        submit(1, TradeSide.SELL, OrderType.LIMIT, 8, 102);
        submit(2, TradeSide.SELL, OrderType.LIMIT, 3, 100);
        submit(3, TradeSide.SELL, OrderType.LIMIT, 5, 100);

        Order taker = submit(4, TradeSide.BUY, OrderType.MARKET, 6, 0);
        List<MatchInfo> fills = engine.getMatchHistory(PAIR);

        assertEquals(6, taker.getFilled());
        assertEquals(List.of(2L, 3L), fills.stream().map(MatchInfo::getMakerOrderId).toList());
        assertEquals(List.of(3L, 3L), fills.stream().map(MatchInfo::getQuantity).toList());
        assertEquals(List.of(100L, 100L), fills.stream().map(MatchInfo::getPrice).toList());
        assertEquals(TradeSide.SELL, fills.getFirst().getMakerSide());
        assertEquals(EXECUTION_TIME, fills.getFirst().getTimestamp());
        assertEquals(2, engine.getOrder(PAIR, 3).getRemainingQuantity());
        assertThrows(NotFoundOrderBookHandlerException.class, () -> engine.getOrder(PAIR, 2));
        assertTrue(engine.getMatchHistory(TradePair.ETH_USD).isEmpty());
        assertThrows(UnsupportedOperationException.class, fills::clear);

        engine.cancelOrder(3, PAIR);
        assertEquals(fills, engine.getMatchHistory(PAIR));
        engine.resetAll();
        assertTrue(engine.getMatchHistory(PAIR).isEmpty());
        assertEquals(2, fills.size());
    }

    @Test
    void fillOrKillUsesExactQuantityAndRespectsItsPrice() {
        long available = 1L << 53;
        submit(1, TradeSide.BUY, OrderType.LIMIT, available, 100);
        submit(2, TradeSide.BUY, OrderType.LIMIT, 1, 99);

        Order unfilled = submit(3, TradeSide.SELL, OrderType.FOK, available + 1, 100);
        assertEquals(0, unfilled.getFilled());
        assertEquals(available, engine.getOrder(PAIR, 1).getRemainingQuantity());
        assertTrue(engine.getMatchHistory(PAIR).isEmpty());

        Order filled = submit(4, TradeSide.SELL, OrderType.FOK, available + 1, 99);
        assertEquals(available + 1, filled.getFilled());
        assertEquals(List.of(100L, 99L), engine.getMatchHistory(PAIR).stream().map(MatchInfo::getPrice).toList());
    }

    @Test
    void validatesReplacementBeforeRemovingRestingOrder() {
        submit(1, TradeSide.BUY, OrderType.LIMIT, 3, 100);
        assertThrows(FokOrderPriceCanNotBeNullException.class,
                () -> engine.createUpdateOrder(1L, 2, 20, 200, TradeSide.SELL, PAIR,
                        OrderType.FOK, MarketType.SPOT, 3, 0, EXECUTION_TIME));
        assertEquals(3, engine.getOrder(PAIR, 1).getRemainingQuantity());

        engine.createUpdateOrder(1L, 1, 10, 300, TradeSide.BUY, PAIR,
                OrderType.LIMIT, MarketType.SPOT, 4, 101, EXECUTION_TIME);
        assertEquals(101, engine.getOrder(PAIR, 1).getPrice());
        assertEquals(1, engine.getOrderBook(PAIR).getTotalOrders());
    }

    @Test
    void restoresQueueOrderFromSnapshotWithoutSharingLiveOrders() {
        submit(10, TradeSide.SELL, OrderType.LIMIT, 3, 100);
        submit(1, TradeSide.SELL, OrderType.LIMIT, 5, 100);
        var snapshot = engine.createSnapshot();

        submit(2, TradeSide.BUY, OrderType.LIMIT, 1, 100);
        assertEquals(0, snapshot.asks().get(PAIR).get(100L).getFirst().getFilled());

        engine.restoreOrderBooks(snapshot.orders().reversed(), Map.of(),
                Map.of(PAIR, Map.of(100L, new ArrayDeque<>(List.of(10L, 1L)))));
        assertTrue(engine.getMatchHistory(PAIR).isEmpty());
        submit(3, TradeSide.BUY, OrderType.LIMIT, 1, 100);
        assertEquals(10, engine.getMatchHistory(PAIR).getFirst().getMakerOrderId());
    }

    @Test
    void requestHandlerMatchesAgainstTheEngineUsedForSnapshots() {
        submit(1, TradeSide.SELL, OrderType.LIMIT, 5, 100);
        RequestHandlerService requests = new RequestHandlerService(engine);
        var request = new ExpandableDirectByteBuffer();
        var header = new MessageHeaderEncoder();
        var putOrder = new PutOrderEncoder().wrapAndApplyHeader(request, 0, header)
                .correlationId(1)
                .orderId(2)
                .userId(20)
                .timestamp(200)
                .tradeSide(TradeSide.BUY)
                .tradePair(PAIR)
                .orderType(OrderType.MARKET)
                .marketType(MarketType.SPOT)
                .quantity(3)
                .price(0);

        int responseLength = requests.handlePutOrderRequest(1, EXECUTION_TIME, request, 0,
                header.encodedLength(), putOrder.sbeBlockLength(), putOrder.sbeSchemaVersion(),
                new ExpandableDirectByteBuffer());

        assertTrue(responseLength > 0);
        assertEquals(2, engine.createSnapshot().orders().getFirst().getRemainingQuantity());
        assertEquals(EXECUTION_TIME, engine.getMatchHistory(PAIR).getFirst().getTimestamp());
    }

    private Order submit(long id, TradeSide side, OrderType type, long quantity, long price) {
        return engine.createUpdateOrder(null, id, id * 10, id * 100, side, PAIR, type,
                MarketType.SPOT, quantity, price, EXECUTION_TIME);
    }
}
