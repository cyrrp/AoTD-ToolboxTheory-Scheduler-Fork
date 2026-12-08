package data.kaysaar.aotd.tot.scripts.economy;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.campaign.*;
import com.fs.starfarer.api.campaign.econ.*;
import com.fs.starfarer.api.combat.StatBonus;
import com.fs.starfarer.api.util.Misc;
import com.fs.starfarer.campaign.econ.Market;
import data.kaysaar.aotd.tot.misc.AoTDToolboxMisc;
import data.kaysaar.aotd.tot.plugins.*;
import data.kaysaar.aotd.tot.scripts.commoditydata.*;
import data.kaysaar.aotd.tot.scripts.trade.contracts.*;
import data.kaysaar.aotd.tot.scripts.trade.history.FactionCycleProductionData;
import data.kaysaar.aotd.tot.scripts.trade.manager.AoTDTradeManager;
import data.kaysaar.aotd.tot.scripts.trade.models.AoTDMarketData;
import data.kaysaar.aotd.tot.ui.core.onhover.IncomeSortTest;
import java.util.*;

import static data.kaysaar.aotd.tot.scripts.economy.SparseTradeCaptureTest.*;

public class TradePanelEquivalenceTest {
    static final List<String> goods = List.of("ore", "food", "zero", "same");
    static final List<MarketAPI> markets = new ArrayList<>();
    static final Map<String,FactionAPI> factions = new LinkedHashMap<>();
    static int sectorCopies, dataReads;

    static class Colony extends Market {
        String id;
        FactionAPI owner;
        MarketAPI view;
        StarSystemAPI system;
        StatBonus access;
        Map<String,Good> stock;
        Colony() { super(null,null,0,null); }
        @Override public String getId() { return id; }
        @Override public String getFactionId() { return owner.getId(); }
        @Override public boolean isPlayerOwned() { return "player".equals(getFactionId()); }
        @Override public StarSystemAPI getStarSystem() { return system; }
        @Override public boolean hasSpaceport() { return true; }
        @Override public StatBonus getAccessibilityMod() { return access; }
        @Override public Good getCommodityData(String id) { return stock.get(id); }
        @Override public List<CommodityOnMarketAPI> getAllCommodities() { return new ArrayList<>(stock.values()); }
    }

    static class Good extends AoTDCommodityOnMarket {
        Colony market;
        String id;
        CommoditySpecAPI spec;
        AoTDSupplyDemandData data;
        Good() { super(null, null); }
        @Override public Market getMarket() { return market; }
        @Override public String getId() { return id; }
        @Override public CommoditySpecAPI getSpec() { return spec; }
        @Override public boolean isSupplyLegal() { return true; }
        @Override public boolean isDemandLegal() { return true; }
        @Override public AoTDSupplyDemandData getSupplyDemandData() { dataReads++; return data; }
        @Override public AoTDSupplyDemandData peekSupplyDemandData() { return data; }
    }

    static Colony colony(String owner, boolean hidden, boolean isolated, int supply, int demand) throws Exception {
        Colony m = (Colony) allocate(Colony.class);
        m.id = "market" + markets.size();
        m.owner = factions.computeIfAbsent(owner, id -> mock(FactionAPI.class, (method,a) -> id));
        m.system = isolated ? mock(StarSystemAPI.class, (method,args) -> method.equals("hasTag")) : null;
        m.stock = new LinkedHashMap<>();
        m.access = new StatBonus();
        m.access.modifyFlat("base", 1f);
        m.view = mock(MarketAPI.class, (method,args) -> switch(method) {
            case "getId" -> m.id;
            case "getFactionId" -> owner;
            case "getFaction" -> m.owner;
            case "isPlayerOwned" -> m.isPlayerOwned();
            case "getStarSystem" -> m.system;
            case "isHidden" -> hidden;
            case "getCommodityData" -> m.stock.get(args[0]);
            case "getAccessibilityMod" -> m.access;
            case "hasSpaceport" -> true;
            default -> throw new AssertionError(method);
        });
        markets.add(m.view);
        for (String id : goods) {
            Good g = (Good) allocate(Good.class);
            g.market = m;
            g.id = id;
            g.spec = mock(CommoditySpecAPI.class, (method,args) -> switch(method) {
                case "getId" -> id;
                case "getBasePrice" -> 11.75f;
                default -> null;
            });
            g.data = new AoTDSupplyDemandData(id);
            if (!id.equals("zero")) {
                g.data.supply = id.equals("food") ? demand : supply;
                g.data.demand = id.equals("food") ? supply : demand;
            }
            m.stock.put(id, g);
        }
        var md = new AoTDMarketData(m);
        AoTDTradeManager.getInstance().getFactionTradeData(owner).getTradeData().put(m.id, md);
        return m;
    }

    static AoTDTradeContract contract(String id, String owner, int units) {
        var c = new AoTDTradeContract(id,null,owner,4);
        c.addContractData("ore",units,.7f);
        AoTDTradeContractManager.getInstance().addContract(c);
        return c;
    }

