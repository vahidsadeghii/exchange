package com.exchange.coredispatcher.service;

import com.exchange.coredispatcher.client.coregateway.CoreGatewayClient;
import com.exchange.coredispatcher.client.coregateway.MatchInfoResponse;
import com.exchange.coredispatcher.config.feign.FeignException;
import com.exchange.coredispatcher.domain.EventInfoMessage;
import com.exchange.coredispatcher.domain.MatchInfoEvent;
import com.exchange.coredispatcher.dto.MatchInfo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class MatchInfoService {
    private final CoreGatewayClient coreGatewayClient;
    private final KafkaTemplate<String, Object> kafkaTemplateSendMessage;

    @Value("${custom-config.kafka.event-output-message.topic}")
    private String eventMessage;

    @Value("${custom-config.kafka.match-info-output-message.topic}")
    private String matchInfoMessage;

    @Scheduled(
            fixedDelayString = "${core-dispatcher.match-info.poll-interval-ms:1000}"
    )
    public void fetchMatchInfoPeriodically() {
        try {
            List<MatchInfo> matches = getMatchInfo(100);
            if (matches.isEmpty()) {
                log.debug("No match records available from CoreGateway");
            } else {
                log.info("Retrieved {} match records from CoreGateway", matches.size());
                MatchInfoEvent message = new MatchInfoEvent(matches);

                EventInfoMessage eventInfoMessage = EventInfoMessage.builder()
                        .tag("MATCH_INFO")
                        .destinationTopic(matchInfoMessage)
                        .serviceName("core-dispatcher")
                        .routingEnabled(true)
                        .persistent(true)
                        .createDate(LocalDateTime.now())
                        .event(message)
                        .build();

                kafkaTemplateSendMessage.send(eventMessage, eventInfoMessage)
                        .whenComplete((r, e) -> {
                            if (e != null)
                                log.error("send error", e);
                            else
                                log.info("message sent");
                        });
            }
        } catch (FeignException | feign.FeignException e) {
            log.error(
                    "Failed to retrieve match info from CoreGateway",
                    e
            );
        }
    }

    public List<MatchInfo> getMatchInfo(int maxMatches) {
        List<MatchInfoResponse> matchInfos = coreGatewayClient.getMatchInfo(maxMatches);
        return matchInfos.stream().map(this::convertToMatchInfo).collect(Collectors.toList());
    }

    private MatchInfo convertToMatchInfo(MatchInfoResponse response) {
        return new MatchInfo(
                response.id(),
                response.executionId(),
                response.timestamp(),
                response.makerSide(),
                response.takerOrderId(),
                response.makerOrderId(),
                response.takerUserId(),
                response.makerUserId(),
                response.quantity(),
                response.price(),
                response.takerOriginalQuantity(),
                response.takerRemain(),
                response.makerOriginalQuantity(),
                response.makerRemain(),
                response.matchStatus()
        );
    }
}
