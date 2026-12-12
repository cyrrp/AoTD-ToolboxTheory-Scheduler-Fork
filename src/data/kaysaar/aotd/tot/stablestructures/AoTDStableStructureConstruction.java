package data.kaysaar.aotd.tot.stablestructures;

import ashlib.data.plugins.misc.AshMisc;
import ashlib.data.plugins.ui.models.resizable.map.CustomEntityIconComponent;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.InteractionDialogImageVisual;
import com.fs.starfarer.api.campaign.*;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.impl.campaign.CampaignObjective;
import com.fs.starfarer.api.impl.campaign.ids.Submarkets;
import com.fs.starfarer.api.impl.campaign.ids.Entities;
import com.fs.starfarer.api.impl.campaign.ids.Factions;
import com.fs.starfarer.api.impl.campaign.rulecmd.salvage.Objectives;
import com.fs.starfarer.api.util.Misc;
import data.kaysaar.aotd.tot.entities.AoTDStableStructureScaffold;
import data.kaysaar.aotd.tot.ids.AoTDTags;
import data.kaysaar.aotd.tot.misc.AoTDToolboxMisc;
import data.kaysaar.aotd.tot.stablestructures.impl.AoTDPlanetarySolarArrayImpl;
import org.lwjgl.util.vector.Vector2f;

import java.util.Objects;

public class AoTDStableStructureConstruction {
    public static final String SCAFFOLD = "aotd_scaffold";
    public static final String OVERLAY = "aotd_scaffold_overlay";
    public static final String ORIGINAL_LOCATION = "$originalStableLocation";
    public static final String USES_STABLE_LOCATION = "$aotd_uses_stable_location";
    public static final String WIDGET_ORDER = "$aotd_structure_widget_order";
    public static final float DOWNGRADE_REFUND_MULT = 0.4f;
    public static final float SHUTDOWN_REFUND_MULT = 0.4f;
    public static final String UI_REFRESH_VERSION = "$aotd_system_structure_ui_refresh_version";

    public static long getUIRefreshVersion(StarSystemAPI system) {
        if (system == null) return 0L;
        Object version = system.getMemoryWithoutUpdate().get(UI_REFRESH_VERSION);
        return version instanceof Number ? ((Number) version).longValue() : 0L;
    }

    public static void requestUIRefresh(StarSystemAPI system) {
        if (system == null) return;
        system.getMemoryWithoutUpdate().set(UI_REFRESH_VERSION, getUIRefreshVersion(system) + 1L);
    }

    public static boolean canClaimStructure(SectorEntityToken token) {
        if (!AoTDToolboxMisc.isSystemStructure(token) || token.getFaction() == null
                || token.getFaction().isPlayerFaction()) return false;
        StarSystemAPI system = token.getStarSystem();
        if (system == null || system.getCenter() == null || !system.getAllEntities().contains(token)) return false;
        FactionAPI owner = AshMisc.getClaimingFaction(system.getCenter());
        return owner != null && owner.isPlayerFaction();
    }

    public static boolean claimStructure(SectorEntityToken token) {
        if (!canClaimStructure(token)) return false;

        Object stored = token.getMemoryWithoutUpdate().get(AoTDStableStructureSpecManager.memKeyInEntities);
        AoTDStableStructureImpl impl = stored instanceof AoTDStableStructureImpl current
                && current.getCurrentlyTiedEntity() == token && current.isCurrentImplementation() ? current : null;
        if (impl != null) impl.unapply();

        if (token.getCustomPlugin() instanceof CampaignObjective) {
            new Objectives(token).control(Factions.PLAYER);
        } else {
            token.setFaction(Factions.PLAYER);
        }
        if (impl != null) {
            if (impl.upgradeScaffold != null && !impl.upgradeScaffold.isExpired()) {
                impl.upgradeScaffold.setFaction(Factions.PLAYER);
            }
            if (impl instanceof AoTDLinkedStructureImpl linked && linked.linkedEntities != null) {
                for (SectorEntityToken part : linked.linkedEntities) {
                    if (part != null && !part.isExpired()) part.setFaction(Factions.PLAYER);
                }
            }
            if (impl.isFunctional()) impl.apply();
        }
        requestUIRefresh(token.getStarSystem());
        return true;
    }

    public static AoTDStableStructureImpl getBaseStructure(AoTDStableStructureImpl selected) {
        return selected.getConstructionStagesFromBase().getFirst().getImplClassInstance();
    }

