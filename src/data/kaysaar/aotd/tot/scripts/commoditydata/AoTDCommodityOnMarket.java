package data.kaysaar.aotd.tot.scripts.commoditydata;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.econ.CommodityOnMarketAPI;
import com.fs.starfarer.api.campaign.econ.CommoditySpecAPI;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.combat.MutableStatWithTempMods;
import com.fs.starfarer.api.combat.StatBonus;
import com.fs.starfarer.api.util.Misc;
import com.fs.starfarer.campaign.econ.CommodityOnMarket;
import com.fs.starfarer.campaign.econ.Economy;
import com.fs.starfarer.campaign.econ.Market;
import com.fs.starfarer.campaign.econ.PriceCalculator;
import com.fs.starfarer.campaign.econ.reach.CommodityMarketData;

import data.kaysaar.aotd.tot.plugins.ReflectionUtilis;
import data.kaysaar.aotd.tot.scripts.economy.AoTDEconomy;

public class AoTDCommodityOnMarket extends CommodityOnMarket {
    public static AoTDCommodityOnMarket getComMarketInstanceSave(MarketAPI market,String id){
        if(!(market.getCommodityData(id) instanceof AoTDCommodityOnMarket)){
            AoTDEconomy.pruneCommoditiesThatMightAppear((Market) market);
        }
        return (AoTDCommodityOnMarket) market.getCommodityData(id);
    }

    public AoTDCommodityOnMarket(Market market, String commodityId) {
        this(market, commodityId, true);
    }

    public static AoTDCommodityOnMarket createUnprepared(Market market, String commodityId) {
        return new AoTDCommodityOnMarket(market, commodityId, false);
    }

    private AoTDCommodityOnMarket(Market market, String commodityId, boolean initializeValues) {
        super(market, commodityId);
        ReflectionUtilis.setPrivateVariableFromSuperclass("available", this, new AoTDAvailableStat(0f));

        ReflectionUtilis.setPrivateVariableFromSuperclass("supplyPrice", this, new EffectivePriceCalculator(this));
        ReflectionUtilis.setPrivateVariableFromSuperclass("demandPrice", this, new EffectivePriceCalculator(this));

        getAoTDAvailableStat().getSupplyDemandData(this, initializeValues);
    }

    public int stocks;

    public void setStocks(int stocks) {
        this.stocks = stocks;
    }

    public int getStocks() {
        return stocks;
    }

    public void setDef(int def, float days, String deficitId, String desc) {
        this.getExcDefData().setDeficit(def, this, days, deficitId);
    }

    public void setExc(int exc, float days, String excessId, String desc) {
        this.getExcDefData().setExcess(exc, this, days, excessId);
    }

    @Override
    public void updateCalc() {
        final CommoditySpecAPI spec = getSpec();
        getDemandPrice().setBasePrice(spec.getBasePrice());
        getDemandPrice().setVariability(spec.getPriceVariability());
        getDemandPrice().setDemand(getDemand().getDemandValue());
        getSupplyPrice().setBasePrice(spec.getBasePrice());
        getSupplyPrice().setVariability(spec.getPriceVariability());
        getSupplyPrice().setDemand(getDemand().getDemandValue() + getGreed().getModifiedInt());
    }

    @Override public void reapplyEventMod() {}

    public int getDef() {
        return Math.min(getExcDefData().getEffectiveDeficit(this), getAoTDAvailableStat().getSupplyDemandData(this).getTotalRawUnitsFromDemand());
    }

    public AoTDExcDefData getExcDefData() {
        return ((AoTDAvailableStat) getAvailableStat()).getData();
    }

    public void resetExcessOrDeficit() {
        getExcDefData().reset();
    }

    public int getExc() {
        return getExcDefData().getEffectiveExcess(this);
    }

    public int supply, demand;

    @Override
    public int getMaxDemand() {
        return Math.min(1, demand);
    }

