package com.exchange.me;


import com.exchange.me.config.ClusterMetrics;
import com.exchange.me.domain.EngineSnapshot;
import com.exchange.me.domain.Order;
import com.exchange.me.sbe.*;
import com.exchange.me.service.EngineService;
import com.exchange.me.service.RequestFunction;
import com.exchange.me.service.RequestHandlerService;
import io.aeron.ExclusivePublication;
import io.aeron.Image;
import io.aeron.Publication;
import io.aeron.cluster.codecs.CloseReason;
import io.aeron.cluster.codecs.MessageHeaderDecoder;
import io.aeron.cluster.service.ClientSession;
import io.aeron.cluster.service.Cluster;
import io.aeron.cluster.service.ClusteredService;
import io.aeron.logbuffer.FragmentHandler;
import io.aeron.logbuffer.Header;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.agrona.DirectBuffer;
import org.agrona.ExpandableDirectByteBuffer;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;


@Slf4j
public class CoreClusteredService implements ClusteredService {
    private static final long METRICS_LOG_INTERVAL_NS = TimeUnit.SECONDS.toNanos(10);

    private final MessageHeaderDecoder messageHeaderDecoder;
    private final ExpandableDirectByteBuffer respondBuffer;
    private final SnapshotOrderEncoder snapshotOrderEncoder;
    private final SnapshotOrderDecoder snapshotOrderDecoder;
    private final SnapshotOrderBookEncoder snapshotOrderBookEncoder;
    private final SnapshotOrderBookDecoder snapshotOrderBookDecoder;
    private final EngineService engineService;
    private final MessageHeaderEncoder messageHeaderEncoder;
    private final ExpandableDirectByteBuffer snapshotBuffer;

    private final Counter receivedMessages;
    private final Counter failedResponses;
    private final Counter successfulResponses;
    private final Counter backPressuredResponses;
    private final Counter adminActionResponses;
    private final Timer requestProcessingTimer;


    private final HashMap<Integer, RequestFunction> requestMap;
    private Cluster cluster;
    private long nextMetricsLogNs;
    private final Timer responseOfferTimer;


    public CoreClusteredService(ClusterMetrics metrics) {
        log.info("Initializing CoreClusteredService");

        this.receivedMessages = metrics.receivedMessages;
        this.failedResponses = metrics.failedResponses;
        this.successfulResponses = metrics.successfulResponses;
        this.backPressuredResponses = metrics.backPressuredResponses;
        this.adminActionResponses = metrics.adminActionResponses;
        this.requestProcessingTimer = metrics.requestProcessingTimer;
        this.responseOfferTimer = metrics.responseOfferTimer;

        engineService = new EngineService();
        RequestHandlerService requestHandlerService = new RequestHandlerService(engineService);
        messageHeaderDecoder = new MessageHeaderDecoder();
        this.snapshotOrderEncoder = new SnapshotOrderEncoder();
        this.snapshotOrderBookEncoder = new SnapshotOrderBookEncoder();
        this.snapshotOrderBookDecoder = new SnapshotOrderBookDecoder();
        this.snapshotOrderDecoder = new SnapshotOrderDecoder();
        this.respondBuffer = new ExpandableDirectByteBuffer(1024);
        messageHeaderEncoder = new MessageHeaderEncoder();
        snapshotBuffer = new ExpandableDirectByteBuffer(1024 * 1024);

        requestMap = new HashMap<>();
        requestMap.put(PutOrderDecoder.TEMPLATE_ID, requestHandlerService::handlePutOrderRequest);
        requestMap.put(GetOrderInfoDecoder.TEMPLATE_ID, requestHandlerService::handleGetOrderInfo);
        requestMap.put(CancelOrderDecoder.TEMPLATE_ID, requestHandlerService::handleCancelOrder);
        requestMap.put(OrderBookDepthDecoder.TEMPLATE_ID, requestHandlerService::handleOrderBookDepth);
        requestMap.put(TakeSnapShotDecoder.TEMPLATE_ID, requestHandlerService::handleTakeSnapShot);

    }

    @Override
    public void onStart(final Cluster cluster, final Image snapshotImage) {
        this.cluster = cluster;

        log.info("Clustered service started: memberId={}, hasSnapshot={}", cluster.memberId(), snapshotImage != null);

        if (snapshotImage != null) {
            loadSnapshot(snapshotImage);
        } else {
            log.info("No snapshot available, starting with empty engine state");
        }
    }

