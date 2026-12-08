package data.kaysaar.aotd.tot.ui.core.onhover;

import com.fs.starfarer.api.campaign.econ.CommodityOnMarketAPI;
import data.kaysaar.aotd.tot.misc.AoTDToolboxMisc;
import data.kaysaar.aotd.tot.scripts.commoditydata.AoTDCommodityOnMarket;
import java.util.*;

public class IncomeSortTest {
    public static void verify(List<CommodityOnMarketAPI> commodities) {
        var reference = new ArrayList<>(commodities);
        reference.sort((a,b) -> AoTDToolboxMisc.getExpectedMonthlyIncomeFromCommodity((AoTDCommodityOnMarket)b)
                - AoTDToolboxMisc.getExpectedMonthlyIncomeFromCommodity((AoTDCommodityOnMarket)a));
        var estimates = new IdentityHashMap<AoTDCommodityOnMarket, IncomePanelOnHover.CommodityIncome>();
        var actual = IncomePanelOnHover.sortedCommodityIncome(commodities, estimates);
        if (estimates.size() != commodities.size()) throw new AssertionError("one estimate per commodity");
        var reused = IncomePanelOnHover.sortedCommodityIncome(commodities, estimates);
        for (int i = 0; i < actual.size(); i++) {
            if (reused.get(i) != actual.get(i)) throw new AssertionError("estimate was recomputed");
        }
        if (reference.size() != actual.size()) throw new AssertionError();
        for (int i = 0; i < reference.size(); i++) {
            var com = (AoTDCommodityOnMarket)reference.get(i);
            var row = actual.get(i);
            if (row.guaranteed() != AoTDToolboxMisc.getGuaranteedExportIncome(com)
                    || row.external() != AoTDToolboxMisc.getSpeculatedExportIncome(com)
                    || row.contracts() != AoTDToolboxMisc.getSpeculatedExportIncomeFromContracts(com)
                    || row.expected() != AoTDToolboxMisc.getExpectedMonthlyIncomeFromCommodity(com))
                throw new AssertionError("sorted income for " + com.getId());
        }
        System.out.println("PASS tooltip: saved sort keys and all 3 displayed components match original comparator order");
    }
}
