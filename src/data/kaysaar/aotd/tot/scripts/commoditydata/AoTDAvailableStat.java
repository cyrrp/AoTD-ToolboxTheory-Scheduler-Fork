package data.kaysaar.aotd.tot.scripts.commoditydata;

import data.kaysaar.aotd.tot.compat.MarketRegistry;
import data.kaysaar.aotd.tot.compat.SchedulerBridge;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.function.BooleanSupplier;
import com.fs.starfarer.api.campaign.econ.CommodityOnMarketAPI;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.combat.MutableStatWithTempMods;
import com.fs.starfarer.api.util.IntervalUtil;
import com.thoughtworks.xstream.XStream;
import com.thoughtworks.xstream.converters.MarshallingContext;
import com.thoughtworks.xstream.converters.collections.MapConverter;
import com.thoughtworks.xstream.io.HierarchicalStreamWriter;

import java.util.LinkedHashMap;
import java.util.Map;

public class AoTDAvailableStat extends MutableStatWithTempMods implements BooleanSupplier {

    private static final String ADDITIONAL_MODIFIERS_KEY = "$aotd_additional_commodity_modifiers";

    AoTDExcDefData data = new AoTDExcDefData();
    private AoTDSupplyDemandData supplyDemandData;

    private transient IntervalUtil dataInterval;
    private transient boolean temporalWorkActive;
    private transient MarketAPI marketOwner;

    void additionalTradeInputChanged() {
        if (marketOwner != null) MarketRegistry.markDirty(marketOwner, MarketRegistry.DIRTY_TRADE | MarketRegistry.PRICE_WORK_MASK);
    }

