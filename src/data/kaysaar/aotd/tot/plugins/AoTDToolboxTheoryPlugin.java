package data.kaysaar.aotd.tot.plugins;


import data.kaysaar.aotd.tot.recipes.AoTDNewIndustryDefaults;
import data.kaysaar.aotd.tot.conditions.AoTDRecipeCondition;
import ashlib.data.plugins.coreui.CommandTabMemoryManager;
import com.fs.starfarer.api.BaseModPlugin;
import com.fs.starfarer.api.Global;
import com.thoughtworks.xstream.XStream;
import data.kaysaar.aotd.tot.scripts.commoditydata.*;
import data.kaysaar.aotd.tot.scripts.trade.route.AoTDEconomyFleetAssigmentAI;

import com.fs.starfarer.api.campaign.CustomCampaignEntityAPI;
import com.fs.starfarer.api.campaign.CustomEntitySpecAPI;
import com.fs.starfarer.api.campaign.StarSystemAPI;
import com.fs.starfarer.api.campaign.econ.*;
import com.fs.starfarer.api.impl.SharedUnlockData;
import com.fs.starfarer.api.impl.campaign.graid.StandardGroundRaidObjectivesCreator;
import com.fs.starfarer.api.impl.campaign.ids.*;
import com.fs.starfarer.api.impl.campaign.intel.bar.events.BarEventManager;
import com.fs.starfarer.api.impl.campaign.intel.bar.events.DeliveryBarEventCreator;
import com.fs.starfarer.api.impl.campaign.intel.bar.events.SpecBarEventCreator;
import com.fs.starfarer.api.impl.campaign.submarkets.BlackMarketPlugin;
import com.fs.starfarer.api.impl.campaign.submarkets.LocalResourcesSubmarketPlugin;
import com.fs.starfarer.api.impl.campaign.submarkets.MilitarySubmarketPlugin;
import com.fs.starfarer.api.impl.campaign.submarkets.OpenMarketPlugin;
import com.fs.starfarer.api.impl.codex.CodexDataV2;
import com.fs.starfarer.api.impl.codex.CodexEntryPlugin;
import com.fs.starfarer.api.impl.codex.CodexEntryV2;
import com.fs.starfarer.api.loading.IndustrySpecAPI;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.util.DelayedActionScript;
import com.fs.starfarer.api.util.Misc;
import com.fs.starfarer.campaign.econ.Economy;
import data.campaign.submarkets.HMI_ExecMarketPlugin;
import data.campaign.submarkets.HMI_ScrapMarketPlugin;
import ashlib.data.plugins.events.AshlibBaseEventManager;
import data.kaysaar.aotd.tot.events.AoTDTradeDemandEvent;
import data.kaysaar.aotd.tot.events.AoTDContrabandDemandEvent;
import data.kaysaar.aotd.tot.events.AoTDColonyDemandShockEvent;
import data.kaysaar.aotd.tot.events.TradeVolatilitySettings;
import data.kaysaar.aotd.tot.codex.AoTDToTIndustryEntryCodex;
import data.kaysaar.aotd.tot.events.unique.*;
import data.kaysaar.aotd.tot.ids.AoTDTags;
import data.kaysaar.aotd.tot.industries.AoTDToolboxPopAndInfra;
import data.kaysaar.aotd.tot.intel.bar.events.AoTDDeliveryBarEventCreator;
import data.kaysaar.aotd.tot.listeners.*;
import data.kaysaar.aotd.tot.produciton.specs.AoTDProductionSpecManager;
import data.kaysaar.aotd.tot.raids.AoTDStandardGroundRaidObjectivesCreator;
import data.kaysaar.aotd.tot.compat.SchedulerBridge;
import data.kaysaar.aotd.tot.scripts.economy.AoTDEconomy;
import data.kaysaar.aotd.tot.scripts.economy.AoTDEconomyRestoreCoordinator;
import data.kaysaar.aotd.tot.scripts.economy.AoTDGlobalEconomyCoordinator;
import data.kaysaar.aotd.tot.scripts.coreui.IndustryTooltipPlacer;
import data.kaysaar.aotd.tot.scripts.coreui.listeners.ColonyUIListener;
import data.kaysaar.aotd.tot.scripts.coreui.listeners.MarketContextListenerInjector;
import data.kaysaar.aotd.tot.scripts.economy.AoTDIndustryData;
import data.kaysaar.aotd.tot.scripts.economy.AoTDRuntimeEpoch;
import data.kaysaar.aotd.tot.compat.MarketRegistry;
import data.kaysaar.aotd.tot.scripts.submarket.aotd.AoTDBlackMarketPlugin;
import data.kaysaar.aotd.tot.scripts.submarket.aotd.AoTDLocalResourcesSubmarketPlugin;
import data.kaysaar.aotd.tot.scripts.submarket.aotd.AoTDMilitarySubmarketPlugin;
import data.kaysaar.aotd.tot.scripts.submarket.aotd.AoTDOpenMarketPlugin;
import data.kaysaar.aotd.tot.scripts.submarket.hmi.AoTDHMI_ExecMarketPlugin;
import data.kaysaar.aotd.tot.scripts.submarket.hmi.AoTDHMI_ScrapMarketPlugin;
import data.kaysaar.aotd.tot.scripts.submarket.nex.AoTDxNexBlackMarketPlugin;
import data.kaysaar.aotd.tot.scripts.submarket.nex.AoTDxNexLocalResourcesSubmarketPlugin;
import data.kaysaar.aotd.tot.scripts.submarket.nex.AoTDxNexMilitarySubmarketPlugin;
import data.kaysaar.aotd.tot.scripts.submarket.nex.AoTDxNexOpenMarketPlugin;
import data.kaysaar.aotd.tot.scripts.trade.contracts.AoTDTradeContractManager;
import data.kaysaar.aotd.tot.scripts.trade.contracts.rewards.creators.AoTDContractRewardCreatorManager;
import data.kaysaar.aotd.tot.scripts.trade.contracts.rewards.creators.AoTDPlayerContractCreatorManager;
import data.kaysaar.aotd.tot.scripts.trade.contracts.rewards.creators.impl.playercontracts.CivilianSupplyProgram;
import data.kaysaar.aotd.tot.scripts.trade.contracts.rewards.creators.impl.playercontracts.FuelLogisticProgram;
import data.kaysaar.aotd.tot.scripts.trade.contracts.rewards.creators.impl.playercontracts.PlayerIssuedSupplyContract;
import data.kaysaar.aotd.tot.scripts.trade.contracts.rewards.creators.impl.playercontracts.StrategicArmamentSupply;
import data.kaysaar.aotd.tot.scripts.trade.contracts.rewards.creators.impl.rewards.GenericAICoreCreator;
import data.kaysaar.aotd.tot.scripts.trade.contracts.rewards.creators.impl.rewards.GenericBlueprintCreator;
import data.kaysaar.aotd.tot.scripts.trade.contracts.rewards.creators.impl.rewards.GenericSpecialItemCreator;
import data.kaysaar.aotd.tot.scripts.trade.route.AoTDEconomyRouteManager;
import data.kaysaar.aotd.tot.stablestructures.AoTDStableStructureAdvanceScript;
import data.kaysaar.aotd.tot.stablestructures.AoTDLinkedStructureImpl;
import data.kaysaar.aotd.tot.stablestructures.impl.AoTDPlanetarySolarArrayImpl;
import data.kaysaar.aotd.tot.stablestructures.AoTDStableStructureImpl;
import data.kaysaar.aotd.tot.stablestructures.AoTDStableStructureSpec;
import data.kaysaar.aotd.tot.stablestructures.AoTDStableStructureSpecManager;
import data.kaysaar.aotd.tot.strings.AoTDIndTags;
import data.kaysaar.aotd.tot.strings.AoTDTradeTags;
import data.kaysaar.aotd.tot.ui.core.CommoditiesPanelInjector;
import data.kaysaar.aotd.tot.ui.core.GrandProjectLabelInjector;
import data.kaysaar.aotd.tot.ui.core.DomainTabListener;
import exerelin.campaign.submarkets.Nex_BlackMarketPlugin;
import exerelin.campaign.submarkets.Nex_LocalResourcesSubmarketPlugin;
import exerelin.campaign.submarkets.Nex_MilitarySubmarketPlugin;
import exerelin.campaign.submarkets.Nex_OpenMarketPlugin;
import org.apache.log4j.Logger;

