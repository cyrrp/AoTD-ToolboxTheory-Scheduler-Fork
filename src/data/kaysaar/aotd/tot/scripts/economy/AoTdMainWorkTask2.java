package data.kaysaar.aotd.tot.scripts.economy;

import com.fs.starfarer.api.campaign.econ.SubmarketAPI;
import data.kaysaar.aotd.tot.conditions.AoTDRecipeCondition;
import data.kaysaar.aotd.tot.stablestructures.AoTDStableStructureEconomyTask;
import java.util.Arrays;
import java.util.Objects;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.econ.*;
import com.fs.starfarer.api.combat.MutableStat;
import com.fs.starfarer.api.impl.campaign.submarkets.BaseSubmarketPlugin;
import com.fs.starfarer.campaign.econ.CommodityOnMarket;
import com.fs.starfarer.campaign.econ.Economy;
import com.fs.starfarer.campaign.econ.Market;
import com.fs.starfarer.campaign.econ.PriceCalculator;
import com.fs.starfarer.campaign.econ.reach.MainWorkTask;
import com.fs.starfarer.campaign.econ.reach.MainWorkTask2;
import com.fs.starfarer.campaign.econ.reach.ReachEconomy;
import data.kaysaar.aotd.tot.compat.MarketRegistry;
import data.kaysaar.aotd.tot.compat.PrepatcherContract;
import data.kaysaar.aotd.tot.compat.SchedulerBridge;
import data.kaysaar.aotd.tot.plugins.ReflectionUtilis;
import data.kaysaar.aotd.tot.scripts.commoditydata.AoTDCommodityMarketData;
import data.kaysaar.aotd.tot.scripts.commoditydata.AoTDCommodityOnMarket;
import data.kaysaar.aotd.tot.scripts.commoditydata.AoTDMarketDemandData;
import data.kaysaar.aotd.tot.scripts.commoditydata.AoTDSupplyDemandData;
import data.kaysaar.aotd.tot.scripts.commoditydata.EffectivePriceCalculator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;

public class AoTdMainWorkTask2 extends MainWorkTask2 {

    private List<MarketAPI> aotdMarkets;
    private final MainWorkTask.EconWorkParams aotdParams;
    public MarketAPI singleMarketToUpdate;
    private boolean uiLocalMode;
    // Null on tasks serialized before listener suppression existed.
    private Boolean notifyCommodityListeners = Boolean.TRUE;
    private List<String> aotdCommodities;
    private LinkedHashSet<String> demandClasses;
    private List<String> cachedEconGroups;
    private transient AoTDRuntimeEpoch.Stamp epoch;
    private int prepareIndex;
    private int commodityIndex;
    private int priceIndex;
    private boolean mtDataCreated;
    private boolean done;

    private static final String CORE_MOD_ID = "core";
    private static final String AOTD_PRICE_MOD_ID = "aotd_price_state";
    private static final String AOTD_STATE_PRESSURE_ANCHOR_PREFIX = "$aotd_price_pressure_anchor_";

    private static final float AOTD_REFERENCE_TRADE_QUANTITY = 500f;

    /** Player buys from market in blank state: 90% - 100% of base price. */
    private static final float AOTD_NORMAL_BUY_MIN = 0.90f;

    private static final float AOTD_NORMAL_BUY_MAX = 1.00f;

    /** Player sells to market in blank state: 100% - 110% of base price. */
    private static final float AOTD_NORMAL_SELL_MIN = 1.00f;

    private static final float AOTD_NORMAL_SELL_MAX = 1.10f;

    /** Full excess can push prices down to 40% of base price. */
    private static final float AOTD_EXCESS_PRICE_FLOOR = 0.40f;

    /** In excess, selling to the already-oversaturated market must be worse than buying from it. */
    private static final float AOTD_EXCESS_SELL_SPREAD = -0.05f;

    /**
     * Deficit must be clearly better than blank/demand-only markets for selling. Small deficits now
     * start noticeably above the normal 100%-110% sell band, while large legal deficits can become
     * true trade opportunities.
     */
    private static final float AOTD_DEFICIT_CENTER_MIN = 1.35f;

    private static final float AOTD_DEFICIT_CENTER_MAX = 2.20f;

    /** Illegal deficit caps higher, stable per market/commodity. */
    private static final float AOTD_ILLEGAL_DEFICIT_CENTER_MIN = 2.75f;

    private static final float AOTD_ILLEGAL_DEFICIT_CENTER_MAX = 3.50f;

    private static final float AOTD_GREED_FRACTION = 0.06f;

    private static final float AOTD_PRICE_CURVE_STATE_STRENGTH = 0.65f;

    /**
     * Same-market reverse trades return at most this fraction of what the opposite side charges.
     */
    private static final float AOTD_MAX_RESELL_RETURN_MULT = 0.85f;

    /** How strongly same-market trade history moves prices during transactions. */
    private static final float AOTD_CUSTOM_PRICE_RESPONSE = 0.18f;

    private static final float AOTD_CUSTOM_PRICE_STOCKPILE_DENOM_MULT = 0.75f;
    private static final float AOTD_CUSTOM_PRICE_DENOM_MAX_REFERENCE_MULT = 8.00f;

    private static final float AOTD_MIN_STATE_AMOUNT = 1f;

    public AoTdMainWorkTask2(
            List<MarketAPI> markets,
            ReachEconomy reachEconomy,
            MainWorkTask.EconWorkParams econWorkParams) {
        super(markets, reachEconomy, econWorkParams);

        this.aotdMarkets = new ArrayList<>(markets);
        this.aotdParams = econWorkParams;
    }

    public AoTdMainWorkTask2(
            List<MarketAPI> markets,
            ReachEconomy reachEconomy,
            MainWorkTask.EconWorkParams econWorkParams,
            MarketAPI singleMarket) {
        this(markets, reachEconomy, econWorkParams, singleMarket, true);
    }

    public AoTdMainWorkTask2(
            List<MarketAPI> markets,
            ReachEconomy reachEconomy,
            MainWorkTask.EconWorkParams econWorkParams,
            MarketAPI singleMarket,
            boolean notifyCommodityListeners) {
        super(markets, reachEconomy, econWorkParams);

        this.singleMarketToUpdate = singleMarket;
        this.uiLocalMode = singleMarket != null;
        this.aotdMarkets = new ArrayList<>(markets);
        this.aotdParams = econWorkParams;
        this.notifyCommodityListeners = Boolean.valueOf(notifyCommodityListeners);
    }

    @Override
    public void initCommodityList() {
        this.aotdCommodities = new ArrayList<>();

        for (CommoditySpecAPI spec : Global.getSettings().getAllCommoditySpecs()) {
            if (spec != null && !spec.hasTag("nonecon")) {
                this.aotdCommodities.add(spec.getId());
            }
        }

        this.aotdCommodities.sort(Comparator.naturalOrder());
    }

    @Override
    public void doNextBatch() {
        if (done) return;
        if (epoch == null) startTaskState();
        if (done || !AoTDRuntimeEpoch.isCurrent(epoch)) {
            done = true;
            return;
        }
        doMultithreadedNextBatch();
    }