    public static boolean isStablePoint(SectorEntityToken token) {
        return token != null && Entities.STABLE_LOCATION.equals(token.getCustomEntityType());
    }

    public static boolean canStart(AoTDStableStructureImpl selected, AoTDStableStructureImpl base,
                                   StarSystemAPI system, SectorEntityToken focus, Vector2f position) {
        if (system == null || position == null || !Float.isFinite(position.x) || !Float.isFinite(position.y)) return false;
        FactionAPI faction = AshMisc.getClaimingFaction(system.getCenter());
        if (faction == null || !faction.isPlayerFaction()) return false;
        AoTDSystemStructureCapacityManager.update(system);
        if (!AoTDToolboxMisc.hasAvailableSystemStructureSlot(system)) return false;
        if (focus != null && (focus.isExpired() || focus.getContainingLocation() != system
                || !system.getAllEntities().contains(focus))) return false;
        if (isStablePoint(focus) && AoTDToolboxMisc.isStoryCriticalStructure(focus)) return false;
        if (isStablePoint(focus) && focus.getMemoryWithoutUpdate().contains(AoTDStableStructureSpecManager.memKeyInEntities)) return false;
        if (focus != null && !isStablePoint(focus) && Vector2f.sub(position, focus.getLocation(), null).length() <= focus.getRadius()) return false;
        if (base instanceof AoTDLinkedStructureImpl linked && !linked.canPlaceAt(system, focus, position)) return false;
        if (selected.getSpec() == null || base.getSpec() == null) return false;
        return selected.isAvailableToBuild(system, faction) && base.isAvailableToBuild(system, faction)
                && Global.getSector().getPlayerFleet().getCargo().getCredits().get() >= Math.max(0f, selected.getUpfrontBuildCostCredits());
    }

    public static AoTDStableStructureImpl start(AoTDStableStructureImpl selected, StarSystemAPI system,
                                                SectorEntityToken focus, Vector2f position) {
        AoTDStableStructureImpl base = getBaseStructure(selected);
        if (!canStart(selected, base, system, focus, position)) return null;
        CustomCampaignEntityAPI scaffold = system.addCustomEntity(Misc.genUID(),
                base.getSpecEntity().getDefaultName() + " (Under construction)", SCAFFOLD,
                Global.getSector().getPlayerFaction().getId());
        scaffold.getMemoryWithoutUpdate().set(USES_STABLE_LOCATION, isStablePoint(focus));
        if (isStablePoint(focus)) {
            copyPosition(focus, scaffold);
            scaffold.getMemoryWithoutUpdate().set(ORIGINAL_LOCATION, focus);
        } else if (focus != null) {
            float radius = Vector2f.sub(position, focus.getLocation(), null).length();
            scaffold.setCircularOrbitPointingDown(focus, Misc.getAngleInDegrees(focus.getLocation(), position), radius, 120f);
        } else {
            scaffold.setLocation(position.x, position.y);
            scaffold.setFacing(90f);
        }
        scaffold.addTag(AoTDTags.AOTD_OBJECTIVE);
        scaffold.addTag(CustomEntityIconComponent.SHOW_ONLY_ICON_ON_MAP);
        base.setCurrentlyAssignedToken(scaffold);
        if (base instanceof AoTDLinkedStructureImpl linked) linked.setConstructionFocus(focus);
        ((AoTDStableStructureScaffold) scaffold.getCustomPlugin()).setImplToConstruct(base);
        setPresentation(scaffold, base);
        if (!base.startBuilding(selected.id)) {
            scaffold.getMemoryWithoutUpdate().unset(AoTDStableStructureSpecManager.memKeyInEntities);
            system.removeEntity(scaffold);
            scaffold.setExpired(true);
            return null;
        }
        if (isStablePoint(focus)) {
            system.removeEntity(focus);
            new Objectives().updateOrbitingEntities(system, focus, scaffold);
        }
        if (base instanceof AoTDLinkedStructureImpl linked) linked.onConstructionStarted();
        requestUIRefresh(system);
        return base;
    }

    public static void setPresentation(CustomCampaignEntityAPI scaffold, AoTDStableStructureImpl impl) {
        CustomEntitySpecAPI spec = impl.getSpecEntity();
        scaffold.setRadius(Math.max(spec.getDefaultRadius(),
                (float) Math.hypot(spec.getSpriteWidth(), spec.getSpriteHeight()) * 0.6f));
        if (spec.getInteractionImage() != null) {
            scaffold.setCustomInteractionDialogImageVisual(new InteractionDialogImageVisual(spec.getInteractionImage(), 480f, 300f));
        }
    }

