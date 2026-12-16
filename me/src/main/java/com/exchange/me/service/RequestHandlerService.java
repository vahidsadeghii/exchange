package com.exchange.me.service;

import com.exchange.me.domain.ErrorCode;
import com.exchange.me.domain.MatchInfo;
import com.exchange.me.domain.Order;
import com.exchange.me.config.ClusterConfig;
import com.exchange.me.handler.OrderBookHandler;
import com.exchange.me.sbe.*;
import io.aeron.cluster.ClusterTool;
import lombok.extern.slf4j.Slf4j;
import org.agrona.DirectBuffer;
import org.agrona.ExpandableDirectByteBuffer;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

@Slf4j
public class RequestHandlerService {
    private static final int MAX_MATCHES_PER_RESPONSE = 1000;

    private final PutOrderDecoder putOrderDecoder;
    private final OrderInfoEncoder orderInfoEncoder;
    private final MessageHeaderEncoder messageHeaderEncoder;
    private final ErrorMessageEncoder errorMessageEncoder;
    private final GetOrderInfoDecoder getOrderInfoDecoder;
    private final CancelOrderDecoder cancelOrderDecoder;
    private final OrderBookDepthDecoder orderBookDepthDecoder;
    private final MarketDepthEncoder marketDepthEncoder;
    private final TakeSnapShotDecoder takeSnapShotDecoder;
    private final TakeSnapShotResponseEncoder takeSnapShotResponseEncoder;
    private final GetMatchesDecoder getMatchesDecoder;
    private final MatchesResponseEncoder matchesResponseEncoder;


    private final EngineService engineService;

    public RequestHandlerService() {
        this(new EngineService());
    }

    public RequestHandlerService(EngineService engineService) {
        putOrderDecoder = new PutOrderDecoder();
        orderInfoEncoder = new OrderInfoEncoder();
        messageHeaderEncoder = new MessageHeaderEncoder();
        errorMessageEncoder = new ErrorMessageEncoder();
        getOrderInfoDecoder = new GetOrderInfoDecoder();
        cancelOrderDecoder = new CancelOrderDecoder();
        orderBookDepthDecoder = new OrderBookDepthDecoder();
        marketDepthEncoder = new MarketDepthEncoder();
        takeSnapShotDecoder = new TakeSnapShotDecoder();
        takeSnapShotResponseEncoder = new TakeSnapShotResponseEncoder();
        getMatchesDecoder = new GetMatchesDecoder();
        matchesResponseEncoder = new MatchesResponseEncoder();
        this.engineService = engineService;
    }

    public int handlePutOrderRequest(
            long sessionId,
            long timestamp,
            DirectBuffer buffer,
            int offset,
            int headerLength,
            int actingLength,
            int actingVersion,
            ExpandableDirectByteBuffer respondBuffer) {
        putOrderDecoder.wrap(buffer, offset + headerLength, actingLength, actingVersion);

        Order order =
                engineService.createUpdateOrder(
                        null,
                        putOrderDecoder.orderId(),
                        putOrderDecoder.userId(),
                        putOrderDecoder.timestamp(),
                        putOrderDecoder.tradeSide(),
                        putOrderDecoder.tradePair(),
                        putOrderDecoder.orderType(),
                        putOrderDecoder.marketType(),
                        putOrderDecoder.quantity(),
                        putOrderDecoder.price());

        if (order != null) {
            orderInfoEncoder
                    .wrapAndApplyHeader(respondBuffer, 0, messageHeaderEncoder)
                    .correlationId(putOrderDecoder.correlationId())
                    .orderId(order.getId())
                    .timestamp(order.getTimestamp())
                    .userId(order.getUserId())
                    .matchStatus(order.getMatchStatus())
                    .filledQuantity(order.getQuantity() - order.getRemainingQuantity());
            log.info("====================================================================================" + putOrderDecoder.orderId());

            return orderInfoEncoder.encodedLength() + messageHeaderEncoder.encodedLength();
        } else {
            return returnErrorMessage(respondBuffer, putOrderDecoder.correlationId(), ErrorCode.ORDER_NOT_FOUND);
        }
    }

