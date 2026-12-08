package data.kaysaar.aotd.tot.scripts.economy;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.FactionAPI;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.impl.campaign.ids.Factions;
import com.fs.starfarer.api.util.Misc;
import data.kaysaar.aotd.tot.scripts.trade.AoTDIsolationUtils;
import data.kaysaar.aotd.tot.plugins.AoTDCommodityEconSpecManager;
import data.kaysaar.aotd.tot.scripts.commoditydata.AoTDCommodityOnMarket;
import data.kaysaar.aotd.tot.scripts.commoditydata.AoTDSupplyDemandData;
import data.kaysaar.aotd.tot.scripts.trade.contracts.AoTDTradeContract;
import data.kaysaar.aotd.tot.scripts.trade.contracts.AoTDIsolatedColonySupplyContract;
import data.kaysaar.aotd.tot.scripts.trade.contracts.AoTDTradeContractManager;
import data.kaysaar.aotd.tot.scripts.trade.manager.AoTDTradeManager;
import data.kaysaar.aotd.tot.strings.AoTDTradeTags;

import data.kaysaar.aotd.tot.scripts.trade.history.FactionProductionData;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;


public class AoTDSectorProductionDemandDataUtils {
    private AoTDSectorProductionDemandDataUtils() {}

    private static final class Gross {
        int supply, demand;

        void add(int production, int consumption) {
            supply += production;
            demand += consumption;
        }
    }

    private static final class CommodityTotals {
        final Gross sector = new Gross();
        final Map<String, Gross> byFaction = new HashMap<>();
        final Gross empty = new Gross();
        int playerContracts, sectorContracts;

        void add(String faction, int supply, int demand) {
            sector.add(supply, demand);
            byFaction.computeIfAbsent(faction, id -> new Gross()).add(supply, demand);
        }

        Gross gross(String faction) {
            return Factions.NEUTRAL.equals(faction) ? sector : byFaction.getOrDefault(faction, empty);
        }

        int contractDemand(String faction) {
            if (Factions.PLAYER.equals(faction)) return playerContracts;
            if (Factions.NEUTRAL.equals(faction)) return sectorContracts;
            return 0;
        }

        // Percentage lines use all markets and subtract earlier non-isolated player contracts.
        // Before-contract demand for neutral refers to actual neutral-owned markets.
        int surplusBeforeContract(String faction) {
            return gross(faction).supply - byFaction.getOrDefault(faction, empty).demand
                    - (Factions.PLAYER.equals(faction) ? playerContracts : 0);
        }
    }

    public static final class HistoryTotals {
        private final Map<String, CommodityTotals> commodities = new LinkedHashMap<>();

        public FactionProductionData row(String faction, int month) {
            var production = new LinkedHashMap<String, Integer>();
            var demand = new LinkedHashMap<String, Integer>();
            commodities.forEach((id, totals) -> {
                Gross gross = totals.gross(faction);
                int consumption = gross.demand + totals.contractDemand(faction);
                if (gross.supply != 0) production.put(id, gross.supply);
                if (consumption != 0) demand.put(id, consumption);
            });
            return new FactionProductionData(month, production, demand);
        }
    }

    public static HistoryTotals captureHistory() {
        var history = new HistoryTotals();
        for (String id : AoTDTradeManager.getInstance().getPossibleCommoditiesDemandedOrSupplied()) {
            history.commodities.put(id, new CommodityTotals());
        }
        for (MarketAPI market : Global.getSector().getEconomy().getMarketsCopy()) {
            String faction = market.getFactionId();
            history.commodities.forEach((id, totals) -> {
                var data = AoTDCommodityOnMarket.getComMarketInstanceSave(market, id).getSupplyDemandData();
                totals.add(faction, data.getTotalRawUnitsFromSupply(), data.getTotalRawUnitsFromDemand());
            });
        }
        for (var contract : AoTDTradeContractManager.getInstance().getActiveContracts().values()) {
            if (contract.isExpired() || contract.isTerminated() || contract.isContractFrozen()
                    || contract instanceof AoTDIsolatedColonySupplyContract) continue;
            contract.getContractData().forEach((id, line) -> {
                CommodityTotals totals = history.commodities.get(id);
                if (totals == null) return;
                int units = line.getReqMonthlyFromTotals(id, contract.getId(), totals::surplusBeforeContract);
                totals.playerContracts += units;
                if (contract.isPrivate() || contract.isIssuedByPlayer()) totals.sectorContracts += units;
            });
        }
        return history;
    }

