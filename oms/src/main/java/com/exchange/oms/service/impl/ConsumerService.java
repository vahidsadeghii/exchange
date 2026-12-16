package com.exchange.oms.service.impl;


import com.exchange.oms.domain.MatchInfo;
import com.exchange.oms.service.OrderService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class ConsumerService {
    private final OrderService orderService;
    private final ObjectMapper objectMapper;


    @KafkaListener(topics = "${custom-config.kafka.match-info-input-message.topic}")
    public void saveUpdateMatchEngineEvent(String message) {
        try {
            log.info("MATCH INFO CONSUMER RECEIVED: {}", message);

            MatchInfo matchInfo =
                    objectMapper.readValue(message, MatchInfo.class);

            orderService.matchEngineStatus(
                    matchInfo.takerOrderId(),
                    matchInfo.takerUserId(),
                    matchInfo.makerOrderId(),
                    matchInfo.makerUserId(),
                    matchInfo.takerRemain(),
                    matchInfo.makerRemain(),
                    matchInfo.matchStatus()
            );

        } catch (Exception e) {
            log.error("Failed to process Kafka message: {}", message, e);
            throw new RuntimeException("Kafka message processing failed", e);
        }
    }
}