    public int handleGetOrderInfo(
            long sessionId,
            long timestamp,
            DirectBuffer buffer,
            int offset,
            int headerLength,
            int actingLength,
            int actingVersion,
            ExpandableDirectByteBuffer respondBuffer) {
        getOrderInfoDecoder.wrap(buffer, offset + headerLength, actingLength, actingVersion);

        Order order;
        try {
            order =
                    engineService.getOrder(getOrderInfoDecoder.tradePair(), getOrderInfoDecoder.orderId());
        } catch (Exception e) {
            order = null;
        }

        if (order != null) {
            orderInfoEncoder
                    .wrapAndApplyHeader(respondBuffer, 0, messageHeaderEncoder)
                    .correlationId(getOrderInfoDecoder.correlationId())
                    .orderId(order.getId())
                    .timestamp(order.getTimestamp())
                    .userId(order.getUserId())
                    .matchStatus(order.getMatchStatus())
                    .filledQuantity(order.getQuantity() - order.getRemainingQuantity());

            return orderInfoEncoder.encodedLength() + messageHeaderEncoder.encodedLength();
        } else {
            return returnErrorMessage(respondBuffer, getOrderInfoDecoder.correlationId(), ErrorCode.ORDER_NOT_FOUND);
        }
    }

    public int handleCancelOrder(
            long sessionId,
            long timestamp,
            DirectBuffer buffer,
            int offset,
            int headerLength,
            int actingLength,
            int actingVersion,
            ExpandableDirectByteBuffer respondBuffer) {
        cancelOrderDecoder.wrap(buffer, offset + headerLength, actingLength, actingVersion);

        long orderId = cancelOrderDecoder.orderId();
        TradePair tradePair = cancelOrderDecoder.tradePair();

        Order order;
        try {
            order = engineService.cancelOrder(orderId, tradePair);
        } catch (Exception e) {
            order = null;
        }

        if (order != null) {
            orderInfoEncoder
                    .wrapAndApplyHeader(respondBuffer, 0, messageHeaderEncoder)
                    .correlationId(cancelOrderDecoder.correlationId())
                    .orderId(order.getId())
                    .timestamp(order.getTimestamp())
                    .userId(order.getUserId())
                    .matchStatus(order.getMatchStatus())
                    .filledQuantity(order.getQuantity() - order.getRemainingQuantity());

            return orderInfoEncoder.encodedLength() + messageHeaderEncoder.encodedLength();
        } else {
            return returnErrorMessage(respondBuffer, cancelOrderDecoder.correlationId(), ErrorCode.ORDER_NOT_FOUND);
        }
    }


    public int handleTakeSnapShot(
            long sessionId,
            long timestamp,
            DirectBuffer buffer,
            int offset,
            int headerLength,
            int actingLength,
            int actingVersion,
            ExpandableDirectByteBuffer respondBuffer) {

        log.info("snapshot request received");
        takeSnapShotDecoder.wrap(buffer, offset + headerLength, actingLength, actingVersion);
        log.info("before snapshot");

        CompletableFuture.runAsync(() -> {
            boolean requested = ClusterTool.snapshot(ClusterConfig.CLUSTER_DIR, System.out);
            if (!requested) {
                throw new IllegalStateException(
                        "Aeron rejected snapshot request for " + ClusterConfig.CLUSTER_DIR.getAbsolutePath());
            }
        }).whenComplete((ignored, failure) -> {
            if (failure != null) {
                log.error("Failed to request Aeron cluster snapshot from {}",
                        ClusterConfig.CLUSTER_DIR.getAbsolutePath(), failure);
            } else {
                log.info("Aeron cluster snapshot request completed successfully");
            }
        });

        log.info("Aeron snapshot request queued for {}", ClusterConfig.CLUSTER_DIR.getAbsolutePath());

        takeSnapShotResponseEncoder.wrapAndApplyHeader(respondBuffer, 0, messageHeaderEncoder)
                .correlationId(takeSnapShotDecoder.correlationId());

        log.info("snapshot response encoded");

        return takeSnapShotResponseEncoder.encodedLength() + messageHeaderEncoder.encodedLength();

    }