    public static int getTotalProductionForInterstellarTrade(String commodityId) {
        int production = 0;
        for (MarketAPI market : Global.getSector().getEconomy().getMarketsCopy()) {
            if (AoTDIsolationUtils.isIsolated(market)) continue;
            production += AoTDCommodityOnMarket.getComMarketInstanceSave(market, commodityId)
                    .getSupplyDemandData().getTotalRawUnitsFromSupply();
        }
        return production;
    }

    public static int getTotalDemandForInterstellarTrade(String commodityId) {
        int demand = 0;
        for (MarketAPI market : Global.getSector().getEconomy().getMarketsCopy()) {
            if (AoTDIsolationUtils.isIsolated(market)) continue;
            demand += AoTDCommodityOnMarket.getComMarketInstanceSave(market, commodityId)
                    .getSupplyDemandData().getTotalRawUnitsFromDemand();
        }
        return demand + getSectorContractDemand(commodityId);
    }

    public static int getTotalProductionFromSector(String commodityId) {
        int prod = 0;
        for (MarketAPI marketAPI : Global.getSector().getEconomy().getMarketsCopy()) {
            final AoTDCommodityOnMarket com = AoTDCommodityOnMarket.getComMarketInstanceSave(marketAPI,commodityId);
            prod += com.getSupplyDemandData().getTotalRawUnitsFromSupply();
        }
        return prod;
    }

    public static int getTotalProductionFromSectorOutsideOfFaction(String commodityId, String factionId) {
        int prod = 0;
        for (MarketAPI marketAPI : Global.getSector().getEconomy().getMarketsCopy()) {
            if (marketAPI.getFactionId().equals(factionId)) {
                continue;
            }
            final AoTDCommodityOnMarket com = AoTDCommodityOnMarket.getComMarketInstanceSave(marketAPI,commodityId);
            prod += com.getSupplyDemandData().getTotalRawUnitsFromSupply();
        }
        return prod;
    }

    public static float getPercentageOfSectorProduction(String commodityId, int amount) {
        final float total = getTotalProductionFromSector(commodityId);
        if (total <= 0f) return 0f;
        return amount / total;
    }

    public static float getProductionPercentageShareOfFaction(String commodityId, String factionId) {
        final float total = getTotalProductionFromSector(commodityId);
        if (total <= 0f) return 0f;
        return getTotalProductionFromFaction(commodityId,factionId) / total;
    }

    public static List<MarketAPI> getFactionMarketsProducers(String commodityId, String factionId) {
        final List<MarketAPI> marketsToTraverse = factionId.equals(Factions.NEUTRAL) ?
            Global.getSector().getEconomy().getMarketsCopy() : Misc.getFactionMarkets(factionId);

        final List<MarketAPI> result = new ArrayList<>(marketsToTraverse.size()/2); // optimistic size
        for (MarketAPI market : marketsToTraverse) {
            if (market.isHidden()) continue;
            final AoTDCommodityOnMarket com = AoTDCommodityOnMarket.getComMarketInstanceSave(market,commodityId);
            if (com != null && com.getSupplyDemandData().getTotalRawUnitsFromSupply() > 0) {
                result.add(market);
            }
        }

        result.sort((m1, m2) -> {
            final AoTDCommodityOnMarket c1 =  AoTDCommodityOnMarket.getComMarketInstanceSave(m1,commodityId);
            final AoTDCommodityOnMarket c2 =AoTDCommodityOnMarket.getComMarketInstanceSave(m2,commodityId);
            final int supply1 = c1.getSupplyDemandData().getTotalRawUnitsFromSupply();
            final int supply2 = c2.getSupplyDemandData().getTotalRawUnitsFromSupply();
            return Integer.compare(supply2, supply1);
        });

        return result;
    }

