package com.exchange.oms.service.impl;

import com.exchange.oms.client.matchingengine.CreateUpdateOrderRequestClient;
import com.exchange.oms.client.matchingengine.MatchingInfoClient;
import com.exchange.oms.client.wallet.WalletClient;
import com.exchange.oms.domain.AssetType;
import com.exchange.oms.domain.MatchEngineResponse;
import com.exchange.oms.domain.MatchStatus;
import com.exchange.oms.domain.MarketType;
import com.exchange.oms.domain.Order;
import com.exchange.oms.domain.OrderStatus;
import com.exchange.oms.domain.OrderType;
import com.exchange.oms.domain.TradePair;
import com.exchange.oms.domain.TradeSide;
import com.exchange.oms.repository.OrderRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderServiceImplTest {
    @Test
    void createUpdateOrderCallsMatchingEngineGatewayPutOrderRequest() {
        OrderRepository orderRepository = mock(OrderRepository.class);
        MatchingInfoClient matchingInfoClient = mock(MatchingInfoClient.class);
        WalletClient walletClient = mock(WalletClient.class);

        when(walletClient.findUserWalletBalance(5L, AssetType.BTC))
                .thenReturn(new BigDecimal("10000"));
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            order.setId(42L);
            return order;
        });
        when(matchingInfoClient.createOrderMatchingEngine(any(CreateUpdateOrderRequestClient.class)))
                .thenReturn(new MatchEngineResponse(42L, 5L, MatchStatus.SUBMITED));

        OrderServiceImpl service = new OrderServiceImpl(
                orderRepository,
                matchingInfoClient,
                walletClient
        );

        Order order = service.createUpdateOrder(
                null,
                5L,
                AssetType.BTC,
                TradePair.BTC_EURO,
                TradeSide.BUY,
                MarketType.SPOT,
                OrderType.LIMIT,
                new BigDecimal("6"),
                new BigDecimal("800"),
                3L
        );

        ArgumentCaptor<CreateUpdateOrderRequestClient> requestCaptor =
                ArgumentCaptor.forClass(CreateUpdateOrderRequestClient.class);
        verify(matchingInfoClient).createOrderMatchingEngine(requestCaptor.capture());

        CreateUpdateOrderRequestClient request = requestCaptor.getValue();
        assertEquals(42L, request.orderId());
        assertEquals(5L, request.userId());
        assertEquals(TradePair.BTC_EURO, request.pair());
        assertEquals(TradeSide.BUY, request.tradeSide());
        assertEquals(OrderType.LIMIT, request.orderType());
        assertEquals(MarketType.SPOT, request.marketType());
        assertEquals(6.0, request.quantity());
        assertEquals(800.0, request.price());
        assertEquals(42L, order.getId());
        assertEquals(OrderStatus.NEW, order.getStatus());
        assertNotNull(order.getCreatedAt());
    }
}
