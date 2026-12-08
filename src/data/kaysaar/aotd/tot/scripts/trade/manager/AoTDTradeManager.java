package data.kaysaar.aotd.tot.scripts.trade.manager;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.econ.CommodityOnMarketAPI;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import data.kaysaar.aotd.tot.listeners.AoTDCoreUIListener;
import data.kaysaar.aotd.tot.misc.AoTDToolboxMisc;
import data.kaysaar.aotd.tot.scripts.commoditydata.AoTDCommodityOnMarket;
import data.kaysaar.aotd.tot.scripts.economy.AoTDEconomySemanticBaseline;
import data.kaysaar.aotd.tot.scripts.trade.models.AoTDFactionTradeData;
import data.kaysaar.aotd.tot.scripts.trade.models.AoTDMarketData;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

public class AoTDTradeManager {
    public static String memkey = "$aotd_trade_manager";
    public static boolean endOfMonth = false;
    LinkedHashMap<String, AoTDFactionTradeData> factionsTradeData = new LinkedHashMap<>();
    LinkedHashSet<String> possibleCommoditiesDemanded = new LinkedHashSet<>();

    /** Authoritative owner of each published market snapshot. */
    LinkedHashMap<String, String> marketFactionById = new LinkedHashMap<>();

    public static float multFromSellingExcess = 0.01f;

    private long localPublicationRevision;
    private Object readResolve() {
        if (factionsTradeData == null) factionsTradeData = new LinkedHashMap<>();
        if (possibleCommoditiesDemanded == null)
            possibleCommoditiesDemanded = new LinkedHashSet<>();
        if (marketFactionById == null) marketFactionById = new LinkedHashMap<>();

        if (marketFactionById.isEmpty()) {
            for (Map.Entry<String, AoTDFactionTradeData> faction : factionsTradeData.entrySet()) {
                for (String marketId : faction.getValue().getTradeData().keySet()) {
                    marketFactionById.put(marketId, faction.getKey());
                }
            }
        }
        return this;
    }

    public synchronized void recordPossibleCommodity(String commodityId) {
        if (commodityId != null) possibleCommoditiesDemanded.add(commodityId);
    }

    public synchronized LinkedHashSet<String> getPossibleCommoditiesDemandedOrSupplied() {
        return new LinkedHashSet<>(possibleCommoditiesDemanded);
    }

    public synchronized List<String> getPossibleCommoditiesDemandedOrSuppliedSorted(
            Comparator<String> comparator) {
        return possibleCommoditiesDemanded.stream().sorted(comparator).toList();
    }

    public static int getExportIncome(CommodityOnMarketAPI comOnMarket) {
        if (comOnMarket instanceof AoTDCommodityOnMarket commodity) {
            return AoTDCoreUIListener.isInCore
                    ? AoTDToolboxMisc.getExpectedMonthlyIncomeFromCommodity(commodity)
                    : AoTDToolboxMisc.getIncomeFromSelling(commodity);
        }
        return comOnMarket.getExportIncome();
    }

    public static AoTDTradeManager getInstance() {
        if (!Global.getSector().getPersistentData().containsKey(memkey)) {
            Global.getSector().getPersistentData().put(memkey, new AoTDTradeManager());
        }
        AoTDTradeManager manager =
                (AoTDTradeManager) Global.getSector().getPersistentData().get(memkey);

        return manager;
    }