    private void startTaskState() {
        epoch = AoTDRuntimeEpoch.captureBatch("market-economy");
        if (singleMarketToUpdate != null) aotdMarkets = new ArrayList<>(List.of(singleMarketToUpdate));
        else if (aotdMarkets == null) aotdMarkets = Global.getSector().getEconomy().getMarketsCopy();

        if (uiLocalMode && !MarketRegistry.needsMaterializedReconciliation(singleMarketToUpdate)
                && !MarketRegistry.needsPriceRefresh(singleMarketToUpdate)
                && !needsLocalAllocation(singleMarketToUpdate)) {
            done = true;
            return;
        }
        if (aotdCommodities == null) initCommodityList();
        demandClasses = collectDemandClasses();
        prepareIndex = commodityIndex = priceIndex = 0;
        mtDataCreated = uiLocalMode;
        if (!uiLocalMode) {
            LinkedHashSet<String> groups = new LinkedHashSet<>();
            for (MarketAPI market : aotdMarkets) {
                if (market != null && market.getEconGroup() != null) groups.add(market.getEconGroup());
            }
            cachedEconGroups = new ArrayList<>(groups);
            structureEffects = new AoTDStableStructureEconomyTask();
        }
    }

    // One market or one economy-wide commodity per campaign batch.
    private void doMultithreadedNextBatch() {
        if (prepareIndex < aotdMarkets.size()) {
            processMarketReapplyStage(aotdMarkets.get(prepareIndex++));
            return;
        }
        if (!mtDataCreated) {
            if (!structureEffects.isDone()) {
                structureEffects.doNextBatch();
                return;
            }
            if (commodityIndex < aotdCommodities.size()) {
                createCommodityMarketData(aotdCommodities.get(commodityIndex++));
                return;
            }
            mtDataCreated = true;
        }
        if (priceIndex < aotdMarkets.size() && (uiLocalMode || (aotdParams != null && aotdParams.withStockpileUpdate))) {
            MarketAPI market = aotdMarkets.get(priceIndex++);
            if (market instanceof Market live) refreshMarketPrices(live);
            return;
        }
        done = true;
        if (!Boolean.FALSE.equals(notifyCommodityListeners)) notifyCommoditiesUpdated(aotdCommodities);
    }

    private static void processMarketReapplyStage(MarketAPI market) {
        if (market == null || !MarketRegistry.needsMaterializedReconciliation(market)) return;
        AoTDRecipeCondition.ensure(market);
        market.reapplyConditions();
        AoTDIndustryData data = AoTDIndustryData.getInstance(market);
        data.checkForNewIndustriesAndReport(market);
        for (Industry industry : market.getIndustries()) {
            if (!data.isPending(industry.getId())) AoTDRecipeCondition.reapplyIndustry(industry);
        }
    }

    private void createCommodityMarketData(String commodityId) {
        new AoTDCommodityMarketData(commodityId, null);
        for (String econGroup : cachedEconGroups) new AoTDCommodityMarketData(commodityId, econGroup);
    }

    private static boolean needsLocalAllocation(MarketAPI market) {
        for (CommodityOnMarketAPI commodity : market.getCommoditiesCopy()) {
            if (commodity instanceof AoTDCommodityOnMarket local) {
                AoTDSupplyDemandData data = local.getAoTDAvailableStat().getSupplyDemandDataIfInitialized();
                if (data == null || !data.hasIndustryAllocation()) return true;
            }
        }
        return false;
    }

    private void refreshMarketPrices(Market market) {
        boolean deliveryDriven = SchedulerBridge.hasCapability(PrepatcherContract.CAPABILITY_NATIVE_DELIVERY_EVENTS)
                && SchedulerBridge.hasCapability(PrepatcherContract.CAPABILITY_MARKET_GENERATIONS);
        boolean priceDue = aotdParams != null && aotdParams.withStockpileUpdate
                && (!deliveryDriven || MarketRegistry.needsPriceRefresh(market));
        if (!priceDue && !uiLocalMode) return;

        try (AoTDSupplyDemandData.MarketUpdateScope ignored = AoTDSupplyDemandData.beginMarketUpdateBatch()) {
            if (priceDue) prepareMarketPriceStructure(market);
            if (priceDue && !deliveryDriven) MarketRegistry.markDirty(market, MarketRegistry.PRICE_WORK_MASK);
            long generation = MarketRegistry.getMarketDirtyGeneration(market);
            if (!materializeMarketSupplyDemand(market)
                    || generation != MarketRegistry.getMarketDirtyGeneration(market)) return;
            if (priceDue) {
                for (String demandClass : demandClasses) updateDemandClass(market, demandClass);
                MarketRegistry.commitPrice(market, generation);
            }
            if (uiLocalMode) {
                for (CommodityOnMarketAPI commodity : market.getCommoditiesCopy()) {
                    if (commodity instanceof AoTDCommodityOnMarket local
                            && !local.getSupplyDemandData().hasIndustryAllocation()) {
                        AoTDCommodityMarketData.updateLocalAvailability(local);
                    }
                }
            }
        } catch (RuntimeException failure) {
            MarketRegistry.markDirty(market, MarketRegistry.PRICE_WORK_MASK);
            Global.getLogger(AoTdMainWorkTask2.class).error(
                    "Could not finish the local economy refresh for " + market.getId(), failure);
        }
    }

    private void prepareMarketPriceStructure(Market market) {
        boolean demandDataMissing = !(market.getDemandData() instanceof AoTDMarketDemandData);
        boolean commodityRepairNeeded = false;
        for (String demandClass : demandClasses) {
            boolean hasAoTD = false;
            for (CommodityOnMarket commodity : market.getCommoditiesWithClass(demandClass)) {
                if (commodity instanceof AoTDCommodityOnMarket) {
                    hasAoTD = true;
                    break;
                }
            }
            if (!hasAoTD) {
                commodityRepairNeeded = true;
                break;
            }
        }
        if (!demandDataMissing && !commodityRepairNeeded) return;

        long token =
                SchedulerBridge.beforeMarketMutation(
                        market, SchedulerBridge.MUTATION_COMMODITY_STRUCTURE);
        boolean commodityStructureChanged = commodityRepairNeeded;
        try {
            commodityStructureChanged =
                    AoTDEconomy.reconcileCommodityStructureWithoutRefresh(market);
        } finally {
            int dirtyMask =
                    SchedulerBridge.DIRTY_DERIVED_ECONOMY
                            | MarketRegistry.DIRTY_VALUE_STATE
                            | MarketRegistry.DIRTY_PRICE
                            | MarketRegistry.DIRTY_STOCKPILE;
            if (commodityStructureChanged) dirtyMask |= SchedulerBridge.DIRTY_STRUCTURE;
            SchedulerBridge.afterMarketMutation(token, market, dirtyMask, 0L);
        }
    }
    private boolean materializeMarketSupplyDemand(Market market) {
        AoTDIndustryData industryData = AoTDIndustryData.getInstance(market);
        long generation = MarketRegistry.getMarketDirtyGeneration(market);
        if (industryData.hasPublishedSupply(generation)) {
            AoTDSupplyDemandData.usePublishedMarketSnapshot(market);
            return true;
        }
        int published = AoTDSupplyDemandData.publishMarketSupplyDemand(market);
        if (published < 0) return false;
        industryData.recordSupplyPublication(generation);
        AoTDEconomySemanticBaseline.operation("supply-demand.market-commodities", published);
        return true;
    }