    public static List<MarketAPI> getFactionMarketsConsumers(String commodityId, String factionId) {
        final List<MarketAPI> marketsToTraverse = factionId.equals(Factions.NEUTRAL) ?
            Global.getSector().getEconomy().getMarketsCopy() : Misc.getFactionMarkets(factionId);

        final List<MarketAPI> result = new ArrayList<>(marketsToTraverse.size()/2); // optimistic size
        for (MarketAPI market : marketsToTraverse) {
            if (market.isHidden()) continue;
            final AoTDCommodityOnMarket com = AoTDCommodityOnMarket.getComMarketInstanceSave(market,commodityId);
            if (com != null && com.getSupplyDemandData().getTotalRawUnitsFromDemand() > 0) {
                result.add(market);
            }
        }

        result.sort((m1, m2) -> {
            final AoTDCommodityOnMarket c1 = AoTDCommodityOnMarket.getComMarketInstanceSave(m1,commodityId);
            final AoTDCommodityOnMarket c2 = AoTDCommodityOnMarket.getComMarketInstanceSave(m2,commodityId);
            final int demand1 = c1.getSupplyDemandData().getTotalRawUnitsFromDemand();
            final int demand2 = c2.getSupplyDemandData().getTotalRawUnitsFromDemand();
            return Integer.compare(demand2, demand1);
        });

        return result;
    }

    public static int getTotalProductionFromFaction(String commodityId, String factionId) {
        if(factionId.equals(Factions.NEUTRAL)) return getTotalProductionFromSector(commodityId);
        
        int prod = 0;
        for (MarketAPI marketAPI : Global.getSector().getEconomy().getMarketsCopy().stream().filter(x -> x.getFactionId().equals(factionId)).toList()) {
            final AoTDCommodityOnMarket com = AoTDCommodityOnMarket.getComMarketInstanceSave(marketAPI,commodityId);
            prod += com.getSupplyDemandData().getTotalRawUnitsFromSupply();
        }
        return prod;
    }

    public static int getTotalDemandFromFaction(String commodityId, String factionId) {
        if(factionId.equals(Factions.NEUTRAL)) return getTotalDemandFromSector(commodityId);
        
        int prod = 0;
        for (MarketAPI marketAPI : Global.getSector().getEconomy().getMarketsCopy().stream().filter(x -> x.getFactionId().equals(factionId)).toList()) {
            final AoTDCommodityOnMarket com =  AoTDCommodityOnMarket.getComMarketInstanceSave(marketAPI,commodityId);
            prod += com.getSupplyDemandData().getTotalRawUnitsFromDemand();
        }

        if (factionId.equals(Factions.PLAYER)) {
            for (AoTDTradeContract value : AoTDTradeContractManager.getInstance().getActiveContracts().values()) {
                if (value.isExpired() || value.isTerminated() || value.isContractFrozen()
                        || value instanceof AoTDIsolatedColonySupplyContract) continue;
                if (value.getContractData().containsKey(commodityId)) {
                    prod += value.getContractData().get(commodityId).getReqMonthly();
                }
            }
        }
        return prod;
    }

    public static int getTotalDemandFromFactionIgnoreContracts(String commodityId, String factionId) {
        int prod = 0;
        for (MarketAPI marketAPI : Global.getSector().getEconomy().getMarketsCopy().stream().filter(x -> x.getFactionId().equals(factionId)).toList()) {
            final AoTDCommodityOnMarket com =  AoTDCommodityOnMarket.getComMarketInstanceSave(marketAPI,commodityId);
            prod += com.getSupplyDemandData().getTotalRawUnitsFromDemand();
        }
        return prod;
    }

    public static int getTotalDemandFromFactionExcludingContracts(String commodityId, String factionId) {
        int prod = 0;
        for (MarketAPI marketAPI : Global.getSector().getEconomy().getMarketsCopy().stream().filter(x -> x.getFactionId().equals(factionId)).toList()) {
            final AoTDCommodityOnMarket com =  AoTDCommodityOnMarket.getComMarketInstanceSave(marketAPI,commodityId);
            prod += com.getSupplyDemandData().getTotalRawUnitsFromDemand();
        }
        return prod;
    }