    @Override
    public void onSessionOpen(final ClientSession session, final long timestamp) {

        log.info("Client session opened: sessionId={}, timestamp={}", session.id(), timestamp);
    }

    @Override
    public void onSessionClose(final ClientSession session, final long timestamp, final CloseReason closeReason) {
        log.info("Client session closed: sessionId={}, timestamp={}, reason={}", session.id(), timestamp, closeReason);
    }

    @Override
    public void onSessionMessage(
            final ClientSession session,
            final long timestamp,
            final DirectBuffer buffer,
            final int offset,
            final int length,
            final Header header) {

        receivedMessages.increment();

        long startTime = System.nanoTime();

        if (session == null) {
            log.warn("Received message with null session: offset={}, length={}", offset, length);
            return;
        }

        messageHeaderDecoder.wrap(buffer, offset);
        int templateId = messageHeaderDecoder.templateId();

        log.debug("Received templateId=" + templateId);

        messageHeaderDecoder.wrap(buffer, offset);

        log.debug("Expected=" + OrderBookDepthDecoder.TEMPLATE_ID + ", Received=" + templateId);

        final int headerLength = messageHeaderDecoder.encodedLength();
        final int actingLength = messageHeaderDecoder.blockLength();
        final int actingVersion = messageHeaderDecoder.version();

        long requestCorrelationId = -1;
        long requestOrderId = -1;
        if (templateId == PutOrderDecoder.TEMPLATE_ID) {
            final PutOrderDecoder putOrderDecoder = new PutOrderDecoder();
            putOrderDecoder.wrap(buffer, offset + headerLength, actingLength, actingVersion);
            requestCorrelationId = putOrderDecoder.correlationId();
            requestOrderId = putOrderDecoder.orderId();
            log.info(
                    "PUT ORDER RECEIVED sessionId={}, orderId={}, correlationId={}",
                    session.id(),
                    requestOrderId,
                    requestCorrelationId
            );
        }

        log.debug("Received cluster message: sessionId={}, templateId={}, timestamp={}, offset={}, length={}, headerLength={}, blockLength={}, version={}",
                session.id(),
                templateId,
                timestamp,
                offset,
                length,
                headerLength,
                actingLength,
                actingVersion);

        Timer.Sample sample = Timer.start();
        try {
            int responseLen =
                    requestMap
                            .get(templateId)
                            .handleRequest(
                                    session.id(),
                                    timestamp,
                                    buffer,
                                    offset,
                                    headerLength,
                                    actingLength,
                                    actingVersion,
                                    respondBuffer);
            log.debug("Request handled successfully: sessionId={}, templateId={}, responseLength={}",
                    session.id(),
                    templateId,
                    responseLen);

            sample.stop(requestProcessingTimer);
            long result;
            Timer.Sample sampleOffer = Timer.start();
            try {
                do {
                    result = session.offer(respondBuffer, 0, responseLen);

                    if (result > 0) {
                        log.info("RESPONSE SENT templateId={}, result={}", templateId, result);
                    }

                    if (result == io.aeron.Publication.ADMIN_ACTION) {
                        adminActionResponses.increment();
                        log.debug("Session offer returned ADMIN_ACTION: sessionId={}, templateId={}",
                                session.id(),
                                templateId);

                    } else if (result == io.aeron.Publication.BACK_PRESSURED) {
                        backPressuredResponses.increment();
                        log.debug("Session offer back pressured: sessionId={}, templateId={}",
                                session.id(),
                                templateId);
                    }

                } while (result == io.aeron.Publication.ADMIN_ACTION || result == io.aeron.Publication.BACK_PRESSURED);
            } finally {
                sampleOffer.stop(responseOfferTimer);
            }

            if (result < 0) {
                failedResponses.increment();
                if (templateId == PutOrderDecoder.TEMPLATE_ID) {
                    log.error(
                            "PUT ORDER RESPONSE FAILED sessionId={}, orderId={}, correlationId={}, result={}",
                            session.id(),
                            requestOrderId,
                            requestCorrelationId,
                            result
                    );
                }
            } else {
                successfulResponses.increment();
                if (templateId == PutOrderDecoder.TEMPLATE_ID) {
                    log.info(
                            "PUT ORDER RESPONSE SENT sessionId={}, orderId={}, correlationId={}, result={}",
                            session.id(),
                            requestOrderId,
                            requestCorrelationId,
                            result
                    );
                }
            }
            logMetricsIfDue();

        } catch (Exception e) {
            log.error("HANDLE REQUEST FAILED templateId={}", templateId, e);
            throw e;
        }

    }

