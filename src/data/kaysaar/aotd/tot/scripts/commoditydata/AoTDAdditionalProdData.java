package data.kaysaar.aotd.tot.scripts.commoditydata;

import com.fs.starfarer.api.combat.MutableStat;
import com.fs.starfarer.api.combat.MutableStatWithTempMods;

import com.fs.starfarer.api.combat.StatBonus;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class AoTDAdditionalProdData extends MutableStatWithTempMods {

    public LinkedHashMap<String, Boolean> beforeIndustries = new LinkedHashMap<>();
    protected LinkedHashMap<String, Boolean> exactSources = new LinkedHashMap<>();
    public transient LinkedHashMap<String, Float> filledRawAmounts = new LinkedHashMap<>();
    private transient AoTDAvailableStat owner;
    private transient boolean temporalWork;
    private transient FlatView exposedFlatMap;
    private transient int ownedAccess;
    private transient boolean writingExact;
    private transient TimerView timerView;

    boolean isBoundTo(AoTDAvailableStat candidate) {
        return owner == candidate;
    }

    void bindOwner(AoTDAvailableStat owner) {
        this.owner = owner;
        updateWork();
    }

    void unbindOwner(AoTDAvailableStat previous) {
        if (owner == previous) owner = null;
    }

    boolean hasTemporalWork() {
        return temporalWork;
    }

    boolean isEmptyForSave() {
        if (getClass() != AoTDAdditionalProdData.class || base != 0f || modified != 0f
                || !beforeIndustries.isEmpty() || !exactSources.isEmpty()
                || AoTDAvailableStat.hasTimers(this)) return false;
        // MutableStat.isUnmodified calls getFlatMods. Don't expose a mutable view during a save.
        ownedAccess++;
        try {
            return super.isUnmodified();
        } finally {
            ownedAccess--;
        }
    }

    private void updateWork() {
        Set<String> sources = super.getFlatMods().keySet();
        boolean cleanup = exposedFlatMap != null
                && (!sources.containsAll(beforeIndustries.keySet())
                || !sources.containsAll(exactSources.keySet())
                || (filledRawAmounts != null && !sources.containsAll(filledRawAmounts.keySet())));
        boolean active = AoTDAvailableStat.hasTimers(this) || cleanup;
        if (active == temporalWork) return;
        temporalWork = active;
        if (owner != null) owner.refreshTemporalWork();
    }

    public AoTDAdditionalProdData() {
        super(0f);
    }

    public AoTDAdditionalProdData(float base) {
        super(base);
    }

    @Override
    protected Object readResolve() {
        super.readResolve();

        if (beforeIndustries == null) {
            beforeIndustries = new LinkedHashMap<>();
        }
        if (filledRawAmounts == null) {
            filledRawAmounts = new LinkedHashMap<>();
        }

        if (exactSources == null) {
            exactSources = new LinkedHashMap<>();
        }
        pruneRemovedSources();

        for (String source : super.getFlatMods().keySet()) {
            beforeIndustries.putIfAbsent(source, false);
        }

        updateWork();
        return this;
    }

    @Override
    public void modifyFlat(String source, float value, String desc) {
        boolean changed = tradeSourceChanges(source, value, writingExact, desc);
        ownedAccess++;
        try {
            super.modifyFlat(source, value, desc);
        } finally {
            ownedAccess--;
        }
        finishFlatMutation(source);
        if (changed && owner != null) owner.additionalTradeInputChanged();
    }

    @Override
    public void modifyFlatAlways(String source, float value, String desc) {
        boolean changed = tradeSourceChanges(source, value, writingExact, desc);
        ownedAccess++;
        try {
            super.modifyFlatAlways(source, value, desc);
        } finally {
            ownedAccess--;
        }
        finishFlatMutation(source);
        if (changed && owner != null) owner.additionalTradeInputChanged();
    }

    private boolean tradeSourceChanges(String source, float value, boolean exact, String desc) {
        StatMod old = getFlatStatMod(source);
        if (old == null) return value != 0f;
        return old.value != value || isExact(source) != exact || !java.util.Objects.equals(old.desc, desc);
    }

    private void finishFlatMutation(String source) {
        if (writingExact && hasSource(source)) exactSources.put(source, true);
        else exactSources.remove(source);
        filledRawAmounts.remove(source);
        if (super.getFlatMods().containsKey(source)) beforeIndustries.putIfAbsent(source, false);
        else beforeIndustries.remove(source);
        updateWork();
    }

    public void modifyFlat(String source, float value, String desc, boolean beforeIndustries) {
        modifyFlat(source, value, desc);
        setBeforeIndustries(source, beforeIndustries);
    }

    public void modifyFlatExact(String source, int amount, String desc) {
        modifyFlatExact(source, amount, desc, isBeforeIndustries(source));
    }

    public void modifyFlatExact(String source, int amount, String desc, boolean beforeIndustries) {
        writingExact = true;
        try {
            modifyFlat(source, amount, desc, beforeIndustries);
        } finally {
            writingExact = false;
        }
    }

    public void addTemporaryModFlatExact(float durInDays, String source, String desc, int amount) {
        addTemporaryModFlatExact(durInDays, source, desc, amount, isBeforeIndustries(source));
    }

    public void addTemporaryModFlatExact(float durInDays, String source, String desc, int amount, boolean beforeIndustries) {
        writingExact = true;
        try {
            addTemporaryModFlat(durInDays, source, desc, amount, beforeIndustries);
        } finally {
            writingExact = false;
        }
    }

    public boolean isExact(String source) {
        return hasSource(source) && exactSources.getOrDefault(source, false);
    }

    @Override
    public void advance(float days) {
        advanceIfNeeded(days, true);
    }

    void advanceIfNeeded(float days, boolean cleanSources) {
        if (!temporalWork) return;
        ownedAccess++;
        try {
            if (AoTDAvailableStat.hasTimers(this)) super.advance(days);
            if (cleanSources && exposedFlatMap != null) pruneRemovedSources();
        } finally {
            ownedAccess--;
            updateWork();
        }
    }

    @Override
    public Map<String, TemporaryStatMod> getMods() {
        Map<String, TemporaryStatMod> timers = super.getMods();
        if (ownedAccess != 0) return timers;
        if (timerView == null || timerView.timers != timers) timerView = new TimerView(timers);
        return timerView;
    }

    /** Retained views can insert into an empty map long after the last timer expired. */
    private final class TimerView extends AbstractMap<String, TemporaryStatMod> {
        final Map<String, TemporaryStatMod> timers;

        TimerView(Map<String, TemporaryStatMod> timers) {
            this.timers = timers;
        }

        @Override public int size() { return timers.size(); }
        @Override public boolean containsKey(Object key) { return timers.containsKey(key); }
        @Override public TemporaryStatMod get(Object key) { return timers.get(key); }
        @Override public TemporaryStatMod remove(Object key) {
            TemporaryStatMod old = timers.remove(key);
            updateWork();
            return old;
        }

        @Override public TemporaryStatMod put(String key, TemporaryStatMod value) {
            TemporaryStatMod old = timers.put(key, value);
            updateWork();
            return old;
        }

        @Override public Set<Entry<String, TemporaryStatMod>> entrySet() {
            return new AbstractSet<>() {
                @Override public int size() { return timers.size(); }
                @Override public Iterator<Entry<String, TemporaryStatMod>> iterator() {
                    Iterator<Entry<String, TemporaryStatMod>> entries = timers.entrySet().iterator();
                    return new Iterator<>() {
                        public boolean hasNext() { return entries.hasNext(); }
                        public Entry<String, TemporaryStatMod> next() { return entries.next(); }
                        public void remove() {
                            entries.remove();
                            updateWork();
                        }
                    };
                }
            };
        }
    }

    @Override
    public HashMap<String, StatMod> getFlatMods() {
        HashMap<String, StatMod> flat = super.getFlatMods();
        if (ownedAccess != 0) return flat;
        if (exposedFlatMap == null || exposedFlatMap.flat != flat) {
            exposedFlatMap = new FlatView(flat);
            updateWork();
        }
        return exposedFlatMap;
    }

    /**
     * RC10 exposes a concrete HashMap. Keep its ordered live views and wake cleanup even if a
     * caller retained an empty map across sleeping frames. Its collection views can only remove
     * keys, so removal leaves cleanup pending until advance prunes the source annotations.
     */
    private final class FlatView extends LinkedHashMap<String, StatMod> {
        final HashMap<String, StatMod> flat;

        private void changed() {
            updateWork();
            if (owner != null) owner.additionalTradeInputChanged();
        }

        // AbstractMap derives keySet and values from this iterator. Every retained view
        // therefore reports removals, including iterator.remove, retainAll and removeIf.
        private final Map<String, StatMod> views = new AbstractMap<>() {
            @Override public Set<Map.Entry<String, StatMod>> entrySet() {
                return new AbstractSet<>() {
                    @Override public int size() { return flat.size(); }
                    @Override public Iterator<Map.Entry<String, StatMod>> iterator() {
                        Iterator<Map.Entry<String, StatMod>> entries = flat.entrySet().iterator();
                        return new Iterator<>() {
                            public boolean hasNext() { return entries.hasNext(); }
                            public Map.Entry<String, StatMod> next() {
                                var entry = entries.next();
                                return new Map.Entry<>() {
                                    public String getKey() { return entry.getKey(); }
                                    public StatMod getValue() { return entry.getValue(); }
                                    public int hashCode() { return entry.hashCode(); }
                                    public boolean equals(Object other) { return entry.equals(other); }
                                    public StatMod setValue(StatMod value) {
                                        StatMod old = entry.setValue(value);
                                        if (old != value) changed();
                                        return old;
                                    }
                                };
                            }
                            public void remove() {
                                entries.remove();
                                changed();
                            }
                        };
                    }
                };
            }
        };

        FlatView(HashMap<String, StatMod> flat) { this.flat = flat; }

        @Override public int size() { return flat.size(); }
        @Override public boolean isEmpty() { return flat.isEmpty(); }
        @Override public boolean containsKey(Object key) { return flat.containsKey(key); }
        @Override public boolean containsValue(Object value) { return flat.containsValue(value); }
        @Override public StatMod get(Object key) { return flat.get(key); }
        @Override public StatMod getOrDefault(Object key, StatMod fallback) { return flat.getOrDefault(key, fallback); }
        @Override public Set<String> keySet() { return views.keySet(); }
        @Override public Set<Map.Entry<String, StatMod>> entrySet() { return views.entrySet(); }
        @Override public Collection<StatMod> values() { return views.values(); }
        @Override public void forEach(BiConsumer<? super String, ? super StatMod> action) { flat.forEach(action); }
        @Override public StatMod remove(Object key) { StatMod old = flat.remove(key); if (old != null) changed(); return old; }
        @Override public boolean remove(Object key, Object value) { boolean removed = flat.remove(key, value); if (removed) changed(); return removed; }
        @Override public void clear() { if (!flat.isEmpty()) { flat.clear(); changed(); } }
        @Override public boolean replace(String key, StatMod previous, StatMod next) { boolean replaced = flat.replace(key, previous, next);
            if (replaced && previous != next) changed();
            return replaced; }
        @Override public StatMod replace(String key, StatMod value) { StatMod old = flat.replace(key, value);
            if (old != null && old != value) changed();
            return old; }
        @Override public void replaceAll(BiFunction<? super String, ? super StatMod, ? extends StatMod> op) {
            flat.replaceAll((key, old) -> {
                StatMod next = op.apply(key, old);
                if (old != next) changed();
                return next;
            });
        }
        @Override public Object clone() { return flat.clone(); }
        private Object writeReplace() { return flat; }

        @Override public StatMod put(String key, StatMod value) {
            StatMod previous = flat.put(key, value);
            if (previous != value) changed();
            return previous;
        }
        @Override public StatMod putIfAbsent(String key, StatMod value) {
            StatMod previous = flat.putIfAbsent(key, value);
            if (previous == null) changed();
            return previous;
        }
        @Override public void putAll(Map<? extends String, ? extends StatMod> entries) {
            entries.forEach(this::put);
        }
        @Override public StatMod compute(String key, BiFunction<? super String, ? super StatMod, ? extends StatMod> op) {
            StatMod previous = flat.get(key);
            StatMod result = flat.compute(key, op);
            if (previous != result) changed();
            return result;
        }
        @Override public StatMod computeIfAbsent(String key, Function<? super String, ? extends StatMod> op) {
            StatMod previous = flat.get(key);
            StatMod result = flat.computeIfAbsent(key, op);
            if (previous != result) changed();
            return result;
        }
        @Override public StatMod computeIfPresent(String key, BiFunction<? super String, ? super StatMod, ? extends StatMod> op) {
            StatMod previous = flat.get(key);
            StatMod result = flat.computeIfPresent(key, op);
            if (previous != result) changed();
            return result;
        }
        @Override public StatMod merge(String key, StatMod value, BiFunction<? super StatMod, ? super StatMod, ? extends StatMod> op) {
            StatMod previous = flat.get(key);
            StatMod result = flat.merge(key, value, op);
            if (previous != result) changed();
            return result;
        }
    }

    public Collection<StatMod> flatModifiers() {
        return Collections.unmodifiableCollection(super.getFlatMods().values());
    }

    @Override
    public StatMod getFlatStatMod(String source) {
        return super.getFlatMods().get(source);
    }

    @Override
    public MutableStat createCopy() {
        ownedAccess++;
        try {
            return super.createCopy();
        } finally {
            ownedAccess--;
        }
    }

    @Override
    public float getModifiedValue() {
        ownedAccess++;
        try {
            return super.getModifiedValue();
        } finally {
            ownedAccess--;
        }
    }

    @Override
    public int getModifiedInt() {
        ownedAccess++;
        try {
            return super.getModifiedInt();
        } finally {
            ownedAccess--;
        }
    }

    @Override
    public float getPercentMod() {
        ownedAccess++;
        try {
            return super.getPercentMod();
        } finally {
            ownedAccess--;
        }
    }

    @Override
    public float getFlatMod() {
        ownedAccess++;
        try {
            return super.getFlatMod();
        } finally {
            ownedAccess--;
        }
    }

    @Override
    public float getMult() {
        ownedAccess++;
        try {
            return super.getMult();
        } finally {
            ownedAccess--;
        }
    }

    @Override
    public boolean isUnmodified() {
        ownedAccess++;
        try {
            return super.isUnmodified();
        } finally {
            ownedAccess--;
        }
    }

    @Override
    protected Object writeReplace() {
        ownedAccess++;
        try {
            return super.writeReplace();
        } finally {
            ownedAccess--;
        }
    }

    @Override
    public void removeTemporaryMod(String source) {
        ownedAccess++;
        try {
            super.removeTemporaryMod(source);
        } finally {
            ownedAccess--;
            updateWork();
        }
    }

    @Override
    public void addTemporaryModMult(float days, String source, String desc, float value) {
        ownedAccess++;
        try {
            super.addTemporaryModMult(days, source, desc, value);
        } finally {
            ownedAccess--;
            updateWork();
        }
    }

    @Override
    public void addTemporaryModPercent(float days, String source, String desc, float value) {
        ownedAccess++;
        try {
            super.addTemporaryModPercent(days, source, desc, value);
        } finally {
            ownedAccess--;
            updateWork();
        }
    }

    @Override
    public void addTemporaryModPercent(float days, String source, float value) {
        addTemporaryModPercent(days, source, null, value);
    }

    @Override
    public void addTemporaryModFlat(float days, String source, String desc, float value) {
        ownedAccess++;
        try {
            super.addTemporaryModFlat(days, source, desc, value);
        } finally {
            ownedAccess--;
            updateWork();
        }
    }

    @Override
    public void addTemporaryModFlat(float days, String source, float value) {
        addTemporaryModFlat(days, source, null, value);
    }

    public void addTemporaryModFlat(float days, String source, String desc, float value, boolean beforeIndustries) {
        addTemporaryModFlat(days, source, desc, value);
        setBeforeIndustries(source, beforeIndustries);
    }

    public void addTemporaryModFlat(float days, String source, float value, boolean beforeIndustries) {
        addTemporaryModFlat(days, source, null, value, beforeIndustries);
    }

    @Override
    public void applyMods(MutableStat other) {
        AoTDAdditionalProdData sourceData = other instanceof AoTDAdditionalProdData data ? data : null;
        ownedAccess++;
        if (sourceData != null) sourceData.ownedAccess++;
        try {
            super.applyMods(other);
            for (String source : other.getFlatMods().keySet()) finishFlatMutation(source);
            if (owner != null && !other.getFlatMods().isEmpty()) owner.additionalTradeInputChanged();
        } finally {
            if (sourceData != null) sourceData.ownedAccess--;
            ownedAccess--;
        }
    }

    @Override
    public void applyMods(StatBonus other) {
        ownedAccess++;
        try {
            super.applyMods(other);
        } finally {
            ownedAccess--;
        }
        for (String source : other.getFlatBonuses().keySet()) finishFlatMutation(source);
        if (owner != null && !other.getFlatBonuses().isEmpty()) owner.additionalTradeInputChanged();
    }

    private void pruneRemovedSources() {
        if (!exactSources.isEmpty()) {
            exactSources.keySet().retainAll(super.getFlatMods().keySet());
        }
        if (!beforeIndustries.isEmpty()) {
            beforeIndustries.keySet().retainAll(super.getFlatMods().keySet());
        }
        if (filledRawAmounts != null && !filledRawAmounts.isEmpty()) {
            filledRawAmounts.keySet().retainAll(super.getFlatMods().keySet());
        }
    }

    public void setBeforeIndustries(String source, boolean beforeIndustries) {
        if (!super.getFlatMods().containsKey(source)) return;
        this.beforeIndustries.put(source, beforeIndustries);
    }

    public boolean isBeforeIndustries(String source) {
        return beforeIndustries.getOrDefault(source, false);
    }

    public float getAmount(String source) {
        MutableStat.StatMod mod = getFlatStatMod(source);
        if (mod == null) return 0f;
        return mod.getValue();
    }

    public float getRequestedAmount(String source) {
        return Math.max(0f, getAmount(source));
    }

    public float getTotalRequestedAmount() {
        float total = 0f;

        for (MutableStat.StatMod mod : super.getFlatMods().values()) {
            total += Math.max(0f, mod.getValue());
        }

        return total;
    }

    public float getTotalRequestedAmount(boolean beforeIndustries) {
        float total = 0f;

        for (Map.Entry<String, MutableStat.StatMod> entry : super.getFlatMods().entrySet()) {
            if (isBeforeIndustries(entry.getKey()) != beforeIndustries) continue;
            total += Math.max(0f, entry.getValue().getValue());
        }

        return total;
    }

    public float getFilledRawAmount(String source) {
        if (filledRawAmounts == null) {
            filledRawAmounts = new LinkedHashMap<>();
        }

        return filledRawAmounts.getOrDefault(source, 0f);
    }

    public void setFilledRawAmount(String source, float amount) {
        if (!super.getFlatMods().containsKey(source)) return;

        if (filledRawAmounts == null) {
            filledRawAmounts = new LinkedHashMap<>();
        }

        filledRawAmounts.put(source, Math.max(0f, amount));
    }

    public void addFilledRawAmount(String source, float amount) {
        setFilledRawAmount(source, getFilledRawAmount(source) + amount);
    }

    public void resetFilledAmounts() {
        if (filledRawAmounts == null) {
            filledRawAmounts = new LinkedHashMap<>();
        } else {
            filledRawAmounts.clear();
        }
    }

    public List<MutableStat.StatMod> getModsBeforeIndustries() {
        return getMods(true);
    }

    public List<MutableStat.StatMod> getModsAfterIndustries() {
        return getMods(false);
    }

    public List<MutableStat.StatMod> getMods(boolean beforeIndustries) {
        List<MutableStat.StatMod> mods = new ArrayList<>();

        for (Map.Entry<String, MutableStat.StatMod> entry : super.getFlatMods().entrySet()) {
            if (isBeforeIndustries(entry.getKey()) == beforeIndustries) {
                mods.add(entry.getValue());
            }
        }

        return mods;
    }

    public List<String> getSources() {
        return new ArrayList<>(super.getFlatMods().keySet());
    }

    public List<String> getSources(boolean beforeIndustries) {
        List<String> sources = new ArrayList<>();

        for (String source : super.getFlatMods().keySet()) {
            if (isBeforeIndustries(source) == beforeIndustries) {
                sources.add(source);
            }
        }

        return sources;
    }

    public boolean hasSource(String source) {
        return super.getFlatMods().containsKey(source);
    }

    @Override
    public void unmodify(String source) {
        boolean changed = hasSource(source);
        ownedAccess++;
        try {
            super.unmodify(source);
        } finally {
            ownedAccess--;
        }

        beforeIndustries.remove(source);
        exactSources.remove(source);

        if (filledRawAmounts != null) {
            filledRawAmounts.remove(source);
        }
        if (changed && owner != null) owner.additionalTradeInputChanged();
        updateWork();
    }

    @Override
    public void unmodifyFlat(String source) {
        boolean changed = hasSource(source);
        ownedAccess++;
        try {
            super.unmodifyFlat(source);
        } finally {
            ownedAccess--;
        }

        beforeIndustries.remove(source);
        exactSources.remove(source);

        if (filledRawAmounts != null) {
            filledRawAmounts.remove(source);
        }
        if (changed && owner != null) owner.additionalTradeInputChanged();
        updateWork();
    }

    @Override
    public void unmodify() {
        boolean changed = !super.getFlatMods().isEmpty();
        ownedAccess++;
        try {
            super.unmodify();
        } finally {
            ownedAccess--;
        }

        beforeIndustries.clear();
        exactSources.clear();

        if (filledRawAmounts != null) {
            filledRawAmounts.clear();
        }
        if (changed && owner != null) owner.additionalTradeInputChanged();
        updateWork();
    }
}
