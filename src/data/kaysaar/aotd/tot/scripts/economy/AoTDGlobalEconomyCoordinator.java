package data.kaysaar.aotd.tot.scripts.economy;

import data.kaysaar.aotd.tot.compat.MarketRegistry;
import data.kaysaar.aotd.tot.compat.SchedulerBridge;
import data.kaysaar.aotd.tot.scripts.trade.manager.AoTDTradeManager;
import data.kaysaar.aotd.tot.scripts.trade.models.AoTDFactionTradeData.Shipment;
import java.util.List;

/** Coordinates scheduler time delivery and publication of campaign-thread trade results. */
public final class AoTDGlobalEconomyCoordinator {
    public static final int BOUNDARY_INTERNAL_TRADE = 1;
    public static final int BOUNDARY_MONTH_END = 1 << 1;
    public static final int BOUNDARY_SAVE = 1 << 2;

    private static long localGlobalRevision;

    private AoTDGlobalEconomyCoordinator() {}

    /**
     * Delivers pending Prepatcher market time without opening a trade cut. The resulting delivery
     * generations are marked dirty and must be locally recomputed before a hard global settlement
     * is opened.
     */
    public static void flushDeliveredTimeForBoundary(int reasonMask) {
        long runtimeToken = SchedulerBridge.beforeGlobalBoundary(reasonMask, true);
        try {
            MarketRegistry.resynchronizeRuntimeGenerations();
        } finally {
            SchedulerBridge.afterGlobalBoundary(runtimeToken, localGlobalRevision);
        }
    }

    static boolean settle(AoTDTradeManager manager, long expectedRevision,
            List<Shipment> shipments) {
        long token = SchedulerBridge.beforeGlobalBoundary(BOUNDARY_INTERNAL_TRADE, false);
        try {
            if (!manager.settleInternalTrade(expectedRevision, shipments)) return false;
            localGlobalRevision = nextPositive(localGlobalRevision);
            return true;
        } finally {
            SchedulerBridge.afterGlobalBoundary(token, localGlobalRevision);
        }
    }

    static long beginMonthEnd() {
        return SchedulerBridge.beforeGlobalBoundary(BOUNDARY_MONTH_END, false);
    }

    static void endMonthEnd(long token) {
        localGlobalRevision = nextPositive(localGlobalRevision);
        SchedulerBridge.afterGlobalBoundary(token, localGlobalRevision);
    }

    private static long nextPositive(long value) {
        long next = value + 1L;
        return next <= 0L ? 1L : next;
    }

}