    private LinkedHashSet<String> collectDemandClasses() {
        LinkedHashSet<String> demandClasses = new LinkedHashSet<>();
        for (String commodityId : aotdCommodities) {
            CommoditySpecAPI spec = Global.getSettings().getCommoditySpec(commodityId);
            if (spec != null && !spec.hasTag("nonecon") && spec.getDemandClass() != null) {
                demandClasses.add(spec.getDemandClass());
            }
        }
        return demandClasses;
    }

    private static void notifyCommoditiesUpdated(Collection<String> commodityIds) {
        try (AoTDEconomySemanticBaseline.Scope ignored =
                AoTDEconomySemanticBaseline.begin(
                        "main-work.notify-all-commodity-listeners", null, "commodity-batch")) {
            List<EconomyAPI.EconomyUpdateListener> listeners =
                    new ArrayList<>(Global.getSector().getEconomy().getUpdateListeners());

            for (String commodityId : commodityIds) {
                for (EconomyAPI.EconomyUpdateListener listener : listeners) {
                    if (listener == null) continue;

                    if (listener.isEconomyListenerExpired()) {
                        AoTDEconomySemanticBaseline.operation(
                                "listener.commodityUpdated.expired", 1L);
                        Global.getSector().getEconomy().removeUpdateListener(listener);
                    } else {
                        AoTDEconomySemanticBaseline.operation("listener.commodityUpdated", 1L);
                        listener.commodityUpdated(commodityId);
                    }
                }
            }
        }
    }

    @Override
    public boolean isDone() {
        return done;
    }

    @Override
    public String getLoggingIdentifier() {
        if (singleMarketToUpdate != null) {
            return "AoTdMainWorkTask2:" + singleMarketToUpdate.getId();
        }

        return "AoTdMainWorkTask2";
    }

    public static List<CommodityOnMarket> getCommoditiesWithSameDemandClass(
            String demandClass, Market market) {
        return new ArrayList<>(market.getCommoditiesWithClass(demandClass));
    }

    public static void aotdUpdateStockpileAndPrice(Market market, CommoditySpecAPI commoditySpec) {
        /*
         * Required:
         *
         * Market.getDemandPrice()/getSupplyPrice() read Market.demandData.
         * If this is vanilla MarketDemandData, AoTD stockpile utility is ignored.
         */
        if (!(market.getDemandData() instanceof AoTDMarketDemandData)) {
            ReflectionUtilis.setPrivateVariableFromSuperclass("demandData", market, new AoTDMarketDemandData(market));
        }

        updateDemandClass(market, commoditySpec.getDemandClass());
    }

    private static void updateDemandClass(Market market, String demandClass) {
        List<CommodityOnMarket> sameClassCommodities = getCommoditiesWithSameDemandClass(demandClass, market);

        if (sameClassCommodities.isEmpty()) {
            return;
        }

        boolean hasAoTDCommodity = false;
        for (CommodityOnMarket commodity : sameClassCommodities) {
            if (commodity instanceof AoTDCommodityOnMarket) {
                hasAoTDCommodity = true;
                break;
            }
        }
        if(!hasAoTDCommodity){
            AoTDEconomy.pruneCommoditiesThatMightAppear(market);
            sameClassCommodities = getCommoditiesWithSameDemandClass(demandClass, market);
        }

        updateAoTDStocks(market, sameClassCommodities);
        // Recheck current quantities after refreshing supply/demand and shortage effects.
        // Never skip just one member of an active demand class.
        AoTDMarketDemandData demandData = (AoTDMarketDemandData) market.getDemandData();
        InactivePriceState candidate = InactivePriceState.capture(market, sameClassCommodities);
        InactivePriceState previous = demandData.getInactivePrices().get(demandClass);
        if (candidate != null && candidate.matches(previous)) return;
        // Remove before callbacks so a failed recalculation cannot leave a valid-looking cache.
        demandData.getInactivePrices().remove(demandClass);
        applyAoTDNeutralCurveAndCalibratedPriceMods(market, sameClassCommodities);
        if (candidate != null) {
            InactivePriceState completed = InactivePriceState.capture(market, sameClassCommodities);
            if (completed != null) demandData.getInactivePrices().put(demandClass, completed);
        }
    }

    private static void updateAoTDStocks(
            Market market, List<CommodityOnMarket> sameClassCommodities) {
        for (CommodityOnMarket commodity : sameClassCommodities) {
            if (!(commodity instanceof AoTDCommodityOnMarket aotdCommodity)) {
                continue;
            }

            AoTDSupplyDemandData data = aotdCommodity.getSupplyDemandData();
            data.updateSupplyDemandData(market);

            float rawSupply = Math.max(0f, data.getTotalRawUnitsFromSupply());
            float rawDemand = Math.max(0f, data.getTotalRawUnitsFromDemand());
            float stableSharedSubmarketLimit =
                    getAoTDStableSharedSubmarketLimit(market, aotdCommodity, rawSupply);

            aotdCommodity.getExcDefData().applyDeficitDueToSuddenChangeOfDemand(aotdCommodity);

            /*
             * Use the CURRENT AoTD excess/deficit quantities for pricing stock.
             *
             * getDeficitQuantity()/getExcessQuantity() are the values the market UI
             * already treats as the remaining deficit/excess after local trade mods.
             * This is important for price growth: if an 8k excess has been drained
             * to 0, pricing stock must also stop looking like +8k excess.
             */
            float currentDeficit = Math.max(0f, aotdCommodity.getDeficitQuantity());
            float currentExcess = Math.max(0f, aotdCommodity.getExcessQuantity());

            /*
             * Real stock remains the actual AoTD supply and is used for availability/UI.
             * Pricing stockpile is a stable simulation baseline used by MarketDemand.
             *
             * Important rule:
             * - blank state does NOT mean rawSupply == rawDemand;
             * - blank state means AoTD has no official excess/deficit.
             *
             * Therefore blank markets use stockpile == demand curve later, keeping the
             * neutral curve around base price. Official excess/deficit bends the stockpile
             * baseline only enough to make Market's own assumptions sane; final visible
             * ranges are configured in EffectivePriceCalculator.
             */
            float floor = Math.max(1f, PriceCalculator.MIN_STOCKPILE_FOR_PRICING);
            float realStocks = Math.max(floor, rawSupply);

            float pricingBasis = Math.max(realStocks, stableSharedSubmarketLimit);
            pricingBasis = Math.max(pricingBasis, rawDemand);
            pricingBasis = Math.max(pricingBasis, AOTD_REFERENCE_TRADE_QUANTITY);

            float pricingStockpile = pricingBasis;
            if (currentExcess > currentDeficit && currentExcess >= AOTD_MIN_STATE_AMOUNT) {
                pricingStockpile = pricingBasis + currentExcess;
            } else if (currentDeficit > currentExcess && currentDeficit >= AOTD_MIN_STATE_AMOUNT) {
                pricingStockpile = Math.max(floor, pricingBasis - currentDeficit);
            }

            aotdCommodity.setStocks(Math.round(realStocks));
            aotdCommodity.setStockpile(pricingStockpile);
        }
    }