    @Override
    public int getMaxSupply() {
        return supply;
    }

    @Override
    public void setMaxDemand(int i) {
        this.demand = i;
    }

    @Override
    public void setMaxSupply(int i) {
        this.supply = i;
    }


    public AoTDSupplyDemandData getSupplyDemandData() {
        return getAoTDAvailableStat().getSupplyDemandData(this);
    }

    public AoTDSupplyDemandData peekSupplyDemandData() {
        return getAoTDAvailableStat().peekSupplyDemandData();
    }

    public AoTDSupplyDemandData getSupplyDemandDataWithoutRefresh() {
        return getAoTDAvailableStat().getSupplyDemandData(this, false);
    }

    public boolean doesImport() {
        return getSupplyDemandData().getExport(this) < 0;
    }

    public int getDefQuantity() {
        return getDef();
    }


    // Vanilla constructors register data through this public setter. Keep a mirror
    // to avoid reflective field lookup on every UI/route read.
    private transient volatile CommodityMarketData cachedMarketData;

    @Override
    public void setCommodityMarketData(CommodityMarketData data) {
        super.setCommodityMarketData(data);
        cachedMarketData = data;
    }

    @Override
    public CommodityMarketData getCommodityMarketData() {
        CommodityMarketData data = cachedMarketData;
        if (data instanceof AoTDCommodityMarketData) return data;
        // Compatibility fallback for load or code that populated the vanilla field.
        Object stored = ReflectionUtilis.getPrivateVariableFromSuperClass("commodityMarketData", this);
        if (stored instanceof AoTDCommodityMarketData) {
            cachedMarketData = (CommodityMarketData) stored;
            return cachedMarketData;
        }
        AoTDCommodityMarketData created = new AoTDCommodityMarketData(
                this.getId(), this.getMarket().getEconGroup());
        this.setCommodityMarketData(created);
        return created;
    }

    @SuppressWarnings("all")
    Object readResolve() {

        if (this.getAvailableStat() == null) {
            ReflectionUtilis.setPrivateVariableFromSuperclass("available", this, new AoTDAvailableStat(0f));
        }

        if (this.getTradeMod() == null) {
            ReflectionUtilis.setPrivateVariableFromSuperclass("tradeMod", this, new MutableStatWithTempMods(0f));
        }

        if (this.getTradeModPlus() == null) {
            ReflectionUtilis.setPrivateVariableFromSuperclass("tradeModPlus", this, new MutableStatWithTempMods(0f));
        }

        if (this.getTradeModMinus() == null) {
            ReflectionUtilis.setPrivateVariableFromSuperclass("tradeModMinus", this, new MutableStatWithTempMods(0f));
        }

        ReflectionUtilis.invokeMethodWithAutoProjection("setCommodity", this, Global.getSettings().getCommoditySpec(this.getId()));
        if (this.getPlayerDemandPriceMod() == null) {
            ReflectionUtilis.invokeMethodWithAutoProjection("playerDemandMod", this, new StatBonus());
        }
        this.getSupplyDemandDataWithoutRefresh().getEconSpec();


        if (this.getPlayerSupplyPriceMod() == null) {
            ReflectionUtilis.invokeMethodWithAutoProjection("playerSupplyMod", this, new StatBonus());
        }

        ReflectionUtilis.setPrivateVariableFromSuperclass("supplyPrice", this, new EffectivePriceCalculator(this));
        ReflectionUtilis.setPrivateVariableFromSuperclass("demandPrice", this, new EffectivePriceCalculator(this));
        final PriceCalculator supply = (PriceCalculator) this.getSupplyPrice();
        final PriceCalculator demand = (PriceCalculator) this.getDemandPrice();

        final CommoditySpecAPI spec = getSpec();
        supply.setBasePrice(spec.getBasePrice());
        demand.setBasePrice(spec.getBasePrice());

        supply.setVariability(spec.getPriceVariability());
        demand.setVariability(spec.getPriceVariability());

        this.updateCalc();
        return this;
    }