    public static SectorEntityToken showUpgradeScaffold(AoTDStableStructureImpl impl) {
        SectorEntityToken current = impl.currentlyAssignedToken;
        CustomCampaignEntityAPI overlay = current.getContainingLocation().addCustomEntity(Misc.genUID(), null,
                OVERLAY, current.getFaction().getId());
        overlay.clearTags();
        overlay.addTag(CustomEntityIconComponent.SHOW_ONLY_ICON_ON_MAP);
        copyPosition(current, overlay);
        setPresentation(overlay, impl);
        ((AoTDStableStructureScaffold) overlay.getCustomPlugin()).setImplToConstruct(impl);
        return overlay;
    }

    public static void removeOverlay(SectorEntityToken overlay) {
        if (overlay == null) return;
        if (overlay.getContainingLocation() != null) overlay.getContainingLocation().removeEntity(overlay);
        overlay.setExpired(true);
    }

    public static SectorEntityToken createFinishedEntity(AoTDStableStructureImpl previous, AoTDStableStructureImpl next) {
        SectorEntityToken current = previous.currentlyAssignedToken;
        LocationAPI location = current.getContainingLocation();
        String name = null;
        if (!SCAFFOLD.equals(current.getCustomEntityType())
                && !Objects.equals(current.getName(), previous.getSpecEntity().getDefaultName())) name = current.getName();
        CustomCampaignEntityAPI built = location.addCustomEntity(Misc.genUID(), name, next.id, current.getFaction().getId());
        copyPosition(current, built);
        built.addTag(AoTDTags.AOTD_OBJECTIVE);
        if (current.hasTag(AoTDTags.STORY_CRITICAL)) built.addTag(AoTDTags.STORY_CRITICAL);
        if (current.hasTag(AoTDTags.AOTD_IGNORE_SYSTEM_STRUCTURES))
            built.addTag(AoTDTags.AOTD_IGNORE_SYSTEM_STRUCTURES);
        Object widgetOrder = current.getMemoryWithoutUpdate().get(WIDGET_ORDER);
        if (widgetOrder != null) built.getMemoryWithoutUpdate().set(WIDGET_ORDER, widgetOrder);
        Object original = current.getMemoryWithoutUpdate().get(ORIGINAL_LOCATION);
        if (original != null) built.getMemoryWithoutUpdate().set(ORIGINAL_LOCATION, original);
        if (current.getMemoryWithoutUpdate().contains(USES_STABLE_LOCATION)) {
            built.getMemoryWithoutUpdate().set(USES_STABLE_LOCATION,
                    current.getMemoryWithoutUpdate().getBoolean(USES_STABLE_LOCATION));
        } else if (SCAFFOLD.equals(current.getCustomEntityType())) {
            built.getMemoryWithoutUpdate().set(USES_STABLE_LOCATION, original != null);
        }
        float disruption = previous.getDisruptedDays();
        if (disruption > 0f) built.getMemoryWithoutUpdate().set(next.getDisruptedKey(), true, disruption);
        return built;
    }

    public static void replaceEntity(AoTDStableStructureImpl previous, AoTDStableStructureImpl next, SectorEntityToken built) {
        SectorEntityToken current = previous.currentlyAssignedToken;
        LocationAPI location = current.getContainingLocation();
        StarSystemAPI system = current.getStarSystem();
        current.getMemoryWithoutUpdate().unset(AoTDStableStructureSpecManager.memKeyInEntities);
        // Controlled handoff only: ordinary setCurrentlyAssignedToken still rejects accidental moves.
        next.currentlyAssignedToken = null;
        next.setCurrentlyAssignedToken(built);
        location.removeEntity(current);
        new Objectives().updateOrbitingEntities(location, current, built);
        current.setExpired(true);
        requestUIRefresh(system);
    }

    public static boolean canDowngrade(AoTDStableStructureImpl impl) {
        if (impl == null || AoTDToolboxMisc.isStoryCriticalStructure(impl.getCurrentlyTiedEntity())
                || !impl.isCurrentImplementation() || !impl.isPlayerOwned() || impl.isBuilding()) return false;
        AoTDStableStructureSpec spec = impl.getSpec();
        return spec != null && spec.getDowngrade() != null
                && AoTDStableStructureSpecManager.getSpec(spec.getDowngrade()) != null;
    }

    public static int getDowngradeRefund(AoTDStableStructureImpl impl) {
        if (!canDowngrade(impl)) return 0;
        return Math.max(0, Math.round(impl.getBuildCostCredits() * DOWNGRADE_REFUND_MULT));
    }

