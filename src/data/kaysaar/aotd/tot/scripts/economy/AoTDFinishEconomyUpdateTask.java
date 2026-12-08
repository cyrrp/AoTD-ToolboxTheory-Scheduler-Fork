package data.kaysaar.aotd.tot.scripts.economy;

import com.fs.starfarer.api.campaign.econ.MarketAPI;
import data.kaysaar.aotd.tot.scripts.trade.AoTDIsolationUtils;
import java.util.Map;
import com.fs.starfarer.api.campaign.econ.EconomyAPI;
import com.fs.starfarer.api.campaign.econ.EconomyAPI.EconomyUpdateListener;
import com.fs.starfarer.api.impl.campaign.ids.Factions;
import com.fs.starfarer.campaign.econ.Economy;
import com.fs.starfarer.campaign.econ.reach.FinishEconomyUpdateTask;
import data.kaysaar.aotd.tot.scripts.trade.manager.AoTDTradeManager;
import data.kaysaar.aotd.tot.scripts.trade.models.AoTDFactionTradeData;
import data.kaysaar.aotd.tot.scripts.trade.models.AoTDFactionTradeData.Shipment;
import java.util.ArrayList;
import java.util.List;

/** Match one faction at a time, then publish the whole settlement before invoking listeners. */
public class AoTDFinishEconomyUpdateTask extends FinishEconomyUpdateTask {
    private final Economy economy;
    private transient AoTDRuntimeEpoch.Stamp epoch;
    private transient List<AoTDFactionTradeData> factions;
    private transient List<Shipment> shipments;
    private long publication;
    private int index;
    private boolean done;

    public AoTDFinishEconomyUpdateTask(Economy economy) {
        super(economy);
        this.economy = economy;
        epoch = AoTDRuntimeEpoch.captureBatch("internal-trade");
    }

    public void doForPlayerOnly() {
        while (!done) doNextBatch();
    }

    private void openCut() {
        AoTDTradeManager manager = AoTDTradeManager.getInstance();
        publication = manager.getLocalPublicationRevision();
        factions = new ArrayList<>(manager.getAllFactionTradeData().values());
        shipments = new ArrayList<>();
        index = 0;
    }

    @Override
    public void doNextBatch() {
        if (done) return;
        if (!AoTDRuntimeEpoch.isCurrent(epoch)) {
            done = true;
            return;
        }
        AoTDTradeManager manager = AoTDTradeManager.getInstance();
        if (factions == null) openCut();
        if (publication != manager.getLocalPublicationRevision()) {
            // A synchronous step published new inputs between frames. Finish on the current
            // revision now so repeated UI activity cannot starve this scheduled settlement.
            openCut();
            while (index < factions.size()) factions.get(index++).planInternalTrade(shipments);
        } else if (index < factions.size()) {
            factions.get(index++).planInternalTrade(shipments);
            return;
        }
        if (!AoTDGlobalEconomyCoordinator.settle(manager, publication, shipments)) {
            openCut();
            return;
        }
        done = true;
        factions = null;
        shipments = null;
        refreshPlayerContractPredictionsOnMainThread();
        notifyEconomyListenersOnly(economy, "global-cut");
    }

    static void settleMonthEnd() {
        AoTDTradeManager manager = AoTDTradeManager.getInstance();
        long revision = manager.getLocalPublicationRevision();
        List<Shipment> shipments = new ArrayList<>();
        for (AoTDFactionTradeData faction : manager.getAllFactionTradeData().values()) {
            faction.planInternalTrade(shipments);
        }
        if (!manager.settleInternalTrade(revision, shipments)) {
            throw new IllegalStateException("Trade inputs changed during monthly settlement");
        }
    }

    private void refreshPlayerContractPredictionsOnMainThread() {
        Map<String, MarketAPI> markets = AoTDFactionTradeData.snapshotMarketsById();
        AoTDIsolationUtils.prepareMarkets(markets.values());
        AoTDIsolationUtils.computeLocalTrade(markets);
        AoTDIsolationUtils.updateAvailability(markets.values());
        AoTDFactionTradeData playerTrade =
                AoTDTradeManager.getInstance().getFactionTradeData(Factions.PLAYER);
        if (playerTrade != null) playerTrade.refreshContractPredictionsIfPlayerFaction();
    }

    /**
     * Publishes the vanilla Economy.nextStep listener boundary without opening a new global
     * internal-trade cut. UI-local refreshes use the last complete committed global cut and notify
     * listeners exactly once.
     */
    public static void notifyEconomyListenersOnly(Economy economy, String context) {
        if (economy == null) return;
        try (AoTDEconomySemanticBaseline.Scope ignored =
                AoTDEconomySemanticBaseline.begin(
                        "finish-economy.notify-listeners", null, context)) {
            List<EconomyAPI.EconomyUpdateListener> listeners =
                    new ArrayList<>(economy.getUpdateListeners());
            int notified = 0;
            for (EconomyUpdateListener listener : listeners) {
                if (listener == null) continue;
                if (listener.isEconomyListenerExpired()) {
                    economy.removeUpdateListener(listener);
                    continue;
                }
                listener.economyUpdated();
                notified++;
            }
            AoTDEconomySemanticBaseline.operation("listener.economyUpdated", notified);
        }
    }

    @Override
    public boolean isDone() {
        return done;
    }
}
