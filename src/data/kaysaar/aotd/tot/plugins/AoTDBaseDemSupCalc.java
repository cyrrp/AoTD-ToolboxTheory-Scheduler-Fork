package data.kaysaar.aotd.tot.plugins;

import data.kaysaar.aotd.tot.stablestructures.impl.AoTDAPCImpl;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.econ.CommoditySpecAPI;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.combat.MutableStat;
import data.kaysaar.aotd.tot.scripts.economy.AoTDIndustryData;


public class AoTDBaseDemSupCalc implements AoTDDemSupCalc{
        public static float econMult = 0.3f;
        public static final String RAW_PRODUCTION_MULT = "aotd_raw_production_mult";
        private static final float LN2_INV = (float)(1.0 / Math.log(2.0));

        @Override
        public int getRawUnitsFromSupply(MutableStat supply, MarketAPI market, String commodityID,Industry ind) {
            if (canReadDirectly(supply)) {
                if (supply.isUnmodified() && Float.isFinite(supply.getBaseValue())) {
                    int units = Math.round(supply.getBaseValue());
                    return units <= 0 ? 0 : supplyUnits(units, 1f, 0f, null, commodityID, ind);
                }
                float mult = 1f;
                for (var entry : supply.getMultMods().entrySet()) {
                    if (!RAW_PRODUCTION_MULT.equals(entry.getKey())) mult *= entry.getValue().value;
                }
                float percent = sum(supply.getPercentMods());
                int units = modifiedInt(supply, sum(supply.getFlatMods()), percent, mult);
                if (units <= 0 || mult == 0f) return 0;
                return supplyUnits(units, mult, percent, supply.getMultStatMod(RAW_PRODUCTION_MULT), commodityID, ind);
            }
            MutableStat statSupply = supply.createCopy();
            MutableStat.StatMod rawMultiplier = statSupply.getMultStatMod(RAW_PRODUCTION_MULT);
            if (rawMultiplier != null) statSupply.unmodifyMult(RAW_PRODUCTION_MULT);
            if (statSupply.getModifiedInt() <= 0 || statSupply.getMult() == 0f) return 0;
            for (AoTDSupDemListener listener : AoTDCommodityEconSpecManager.getListeners()) {
                listener.applyEffectsOnMutableStatCopySupply(statSupply,ind,commodityID);
            }
            return supplyUnits(statSupply.getModifiedInt(), statSupply.getMult(), statSupply.getPercentMod(),
                    rawMultiplier, commodityID, ind);
        }

        private static int supplyUnits(float units, float mult, float percent, MutableStat.StatMod rawMultiplier,
                                       String commodityID, Industry ind) {
            CommoditySpecAPI spec = Global.getSettings().getCommoditySpec(commodityID);
            if (units > 0f) units += AoTDAPCImpl.outputSizeBonus(ind) * mult * (1f + percent / 100f);
            int amount = (int) Math.floor(AoTDCommodityEconSpecManager.getEconSpec(commodityID).getSupplyMult()
                    * units * spec.getEconUnit() * econMult);
            return rawMultiplier == null ? amount : (int) Math.floor(amount * (double) rawMultiplier.value);

        }