    /**
     * Captures the exact post-immigration trade inputs without publishing them. A whole economy
     * iteration can therefore validate every market before any new trade snapshot becomes visible
     * to the global cut.
     */
    public PreparedSnapshot preparePostImmigrationSnapshot(MarketAPI market) {
        if (market == null) return PreparedSnapshot.failed(null, "null-market");
        String marketId = market.getId();
        String previousFaction;
        AoTDMarketData previous;
        long expectedRevision;
        synchronized (this) {
            previousFaction = marketFactionById.get(marketId);
            previous = findPublishedSnapshotLocked(previousFaction, marketId);
            expectedRevision = previous == null ? 0L : previous.publicationRevision;
        }
        AoTDMarketData candidate;
        String nextFaction;
        try (AoTDEconomySemanticBaseline.Scope ignored =
                AoTDEconomySemanticBaseline.begin(
                        "trade-manager.capture-post-immigration", market, "post-immigration")) {
            candidate = AoTDMarketData.capturePostImmigration(market, previous, previousFaction);
            nextFaction = market.getFactionId();
            if (marketId == null || nextFaction == null) {
                return PreparedSnapshot.failed(marketId, "missing-market-or-faction-id");
            }
            int reasonMask = 0;
            if (previous == null) {
                reasonMask |= SnapshotRefreshResult.REASON_INITIAL;
            } else {
                int modelChanges = candidate == previous ? 0 : candidate.changeMaskComparedTo(previous);
                if ((modelChanges & AoTDMarketData.CHANGE_ACCESSIBILITY) != 0) {
                    reasonMask |= SnapshotRefreshResult.REASON_ACCESSIBILITY;
                }
                if ((modelChanges & AoTDMarketData.CHANGE_ELIGIBILITY) != 0) {
                    reasonMask |= SnapshotRefreshResult.REASON_ELIGIBILITY;
                }
                if ((modelChanges & AoTDMarketData.CHANGE_NET_PRODUCTION) != 0) {
                    reasonMask |= SnapshotRefreshResult.REASON_NET_PRODUCTION;
                }
            }
            if (previousFaction != null && !previousFaction.equals(nextFaction)) {
                reasonMask |= SnapshotRefreshResult.REASON_FACTION;
            }

            boolean changed = candidate != previous;
            return PreparedSnapshot.ready(
                    marketId,
                    nextFaction,
                    previousFaction,
                    expectedRevision,
                    candidate,
                    changed,
                    reasonMask);
        } catch (RuntimeException failure) {
            return PreparedSnapshot.failed(marketId, failure.toString());
        }
    }

    /**
     * Atomically validates and publishes a complete post-immigration snapshot batch. No market is
     * published if any prepared baseline became stale.
     */
    public synchronized boolean commitPreparedSnapshots(List<PreparedSnapshot> prepared) {

        if (prepared == null) return false;
        for (PreparedSnapshot item : prepared) {
            if (item == null || item.failed || item.candidate == null) return false;
            String currentFaction = marketFactionById.get(item.marketId);
            AoTDMarketData current = findPublishedSnapshotLocked(currentFaction, item.marketId);
            long currentRevision = current == null ? 0L : current.publicationRevision;
            if (!sameNullable(currentFaction, item.expectedPreviousFaction)
                    || currentRevision != item.expectedPreviousRevision) {
                return false;
            }
        }
        for (PreparedSnapshot item : prepared) {
            if (!item.changed) continue;
            publishSnapshotLocked(item.nextFaction, item.candidate);
            item.committedPublicationRevision = item.candidate.publicationRevision;
        }
        return true;
    }

    /** Convenience compatibility wrapper for non-batched callers. */
    public SnapshotRefreshResult refreshMarketSnapshotIfChanged(MarketAPI market) {
        PreparedSnapshot prepared = preparePostImmigrationSnapshot(market);
        if (prepared.failed) {
            return SnapshotRefreshResult.failed(prepared.marketId, prepared.failure);
        }
        ArrayList<PreparedSnapshot> singleton = new ArrayList<>(1);
        singleton.add(prepared);
        if (!commitPreparedSnapshots(singleton)) {
            return SnapshotRefreshResult.failed(prepared.marketId, "stale-prepare-baseline");
        }
        if (!prepared.changed) {
            return SnapshotRefreshResult.unchanged(
                    prepared.marketId,
                    prepared.candidate.tradeFingerprint,
                    prepared.expectedPreviousRevision);
        }
        return SnapshotRefreshResult.published(
                prepared.marketId,
                prepared.reasonMask,
                false,
                prepared.candidate.tradeFingerprint,
                prepared.committedPublicationRevision);
    }