    private void logMetricsIfDue() {
        final long nowNs = System.nanoTime();
        if (nowNs < nextMetricsLogNs) {
            return;
        }
        nextMetricsLogNs = nowNs + METRICS_LOG_INTERVAL_NS;

        log.info(
                "AERON METRICS received={}, responsesSuccess={}, responsesFailed={}, " +
                        "responsesBackPressured={}, responsesAdminAction={}, requestCount={}, " +
                        "requestMeanMs={}, requestMaxMs={}, responseOfferCount={}, " +
                        "responseOfferMeanMs={}, responseOfferMaxMs={}",
                receivedMessages.count(),
                successfulResponses.count(),
                failedResponses.count(),
                backPressuredResponses.count(),
                adminActionResponses.count(),
                requestProcessingTimer.count(),
                requestProcessingTimer.mean(TimeUnit.MILLISECONDS),
                requestProcessingTimer.max(TimeUnit.MILLISECONDS),
                responseOfferTimer.count(),
                responseOfferTimer.mean(TimeUnit.MILLISECONDS),
                responseOfferTimer.max(TimeUnit.MILLISECONDS)
        );
    }

    @Override
    public void onTimerEvent(final long correlationId, final long timestamp) {
        log.debug("Cluster timer fired: correlationId={}, timestamp={}", correlationId, timestamp);
    }

    @Override
    public void onTakeSnapshot(final ExclusivePublication snapshotPublication) {

        log.info("========== TAKING SNAPSHOT ==========");
        log.info("Starting engine snapshot");

        EngineSnapshot snapshot = engineService.createSnapshot();

        log.info("Engine snapshot created: orderCount={}", snapshot.orders().size());

        for (Order order : snapshot.orders()) {
            snapshotOrderEncoder.wrapAndApplyHeader(snapshotBuffer, 0, messageHeaderEncoder);
            snapshotOrderEncoder
                    .orderId(order.getId())
                    .timestamp(order.getTimestamp())
                    .userId(order.getUserId())
                    .tradeSide(TradeSide.valueOf(order.getTradeSide().name()))
                    .orderType(OrderType.valueOf(order.getOrderType().name()))
                    .tradePair(TradePair.valueOf(order.getTradePair().name()))
                    .marketType(MarketType.valueOf(order.getMarketType().name()))
                    .matchStatus(MatchStatus.valueOf(order.getMatchStatus().name()))
                    .quantity(order.getQuantity())
                    .price(order.getPrice())
                    .filled(order.getFilled())
                    .expireDays(order.getExpireDays());

            int length = messageHeaderEncoder.encodedLength() + snapshotOrderEncoder.encodedLength();
            offerSnapshot(snapshotPublication, length);
        }

        snapshot.bids().forEach(
                (pair, levels) -> writeBookSnapshot(
                        snapshotPublication,
                        pair,
                        TradeSide.BUY,
                        levels));

        snapshot.asks().forEach(
                (pair, levels) -> writeBookSnapshot(
                        snapshotPublication,
                        pair,
                        TradeSide.SELL,
                        levels));
    }

    private void writeBookSnapshot(ExclusivePublication publication, TradePair pair, TradeSide side, Map<Long, Deque<Order>> levels) {
        snapshotOrderBookEncoder.wrapAndApplyHeader(snapshotBuffer, 0, messageHeaderEncoder);

        SnapshotOrderBookEncoder.LevelEncoder levelEncoder =
                snapshotOrderBookEncoder.pair(pair).side(side).levelCount(levels.size());
        levels.forEach((price, orders) -> {
            var levelOrders = levelEncoder.next().price(price).levelOrdersCount(orders.size());
            orders.forEach(order -> levelOrders.next().orderId(order.getId()));
        });
        int length = messageHeaderEncoder.encodedLength() + snapshotOrderBookEncoder.encodedLength();

        offerSnapshot(publication, length);
    }

    private void offerSnapshot(final ExclusivePublication snapshotPublication, int length) {
        while (true) {
            long result = snapshotPublication.offer(snapshotBuffer, 0, length);
            if (result > 0) {
                break;
            }
            if (result != Publication.ADMIN_ACTION && result != Publication.BACK_PRESSURED) {
                throw new IllegalStateException("Snapshot offer failed: " + result);
            }
            cluster.idleStrategy().idle();
        }
    }