import java.util.*;

import static data.kaysaar.aotd.tot.misc.AoTDToolboxMisc.setIndustryOnPlanet;
import static com.fs.starfarer.api.impl.codex.CodexDataV2.*;


public class AoTDToolboxTheoryPlugin extends BaseModPlugin implements MarketContextListenerInjector {
    public static final Logger log = Global.getLogger(AoTDToolboxTheoryPlugin.class);
    public static LinkedHashMap<String, String> marketsToReplace = new LinkedHashMap<>();

    public static void loadMarketsToReplace() {
        if (Global.getSettings().getModManager().isModEnabled("nexerelin")) {
            marketsToReplace.put(Nex_OpenMarketPlugin.class.getName(), AoTDxNexOpenMarketPlugin.class.getName());
            marketsToReplace.put(Nex_BlackMarketPlugin.class.getName(), AoTDxNexBlackMarketPlugin.class.getName());
            marketsToReplace.put(Nex_MilitarySubmarketPlugin.class.getName(), AoTDxNexMilitarySubmarketPlugin.class.getName());
            marketsToReplace.put(Nex_LocalResourcesSubmarketPlugin.class.getName(), AoTDxNexLocalResourcesSubmarketPlugin.class.getName());
        }
        if (Global.getSettings().getModManager().isModEnabled("HMI")) {
            marketsToReplace.put(HMI_ScrapMarketPlugin.class.getName(), AoTDHMI_ScrapMarketPlugin.class.getName());
            marketsToReplace.put(HMI_ExecMarketPlugin.class.getName(), AoTDHMI_ExecMarketPlugin.class.getName());
        }
        marketsToReplace.put(OpenMarketPlugin.class.getName(), AoTDOpenMarketPlugin.class.getName());
        marketsToReplace.put(BlackMarketPlugin.class.getName(), AoTDBlackMarketPlugin.class.getName());
        marketsToReplace.put(MilitarySubmarketPlugin.class.getName(), AoTDMilitarySubmarketPlugin.class.getName());
        marketsToReplace.put(LocalResourcesSubmarketPlugin.class.getName(), AoTDLocalResourcesSubmarketPlugin.class.getName());


    }

