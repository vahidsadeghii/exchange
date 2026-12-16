package com.exchange.oms.service.impl;

import com.exchange.oms.client.matchingengine.MatchingInfoClient;
import com.exchange.oms.client.matchingengine.CreateUpdateOrderRequestClient;
import com.exchange.oms.client.matchingengine.OrderBookDepthResponseClient;
import com.exchange.oms.client.wallet.WalletClient;
import com.exchange.oms.config.exception.NotFoundException;
import com.exchange.oms.domain.*;
import com.exchange.oms.exception.order.ExpiredOrderException;
import com.exchange.oms.exception.order.InsufficientBalanceException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import com.exchange.oms.repository.OrderRepository;
import com.exchange.oms.service.OrderService;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

@Service
@Transactional
@RequiredArgsConstructor
@Slf4j
public class OrderServiceImpl implements OrderService {
    private final OrderRepository orderRepository;
    private final MatchingInfoClient matchingEngineClient;
    private final WalletClient walletClient;


    @Override
    public Order createUpdateOrder(Long oldOrderId, Long onlineUser, AssetType assetType,
                                   TradePair tradePair, TradeSide tradeSide,
                                   MarketType marketType, OrderType orderType, BigDecimal quantity,
                                   BigDecimal price, Long expireDays) {


        if (oldOrderId != null) {
            Order oldOrder = orderRepository
                    .findByIdAndStatus(oldOrderId, OrderStatus.NEW)
                    .orElseThrow(NotFoundException::new);
            if (expireDays != null) {
                LocalDateTime createdAt = oldOrder.getCreatedAt();
                if (createdAt.plusDays(expireDays).isBefore(LocalDateTime.now())) {
                    throw new ExpiredOrderException();
                }
            }
            //TODO: check here
            oldOrder.setQuantity(quantity);
            oldOrder.setPrice(price);
            oldOrder.setExpireDays(expireDays);

            //oldOrder.setStatus(OrderStatus.CANCELED);
            // orderRepository.save(oldOrder);
        }

        validateSufficientBalance(onlineUser, assetType, quantity, price);

        Order order = orderRepository.save(Order.builder()
                .userId(onlineUser)
                .tradePair(tradePair)
                .orderType(orderType)
                .tradeSide(tradeSide)
                .marketType(marketType)
                .status(OrderStatus.NEW)
                .quantity(quantity)
                .price(price)
                .expireDays(expireDays)
                .createdAt(LocalDateTime.now())
                .build());

        MatchEngineResponse orderMatchingEngine = matchingEngineClient.createOrderMatchingEngine(
                new CreateUpdateOrderRequestClient(
                        oldOrderId,
                        order.getId(),
                        order.getUserId(),
                        order.getTradePair(),
                        order.getOrderType(),
                        order.getTradeSide(),
                        order.getMarketType(),
                        order.getQuantity().doubleValue(),
                        order.getPrice().doubleValue()));

        //  order.setMatchEngineStatus(orderMatchingEngine.status());
        return order;
    }

    @Override
    public Order getOrder(long orderId) {
        return null;
    }

    @Override
    public void matchEngineStatus(long takerOrderId, long takerUserId, long makerOrderId,
            long makerUserId, double takerRemain, double makerRemain, MatchStatus matchEngineStatus) {
        Order takerOrder = orderRepository.findByIdAndUserId(takerOrderId, takerUserId)
                .orElseThrow(NotFoundException::new);
        Order makerOrder = orderRepository.findByIdAndUserId(makerOrderId, makerUserId)
                .orElseThrow(NotFoundException::new);

        updateMatchStatus(takerOrder, takerRemain, matchEngineStatus);
        updateMatchStatus(makerOrder, makerRemain, matchEngineStatus);
    }

    private void updateMatchStatus(Order order, double remainingQuantity, MatchStatus matchEngineStatus) {
        if (order.getStatus() != OrderStatus.NEW && order.getStatus() != OrderStatus.PARIAL_FILL) {
            log.warn("Ignoring match engine status update for terminal order: orderId={}, status={}",
                    order.getId(), order.getStatus());
            return;
        }

        order.setMatchEngineStatus(matchEngineStatus);

        if (matchEngineStatus == MatchStatus.CANCELED) {
            order.setStatus(OrderStatus.CANCELED);
        } else if (matchEngineStatus == MatchStatus.REJECTED) {
            order.setStatus(OrderStatus.REJECTED);
        } else if (matchEngineStatus == MatchStatus.FILLED || remainingQuantity <= 0) {
            order.setStatus(OrderStatus.FILLED);
        } else {
            order.setStatus(OrderStatus.PARIAL_FILL);
        }
    }

    @Override
    public OrderBookDepth getOrderBookDepth(TradePair pair, int depth) {
        OrderBookDepthResponseClient orderBookDepth = matchingEngineClient.getOrderBookDepth(pair, depth);
        return new OrderBookDepth(
                orderBookDepth.bids(),
                orderBookDepth.asks()
        );
    }

    @Override
    public Optional<Order> findByOrderIdAndTradePair(long orderId, TradePair pair) {
        return orderRepository.findByIdAndTradePair(orderId, pair);
    }


    @Override
    public void cancelOrder(long orderId, TradePair pair) {
        Optional<Order> order = findByOrderIdAndTradePair(orderId, pair);



    }

    private void validateSufficientBalance(Long userId, AssetType assetType, BigDecimal quantity, BigDecimal price) {
        BigDecimal userWalletBalance = walletClient.findUserWalletBalance(userId, assetType);

        BigDecimal orderValue = quantity.multiply(price);

        if (userWalletBalance == null ||
                userWalletBalance.compareTo(orderValue) < 0) {

            throw new InsufficientBalanceException();
        }
    }


}