        @Override
        public int getRawUnitsFromDemand(MutableStat dem, MarketAPI market, String commodityID,Industry ind) {
            if (canReadDirectly(dem)) {
                if (dem.isUnmodified() && Float.isFinite(dem.getBaseValue())) return demandUnits(Math.round(dem.getBaseValue()), commodityID, ind);
                float flat = sum(dem.getFlatMods());
                MutableStat.StatMod applied = dem.getFlatStatMod("ind_dr");
                if (applied != null && ind != null) {
                    MutableStat reduction = ind.getDemandReduction();
                    if (reduction.getFlatStatMod(AoTDIndustryData.source) != null && applied.value == -reduction.getModifiedInt()) {
                        int restored = modifiedInt(reduction, replacedFlat(reduction, AoTDIndustryData.source, 0f),
                                sum(reduction.getPercentMods()), reduction.computeMultMod());
                        flat = replacedFlat(dem, "ind_dr", -restored);
                    }
                }
                return demandUnits(modifiedInt(dem, flat, sum(dem.getPercentMods()), dem.computeMultMod()), commodityID, ind);
            }
            MutableStat statDem = dem.createCopy();
            for (AoTDSupDemListener listener : AoTDCommodityEconSpecManager.getListeners()) {
                listener.applyEffectsOnMutableStatCopyDemand(statDem,ind,commodityID);
            }
            MutableStat.StatMod applied = statDem.getFlatStatMod("ind_dr");
            if (applied != null && ind != null) {
                MutableStat reduction = ind.getDemandReduction();
                if (reduction.getFlatStatMod(AoTDIndustryData.source) != null && applied.value == -reduction.getModifiedInt()) {
                    reduction = reduction.createCopy();
                    reduction.unmodifyFlat(AoTDIndustryData.source);
                    statDem.modifyFlat("ind_dr", -reduction.getModifiedInt());
                }
            }
            return demandUnits(statDem.getModifiedInt(), commodityID, ind);
        }

        private static int demandUnits(int effective, String commodityID, Industry ind) {
            if (effective <= 0) return 0;
            float multiplier = AoTDCommodityEconSpecManager.getEconSpec(commodityID).getDemandMult();
            CommoditySpecAPI spec = Global.getSettings().getCommoditySpec(commodityID);
            return (int) Math.floor(multiplier * effective * spec.getEconUnit() * econMult
                    * AoTDAPCImpl.demandMultiplier(ind, commodityID));
        }

        private boolean canReadDirectly(MutableStat stat) {
            return (getClass() == AoTDBaseDemSupCalc.class || getClass() == AoTDExponentialSupDemCalc.class)
                    && stat.getClass() == MutableStat.class && AoTDCommodityEconSpecManager.getListeners().isEmpty();
        }

        // Match RC10 createCopy/recompute even if an exposed modifier map was edited directly.
        private static float sum(java.util.Map<String, MutableStat.StatMod> modifiers) {
            float total = 0f;
            for (MutableStat.StatMod mod : modifiers.values()) total += mod.value;
            return total;
        }

        private static float replacedFlat(MutableStat stat, String key, float replacement) {
            float total = 0f;
            for (var entry : stat.getFlatMods().entrySet()) {
                total += key.equals(entry.getKey()) ? replacement : entry.getValue().value;
            }
            return total;
        }

        private static int modifiedInt(MutableStat stat, float flat, float percent, float mult) {
            float base = stat.getBaseValue();
            return Math.round((base + base * percent / 100f + flat) * mult);
        }

        @Override
        public int convertRawUnitsToSupply(float units, MarketAPI market, String commodityID) {

            if (units <= 0) return 0;

            CommoditySpecAPI spec = Global.getSettings().getCommoditySpec(commodityID);
            float supplyMult = AoTDCommodityEconSpecManager
                    .getEconSpec(commodityID)
                    .getSupplyMult();

            float denom = supplyMult * spec.getEconUnit() * econMult;

            if (denom <= 0f) return 0;

            float base = units / denom;

            if (base <= 0f) return 0;



            // ---------- LINEAR MODE ----------
            return (int) Math.floor(base);
        }


        @Override
        public int convertRawUnitsToDemand(float units, MarketAPI market, String commodityID) {

            if (units <= 0) return 0;

            CommoditySpecAPI spec = Global.getSettings().getCommoditySpec(commodityID);
            float demandMult = AoTDCommodityEconSpecManager
                    .getEconSpec(commodityID)
                    .getDemandMult();

            float denom = demandMult * spec.getEconUnit() * econMult;

            if (denom <= 0f) return 0;

            float base = units / denom;

            if (base <= 0f) return 0;


            // ---------- LINEAR MODE ----------
            return (int) Math.floor(base);
        }

    }

