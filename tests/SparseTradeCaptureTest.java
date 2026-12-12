package data.kaysaar.aotd.tot.scripts.economy;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.campaign.econ.*;
import com.fs.starfarer.api.campaign.rules.MemoryAPI;
import com.fs.starfarer.api.combat.MutableStat;
import com.fs.starfarer.api.combat.StatBonus;
import com.fs.starfarer.api.impl.campaign.econ.impl.BaseIndustry;
import data.kaysaar.aotd.tot.compat.MarketRegistry;
import data.kaysaar.aotd.tot.compat.SchedulerBridge;
import data.kaysaar.aotd.tot.industries.AoTDBaseIndustry;
import data.kaysaar.aotd.tot.plugins.*;
import data.kaysaar.aotd.tot.scripts.commoditydata.*;
import data.kaysaar.aotd.tot.scripts.trade.models.AoTDMarketData;
import java.lang.reflect.Proxy;
import java.util.*;

public class SparseTradeCaptureTest {
    private static final List<String> calls = new ArrayList<>();
    private static boolean reference;
    private static final AoTDBaseDemSupCalc legacy = new AoTDBaseDemSupCalc() {};
    private static final AoTDBaseDemSupCalc standard = new AoTDBaseDemSupCalc();

    static final class Custom extends AoTDBaseDemSupCalc {
        @Override public int getRawUnitsFromDemand(MutableStat s, MarketAPI m, String id, Industry industry) {
            require(m == null);
            calls.add("custom demand " + id + " " + industry.getId());
            return s.getModifiedInt() + 7;
        }
        @Override public int getRawUnitsFromSupply(MutableStat s, MarketAPI m, String id, Industry industry) {
            require(m == null);
            calls.add("custom supply " + id + " " + industry.getId());
            return s.getModifiedInt() + 2;
        }
    }

    static final class Exact extends AoTDBaseIndustry {
        int demandReads, supplyReads;
        Exact(String name) {
            id = name;
            tooltipPreview = true;
        }
        @Override protected void applyIndustry() {}
        @Override public MutableCommodityQuantity getDemand(String id) { demandReads++; return super.getDemand(id); }
        @Override public MutableCommodityQuantity getSupply(String id) { supplyReads++; return super.getSupply(id); }
        int keys() { return demand.size() + supply.size(); }
    }

    // Only the RC10 campaign constructor needs a running game. All quantity and conversion code is real.
    static final class Commodity extends AoTDCommodityOnMarket {
        String id;
        AoTDAvailableStat available;
        Commodity() { super(null, null); }
        @Override public String getId() { return id; }
        @Override public AoTDAvailableStat getAoTDAvailableStat() { return available; }
        static Commodity create(String id) throws Exception {
            Commodity c = (Commodity) allocate(Commodity.class);
            c.id = id;
            c.available = new AoTDAvailableStat(0);
            c.getSupplyDemandDataWithoutRefresh();
            return c;
        }
    }

    static Object allocate(Class<?> type) throws Exception {
        var f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return ((sun.misc.Unsafe) f.get(null)).allocateInstance(type);
    }