    public static boolean isGeneratingSector = false;


    @Override
    public void onApplicationLoad() throws Exception {
        SchedulerBridge.initialize();
        SchedulerBridge.requireProductionProfile();
        AoTDContractRewardCreatorManager.addCreator(GenericBlueprintCreator.class.getName(), new GenericBlueprintCreator());
        AoTDContractRewardCreatorManager.addCreator(GenericSpecialItemCreator.class.getName(), new GenericSpecialItemCreator());
        AoTDContractRewardCreatorManager.addCreator(GenericAICoreCreator.class.getName(), new GenericAICoreCreator());
        PlayerIssuedSupplyContract creatorAPI = new PlayerIssuedSupplyContract();
        AoTDPlayerContractCreatorManager.addCreator(creatorAPI.getBaseIdForContract(), creatorAPI);

        FuelLogisticProgram creatorAPI2 = new FuelLogisticProgram();
        AoTDPlayerContractCreatorManager.addCreator(creatorAPI2.getBaseIdForContract(), creatorAPI2);

        StrategicArmamentSupply creatorAPI3 = new StrategicArmamentSupply();
        AoTDPlayerContractCreatorManager.addCreator(creatorAPI3.getBaseIdForContract(), creatorAPI3);

        CivilianSupplyProgram creatorAPI4 = new CivilianSupplyProgram();
        AoTDPlayerContractCreatorManager.addCreator(creatorAPI4.getBaseIdForContract(), creatorAPI4);
        AoTDStableStructureSpecManager.init();
        data.kaysaar.aotd.tot.recipes.AoTDIndustryRecipeManager.getInstance().init();

    }


    public String getIndustryStringBasedOnOrder(int positionOnList, String... ids) {
        if (ids == null || ids.length == 0) return null;

        List<IndustrySpecAPI> specs = new ArrayList<>();

        for (String id : ids) {
            IndustrySpecAPI specAPI = Global.getSettings().getIndustrySpec(id);

            if (specAPI != null) {
                specs.add(specAPI);
            }
        }

        // Sort by industry order
        specs.sort(Comparator.comparingInt(IndustrySpecAPI::getOrder));

        // Bounds check
        if (positionOnList < 0 || positionOnList >= specs.size()) {
            return null;
        }

        return specs.get(positionOnList).getId();
    }

