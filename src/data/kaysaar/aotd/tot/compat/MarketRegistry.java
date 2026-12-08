package data.kaysaar.aotd.tot.compat;

import data.kaysaar.aotd.tot.misc.AoTDPreviewMarket;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.List;
import java.util.TreeSet;
import java.util.WeakHashMap;

/** Campaign market identities and the local outputs that must be refreshed. */
public final class MarketRegistry {
    public static final int DIRTY_TIME_DELIVERED = 1 << 4;
    public static final int DIRTY_VALUE_STATE = 1 << 5;
    public static final int DIRTY_PRICE = 1 << 6;
    public static final int DIRTY_STOCKPILE = 1 << 7;
    public static final int DIRTY_ACCESSIBILITY = 1 << 8;
    public static final int DIRTY_TRADE = 1 << 9;
    public static final int DIRTY_GLOBAL_REVISION = 1 << 10;
    public static final int DIRTY_INITIAL_REGISTRATION = 1 << 11;

    /** Bits fully satisfied by the local price/stockpile commit. */
    public static final int PRICE_WORK_MASK = DIRTY_PRICE | DIRTY_STOCKPILE;

    private static final int MATERIALIZED = SchedulerBridge.DIRTY_STRUCTURE
            | SchedulerBridge.DIRTY_INDUSTRIES | SchedulerBridge.DIRTY_CONDITIONS
            | DIRTY_VALUE_STATE | DIRTY_INITIAL_REGISTRATION;
    private static final int TRADE = SchedulerBridge.DIRTY_DERIVED_ECONOMY
            | DIRTY_ACCESSIBILITY | DIRTY_TRADE | DIRTY_GLOBAL_REVISION;

    public enum RegistryLifecycle { EMPTY, READY }

    private static Map<String, MarketEconomyState> marketsById = new HashMap<>();
    private static Map<Object, MarketEconomyState> byIdentity = new IdentityHashMap<>();
    private static long registryGeneration;
    private static long dirtyGeneration;
    private static long commodityDataRevision;
    // A scheduled global capture and a nested synchronous UI capture have independent cursors.
    private static final Map<TradeInputWatch, Boolean> tradeWatches = new WeakHashMap<>();
    private static long unknownDelivery;
    private static long unknownMutation;

    private MarketRegistry() {}

    public static synchronized void clear() {
        invalidateCapturedIdentities();
        marketsById.clear();
        byIdentity.clear();
        registryGeneration++;
        unknownDelivery = unknownMutation = 0;
    }

    private static boolean eligible(String id, Object market) {
        return id != null && !id.isEmpty() && market != null && !AoTDPreviewMarket.isPreview(market);
    }

    // Build both indexes before publishing either. A failed rebuild leaves live identities intact.
    public static synchronized int replaceAllMarkets(Map<String, ?> markets) {
        Map<String, MarketEconomyState> next = new HashMap<>();
        Map<Object, MarketEconomyState> identities = new IdentityHashMap<>();
        if (markets == null) markets = Map.of();
        for (Map.Entry<String, ?> entry : markets.entrySet()) {
            String id = entry.getKey();
            Object market = entry.getValue();
            if (!eligible(id, market)) continue;
            MarketEconomyState state = new MarketEconomyState(id, market);
            if (identities.put(market, state) != null)
                throw new IllegalArgumentException("Duplicate market identity: " + id);
            next.put(id, state);
        }
        invalidateCapturedIdentities();
        for (MarketEconomyState state : next.values()) dirty(state, DIRTY_INITIAL_REGISTRATION);
        marketsById = next;
        byIdentity = identities;
        registryGeneration++;
        return next.size();
    }

    public static synchronized void registerMarket(String id, Object market) {
        if (!eligible(id, market)) return;
        MarketEconomyState old = marketsById.get(id);
        if (old != null && old.market == market) return;
        MarketEconomyState state = new MarketEconomyState(id, market);
        if (old != null) {
            notifyTradeWatches(old, 0);
            byIdentity.remove(old.market);
        }
        MarketEconomyState renamed = byIdentity.put(market, state);
        if (renamed != null) {
            notifyTradeWatches(renamed, 0);
            marketsById.remove(renamed.id);
        }
        marketsById.put(id, state);
        dirty(state, DIRTY_INITIAL_REGISTRATION);
        registryGeneration++;
    }

    public static synchronized void unregisterMarket(String id, Object market) {
        MarketEconomyState state = id == null || id.isEmpty() ? byIdentity.get(market) : marketsById.get(id);
        if (state == null || (market != null && state.market != market)) return;
        notifyTradeWatches(state, 0);
        marketsById.remove(state.id);
        byIdentity.remove(state.market);
        registryGeneration++;
    }