    public static float getAoTDStableSharedSubmarketLimit(
            Market market,
            CommodityOnMarket commodity,
            float rawSupply
    ) {
        if (market == null || commodity == null) {
            return Math.max(0f, rawSupply);
        }

        float total = 0f;

        for (SubmarketAPI submarket : market.getSubmarketsCopy()) {
            if (submarket == null) {
                continue;
            }

            /*
             * Only count economy-participating submarkets when possible.
             * This avoids player storage/abandoned storage inflating pricing stock.
             */
            if (submarket.getPlugin() != null && !submarket.getPlugin().isParticipatesInEconomy()) {
                continue;
            }

            /*
             * Use the plugin stockpile limit, not live cargo quantity.
             * The live cargo quantity changes from the player's transaction and
             * should not alter the baseline used for price response.
             */
            if (submarket.getPlugin() instanceof BaseSubmarketPlugin plugin) {
                total += Math.max(0f, plugin.getStockpileLimit(commodity));
            }
        }

        if (total <= 0f) {
            total = Math.max(0f, rawSupply);
        }

        return total;
    }

    private static void applyAoTDNeutralCurveAndCalibratedPriceMods(
            MarketAPI market, List<CommodityOnMarket> sameClassCommodities) {
        AoTDClassPriceState state = buildAoTDClassPriceState(market, sameClassCommodities);

        /*
         * PriceCalculator base relation:
         *
         * - stockpile utility comes from AoTDMarketDemand
         * - demand value comes from commodity.updateCalc()
         *
         * For normal markets with no official deficit/excess:
         *   demand curve == stockpile utility
         *   => price stays around base
         *
         * For deficit/excess:
         *   demand curve bends toward official AoTD state
         *   => repeated transactions naturally diminish through vanilla math
         */
        float curveTargetUtility =
                state.classStockpileUtility
                        + (state.classDemandUtility - state.classStockpileUtility)
                                * AOTD_PRICE_CURVE_STATE_STRENGTH;

        float demandCurve =
                curveTargetUtility
                        + PriceCalculator.MIN_STOCKPILE_FOR_PRICING
                        - PriceCalculator.MIN_DEMAND_FOR_PRICING;

        demandCurve = Math.max(1f, demandCurve);

        for (CommodityOnMarket commodity : sameClassCommodities) {
            if (!(commodity instanceof AoTDCommodityOnMarket aotdCommodity)) {
                continue;
            }

            boolean noDemandOrSupply =
                    commodity.getMaxDemand() <= 0 && commodity.getMaxSupply() <= 0;

            if (noDemandOrSupply) {
                commodity
                        .getPlayerDemandPriceMod()
                        .modifyMult(CORE_MOD_ID, Economy.ECONOMY_NO_DEMAND_PRICE_MULT);
            } else {
                commodity.getPlayerDemandPriceMod().unmodifyMult(CORE_MOD_ID);
            }

            setModifiedValueWithFlatMod(
                    commodity.getDemand().getDemand(), CORE_MOD_ID, demandCurve);
            setModifiedValueWithFlatMod(
                    commodity.getGreed(),
                    CORE_MOD_ID,
                    Math.max(1f, demandCurve * AOTD_GREED_FRACTION));

            ensureAoTDPriceCalculators(aotdCommodity);

            aotdCommodity.updateCalc();

            applyCalibratedAoTDPlayerPriceMods(market, aotdCommodity, state);
        }
    }

    private static void applyCalibratedAoTDPlayerPriceMods(
            MarketAPI market, AoTDCommodityOnMarket commodity, AoTDClassPriceState state) {
        /*
         * Important rule for v3:
         *
         * Boundaries are only STARTING bands. They select the initial raw target
         * that the custom calculator starts from. After that, the calculator is
         * allowed to move prices as stockpile/trade impact changes:
         *
         * - buying from the market reduces effective stock, so buy price grows;
         * - selling to the market increases effective stock, so sell price drops;
         * - same-market reverse trades are capped by getCombinedTradeModQuantity().
         *
         * Do NOT re-normalize the visible 500-unit price from the current price.
         * That was the anti-resell killer: after a trade changed the raw price,
         * the correction multiplier changed too and cancelled the movement.
         */
        ensureAoTDPriceCalculators(commodity);

        AoTDPriceTargets finalTargets = getAoTDPriceTargets(market, commodity, state);
        AoTDPriceTargets blankTargets = getAoTDBlankPriceTargets(market, commodity);

        float minSell;
        float maxSell;
        float minBuy;
        float maxBuy;

        if (state.hasDeficit) {
            float deficitMax = getDeficitCenterMax(commodity);

            /*
             * Deficit starts expensive, but after the player sells into the market
             * the sell price must be able to fall. Buying from deficit can still
             * climb above the starting band.
             */
            minSell = AOTD_EXCESS_PRICE_FLOOR;
            maxSell = deficitMax;
            minBuy = AOTD_NORMAL_BUY_MIN;
            maxBuy =
                    Math.max(
                            deficitMax / AOTD_MAX_RESELL_RETURN_MULT,
                            commodity.isIllegal() ? AOTD_ILLEGAL_DEFICIT_CENTER_MAX : 2.00f);
        } else if (state.hasExcess) {
            /*
             * Excess starts cheap. Buying should climb back toward normal as the
             * excess disappears; selling into excess should collapse further.
             */
            minSell = 0.25f;
            maxSell = AOTD_NORMAL_SELL_MAX;
            minBuy = AOTD_EXCESS_PRICE_FLOOR;
            maxBuy = Math.max(AOTD_NORMAL_BUY_MAX, 1.25f);
        } else {
            /*
             * Blank STARTING visible band:
             * - player buys from market: 0.90 - 1.00
             * - player sells to market: 1.00 - 1.10
             *
             * These are not dynamic clamps. Repeated player trades can move outside
             * the starting band to create diminishing returns.
             */
            minSell = 0.25f;
            maxSell = 1.60f;
            minBuy = AOTD_NORMAL_BUY_MIN;
            maxBuy = 2.50f;
        }

        /*
         * Market.getDemandPrice()/getSupplyPrice() wrap calculator output in
         * market-level demand/supply price mods. Instead of using player price
         * mods to correct the result every time, bake that wrapper into the
         * calculator's raw starting target. That preserves trade movement.
         */
        float demandWrapper = getMarketPriceWrapper(market, true);
        float supplyWrapper = getMarketPriceWrapper(market, false);

        AoTDPriceTargets rawTargets =
                new AoTDPriceTargets(
                        finalTargets.sellMult / demandWrapper,
                        finalTargets.buyMult / supplyWrapper);

        AoTDPriceTargets rawBlankTargets =
                new AoTDPriceTargets(
                        blankTargets.sellMult / demandWrapper,
                        blankTargets.buyMult / supplyWrapper);

        AoTDPriceTargets stateStartTargets =
                getAoTDStateStartTargets(market, commodity, state, blankTargets);
        AoTDPriceTargets stateExtremeTargets =
                getAoTDStateExtremeTargets(market, commodity, state, blankTargets);

        configureAoTDCalculator(
                commodity.getDemandPrice(),
                rawTargets,
                rawBlankTargets,
                minSell / demandWrapper,
                maxSell / demandWrapper,
                minBuy / supplyWrapper,
                maxBuy / supplyWrapper,
                state.classStockpileUtility,
                state.mode,
                state.mode < 0 ? state.excessUtility : (state.mode > 0 ? state.deficitUtility : 0f),
                state.pressureDenom,
                stateStartTargets.sellMult / demandWrapper,
                stateStartTargets.buyMult / supplyWrapper,
                stateExtremeTargets.sellMult / demandWrapper,
                stateExtremeTargets.buyMult / supplyWrapper);

        configureAoTDCalculator(
                commodity.getSupplyPrice(),
                rawTargets,
                rawBlankTargets,
                minSell / demandWrapper,
                maxSell / demandWrapper,
                minBuy / supplyWrapper,
                maxBuy / supplyWrapper,
                state.classStockpileUtility,
                state.mode,
                state.mode < 0 ? state.excessUtility : (state.mode > 0 ? state.deficitUtility : 0f),
                state.pressureDenom,
                stateStartTargets.sellMult / demandWrapper,
                stateStartTargets.buyMult / supplyWrapper,
                stateExtremeTargets.sellMult / demandWrapper,
                stateExtremeTargets.buyMult / supplyWrapper);

        commodity.getPlayerDemandPriceMod().unmodifyMult(AOTD_PRICE_MOD_ID);
        commodity.getPlayerSupplyPriceMod().unmodifyMult(AOTD_PRICE_MOD_ID);

        /*
         * V0 commodities bypass PriceCalculator in MarketAPI, so they cannot use
         * the dynamic curve. Keep only the initial visible band for them.
         */
        if (commodity.getSpec().getPriceVariability() == PriceVariability.V0) {
            commodity
                    .getPlayerDemandPriceMod()
                    .modifyMult(AOTD_PRICE_MOD_ID, finalTargets.sellMult);
            commodity.getPlayerSupplyPriceMod().modifyMult(AOTD_PRICE_MOD_ID, finalTargets.buyMult);
        }
    }