    public static int getTotalDemandFromFactionTillContract(String commodityId, String factionId, String contract) {
        int prod = 0;
        for (MarketAPI marketAPI : Global.getSector().getEconomy().getMarketsCopy().stream().filter(x -> x.getFactionId().equals(factionId)).toList()) {
            final AoTDCommodityOnMarket com =  AoTDCommodityOnMarket.getComMarketInstanceSave(marketAPI,commodityId);
            prod += com.getSupplyDemandData().getTotalRawUnitsFromDemand();
        }

        if (factionId.equals(Factions.PLAYER)) {
            boolean initalizeBreakAfter = false;
            for (AoTDTradeContract value : AoTDTradeContractManager.getInstance().getActiveContracts().values()) {
                if (initalizeBreakAfter) break;
                if (value.isExpired() || value.isTerminated() || value.isContractFrozen()
                        || value instanceof AoTDIsolatedColonySupplyContract) continue;
                if (value.getId().equals(contract)) initalizeBreakAfter = true;

                if (value.getContractData().containsKey(commodityId)) {
                    prod += value.getContractData().get(commodityId).getReqMonthly();
                }
            }
            for (AoTDTradeContract value : AoTDTradeContractManager.getInstance().getCurrentlyGeneratedInBrowser().values()) {
                if (value.getId().equals(contract)) {
                    prod += value.getContractData().get(commodityId).getReqMonthly();
                    continue;
                }
                if(!value.itWasTaken()) continue;
                if (value.getContractData().containsKey(commodityId)) {
                    prod += value.getContractData().get(commodityId).getReqMonthly();
                }
            }
        }

        return prod;
    }

    public static int getTotalDemandFromFactionBeforeContract(String commodityId, String factionId, String contract) {
        int prod = 0;
        for (MarketAPI marketAPI : Global.getSector().getEconomy().getMarketsCopy().stream().filter(x -> x.getFactionId().equals(factionId)).toList()) {
            final AoTDCommodityOnMarket com =  AoTDCommodityOnMarket.getComMarketInstanceSave(marketAPI,commodityId);
            prod += com.getSupplyDemandData().getTotalRawUnitsFromDemand();
        }
        if (factionId.equals(Factions.PLAYER)) {
            for (AoTDTradeContract value : AoTDTradeContractManager.getInstance().getActiveContracts().values()) {
                if (value.isExpired() || value.isTerminated() || value.isContractFrozen()
                        || value instanceof AoTDIsolatedColonySupplyContract) continue;
                if (value.getId().equals(contract)) {
                    break;
                }
                if (value.getContractData().containsKey(commodityId)) {
                    prod += value.getContractData().get(commodityId).getReqMonthly();
                }
            }
        }

        return prod;
    }
    
    public static int getTotalDemandFromSectorExcludeContracts(String commodityId) {
        int prod = 0;
        for (MarketAPI marketAPI : Global.getSector().getEconomy().getMarketsCopy()) {
            final AoTDCommodityOnMarket com = AoTDCommodityOnMarket.getComMarketInstanceSave(marketAPI,commodityId);
            prod += com.getSupplyDemandData().getTotalRawUnitsFromDemand();
        }
        return prod;
    }

    public static int getTotalDemandFromSector(String commodityId) {
        int prod = 0;
        for (MarketAPI marketAPI : Global.getSector().getEconomy().getMarketsCopy()) {
            final AoTDCommodityOnMarket com =  AoTDCommodityOnMarket.getComMarketInstanceSave(marketAPI,commodityId);
            prod += com.getSupplyDemandData().getTotalRawUnitsFromDemand();
        }
        for (AoTDTradeContract value : AoTDTradeContractManager.getInstance().getActiveContracts().values()) {
            if (value.isExpired() || value.isTerminated() || value.isContractFrozen()
                        || value instanceof AoTDIsolatedColonySupplyContract) continue;
            if (value.isPrivate() || value.isIssuedByPlayer()) {
                if (value.getContractData().containsKey(commodityId)) {
                    prod += value.getContractData().get(commodityId).getReqMonthly();
                }
            }

        }
        return prod;
    }

    public static LinkedHashSet<FactionAPI> getFactionsInEconomy() {
        final LinkedHashSet<FactionAPI> factionAPIS = new LinkedHashSet<>();
        for (MarketAPI marketAPI : Global.getSector().getEconomy().getMarketsCopy()) {
            if (!marketAPI.isHidden()) factionAPIS.add(marketAPI.getFaction());
        }
        return factionAPIS;
    }

    public static int getTotalDemandFromSectorOutsideFromFactionIgnoreContracts(String commodityId, String factionId) {
        int prod = 0;
        for (MarketAPI marketAPI : Global.getSector().getEconomy().getMarketsCopy()) {
            if (marketAPI.getFaction().getId().equals(factionId)) continue;
            if (marketAPI.getCommodityData(commodityId) instanceof AoTDCommodityOnMarket com) {
                prod += com.getSupplyDemandData().getTotalRawUnitsFromDemand();
            }
        }
        return prod;
    }