    private static void renameObjectiveSpec(String entityId, String displayName) {
        CustomEntitySpecAPI spec = Global.getSettings().getCustomEntitySpec(entityId);
        if (spec == null) {
            log.warn("Could not rename objective: missing spec " + entityId);
            return;
        }

        String previousName = spec.getDefaultName();
        if (displayName.equals(previousName)) return;

        // Prefer the named spec field; fall back to the existing value-based utility.
        ReflectionUtilis.setPrivateVariableFromSuperclass("defaultName", spec, displayName);
        if (!displayName.equals(spec.getDefaultName()) && previousName != null) {
            ReflectionUtilis.replaceFirstStringFieldWithValue(spec, previousName, displayName, false);
        }
        if (!displayName.equals(spec.getDefaultName())) {
            log.warn("Could not rename objective spec " + entityId + " to " + displayName);
        }
    }

    @Override
    public void onAboutToStartGeneratingCodex() {
        // Vanilla objective names: Domain-era originals and standard Sector-made versions.
        renameObjectiveSpec(Entities.COMM_RELAY, "Domain-Era Comm Relay");
        renameObjectiveSpec(Entities.NAV_BUOY, "Domain-Era Nav Buoy");
        renameObjectiveSpec(Entities.SENSOR_ARRAY, "Domain-Era Sensor Array");
        renameObjectiveSpec(Entities.COMM_RELAY_MAKESHIFT, "Comm Relay");
        renameObjectiveSpec(Entities.NAV_BUOY_MAKESHIFT, "Nav Buoy");
        renameObjectiveSpec(Entities.SENSOR_ARRAY_MAKESHIFT, "Sensor Array");
        Global.getSettings().getCustomEntitySpec(Entities.STABLE_LOCATION).getTags().add("aotd_stable_location");
        for (String s : AoTDStableStructureSpecManager.getSpecsList().keySet()) {
            CustomEntitySpecAPI allSpec = Global.getSettings().getCustomEntitySpec(s);
            if (allSpec.getTags().contains(Tags.OBJECTIVE)) {
                allSpec.getTags().remove(Tags.OBJECTIVE);
                allSpec.getTags().add("aotd_objective");
                allSpec.getTags().add(Tags.HAS_INTERACTION_DIALOG);
            }
        }
        AoTDProductionSpecManager.generateSpecsForAllStuff();
        if (Global.getSettings().getGameVersion().contains("0.98a")) {
            if (!Global.getSettings().getGameVersion().equals("0.98a-RC8")) {
                throw new RuntimeException("AoTD Theory of Toolbox: This version of mod for 0.98a game can only be run at exactly 0.98a-RC8 version ");
            }
            MarketAPI test = Global.getFactory().createMarket("test", "test", 3);
            for (CommoditySpecAPI allCommoditySpec : Global.getSettings().getAllCommoditySpecs()) {
                test.getCommodityData(allCommoditySpec.getId()).getAvailableStat().modifyFlat("test", 1090000);
            }
            test.addIndustry(Industries.HEAVYBATTERIES);
            test.addIndustry(Industries.REFINING);

            Industry first = test.getIndustry(getIndustryStringBasedOnOrder(0, Industries.HEAVYBATTERIES, Industries.REFINING));
            Industry second = test.getIndustry(getIndustryStringBasedOnOrder(1, Industries.HEAVYBATTERIES, Industries.REFINING));


            first.getDemand(Commodities.ALPHA_CORE).getQuantity().modifyFlat("test", 20);
            second.getDemand(Commodities.ALPHA_CORE).getQuantity().modifyFlat("test", 40);
            test.getCommodityData(Commodities.ALPHA_CORE).getAvailableStat().modifyFlat("test", 21);

            int firstDeficit = first.getMaxDeficit(Commodities.ALPHA_CORE).two;
            int secondDeficit = second.getMaxDeficit(Commodities.ALPHA_CORE).two;

            if (secondDeficit != 39) {
                throw new RuntimeException("WARNING : AoTD Theory of Toolbox: Market Test Failed. You must replace the 'starfarer.api.jar' file within the game's starsector-core folder with a copy that is located in the '0.98a' folder within the `Ashes of  The Domain - Theory of Toolbox` mod folder.\nYou only need to replace it once, and you won't need to replace it again when you disable the mod.");

            }
        }
        AoTDCommodityEconSpecManager.loadSpecs();
        Economy econ = (Economy) Global.getSector().getEconomy();
        ReflectionUtilis.setPrivateVariableFromSuperclass("economy", Global.getSector(), new AoTDEconomy(econ.isSimMode(), econ));
        loadMarketsToReplace();
        Global.getSettings().getIndustrySpec(Industries.SPACEPORT).addTag(AoTDIndTags.ALWAYS_ACTIVE_NON_PENDING);
        Global.getSettings().getIndustrySpec(Industries.POPULATION).addTag(AoTDIndTags.ALWAYS_ACTIVE_NON_PENDING);
        Global.getSettings().getIndustrySpec(Industries.POPULATION).setPluginClass(AoTDToolboxPopAndInfra.class.getName());
        for (AoTDCommodityEconSpec value : AoTDCommodityEconSpecManager.specs.values()) {
            if (value.econUnitMult != 1f) {
                ReflectionUtilis.invokeMethodWithAutoProjection("setEconUnit", Global.getSettings().getCommoditySpec(value.commodityId), Global.getSettings().getCommoditySpec(value.commodityId).getEconUnit() * value.econUnitMult);
            }
        }

        for (SubmarketSpecAPI allSubmarketSpec : Global.getSettings().getAllSubmarketSpecs()) {
            String clas = (String) ReflectionUtilis.invokeMethodWithAutoProjection("getScriptClass", allSubmarketSpec);
            if (marketsToReplace.containsKey(clas)) {
                ReflectionUtilis.replaceFirstStringFieldWithValue(allSubmarketSpec, clas, marketsToReplace.get(clas), false);
            }
        }
        Global.getSettings().getCommoditySpec(Commodities.SHIPS).getTags().add(AoTDTradeTags.AOTD_DOES_NOT_HAVE_EXCESS);
        Global.getSettings().getCommoditySpec(Commodities.CREW).getTags().add(AoTDTradeTags.IGNORE_SCAVENGERS);
        Global.getSettings().getCommoditySpec(Commodities.MARINES).getTags().add(AoTDTradeTags.IGNORE_SCAVENGERS);

        Global.getSettings().getCommoditySpec(Commodities.CREW).getTags().add(AoTDTradeTags.AOTD_DOES_NOT_HAVE_EXCESS);
        Global.getSettings().getCommoditySpec(Commodities.MARINES).getTags().add(AoTDTradeTags.AOTD_DOES_NOT_HAVE_EXCESS);

    }