    private AoTDMarketData findPublishedSnapshotLocked(String factionId, String marketId) {
        if (factionId == null || marketId == null) return null;
        AoTDFactionTradeData data = factionsTradeData.get(factionId);
        return data == null ? null : data.getTradeData().get(marketId);
    }

    private static boolean sameNullable(String first, String second) {
        return first == null ? second == null : first.equals(second);
    }

    /** Builds on campaign thread and publishes immediately. */
    public void addMarket(MarketAPI market) {
        if (market == null) return;
        try (AoTDEconomySemanticBaseline.Scope ignored =
                AoTDEconomySemanticBaseline.begin(
                        "trade-manager.build-market-snapshot", market, "build")) {
            AoTDMarketData snapshot = new AoTDMarketData(market);
            synchronized (this) {

                publishSnapshotLocked(market.getFactionId(), snapshot);
            }
            AoTDEconomySemanticBaseline.captureTradeSnapshot(
                    "trade-manager.build-market-snapshot", market);
        }
    }

    private void publishSnapshotLocked(String factionId, AoTDMarketData snapshot) {
        if (snapshot == null || snapshot.marketId == null || factionId == null) return;
        String previousFaction = marketFactionById.put(snapshot.marketId, factionId);
        if (previousFaction != null && !previousFaction.equals(factionId)) {
            AoTDFactionTradeData previous = factionsTradeData.get(previousFaction);
            if (previous != null) previous.removeMarketSnapshot(snapshot.marketId);
        }
        AoTDFactionTradeData factionData =
                factionsTradeData.computeIfAbsent(factionId, AoTDFactionTradeData::new);
        localPublicationRevision = nextPositive(localPublicationRevision);
        snapshot.publicationRevision = localPublicationRevision;
        factionData.putMarketSnapshot(snapshot);
    }

    /** Removes the published snapshot immediately. */
    public synchronized void removeMarket(MarketAPI market) {
        if (market == null) return;

        String marketId = market.getId();
        removePublishedLocked(marketId);
    }

    private void removePublishedLocked(String marketId) {
        String factionId = marketFactionById.remove(marketId);
        if (factionId != null) {
            AoTDFactionTradeData data = factionsTradeData.get(factionId);
            if (data != null) data.removeMarketSnapshot(marketId);
            localPublicationRevision = nextPositive(localPublicationRevision);
            return;
        }
        // Restricted save-upgrade repair path.
        for (AoTDFactionTradeData data : factionsTradeData.values()) {
            if (data.removeMarketSnapshot(marketId)) {
                localPublicationRevision = nextPositive(localPublicationRevision);
                break;
            }
        }
    }

    /** Complete the campaign-thread settlement in one non-yielding, callback-free publication. */
    public synchronized boolean settleInternalTrade(long expectedRevision,
            List<AoTDFactionTradeData.Shipment> shipments) {
        if (expectedRevision != localPublicationRevision) return false;
        for (AoTDFactionTradeData faction : factionsTradeData.values()) {
            for (AoTDMarketData market : faction.getTradeData().values()) market.resetInternalResults();
        }
        for (AoTDFactionTradeData.Shipment shipment : shipments) shipment.apply();
        return true;
    }

    public synchronized long getLocalPublicationRevision() {
        return localPublicationRevision;
    }

    public synchronized AoTDFactionTradeData getPlayerManager() {
        return factionsTradeData.get(Global.getSector().getPlayerFaction().getId());
    }

    public synchronized AoTDFactionTradeData getFactionTradeData(String factionId) {
        return factionsTradeData.computeIfAbsent(factionId, AoTDFactionTradeData::new);
    }

    public synchronized AoTDMarketData getMarketData(MarketAPI market) {
        if (market == null) return null;
        AoTDFactionTradeData data = factionsTradeData.get(market.getFactionId());
        return data == null ? null : data.getTradeData().get(market.getId());
    }