    private static float getMarketPriceWrapper(MarketAPI market, boolean playerSellingToMarket) {
        /*
         * This follows vanilla Market's PLAYER-visible path:
         * - demand price/player selling includes market.demandPriceMod first;
         * - supply price/player buying does not include market.supplyPriceMod in
         *   the final player-visible branch of Market#getSupplyPrice(..., true).
         */
        if (!playerSellingToMarket) {
            return 1f;
        }

        if (!(market instanceof Market vanillaMarket)) {
            return 1f;
        }

        float wrapped = vanillaMarket.getDemandPriceMod().computeEffective(1f);

        if (Float.isNaN(wrapped) || Float.isInfinite(wrapped) || wrapped <= 0f) {
            return 1f;
        }

        return wrapped;
    }

    private static void ensureAoTDPriceCalculators(AoTDCommodityOnMarket commodity) {
        if (!(commodity.getDemandPrice() instanceof EffectivePriceCalculator)) {
            ReflectionUtilis.setPrivateVariableFromSuperclass(
                    "demandPrice", commodity, new EffectivePriceCalculator(commodity));
        }

        if (!(commodity.getSupplyPrice() instanceof EffectivePriceCalculator)) {
            ReflectionUtilis.setPrivateVariableFromSuperclass(
                    "supplyPrice", commodity, new EffectivePriceCalculator(commodity));
        }
    }

    private static void configureAoTDCalculator(
            PriceCalculator calculator,
            AoTDPriceTargets targets,
            AoTDPriceTargets blankTargets,
            float minSell,
            float maxSell,
            float minBuy,
            float maxBuy,
            float neutralStockpileUtility,
            int officialStateMode,
            float officialStateUtility,
            float officialStatePressureDenom,
            float stateStartSellMult,
            float stateStartBuyMult,
            float stateExtremeSellMult,
            float stateExtremeBuyMult) {
        if (calculator instanceof EffectivePriceCalculator aotdCalculator) {
            aotdCalculator.setAoTDPriceModel(
                    targets.sellMult,
                    targets.buyMult,
                    blankTargets.sellMult,
                    blankTargets.buyMult,
                    minSell,
                    maxSell,
                    minBuy,
                    maxBuy,
                    AOTD_REFERENCE_TRADE_QUANTITY,
                    AOTD_CUSTOM_PRICE_RESPONSE,
                    AOTD_CUSTOM_PRICE_STOCKPILE_DENOM_MULT,
                    AOTD_CUSTOM_PRICE_DENOM_MAX_REFERENCE_MULT,
                    AOTD_MAX_RESELL_RETURN_MULT,
                    neutralStockpileUtility,
                    officialStateMode,
                    officialStateUtility,
                    officialStatePressureDenom,
                    stateStartSellMult,
                    stateStartBuyMult,
                    stateExtremeSellMult,
                    stateExtremeBuyMult);
        }
    }

