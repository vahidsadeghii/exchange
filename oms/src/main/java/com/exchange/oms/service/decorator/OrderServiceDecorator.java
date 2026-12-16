package com.exchange.oms.service.decorator;


import com.exchange.oms.domain.*;
import com.exchange.oms.exception.order.*;
import com.exchange.oms.repository.OrderRepository;
import com.exchange.oms.service.OrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Optional;

@RequiredArgsConstructor
@Service
@Transactional
@Primary
@Slf4j
public class OrderServiceDecorator implements OrderService {
    private final OrderService orderService;
    private final OrderRepository orderRepository;

    @Override
    public Order createUpdateOrder(Long oldOrderId,
                                   Long onlineUser,
                                   AssetType assetType,
                                   TradePair tradePair,
                                   TradeSide tradeSide,
                                   MarketType marketType, OrderType orderType,
                                   BigDecimal quantity,
                                   BigDecimal price, Long expireDays) {

        if (onlineUser == null) {
            throw new MissingUserIdException();
        }

        if (assetType == null) {
            throw new MissingAssetTypeException();
        }

        if (tradePair == null) {
            throw new InvalidTradPairException();
        }

        if (tradeSide == null) {
            throw new InvalidTradSideException();
        }

        if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidQuantityException();
        }

        // Price validation only for LIMIT orders
        if (orderType == OrderType.LIMIT &&
                (price == null || price.compareTo(BigDecimal.ZERO) <= 0)) {
            throw new InvalidPriceException();
        }

        return orderService.createUpdateOrder(
                oldOrderId,
                onlineUser,
                assetType,
                tradePair,
                tradeSide,
                marketType,
                orderType,
                quantity,
                price,
                expireDays);
    }

    @Override
    public Order getOrder(long orderId) {
        notFoundOrderId(orderId);
        return orderService.getOrder(orderId);
    }

    @Override
    public void matchEngineStatus(
            long takerOrderId,
            long takerUserId,
            long makerOrderId,
            long makerUserId,
            double takerRemain,
            double makerRemain,
            MatchStatus matchEngineStatus
    ) {
        notFoundOrderId(takerOrderId);
        notFoundOrderId(makerOrderId);
        orderService.matchEngineStatus(
                takerOrderId,
                takerUserId,
                makerOrderId,
                makerUserId,
                takerRemain,
                makerRemain,
                matchEngineStatus
        );
    }

    @Override
    public OrderBookDepth getOrderBookDepth(TradePair pair, int depth) {
        return orderService.getOrderBookDepth(pair, depth);
    }

    @Override
    public Optional<Order> findByOrderIdAndTradePair(long orderId, TradePair pair) {
        notFoundOrderId(orderId);
        return orderService.findByOrderIdAndTradePair(orderId, pair);
    }

    @Override
    public void cancelOrder(long orderId, TradePair pair) {
        orderService.findByOrderIdAndTradePair(orderId, pair)
                .orElseThrow(OrderNotFoundException::new);

        orderService.cancelOrder(orderId, pair);
    }

    private void notFoundOrderId(long orderId) {
        if (orderId <= 0) {
            throw new MissingOrderIdException();
        }
    }


}
