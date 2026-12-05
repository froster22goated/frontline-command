# Frontline Command (Minecraft 1.21.1, NeoForge)

Smart AI soldiers for modded warfare, with an RTS commander mode.

- **Infantry** use TACZ / Vic's Point Blank guns, wear Fracture Point armor and Curios clothing, and react to sound and light.
- **AI crews** drive Superb Warfare tanks, helicopters and jets.
- **You** command it all from a free-fly RTS camera, or possess any unit and fight as it.

Download the jar from this repository's **Releases** page and put it in your `mods` folder. All integrations are optional and switch on automatically when the mod is installed:

| Mod | What it adds |
|---|---|
| TACZ (1.2.0+) | Soldiers fire TACZ guns with real TACZ shooting and reload animations. Attachments can be edited. |
| Vic's Point Blank | Soldiers fire VPB guns. Simple add/clear attachment editing. |
| Superb Warfare | AI-driven tanks, IFVs, helicopters and jets with crews (SW itself needs *Kotlin for Forge*). |
| Fracture Point + Curios + GeckoLib | Armor, uniforms, balaclavas and shoulder pads on soldiers. First-person sleeves show your uniform or armor. |
| Ragdollified | Soldiers ragdoll on death; explosions throw the bodies. The body keeps its armor, uniform and gear (nothing drops). |
| Presence Footsteps | Soldiers automatically get PF footstep sounds (PF treats them as bipeds). |
| Iris / Sodium | Soldiers render with player render types, so shader packs treat them like players. |

## Quick start

1. Join a world in Creative, or as an operator.
2. Press **F** to open the commander (RTS) view. Press **F** or **Esc** to leave.
3. Pick a tab on the right sidebar: **Troops**, **Ground**, **Air** or **Orders**.
4. Set up the unit, then click **Place: click the map** and click the ground.

## Commander view

**Top bar**
- **Pause / ½× / 1× / 2× / 4×:** pause or change the game speed.
- **AI: live / paused:** freezes every AI while the world keeps running.
- **Side:** which team you command.
- **Exit.**

**Camera:** WASD, Space and Shift to fly; right-drag to look; mouse wheel to zoom.

**Selecting units**
- Left-click a unit to select it, or drag a box over several.
- **Ctrl+1–9** saves a group; **1–9** recalls it.

**Mouse orders**

| Input | Order |
|---|---|
| Right-click ground | Move |
| Ctrl + right-click | Attack-move |
| Right-click an enemy | Attack it |
| Right-click a vehicle | Board it |
| Alt + right-click (aircraft selected) | Land |

**Keys:** **H** stop / hold · **G** dismount · **X** possess · **P** pause · **Delete** remove the selected units (vehicles with their crew) · **Esc** exit.

**Troops tab**
- **Unit: … ▼** opens **Saved units**: the built-in templates and your own presets. Double-click one to spawn with it. It is copied, so editing the unit never changes the saved preset. **Save current unit** stores what you set up under a name, and asks before overwriting.
- Team, mode, smartness, squad size and formation.
- **Edit loadout / AI…** opens the loadout editor. It sets gun and attachments, off-hand, armor, Curios (uniform, mask, shoulder pads…), skin, ammo, grenades, and all AI stats.

**Ground and Air tabs**
- The list shows every Superb Warfare vehicle, including those from addons such as Frontline Combat Pack and AshVehicle; pick one. The tag on the right says which mod a vehicle comes from.
- Type in **Search vehicles...** to filter by name. **Mod: All** cycles through the mods that add vehicles (Shift-click goes back). The mouse wheel scrolls the list 3 rows at a time (Shift: 8).
- Frontline Combat Pack engines have to be started. AI crews do this themselves, so a vehicle may sit for a few seconds before it moves; FCP helicopters spin their rotor up for about 20 seconds before they lift off.
- **Crew: ON/OFF** chooses between a full AI crew and an empty vehicle.
- **Gun seats** also fills the gunner seats.
- **Edit crew loadout** sets the crew's gear.
- Team, mode and crew smartness.
- **Helicopters** spawn and take off anywhere.
- **Jets need a runway:** click the start of a flat strip, then the far end (40+ blocks). **Reset runway** clears it. Jets take off from it and come back to land on it.

**Orders tab** (for the selected units)
- **Modes:**

  | Mode | Behaviour |
  |---|---|
  | Attack | Advances on enemies and pushes to effective range. |
  | Defend | Holds an area around its anchor and fights from cover. |
  | Flank | Moves around the enemy's side before engaging. |
  | Hold | Never moves unless ordered; fires from where it stands. |
  | Patrol | Walks between points around its anchor and investigates noises. |
  | Suppress | Keeps fire on the enemy's last known position to pin them. |
  | Ambush | Stays hidden and holds fire until enemies come close. |
  | Retreat | Falls back to its anchor while returning fire. |
  | Follow | Follows the commander or squad leader. |