    public static boolean downgrade(AoTDStableStructureImpl impl) {
        if (!canDowngrade(impl)) return false;
        AoTDStableStructureSpec downgrade = AoTDStableStructureSpecManager.getSpec(impl.getSpec().getDowngrade());
        AoTDStableStructureImpl next = downgrade.getImplClassInstance();
        next.currentAICoreID = impl.currentAICoreID;
        next.currentItemID = impl.currentItemID;
        next.constructionStorage = impl.constructionStorage;
        next.isDisrupted = impl.isDisrupted();

        int refund = getDowngradeRefund(impl);
        SectorEntityToken built = createFinishedEntity(impl, next);
        impl.unapply();
        replaceEntity(impl, next, built);
        if (next.isFunctional()) next.apply();
        if (refund > 0) Global.getSector().getPlayerFleet().getCargo().getCredits().add(refund);
        return true;
    }

    public static boolean canCancelConstruction(AoTDStableStructureImpl impl) {
        return impl != null && !AoTDToolboxMisc.isStoryCriticalStructure(impl.getCurrentlyTiedEntity())
                && impl.isCurrentImplementation() && impl.isPlayerOwned()
                && impl.isBuilding() && !impl.isUpgrading();
    }

    public static boolean canCancelUpgrade(AoTDStableStructureImpl impl) {
        return impl != null && !AoTDToolboxMisc.isStoryCriticalStructure(impl.getCurrentlyTiedEntity())
                && impl.isCurrentImplementation() && impl.isPlayerOwned()
                && (impl.isUpgrading() || (!impl.isBuilding() && impl.ultimateUpgradeId != null));
    }

    public static final float CANCEL_REFUND_MULT = 0.4f;

    public static float getCancelRefundMult(AoTDStableStructureImpl impl) {
        if (!canCancelConstruction(impl) && !canCancelUpgrade(impl)) return 0f;
        return impl.getBuildOrUpgradeProgress() <= 0f ? 1f : CANCEL_REFUND_MULT;
    }

    public static float getCancelStageCost(AoTDStableStructureImpl impl) {
        if (!canCancelConstruction(impl) && !canCancelUpgrade(impl)) return 0f;
        return impl.isBuilding() ? Math.max(0f, impl.getCurrentStageCreditsPaid()) : 0f;
    }

    public static long getCancelRefund(AoTDStableStructureImpl impl) {
        if (!canCancelConstruction(impl) && !canCancelUpgrade(impl)) return 0L;
        long stageRefund = Math.max(0L, Math.round(getCancelStageCost(impl) * (double) getCancelRefundMult(impl)));
        return stageRefund + Math.max(0L, Math.round(impl.getPrepaidUpgradeCredits()));
    }

    public static boolean cancelConstruction(AoTDStableStructureImpl impl) {
        if (!canCancelConstruction(impl)) return false;
        float originalRefund = getCancelStageCost(impl) * (1f - impl.getBuildOrUpgradeProgress());
        float prepaid = impl.getPrepaidUpgradeCredits();
        long refund = getCancelRefund(impl);
        impl.cancelBuilding();
        correctCancelRefund(refund - originalRefund - prepaid);
        return true;
    }

    public static boolean cancelUpgrade(AoTDStableStructureImpl impl) {
        if (!canCancelUpgrade(impl)) return false;
        float originalRefund = getCancelStageCost(impl) * (1f - impl.getBuildOrUpgradeProgress());
        float prepaid = impl.getPrepaidUpgradeCredits();
        long refund = getCancelRefund(impl);
        impl.cancelUpgrade();
        correctCancelRefund(refund - originalRefund - prepaid);
        return true;
    }

    private static void correctCancelRefund(float difference) {
        if (difference > 0f) Global.getSector().getPlayerFleet().getCargo().getCredits().add(difference);
        else if (difference < 0f) Global.getSector().getPlayerFleet().getCargo().getCredits().subtract(-difference);
    }

    public static boolean canShutDown(AoTDStableStructureImpl impl) {
        return impl != null && !AoTDToolboxMisc.isStoryCriticalStructure(impl.getCurrentlyTiedEntity())
                && impl.isCurrentImplementation() && impl.isPlayerOwned() && impl.canBeShutDown();
    }