    // RC10 requires the two public excess/deficit fields to contain exact vanilla stats.
    // Read membership without exposing either live map (getMods disables deadline scheduling).
    private static final VarHandle TIMER_MAP;
    static {
        try {
            TIMER_MAP = MethodHandles.privateLookupIn(MutableStatWithTempMods.class, MethodHandles.lookup())
                    .findVarHandle(MutableStatWithTempMods.class, "tempMods", LinkedHashMap.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    static boolean hasTimers(MutableStatWithTempMods stat) {
        LinkedHashMap<?, ?> timers = (LinkedHashMap<?, ?>) TIMER_MAP.get(stat);
        return timers != null && !timers.isEmpty();
    }

    @Override
    public boolean getAsBoolean() {
        // Mods can mutate the public vanilla stats directly. The runtime also tracks their
        // roles, so an external mutation wakes delivery even between fork callbacks.
        refreshTemporalWork();
        return temporalWorkActive;
    }

    void refreshTemporalWork() {
        boolean active = hasTimers(data.excess) || hasTimers(data.deficit)
                || (supplyDemandData != null && (supplyDemandData.additionalDemand.hasTemporalWork()
                        || supplyDemandData.additionalProduction.hasTemporalWork()));
        if (active == temporalWorkActive) return;
        temporalWorkActive = active;
        if (!active) dataInterval = null;
        SchedulerBridge.setCommodityTemporalWorkActive(this, active);
    }

    private void bindAdditionalModifiers() {
        if (supplyDemandData == null) return;
        supplyDemandData.additionalProduction.bindOwner(this);
        supplyDemandData.additionalDemand.bindOwner(this);
        refreshTemporalWork();
    }

    @Override
    protected Object readResolve() {
        super.readResolve();
        data.bindOwner(this);
        bindAdditionalModifiers();
        refreshTemporalWork();
        return this;
    }

    public static class SavedAdditionalModifiers {
        public AoTDAdditionalProdData production;
        public AoTDAdditionalProdData demand;

        public SavedAdditionalModifiers() {
        }

        public SavedAdditionalModifiers(AoTDSupplyDemandData data) {
            production = data.additionalProduction;
            demand = data.additionalDemand;
        }

        private boolean isEmptyForSave() {
            return getClass() == SavedAdditionalModifiers.class
                    && (production == null || production.isEmptyForSave())
                    && (demand == null || demand.isEmptyForSave());
        }
    }

    // Keep every live link, including empty stats held by other mods. Filter only the XML
    // projection so late mutations and failed saves never require a detach/restore pass.
    public static final class ModifierMap extends LinkedHashMap<String, SavedAdditionalModifiers> {}

    public static void configureModifierSave(XStream x) {
        x.alias("aotdMods", ModifierMap.class);
        x.alias("aotdMod", SavedAdditionalModifiers.class);
        x.registerConverter(new MapConverter(x.getMapper(), ModifierMap.class) {
            @Override
            public void marshal(Object source, HierarchicalStreamWriter writer, MarshallingContext context) {
                Map<Object, Object> persistent = new LinkedHashMap<>();
                ((Map<?, ?>) source).forEach((key, value) -> {
                    if (!(value instanceof SavedAdditionalModifiers entry) || !entry.isEmptyForSave()) {
                        persistent.put(key, value);
                    }
                });
                super.marshal(persistent, writer, context);
            }
        });
    }

    public AoTDAvailableStat(float base) {
        super(base);
        data.bindOwner(this);
    }

    @SuppressWarnings("unchecked")
    private static LinkedHashMap<String, SavedAdditionalModifiers> modifierMap(MarketAPI market, boolean create) {
        var memory = market.getMemoryWithoutUpdate();
        Object saved = memory.get(ADDITIONAL_MODIFIERS_KEY);
        if (saved instanceof ModifierMap current) return current;
        ModifierMap modifiers = new ModifierMap();
        if (saved instanceof LinkedHashMap<?, ?> map) {
            // Migrate only the plain map used by earlier releases. Preserve foreign subclasses.
            var old = (LinkedHashMap<String, SavedAdditionalModifiers>) map;
            if (map.getClass() != LinkedHashMap.class) return old;
            modifiers.putAll(old);
        } else if (!create) {
            return null;
        }
        memory.set(ADDITIONAL_MODIFIERS_KEY, modifiers);
        return modifiers;
    }

    public static void upgradeSavedModifiers(Iterable<MarketAPI> markets) {
        for (MarketAPI market : markets) modifierMap(market, false);
    }

    private void linkSavedAdditionalModifiers(CommodityOnMarketAPI commodity) {
        if (commodity == null || commodity.getMarket() == null || supplyDemandData == null) return;

        marketOwner = commodity.getMarket();
        LinkedHashMap<String, SavedAdditionalModifiers> modifiers = modifierMap(marketOwner, true);

        SavedAdditionalModifiers entry = modifiers.get(commodity.getId());
        if (entry == null) {
            entry = new SavedAdditionalModifiers(supplyDemandData);
            modifiers.put(commodity.getId(), entry);
            return;
        }

        if (entry.production == null) {
            entry.production = supplyDemandData.additionalProduction;
        } else if (supplyDemandData.additionalProduction != entry.production) {
            supplyDemandData.additionalProduction.unbindOwner(this);
            supplyDemandData.additionalProduction = entry.production;
        }

        if (entry.demand == null) {
            entry.demand = supplyDemandData.additionalDemand;
        } else if (supplyDemandData.additionalDemand != entry.demand) {
            supplyDemandData.additionalDemand.unbindOwner(this);
            supplyDemandData.additionalDemand = entry.demand;
        }
    }

    public AoTDSupplyDemandData getSupplyDemandData(CommodityOnMarketAPI commodity) {
        return getSupplyDemandData(commodity, true);
    }

    public AoTDSupplyDemandData getSupplyDemandData(
            CommodityOnMarketAPI commodity,
            boolean initializeValues
    ) {
        boolean created = false;

        if (supplyDemandData == null) {
            supplyDemandData = new AoTDSupplyDemandData(commodity.getId());
            created = true;
        }

        // The market's saved memory owns these modifiers. Commodity objects can be
        // reconstructed, but this reference remains persistent for that market.
        linkSavedAdditionalModifiers(commodity);
        if (created || !supplyDemandData.additionalDemand.isBoundTo(this)
                || !supplyDemandData.additionalProduction.isBoundTo(this)) bindAdditionalModifiers();

        if (created) {
            supplyDemandData.getEconSpec();

            if (initializeValues) {
                supplyDemandData.updateSupplyDemandData(commodity.getMarket());
            }
        }

        return supplyDemandData;
    }

    /** Observe the saved modifiers even when this commodity has not yet been initialized. */
    AoTDSupplyDemandData tradeInputs(CommodityOnMarketAPI commodity) {
        MarketAPI market = commodity.getMarket();
        Object saved = market == null ? null : market.getMemoryWithoutUpdate().get(ADDITIONAL_MODIFIERS_KEY);
        SavedAdditionalModifiers entry = saved instanceof LinkedHashMap<?, ?> modifiers
                ? (SavedAdditionalModifiers) modifiers.get(commodity.getId()) : null;
        if (supplyDemandData != null && (entry == null ||
                ((entry.production == null || entry.production == supplyDemandData.additionalProduction)
                && (entry.demand == null || entry.demand == supplyDemandData.additionalDemand)))) return supplyDemandData;

        AoTDSupplyDemandData view = new AoTDSupplyDemandData(commodity.getId());
        if (supplyDemandData != null) {
            view.ecSpec = supplyDemandData.ecSpec;
            view.collectedSupply = supplyDemandData.collectedSupply;
            view.additionalProduction = supplyDemandData.additionalProduction;
            view.additionalDemand = supplyDemandData.additionalDemand;
        }
        if (entry != null && entry.production != null) view.additionalProduction = entry.production;
        if (entry != null && entry.demand != null) view.additionalDemand = entry.demand;
        return view;
    }

    public AoTDSupplyDemandData getSupplyDemandDataIfInitialized() {
        return peekSupplyDemandData();
    }

    public AoTDExcDefData getData() {
        return data;
    }

    @Override
    public void advance(float days) {
        super.advance(days);

        if (!getAsBoolean()) return;
        if (dataInterval == null) {
            dataInterval = new IntervalUtil(0.1f, 0.2f);
        }
        dataInterval.advance(days);
        boolean flush = dataInterval.intervalElapsed();
        if (flush) {
            float elapsedDays = dataInterval.getElapsed();
            if (hasTimers(data.excess)) data.excess.advance(elapsedDays);
            if (hasTimers(data.deficit)) data.deficit.advance(elapsedDays);
        }

        if (supplyDemandData != null) {
            supplyDemandData.additionalDemand.advanceIfNeeded(days, flush);
            supplyDemandData.additionalProduction.advanceIfNeeded(days, flush);
        }
        refreshTemporalWork();
    }

    public AoTDSupplyDemandData peekSupplyDemandData() {
        return supplyDemandData;
    }
}
