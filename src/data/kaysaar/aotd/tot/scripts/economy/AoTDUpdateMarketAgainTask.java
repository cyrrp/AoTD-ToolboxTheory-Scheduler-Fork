package data.kaysaar.aotd.tot.scripts.economy;

import com.fs.starfarer.api.campaign.econ.MutableCommodityQuantity;
import com.fs.starfarer.api.combat.MutableStat;
import com.fs.starfarer.api.impl.campaign.econ.impl.BaseIndustry;
import data.kaysaar.aotd.tot.conditions.AoTDRecipeCondition;
import data.kaysaar.aotd.tot.conditions.AoTDToolboxFoodProd;
import data.kaysaar.aotd.tot.industries.AoTDBaseIndustry;
import data.kaysaar.aotd.tot.recipes.AoTDIndustryRecipeManager;
import data.kaysaar.aotd.tot.recipes.AoTDIndustryRecipePlugin;
import java.util.LinkedHashMap;
import java.util.Map;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.campaign.econ.Economy;
import com.fs.starfarer.campaign.econ.reach.UpdateMarketsAgainTask;
import data.kaysaar.aotd.tot.compat.MarketRegistry;
import data.kaysaar.aotd.tot.scripts.commoditydata.AoTDSupplyDemandData;
import java.util.ArrayList;
import java.util.List;

/**
 * Finalizes one market's authoritative AoTD state after the price phase.
 *
 * <p>The optimized path removes the unconditional second reconciliation pass. Industry
 * apply/unapply is now executed only for pending/active transitions; a full local supply/demand
 * refresh is performed only when such a transition changed the materialized industry state.
 */
public class AoTDUpdateMarketAgainTask extends UpdateMarketsAgainTask {

    public static final String INITIAL_STAGE_DESC = "AoTD economy initial stage";
    private static final int REDUCTION = 10000;

    private List<MarketAPI> markets;
    private final MarketAPI singleMarket;

    private int marketIndex = 0;
    private boolean done = false;

    public AoTDUpdateMarketAgainTask(Economy economy) {
        super(economy);
        this.markets = new ArrayList<>(economy.getMarkets());
        this.singleMarket = null;
    }

    public AoTDUpdateMarketAgainTask(Economy economy, MarketAPI singleMarket) {
        super(economy);
        this.markets = null;
        this.singleMarket = singleMarket;
    }

    @Override
    public void doNextBatch() {
        if (isDone()) return;

        if (singleMarket != null) {
            processMarket(singleMarket);
            done = true;
            return;
        } else if (markets == null) {
            markets = Global.getSector().getEconomy().getMarketsCopy();
        }

        if (marketIndex >= markets.size()) {
            done = true;
            return;
        }

        processMarket(markets.get(marketIndex));
        marketIndex++;
        if (marketIndex >= markets.size()) done = true;
    }

    private static void processMarket(MarketAPI market) {
        if (market == null) return;
        long generation = MarketRegistry.getMarketDirtyGeneration(market);
        if (!MarketRegistry.needsMaterializedReconciliation(market)) {
            AoTDEconomySemanticBaseline.operation("update-market-again.skipped-current-market", market);
            return;
        }

        final AoTDIndustryData data = AoTDIndustryData.getInstance(market);
        boolean desiredStateChanged;
        try (AoTDEconomySemanticBaseline.Scope ignored =
                AoTDEconomySemanticBaseline.beginMarketMutation(
                        "update-market-again.detect-industry-state", market, "authoritative-state-refresh")) {
            AoTDEconomySemanticBaseline.operation("industry-data.check-new-industries", market);
            desiredStateChanged = data.checkForNewIndustriesAndReport(market);
        }

        List<Industry> industries = new ArrayList<>(market.getIndustries());
        boolean conditionsReapplied = false;
        for (Industry industry : industries) {
            if (data.needsReconciliation(industry.getId())) {
                try (AoTDEconomySemanticBaseline.Scope ignored =
                        AoTDEconomySemanticBaseline.beginMarketMutation(
                                "update-market-again.reapply-conditions",
                                market,
                                "transition-only")) {
                    AoTDEconomySemanticBaseline.operation(
                            "market.reapplyConditions.transition-only", market);
                    market.reapplyConditions();
                }
                conditionsReapplied = true;

                // Conditions supplied by other mods may add or remove industries.
                // Refresh both the desired-state map and the traversal snapshot
                // after the callback so its live ArrayList is never iterated while
                // it is being structurally modified.
                desiredStateChanged |= data.checkForNewIndustriesAndReport(market);
                industries = new ArrayList<>(market.getIndustries());
                break;
            }
        }

        ArrayList<String> reconciledIndustryIds = new ArrayList<>();
        for (Industry industry : industries) {
            String industryId = industry.getId();
            if (!data.needsReconciliation(industryId)) continue;

            try (AoTDEconomySemanticBaseline.Scope ignored =
                    AoTDEconomySemanticBaseline.beginMarketMutation(
                            "update-market-again.reconcile-industry", market, industryId)) {
                if (data.isPending(industryId)) {
                    AoTDEconomySemanticBaseline.operation("industry.pending-suppression", market);
                    applyPendingIndustrySuppression(industry);
                } else {
                    AoTDEconomySemanticBaseline.operation("industry.restore-active", market);
                    restoreIndustry(industry);
                }
                reconciledIndustryIds.add(industryId);
            }
        }

        boolean authoritativeRefreshReady = true;
        if (conditionsReapplied || !reconciledIndustryIds.isEmpty() || desiredStateChanged) {
            authoritativeRefreshReady = refreshAuthoritativeSupplyDemand(market);
        } else {
            AoTDEconomySemanticBaseline.operation(
                    "update-market-again.reconciliation-skipped-unchanged", market);
        }

        // Applying/unapplying industries and publishing supply/demand are one logical market
        // transition. Keep desired transitions pending when BaseIndustry maps are temporarily not
        // ready so the next scheduler pass repeats the idempotent materialization and snapshot.
        if (authoritativeRefreshReady) {
            for (String industryId : reconciledIndustryIds) {
                data.markReconciled(industryId);
            }
            MarketRegistry.commitMaterializedState(market, generation);
        } else {
            AoTDEconomySemanticBaseline.operation(
                    "update-market-again.materialized-not-ready", market);
        }

        // Trade inputs are captured only after ImmigrationTask. Publishing here
        // would expose a pre-growth snapshot to the same iteration's global cut.
        AoTDEconomySemanticBaseline.operation(
                "update-market-again.trade-snapshot-deferred-post-immigration", market);
    }
    private static boolean refreshAuthoritativeSupplyDemand(MarketAPI market) {
        long generation = MarketRegistry.getMarketDirtyGeneration(market);
        if (AoTDSupplyDemandData.tryUpdateSupplyDemandDataAcrossMarket(market)
                != AoTDSupplyDemandData.RefreshStatus.READY) return false;
        AoTDIndustryData.getInstance(market).recordSupplyPublication(generation);
        return true;
    }

