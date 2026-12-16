package com.exchange.coredispatcher.service;

import com.exchange.coredispatcher.client.coregateway.CoreGatewayClient;
import com.exchange.coredispatcher.client.coregateway.MatchInfoResponse;
import com.exchange.coredispatcher.domain.MatchStatus;
import com.exchange.coredispatcher.dto.MatchInfo;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MatchInfoServiceTest {
    private final CoreGatewayClient coreGatewayClient = mock(CoreGatewayClient.class);
    private final MatchInfoService matchInfoService = new MatchInfoService(coreGatewayClient, null);

    @Test
    void fetchesAndMapsMatchInfoFromCoreGateway() {
        MatchInfoResponse response = new MatchInfoResponse(
                "match-1",
                17,
                123456,
                "BUY",
                21,
                22,
                31,
                32,
                4.5,
                100.25,
                8.0,
                3.5,
                6.0,
                1.5,
                MatchStatus.SUBMITED
        );
        when(coreGatewayClient.getMatchInfo(100)).thenReturn(List.of(response));

        List<MatchInfo> matches = matchInfoService.getMatchInfo(100);

        assertEquals(1, matches.size());
        assertEquals(new MatchInfo(
                "match-1",
                17,
                123456,
                "BUY",
                21,
                22,
                31,
                32,
                4.5,
                100.25,
                8.0,
                3.5,
                6.0,
                1.5,
                MatchStatus.SUBMITED
        ), matches.getFirst());
        verify(coreGatewayClient).getMatchInfo(100);
    }

    @Test
    void scheduledFetchRequestsMatchesFromCoreGateway() {
        when(coreGatewayClient.getMatchInfo(100)).thenReturn(List.of());

        assertDoesNotThrow(matchInfoService::fetchMatchInfoPeriodically);

        verify(coreGatewayClient).getMatchInfo(100);
    }
}