    @Override
    public void onCodexDataGenerated() {
        CodexEntryV2 plugin = (CodexEntryV2) CodexDataV2.ROOT.getChildren().stream().filter(x -> x.getId().equals(CodexDataV2.CAT_INDUSTRIES)).findAny().orElse(null);
//        if(plugin!=null){
//            plugin.getChildren().clear();
//            populateIndustries(plugin);
//        }


    }

    public static void populateIndustries(CodexEntryPlugin parent) {
        List<IndustrySpecAPI> specs = Global.getSettings().getAllIndustrySpecs();
        for (final IndustrySpecAPI spec : specs) {
            if (spec.hasTag(Industries.TAG_PARENT)) continue;
            if (spec.hasTag(Tags.HIDE_IN_CODEX)) continue;

            CodexEntryV2 curr = new AoTDToTIndustryEntryCodex(getIndustryEntryId(spec.getId()),
                    spec.getName(), spec.getImageName(), spec) {
                @Override
                public void createTitleForList(TooltipMakerAPI info, float width, ListMode mode) {
                    info.addPara(spec.getName(), Misc.getBasePlayerColor(), 0f);
                    //info.addPara("Industry", Misc.getGrayColor(), 0f);
                    boolean structure = spec.hasTag(Industries.TAG_STRUCTURE);
                    String type = "Industry";
                    if (structure) type = "Structure";
                    info.addPara(type, Misc.getGrayColor(), 0f);

                }

                @Override
                public boolean isVignetteIcon() {
                    return true;
                }

                @Override
                public boolean matchesTags(Set<String> tags) {
                    boolean industry = spec.hasTag(Industries.TAG_INDUSTRY);
                    boolean structure = spec.hasTag(Industries.TAG_STRUCTURE);
                    boolean station = spec.hasTag(Industries.TAG_STATION);
                    if (tags.contains(OTHER) && !industry && !structure && !station) return true;
                    if (tags.contains(INDUSTRIES) && industry) return true;
                    if (tags.contains(STRUCTURES) && structure && !station) return true;
                    if (tags.contains(STATIONS) && station) return true;
                    return false;
                }

                @Override
                public Set<String> getUnlockRelatedTags() {
                    return spec.getTags();
                }

                @Override
                public boolean isUnlockedIfRequiresUnlock() {
                    return SharedUnlockData.get().isPlayerAwareOfIndustry(spec.getId());
                }
            };
            parent.addChild(curr);
        }
    }