    private static AoTDClassPriceState buildAoTDClassPriceState(
            MarketAPI market, List<CommodityOnMarket> sameClassCommodities) {
        AoTDClassPriceState state = new AoTDClassPriceState();
        String stateAnchorKey = getAoTDStateAnchorKey(sameClassCommodities);

        for (CommodityOnMarket commodity : sameClassCommodities) {
            float utility = Math.max(0.0001f, commodity.getUtilityOnMarket());

            if (commodity instanceof AoTDCommodityOnMarket aotdCommodity) {
                AoTDSupplyDemandData data = aotdCommodity.getSupplyDemandData();

                float stockUtility = Math.max(0f, aotdCommodity.getStockpile()) * utility;
                float rawDemandUtility = Math.max(0f, data.getTotalRawUnitsFromDemand()) * utility;

                state.classStockpileUtility += stockUtility;
                state.classRawDemandUtility += rawDemandUtility;

                /*
                 * getDeficitQuantity()/getExcessQuantity() are the CURRENT remaining
                 * state after local trade mods. getDef()/getExc() are the monthly
                 * base state and are kept only as the pressure anchor.
                 *
                 * This avoids the 8k excess -> buy all -> still 40c bug: once the
                 * remaining excess is 0, this state becomes blank, while the anchor
                 * still remembers the original 8k so partial draining moves linearly.
                 */
                float officialDeficit = Math.max(0f, aotdCommodity.getDef());
                float officialExcess = Math.max(0f, aotdCommodity.getExc());
                float currentDeficit = Math.max(0f, aotdCommodity.getDeficitQuantity());
                float currentExcess = Math.max(0f, aotdCommodity.getExcessQuantity());

                state.localTradeUtility +=
                        getAoTDLocalTradeQuantityForPricing(aotdCommodity) * utility;

                state.rawDeficitUtility += Math.max(officialDeficit, currentDeficit) * utility;
                state.rawExcessUtility += Math.max(officialExcess, currentExcess) * utility;

                if (currentDeficit > currentExcess && currentDeficit >= AOTD_MIN_STATE_AMOUNT) {
                    state.deficitUtility += currentDeficit * utility;
                } else if (currentExcess >= currentDeficit
                        && currentExcess >= AOTD_MIN_STATE_AMOUNT) {
                    state.excessUtility += currentExcess * utility;
                }
            } else {
                state.classStockpileUtility += Math.max(0f, commodity.getStockpile()) * utility;
            }
        }

        /*
         * State pressure denominator is the amount that has to be cleared, not
         * total raw demand. This makes excess/deficit prices move according to
         * how close the player is to draining the excess or filling the deficit.
         *
         * Example: 8k excess starts at floor price. If the player buys 6k, the
         * remaining 2k should be only 25% of the original pressure, so the buy
         * price climbs toward blank/base while still staying inside excess bounds.
         */
        float pressureDenom = AOTD_REFERENCE_TRADE_QUANTITY;

        /*
         * If getExcessQuantity()/getDeficitQuantity() and even getExc()/getDef()
         * are zero after local player trade, keep the last monthly state anchor
         * while the local trade displacement proves the player has interacted
         * with that state.
         *
         * This is the exact buy-all-excess roundtrip case:
         *   8k excess existed -> player buys all -> current excess is 0
         *   sell-back must still be priced as an excess market, not blank.
         */
        float storedDeficitAnchor = getAoTDStoredStatePressureAnchor(market, stateAnchorKey, 1);
        float storedExcessAnchor = getAoTDStoredStatePressureAnchor(market, stateAnchorKey, -1);
        boolean localPlayerBoughtFromMarket = state.localTradeUtility < -0.0001f;
        boolean localPlayerSoldToMarket = state.localTradeUtility > 0.0001f;

        if (state.rawExcessUtility <= 0.0001f
                && storedExcessAnchor > 0.0001f
                && localPlayerBoughtFromMarket) {
            state.rawExcessUtility = storedExcessAnchor;
        }
        if (state.rawDeficitUtility <= 0.0001f
                && storedDeficitAnchor > 0.0001f
                && localPlayerSoldToMarket) {
            state.rawDeficitUtility = storedDeficitAnchor;
        }

        boolean activeDeficit =
                state.deficitUtility > state.excessUtility
                        && state.deficitUtility >= AOTD_MIN_STATE_AMOUNT;
        boolean activeExcess =
                state.excessUtility >= state.deficitUtility
                        && state.excessUtility >= AOTD_MIN_STATE_AMOUNT;

        boolean anchoredDeficit =
                !activeDeficit
                        && !activeExcess
                        && state.rawDeficitUtility > state.rawExcessUtility
                        && state.rawDeficitUtility >= AOTD_MIN_STATE_AMOUNT;
        boolean anchoredExcess =
                !activeDeficit
                        && !activeExcess
                        && state.rawExcessUtility >= state.rawDeficitUtility
                        && state.rawExcessUtility >= AOTD_MIN_STATE_AMOUNT;

        if (activeDeficit || anchoredDeficit) {
            /*
             * Active deficit: getDeficitQuantity() is still above zero, so the
             * market should pay high sell prices according to remaining deficit.
             *
             * Anchored deficit: getDeficitQuantity() has been filled to zero, but
             * getDef()/AoTDExcDefData says this market was deficit-anchored for
             * this pricing window. In that state, sell prices return to blank,
             * but buying back from the same market must still use the deficit
             * markup curve via EffectivePriceCalculator.
             */
            state.hasDeficit = true;
            state.mode = 1;
            state.pressureDenom =
                    getAoTDStatePressureAnchor(
                            market,
                            stateAnchorKey,
                            state.mode,
                            Math.max(state.rawDeficitUtility, state.deficitUtility));
            state.classDemandUtility = state.classStockpileUtility + state.deficitUtility;
            state.pressure = aotdClamp(state.deficitUtility / state.pressureDenom, 0f, 1f);
        } else if (activeExcess || anchoredExcess) {
            /*
             * Active excess: getExcessQuantity() is still above zero, so buying
             * from the market should climb linearly from the excess floor toward
             * blank as the remaining excess falls.
             *
             * Anchored excess: getExcessQuantity() is zero after the player bought
             * the surplus, but getExc()/AoTDExcDefData still says this market was
             * oversupplied. Buy prices return to blank, while selling back into
             * this market must still use the low excess sell curve.
             *
             * This was the missing piece in v29: when current excess reached zero,
             * state.mode became blank, so the calculator received blank extreme
             * targets and could not apply the excess sell penalty even though the
             * monthly AoTD excess anchor still existed.
             */
            state.hasExcess = true;
            state.mode = -1;
            state.pressureDenom =
                    getAoTDStatePressureAnchor(
                            market,
                            stateAnchorKey,
                            state.mode,
                            Math.max(state.rawExcessUtility, state.excessUtility));
            state.classDemandUtility =
                    Math.max(1f, state.classStockpileUtility - state.excessUtility);
            state.pressure = aotdClamp(state.excessUtility / state.pressureDenom, 0f, 1f);
        } else {
            state.pressureDenom = pressureDenom;
            /*
             * Blank market: force demand == stockpile so the neutral curve remains
             * around base price. Stable market-specific variation is applied as
             * explicit buy/sell targets, not by faking deficit/excess.
             */
            state.mode = 0;
            state.classDemandUtility = Math.max(1f, state.classStockpileUtility);
            state.pressure = 0f;
        }

        return state;
    }

    private static float getAoTDLocalTradeQuantityForPricing(AoTDCommodityOnMarket commodity) {
        if (commodity == null) {
            return 0f;
        }

        float combined = commodity.getCombinedTradeModQuantity();
        if (Math.abs(combined) > 0.0001f) {
            return combined;
        }

        try {
            float soldToMarket = 0f;
            float boughtFromMarket = 0f;

            if (commodity.getTradeModPlus() != null) {
                soldToMarket += Math.abs(commodity.getTradeModPlus().getModifiedValue());
            }
            if (commodity.getTradeModMinus() != null) {
                boughtFromMarket += Math.abs(commodity.getTradeModMinus().getModifiedValue());
            }

            float directional = soldToMarket - boughtFromMarket;
            if (Math.abs(directional) > 0.0001f) {
                return directional;
            }

            if (commodity.getTradeMod() != null) {
                float trade = commodity.getTradeMod().getModifiedValue();
                if (Math.abs(trade) > 0.0001f) {
                    return trade;
                }
            }
        } catch (RuntimeException ignored) {
            /* Different decompiled/API paths may not expose all three mods. */
        }

        return 0f;
    }

