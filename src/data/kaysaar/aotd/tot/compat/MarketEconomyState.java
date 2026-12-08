package data.kaysaar.aotd.tot.compat;

import com.fs.starfarer.api.campaign.econ.MarketAPI;
import data.kaysaar.aotd.tot.scripts.trade.AoTDIsolationUtils;
import java.util.Objects;

/** The bridge cursors deduplicate external events. Only generation versions local work. */
final class MarketEconomyState {
    final String id;
    final Object market;
    int dirtyMask;
    long generation;
    long tradeInputRevision;
    long registrationGeneration;
    long delivered;
    long sequence;
    long structure;

    private boolean sampledTradeState;
    private String faction;
    private boolean owned, port, isolated;
    private int accessibility;

    boolean sampleTradeState() {
        if (!(market instanceof MarketAPI live)) return false;
        String nextFaction = live.getFactionId();
        boolean nextOwned = live.isPlayerOwned();
        boolean nextPort = live.hasSpaceport();
        boolean nextIsolated = AoTDIsolationUtils.isIsolated(live);
        int nextAccessibility = Float.floatToIntBits(live.getAccessibilityMod().computeEffective(0f));
        boolean changed = sampledTradeState && (!Objects.equals(nextFaction, faction)
                || nextOwned != owned || nextPort != port || nextIsolated != isolated
                || nextAccessibility != accessibility);
        faction = nextFaction;
        owned = nextOwned;
        port = nextPort;
        isolated = nextIsolated;
        accessibility = nextAccessibility;
        sampledTradeState = true;
        return changed;
    }

    boolean deliveredTradeStateChanged() {
        return sampledTradeState && sampleTradeState();
    }

    MarketEconomyState(String id, Object market) {
        this.id = id;
        this.market = market;
        delivered = SchedulerBridge.getDeliveredMarketGeneration(market);
        structure = SchedulerBridge.getMarketStructuralGeneration(market);
    }
}