    public CommoditySpecAPI getSpec() {
        return ((CommodityOnMarketAPI) this).getCommodity();
    }

    public AoTDAvailableStat getAoTDAvailableStat() {
        return (AoTDAvailableStat) this.getAvailableStat();
    }

    @Override
    public void updateMaxSupplyAndDemand() {
        AoTDSupplyDemandData data = getSupplyDemandDataWithoutRefresh();
        for (Industry industry : getMarket().getIndustries()) {
            this.setDemandLegal(industry.isDemandLegal(this));
        }
        if (this.getAvailableStat().getBaseValue() != 0) {
            this.getAvailableStat().setBaseValue(0f);
        }

        if (!data.tryUpdateSupplyDemandData(getMarket())) return;
        int nextSupply = data.getEconSpec().getCalculationScript().convertRawUnitsToSupply(
                data.getTotalRawUnitsFromSupply(), getMarket(), getSpec().getId());
        int nextDemand = data.getEconSpec().getCalculationScript().convertRawUnitsToDemand(
                data.getTotalRawUnitsFromDemand(), getMarket(), getSpec().getId());
        supply = nextSupply;
        demand = nextDemand;
    }

    @Override
    public float getUtilityOnMarket() {
        CommoditySpecAPI spec = getSpec();
        float baseUtility = spec.getUtility();

        if (!spec.isExotic()) {
            return baseUtility;
        }

        AoTDEconomy economy = AoTDEconomy.getInstance();
        MarketAPI originMarket = economy == null ? null : economy.getMarketThreadSave(spec.getOrigin());

        float rangeForMaxExoticDemand = Economy.RANGE_FOR_MAX_EXOTIC_DEMAND;
        float exoticUtilityMult = Economy.EXOTIC_UTILITY_MULT;

        if (originMarket == null) {
            return baseUtility * exoticUtilityMult;
        }

        float distanceFromOriginLY = Misc.getDistanceLY(
                originMarket.getLocation(),
                getMarket().getLocation());

        float distanceUtilityMult = 1f
                + exoticUtilityMult
                        * Math.min(
                                distanceFromOriginLY / rangeForMaxExoticDemand,
                                1f);

        return baseUtility * distanceUtilityMult;
    }

    @Override
    public MutableStatWithTempMods getTradeModPlus() {
        if (super.getTradeModPlus() == null) {
            ReflectionUtilis.setPrivateVariableFromSuperclass("tradeModPlus", this, new MutableStatWithTempMods(0f));
        }
        return super.getTradeModPlus();
    }

    @Override
    public int getDeficitQuantity() {
        if (getDef() <= 0) return 0;
        float trade = getTradeMod().getModifiedValue()
            + getTradeModPlus().getModifiedValue()
            + getTradeModMinus().getModifiedValue();
        int deficit = Math.round(getDef() - trade);

        return Math.max(0, deficit);
    }

    public int getExcessQuantityFromTrade() {
        float trade = getTradeMod().getModifiedValue()
            + getTradeModPlus().getModifiedValue()
            + getTradeModMinus().getModifiedValue();

        return Math.max(0, Math.round( trade));
    }

    @Override
    public int getExcessQuantity() {
        float excess = getExc();
        if (excess <= 0) {
            float trade = getTradeMod().getModifiedValue()
                    + getTradeModPlus().getModifiedValue()
                    + getTradeModMinus().getModifiedValue();
            float effectiveOversurplus = Math.max(getSupplyDemandData().getTotalRawUnitsFromDemand()*2,getSpec().getEconUnit()*3);
            return (int) Math.max(0, trade - effectiveOversurplus);
        }
        float trade = getTradeMod().getModifiedValue()
                + getTradeModPlus().getModifiedValue()
                + getTradeModMinus().getModifiedValue();

        return Math.max(0, Math.round(excess + trade));
    }
}
