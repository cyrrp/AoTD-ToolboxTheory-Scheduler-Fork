package data.kaysaar.aotd.tot.scripts.submarket.nex;

import data.kaysaar.aotd.tot.scripts.submarket.aotd.AoTDStockpileCalculator;
import data.kaysaar.aotd.tot.scripts.submarket.aotd.AoTDLocalResourcesTooltipSnapshot;
import data.kaysaar.aotd.tot.strings.AoTDTradeTags;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CargoAPI;
import com.fs.starfarer.api.campaign.econ.CommodityOnMarketAPI;
import com.fs.starfarer.api.campaign.econ.CommoditySpecAPI;
import com.fs.starfarer.api.campaign.econ.MonthlyReport;
import com.fs.starfarer.api.combat.MutableStat;
import com.fs.starfarer.api.impl.campaign.ids.Strings;
import com.fs.starfarer.api.impl.campaign.shared.SharedData;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.util.Misc;
import data.kaysaar.aotd.tot.misc.AoTDToolboxMisc;
import data.kaysaar.aotd.tot.scripts.commoditydata.AoTDCommodityMarketData;
import data.kaysaar.aotd.tot.scripts.commoditydata.AoTDCommodityOnMarket;
import exerelin.campaign.submarkets.Nex_LocalResourcesSubmarketPlugin;

import java.util.*;

public class AoTDxNexLocalResourcesSubmarketPlugin extends Nex_LocalResourcesSubmarketPlugin {
    @Override
    public void addAndRemoveStockpiledResources(CommodityOnMarketAPI com, float amount, boolean withShortageCountering, boolean withDecreaseToLimit, boolean withCargoUpdate) {
        if (com.getCommodity().hasTag(AoTDTradeTags.AOTD_CUSTOM_SUBMARKET_HANDLE)) return;
        super.addAndRemoveStockpiledResources(com, amount, withShortageCountering, withDecreaseToLimit, withCargoUpdate);
    }

    private static final float STOCKPILE_ADVANCE_INTERVAL_DAYS = 0.05f;

    private transient boolean inAdvance;
    private transient float pendingStockpileAmount;
    private transient float nextStockpileAdvance;
    private transient boolean stockpileAdvanceStarted;
    private transient boolean pendingShortageCountering;
    private transient boolean pendingDecreaseToLimit;
    private transient boolean pendingCargoUpdate;
    private transient boolean perFrameStockpiles;

    @Override
    public void advance(float amount) {
        inAdvance = true;
        try {
            super.advance(amount);
        } finally {
            inAdvance = false;
        }
    }

    @Override
    public void addAndRemoveStockpiledResources(float amount, boolean withShortageCountering,
                                                boolean withDecreaseToLimit, boolean withCargoUpdate) {
        if (!inAdvance) {
            flushPendingStockpileAdvance();
            super.addAndRemoveStockpiledResources(amount, withShortageCountering, withDecreaseToLimit, withCargoUpdate);
            return;
        }
        if (perFrameStockpiles) {
            super.addAndRemoveStockpiledResources(amount, withShortageCountering, withDecreaseToLimit, withCargoUpdate);
            perFrameStockpiles = hasCounterableDeficit();
            if (!perFrameStockpiles) nextStockpileAdvance = STOCKPILE_ADVANCE_INTERVAL_DAYS * Global.getSector().getClock().getSecondsPerDay();
            return;
        }
        if (pendingStockpileAmount > 0f && (pendingShortageCountering != withShortageCountering
                || pendingDecreaseToLimit != withDecreaseToLimit || pendingCargoUpdate != withCargoUpdate)) {
            flushPendingStockpileAdvance();
        }
        pendingShortageCountering = withShortageCountering;
        pendingDecreaseToLimit = withDecreaseToLimit;
        pendingCargoUpdate = withCargoUpdate;
        pendingStockpileAmount += amount;
        if (pendingStockpileAmount >= nextStockpileAdvance) {
            final float interval = STOCKPILE_ADVANCE_INTERVAL_DAYS * Global.getSector().getClock().getSecondsPerDay();
            nextStockpileAdvance = stockpileAdvanceStarted ? interval : interval * (0.25f + 0.75f * (float) Math.random());
            stockpileAdvanceStarted = true;
            flushPendingStockpileAdvance();
        }
    }

    private boolean hasCounterableDeficit() {
        if (!market.isUseStockpilesForShortages()) return false;
        for (CommodityOnMarketAPI com : market.getCommoditiesCopy()) {
            if (com instanceof AoTDCommodityOnMarket commodity && commodity.getDeficitQuantity() > 0
                    && (cargo.getCommodityQuantity(com.getId()) > 0 || getStockpileLimit(commodity) > 0)) return true;
        }
        return false;
    }

