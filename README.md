# AoTD - Theory of Toolbox - Scheduler Fork

Version `2.0.2-spp3` provides the Ashes of the Domain economy module for
Starsector `0.98.5a-RC10`. Its JAR is built from the full upstream 2.0.2
source tree at `4e73fb4` with the V11 scheduler integration. Global economy ticks use batched price and
trade calculations. Opening a colony refreshes its local economy. The fork checks
the Prepatcher production profile at startup.

## Requirements

- Starsector 0.98.5a-RC10
- LazyLib 3.0
- Ashlib 2.3.1
- Building Menu Overhaul 2.2.1
- [StarsectorPrepatcher](https://github.com/cyrrp/StarsectorPrepatcher) for RC10 with the V11 scheduler bridge. Tested with 0.20.0 and 0.21.0.

## Installation

1. Back up your saves. Install the dependencies and follow StarsectorPrepatcher's
   setup instructions to activate its Java agent.
2. Move any existing Theory of Toolbox installation out of `mods/`.
   The fork uses the same mod ID as upstream.
3. Place this fork under `mods/` with `mod_info.json` directly inside its folder.
4. Enable **zz AoTD - Theory of Toolbox - Scheduler Fork** and its dependencies
   in the launcher.

If you started or saved a campaign with the Scheduler Fork, keep using the fork.
Switching back to the original Theory of Toolbox can crash the game when the
economy updates after loading a save.

## Updating from 2.0.2-spp1 or 2.0.2-spp2

Back up the campaign and replace the fork folder. Load your existing campaign
and save it again to remove empty market modifier entries from the save file.
No new game or manual XML editing is needed. The size reduction depends on the
number of markets and commodities in your campaign.

**Keep the backup if you might downgrade.** Saves written by `2.0.2-spp3` use
short XML names that earlier releases cannot read.

## Building from source

Use JDK 17 with `javac` and `jar` on your PATH. Run `./build-jar.ps1`
in PowerShell or `bash build-jar.sh` in Bash. Both write
`jars/AoTDToolboxTheory.jar`.

When the checkout is under `mods/`, the build finds the game automatically.
For another layout, set `STARSECTOR_ROOT` to the game directory.
`MODS_ROOT` defaults to its `mods/` directory.

Compilation also needs the Vaults of Knowledge 6.0.1, Seats of Power 3.3.1,
Nexerelin and HMI JARs. To supply any companion JAR outside an installed mod,
set `DEPS_DIR` to a directory containing it. The build checks that directory
first and accepts plain or version-prefixed names such as `ashlib.jar` or
`2.3.1-ashlib.jar`.