- **Fire discipline:** Fire at will / Return fire / Hold fire.
- **Formation:** line, wedge, column, circle, spread.
- **Commands:** Stop, Dismount, Resupply, Heal, **Possess**, Edit units (change the loadout of units already placed).
- **Save unit as preset…** saves the selected soldier's full configuration (gear, curios, AI settings, team). Spawn it again from Troops > Unit, or anywhere with `/frontline preset spawn <name>`.

## Possessing a unit

Select one unit and press **X** (or the Possess button).
- You take its place with its gun, armor, Curios, health and seat. Its vehicle seat works too: drive the tank yourself.
- **F** returns to the commander and puts the AI back in control.
- **\\** releases the unit where you stand.

In first person, your arms show the unit's uniform or armor sleeves. This works in the vanilla hand view and in TACZ gun viewmodels, e.g. the Fracture Point black uniform.

## How the soldiers think

- **Senses**
  - Vision uses a field of view, range, darkness and the target's movement.
  - Hearing picks up gunshots (suppressed guns are quieter), explosions, impacts and close footsteps.
  - **Light** gives you away: flashlights, lasers and muzzle flashes at night.
- **Smartness (0–100 %)** scales reaction time, spotting, how well cover is chosen, flanking, grenade use, target priority and headshots.
- **Courage** decides how quickly a unit is suppressed and when a wounded unit falls back.
- **Combat**
  - Takes cover when hurt, suppressed or reloading. Low health means cover first, then bandaging (if allowed).
  - Peeks to shoot, reloads with the gun's real animation, and throws grenades at grouped enemies.
- **Versus armor:** infantry without anti-tank weapons hide from tanks and get down when jets attack, instead of wasting bullets.
- **Vehicle crews**
  - Drivers path to orders.
  - Gunners lead their targets.
  - Helicopters make gun runs.
  - Jets dive, strafe and land back on their runway.
  - Vehicles never run dry: crews carry a virtual creative ammo box.

## Commands (`/frontline …`, operator)

| Command | What it does |
|---|---|
| `squad <team> <count> <pos> [smartness]` | Spawn soldiers. |
| `deploy <vehicle id> <team> <pos> [crew] [airborne]` | Spawn a Superb Warfare vehicle with a crew. Ground-start jets get a 150-block runway. |
| `move <units> <pos>` | Order units to a position. |
| `land <units> <pos>` | Send aircraft to land at a runway. |
| `pause` / `play` / `speed <x>` / `aipause` | Battle time controls. |
| `status` | Battle overview. |
| `debug <units>` | Print what each soldier's brain is doing. |
| `vehicle info` | Vehicle AI state (+ `keys/mouse/calibrate…` for testing). |
| `clear` | Remove soldiers and mass battle units. |
| `army <team> <count> soldiers [pos]` | Spawn a mass battle army of riflemen. |
| `army <team> <count> vehicle <id> [pos]` | Spawn a mass battle army of a ground vehicle (tanks, cars), crewed. |
| `preset list` | List saved unit presets. |
| `preset spawn <name> [count] [pos]` | Spawn soldiers from a saved preset where you stand (or at `pos`). Quote names with spaces. |
| `preset save <name> <soldier>` | Save a placed soldier's configuration as a preset. |
| `preset delete <name>` | Delete a saved preset. |

## Big battles and performance

- **Mass battle armies:** set **Army** on the Troops or Ground tab (50 up to 25,000), or use `/frontline army`. Units far from you become lightweight records with a fast combat model and are drawn as simple team-coloured shapes with tracers. Within about 128 blocks they turn back into real soldiers and vehicles with the full AI. Records you box-select can be given move and attack orders like any other unit.
- **Far units as shapes:** soldiers beyond 96 blocks and vehicles beyond 160 blocks are drawn as simple shapes instead of full models.
- **Cheaper AI:** spatial index for spotting, per-tick budgets for pathfinding and line-of-sight, and a faster sight ray.
- **Limits:** aircraft and boats always stay real units. The record combat model is an approximation of the real fight.
- **Settings** in `config/frontline-common.toml`:
  - `performance`: `pathsPerTick`, `sightRaysPerTick`
  - `mass_battle`: `enabled`, `detailRange`, `maxDetailedUnits` (default 400), `swapsPerTick`
  - `rendering`: `soldierDetailDistance`, `vehicleDetailDistance`

## Notes and limits

- **Vic's Point Blank:** first-person hands are drawn by VPB itself, so sleeves can't be added there. In TACZ and the vanilla hand view they work.
- **Vanilla-style armor sleeves** (iron etc.) only cover the upper arm, so in a gun view you mostly see the bare forearm. That matches the armor texture and isn't a bug.
- **Superb Warfare** needs *Kotlin for Forge* installed.
- **Point Blank attachments** are add/clear only; TACZ has a full slot editor.

## Building from source

Needs Java 21 (Gradle can download it for you).

```powershell
powershell -ExecutionPolicy Bypass -File .\fetch-libs.ps1
.\gradlew.bat build
```

The first command downloads the optional mods that Frontline compiles against into `libs\`. They are not bundled with Frontline. The built jar goes to `build\libs\`.