    @Override
    public void onNewGameAfterEconomyLoad() {
        Global.getSector().getListenerManager().addListener(new AoTDEconomyDeficitListener());
        Economy econ = (Economy) Global.getSector().getEconomy();
        ReflectionUtilis.setPrivateVariableFromSuperclass("economy", Global.getSector(), new AoTDEconomy(econ.isSimMode(), econ));
        AoTDEconomy econ2 = (AoTDEconomy) Global.getSector().getEconomy();
        bindEconomy(econ2, false, "new-game-economy");
        econ2.runMarketAdjustmentAfterEconomyCreation();
        econ2.rebuildMarketRegistry();
        AoTDEconomy.runningPrePlayerEconomy = true;
        AoTDEconomyRouteManager.install();
        Global.getSector().registerPlugin(new AoTDCoreImplPlugin());

    }
    private static void bindEconomy(AoTDEconomy economy, boolean newCampaign, String reason) {
        if (newCampaign) AoTDRuntimeEpoch.advanceCampaign(economy, reason);
        else AoTDRuntimeEpoch.advanceEconomy(economy, reason);
        MarketRegistry.clear();
    }

    public static boolean afterSaveState = true;

    @Override
    public void configureXStream(XStream x) {
        super.configureXStream(x);
        AoTDAvailableStat.configureModifierSave(x);
        x.alias("aotdCom", AoTDCommodityOnMarket.class);
        x.alias("aotdAvail", AoTDAvailableStat.class);
        x.alias("aotdProd", AoTDAdditionalProdData.class);
        x.alias("aotdSD", AoTDSupplyDemandData.class);
        x.alias("aotdED", AoTDExcDefData.class);
        x.alias("aotdDem", AoTDMarketDemand.class);
        x.alias("aotdDemData", AoTDMarketDemandData.class);
        x.alias("aotdComData", AoTDCommodityMarketData.class);
        x.alias("aotdIndState", AoTDIndustryData.AoTDIndustryState.class);
        x.alias("aotdCargoQty", AoTDEconomyFleetAssigmentAI.AoTDCargoQuantityData.class);
    }

    @Override
    public void beforeGameSave() {
        afterSaveState = false;
        try {
            AoTDGlobalEconomyCoordinator.flushDeliveredTimeForBoundary(AoTDGlobalEconomyCoordinator.BOUNDARY_SAVE);
            // Legacy markets may have no surviving commodity to trigger migration on first use.
            AoTDAvailableStat.upgradeSavedModifiers(Global.getSector().getEconomy().getMarketsCopy());
            super.beforeGameSave();
        } catch (RuntimeException | Error ex) {
            afterSaveState = true;
            throw ex;
        }
    }

    @Override
    public void afterGameSave() {
        afterSaveState = true;
        AoTDEconomyRestoreCoordinator.consumeAfterSave(AoTDEconomy.getInstance());
    }

    @Override
    public void onGameSaveFailed() {
        afterSaveState = true;
        AoTDEconomyRestoreCoordinator.consumeAfterSaveFailure(AoTDEconomy.getInstance());
    }