    interface Answer { Object get(String method, Object[] args) throws Throwable; }
    static <T> T mock(Class<T> type, Answer answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy,m,args) -> {
            if (m.getName().equals("hashCode")) return System.identityHashCode(proxy);
            if (m.getName().equals("equals")) return proxy == args[0];
            return answer.get(m.getName(), args);
        }));
    }

    static final class Fixture {
        final Exact first = new Exact("one"), second = new Exact("two");
        final List<Commodity> goods = new ArrayList<>();
        final StatBonus access = new StatBonus();
        int industryPasses;
        String marketId = "test";
        final MarketAPI market;
        Fixture(boolean custom) throws Exception {
            MemoryAPI memory = mock(MemoryAPI.class, (method,args) -> method.equals("getBoolean") ? false : null);
            market = mock(MarketAPI.class, (method,args) -> switch (method) {
                case "getId" -> marketId;
                case "getFactionId" -> "independent";
                case "isPlayerOwned" -> false;
                case "getMemoryWithoutUpdate" -> memory;
                case "getAllCommodities" -> goods;
                case "getIndustries" -> { industryPasses++; yield List.of(first, second); }
                case "getAccessibilityMod" -> access;
                case "hasSpaceport" -> true;
                case "getStarSystem" -> null;
                default -> throw new AssertionError(method);
            });
            access.modifyFlat("base", 0.75f);
            for (String id : List.of("ore","pending","extra","frozen","empty","extension","later")) {
                String script = custom && id.equals("extension") ? Custom.class.getName() : AoTDBaseDemSupCalc.class.getName();
                AoTDCommodityEconSpecManager.specs.put(id, new AoTDCommodityEconSpec(id,1.3f,.9f,script,0,0));
                goods.add(Commodity.create(id));
            }
            first.getSupply("ore").getQuantity().setBaseValue(8.5f);
            first.getSupply("ore").getQuantity().modifyPercent("size", 21f);
            first.getSupply("ore").getQuantity().modifyMult("productivity", .87f);
            first.getSupply("ore").getQuantity().modifyMult(AoTDBaseDemSupCalc.RAW_PRODUCTION_MULT, .65f);
            first.getDemand("pending").getQuantity().setBaseValue(7);
            first.getDemandReduction().modifyFlat("skill",1);
            first.getDemandReduction().modifyFlat(AoTDIndustryData.source,10000);
            first.getDemand("pending").getQuantity().modifyFlat("ind_dr",-10001);
            second.getSupply("ore").getQuantity().setBaseValue(100);
            second.getExactProductionStat("ore").setBaseValue(22f);
            second.getExactDemandStat("ore").setBaseValue(5f);
            second.getSupply("empty").getQuantity().setBaseValue(7);
            second.getSupply("empty").getQuantity().modifyMult(AoTDBaseDemSupCalc.RAW_PRODUCTION_MULT, 0f);
            var extra = goods.get(2).peekSupplyDemandData();
            extra.additionalDemand.modifyFlatExact("crew",15,"crew");
            extra.additionalProduction.modifyFlat("extra",5,"extra");
            var frozen = goods.get(3).peekSupplyDemandData();
            var field = AoTDSupplyDemandData.class.getDeclaredField("collectedSupply");
            field.setAccessible(true);
            field.set(frozen, 17);
            first.getSupply("frozen").getQuantity().setBaseValue(100);
            first.demandReads = first.supplyReads = second.demandReads = second.supplyReads = 0;
        }
        LinkedHashMap<String,Integer> dense() {
            LinkedHashMap<String,Integer> result = new LinkedHashMap<>();
            for (Commodity c : goods) {
                int units = c.getSupplyDemandDataWithoutRefresh().computeRawNetForTradeSnapshot(market);
                if (units != 0) result.put(c.id, units);
            }
            return result;
        }
    }

    static void equivalence(boolean custom, boolean listeners) throws Exception {
        if (listeners) AoTDCommodityEconSpecManager.addListener("fixture", new AoTDSupDemListener() {
            public void applyEffectsOnMutableStatCopySupply(MutableStat s, Industry industry, String id) {
                calls.add("listener supply " + id);
                s.modifyFlat("listener", 3);
            }
            public void applyEffectsOnMutableStatCopyDemand(MutableStat s, Industry industry, String id) {
                calls.add("listener demand " + id);
                s.modifyFlat("listener", 2);
            }
        });
        calls.clear();
        reference = true;
        var expected = new Fixture(custom).dense();
        var expectedCalls = List.copyOf(calls);
        calls.clear();
        reference = false;
        var f = new Fixture(custom);
        int keys = f.first.keys() + f.second.keys();
        AoTDMarketData snapshot = AoTDMarketData.capturePostImmigration(f.market);
        require(snapshot.netProductionValues.equals(expected));
        require(new ArrayList<>(snapshot.netProductionValues.keySet()).equals(new ArrayList<>(expected.keySet())));
        require(expectedCalls.equals(calls));
        require(f.first.keys() + f.second.keys() == keys);
        require(f.goods.get(0).peekSupplyDemandData().supply == 0);
        if (!custom && !listeners) {
            require(f.industryPasses == 1);
            require(f.first.demandReads + f.first.supplyReads + f.second.demandReads + f.second.supplyReads == 0);
        }
        require(AoTDMarketData.capturePostImmigration(f.market, snapshot, f.market.getFactionId()) == snapshot);
        f.second.getExactProductionStat("ore").setBaseValue(23);
        require(AoTDMarketData.capturePostImmigration(f.market, snapshot, f.market.getFactionId()) != snapshot);
        AoTDCommodityEconSpecManager.removeListener("fixture");
    }

    static void revisions() throws Exception {
        var f = new Fixture(false);
        Object remote = new Object();
        MarketRegistry.registerMarket("remote",remote);
        MarketRegistry.registerMarket("test",f.market);
        long g = MarketRegistry.getMarketDirtyGeneration(f.market);
        MarketRegistry.commitMaterializedState(f.market,g);
        MarketRegistry.commitPrice(f.market,g);
        MarketRegistry.commitTrade(f.market,g);
        var ui = new AoTDUIEconomyRefreshCoordinator();
        ui.recordCompleted(f.market);
        try (var watch = new MarketRegistry.TradeInputWatch()) {
            long before = watch.observe("test",f.market,0);
            MarketRegistry.onMarketTimeDelivered(remote,1,1,1);
            require(ui.isCurrent(f.market));
            MarketRegistry.commodityDataCommitted();
            require(!ui.isCurrent(f.market));
            ui.recordCompleted(f.market);
            MarketRegistry.onMarketTimeDelivered(f.market,1,1,1);
            require(!ui.isCurrent(f.market));
            require(MarketRegistry.getTradeInputRevision(f.market) == before && watch.changedIndices().isEmpty());
            require(!MarketRegistry.needsMaterializedReconciliation(f.market) && MarketRegistry.needsPriceRefresh(f.market));
            MarketRegistry.onMarketMutationCommitted(f.market,SchedulerBridge.DIRTY_INDUSTRIES,2,2);
            require(MarketRegistry.getTradeInputRevision(f.market) != before && watch.changedIndices().equals(List.of(0)));
            watch.observe("test",f.market,0);
            f.access.modifyFlat("base",0.5f);
            MarketRegistry.onMarketTimeDelivered(f.market,2,2,1);
            require(watch.changedIndices().equals(List.of(0)));
            var available = f.goods.get(0).available;
            var owner = AoTDAvailableStat.class.getDeclaredField("marketOwner");
            owner.setAccessible(true);
            owner.set(available, f.market);
            var additional = available.peekSupplyDemandData().additionalDemand;
            additional.addTemporaryModFlatExact(5f,"timed","fixture",13);
            before = watch.observe("test",f.market,0);
            additional.addTemporaryModFlatExact(5f,"timed","fixture",13);
            additional.advance(1f);
            require(MarketRegistry.getTradeInputRevision(f.market) == before && watch.isCurrent());
            additional.advance(4.5f);
            require(!watch.isCurrent() && !additional.hasSource("timed"));
            watch.observe("test",f.market,0);
            MarketRegistry.unregisterMarket("test",f.market);
            require(watch.changedIndices().equals(List.of(0)) && watch.observe("test",f.market,0) == 0);
        }
        MarketRegistry.clear();
    }

    static void sectorCapture() throws Exception {
        Map<String,Object> persistent = new HashMap<>();
        Global.setSector(mock(com.fs.starfarer.api.campaign.SectorAPI.class, (method,args) ->
                method.equals("getPersistentData") ? persistent : null));
        List<Fixture> fixtures = new ArrayList<>();
        List<MarketAPI> markets = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            Fixture f = new Fixture(false);
            f.marketId = "market" + i;
            fixtures.add(f);
            markets.add(f.market);
            MarketRegistry.registerMarket(f.marketId, f.market);
        }
        var task = new AoTDPostImmigrationTradeSnapshotTask(markets, "fixture");
        for (int i = 0; i < markets.size(); i++) task.doNextBatch();
        for (MarketAPI market : markets) MarketRegistry.onMarketTimeDelivered(market,1,1,1);
        Fixture changed = fixtures.get(171);
        changed.second.getExactProductionStat("ore").setBaseValue(28);
        MarketRegistry.onMarketMutationCommitted(changed.market,SchedulerBridge.DIRTY_INDUSTRIES,2,2);
        task.doNextBatch();
        require(task.isDone());
        for (Fixture f : fixtures) require(f.industryPasses == (f == changed ? 2 : 1));
        var manager = data.kaysaar.aotd.tot.scripts.trade.manager.AoTDTradeManager.getInstance();
        require(manager.getLocalPublicationRevision() == 300);
        require(manager.getMarketData(changed.market).netProductionValues.equals(changed.dense()));
        MarketRegistry.clear();
    }

    static void require(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        CommoditySpecAPI[] spec = new CommoditySpecAPI[1];
        Global.setSettings(mock(SettingsAPI.class, (method,a) -> switch (method) {
            case "getCommoditySpec" -> spec[0];
            case "getInstanceOfScript" -> a[0].equals(Custom.class.getName()) ? new Custom() : reference ? legacy : standard;
            case "getBoolean" -> false;
            case "getInt" -> 0;
            case "getFloat" -> 0f;
            case "getColor" -> java.awt.Color.WHITE;
            default -> null;
        }));
        spec[0] = mock(CommoditySpecAPI.class, (method,a) -> method.equals("getEconUnit") ? 100f : null);
        require(AoTDReachEconomy.PROFILE_NEXT_STEP == Boolean.getBoolean("aotd.profileNextStep"));
        equivalence(false,false);
        equivalence(true,false);
        equivalence(false,true);
        equivalence(true,true);
        revisions();
        sectorCapture();
        System.out.println("PASS sparse/dense trade equivalence, callback order, unchanged snapshot reuse, map membership, market and UI revisions, 300 markets with exactly one recapture");
    }
}