    public static long getShutdownRefund(AoTDStableStructureImpl impl) {
        if (!canShutDown(impl)) return 0L;
        if (canCancelConstruction(impl)) return getCancelRefund(impl);
        long refund = Math.max(0L, Math.round(impl.getCumulativeCreditCost() * (double) SHUTDOWN_REFUND_MULT));
        if (canCancelUpgrade(impl)) refund += getCancelRefund(impl);
        else refund += Math.max(0L, Math.round(impl.getPrepaidUpgradeCredits()));
        return refund;
    }

    public static boolean shutDown(AoTDStableStructureImpl impl) {
        if (!canShutDown(impl)) return false;
        if (canCancelConstruction(impl)) {
            cancelConstruction(impl);
            return true;
        }

        SectorEntityToken current = impl.currentlyAssignedToken;
        LocationAPI location = current.getContainingLocation();
        StarSystemAPI system = current.getStarSystem();
        if (location == null) return false;

        long refund = Math.max(0L, Math.round(impl.getCumulativeCreditCost() * (double) SHUTDOWN_REFUND_MULT));

        if (canCancelUpgrade(impl)) cancelUpgrade(impl);
        else if (impl.getPrepaidUpgradeCredits() > 0f) impl.clearQueuedUpgrades();

        returnInstalledEquipment(impl);
        impl.notifyRemoved();
        restoreStableLocation(current);

        location.removeEntity(current);
        current.setExpired(true);
        if (impl instanceof AoTDPlanetarySolarArrayImpl array && Global.getSettings().getModManager().isModEnabled("Terraforming & Station Construction")) {
            MarketAPI market = array.getTargetMarket();
            if (market != null) market.removeIndustry("BOGGLED_STELLAR_REFLECTOR_ARRAY", MarketAPI.MarketInteractionMode.REMOTE, false);
        }
        if (refund > 0L) Global.getSector().getPlayerFleet().getCargo().getCredits().add(refund);
        requestUIRefresh(system);
        return true;
    }

    public static void returnInstalledEquipment(AoTDStableStructureImpl impl) {
        if (impl.getAICoreId() != null) {
            CargoAPI cargo = Global.getSector().getPlayerFleet().getCargo();
            for (MarketAPI market : AoTDStableStructureImpl.getSystemStorageMarkets(impl.getCurrentlyTiedEntity().getStarSystem())) {
                cargo = market.getSubmarket(Submarkets.SUBMARKET_STORAGE).getCargo();
                break;
            }
            cargo.addCommodity(impl.getAICoreId(), 1);
        }
        if (impl.getItemId() != null && Global.getSettings().getSpecialItemSpec(impl.getItemId()) != null) {
            Global.getSector().getPlayerFleet().getCargo().addSpecial(new SpecialItemData(impl.getItemId(), null), 1);
        }
    }

    public static void cancelScaffold(AoTDStableStructureImpl impl) {
        SectorEntityToken current = impl.currentlyAssignedToken;
        if (!SCAFFOLD.equals(current.getCustomEntityType())) return;
        LocationAPI location = current.getContainingLocation();
        StarSystemAPI system = current.getStarSystem();
        restoreStableLocation(current);
        current.getMemoryWithoutUpdate().unset(AoTDStableStructureSpecManager.memKeyInEntities);
        location.removeEntity(current);
        current.setExpired(true);
        requestUIRefresh(system);
    }

    private static void restoreStableLocation(SectorEntityToken current) {
        if (current == null || current.getContainingLocation() == null
                || AoTDToolboxMisc.shouldIgnoreSystemStructure(current)) return;

        // Naturally spawned and legacy structures have no placement flag, but still occupy a stable location.
        // Explicitly free-placed structures carry the flag set to false and must not create stable points.
        boolean usesStableLocation = current.getMemoryWithoutUpdate().contains(USES_STABLE_LOCATION)
                ? current.getMemoryWithoutUpdate().getBoolean(USES_STABLE_LOCATION)
                : !SCAFFOLD.equals(current.getCustomEntityType());
        if (!usesStableLocation) return;

        LocationAPI location = current.getContainingLocation();
        CustomCampaignEntityAPI stableLocation = location.addCustomEntity(
                Misc.genUID(), null, Entities.STABLE_LOCATION, Factions.NEUTRAL);
        copyPosition(current, stableLocation);
        new Objectives().updateOrbitingEntities(location, current, stableLocation);
    }

    public static void copyPosition(SectorEntityToken from, SectorEntityToken to) {
        if (from.getOrbit() != null) to.setOrbit(from.getOrbit().makeCopy());
        else to.setOrbit(null);
        to.setLocation(from.getLocation().x, from.getLocation().y);
        to.setFacing(from.getFacing());
    }
}