    @Override
    public void commodityUpdated(String commodityId) {
        flushPendingStockpileAdvance();
        super.commodityUpdated(commodityId);
    }

    @Override
    public void updateCargoPrePlayerInteraction() {
        flushPendingStockpileAdvance();
        super.updateCargoPrePlayerInteraction();
    }

    private void flushPendingStockpileAdvance() {
        if (pendingStockpileAmount <= 0f) return;
        final float amount = pendingStockpileAmount;
        pendingStockpileAmount = 0f;
        super.addAndRemoveStockpiledResources(amount, pendingShortageCountering, pendingDecreaseToLimit, pendingCargoUpdate);
        perFrameStockpiles = hasCounterableDeficit();
    }

    @Override
    public int getStockpileLimit(CommodityOnMarketAPI com) {
        if (com instanceof AoTDCommodityOnMarket commodity) {
            return AoTDStockpileCalculator.getLocalResourcesLimit(commodity, commodity.getSupplyDemandData(),
                    stockpilingBonus, (int) getDeficitCountered(commodity));
        } else {
            return super.getStockpileLimit(com);
        }
    }

    @Override
    public int getEstimatedShortageCounteringCostPerMonth() {
        return (int) AoTDToolboxMisc.getStockpileCost(market);
    }

    public float getDeficitCountered(AoTDCommodityOnMarket commodity){
        float countered = 0;
        for (Map.Entry<String, MutableStat.StatMod> entry : commodity.getExcDefData().deficit.getFlatMods().entrySet()) {
            if(entry.getKey().contains("aotd_shortage_counter")){
                countered += Math.abs(entry.getValue().value);
            }
        }
        return countered;
    }
    @Override
    protected boolean doShortageCountering(CommodityOnMarketAPI com, float amount, boolean withShortageCountering) {
        if (com instanceof AoTDCommodityOnMarket commodity) {

            float curr = cargo.getCommodityQuantity(commodity.getId());
            float drawAmount = Math.min(curr,commodity.getDeficitQuantity());
            if (drawAmount > 0 && withShortageCountering&&curr>0) {
                float free = left.getCommodityQuantity(com.getId());
                free = Math.min(drawAmount, free);
                left.removeCommodity(com.getId(), free);
                cargo.removeCommodity(com.getId(), drawAmount);
                commodity.getExcDefData().setDeficit((int) -drawAmount,commodity,30,"aotd_shortage_counter_"+Misc.genUID());
                AoTDCommodityMarketData.updateLocalAvailability(commodity);
                drawAmount -= free;
                if (market.isPlayerOwned() && drawAmount > 0) {
                    MonthlyReport report = SharedData.getData().getCurrentReport();
                    MonthlyReport.FDNode node = report.getCounterShortageNode(market);

                    CargoAPI tooltipCargo = (CargoAPI) node.custom2;
                    float addToTooltipCargo = drawAmount;
                    float q = tooltipCargo.getCommodityQuantity(com.getId()) + addToTooltipCargo;
                    if (q < 1) {
                        addToTooltipCargo = 1f; // add at least 1 unit or it won't do anything
                    }
                    tooltipCargo.addCommodity(com.getId(), addToTooltipCargo);

                    float unitPrice = (int) getStockpilingUnitPrice(commodity.getSpec(), true);
                    //node.upkeep += unitPrice * addAmount;

                    MonthlyReport.FDNode comNode = report.getNode(node, com.getId());

                    CommoditySpecAPI spec = com.getCommodity();
                    comNode.icon = spec.getIconName();
                    comNode.upkeep += unitPrice * drawAmount;
                    comNode.custom = com;

                    if (comNode.custom2 == null) {
                        comNode.custom2 = 0f;
                    }
                    comNode.custom2 = (Float)comNode.custom2 + drawAmount;

                    float qty = Math.max(1, (Float) comNode.custom2);
                    qty = (float) Math.ceil(qty);
                    comNode.name = spec.getName() + " " + Strings.X + Misc.getWithDGS(qty);
                    comNode.tooltipCreator = report.getMonthlyReportTooltip();
                }
                return true;
            } else {
                return false;
            }
        } else {
            return false;
        }
    }

    @Override
    protected void createTooltipAfterDescription(TooltipMakerAPI tooltip, boolean expanded) {
        AoTDLocalResourcesTooltipSnapshot.render(this, tooltip, this::getStockpileLimitForTooltip);
    }



    private int getStockpileLimitForTooltip(CommodityOnMarketAPI commodity) {
        if (commodity instanceof AoTDCommodityOnMarket aoTDCommodity) {
            Integer snapshot =
                    AoTDLocalResourcesTooltipSnapshot.peekAoTDStockpileLimit(
                            aoTDCommodity, stockpilingBonus);
            if (snapshot != null) return snapshot;
        }
        return getStockpileLimit(commodity);
    }
}