    private static String getAoTDStateAnchorKey(List<CommodityOnMarket> sameClassCommodities) {
        if (sameClassCommodities == null || sameClassCommodities.isEmpty()) {
            return "unknown";
        }

        for (CommodityOnMarket commodity : sameClassCommodities) {
            if (commodity == null || commodity.getId() == null) continue;

            String demandClass =
                    Global.getSettings().getCommoditySpec(commodity.getId()).getDemandClass();
            if (demandClass != null && !demandClass.isEmpty()) {
                return demandClass;
            }
        }

        CommodityOnMarket first = sameClassCommodities.get(0);
        if (first != null && first.getId() != null) {
            return first.getId();
        }

        return "unknown";
    }

    private static float getAoTDStoredStatePressureAnchor(
            MarketAPI market, String stateAnchorKey, int mode) {
        if (market == null) {
            return 0f;
        }

        try {
            String key = AOTD_STATE_PRESSURE_ANCHOR_PREFIX + mode + "_" + stateAnchorKey;
            Object value = market.getMemoryWithoutUpdate().get(key);
            return value instanceof Number ? Math.max(0f, ((Number) value).floatValue()) : 0f;
        } catch (RuntimeException ignored) {
            return 0f;
        }
    }

    private static float getAoTDStatePressureAnchor(
            MarketAPI market, String stateAnchorKey, int mode, float currentUtility) {
        float safeCurrent = Math.max(0f, currentUtility);
        float fallback = Math.max(AOTD_REFERENCE_TRADE_QUANTITY, safeCurrent);

        if (market == null || safeCurrent <= 0f) {
            return fallback;
        }

        try {
            String key = AOTD_STATE_PRESSURE_ANCHOR_PREFIX + mode + "_" + stateAnchorKey;
            Object value = market.getMemoryWithoutUpdate().get(key);
            float stored =
                    value instanceof Number ? Math.max(0f, ((Number) value).floatValue()) : 0f;

            /*
             * The anchor is the largest active state amount seen this month/window.
             * This makes prices move linearly toward blank as excess/deficit is
             * actually cleared instead of re-normalizing 2k/2k back to full pressure
             * after the economy recalculates.
             */
            if (safeCurrent > stored || stored <= 0f) {
                stored = safeCurrent;
            }

            market.getMemoryWithoutUpdate().set(key, stored, 31f);
            return Math.max(AOTD_REFERENCE_TRADE_QUANTITY, stored);
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static AoTDPriceTargets getAoTDStateStartTargets(
            MarketAPI market,
            AoTDCommodityOnMarket commodity,
            AoTDClassPriceState state,
            AoTDPriceTargets blankTargets) {
        if (state.hasDeficit) {
            float start =
                    commodity.isIllegal()
                            ? AOTD_ILLEGAL_DEFICIT_CENTER_MIN
                            : AOTD_DEFICIT_CENTER_MIN;
            return new AoTDPriceTargets(start, start);
        }

        /* Excess starts from blank and moves toward the excess floor as pressure grows. */
        return blankTargets;
    }

    private static AoTDPriceTargets getAoTDStateExtremeTargets(
            MarketAPI market,
            AoTDCommodityOnMarket commodity,
            AoTDClassPriceState state,
            AoTDPriceTargets blankTargets) {
        if (state.hasDeficit) {
            float max = getDeficitCenterMax(commodity);
            return new AoTDPriceTargets(max, max / AOTD_MAX_RESELL_RETURN_MULT);
        }

        if (state.hasExcess) {
            return new AoTDPriceTargets(
                    AOTD_EXCESS_PRICE_FLOOR + AOTD_EXCESS_SELL_SPREAD, AOTD_EXCESS_PRICE_FLOOR);
        }

        return blankTargets;
    }

    private static AoTDPriceTargets getAoTDBlankPriceTargets(
            MarketAPI market, AoTDCommodityOnMarket commodity) {
        float buyRoll = aotdStablePriceRoll(market, commodity.getId() + "_buy");
        float sellRoll = aotdStablePriceRoll(market, commodity.getId() + "_sell");

        float blankBuy = aotdLerp(AOTD_NORMAL_BUY_MIN, AOTD_NORMAL_BUY_MAX, buyRoll);
        float blankSell = aotdLerp(AOTD_NORMAL_SELL_MIN, AOTD_NORMAL_SELL_MAX, sellRoll);

        return new AoTDPriceTargets(blankSell, blankBuy);
    }

    private static AoTDPriceTargets getAoTDPriceTargets(
            MarketAPI market, AoTDCommodityOnMarket commodity, AoTDClassPriceState state) {
        float buyRoll = aotdStablePriceRoll(market, commodity.getId() + "_buy");
        float sellRoll = aotdStablePriceRoll(market, commodity.getId() + "_sell");

        float blankBuy = aotdLerp(AOTD_NORMAL_BUY_MIN, AOTD_NORMAL_BUY_MAX, buyRoll);
        float blankSell = aotdLerp(AOTD_NORMAL_SELL_MIN, AOTD_NORMAL_SELL_MAX, sellRoll);

        if (state.hasDeficit) {
            float deficitMax = getDeficitCenterMax(commodity);
            float deficitStart =
                    commodity.isIllegal()
                            ? AOTD_ILLEGAL_DEFICIT_CENTER_MIN
                            : AOTD_DEFICIT_CENTER_MIN;

            float pressure = aotdClamp(state.pressure, 0f, 1f);
            float center = aotdLerp(deficitStart, deficitMax, pressure);

            /*
             * Keep both sides expensive in deficit. Cross-market profit remains possible
             * because excess/blank markets can still be cheap while this market buys high.
             */
            return new AoTDPriceTargets(center, center);
        }

        if (state.hasExcess) {
            float pressure = aotdClamp(state.pressure, 0f, 1f);

            float buy = aotdLerp(blankBuy, AOTD_EXCESS_PRICE_FLOOR, pressure);
            float sell =
                    aotdLerp(
                            blankSell, AOTD_EXCESS_PRICE_FLOOR + AOTD_EXCESS_SELL_SPREAD, pressure);

            return new AoTDPriceTargets(sell, buy);
        }

        return new AoTDPriceTargets(blankSell, blankBuy);
    }

    private static float getDeficitCenterMax(AoTDCommodityOnMarket commodity) {
        if (commodity.isIllegal()) {
            float roll =
                    aotdStablePriceRoll(
                            commodity.getMarket(), commodity.getId() + "_illegal_deficit_max");
            return aotdLerp(AOTD_ILLEGAL_DEFICIT_CENTER_MIN, AOTD_ILLEGAL_DEFICIT_CENTER_MAX, roll);
        }

        return AOTD_DEFICIT_CENTER_MAX;
    }

    private static void setModifiedValueWithFlatMod(
            MutableStat stat, String id, float targetValue) {
        stat.unmodifyFlat(id);
        float existingWithoutThisMod = stat.getModifiedValue();
        stat.modifyFlat(id, targetValue - existingWithoutThisMod);
    }

    private static float aotdStablePriceRoll(MarketAPI market, String commodityId) {
        int seed = appendHash(0, market.getId());
        seed = appendHash(31 * seed + '|', market.getName());
        seed = appendHash(31 * seed + '|', market.getFactionId());
        seed = appendHash(31 * seed + '|', commodityId);
        seed ^= (seed << 13);
        seed ^= (seed >>> 17);
        seed ^= (seed << 5);

        // The first 24 random bits produced by java.util.Random(seed).nextFloat().
        long next = ((seed ^ 0x5deece66dL) * 0x5deece66dL + 11) & ((1L << 48) - 1);
        return (next >>> 24) / (float) (1 << 24);
    }

    private static int appendHash(int hash, String value) {
        String text = String.valueOf(value);
        for (int i = 0; i < text.length(); i++) hash = 31 * hash + text.charAt(i);
        return hash;
    }

    private static float aotdLerp(float from, float to, float t) {
        return from + (to - from) * aotdClamp(t, 0f, 1f);
    }

    private static float aotdClamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static final class AoTDClassPriceState {
        float classDemandUtility;
        float classStockpileUtility;
        float classRawDemandUtility;

        /**
         * Original official state before local confirmed trade is applied. Used as pressure anchor.
         */
        float rawDeficitUtility;

        float rawExcessUtility;

        /** Remaining state after local confirmed trade is applied. Used as current pressure. */
        float deficitUtility;

        float excessUtility;

        /**
         * Signed local player trade in utility units: positive = sold to market, negative = bought
         * from market.
         */
        float localTradeUtility;

        float pressure;
        boolean hasDeficit;
        boolean hasExcess;

        /** -1 = excess, 0 = blank, 1 = deficit. */
        int mode = 0;

        float pressureDenom = AOTD_REFERENCE_TRADE_QUANTITY;
    }

    private static final class AoTDPriceTargets {
        final float sellMult;
        final float buyMult;

        AoTDPriceTargets(float sellMult, float buyMult) {
            this.sellMult = sellMult;
            this.buyMult = buyMult;
        }
    }

    private AoTDStableStructureEconomyTask structureEffects;

    private static void processMarketReapplyStageImpl(MarketAPI market) {
        if (market == null) return;

        AoTDRecipeCondition.ensure(market);
        market.reapplyConditions();

        AoTDIndustryData data = AoTDIndustryData.getInstance(market);
        data.checkForNewIndustries(market);
        for (Industry industry : market.getIndustries()) {
            if (!data.isPending(industry.getId())) {
                AoTDRecipeCondition.reapplyIndustry(industry);
            } else if (industry.getDemandReductionFromOther().getFlatStatMod(AoTDIndustryData.source) == null) {
                AoTDUpdateMarketAgainTask.applyPendingIndustrySuppression(industry);
            }
        }
    }

    public static void refreshMarketCommodityData(MarketAPI market) {
        tryRefreshMarketCommodityData(market);
    }

    public static boolean tryRefreshMarketCommodityData(MarketAPI market) {
        boolean live = MarketRegistry.lookupMarket(market.getId()) == market;
        if (live) {
            MarketRegistry.markDirty(market, MarketRegistry.DIRTY_VALUE_STATE | MarketRegistry.DIRTY_TRADE
                    | MarketRegistry.PRICE_WORK_MASK);
        }
        processMarketReapplyStageImpl(market);
        long generation = MarketRegistry.getMarketDirtyGeneration(market);
        if (AoTDSupplyDemandData.tryUpdateSupplyDemandDataAcrossMarket(market)
                != AoTDSupplyDemandData.RefreshStatus.READY) return false;
        for (CommodityOnMarketAPI commodity : market.getCommoditiesCopy()) {
            if (commodity instanceof AoTDCommodityOnMarket local) {
                local.getExcDefData().applyDeficitDueToSuddenChangeOfDemand(local);
            }
        }
        AoTDIndustryData industryData = AoTDIndustryData.getInstance(market);
        industryData.recordSupplyPublication(generation);
        if (live) MarketRegistry.commitMaterializedState(market, generation);
        return true;
    }

    /** Runtime-only memo for dormant demand classes; never serialized with the market. */
    public static final class InactivePriceState {
        private final Object[] identities;
        private final float[] values;
        private final String id, name, faction;

        private InactivePriceState(Market market, Object[] identities, float[] values) {
            this.identities = identities;
            this.values = values;
            id = market.getId(); name = market.getName(); faction = market.getFactionId();
        }

        static InactivePriceState capture(Market market, List<CommodityOnMarket> commodities) {
            // Check eligibility first; active classes allocate no snapshot.
            for (CommodityOnMarket base : commodities) {
                if (!(base instanceof AoTDCommodityOnMarket commodity)) return null;
                AoTDSupplyDemandData data = commodity.getSupplyDemandData();
                if (data.getTotalRawUnitsFromSupply() != 0 || data.getTotalRawUnitsFromDemand() != 0
                        || commodity.getMaxSupply() != 0 || commodity.getMaxDemand() != 0
                        || commodity.getDef() != 0 || commodity.getExc() != 0
                        || commodity.getDeficitQuantity() != 0 || commodity.getExcessQuantity() != 0
                        || !commodity.getTradeMod().getFlatMods().isEmpty()
                        || !commodity.getTradeModPlus().getFlatMods().isEmpty()
                        || !commodity.getTradeModMinus().getFlatMods().isEmpty()
                        || commodity.getTradeMod().getModifiedValue() != 0f
                        || commodity.getTradeModPlus().getModifiedValue() != 0f
                        || commodity.getTradeModMinus().getModifiedValue() != 0f) return null;
            }
            Object[] identities = new Object[commodities.size() * 6];
            float[] values = new float[commodities.size() * 10 + 1];

            values[0] = getMarketPriceWrapper(market, true);
            int i = 0, v = 1;
            for (CommodityOnMarket commodity : commodities) {
                CommoditySpecAPI specAPI = Global.getSettings().getCommoditySpec(commodity.getId());
                identities[i++] = commodity;
                identities[i++] = commodity.getDemand();
                identities[i++] = commodity.getDemandPrice();
                identities[i++] = commodity.getSupplyPrice();
                identities[i++] = specAPI;
                identities[i++] = specAPI.getPriceVariability();
                values[v++] = commodity.getStockpile();
                values[v++] = commodity.getUtilityOnMarket();
                values[v++] = commodity.getDemand().getDemand().getModifiedValue();
                values[v++] = commodity.getGreed().getModifiedValue();
                values[v++] = commodity.getPlayerDemandPriceMod().computeEffective(1f);
                values[v++] = commodity.getPlayerSupplyPriceMod().computeEffective(1f);
                values[v++] = commodity.isIllegal() ? 1f : 0f;
                values[v++] = specAPI.getPriceVariability() == PriceVariability.V0 ? 1f : 0f;
                values[v++] = specAPI.getBasePrice();
                values[v++] = specAPI.getUtility();
            }
            for (float value : values) if (!Float.isFinite(value)) return null;
            return new InactivePriceState(market, identities, values);
        }

        boolean matches(InactivePriceState other) {
            if (other == null || !Objects.equals(id, other.id)
                    || !Objects.equals(name, other.name)
                    || !Objects.equals(faction, other.faction)
                    || identities.length != other.identities.length
                    || !Arrays.equals(values, other.values)) return false;
            for (int i = 0; i < identities.length; i++) {
                if (identities[i] != other.identities[i]) return false;
            }
            return true;
        }
    }
}
