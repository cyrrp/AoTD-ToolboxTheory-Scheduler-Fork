package data.kaysaar.aotd.tot.scripts.economy;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.campaign.econ.contract.iter.MultiFrameTask;
import data.kaysaar.aotd.tot.compat.MarketRegistry;
import data.kaysaar.aotd.tot.compat.SchedulerBridge;
import data.kaysaar.aotd.tot.scripts.trade.manager.AoTDTradeManager;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Captures exact trade inputs after ImmigrationTask and publishes the complete changed set
 * atomically before the global internal-trade cut is opened.
 */
public final class AoTDPostImmigrationTradeSnapshotTask extends MultiFrameTask {
    private final ArrayList<MarketAPI> markets;
    private final ArrayList<AoTDTradeManager.PreparedSnapshot> prepared;
    private final transient MarketRegistry.TradeInputWatch changes = new MarketRegistry.TradeInputWatch();
    private final String context;
    private int marketIndex;
    private final transient AoTDRuntimeEpoch.Stamp epoch = AoTDRuntimeEpoch.captureBatch("post-immigration");
    private boolean done;

    public AoTDPostImmigrationTradeSnapshotTask(List<MarketAPI> markets, String context) {
        this.markets = new ArrayList<>(markets == null ? List.of() : markets);
        this.prepared = new ArrayList<>(this.markets.size());
        this.context = context == null ? "economy" : context;
    }

    @Override
    public void doNextBatch() {
        if (done) return;
        if (!AoTDRuntimeEpoch.isCurrent(epoch)) {
            done = true;
            if (changes != null) changes.close();
            return;
        }
        if (marketIndex < markets.size()) {
            prepared.add(capture(marketIndex++));
            return;
        }
        try {
            for (int index : changes.changedIndices()) prepared.set(index, capture(index));
            synchronized (MarketRegistry.class) {
                if (changes.isCurrent() && AoTDRuntimeEpoch.isCurrent(epoch)
                        && AoTDTradeManager.getInstance().commitPreparedSnapshots(prepared)) {
                    commitRegistryState();
                } else {
                    Global.getLogger(getClass()).warn("Could not publish the complete " + context + " trade snapshot");
                }
            }
        } finally {
            changes.close();
            done = true;
        }
    }

    private void commitRegistryState() {
        if (AoTDEconomySemanticBaseline.isEnabled()) {
            LinkedHashMap<String, MarketAPI> expected = new LinkedHashMap<>();
            for (MarketAPI market : markets) expected.put(market.getId(), market);
            MarketRegistry.InvariantReport audit = expected.size() == MarketRegistry.size()
                    ? MarketRegistry.auditInvariants(expected) : MarketRegistry.auditInvariants();
            if (audit.violations() != 0) Global.getLogger(getClass()).warn("Market registry violations: " + audit.violations());
        }
        for (int i = 0; i < prepared.size(); i++) {
            AoTDTradeManager.PreparedSnapshot snapshot = prepared.get(i);
            MarketAPI market = markets.get(i);
            if (snapshot.changed) {
                int dirtyMask = MarketRegistry.DIRTY_TRADE;
                int reason = snapshot.reasonMask;
                if ((reason
                                & (AoTDTradeManager.SnapshotRefreshResult.REASON_FACTION
                                        | AoTDTradeManager.SnapshotRefreshResult
                                                .REASON_ACCESSIBILITY
                                        | AoTDTradeManager.SnapshotRefreshResult
                                                .REASON_ELIGIBILITY))
                        != 0) {
                    dirtyMask |=
                            MarketRegistry.DIRTY_ACCESSIBILITY
                                    | MarketRegistry.DIRTY_GLOBAL_REVISION;
                }
                if ((reason & AoTDTradeManager.SnapshotRefreshResult.REASON_NET_PRODUCTION) != 0) {
                    dirtyMask |=
                            MarketRegistry.DIRTY_VALUE_STATE
                                    | MarketRegistry.DIRTY_PRICE
                                    | MarketRegistry.DIRTY_STOCKPILE
                                    | SchedulerBridge.DIRTY_DERIVED_ECONOMY;
                }
                MarketRegistry.markDirty(market, dirtyMask);
            }

            MarketRegistry.commitTrade(market, MarketRegistry.getMarketDirtyGeneration(market));
        }
    }

    @Override
    public boolean isDone() {
        return done;
    }

    @Override
    public String getLoggingIdentifier() {
        return "AoTD-Post-Immigration-Trade-Snapshot";
    }

    private AoTDTradeManager.PreparedSnapshot capture(int index) {
        MarketAPI market = markets.get(index);
        try {
            if (changes.observe(market.getId(), market, index) == 0) return null;
        } catch (RuntimeException unavailable) {
            Global.getLogger(getClass()).warn("Trade state unavailable at market index " + index, unavailable);
            return null;
        }
        AoTDTradeManager.PreparedSnapshot snapshot = AoTDTradeManager.getInstance().preparePostImmigrationSnapshot(market);
        if (snapshot.failed) {
            Global.getLogger(getClass()).warn("Trade snapshot unavailable for " + snapshot.marketId + ": " + snapshot.failure);
        }
        return snapshot;
    }
}
