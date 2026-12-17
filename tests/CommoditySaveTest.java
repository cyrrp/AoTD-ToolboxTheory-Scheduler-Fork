package data.kaysaar.aotd.tot.scripts.commoditydata;

import com.fs.starfarer.api.campaign.econ.CommodityOnMarketAPI;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.campaign.rules.MemoryAPI;
import com.thoughtworks.xstream.XStream;
import com.thoughtworks.xstream.io.xml.DomDriver;
import com.thoughtworks.xstream.io.xml.PrettyPrintWriter;
import data.kaysaar.aotd.tot.plugins.AoTDToolboxTheoryPlugin;
import data.kaysaar.aotd.tot.scripts.commoditydata.AoTDAvailableStat.SavedAdditionalModifiers;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class CommoditySaveTest {
    private static final String KEY = "$aotd_additional_commodity_modifiers";

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static XStream stream(boolean compact) {
        XStream x = new XStream(new DomDriver());
        XStream.setupDefaultSecurity(x);
        x.allowTypesByWildcard(new String[]{"data.kaysaar.aotd.tot.scripts.commoditydata.**",
                "com.fs.starfarer.api.combat.**", "java.util.**"});
        x.setMode(XStream.ID_REFERENCES);
        if (compact) new AoTDToolboxTheoryPlugin().configureXStream(x);
        return x;
    }

    private static CommodityOnMarketAPI commodity(Map<String, Object> memory, String id) {
        var loader = CommoditySaveTest.class.getClassLoader();
        var mem = (MemoryAPI) Proxy.newProxyInstance(loader, new Class[]{MemoryAPI.class},
                (p, m, a) -> switch (m.getName()) {
                    case "get" -> memory.get(a[0]);
                    case "set" -> memory.put((String) a[0], a[1]);
                    default -> throw new AssertionError(m);
                });
        var market = (MarketAPI) Proxy.newProxyInstance(loader, new Class[]{MarketAPI.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getMemoryWithoutUpdate" -> mem;
                    default -> throw new AssertionError(m);
                });
        return (CommodityOnMarketAPI) Proxy.newProxyInstance(loader, new Class[]{CommodityOnMarketAPI.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getMarket" -> market;
                    case "getId" -> id;
                    default -> throw new AssertionError(m);
                });
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) {
        var legacy = new LinkedHashMap<String, SavedAdditionalModifiers>();
        for (String id : List.of("empty", "exact", "timer", "percent", "mult", "base", "zero")) {
            legacy.put(id, new SavedAdditionalModifiers(new AoTDSupplyDemandData(id)));
        }
        var exact = legacy.get("exact").production;
        exact.modifyFlatExact("source", 8, "industry", true);
        legacy.get("timer").demand.addTemporaryModFlat(5f, "temp", 13f);
        legacy.get("percent").production.modifyPercent("p", 10f);
        legacy.get("mult").demand.modifyMult("m", 2f);
        legacy.get("base").production.setBaseValue(1f);
        legacy.get("zero").demand.modifyFlatAlways("zero", 0f, "still a source");

        XStream x = stream(true);
        String oldXml = stream(false).toXML(new Object[]{legacy, exact});
        Object[] graph = (Object[]) x.fromXML(oldXml);
        var memory = new LinkedHashMap<String, Object>();
        memory.put(KEY, graph[0]);
        var commodity = commodity(memory, "exact");
        var available = new AoTDAvailableStat(0);
        var first = available.getSupplyDemandData(commodity, false);
        var live = (Map<String, SavedAdditionalModifiers>) memory.get(KEY);
        require(live instanceof AoTDAvailableStat.ModifierMap, "first access did not upgrade legacy map");
        require(first.additionalProduction == graph[1] && live.get("exact").production == graph[1],
                "first access detached a live stat");
        available.getSupplyDemandData(commodity, false);
        require(memory.get(KEY) == live, "repeated access replaced the map");
        var untouched = (Map<?, ?>) x.fromXML(x.toXML(graph[0]));
        require(untouched.size() == legacy.size() && ((SavedAdditionalModifiers) untouched.get("timer"))
                .demand.hasMod("temp"), "untouched legacy map lost data");
        var retained = live.get("empty").demand;
        var failure = new IllegalStateException("simulated write failure");
        try {
            x.marshal(live, new PrettyPrintWriter(new StringWriter()) {
                @Override public void startNode(String name) {
                    if ("aotdMod".equals(name)) throw failure;
                    super.startNode(name);
                }
            });
            throw new AssertionError("expected a failed save");
        } catch (RuntimeException ex) {
            Throwable cause = ex;
            while (cause.getCause() != null) cause = cause.getCause();
            require(cause == failure, "unexpected failure " + ex);
        }
        String xml = x.toXML(new Object[]{live, graph[1]});
        require(!xml.contains("empty") && !xml.contains("data.kaysaar"), "unexpected XML " + xml);
        require(live.size() == 7 && live.get("empty").demand == retained, "save changed live links");
        retained.modifyFlat("late", 3);
        require(x.toXML(live).contains("late"), "retained handle no longer persists");

        Object[] restored = (Object[]) stream(true).fromXML(xml);
        memory.put(KEY, restored[0]);
        var saved = (Map<String, SavedAdditionalModifiers>) restored[0];
        require(List.copyOf(saved.keySet()).equals(List.of("exact", "timer", "percent", "mult", "base", "zero")),
                "wrong retained entries " + saved.keySet());
        var stat = new AoTDAvailableStat(0);
        var production = stat.getSupplyDemandData(commodity, false).additionalProduction;
        require(production == restored[1] && production.isExact("source") && production.isBeforeIndustries("source")
                && production.getAmount("source") == 8f, "lost shared production or metadata");
        var timer = saved.get("timer").demand;
        timer.advance(4f);
        require(timer.hasMod("temp"), "timer expired too soon");
        timer.advance(2f);
        require(!timer.hasMod("temp"), "timer did not expire");
        var fresh = new AoTDAvailableStat(0).getSupplyDemandData(commodity(memory, "empty"), false);
        require(!x.toXML(saved).contains("empty"), "recreated empty entry persisted");
        fresh.additionalDemand.modifyFlat("new-demand", 4f);
        require(x.toXML(saved).contains("new-demand"), "recreated demand detached");
        System.out.println("PASS commodity save migration, sparse XML, identity, timers and relinking");
    }
}
