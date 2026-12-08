package data.kaysaar.aotd.tot.scripts.submarket.aotd;

import data.kaysaar.aotd.tot.strings.AoTDTradeTags;

import com.fs.starfarer.api.campaign.CargoAPI;
import com.fs.starfarer.api.campaign.econ.CommodityOnMarketAPI;
import com.fs.starfarer.api.campaign.econ.CommoditySpecAPI;
import com.fs.starfarer.api.campaign.econ.MonthlyReport;
import com.fs.starfarer.api.combat.MutableStat;
import com.fs.starfarer.api.impl.campaign.ids.Strings;
import com.fs.starfarer.api.impl.campaign.shared.SharedData;
import com.fs.starfarer.api.impl.campaign.submarkets.LocalResourcesSubmarketPlugin;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.util.Misc;
import data.kaysaar.aotd.tot.misc.AoTDToolboxMisc;
import data.kaysaar.aotd.tot.scripts.commoditydata.AoTDCommodityMarketData;
import data.kaysaar.aotd.tot.scripts.commoditydata.AoTDCommodityOnMarket;

import java.util.*;

public class AoTDLocalResourcesSubmarketPlugin extends LocalResourcesSubmarketPlugin {
    @Override
    public void addAndRemoveStockpiledResources(CommodityOnMarketAPI com, float amount, boolean withShortageCountering, boolean withDecreaseToLimit, boolean withCargoUpdate) {
        if (com.getCommodity().hasTag(AoTDTradeTags.AOTD_CUSTOM_SUBMARKET_HANDLE)) return;
        super.addAndRemoveStockpiledResources(com, amount, withShortageCountering, withDecreaseToLimit, withCargoUpdate);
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