    public static final class OutsideDemand {
        private final Map<String, Integer> deficits = new HashMap<>();
        private int total;

        public int outside(String faction) {
            return total - deficits.getOrDefault(faction, 0);
        }
    }

    public static OutsideDemand captureOutsideDemand(String commodity, List<MarketAPI> markets) {
        var visibleFactions = new LinkedHashSet<FactionAPI>();
        var gross = new CommodityTotals();
        var connected = new CommodityTotals();
        for (MarketAPI market : markets) {
            if (!market.isHidden()) visibleFactions.add(market.getFaction());
            var data = AoTDCommodityOnMarket.getComMarketInstanceSave(market, commodity).getSupplyDemandData();
            int supply = data.getTotalRawUnitsFromSupply();
            int demand = data.getTotalRawUnitsFromDemand();
            gross.add(market.getFactionId(), supply, demand);
            if (!AoTDIsolationUtils.isIsolated(market)) connected.add(market.getFactionId(), supply, demand);
        }
        for (var contract : AoTDTradeContractManager.getInstance().getActiveContracts().values()) {
            if (contract.isExpired() || contract.isTerminated() || contract.isContractFrozen()) continue;
            var line = contract.getContractData().get(commodity);
            if (line == null) continue;
            int units = line.getReqMonthlyFromTotals(commodity, contract.getId(), gross::surplusBeforeContract);
            if (!(contract instanceof AoTDIsolatedColonySupplyContract)) gross.playerContracts += units;
            connected.playerContracts += units;
            if (contract.isPrivate() || contract.isIssuedByPlayer()) connected.sectorContracts += units;
        }
        var result = new OutsideDemand();
        for (FactionAPI faction : visibleFactions) {
            String id = faction.getId();
            Gross marketTotals = connected.gross(id);
            int deficit = marketTotals.demand + connected.contractDemand(id) - marketTotals.supply;
            if (deficit > 0) {
                result.total += deficit;
                result.deficits.merge(id, deficit, Integer::sum);
            }
        }
        return result;
    }

    public static int getTotalEffectiveDemandFromSectorOutsideFromFactionIgnoreContracts(String commodityId, String factionId) {
        final List<MarketAPI> markets = Global.getSector().getEconomy().getMarketsCopy();

        final LinkedHashSet<FactionAPI> factions = new LinkedHashSet<>();
        for (MarketAPI market : markets) {
            if (!market.isHidden()) factions.add(market.getFaction());
        }
        final Set<String> countedFactionIds = new HashSet<>();
        boolean countsSector = false;
        for (FactionAPI faction : factions) {
            if (faction.getId().equals(factionId)) continue;
            if (faction.getId().equals(Factions.NEUTRAL)) countsSector = true;
            else countedFactionIds.add(faction.getId());
        }

        final Map<String, int[]> totals = new HashMap<>();
        int sectorProduction = 0;
        int sectorDemand = 0;
        for (MarketAPI market : markets) {
            if (AoTDIsolationUtils.isIsolated(market)) continue;
            final boolean counted = countedFactionIds.contains(market.getFactionId());
            if (!counted && !countsSector) continue;
            final AoTDSupplyDemandData data = AoTDCommodityOnMarket.getComMarketInstanceSave(market, commodityId).getSupplyDemandData();
            final int production = data.getTotalRawUnitsFromSupply();
            final int demand = data.getTotalRawUnitsFromDemand();
            if (countsSector) {
                sectorProduction += production;
                sectorDemand += demand;
            }
            if (counted) {
                final int[] factionTotals = totals.computeIfAbsent(market.getFactionId(), k -> new int[2]);
                factionTotals[0] += production;
                factionTotals[1] += demand;
            }
        }

        int effectiveDemand = 0;
        for (FactionAPI faction : factions) {
            final String id = faction.getId();
            if (id.equals(factionId)) continue;
            final int prod;
            final int dem;
            if (id.equals(Factions.NEUTRAL)) {
                prod = sectorProduction;
                dem = sectorDemand + getSectorContractDemand(commodityId);
            } else {
                final int[] factionTotals = totals.get(id);
                prod = factionTotals == null ? 0 : factionTotals[0];
                final int marketDemand = factionTotals == null ? 0 : factionTotals[1];
                dem = id.equals(Factions.PLAYER) ? marketDemand + getPlayerContractDemand(commodityId) : marketDemand;
            }
            final int effectiveDem = dem - prod;
            if (effectiveDem > 0) effectiveDemand += effectiveDem;
        }
        return effectiveDemand;
    }

