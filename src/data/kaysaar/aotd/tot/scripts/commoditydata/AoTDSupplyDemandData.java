package data.kaysaar.aotd.tot.scripts.commoditydata;

import data.kaysaar.aotd.tot.compat.MarketRegistry;
import com.fs.starfarer.api.campaign.econ.CommodityOnMarketAPI;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.campaign.econ.MutableCommodityQuantity;
import com.fs.starfarer.api.combat.MutableStat;
import data.kaysaar.aotd.tot.industries.AoTDBaseIndustry;
import data.kaysaar.aotd.tot.plugins.AoTDBaseDemSupCalc;
import data.kaysaar.aotd.tot.plugins.ReflectionUtilis;
import com.fs.starfarer.api.impl.campaign.econ.impl.BaseIndustry;
import data.kaysaar.aotd.tot.plugins.AoTDCommodityEconSpec;
import data.kaysaar.aotd.tot.plugins.AoTDCommodityEconSpecManager;
import data.kaysaar.aotd.tot.plugins.AoTDExponentialSupDemCalc;
import data.kaysaar.aotd.tot.scripts.economy.AoTDIndustryData;
import data.kaysaar.aotd.tot.scripts.trade.manager.AoTDTradeManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class AoTDSupplyDemandData {
    public transient LinkedHashMap<String, MutableStat> demandUnitsFromIndustries = new LinkedHashMap<>();
    public transient LinkedHashMap<String, MutableStat> supplyUnitsFromIndustries = new LinkedHashMap<>();
    public String commodityID;

    public transient AoTDCommodityEconSpec ecSpec;
    public int supply, demand, available;
    private static final Object PUBLICATION_LOCK = new Object();
    private transient volatile long revision;
    private transient int batchDemandExceptPending;
    private transient LinkedHashMap<String,Float> filledRawDemandFromIndustries;
    private transient boolean industryAllocation;

    private Object readResolve() {
        discardDerivedIndustrySnapshot();
        return this;
    }

    /** Retain the last complete totals, but release stats owned by pre-restore industries. */
    public void discardDerivedIndustrySnapshot() {
        synchronized (PUBLICATION_LOCK) {
            revision++;
            demandUnitsFromIndustries = new LinkedHashMap<>();
            supplyUnitsFromIndustries = new LinkedHashMap<>();
            batchDemandExceptPending = 0;
            industryAllocation = false;
            filledRawDemandFromIndustries = null;
        }
    }

    public void clearIndustryAllocation() {
        if(filledRawDemandFromIndustries == null)filledRawDemandFromIndustries = new LinkedHashMap<>();
        else filledRawDemandFromIndustries.clear();
        industryAllocation = true;
    }

    public boolean hasIndustryAllocation() {
        return industryAllocation;
    }

    public int getRawFilledDemandFromIndustry(Industry industry) {
        if(AoTDIndustryData.getInstance(industry.getMarket()).isPending(industry.getId()))return 0;
        if(filledRawDemandFromIndustries == null)return 0;
        return Math.min(getRawDemandFromIndustry(industry),(int)Math.floor(filledRawDemandFromIndustries.getOrDefault(industry.getId(),0f)));
    }

    public int getRawDeficitFromIndustry(Industry industry) {
        if(AoTDIndustryData.getInstance(industry.getMarket()).isPending(industry.getId()))return 0;
        return Math.max(0,getRawDemandFromIndustry(industry) - getRawFilledDemandFromIndustry(industry));
    }

    public AoTDAdditionalProdData additionalProduction = new AoTDAdditionalProdData(0f);
    public AoTDAdditionalProdData additionalDemand = new AoTDAdditionalProdData(0f);

    public AoTDSupplyDemandData(String commodityID) {
        this.commodityID = commodityID;
    }

    public AoTDCommodityEconSpec getEconSpec() {
        if (ecSpec == null) {
            ecSpec = AoTDCommodityEconSpecManager.getEconSpec(commodityID);
        }
        return ecSpec;
    }

    public int getExport(CommodityOnMarketAPI commodity) {
        return getTotalRawUnitsFromSupply() - getTotalRawUnitsFromDemand();
    }

    public int getImportsExcludingDeficits() {
        return -getExportExcludingDeficit();
    }

    public int getExportExcludingDeficit() {
        return getTotalRawUnitsFromSupply() - getTotalRawUnitsFromDemand();
    }

    public boolean doesHaveSupplyOrDemand() {
        int sup = getTotalRawUnitsFromSupply();
        int dem = getTotalRawUnitsFromDemand();
        return dem != 0 || sup != 0;
    }

    private static final ThreadLocal<MarketUpdateScope> ACTIVE_UPDATE = new ThreadLocal<>();

    public static MarketUpdateScope beginMarketUpdateBatch() {
        MarketUpdateScope scope = new MarketUpdateScope(ACTIVE_UPDATE.get());
        ACTIVE_UPDATE.set(scope);
        return scope;
    }

    public static final class MarketUpdateScope implements AutoCloseable {
        private final MarketUpdateScope previous;
        private final Map<MarketAPI, Set<AoTDSupplyDemandData>> refreshed = new IdentityHashMap<>();
        private boolean building;
        private MarketAPI fullyPublishedMarket;

        private MarketUpdateScope(MarketUpdateScope previous) {
            this.previous = previous;
        }

        private RefreshStatus refresh(MarketAPI market, AoTDSupplyDemandData data) {
            if (market == fullyPublishedMarket && refreshed.get(market).contains(data)) return RefreshStatus.READY;
            if (building || !AoTDCommodityEconSpecManager.getListeners().isEmpty()) return null;

            Set<AoTDSupplyDemandData> values = refreshed.get(market);
            if (values == null) {
                building = true;
                try {
                    values = refreshMarket(market, false);
                    if (values == null) return RefreshStatus.NOT_READY;
                    refreshed.put(market, values);
                } finally {
                    building = false;
                }
            }

            return values.contains(data) ? RefreshStatus.READY : null;
        }

        private boolean hasSnapshot(MarketAPI market, AoTDSupplyDemandData data) {
            Set<AoTDSupplyDemandData> values = refreshed.get(market);
            return AoTDCommodityEconSpecManager.getListeners().isEmpty()
                    && values != null
                    && values.contains(data);
        }

        @Override
        public void close() {
            if (previous == null) ACTIVE_UPDATE.remove();
            else ACTIVE_UPDATE.set(previous);
        }
    }

    public static void updateSupplyDemandDataAcrossMarket(MarketAPI market) {
        tryUpdateSupplyDemandDataAcrossMarket(market);
    }

    public static RefreshStatus tryUpdateSupplyDemandDataAcrossMarket(MarketAPI market) {
        return publishMarketSupplyDemand(market) < 0 ? RefreshStatus.NOT_READY : RefreshStatus.READY;
    }

    /** Number of commodity revisions published atomically, or -1 during industry restore. */
    public static int publishMarketSupplyDemand(MarketAPI market) {
        MarketUpdateScope scope = ACTIVE_UPDATE.get();
        if (scope != null) {
            scope.refreshed.remove(market);
            scope.fullyPublishedMarket = null;
        }
        Set<AoTDSupplyDemandData> published = refreshMarket(market, true);
        if (published == null) return -1;
        if (scope != null) {
            scope.refreshed.put(market, published);
            scope.fullyPublishedMarket = market;
        }
        return published.size();
    }

    public enum RefreshStatus { READY, NOT_READY }

    /** Private next revision until the market pass commits all its prepared commodities. */
    public static final class PreparedRefresh {
        private final AoTDSupplyDemandData owner;
        public final RefreshStatus status;
        private final Map<String, Industry> industries;
        private final LinkedHashMap<String, MutableStat> supplies = new LinkedHashMap<>();
        private final LinkedHashMap<String, MutableStat> demands = new LinkedHashMap<>();
        private int supply, demand, nonPendingDemand;
        private boolean hasIndustryState;
        private int netProduction;
        private boolean tradeCandidate;
        private final long previousRevision;

        private PreparedRefresh(AoTDSupplyDemandData owner, Map<String, Industry> industries, RefreshStatus status) {
            this.owner = owner;
            previousRevision = owner.revision;
            this.industries = industries;
            this.status = status;
        }

        private void calculate(AoTDIndustryData industryData, AoTDBaseDemSupCalc sparseCalculator) {
            hasIndustryState = industryData != null;
            for (Map.Entry<String, MutableStat> entry : supplies.entrySet()) {
                supply += AoTDIndustryAmounts.getProduction(industries.get(entry.getKey()), owner.commodityID,
                        entry.getValue(), sparseCalculator != null ? sparseCalculator : owner.getEconSpec().getCalculationScript(), null);
            }
            for (Map.Entry<String, MutableStat> entry : demands.entrySet()) {
                int units = AoTDIndustryAmounts.getDemand(industries.get(entry.getKey()), owner.commodityID,
                        entry.getValue(), sparseCalculator != null ? sparseCalculator : owner.getEconSpec().getCalculationScript(), null);
                demand += units;
                if (industryData != null && !industryData.isPending(entry.getKey())) nonPendingDemand += units;
            }
            int totalSupply = owner.collectedSupply != null ? owner.collectedSupply
                    : supply + owner.getTotalRawAdditionalProduction(null);
            int totalDemand = demand + owner.getTotalRawAdditionalDemand(null);
            netProduction = totalSupply - totalDemand;
            tradeCandidate = totalSupply != 0 || totalDemand != 0;
        }
    }

    public boolean commitPreparedRefresh(PreparedRefresh prepared) {
        if (prepared.owner != this) throw new IllegalArgumentException("Wrong supply/demand owner");
        synchronized (PUBLICATION_LOCK) {
            if (prepared.status != RefreshStatus.READY || prepared.previousRevision != revision) return false;
            publish(prepared);
            return true;
        }
    }

    private void publish(PreparedRefresh prepared) {
        supplyUnitsFromIndustries = prepared.supplies;
        demandUnitsFromIndustries = prepared.demands;
        supply = prepared.supply;
        demand = prepared.demand;
        if (prepared.hasIndustryState) batchDemandExceptPending = prepared.nonPendingDemand;
        revision++;
    }

    private static void finishPreparedRefresh(PreparedRefresh prepared) {
        if (prepared.tradeCandidate) {
            AoTDTradeManager.getInstance().recordPossibleCommodity(prepared.owner.commodityID);
        }
    }

    private static AoTDSupplyDemandData dataWithoutRefresh(AoTDCommodityOnMarket commodity) {
        return commodity.getAoTDAvailableStat().getSupplyDemandData(commodity, false);
    }

    private static boolean supportsSparseUpdate(AoTDBaseDemSupCalc calculator) {
        return AoTDCommodityEconSpecManager.getListeners().isEmpty()
                && (calculator.getClass() == AoTDBaseDemSupCalc.class
                || calculator.getClass() == AoTDExponentialSupDemCalc.class);
    }

    private static void addCommodity(CommodityOnMarketAPI commodity,
                                     Map<String, PreparedRefresh> inputs,
                                     List<AoTDSupplyDemandData> fallback,
                                     boolean includeFallback, Map<String, Industry> industries) {
        if (!(commodity instanceof AoTDCommodityOnMarket aotd)) return;

        AoTDSupplyDemandData existing = aotd.getAoTDAvailableStat().getSupplyDemandDataIfInitialized();
        AoTDCommodityEconSpec spec = existing == null
                ? AoTDCommodityEconSpecManager.getEconSpec(commodity.getId())
                : existing.getEconSpec();

        AoTDBaseDemSupCalc calculator = spec.getCalculationScript();

        if (supportsSparseUpdate(calculator)) {
            inputs.put(commodity.getId(), new PreparedRefresh(dataWithoutRefresh(aotd), industries, RefreshStatus.READY));
        } else if (includeFallback) {
            fallback.add(dataWithoutRefresh(aotd));
        }
    }

    private static Set<AoTDSupplyDemandData> refreshMarket(MarketAPI market, boolean includeFallback) {
        if (!includeFallback && !AoTDCommodityEconSpecManager.getListeners().isEmpty()) {
            return Collections.emptySet();
        }

        long dirtyGeneration = MarketRegistry.getMarketDirtyGeneration(market);
        Map<String, PreparedRefresh> inputs = new LinkedHashMap<>();
        List<AoTDSupplyDemandData> fallback = new ArrayList<>();
        Set<String> known = new LinkedHashSet<>();

        Map<String, Industry> firstIndustry = new LinkedHashMap<>();
        for (CommodityOnMarketAPI commodity : new ArrayList<>(market.getAllCommodities())) {
            known.add(commodity.getId());
            addCommodity(commodity, inputs, fallback, includeFallback, firstIndustry);
        }

        AoTDIndustryData industryData = AoTDIndustryData.getInstance(market);

        for (Industry industry : market.getIndustries()) {
            firstIndustry.putIfAbsent(industry.getId(), industry);
            // Core restores the backing industry maps one industry at a time.
            Collection<MutableCommodityQuantity> supplyEntries;
            Collection<MutableCommodityQuantity> demandEntries;
            try {
                supplyEntries = industry.getAllSupply();
                demandEntries = getDemandEntries(industry, industryData.isPending(industry.getId()));
            } catch (NullPointerException unavailableIndustryMaps) {
                return null;
            }
            if (!collectInputs(market, industry, supplyEntries, true, known, inputs, fallback, includeFallback, firstIndustry)
                    || !collectInputs(market, industry, demandEntries, false, known, inputs, fallback, includeFallback, firstIndustry)) {
                return null;
            }
            if (industry instanceof AoTDBaseIndustry exact) {
                if (!collectExactInputs(market, exact, exact.getExactProduction(), true, known, inputs, fallback, includeFallback, firstIndustry)
                        || !collectExactInputs(market, exact, exact.getExactDemand(), false, known, inputs, fallback, includeFallback, firstIndustry)) {
                    return null;
                }
            }
        }

        List<PreparedRefresh> revisions = new ArrayList<>(inputs.values());
        for (PreparedRefresh revision : revisions) revision.calculate(industryData, revision.owner.getEconSpec().getCalculationScript());
        for (AoTDSupplyDemandData data : fallback) {
            PreparedRefresh revision = data.prepareSupplyDemandData(market, true);
            if (revision.status == RefreshStatus.NOT_READY) return null;
            revisions.add(revision);
        }

        Set<AoTDSupplyDemandData> updated = Collections.newSetFromMap(new IdentityHashMap<>());
        if (dirtyGeneration != MarketRegistry.getMarketDirtyGeneration(market)) return null;
        boolean amountsChanged = false;
        synchronized (PUBLICATION_LOCK) {
            for (PreparedRefresh revision : revisions) {
                if (revision.previousRevision != revision.owner.revision) return null;
            }
            for (PreparedRefresh revision : revisions) {
                amountsChanged |= revision.owner.supply != revision.supply || revision.owner.demand != revision.demand;
                revision.owner.publish(revision);
                updated.add(revision.owner);
            }
        }
        if (amountsChanged) MarketRegistry.publishedAmountsChanged(market);
        for (PreparedRefresh revision : revisions) finishPreparedRefresh(revision);
        return updated;
    }

    @SuppressWarnings("unchecked")
    public static Collection<MutableCommodityQuantity> getDemandEntries(Industry industry, boolean pending) {
        if (industry instanceof AoTDBaseIndustry ind) return ind.getVanillaDemandEntries();
        if (pending && industry instanceof BaseIndustry) {
            Object demand = ReflectionUtilis.getPrivateVariable("demand", industry);
            if (demand instanceof Map<?, ?> entries) return (Collection<MutableCommodityQuantity>) entries.values();
        }
        return industry.getAllDemand();
    }

    private static boolean collectInputs(MarketAPI market,
                                      Industry industry,
                                      Collection<MutableCommodityQuantity> entries,
                                      boolean supply,
                                      Set<String> known,
                                      Map<String, PreparedRefresh> inputs,
                                      List<AoTDSupplyDemandData> fallback,
                                      boolean includeFallback, Map<String, Industry> industries) {
        if (entries == null) return false;
        for (MutableCommodityQuantity entry : entries) {
            if (entry == null || entry.getQuantity() == null) return false;
            if (entry.getQuantity().isUnmodified() && entry.getQuantity().getBaseValue() == 0f) continue;
            String id = entry.getCommodityId();

            if (known.add(id)) {
                addCommodity(market.getCommodityData(id), inputs, fallback, includeFallback, industries);
            }

            PreparedRefresh input = inputs.get(id);
            if (input == null) continue;

            Map<String, MutableStat> target = supply ? input.supplies : input.demands;
            target.put(industry.getId(), entry.getQuantity());
        }
        return true;
    }

    private static boolean collectExactInputs(MarketAPI market,AoTDBaseIndustry industry,Map<String,MutableStat> entries,
                                           boolean supply,Set<String> known,Map<String, PreparedRefresh> inputs,
                                           List<AoTDSupplyDemandData> fallback,boolean includeFallback, Map<String, Industry> industries) {
        if (entries == null) return false;
        for (Map.Entry<String,MutableStat> entry : entries.entrySet()) {
            if (entry.getValue() == null) return false;
            String id = entry.getKey();
            if(known.add(id))addCommodity(market.getCommodityData(id),inputs,fallback,includeFallback, industries);
            PreparedRefresh input = inputs.get(id);
            if(input == null)continue;
            (supply ? input.supplies : input.demands).put(industry.getId(),entry.getValue());
        }
        return true;
    }

    public void updateSupplyDemandData(MarketAPI market) {
        tryUpdateSupplyDemandData(market);
    }

    boolean tryUpdateSupplyDemandData(MarketAPI market) {
        MarketUpdateScope scope = ACTIVE_UPDATE.get();
        if (scope != null) {
            RefreshStatus batch = scope.refresh(market, this);
            if (batch != null) return batch == RefreshStatus.READY;
        }
        PreparedRefresh prepared = prepareSupplyDemandData(market);
        boolean amountsChanged = supply != prepared.supply || demand != prepared.demand;
        if (!commitPreparedRefresh(prepared)) return false;
        if (amountsChanged) MarketRegistry.publishedAmountsChanged(market);
        finishPreparedRefresh(prepared);
        return true;
    }
    private transient ArrayList<Industry> stagingIndustries;

    public PreparedRefresh prepareSupplyDemandData(MarketAPI market) {
        return prepareSupplyDemandData(market, false);
    }

    /** Capture ordered live quantities before invoking any calculation scripts. */
    public PreparedRefresh prepareSupplyDemandData(MarketAPI market, boolean includePendingState) {
        ArrayList<Industry> snapshot = stagingIndustries;
        stagingIndustries = null;
        if (snapshot == null) snapshot = new ArrayList<>();
        try {
            Map<String, Industry> industries = new LinkedHashMap<>();
            PreparedRefresh revision = new PreparedRefresh(this, industries, RefreshStatus.READY);
            snapshot.addAll(market.getIndustries());
            for (Industry industry : snapshot) {
                String id = industry.getId();
                MutableStat demandStat;
                MutableStat supplyStat;
                try {
                    demandStat = industry instanceof AoTDBaseIndustry exact && exact.hasExactDemand(commodityID)
                            ? exact.getExactDemand().get(commodityID) : industry.getDemand(commodityID).getQuantity();
                    supplyStat = industry instanceof AoTDBaseIndustry exact && exact.hasExactProduction(commodityID)
                            ? exact.getExactProduction().get(commodityID) : industry.getSupply(commodityID).getQuantity();
                } catch (NullPointerException unavailableIndustryMaps) {
                    return new PreparedRefresh(this, industries, RefreshStatus.NOT_READY);
                }
                if (demandStat == null || supplyStat == null) return new PreparedRefresh(this, industries, RefreshStatus.NOT_READY);
                industries.putIfAbsent(id, industry);
                revision.demands.put(id, demandStat);
                revision.supplies.put(id, supplyStat);
            }
            revision.calculate(includePendingState ? AoTDIndustryData.getInstance(market) : null, null);
            return revision;
        } finally {
            snapshot.clear();
            stagingIndustries = snapshot;
        }
    }

    public int getDemandExceptPendingIndustries(MarketAPI market) {
        MarketUpdateScope scope = ACTIVE_UPDATE.get();
        int additional = getTotalRawAdditionalDemand(market);

        if (scope != null && scope.hasSnapshot(market, this)) {
            return batchDemandExceptPending + additional;
        }

        int total = additional;

        for (Industry industry : market.getIndustries()) {
            if (!AoTDIndustryData.getInstance(market).isPending(industry.getId())) {
                total += getRawDemandFromIndustry(industry);
            }
        }

        return total;
    }

    public int getRawDemandFromIndustry(Industry industry) {
        return AoTDIndustryAmounts.getDemand(industry,commodityID,getEconSpec().getCalculationScript(),null);
    }

    public int getRawSupplyFromIndustry(Industry industry) {
        if(industry.isDisrupted())return 0;
        return AoTDIndustryAmounts.getProduction(industry,commodityID,getEconSpec().getCalculationScript(),null);
    }

    public int getRawAdditionalDemand(MutableStat.StatMod mod, MarketAPI market) {
        if (mod == null || mod.getValue() <= 0f) return 0;
        if (additionalDemand.isExact(mod.getSource())) return Math.max(0, Math.round(mod.getValue()));

        MutableStat stat = new MutableStat(0f);
        stat.modifyFlat(mod.getSource(), mod.getValue(), mod.getDesc());

        return getEconSpec().getCalculationScript().getRawUnitsFromDemand(
                stat,
                market,
                commodityID,
                null
        );
    }

    public int getRawAdditionalDemand(String source, MarketAPI market) {
        return getRawAdditionalDemand(additionalDemand.getFlatStatMod(source), market);
    }

    public int getTotalRawAdditionalDemand(MarketAPI market) {
        int total = 0;

        for (MutableStat.StatMod mod : additionalDemand.flatModifiers()) {
            total += getRawAdditionalDemand(mod, market);
        }

        return total;
    }

    public int getRawAdditionalProduction(MutableStat.StatMod mod, MarketAPI market) {
        if (mod == null || mod.getValue() <= 0f) return 0;
        if (additionalProduction.isExact(mod.getSource())) return Math.max(0, Math.round(mod.getValue()));

        MutableStat stat = new MutableStat(0f);
        stat.modifyFlat(mod.getSource(), mod.getValue(), mod.getDesc());

        return getEconSpec().getCalculationScript().getRawUnitsFromSupply(
                stat,
                market,
                commodityID,
                null
        );
    }

    public int getRawAdditionalProduction(String source, MarketAPI market) {
        return getRawAdditionalProduction(additionalProduction.getFlatStatMod(source), market);
    }

    public int getTotalRawAdditionalProduction(MarketAPI market) {
        int total = 0;

        for (MutableStat.StatMod mod : additionalProduction.flatModifiers()) {
            total += getRawAdditionalProduction(mod, market);
        }

        return total;
    }

    private float fillAdditionalDemand(float available, MarketAPI market, boolean beforeIndustries) {
        float remaining = Math.max(0f, available);

        for (MutableStat.StatMod mod : additionalDemand.getMods(beforeIndustries)) {
            if (remaining <= 0f) break;

            int required = getRawAdditionalDemand(mod, market);
            if (required <= 0) continue;

            float filled = Math.min(required, remaining);

            additionalDemand.setFilledRawAmount(mod.getSource(), filled);
            remaining -= filled;
        }

        return remaining;
    }

    public LinkedHashMap<String, MutableStat> getDemandUnitsFromIndustries() {
        return demandUnitsFromIndustries;
    }

    public LinkedHashMap<String, MutableStat> getSupplyUnitsFromIndustries() {
        return supplyUnitsFromIndustries;
    }

    public int getRawUnitsFromIndustrySupply() {
        return supply;
    }

    public int getRawUnitsFromIndustryDemand() {
        return demand;
    }

    // Only set while the monthly trade allocator is settling already-produced goods.
    transient Integer collectedSupply;

    public int getTotalRawUnitsFromSupply() {
        if (collectedSupply != null) return collectedSupply;
        return supply + getTotalRawAdditionalProduction(null);
    }

    public int getTotalRawUnitsFromDemand() {
        return demand + getTotalRawAdditionalDemand(null);
    }

    public int getRawNetExport() {
        return getTotalRawUnitsFromSupply() - getTotalRawUnitsFromDemand();
    }

    public AoTDAdditionalProdData getAdditionalDemand() {
        return additionalDemand;
    }

    public AoTDAdditionalProdData getAdditionalProduction() {
        return additionalProduction;
    }

    public void advance(float days) {
        additionalDemand.advance(days);
        additionalProduction.advance(days);
    }

    public int getAvailableOnThisMarket(float cargo, MarketAPI market, String commodityId) {
        int available = 0;
        float remainingCargo = Math.max(0f,cargo);
        clearIndustryAllocation();
        additionalDemand.resetFilledAmounts();
        remainingCargo = fillAdditionalDemand(remainingCargo,market,true);

        for (Industry industry : AoTDIndustryData.getInstance(market).getActiveIndustriesInOrder(market)) {
            if(remainingCargo < 1f)break;
            int raw = AoTDIndustryAmounts.getDemand(industry,commodityId,getEconSpec().getCalculationScript(),market);
            if(raw <= 0)continue;
            float filled = Math.min(raw,remainingCargo);
            filledRawDemandFromIndustries.put(industry.getId(),filled);
            remainingCargo -= filled;
            if(!AoTDIndustryAmounts.hasExactDemand(industry,commodityId)){
                int vanillaDemand = Math.max(0,industry.getDemand(commodityId).getQuantity().getModifiedInt());
                available += filled >= raw ? vanillaDemand : Math.round(filled / raw * vanillaDemand);
            }
        }

        fillAdditionalDemand(remainingCargo,market,false);
        return available;
    }

    // RC10 getAllDemand/getAllSupply filter by modified value. This hides suppressed demand
    // and production whose raw multiplier is zero; the per-id accessors also insert on a miss.
    private static final java.lang.invoke.VarHandle BASE_DEMAND;
    static {
        try {
            BASE_DEMAND = java.lang.invoke.MethodHandles.privateLookupIn(BaseIndustry.class,
                    java.lang.invoke.MethodHandles.lookup()).findVarHandle(BaseIndustry.class, "demand", Map.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, MutableCommodityQuantity> quantities(BaseIndustry industry, boolean supply) {
        return supply ? industry.getSupply() : (Map<String, MutableCommodityQuantity>) BASE_DEMAND.get(industry);
    }

    private static void collectTradeEntries(Industry industry, boolean supply, Map<String, PreparedRefresh> rows) {
        Collection<MutableCommodityQuantity> entries = industry instanceof BaseIndustry base
                ? quantities(base, supply).values() : supply ? industry.getAllSupply() : industry.getAllDemand();
        String industryId = industry.getId();
        for (MutableCommodityQuantity entry : entries) {
            PreparedRefresh row = rows.get(entry.getCommodityId());
            if (row == null) continue;
            MutableStat stat = entry.getQuantity();
            if (stat.isUnmodified() && stat.getBaseValue() == 0f) continue;
            (supply ? row.supplies : row.demands).put(industryId, stat);
        }
        if (industry instanceof AoTDBaseIndustry exact) {
            var amounts = supply ? exact.getExactProduction() : exact.getExactDemand();
            for (var entry : amounts.entrySet()) {
                PreparedRefresh row = rows.get(entry.getKey());
                if (row != null) (supply ? row.supplies : row.demands).put(industryId, entry.getValue());
            }
        }
    }

    private static MutableStat tradeQuantity(Industry industry, String id, boolean supply) {
        if (industry instanceof AoTDBaseIndustry exact) {
            if (supply && exact.hasExactProduction(id)) return exact.getExactProduction().get(id);
            if (!supply && exact.hasExactDemand(id)) return exact.getExactDemand().get(id);
        }
        if (industry instanceof BaseIndustry base) {
            if (!quantities(base, supply).containsKey(id)) return new MutableStat(0f);
            return (supply ? industry.getSupply(id) : industry.getDemand(id)).getQuantity();
        }
        for (MutableCommodityQuantity entry : supply ? industry.getAllSupply() : industry.getAllDemand()) {
            if (id.equals(entry.getCommodityId())) return entry.getQuantity();
        }
        return new MutableStat(0f);
    }

    private int captureWithCallbacks(MarketAPI market) {
        Map<String, Industry> industries = new LinkedHashMap<>();
        PreparedRefresh row = new PreparedRefresh(this, industries, RefreshStatus.READY);
        for (Industry industry : new ArrayList<>(market.getIndustries())) {
            String id = industry.getId();
            industries.putIfAbsent(id, industry);
            row.demands.put(id, tradeQuantity(industry, commodityID, false));
            row.supplies.put(id, tradeQuantity(industry, commodityID, true));
        }
        row.calculate(null, null);
        return row.netProduction;
    }

    public static LinkedHashMap<String, Integer> captureTradeNet(MarketAPI market) {
        LinkedHashMap<String, Integer> result = new LinkedHashMap<>();
        Map<String, Industry> industries = new LinkedHashMap<>();
        Map<String, PreparedRefresh> rows = new LinkedHashMap<>();
        List<AoTDCommodityOnMarket> callbackTail = new ArrayList<>();
        boolean callbacks = !AoTDCommodityEconSpecManager.getListeners().isEmpty();
        for (CommodityOnMarketAPI commodity : market.getAllCommodities()) {
            if (!(commodity instanceof AoTDCommodityOnMarket local)) continue;
            if (!callbacks) {
                AoTDSupplyDemandData data = local.getAoTDAvailableStat().tradeInputs(local);
                AoTDCommodityEconSpec spec = data.getEconSpec();
                String script = spec.calculationScript;
                if (spec.getClass() == AoTDCommodityEconSpec.class
                        && (AoTDBaseDemSupCalc.class.getName().equals(script)
                        || AoTDExponentialSupDemCalc.class.getName().equals(script))
                        && supportsSparseUpdate(spec.getCalculationScript())) {
                    rows.put(local.getId(), new PreparedRefresh(data, industries, RefreshStatus.READY));
                    continue;
                }
                callbacks = true;
            }
            callbackTail.add(local);
        }

        if (!rows.isEmpty()) {
            for (Industry industry : market.getIndustries()) {
                if (industries.putIfAbsent(industry.getId(), industry) != null) {
                    // Dense preparation uses the first industry object and the last stats for a repeated ID.
                    // Preserve that ordering even while a market's industry list is being rebuilt.
                    for (PreparedRefresh row : rows.values()) {
                        int net = row.owner.captureWithCallbacks(market);
                        if (net != 0) result.put(row.owner.commodityID, net);
                    }
                    rows.clear();
                    break;
                }
                collectTradeEntries(industry, true, rows);
                collectTradeEntries(industry, false, rows);
            }
            for (PreparedRefresh row : rows.values()) {
                row.calculate(null, row.owner.getEconSpec().getCalculationScript());
                if (row.netProduction != 0) result.put(row.owner.commodityID, row.netProduction);
            }
        }
        // An extension can observe zero inputs and change a later commodity or industry.
        // Capture at each original callback boundary, supply first, with detached zeros for misses.
        for (AoTDCommodityOnMarket local : callbackTail) {
            AoTDSupplyDemandData data = local.getAoTDAvailableStat().tradeInputs(local);
            int net = data.captureWithCallbacks(market);
            if (net != 0) result.put(local.getId(), net);
        }
        return result;
    }

    /** Capture post-immigration live amounts without publishing a supply/demand revision. */
    public int computeRawNetForTradeSnapshot(MarketAPI market) {
        PreparedRefresh inputs = prepareSupplyDemandData(market, false);
        if (inputs.status != RefreshStatus.READY) {
            throw new IllegalStateException("Industry data unavailable on " + market.getId());
        }
        return inputs.netProduction;
    }

    /** Bind submarket reads during price capture to this already published market revision. */
    public static void usePublishedMarketSnapshot(MarketAPI market) {
        MarketUpdateScope scope = ACTIVE_UPDATE.get();
        if (scope == null) return;
        Set<AoTDSupplyDemandData> published = Collections.newSetFromMap(new IdentityHashMap<>());
        for (CommodityOnMarketAPI commodity : market.getAllCommodities()) {
            if (commodity instanceof AoTDCommodityOnMarket local) {
                AoTDSupplyDemandData data = local.peekSupplyDemandData();
                if (data != null) published.add(data);
            }
        }
        scope.refreshed.put(market, published);
        scope.fullyPublishedMarket = market;
    }
}
