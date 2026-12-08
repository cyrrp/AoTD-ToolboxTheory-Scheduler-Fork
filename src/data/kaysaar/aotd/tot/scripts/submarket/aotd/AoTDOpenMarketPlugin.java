package data.kaysaar.aotd.tot.scripts.submarket.aotd;

import data.kaysaar.aotd.tot.strings.AoTDTradeTags;

import com.fs.starfarer.api.campaign.econ.CommodityOnMarketAPI;
import com.fs.starfarer.api.impl.campaign.submarkets.OpenMarketPlugin;

public class AoTDOpenMarketPlugin extends OpenMarketPlugin {
    @Override
    public void addAndRemoveStockpiledResources(CommodityOnMarketAPI com, float amount, boolean withShortageCountering, boolean withDecreaseToLimit, boolean withCargoUpdate) {
        if (com.getCommodity().hasTag(AoTDTradeTags.AOTD_CUSTOM_SUBMARKET_HANDLE)) return;
        super.addAndRemoveStockpiledResources(com, amount, withShortageCountering, withDecreaseToLimit, withCargoUpdate);
    }
    @Override
    public int getStockpileLimit(CommodityOnMarketAPI com) {
        return getStockPileToolbox(com);
    }

    /** Compatibility entry point used by the price table for the live open-market limit. */
    public static int getStockPileToolbox(CommodityOnMarketAPI com) {
        return AoTDStockpileCalculator.getBaseStockpileLimit(com);
    }
}
