package com.exchange.me.matching;

import com.exchange.me.domain.MatchInfo;
import com.exchange.me.domain.Order;
import com.exchange.me.sbe.MatchStatus;
import com.exchange.me.sbe.OrderType;
import com.exchange.me.sbe.TradeSide;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

/** Executes fills in price-time order at the resting order's price. */
public class MatchingEngine {
    public List<MatchInfo> execute(long timestamp, Order incoming, MatchingContext context) {
        List<MatchInfo> matches = new ArrayList<>();
        var opposingBook = context.opposingBook(incoming.getTradeSide());

        while (!opposingBook.isEmpty() && incoming.getRemainingQuantity() > 0) {
            var level = opposingBook.firstEntry();
            if (!crosses(incoming, level.getKey())) {
                break;
            }

            Deque<Order> makers = level.getValue();
            while (!makers.isEmpty() && incoming.getRemainingQuantity() > 0) {
                Order maker = makers.getFirst();
                if (maker.getRemainingQuantity() <= 0) {
                    context.removeFilledOrder(makers);
                    continue;
                }

                long quantity = Math.min(incoming.getRemainingQuantity(), maker.getRemainingQuantity());
                incoming.setFilled(incoming.getFilled() + quantity);
                maker.setFilled(maker.getFilled() + quantity);
                matches.add(createMatch(timestamp, incoming, maker, quantity, level.getKey()));

                if (maker.getRemainingQuantity() == 0) {
                    context.removeFilledOrder(makers);
                }
            }

            if (makers.isEmpty()) {
                opposingBook.pollFirstEntry();
            }
        }

        return matches;
    }

    public boolean canFullyFill(Order incoming, MatchingContext context) {
        long remaining = incoming.getRemainingQuantity();
        for (var level : context.opposingBook(incoming.getTradeSide()).entrySet()) {
            if (!crosses(incoming, level.getKey())) {
                break;
            }
            for (Order maker : level.getValue()) {
                long available = Math.max(0, maker.getRemainingQuantity());
                if (available >= remaining) {
                    return true;
                }
                remaining -= available;
            }
        }
        return remaining <= 0;
    }

    private boolean crosses(Order incoming, long price) {
        if (incoming.getOrderType() == OrderType.MARKET) {
            return true;
        }
        return incoming.getTradeSide() == TradeSide.BUY
                ? price <= incoming.getPrice()
                : price >= incoming.getPrice();
    }

    private MatchInfo createMatch(long timestamp, Order taker, Order maker, long quantity, long price) {
        // Derive the same ID when the same cluster command is applied on another replica.
        String fill = taker.getTradePair() + ":" + timestamp + ":" + taker.getId()
                + ":" + maker.getId() + ":" + taker.getFilled();
        String id = UUID.nameUUIDFromBytes(fill.getBytes(StandardCharsets.UTF_8)).toString();
        return new MatchInfo(id, timestamp, timestamp, maker.getTradeSide(),
                taker.getId(), maker.getId(), taker.getUserId(), maker.getUserId(), quantity, price,
                taker.getQuantity(), taker.getRemainingQuantity(), maker.getQuantity(), maker.getRemainingQuantity(), MatchStatus.SUBMITED);
    }
}
