package data.kaysaar.aotd.tot.scripts.commoditydata;

import data.kaysaar.aotd.tot.compat.MarketRegistry;
import data.kaysaar.aotd.tot.scripts.economy.AoTDEconomySemanticBaseline;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.econ.CommodityOnMarketAPI;
import com.fs.starfarer.api.campaign.econ.CommoditySourceType;
import com.fs.starfarer.api.combat.MutableStat;
import com.fs.starfarer.campaign.econ.CommodityOnMarket;
import com.fs.starfarer.campaign.econ.Market;
import com.fs.starfarer.campaign.econ.reach.CommodityMarketData;
import com.fs.starfarer.campaign.econ.reach.MarketShareData;

import data.kaysaar.aotd.tot.scripts.trade.manager.AoTDTradeManager;

import java.util.Iterator;

public class AoTDCommodityMarketData extends CommodityMarketData {
    public AoTDCommodityMarketData(String commodityId, String econGroup) {
        super(commodityId, econGroup);

        try (AoTDEconomySemanticBaseline.Scope ignored =
                AoTDEconomySemanticBaseline.begin("commodity-market-data.constructor", null, commodityId)) {
            Iterator iter = Global.getSector().getEconomy().getMarketsInGroup(econGroup).iterator();
            while (iter.hasNext()) {
                Market market = (Market) iter.next();
                CommodityOnMarket commodityOnMarket  =  market.getCommodityData(commodityId);

                float stockPile = 0;
                if(commodityOnMarket instanceof AoTDCommodityOnMarket commodity){
                    AoTDSupplyDemandData data = commodity.getSupplyDemandData();
                    data.clearIndustryAllocation();
                    data.getAdditionalDemand().resetFilledAmounts();
                    stockPile += Math.max(data.getTotalRawUnitsFromDemand(), data.getTotalRawUnitsFromSupply());

                }
                if(stockPile>0 && commodityOnMarket instanceof  AoTDCommodityOnMarket aoTDCommodityOnMarket){
                    AoTDAvailableStat var40 = (AoTDAvailableStat) commodityOnMarket.getAvailableStat();
                    var40.unmodifyFlat(KEY_LOCAL);
                    var40.unmodifyFlat(KEY_SHORTAGE);
                    var40.unmodifyFlat(KEY_IMPORTS);
                    var40.unmodifyFlat(KEY_LOWACCESS);
                    for (String s : var40.getFlatMods().keySet()) {
                        if(s.equals("aotd_local"))continue;
                        MutableStat.StatMod modifier = var40.getFlatStatMod(s);
                        if (modifier.getValue() < 0) {
                            MutableStat stat = new MutableStat(-modifier.getValue());
                            // Read description after conversion, as before: custom scripts may mutate it.
                            int raw = aoTDCommodityOnMarket.getSupplyDemandData().getEconSpec().getCalculationScript().getRawUnitsFromDemand(stat, null, commodityId, null);
                            aoTDCommodityOnMarket.setDef(raw, 30, s, var40.getFlatStatMod(s).desc);
                        }
                    }
                    var40.unmodify();


                    updateLocalAvailability(aoTDCommodityOnMarket);
                    MarketShareData var33 = this.getMarketShareData(market);
                    var33.setSource(CommoditySourceType.LOCAL);
                }


            }
        }
        MarketRegistry.commodityDataCommitted();
    }

    public static void updateLocalAvailability(AoTDCommodityOnMarket commodity) {
        AoTDSupplyDemandData data = commodity.getSupplyDemandData();
        float cargo = Math.max(data.getTotalRawUnitsFromDemand(), data.getTotalRawUnitsFromSupply());
        cargo -= commodity.getDeficitQuantity();
        cargo += commodity.getExcessQuantity();
        int available = data.getAvailableOnThisMarket(cargo, commodity.getMarket(), commodity.getId());
        commodity.getAvailableStat().modifyFlat("aotd_local", available, "Ashes of the Domain Stockpile script");
    }

    @Override
    public int getExportIncome(CommodityOnMarketAPI commodityOnMarketAPI) {
        if(commodityOnMarketAPI instanceof AoTDCommodityOnMarket ){
            return AoTDTradeManager.getExportIncome(commodityOnMarketAPI);
        }
        return super.getExportIncome(commodityOnMarketAPI);
    }
}
