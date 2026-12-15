package com.exchange.me;

import com.exchange.me.domain.MatchInfo;
import com.exchange.me.sbe.MarketType;
import com.exchange.me.sbe.OrderType;
import com.exchange.me.sbe.TradePair;
import com.exchange.me.sbe.TradeSide;
import com.exchange.me.service.EngineService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EngineServiceMatchInfoTest {
    @Test
    void returnsAndConsumesGeneratedMatches() {
        EngineService engineService = new EngineService();
        TradePair pair = TradePair.BTC_USD;

        engineService.createUpdateOrder(
                null, 1, 101, 1, TradeSide.BUY, pair, OrderType.LIMIT, MarketType.SPOT, 10, 100);
        engineService.createUpdateOrder(
                null, 2, 202, 2, TradeSide.SELL, pair, OrderType.LIMIT, MarketType.SPOT, 4, 90);

        List<MatchInfo> matches = engineService.getAndRemoveMatches(100);

        assertEquals(1, matches.size());
        MatchInfo match = matches.getFirst();
        assertEquals(2, match.getTakerOrderId());
        assertEquals(1, match.getMakerOrderId());
        assertEquals(202, match.getTakerUserId());
        assertEquals(101, match.getMakerUserId());
        assertEquals(4, match.getQuantity());
        assertEquals(100, match.getPrice());
        assertTrue(engineService.getAndRemoveMatches(100).isEmpty());
    }
}
