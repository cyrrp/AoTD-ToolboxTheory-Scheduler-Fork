# Changelog

## 2.0.2-spp3

- Reduced campaign save size by skipping empty production and demand entries
  in market memory and shortening frequently repeated XML class names.
  Active modifiers and their timers remain linked during saves.
- Existing 2.0.2 Scheduler Fork campaigns benefit on the next save. Back up
  before updating. Earlier releases cannot read the new XML names.
- Retained the V11 bridge and the existing Prepatcher requirements.

## 2.0.2-spp2

- Fixed a launcher dependency check that disabled the Scheduler Fork, Seats of
  Power and Vaults of Knowledge with StarsectorPrepatcher 0.21.0. The fork
  still requires StarsectorPrepatcher and checks its V11 bridge at startup.
- Compatible with StarsectorPrepatcher 0.20.0 and 0.21.0 on Starsector
  0.98.5a-RC10. Economy behavior and the fork's save format are unchanged.

## 2.0.2-spp1

- Updated to Theory of Toolbox 2.0.2 for Starsector 0.98.5a-RC10 with the V11
  scheduler bridge. The five upstream source files at `4e73fb4` reproduce all
  eight classes changed in the official 2.0.2 JAR.
- Fixed handling of Stellar Shades and Stellar Mirrors with Terraforming &
  Station Construction. System structure widgets now adjust their height and
  image borders while retaining the fork's checks for unavailable sprites.
- Updated the StarsectorPrepatcher requirement to 0.20.0 and corrected the
  fork's version check and download links.

## 2.0.1-spp1

- Rebuilt Theory of Toolbox from all 351 upstream 2.0.1 Java sources for
  Starsector 0.98.5a-RC9, replacing the incomplete JAR in the upstream checkout.
- Added StarsectorPrepatcher 0.19.1 to the mod requirements. This build uses
  the upstream game plugin and RC9 deficit listener.
- Integrated the V11 scheduler bridge, campaign epochs and post-restore market
  reconciliation. Idle commodities skip their additional timer work.
- Restored global one-, two-, and three-step updates and explicit market and Cargo
  UI dispatch. Prices run one market per campaign batch. Internal trade matches
  one faction per batch and publishes before economy listeners run.
- Restored the upstream monthly immigration count and open-market stockpile limit.
  Opening a restored colony now rebuilds local demand allocation. Permanent flat
  modifiers can sleep after their source map has been read.
- Local Resources tooltips use stockpile snapshots. Domain and Economy tabs build
  panels on selection, including Production Lines. Wonder completion now notifies
  the scheduler around the market change.