    public int handleOrderBookDepth(
            long sessionId,
            long timestamp,
            DirectBuffer buffer,
            int offset,
            int headerLength,
            int actingLength,
            int actingVersion,
            ExpandableDirectByteBuffer respondBuffer) {

        orderBookDepthDecoder.wrap(buffer, offset + headerLength, actingLength, actingVersion);

        int depth = orderBookDepthDecoder.depth();
        TradePair pair = orderBookDepthDecoder.pair();

        OrderBookHandler.MarketDepth marketDepth;

        try {
            marketDepth = engineService.getMarketDepth(pair, depth);
        } catch (Exception e) {
            marketDepth = null;
        }

        //System.out.println("OrderBookDepth request received");

        if (marketDepth != null) {
            marketDepthEncoder.wrapAndApplyHeader(respondBuffer, 0, messageHeaderEncoder)
                    .correlationId(orderBookDepthDecoder.correlationId());

            MarketDepthEncoder.BidsEncoder bidsEncoder = marketDepthEncoder.bidsCount(marketDepth.bids().size());

            for (OrderBookHandler.PriceLevel bid : marketDepth.bids()) {
                bidsEncoder.next()
                        .price(bid.price())
                        .volume(bid.volume())
                        .orderCount(bid.orderCount());
            }
            // ensure header count matches actual written elements (safety)
            //bidsEncoder.resetCountToIndex();

            MarketDepthEncoder.AsksEncoder asksEncoder = marketDepthEncoder.asksCount(marketDepth.asks().size());

            for (OrderBookHandler.PriceLevel ask : marketDepth.asks()) {
                asksEncoder.next()
                        .price(ask.price())
                        .volume(ask.volume())
                        .orderCount(ask.orderCount());
            }
            // ensure header count matches actual written elements (safety)
            //  asksEncoder.resetCountToIndex();

            return marketDepthEncoder.encodedLength() + messageHeaderEncoder.encodedLength();
        } else {
            return returnErrorMessage(respondBuffer, orderBookDepthDecoder.correlationId(), ErrorCode.ORDER_NOT_FOUND);
        }
    }

    public int handleGetMatches(
            long sessionId,
            long timestamp,
            DirectBuffer buffer,
            int offset,
            int headerLength,
            int actingLength,
            int actingVersion,
            ExpandableDirectByteBuffer respondBuffer) {

        getMatchesDecoder.wrap(buffer, offset + headerLength, actingLength, actingVersion);

        int requestedMaxMatches = getMatchesDecoder.maxMatches();
        if (requestedMaxMatches <= 0) {
            return returnErrorMessage(respondBuffer, getMatchesDecoder.correlationId(), ErrorCode.INVALID_REQUEST);
        }

        List<MatchInfo> matches =
                engineService.getAndRemoveMatches(Math.min(requestedMaxMatches, MAX_MATCHES_PER_RESPONSE));

        matchesResponseEncoder.wrapAndApplyHeader(respondBuffer, 0, messageHeaderEncoder)
                .correlationId(getMatchesDecoder.correlationId());

        MatchesResponseEncoder.MatchesEncoder matchesEncoder =
                matchesResponseEncoder.matchesCount(matches.size());
        for (MatchInfo match : matches) {
            UUID matchId = UUID.fromString(match.getId());
            matchesEncoder.next()
                    .timestamp(match.getTimestamp())
                    .executionId(match.getExecutionId())
                    .makerSide(match.getMakerSide())
                    .takerOrderId(match.getTakerOrderId())
                    .makerOrderId(match.getMakerOrderId())
                    .takerUserId(match.getTakerUserId())
                    .makerUserId(match.getMakerUserId())
                    .quantity(match.getQuantity())
                    .price(match.getPrice())
                    .takerOriginalQuantity(match.getTakerOriginalQuantity())
                    .takerRemain(match.getTakerRemain())
                    .makerOriginalQuantity(match.getMakerOriginalQuantity())
                    .makerRemain(match.getMakerRemain())
                    .matchIdMostSignificantBits(matchId.getMostSignificantBits())
                    .matchIdLeastSignificantBits(matchId.getLeastSignificantBits())
                    .matchStatus(match.getMatchStatus());
        }

        return matchesResponseEncoder.encodedLength()
                + messageHeaderEncoder.encodedLength();
    }


    private int returnErrorMessage(ExpandableDirectByteBuffer respondBuffer, long correlationId, int errorCode) {
        errorMessageEncoder.wrapAndApplyHeader(
                respondBuffer, 0, messageHeaderEncoder
        );
        errorMessageEncoder.correlationId(correlationId);
        errorMessageEncoder.code(errorCode);

        return errorMessageEncoder.encodedLength() + messageHeaderEncoder.encodedLength();
    }
}