    public static synchronized Object lookupMarket(String id) {
        MarketEconomyState state = marketsById.get(id);
        return state == null ? null : state.market;
    }

    public static synchronized RegistryLifecycle getRegistryLifecycle() {
        return marketsById.isEmpty() ? RegistryLifecycle.EMPTY : RegistryLifecycle.READY;
    }

    private static void dirty(MarketEconomyState state, int mask) {
        if (mask == 0) return;
        // Materialization, pricing and trade each clear only their own bits.
        if ((mask & MATERIALIZED) != 0) mask |= PRICE_WORK_MASK | DIRTY_TRADE;
        state.generation = ++dirtyGeneration;
        if (state.registrationGeneration == 0) state.registrationGeneration = state.generation;
        if ((mask & (MATERIALIZED | TRADE)) != 0) {
            state.tradeInputRevision = state.generation;
            notifyTradeWatches(state, state.tradeInputRevision);
        }
        if ((mask & DIRTY_TIME_DELIVERED) != 0) mask |= PRICE_WORK_MASK;
        state.dirtyMask |= mask;
    }

    public static synchronized void markDirty(Object market, int mask) {
        MarketEconomyState state = byIdentity.get(market);
        if (state != null) dirty(state, mask);
    }

    private static int deliveredMask(MarketEconomyState state) {
        try {
            return DIRTY_TIME_DELIVERED | (state.deliveredTradeStateChanged() ? DIRTY_ACCESSIBILITY : 0);
        } catch (RuntimeException unavailable) {
            // A partially restored market cannot certify an earlier capture. Retry it at publication.
            return DIRTY_TIME_DELIVERED | DIRTY_ACCESSIBILITY;
        }
    }

    public static synchronized void onMarketTimeDelivered(
            Object market, long generation, long sequence, float amount) {
        MarketEconomyState state = byIdentity.get(market);
        if (state == null) {
            unknownDelivery++;
            return;
        }
        if (generation <= state.delivered && sequence <= state.sequence) return;
        state.delivered = generation <= 0 ? state.delivered + 1 : Math.max(state.delivered, generation);
        state.sequence = Math.max(state.sequence, sequence);
        dirty(state, deliveredMask(state));
    }

    public static synchronized void onMarketMutationCommitted(
            Object market, int mask, long sourceGeneration, long structureGeneration) {
        MarketEconomyState state = byIdentity.get(market);
        if (state == null) {
            unknownMutation++;
            return;
        }
        if (structureGeneration > state.structure) {
            state.structure = structureGeneration;
            mask |= SchedulerBridge.DIRTY_STRUCTURE;
        }
        else if (structureGeneration <= 0 && (mask & SchedulerBridge.DIRTY_STRUCTURE) != 0) state.structure++;
        dirty(state, mask);
    }

    public static synchronized int resynchronizeRuntimeGenerations() {
        int repaired = 0;
        for (MarketEconomyState state : byIdentity.values()) {
            long delivered = SchedulerBridge.getDeliveredMarketGeneration(state.market);
            long structure = SchedulerBridge.getMarketStructuralGeneration(state.market);
            int mask = 0;
            if (delivered > state.delivered) {
                state.delivered = delivered;
                mask |= deliveredMask(state);
            }
            if (structure > state.structure) {
                state.structure = structure;
                mask |= SchedulerBridge.DIRTY_STRUCTURE;
            }
            if (mask != 0) {
                dirty(state, mask);
                repaired++;
            }
        }
        return repaired;
    }

    private static synchronized boolean needs(Object market, int mask) {
        MarketEconomyState state = byIdentity.get(market);
        return state == null || (state.dirtyMask & mask) != 0;
    }

    public static boolean needsDerivedRefresh(Object market) {
        return needs(market, -1);
    }

    public static boolean needsMaterializedReconciliation(Object market) {
        return needs(market, MATERIALIZED);
    }

    public static boolean needsPriceRefresh(Object market) {
        return needs(market, PRICE_WORK_MASK);
    }

    public static synchronized void commitMaterializedState(Object market, long generation) {
        complete(market, MATERIALIZED, generation);
    }

    public static synchronized void commitPrice(Object market, long generation) {
        complete(market, PRICE_WORK_MASK | DIRTY_TIME_DELIVERED, generation);
    }

    public static synchronized void commitTrade(Object market, long generation) {
        complete(market, TRADE, generation);
    }

