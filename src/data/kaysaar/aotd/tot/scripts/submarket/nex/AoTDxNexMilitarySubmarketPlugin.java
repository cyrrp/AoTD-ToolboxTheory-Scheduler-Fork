package data.kaysaar.aotd.tot.scripts.submarket.nex;

import data.kaysaar.aotd.tot.scripts.submarket.aotd.AoTDStockpileCalculator;
import data.kaysaar.aotd.tot.strings.AoTDTradeTags;

import com.fs.starfarer.api.campaign.econ.CommodityOnMarketAPI;
import exerelin.campaign.submarkets.Nex_MilitarySubmarketPlugin;


public class AoTDxNexMilitarySubmarketPlugin extends Nex_MilitarySubmarketPlugin {
    @Override
    public void addAndRemoveStockpiledResources(CommodityOnMarketAPI com, float amount, boolean withShortageCountering, boolean withDecreaseToLimit, boolean withCargoUpdate) {
        if (com.getCommodity().hasTag(AoTDTradeTags.AOTD_CUSTOM_SUBMARKET_HANDLE)) return;
        super.addAndRemoveStockpiledResources(com, amount, withShortageCountering, withDecreaseToLimit, withCargoUpdate);
    }
    @Override
    public int getStockpileLimit(CommodityOnMarketAPI com) {
        return AoTDStockpileCalculator.getLegalMarketStockpileLimit(
                com, market, submarket.getSpecId());
    }
}
