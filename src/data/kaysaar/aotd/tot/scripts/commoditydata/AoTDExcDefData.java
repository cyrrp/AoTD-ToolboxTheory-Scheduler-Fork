package data.kaysaar.aotd.tot.scripts.commoditydata;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.econ.CommoditySpecAPI;
import com.fs.starfarer.api.combat.MutableStat;
import com.fs.starfarer.api.combat.MutableStatWithTempMods;
import com.fs.starfarer.api.impl.campaign.ids.Commodities;
import com.fs.starfarer.api.impl.campaign.ids.Submarkets;
import com.fs.starfarer.api.impl.campaign.submarkets.LocalResourcesSubmarketPlugin;
import data.kaysaar.aotd.tot.scripts.trade.AoTDIsolationUtils;
import data.kaysaar.aotd.tot.scripts.economy.AoTDEconomy;
import data.kaysaar.aotd.tot.scripts.economy.AoTdMainWorkTask2;
import data.kaysaar.aotd.tot.scripts.submarket.aotd.AoTDLocalResourcesSubmarketPlugin;
import data.kaysaar.aotd.tot.scripts.trade.manager.AoTDTradeManager;
import data.kaysaar.aotd.tot.strings.AoTDTradeTags;

import java.util.LinkedHashSet;
import java.util.Map;

public class AoTDExcDefData {


    public MutableStatWithTempMods excess = new MutableStatWithTempMods(0f);
    public MutableStatWithTempMods deficit = new MutableStatWithTempMods(0f);
    private transient AoTDAvailableStat owner;

    void bindOwner(AoTDAvailableStat owner) {
        this.owner = owner;
    }

    public void addTimedTradeModifier(boolean isExcess, float days, String source, String desc, float amount) {
        (isExcess ? excess : deficit).addTemporaryModFlat(days, source, desc, amount);
        if (owner != null) owner.refreshTemporalWork();
    }

    public void removeTimedTradeModifier(boolean isExcess, String source) {
        (isExcess ? excess : deficit).removeTemporaryMod(source);
        if (owner != null) owner.refreshTemporalWork();
    }

    public float recordedDemandFromNonPendingThisMonth = 0f;
    public int deficitConsequtiveMonths = 0;
    public void recordDemandForThisMonth(AoTDCommodityOnMarket commodity){
        this.recordedDemandFromNonPendingThisMonth = commodity.getSupplyDemandData().getTotalRawUnitsFromDemand();
    }

    public int stockPileRecordedWhenEventHappened = 0;

    public int getDeficitConsequtiveMonths() {
        return deficitConsequtiveMonths;
    }

    public int getExcess() {
        return excess.getModifiedInt();
    }
    public static final String ISOLATION_TRADE_ID = "aotd_isolation_trade";

    public void clearIsolationTrade() {
        deficit.unmodify(ISOLATION_TRADE_ID);
        excess.unmodify(ISOLATION_TRADE_ID);
    }

    public void applyIsolationTrade(int deficitAmt, int excessAmt, AoTDCommodityOnMarket com) {
        removeTimedTradeModifier(false, EXT_TRADE_ID);
        removeTimedTradeModifier(true, EXT_TRADE_ID);
        removeTimedTradeModifier(false, DEF_FROM_NEW_IND);
        clearIsolationTrade();
        if (deficitAmt > 0) {
            deficit.modifyFlat(ISOLATION_TRADE_ID, deficitAmt, "Unmet demand due to system isolation.");
        }
        if (excessAmt > 0 && !com.getSpec().hasTag(AoTDTradeTags.AOTD_DOES_NOT_HAVE_EXCESS)) {
            excess.modifyFlat(ISOLATION_TRADE_ID, excessAmt, "Cannot be sold outside this isolated star system.");
        }
    }

    public static final String EXT_TRADE_ID = "aotd_ext_trade";
    public static final String DEF_FROM_NEW_IND = "aotd_new_ind_demand";
    public void clearExternalTrade(AoTDCommodityOnMarket commodity) {
        collectTradeSurplus(commodity);
        clearPreviousTradeModifiers();
    }

