package com.exchange.coredispatcher.domain;

import com.exchange.coredispatcher.dto.MatchInfo;

import java.util.List;

public record MatchInfoEvent (List<MatchInfo> matches) {
}