    private static void complete(Object market, int mask, long generation) {
        MarketEconomyState state = byIdentity.get(market);
        if (state != null && state.generation == generation) state.dirtyMask &= ~mask;
    }

    public static synchronized long getMarketDirtyGeneration(Object market) {
        MarketEconomyState state = byIdentity.get(market);
        return state == null ? 0 : state.generation;
    }

    public static synchronized long getMarketRegistrationGeneration(Object market) {
        MarketEconomyState state = byIdentity.get(market);
        return state == null ? 0 : state.registrationGeneration;
    }

    public static synchronized long getTradeInputRevision(Object market) {
        MarketEconomyState state = byIdentity.get(market);
        return state == null ? 0 : state.tradeInputRevision;
    }

    // A completed supply publication must not invalidate its enclosing price/materialization ticket.
    public static synchronized void publishedAmountsChanged(Object market) {
        MarketEconomyState state = byIdentity.get(market);
        if (state == null) return;
        state.tradeInputRevision = ++dirtyGeneration;
        state.dirtyMask |= DIRTY_TRADE;
        notifyTradeWatches(state, state.tradeInputRevision);
    }

    public static synchronized long getMarketUiRevision(Object market) {
        MarketEconomyState state = byIdentity.get(market);
        return state == null ? 0 : Math.max(state.generation, state.tradeInputRevision);
    }

    public static synchronized void commodityDataCommitted() { commodityDataRevision++; }
    public static synchronized long getCommodityDataRevision() { return commodityDataRevision; }

    private static void notifyTradeWatches(MarketEconomyState state, long revision) {
        for (TradeInputWatch watch : tradeWatches.keySet()) {
            TradeInputWatch.Capture capture = watch.captured.get(state.market);
            if (capture != null && capture.revision != revision) watch.changed.add(capture.index);
        }
    }

    private static void invalidateCapturedIdentities() {
        for (TradeInputWatch watch : tradeWatches.keySet()) {
            for (var capture : watch.captured.values()) watch.changed.add(capture.index);
        }
    }

    public static final class TradeInputWatch implements AutoCloseable {
        private record Capture(int index, long revision) {}
        private final Map<Object, Capture> captured = new IdentityHashMap<>();
        private final TreeSet<Integer> changed = new TreeSet<>();

        public long observe(String id, Object market, int index) {
            synchronized (MarketRegistry.class) {
                MarketEconomyState state = marketsById.get(id);
                if (state == null || state.market != market) return 0;
                if (state.sampleTradeState()) dirty(state, DIRTY_ACCESSIBILITY);
                if (captured.isEmpty()) tradeWatches.put(this, true);
                captured.put(market, new Capture(index, state.tradeInputRevision));
                changed.remove(index);
                return state.tradeInputRevision;
            }
        }

        public List<Integer> changedIndices() {
            synchronized (MarketRegistry.class) {
                return List.copyOf(changed);
            }
        }

        public boolean isCurrent() {
            synchronized (MarketRegistry.class) {
                return changed.isEmpty();
            }
        }

        @Override public void close() {
            synchronized (MarketRegistry.class) {
                tradeWatches.remove(this);
                captured.clear();
                changed.clear();
            }
        }
    }

    public static synchronized long getRegistryGeneration() { return registryGeneration; }
    public static synchronized long getDirtyGeneration() { return dirtyGeneration; }
    public static synchronized int size() { return marketsById.size(); }

    /** Number of distinct dirty markets, exposed to the bridge diagnostics. */
    public static synchronized int queuedCount() {
        int dirty = 0;
        for (MarketEconomyState state : byIdentity.values()) if (state.dirtyMask != 0) dirty++;
        return dirty;
    }

    public static synchronized String statusSummary() {
        return "markets=" + size() + ", dirty=" + queuedCount() + ", unknownDelivery=" + unknownDelivery
                + ", unknownMutation=" + unknownMutation;
    }

    public record InvariantReport(int violations) {}

    public static synchronized InvariantReport auditInvariants() {
        int errors = Math.abs(byIdentity.size() - marketsById.size());
        for (MarketEconomyState state : marketsById.values()) {
            if (byIdentity.get(state.market) != state || marketsById.get(state.id) != state) errors++;
        }
        return new InvariantReport(errors);
    }

    public static synchronized InvariantReport auditInvariants(Map<String, ?> expected) {
        int errors = auditInvariants().violations() + Math.abs(expected.size() - size());
        for (Map.Entry<String, ?> entry : expected.entrySet()) {
            if (lookupMarket(entry.getKey()) != entry.getValue()) errors++;
        }
        return new InvariantReport(errors);
    }
}