    public void collectTradeSurplus(AoTDCommodityOnMarket commodity) {
        int excessFromTrade = commodity.getExcessQuantityFromTrade();
        if(excessFromTrade>0){
            try {
                if (commodity.getMarket() != null && commodity.getMarket().getMemoryWithoutUpdate() != null) {
                    commodity.getMarket().getMemoryWithoutUpdate().set(
                            EffectivePriceCalculator.LOCAL_PLAYER_TRADE_MEMORY_PREFIX + commodity.getId(),
                            Math.max(1f, excessFromTrade * Math.max(0.0001f, commodity.getUtilityOnMarket())),
                            31f
                    );
                }
            } catch (Throwable ignored) {
            }

            if(commodity.getMarket().hasSubmarket(Submarkets.LOCAL_RESOURCES)){
                if(commodity.getMarket().getSubmarket(Submarkets.LOCAL_RESOURCES).getCargo()!=null){
                    if (!commodity.getSpec().isMeta() && !commodity.getSpec().hasTag(AoTDTradeTags.AOTD_CUSTOM_SUBMARKET_HANDLE)) {
                        commodity.getMarket().getSubmarket(Submarkets.LOCAL_RESOURCES).getCargo().addCommodity(commodity.getId(),commodity.getExcessQuantity());
                    }
                    commodity.getTradeMod().unmodify();
                    commodity.getTradeModPlus().unmodify();
                    commodity.getTradeModMinus().unmodify();
                }
            }
        }
    }

    public void clearPreviousTradeModifiers() {
        if(deficit.getModifiedValue()>0){
            deficitConsequtiveMonths++;
        }
        else{
            deficitConsequtiveMonths = 0;
        }
        removeTimedTradeModifier(false, EXT_TRADE_ID);
        LinkedHashSet<String>toRemove = new LinkedHashSet<>();
        for (Map.Entry<String, MutableStat.StatMod> flatMod : deficit.getFlatMods().entrySet()) {
            if(flatMod.getKey().contains("aotd_shortage_counter")){
                toRemove.add(flatMod.getKey());
            }
        }
        toRemove.forEach(x->removeTimedTradeModifier(false, x));
        removeTimedTradeModifier(false, DEF_FROM_NEW_IND);
        removeTimedTradeModifier(true, EXT_TRADE_ID);
    }

    public void applyExternalTrade(int deficitAmt, int excessAmt, float days, AoTDCommodityOnMarket com) {
        if (AoTDIsolationUtils.isIsolated(com.getMarket())) {
            applyIsolationTrade(deficitAmt, excessAmt, com);
            return;
        }
        clearIsolationTrade();
        if (deficitAmt > 0) addTimedTradeModifier(false, days, EXT_TRADE_ID,"Unable to import due to Global Deficit.", deficitAmt);
        else removeTimedTradeModifier(false, EXT_TRADE_ID);

        if (excessAmt > 0) {
            if(com.getSpec().hasTag(AoTDTradeTags.AOTD_DOES_NOT_HAVE_EXCESS)){
                return;
            }
            else{
                if(com.getSpec().hasTag(AoTDTradeTags.AOTD_NO_ONE_BUYS_OUTSIDE)){
                    addTimedTradeModifier(true, days, EXT_TRADE_ID,"Unable to export due to Global Excess.", excessAmt);
                }
                else{
                    int soldMax = excessAmt/2;
                    AoTDTradeManager.getInstance().getMarketData(com.getMarket()).addExtraSold(com.getSpec().getId(),soldMax);
                    addTimedTradeModifier(true, days, EXT_TRADE_ID,"Unable to export due to Global Excess.", soldMax);

                }


            }


        }

        else removeTimedTradeModifier(true, EXT_TRADE_ID);
    }

    /** Compatibility entry point for non-price callers. */
    public void applyDeficitDueToSuddenChangeOfDemand(AoTDCommodityOnMarket commodity) {
        commitPreparedSuddenDemandUpdate(prepareDeficitDueToSuddenChangeOfDemand(commodity));
    }



    /** Adds/refreshes a temporary excess mod. */
    public void setExcess(int excessAmount, AoTDCommodityOnMarket commodity, float days, String id) {
        addTimedTradeModifier(true, days, id,"Unable to export due to Global Excess.", excessAmount);
    }

    public int getDeficit() {
        return deficit.getModifiedInt();
    }

    /** Adds/refreshes a temporary deficit mod. */
    public void setDeficit(int deficitAmount, AoTDCommodityOnMarket commodity, float days, String id) {
        addTimedTradeModifier(false, days, id,"Unable to import due to Global Deficit.", deficitAmount);
    }

    public int setstockPileRecordedWhenEventHappened(int stockPile) {
        return stockPileRecordedWhenEventHappened;
    }

    /** Clears ALL mods (use carefully). */
    public void reset() {
        deficit.unmodifyFlat(EXT_TRADE_ID);
        excess.unmodify(EXT_TRADE_ID);
    }