    public void createEvents() {
        AshlibBaseEventManager.getInstance().addEvent(new AoTDTradeDemandEvent(AoTDTradeDemandEvent.Scope.FACTION));
        AshlibBaseEventManager.getInstance().addEvent(new AoTDTradeDemandEvent(AoTDTradeDemandEvent.Scope.MARKET));
        AshlibBaseEventManager.getInstance().addEvent(new AoTDContrabandDemandEvent(AoTDTradeDemandEvent.Scope.FACTION));
        AshlibBaseEventManager.getInstance().addEvent(new AoTDContrabandDemandEvent(AoTDTradeDemandEvent.Scope.MARKET));
//        AshlibBaseEventManager.getInstance().addEvent(new BeyondShippingLanesEvent());
//        AshlibBaseEventManager.getInstance().addEvent(new ComfortableLifeEvent());
//        AshlibBaseEventManager.getInstance().addEvent(new HabitWithinReachEvent());
//        AshlibBaseEventManager.getInstance().addEvent(new LowGradeBonanzaEvent());
//
//        AshlibBaseEventManager.getInstance().addEvent(new SeasonOfConstructionEvent());
//        AshlibBaseEventManager.getInstance().addEvent(new TablesFullEvent());

        AshlibBaseEventManager.getInstance().addEvent(new HiddenStashOfResourcesEvent());
    }

    public static List<StarSystemAPI> getSystemsWithColonies() {
        List<MarketAPI> markets = Global.getSector().getEconomy().getMarketsCopy();
        List<StarSystemAPI> systems = new ArrayList<StarSystemAPI>();
        for (MarketAPI market : markets) {
            StarSystemAPI system = market.getStarSystem();
            if (system != null && !systems.contains(system)) {
                systems.add(system);
            }
        }
        return systems;
    }