    private static int getPlayerContractDemand(String commodityId) {
        int prod = 0;
        for (AoTDTradeContract value : AoTDTradeContractManager.getInstance().getActiveContracts().values()) {
            if (value.isExpired() || value.isTerminated() || value.isContractFrozen()) continue;
            if (value.getContractData().containsKey(commodityId)) {
                prod += value.getContractData().get(commodityId).getReqMonthly();
            }
        }
        return prod;
    }

    private static int getSectorContractDemand(String commodityId) {
        int prod = 0;
        for (AoTDTradeContract value : AoTDTradeContractManager.getInstance().getActiveContracts().values()) {
            if (value.isExpired() || value.isTerminated() || value.isContractFrozen()) continue;
            if (value.isPrivate() || value.isIssuedByPlayer()) {
                if (value.getContractData().containsKey(commodityId)) {
                    prod += value.getContractData().get(commodityId).getReqMonthly();
                }
            }

        }
        return prod;
    }

    public static int getTotalDemandFromSectorOutsideFromFaction(String commodityId, String factionId) {
        int prod = 0;
        for (MarketAPI marketAPI : Global.getSector().getEconomy().getMarketsCopy()) {
            if (marketAPI.getFaction().getId().equals(factionId)) continue;
            if (marketAPI.getCommodityData(commodityId) instanceof AoTDCommodityOnMarket com) {
                prod += com.getSupplyDemandData().getTotalRawUnitsFromDemand();
            }
        }
        if (!factionId.equals(Factions.PLAYER)) {
            for (AoTDTradeContract value : AoTDTradeContractManager.getInstance().getActiveContracts().values()) {
                if (value.isExpired() || value.isTerminated() || value.isContractFrozen()) continue;
                if (value.isPrivate() || value.isIssuedByPlayer()) {
                    if (value.getContractData().containsKey(commodityId)) {
                        prod += value.getContractData().get(commodityId).getReqMonthly();
                    }
                }

            }
        }


        return prod;
    }

    public static int getPriceForAmount(String commodityId, int amount) {
        return (int) (Global.getSettings().getCommoditySpec(commodityId).getBasePrice() * amount * AoTDCommodityEconSpecManager.getCutForCommodity(commodityId, false));
    }

    public static int getPriceForAmount(String commodityId, int amount, boolean internal) {
        return (int) (Global.getSettings().getCommoditySpec(commodityId).getBasePrice() * amount * AoTDCommodityEconSpecManager.getCutForCommodity(commodityId, internal));
    }

    public static int getPriceAmountTotalAroundSectorForFaction(String commodityId, int dem, int supply, String factionId) {
        final int demByFaction = getTotalDemandFromSectorOutsideFromFaction(commodityId, factionId);
        final int outsideDEm = dem - demByFaction;
        int extra = supply - dem;
        int original = getPriceForAmount(commodityId, outsideDEm);
        original += getPriceForAmount(commodityId, demByFaction, true);
        if (extra > 1 && !Global.getSettings().getCommoditySpec(commodityId).hasTag(AoTDTradeTags.AOTD_DOES_NOT_HAVE_EXCESS)) {
            extra /= 2;
            original += Math.round(getPriceForAmount(commodityId, extra) * AoTDTradeManager.multFromSellingExcess);
        }
        return original;
    }

    public static int getPriceAmountTotalAroundSector(String commodityId, int dem, int supply) {
        int extra = supply - dem;
        int original = getPriceForAmount(commodityId, dem);
        if (extra > 1 && !Global.getSettings().getCommoditySpec(commodityId).hasTag(AoTDTradeTags.AOTD_DOES_NOT_HAVE_EXCESS)) {
            extra /= 2;
            original += Math.round(getPriceForAmount(commodityId, extra) * AoTDTradeManager.multFromSellingExcess);
        }
        return original;
    }

    public static int getPercentageOfDemandFromSector(String commodityId, int amount) {
        return Math.round(((float) amount / getTotalDemandFromSector(commodityId)) * 100f);
    }
}