    public void resetDeficit() {
        deficit.unmodify();
    }

    public void resetExcess() {
        excess.unmodify();
    }



    public int getStockPileRecordedWhenEventHappened() {
        return stockPileRecordedWhenEventHappened;
    }

    public int getEffectiveDeficit(AoTDCommodityOnMarket commodity) {
        return (int) Math.max(0, deficit.getModifiedInt()-excess.getModifiedInt());
    }

    public int getEffectiveExcess(AoTDCommodityOnMarket commodity) {
        return (int) Math.max(0, excess.getModifiedInt()-deficit.getModifiedInt());
    }

    public void advance(float days) {
        excess.advance(days);
        deficit.advance(days);
        if (owner != null) owner.refreshTemporalWork();
    }


    /**
     * Builds the sudden-demand change without mutating the live commodity. The price pipeline
     * carries this proposal with the snapshot and only applies it after the work ticket has passed
     * generation validation.
     */
    public PreparedSuddenDemandUpdate prepareDeficitDueToSuddenChangeOfDemand(
            AoTDCommodityOnMarket commodity) {
        int currentDemand =
                commodity
                        .getSupplyDemandData()
                        .getDemandExceptPendingIndustries(commodity.getMarket());
        int recorded = (int) recordedDemandFromNonPendingThisMonth;

        boolean isolated = AoTDIsolationUtils.isIsolated(commodity.getMarket());
        boolean recordOnly = !isolated && (
                AoTDEconomy.runningPrePlayerEconomy
                        || (!commodity.getMarket().isPlayerOwned()
                                && Global.getSector().getClock().getMonth() <= 3
                                && Global.getSector().getClock().getCycle() <= 206));

        int oldModifier = getFlatModifierInt(deficit, DEF_FROM_NEW_IND);
        int nextModifier = oldModifier;
        boolean replaceModifier = false;
        if (!recordOnly) {
            int diff = currentDemand - recorded;
            nextModifier = isolated ? 0 : Math.max(0, diff);
            replaceModifier = true;
        }

        int projectedDeficitRaw = deficit.getModifiedInt();
        if (replaceModifier) {
            projectedDeficitRaw = projectedDeficitRaw - oldModifier + nextModifier;
        }
        int projectedEffectiveDeficit = Math.max(0, projectedDeficitRaw - excess.getModifiedInt());
        int projectedEffectiveExcess = Math.max(0, excess.getModifiedInt() - projectedDeficitRaw);

        return new PreparedSuddenDemandUpdate(
                this,
                recordOnly ? currentDemand : recorded,
                nextModifier,
                replaceModifier,
                projectedEffectiveDeficit,
                projectedEffectiveExcess);
    }


    /** Applies a previously prepared change after generation validation. */
    public void commitPreparedSuddenDemandUpdate(PreparedSuddenDemandUpdate prepared) {
        if (prepared == null || prepared.owner != this) {
            throw new IllegalArgumentException(
                    "Prepared sudden-demand update belongs to another owner");
        }
        recordedDemandFromNonPendingThisMonth = prepared.recordedDemand;
        if (!prepared.replaceModifier) return;
        if (prepared.modifierAmount > 0) {
            addTimedTradeModifier(false,
                    31, DEF_FROM_NEW_IND, "Sudden surge of demand", prepared.modifierAmount);
        } else {
            removeTimedTradeModifier(false, DEF_FROM_NEW_IND);
        }
    }


    private static int getFlatModifierInt(MutableStat stat, String modifierId) {
        MutableStat.StatMod mod = stat.getFlatMods().get(modifierId);
        return mod == null ? 0 : Math.round(mod.value);
    }


    public static final class PreparedSuddenDemandUpdate {
        private final AoTDExcDefData owner;
        public final int recordedDemand;
        public final int modifierAmount;
        public final boolean replaceModifier;
        public final int projectedEffectiveDeficit;
        public final int projectedEffectiveExcess;

        private PreparedSuddenDemandUpdate(
                AoTDExcDefData owner,
                int recordedDemand,
                int modifierAmount,
                boolean replaceModifier,
                int projectedEffectiveDeficit,
                int projectedEffectiveExcess) {
            this.owner = owner;
            this.recordedDemand = recordedDemand;
            this.modifierAmount = modifierAmount;
            this.replaceModifier = replaceModifier;
            this.projectedEffectiveDeficit = projectedEffectiveDeficit;
            this.projectedEffectiveExcess = projectedEffectiveExcess;
        }
    }
}