    @Override
    public void onGameLoad(boolean newGame) {
        AoTDEconomy economy = AoTDEconomy.getInstance();
        bindEconomy(economy, true, newGame ? "new-game-load" : "save-load");
        if (economy != null) {
            AoTDEconomyRestoreCoordinator.consumeOnGameLoad(economy);
            economy.rebuildMarketRegistry();
        }
        Global.getSector().getGenericPlugins().addPlugin(new AoTDBuildObjectiveTypePicker(), true);
        AoTDNewIndustryDefaults.install();
        AoTDEconomyRouteManager.install();
        AoTDStableStructureAdvanceScript.install();

        if (newGame) {
            if (!Global.getSector().getMemoryWithoutUpdate().getBoolean("$nex_randomSector")) {
                setIndustryOnPlanet("Askonia", "Volturn", "aotd_spaceframe_foundry", null, null, false, null, null);
                setIndustryOnPlanet("Naraka", "Nachiketa", "aotd_spaceframe_foundry", null, null, false, null, null);
                setIndustryOnPlanet("Hybrasil", "Eochu Bres", "aotd_spaceframe_foundry", null, null, false, null, null);
                setIndustryOnPlanet("Thule", "Kazeron", "aotd_spaceframe_foundry", null, null, false, null, null);
            }
            Set<String> missingStructureSpecs = new LinkedHashSet<>();
            for (StarSystemAPI system : Global.getSector().getStarSystems()) {
                AoTDPlanetarySolarArrayImpl.assignExistingArrays(system, Entities.STELLAR_SHADE);
                AoTDPlanetarySolarArrayImpl.assignExistingArrays(system, Entities.STELLAR_MIRROR);
            }
            for (StarSystemAPI systemsWithPlayerColony : getSystemsWithColonies()) {
                for (CustomCampaignEntityAPI customCampaignEntityAPI : systemsWithPlayerColony.getCustomEntitiesWithTag(AoTDTags.AOTD_OBJECTIVE)) {
                    if (customCampaignEntityAPI.isExpired() || customCampaignEntityAPI.hasTag(AoTDLinkedStructureImpl.LINKED_ENTITY)
                            || customCampaignEntityAPI.getMemoryWithoutUpdate().contains(AoTDStableStructureSpecManager.memKeyInEntities)) continue;

                    String entityId = customCampaignEntityAPI.getCustomEntityType();
                    AoTDStableStructureSpec spec = AoTDStableStructureSpecManager.getSpec(entityId);
                    if (spec == null) {
                        if (missingStructureSpecs.add(entityId)) {
                            log.warn("Skipping unregistered system objective " + entityId + " in " + systemsWithPlayerColony.getName()
                                    + ". No matching specification in " + AoTDStableStructureSpecManager.filePath);
                        }
                        continue;
                    }

                    AoTDStableStructureImpl impl = spec.getImplClassInstance();
                    impl.init(entityId);
                    impl.setCurrentlyAssignedToken(customCampaignEntityAPI);
                }
            }
        } else {
            AoTDSystemStructureColonizationListener.restoreClaimedObjectives();
        }
        AoTDCommodityEconSpecManager.loadSpecs();
        createEvents();
        for (String commodityId : TradeVolatilitySettings.colonyShockCommodities) {
            AshlibBaseEventManager.getInstance().addEvent(new AoTDColonyDemandShockEvent(commodityId));
        }
        if (newGame) {
            CommandTabMemoryManager.getInstance().setLastCheckedTab("domain");

        }
        MarketAPI market = Global.getSector().getEconomy().getMarket("sindria");
        if (market != null && market.getFaction().getId().equals(Factions.DIKTAT) && !market.hasCondition("aotd_sindira_fuel_booster")) {
            market.addCondition("aotd_sindira_fuel_booster");
        }
        Global.getSector().getListenerManager().addListener(new AoTDGrandWonderBtnListener(), true);
        Global.getSector().getListenerManager().addListener(new AoTDGrandWonderDecivListener(), true);
        Global.getSector().getListenerManager().addListener(new AoTDCommodityTooltipInjector(), true);
        Global.getSector().getListenerManager().addListener(new FrontierKitSubmarketListener(), true);
        if (newGame) {
            for (MarketAPI marketAPI : Global.getSector().getEconomy().getMarketsCopy()) {
                marketAPI.reapplyConditions();
                for (Industry industry : marketAPI.getIndustries()) {
                    if (!AoTDIndustryData.getInstance(industry.getMarket()).isPending(industry.getId())) {
                        AoTDRecipeCondition.reapplyIndustry(industry);
                    }
                }
            }
        }
        Global.getSector().getListenerManager().addListener(new BMOWonderBlockerListener(), true);
        Global.getSector().addTransientScript(new IndustryTooltipPlacer());
        ColonyUIListener.refresh();
        Global.getSector().getListenerManager().addListener(new DomainTabListener(), true);
        if (CommandTabMemoryManager.getInstance().getLastCheckedTab() != null) {
            if (CommandTabMemoryManager.getInstance().getLastCheckedTab().equalsIgnoreCase("economy") || CommandTabMemoryManager.getInstance().getLastCheckedTab().equalsIgnoreCase("colonies")) {
                CommandTabMemoryManager.getInstance().setLastCheckedTab("domain");
            }
        }

        Global.getSector().getListenerManager().addListener(new AoTDToobloxIndustryListener(), true);
        Global.getSector().addTransientScript(new DelayedActionScript(0.1f) {
            @Override
            public void doAction() {
                BarEventManager bar = BarEventManager.getInstance();
                if (bar.hasEventCreator(DeliveryBarEventCreator.class)) {
                    bar.getCreators().removeIf(x -> x instanceof DeliveryBarEventCreator);
                    bar.addEventCreator(new AoTDDeliveryBarEventCreator());
                }
                bar.getCreators().removeIf(x -> {
                    if (x instanceof SpecBarEventCreator creator) {
                        return creator.getSpec().getId().equals("cpm");
                    }
                    return false;
                });
            }
        });
        if (Global.getSettings().isDevMode()) {
            AoTDTradeContractManager.getInstance().getCurrLevelData().addExp(9000000);

        }
        Global.getSector().getListenerManager().addListener(new AoTDTradeContractRefresh(), true);
        if (newGame) {
            AoTDEconomy.getInstance().doEconomyStepOnNewGameLoad();
            AoTDEconomy.runningPrePlayerEconomy = false;
            AoTDTradeContractManager.getInstance().generateNewContractsForBrowser();

        }
        AoTDCoreUIListener listener = new AoTDCoreUIListener();
        Global.getSector().addTransientScript(listener);
        Global.getSector().getListenerManager().addListener(listener, true);
        Global.getSector().getListenerManager().removeListenerOfClass(StandardGroundRaidObjectivesCreator.class);
        Global.getSector().getListenerManager().addListener(new AoTDStandardGroundRaidObjectivesCreator(), true);
    }

    @Override
    public void reloadListenerContext() {
        ColonyUIListener.addMarketListener(new CommoditiesPanelInjector());
        ColonyUIListener.addMarketListener(new GrandProjectLabelInjector());
    }
}