    public static void applyPendingIndustrySuppression(Industry industry) {
        industry.getSupplyBonusFromOther().modifyFlat(
                AoTDIndustryData.source, -getReduction(), INITIAL_STAGE_DESC
        );
        industry.getDemandReductionFromOther().modifyFlat(
                AoTDIndustryData.source, getReduction(), INITIAL_STAGE_DESC
        );
        industry.getSupplyBonus().modifyFlat(AoTDIndustryData.source, -getReduction(), INITIAL_STAGE_DESC);
        industry.getDemandReduction().modifyFlat(AoTDIndustryData.source, getReduction(), INITIAL_STAGE_DESC);
        AoTDEconomySemanticBaseline.operation("industry.apply.pending", 1L);
        industry.apply();
        AoTDEconomySemanticBaseline.operation("industry.unapply.pending", 1L);
        AoTDIndustryRecipePlugin recipe = AoTDIndustryRecipeManager.getInstance().getActiveRecipe(industry);
        if (recipe == null || !(industry instanceof BaseIndustry base)) {
            industry.unapply();
            return;
        }
        boolean direct = AoTDIndustryRecipePlugin.supportsDirectRecipes(industry);
        Map<String, MutableStat> demand = new LinkedHashMap<>();
        Map<String, MutableStat> exactDemand = new LinkedHashMap<>();
        try {
            if (!direct || !industry.isFunctional()) {
                if (recipe.doesFullyOverrideIndustry()) recipe.cancelIndustryEffects(industry);
                recipe.applyRecipeToIndustry(base);
            }
            for (MutableCommodityQuantity entry : AoTDSupplyDemandData.getDemandEntries(industry, true)) {
                if (!entry.getQuantity().isUnmodified() || entry.getQuantity().getBaseValue() != 0f) {
                    demand.put(entry.getCommodityId(), entry.getQuantity().createCopy());
                }
            }
            if (industry instanceof AoTDBaseIndustry exact) {
                exact.getExactDemand().forEach((id, stat) -> exactDemand.put(id, stat.createCopy()));
            }
        } finally {
            if (!direct) {
                recipe.unapplyIndustryEffects(base);
            }
            industry.unapply();
        }
        demand.forEach((id, saved) -> {
            MutableStat quantity = industry.getDemand(id).getQuantity();
            quantity.unmodify();
            quantity.setBaseValue(saved.getBaseValue());
            quantity.applyMods(saved);
        });
        if (industry instanceof AoTDBaseIndustry exact) {
            exact.getExactDemand().clear();
            exact.getExactDemand().putAll(exactDemand);
        }
    }

    public static void restoreIndustry(Industry industry) {
        industry.getSupplyBonusFromOther().unmodifyFlat(AoTDIndustryData.source);
        industry.getDemandReductionFromOther().unmodifyFlat(AoTDIndustryData.source);
        industry.getSupplyBonus().unmodifyFlat(AoTDIndustryData.source);
        industry.getDemandReduction().unmodifyFlat(AoTDIndustryData.source);
        if (!AoTDIndustryRecipePlugin.supportsDirectRecipes(industry)
                && AoTDIndustryRecipeManager.getInstance().getActiveRecipe(industry) != null) {
            AoTDRecipeCondition.reapplyIndustry(industry);
            return;
        }
        AoTDEconomySemanticBaseline.operation("industry.unapply.active", 1L);
        industry.unapply();
        AoTDEconomySemanticBaseline.operation("industry.apply.active", 1L);
        industry.apply();
        AoTDToolboxFoodProd.refreshFoodBonus(industry);
    }

    public static int getReduction() {
        return REDUCTION;
    }

    @Override
    public boolean isDone() {
        return done;
    }
}