    @Override
    public void onRoleChange(final Cluster.Role newRole) {

        log.info("Cluster role changed: newRole={}", newRole);
    }

    @Override
    public void onTerminate(final Cluster cluster) {
        log.info("Cluster node terminating: clusterId={}", cluster.memberId());
    }

    private void loadSnapshot(final Image snapshotImage) {
        log.info("Loading engine snapshot");

        List<Order> restoredOrders = new ArrayList<>();
        Map<TradePair, Map<Long, Deque<Long>>> bids = new TreeMap<>();
        Map<TradePair, Map<Long, Deque<Long>>> asks = new TreeMap<>();

        final FragmentHandler handler = (buffer, offset, length, header) -> {
            messageHeaderDecoder.wrap(buffer, offset);
            int templateId = messageHeaderDecoder.templateId();

            if (templateId != SnapshotOrderDecoder.TEMPLATE_ID && templateId != SnapshotOrderBookDecoder.TEMPLATE_ID) {
                log.warn("Ignoring snapshot template {}", templateId);
                return;
            }

            int headerLength = messageHeaderDecoder.encodedLength();

            switch (templateId) {
                case SnapshotOrderDecoder.TEMPLATE_ID -> {
                    snapshotOrderDecoder.wrap(buffer, offset + headerLength, messageHeaderDecoder.blockLength(), messageHeaderDecoder.version());
                    Order order = Order.builder()
                            .id(snapshotOrderDecoder.orderId())
                            .userId(snapshotOrderDecoder.userId())
                            .timestamp(snapshotOrderDecoder.timestamp())
                            .tradeSide(snapshotOrderDecoder.tradeSide())
                            .tradePair(snapshotOrderDecoder.tradePair())
                            .orderType(snapshotOrderDecoder.orderType())
                            .marketType(snapshotOrderDecoder.marketType())
                            .matchStatus(snapshotOrderDecoder.matchStatus())
                            .quantity(snapshotOrderDecoder.quantity())
                            .price(snapshotOrderDecoder.price())
                            .filled(snapshotOrderDecoder.filled())
                            .expireDays(snapshotOrderDecoder.expireDays())
                            .build();

                    restoredOrders.add(order);
                    log.debug("Snapshot fragment processed: fragmentLength={}, restoredOrdersSoFar={}", length, restoredOrders.size());
                    break;
                }

                case SnapshotOrderBookDecoder.TEMPLATE_ID -> {
                    snapshotOrderBookDecoder.wrap(buffer, offset + headerLength, messageHeaderDecoder.blockLength(), messageHeaderDecoder.version());
                    TradePair pair = snapshotOrderBookDecoder.pair();
                    TradeSide side = snapshotOrderBookDecoder.side();
                    SnapshotOrderBookDecoder.LevelDecoder level = snapshotOrderBookDecoder.level();

                    while (level.hasNext()) {
                        SnapshotOrderBookDecoder.LevelDecoder levelDetail = level.next();
                        long price = levelDetail.price();
                        SnapshotOrderBookDecoder.LevelDecoder.LevelOrdersDecoder levelOrdersDecoder = levelDetail.levelOrders();

                        ArrayDeque<Long> orderIds = new ArrayDeque<>();
                        while (levelOrdersDecoder.hasNext()) {
                            orderIds.add(levelOrdersDecoder.next().orderId());
                        }

                        if (side == TradeSide.BUY) {
                            bids.computeIfAbsent(pair, ignored -> new TreeMap<>()).putIfAbsent(price, orderIds);
                        } else {
                            asks.computeIfAbsent(pair, ignored -> new TreeMap<>()).putIfAbsent(price, orderIds);
                        }
                    }
                }
            }
        };

        while (true) {
            int fragments = snapshotImage.poll(handler, 100);
            if (snapshotImage.isEndOfStream()) {
                log.info("Snapshot image reached end of stream: restoredOrderCount={}", restoredOrders.size());
                break;
            }
            cluster.idleStrategy().idle(fragments);
        }
        if (bids.isEmpty() && asks.isEmpty()) {
            engineService.restoreOrders(restoredOrders);
        } else {
            engineService.restoreOrderBooks(restoredOrders, bids, asks);
        }

        log.info("Engine snapshot restored successfully: orderCount={}", restoredOrders.size());
    }

}