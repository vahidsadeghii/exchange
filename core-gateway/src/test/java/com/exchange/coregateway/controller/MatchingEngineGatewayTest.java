package com.exchange.coregateway.controller;

import com.exchange.coregateway.service.MatchingEngineService;
import com.exchange.coresdk.domain.OrderInfoResponse;
import com.exchange.me.sbe.MarketType;
import com.exchange.me.sbe.OrderType;
import com.exchange.me.sbe.TradePair;
import com.exchange.me.sbe.TradeSide;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MatchingEngineGatewayTest {
    @Test
    void putOrderCallsMatchingEngineService() throws TimeoutException {
        MatchingEngineService matchingEngineService = mock(MatchingEngineService.class);
        MatchingEngineGateway gateway = new MatchingEngineGateway(matchingEngineService);
        MatchingEngineGateway.PutOrderRequest request =
                new MatchingEngineGateway.PutOrderRequest(
                        42L,
                        5L,
                        TradeSide.BUY,
                        OrderType.LIMIT,
                        TradePair.BTC_EURO,
                        MarketType.SPOT,
                        6L,
                        800L
                );
        OrderInfoResponse response = new OrderInfoResponse(42L, 1000L, 5L,
                com.exchange.me.sbe.MatchStatus.SUBMITED, 0L);
        when(matchingEngineService.putOrder(
                42L,
                5L,
                TradeSide.BUY,
                OrderType.LIMIT,
                TradePair.BTC_EURO,
                MarketType.SPOT,
                6L,
                800L
        )).thenReturn(response);

        OrderInfoResponse actual = gateway.putOrder(request);

        assertSame(response, actual);
        verify(matchingEngineService).putOrder(
                42L,
                5L,
                TradeSide.BUY,
                OrderType.LIMIT,
                TradePair.BTC_EURO,
                MarketType.SPOT,
                6L,
                800L
        );
    }
}