    /** Campaign-thread read view; callers must not mutate while a cut is open. */
    public synchronized LinkedHashMap<String, AoTDFactionTradeData> getAllFactionTradeData() {
        return factionsTradeData;
    }

    private static long nextPositive(long value) {
        long next = value + 1L;
        return next <= 0L ? 1L : next;
    }

    public static final class PreparedSnapshot {
        public final String marketId;
        public final String nextFaction;
        public final boolean changed;
        public final boolean failed;
        public final int reasonMask;
        public final long fingerprint;
        public final String failure;
        private final String expectedPreviousFaction;
        private final long expectedPreviousRevision;
        private final AoTDMarketData candidate;
        private long committedPublicationRevision;

        private PreparedSnapshot(
                String marketId,
                String nextFaction,
                String expectedPreviousFaction,
                long expectedPreviousRevision,
                AoTDMarketData candidate,
                boolean changed,
                boolean failed,
                int reasonMask,
                String failure) {
            this.marketId = marketId;
            this.nextFaction = nextFaction;
            this.expectedPreviousFaction = expectedPreviousFaction;
            this.expectedPreviousRevision = expectedPreviousRevision;
            this.candidate = candidate;
            this.changed = changed;
            this.failed = failed;
            this.reasonMask = reasonMask;
            this.fingerprint = candidate == null ? 0L : candidate.tradeFingerprint;
            this.failure = failure;
        }

        private static PreparedSnapshot ready(
                String marketId,
                String nextFaction,
                String expectedPreviousFaction,
                long expectedPreviousRevision,
                AoTDMarketData candidate,
                boolean changed,
                int reasonMask) {
            return new PreparedSnapshot(
                    marketId,
                    nextFaction,
                    expectedPreviousFaction,
                    expectedPreviousRevision,
                    candidate,
                    changed,
                    false,
                    reasonMask,
                    null);
        }

        private static PreparedSnapshot failed(String marketId, String failure) {
            return new PreparedSnapshot(marketId, null, null, 0L, null, false, true, 0, failure);
        }

        public long getPublicationRevisionAfterCommit() {
            return changed ? committedPublicationRevision : expectedPreviousRevision;
        }
    }

    public static final class SnapshotRefreshResult {
        public static final int REASON_INITIAL = 1;
        public static final int REASON_FACTION = 1 << 1;
        public static final int REASON_ACCESSIBILITY = 1 << 2;
        public static final int REASON_ELIGIBILITY = 1 << 3;
        public static final int REASON_NET_PRODUCTION = 1 << 4;

        public final String marketId;
        public final boolean published;
        public final boolean deferred;
        public final boolean failed;
        public final int reasonMask;
        public final long fingerprint;
        public final long publicationRevision;
        public final String failure;

        private SnapshotRefreshResult(
                String marketId,
                boolean published,
                boolean deferred,
                boolean failed,
                int reasonMask,
                long fingerprint,
                long publicationRevision,
                String failure) {
            this.marketId = marketId;
            this.published = published;
            this.deferred = deferred;
            this.failed = failed;
            this.reasonMask = reasonMask;
            this.fingerprint = fingerprint;
            this.publicationRevision = publicationRevision;
            this.failure = failure;
        }

        private static SnapshotRefreshResult published(
                String marketId,
                int reasonMask,
                boolean deferred,
                long fingerprint,
                long publicationRevision) {
            return new SnapshotRefreshResult(
                    marketId,
                    true,
                    deferred,
                    false,
                    reasonMask,
                    fingerprint,
                    publicationRevision,
                    null);
        }

        private static SnapshotRefreshResult unchanged(
                String marketId, long fingerprint, long publicationRevision) {
            return new SnapshotRefreshResult(
                    marketId, false, false, false, 0, fingerprint, publicationRevision, null);
        }

        private static SnapshotRefreshResult failed(String marketId, String failure) {
            return new SnapshotRefreshResult(marketId, false, false, true, 0, 0L, 0L, failure);
        }
    }

}