    static void history() {
        sectorCopies = dataReads = 0;
        var snapshot = AoTDSectorProductionDemandDataUtils.captureHistory();
        require(sectorCopies == 1 && dataReads == markets.size() * goods.size());
        for (String id : factions.keySet()) {
            var cycle = new FactionCycleProductionData(id);
            cycle.doEndOfMonth(12, snapshot);
            var row = cycle.getProductionFromMonth(12);
            var expectedSupply = new LinkedHashMap<String,Integer>();
            var expectedDemand = new LinkedHashMap<String,Integer>();
            var trade = AoTDTradeManager.getInstance().getFactionTradeData(id);
            for (String good : goods) {
                int supply = trade.getFactionSupply(good), demand = trade.getFactionDemand(good);
                if (supply != 0) expectedSupply.put(good, supply);
                if (demand != 0) expectedDemand.put(good, demand);
            }
            require(row.getMonth() == 12);
            require(List.copyOf(row.getProduction().entrySet()).equals(List.copyOf(expectedSupply.entrySet())));
            require(List.copyOf(row.getDemand().entrySet()).equals(List.copyOf(expectedDemand.entrySet())));
        }
        var beforeOrders = snapshot.row("neutral", 12);
        Good ore = (Good) markets.get(0).getCommodityData("ore");
        ore.data.supply += 9;
        require(beforeOrders.getProduction().get("ore") + 9 ==
                AoTDSectorProductionDemandDataUtils.getTotalProductionFromFaction("ore", "neutral"));
        ore.data.supply -= 9;
        System.out.println("PASS history: all sparse ordered rows match original faction helpers, 1 market copy, "
                + markets.size() * goods.size() + " commodity reads");
    }

    static void detail() {
        for (String good : goods) {
            var outside = AoTDSectorProductionDemandDataUtils.captureOutsideDemand(good,markets);
            for (String owner : factions.keySet()) {
                require(outside.outside(owner) == AoTDSectorProductionDemandDataUtils
                        .getTotalEffectiveDemandFromSectorOutsideFromFactionIgnoreContracts(good,owner));
                int expected = 0;
                for (FactionAPI f : AoTDToolboxMisc.getFactionsInEconomy()) {
                    if (!owner.equals("neutral") && !owner.equals(f.getId())) continue;
                    for (MarketAPI market : Misc.getFactionMarkets(f)) {
                        var com = (Good) market.getCommodityData(good);
                        expected += AoTDToolboxMisc.getExpectedMonthlyIncomeFromCommodity(com);
                    }
                }
                sectorCopies = 0;
                require(AoTDToolboxMisc.getExpectedCommodityIncomeForFaction(good,owner) == expected);
                require(sectorCopies == 1);
            }
        }
        System.out.println("PASS commodity detail: all outside demands and faction/sector earnings match, 1 market copy per view");
    }

    public static void main(String[] args) throws Exception {
        Global.setSettings(mock(SettingsAPI.class, (method,a) -> switch(method) {
            case "getBoolean" -> false;
            case "getInt" -> 0;
            case "getFloat" -> 0f;
            case "getColor" -> java.awt.Color.WHITE;
            default -> null;
        }));
        var persistent = new HashMap<String,Object>();
        var economy = mock(EconomyAPI.class, (method,a) -> switch(method) {
            case "getMarketsCopy" -> { sectorCopies++; yield new ArrayList<>(markets); }
            case "getMarket" -> markets.stream().filter(m -> m.getId().equals(a[0])).findFirst().orElse(null);
            default -> throw new AssertionError(method);
        });
        var clock = mock(CampaignClockAPI.class, (method,a) -> method.equals("getCycle") ? 208 : 5);
        Global.setSector(mock(SectorAPI.class, (method,a) -> switch(method) {
            case "getPersistentData" -> persistent;
            case "getEconomy" -> economy;
            case "getClock" -> clock;
            case "getPlayerFaction" -> factions.get("player");
            case "getFaction" -> factions.get(a[0]);
            default -> throw new AssertionError(method);
        }));
        for (String id : goods) {
            AoTDTradeManager.getInstance().recordPossibleCommodity(id);
            AoTDCommodityEconSpecManager.specs.put(id,new AoTDCommodityEconSpec(id,1,1,"",.25f,.6f));
        }
        Colony home = colony("player",false,false,61,6);
        Colony isolated = colony("player",true,true,13,27);
        colony("neutral",false,false,5,7);
        colony("exporter",false,false,25,4);
        colony("importer",false,false,3,37);
        colony("importer",true,false,1,19);
        colony("hidden-only",true,false,2,41);
        factions.put("absent",mock(FactionAPI.class, (method,a) -> "absent"));
        contract("foreign","exporter",7);
        contract("private",null,5);
        contract("frozen","player",80).setFrozen(true);
        var terminated = new AoTDTradeContract("terminated",null,"player",4) {
            @Override public boolean isTerminated() { return true; }
        };
        terminated.addContractData("ore",100,.5f);
        AoTDTradeContractManager.getInstance().addContract(terminated);
        var expired = new AoTDTradeContract("expired",null,"player",0);
        expired.addContractData("food",99,.5f);
        AoTDTradeContractManager.getInstance().addContract(expired);
        var supply = new AoTDIsolatedColonySupplyContract(isolated.view);
        supply.addContractData("ore",17,.1f);
        AoTDTradeContractManager.getInstance().addContract(supply);
        contract("percentage","player",0).addContractData("ore",.5f,.7f);
        contract("percentage2","player",0).addContractData("ore",.5f,.7f);
        contract("neutralPercent","neutral",0).addContractData("ore",.25f,.7f);
        var suspended = contract("suspended","exporter",60);
        suspended.getContractData().get("ore").setSuspended(true);
        history();
        AoTDTradeContractManager.getInstance().ensurePredictionsUpToDate();
        detail();
        IncomeSortTest.verify(home.getAllCommodities());
    }
}
