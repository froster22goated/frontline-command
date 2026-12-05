# Frontline Command: handoff for a local Claude Code session

Read this first, then `README.md` (features, controls, commands).

## What this is
NeoForge 1.21.1 mod (`modid` `frontline`, package `com.frontline`) that adds a smart AI soldier entity, AI crews for Superb Warfare vehicles, and an RTS commander mode. It was built and tested in a cloud session. The user now runs it in **SK Launcher** on Windows.

- NeoForge 21.1.268, ModDevGradle 2.0.149, Java 21, Mojang mappings (+ Parchment).
- All mod integrations are compile-only against the jars in `libs/` and guarded at runtime by `compat/Mods.java` flags.

## Build on Windows
1. Install a **JDK 21** if none is installed, e.g. `winget install EclipseAdoptium.Temurin.21.JDK`.
2. `powershell -ExecutionPolicy Bypass -File .\fetch-libs.ps1` downloads the compile-time jars into `libs\` (about 134 MB).
3. `.\gradlew.bat build`. Output: `build\libs\frontline-neoforge-1.21.1-0.2.0.jar`.
4. Copy the jar into the SK Launcher instance's `mods` folder, replacing the old one. Ask the user for the instance path.

Game log to read after a test: `<instance>\logs\latest.log`. Crashes go to `<instance>\crash-reports\`.

Since 0.2.0 the mod targets **TaCZ 1.2.0+**. The new SK Launcher instance `frontline-warfare` (`%APPDATA%\.sklauncher\instances\frontline-warfare`, NeoForge 21.1.268) holds the current pack; see "TaCZ 1.2.0 port" below. The older pack (exact versions) was:
- TACZ 1.1.8-hotfix-r7, Superb Warfare 0.8.9.2-hotfix, Kotlin for Forge 5.13.0
- Fracture Point 3.0.0-PT1-fix, GeckoLib 4.9.6, Curios 9.6.1+1.21.1
- Point Blank 2.2.0, Ragdollified 1.1.1, Presence Footsteps 1.12.0-beta.1
- Sodium 0.8.13, Iris 1.8.14-beta.1
- taczaddon 1.1.8.3, TaCZ x Guns Lights 2.8.2, Daffa's Arsenal 3.8.0.2

## Map of the code (`src/main/java/com/frontline`)
- `entity/SoldierEntity`: the soldier.
- `ai/SoldierBrain`: senses, cover, combat. Also `CoverFinder` and `StimulusManager`, which handles sound and light.
- `weapon/*`: TACZ / Point Blank / vanilla weapon handlers.
- `vehicle/VehicleController`: driving and piloting. `ground()` handles tanks, `heli()` helicopters and `jet()` jets. `VehicleAiData` is the per-vehicle state attachment.
- `compat/SuperbCompat`: reflection bridge to Superb Warfare (seats, firing, throttle). `VehicleSupply` gives AI-crewed vehicles a virtual creative ammo box.
- `command/*`: commander orders, spawning (`SpawnService`), possession and `/frontline` commands.
- `client/gui/CommanderScreen`: the RTS screen. `LoadoutScreen` is the loadout editor.
- `client/SleeveRenderer` + `mixin/GeoArmorArmOnlyMixin` + `mixin/PlayerRendererAccessor` + `client/PlayerAnimatorHook`: first-person uniform and armor sleeves (working, tested).
- `FarSight`, `FrontlineConfig`, `client/FarSightClient` + `mixin/TrackedEntityMixin`, `mixin/client/*Far*`: long-range battles.
- `client/SoldierModel` + `client/SoldierAnimations` + `client/TaczSoldierAnim`: TACZ third-person gun animations on soldiers (Player Animator).
- `client/gui/ClientAutoTest`: dev-only scripted client test. Active only with `-Dfrontline.autotest=true`; the `clientTest` run config in `build.gradle` sets it. It opens (or creates) a flat world `ftest` by itself. Modes via environment variables for `runClientTest`: default = commander UI tour; `FL_SLEEVES=true` = first-person arms per outfit, first person → F5 → first person (`FL_GUN=daffas_arsenal:ak47` picks the gun); `FL_RANGE=true` = units at 100–900 blocks (checks they reach the client, follow the server, get drawn). `FL_ANIM=true` = five soldiers with a gun (idle, aim, walk, run, fire then reload) in front of the camera, logs which animations each one plays. `FL_FIGHT=true` = 3 vs 3 firefight with full and half cover walls; logs shots per soldier (in cover, from sidesteps) and one soldier's animated pose every frame (`[animtrace]`). Set `pauseOnLostFocus:false` in the run folder's options.txt, or screenshots show the pause menu. The mods to test against go in the run folder's `mods`.

## Fixed bugs (2026-12-04, awaiting in-game confirmation)

### 1. RTS mode: WASD / Space / Shift didn't move the camera
Cause (confirmed in the NeoForge 21.1.268 sources): `KeyMapping.isDown()` also requires the key's conflict context, and the vanilla movement keys use `IN_GAME`, which is inactive while any screen is open. So `setDown(...)` from `CommanderScreen.tick()` never reached `KeyboardInput`.
Fix: `ClientGameEvents.movement` (NeoForge `MovementInputUpdateEvent`) calls `CommanderScreen.applyCameraInput`, which writes `up/down/left/right/jumping/shiftKeyDown` and the impulses from raw key state (keyboard or mouse binds), and sets sprinting. Skipped while an EditBox is focused.

### 2. Tanks / ground vehicles didn't attack enemy infantry (UI-placed)
Cause: UI-placed vehicles default to DEFEND, and `VehicleController.goal()` never moved a DEFEND vehicle toward a contact. Riflemen without AT hide from armour, so the stationary tank never regained line of sight and never fired (`/frontline deploy` uses ATTACK, which drives in, hence it worked in the cloud test). Also, idle braking pressed BACK at any speed, so a tank already reversing kept accelerating backwards.
Fix:
- `VehicleController.losSpot`: when a known enemy is out of sight, ground vehicles drive to the nearest spot with a clear line from turret height (2.5) to it, sampled on rings around it (cached 40 ticks). The aim point is the enemy's real position if it's within 8 blocks of where it was last seen ("saw it duck behind that wall").
- DEFEND ground vehicles do the same, but only inside `DEFEND_LEASH` (24 blocks) of their anchor, and return home afterwards.
- `engageGoal`: hidden targets → close in (half the distance, min 12) when no LOS spot exists.
- `brakeKey`: brakes against the actual direction of travel (BACK when rolling forward, FORWARD when rolling backward).
- Default mode for vehicles placed from the commander UI is now ATTACK (`CommanderScreen.vehicleMode`, `SpawnService.spawnVehicle`), like infantry and `/frontline deploy`.

Headless test (dedicated dev server, SW + KFF + TACZ, T-90A at origin vs 4 riflemen at 55 blocks with 2-high walls beside them to hide behind; 60 s):
| | original code | fixed |
|---|---|---|
| DEFEND | never moved, 1/4 killed | moved within its area, 1/4 (others out of reach of the area) |
| ATTACK | 1/4 | 4/4 in 42 s (flanked) |
Riflemen in the open at 35 blocks: 4/4 in 2 s. LAV-150 and BMP-2 in ATTACK with cover: 4/4 each.
The harness (`ServerAutoTest`, a `serverTest` run with `-Dfrontline.servertest=true`, logs `[FLTEST]` lines) was removed after testing; ask for it if needed again.
If it still fails in game: `/frontline vehicle info` and `/frontline debug @e[type=frontline:soldier,distance=..10]` near the tank; check the gunner's `vis=` and `primary`, and the vehicle type.

### 3. First-person left arm over the gun after F5 (with a chestplate or uniform)
Cause: when the player wears chest armor or a Fracture Point uniform, `SleeveRenderer` cancels `RenderArmEvent` and draws the arm itself, so `PlayerRenderer#renderHand` never runs, and neither does what other mods hook into it. Player Animator (`playeranimator`, now in the pack) calls `IPlayerModel#playerAnimator_prepForFirstPersonRender()` there, which makes the next `setupAnim` skip the third-person animation. Without it, the third-person gun animation (left arm raised to the handguard) leaked into the first-person arm after switching back from F5.
Fix: `SleeveRenderer` now does the same setup as `renderHand`: `setModelProperties` (via `mixin/PlayerRendererAccessor`) plus `PlayerAnimatorHook.prepForFirstPerson` (reflection, optional). Client test (`sleeveTest` run, Daffa's AK-47, six outfits, first person → F5 → first person): arm identical before and after for all outfits.

## Long-range battles (2026-12-04)
`config/frontline-common.toml`: `battle.battleViewRange` (default 1024 blocks, 0 = vanilla) and `battle.keepBattlesLoaded` (default true). Applies to soldiers and Superb Warfare vehicles (`FarSight.isBattle`).
- Server tracking: `mixin/TrackedEntityMixin` sends them to players within the range, ignoring the view-distance cap and whether the player has the chunk.
- Server simulation: `FarSight.keepBattlesLoaded` (every 20 ticks) puts a 60-tick region ticket (distance 3: the chunk and its neighbours entity-ticking) on each unit's chunk while a player is within range, so far units keep moving and fighting.
- Client: `mixin/client/ClientLevelFarMixin` ticks units in chunks the client hasn't loaded (otherwise they freeze); `EntityRenderDispatcherFarMixin` draws them past the vanilla entity distance and Sodium's section culling; `LevelRendererFarMixin` skips the "section compiled" check for them; `GameRendererFarMixin` pushes the far clip plane past the range.
- Fog: vanilla fog would hide anything past the render distance. Distant Horizons turns vanilla fog off by default (`enableVanillaFog = false`).
- Client vehicle physics: Superb Warfare simulates vehicles on the client and keeps them in the client ticking list. In a chunk the client hasn't loaded there is no ground, so the vehicle fell and was deleted below the world. `FarSightClient.pinIfUnloaded` keeps non-living units there at the last position the server sent (`Entity#getPositionCodec().getBase()`).

Client test (`FL_RANGE=true`, render distance 12, Sodium + SW, fog off like DH): soldiers at 100/300/600/900 and a T-90A at 500 all reached the client, ticked 200/200 server ticks outside the simulation distance (battle tickets), client positions matched the server after 10 s of moves, and all were drawn.

## Soldier gun animations (2026-12-04)
With Player Animator (`playeranimator`) installed, TACZ gives players third-person gun animations, but only players (`PlayerAnimatorCompat.playAnimation` checks for `AbstractClientPlayer`). Soldiers got TACZ's plain gun-hold pose instead.
- `client/TaczSoldierAnim` (loaded only with TACZ + Player Animator) copies TACZ's setup per soldier: the same layers and priorities (lower 93, upper loop 94, upper one-shot 95, rotation 96), the same animation choice as `AnimationManager` (idle `hold_*`, `walk_*`, `run_*`, `crouch_*`, `ride_lower`, `aim_upper`, `lie*`), and the same head / arm / upper-body turn as `AdjustmentYRotModifier`. Animations come from the gun's `getPlayerAnimator3rd()` set (`PlayerAnimatorAssetManager.getAnimations`, package-private, read by reflection).
- Fire: the synced TACZ shoot cooldown rising, or the soldier's synced magazine count dropping, plays `aim_fire_upper` / `normal_fire_upper`. Reload: TACZ's synced reload state starting plays `reload_upper`. (TACZ triggers these from client events that only fire for the local player.)
- Running: new synced `SoldierEntity.RUNNING`, set by `SoldierBrain.moveTo` for speeds >= 1.3 (sprint to cover, flank, charge), cleared when the path ends. It only picks the animation; it doesn't change speed.
- Rendering: `SoldierModel#setupAnim` applies the pose to the parts like Player Animator's `PlayerModelMixin#setEmote` does for players; `SoldierRenderer#setupRotations` applies the whole-body move / turn like `PlayerRendererMixin`.
- Smoothing, NaN guard and switch debounce: see "Remaining shake" under Fixes 2026-12-05.
- Any API mismatch disables the feature with one log line (`Soldier gun animations disabled`) instead of crashing. Without Player Animator soldiers keep the old pose.
Client test (`FL_ANIM=true`, Daffa's AK-47): idle, aim, walk and run soldiers play `hold`, `aim_upper`, `walk_*`, `run_*`; the firing soldier plays the fire animation on every shot and the reload animation when empty.
Also: the `clientTest` run had lost its `gameDirectory = file(System.getenv('FL_RUNDIR') ?: 'run')` line (restored). Without it the test started with no other mods and crashed with `NoClassDefFoundError: CommonGunIndex` from a lambda in `ClientAutoTest`. Event-subscriber classes must not have methods (lambdas included) whose signatures name optional-mod types: NeoForge reads all their method signatures at load.

## Fixes 2026-12-05

### Soldiers shook while animated (turning, walking, shooting)
Cause: vanilla `BodyRotationControl.clientTick` clamps a mob's head to 75 degrees from its body whenever the client thinks it moves (any position wobble counts), using a body yaw the client only guesses. The server's head yaw then arrived and was clamped again, every tick. The `[animtrace]` log showed the whole-body turn snapping to -75 degrees every other tick and sliding about 20 degrees within the tick. Vanilla shows this as a small head twitch; TACZ's animation turns the whole body toward the head, so the whole soldier shook. Players don't have the clamp.
Fix: `SoldierEntity#tickHeadTurn` on the client lets the body follow the head (towards the walking direction while moving, at most 75 degrees from the head, catching up when standing) and never moves the head. The server is unchanged.
Measured over about 7,400 frames: whole-body direction reversals went from 483 (idle soldier) to 3 (soldier fighting).

### Remaining shake: smoothing (later on 2026-12-05)
After the head-clamp fix the user still saw jitter. The `[animtrace]` log showed three more causes:
- TACZ's rotation layer (priority 96, `AdjustmentModifier` + the `empty` animation) scales the head turn and aim pitch by a fade computed from the `empty` animation's tick, which changes every tick. A soldier's head is often 30-75 degrees off its body, so the upper body pumped every tick. Its fade-in divides by `beginTick` = 0, giving NaN at partial tick 0 (one-frame flashes of missing limbs). `TaczSoldierAnim` no longer uses that layer: `turnYaw` / `pitchRad` apply the same turn and pitch directly (body transform, head and arm xRot).
- AI aim snaps: the brain turns the head straight onto targets and every shot sets the rotation. `smoothFacing` eases facing yaw and pitch toward the server values per frame in real time (time constant 0.12 s).
- Animation flicker: walk / stand / run switched every few ticks. Moving now starts above walk speed 0.08 and stops below 0.02, a different animation must be wanted 3 ticks in a row, and the current one plays at least 10 ticks. Crossfade 10 ticks (TACZ: 8).
On top of that, `smoothPart` eases each limb (head, arms, legs, torso) toward its animated pose (time constant 0.07 s) and ignores non-finite values.
Result (fight test, about 7,350 frames of one soldier): largest frame-to-frame jolt in facing 14.4 to 1.0 degrees, arms 12.8 to 2.3, jolts over 3 degrees 29 to 0, animations shorter than 10 ticks 6 to 0, no NaN.

### Soldiers behind a wall too high to shoot over never fired
Cause: `coverTick` only peeked from half cover (`peekable`: stand up and shoot over). Full cover had no way to shoot, so the soldier crouched there for up to 600 ticks while the enemy kept firing. Peeks also ran out after 1-4.
Fix: from full cover, `CoverFinder.peekSpot` finds a spot 1-3 blocks to the side (a straight sidestep) from which a standing soldier sees the threat. The soldier steps out, fires, and steps back. With no such spot it leaves that cover after the minimum hold time (`coverSearchCooldown` 100 so it doesn't go straight back). Peeks refill (one every 80 ticks in cover). The soldier debug line (`/frontline debug`) now shows `cover=x,y,z full|half peeks=N`, plus `sidestep=x,y,z`, `standing` or `noPeekSpot`.
Client test (`FL_FIGHT=true`): 3 vs 3 with AK-47s, 2-high walls beside blue and 1-high walls beside red. A blue soldier in full cover sidestepped out three times and fired 10 rounds from the sidestep spot, and red fired over half cover.

## TaCZ 1.2.0 port, gear on corpses, AI fixes, presets (0.2.0, 2026-12-05)

### TaCZ 1.2.0
- `neoforge.mods.toml` requires TaCZ `[1.2.0,)`. `fetch-libs.ps1` downloads `tacz-neoforge-1.21.1-1.2.0-hotfix.jar`. The public API was source-compatible; the reflection target `PlayerAnimatorAssetManager.getAnimations(ResourceLocation, String)` still exists.
- **Fracture Point 3.0.0-PT1-fix crashes with TaCZ 1.2.0**: its `GunHudOverlayMixin` injects into `handleInventoryAmmo`, which TaCZ 1.2.0 removed. The instance uses a locally patched copy, `fracturepoint-1.21.1-3.0.0-PT1-fix-taczfix.jar`, whose `fracturepoint.mixins.json` has `"defaultRequire": 0`, so injections with no target are skipped. Side effect: Fracture Point's "ammo in the chest rig counts for TaCZ" HUD link may not work. Replace it once Fracture Point ships a TaCZ 1.2.0 build.

- **MCSP (SBW addon) is not in the pack**: its latest version, 1.0.8, targets Superb Warfare 0.8.8, and its `WireGuideMissileMixin` crashes mod loading on 0.8.9.2-hotfix (missing field `launcherVehicle`). The jar is set aside in the scratchpad `stage\removed`. AshVehicle 4.6-8.9 loads, but its `VehicleEntityMixin` (OBB hitboxes) is skipped with a warning; it shadows `getOBB()`, which doesn't exist in SBW 0.8.9-final either, so that was already dead.
- **AshVehicle 4.6-8.9 was built for SBW 0.8.9-final** and crashed on entering a world (`IncompatibleClassChangeError` on `MouseMovementHandler.getMousePos()`). The instance uses `ashvehicle-1.21.1-4.6-8.9-sbw0892fix.jar`, patched with ASM at 21 call sites: `getMousePos()` is static now; `RenderHelper.isInGui()` became `tools.RenderDistanceHelper.isInGui()`; `ProjectileTool.causeCustomExplode` takes `Projectile` instead of `ThrowableItemProjectile`, and the damage-multiplier variants are gone (the multiplier is dropped); `CustomExplosion.Builder.damageMultiplier` was removed (dropped). `DefaultVehicleResource.lodDistance` is now `getLodDistance()`. A link check of every mod against SBW 0.8.9.2-hotfix then reports 0 issues. Redo this if AshVehicle is replaced, or drop the patch once AshVehicle ships an 0.8.9.2 build.
- Full-pack launch (2026-12-05): reaches the main menu in about 30 s. The only errors are cosmetic: two Point Blank GeckoLib animations, one missing AshVehicle item texture, and taczaddon's optional Sophisticated Backpacks hook.

### Addon vehicles in the RTS menu (later on 2026-12-05)
- `VehicleCatalog` used to keep only entity ids in the `superbwarfare` namespace, so addon vehicles never showed. It now takes every `VehicleEntity` from any mod. In the full pack that's 36 ground / 7 air (SBW), 177 / 28 (FCP), 14 / 26 (AshVehicle). The Ground/Air tabs have a search box and a mod filter (`CommanderScreen.vehicleSearch` / `vehicleMod`, list top in `listTop()`), and each row shows a mod tag.
- **Frontline Combat Pack engines:** FCP blocks all input to its wheeled, tracked and helicopter vehicles until the engine runs. Players hold the "Engine Start/Stop (Hold)" key (default H); letting go for 3 ticks aborts. `compat/FcpCompat` calls `EngineControl.holdStart` by reflection, from `SuperbCompat.startEngine`, and `engineReady` waits for FCP's RUNNING state. `ground()` now waits for `engineReady` too, so a starting engine doesn't trigger stuck recovery. Start times are a few seconds for ground vehicles; FCP helicopters spin up for 400 ticks (20 s).
- Test: `$env:FL_ADDONS='true'; $env:FL_RUNDIR='<run dir with SBW, KFF, FCP, AshVehicle in mods>'; .\gradlew.bat runClientTest`. Last run: FCP BTR-80 started and drove 62.8 of 70 blocks, AshVehicle Gepard 63, FCP Mi-17 running after 20 s and lifting off. Screenshots: `addons_menu_*.png`.

### Gear stays on dead soldiers
- `compat/CuriosDeathRules` (registered only with Curios) sets `ALWAYS_KEEP` for every curio on a `SoldierEntity`.
- `ServerEvents` has a LOWEST-priority `LivingDropsEvent` handler that clears and cancels a soldier's drops, so armour, guns and curios stay on the body that Ragdollified draws.
- Test: red soldiers with iron helmet + Fracture Point mask killed, 0 item entities dropped.

### AI fixes (`ai/SoldierBrain`)
- Soldiers no longer flee a friendly grenade that is still in flight; they only dodge enemy grenades, or friendly ones that have landed within 4 blocks.
- Cover search no longer reruns every tick after an armour threat (`state == COVER && cover != null` short-circuits `needsCover`).
- `moveTo` repaths at once if the goal moved over 2 blocks, uses `createPath(pos, 1)` with a ground-level fallback when the path can't reach, and only does the stuck-jump after 40 ticks without progress on a valid path.
- Strafing and stepping aside for a friendly in the line of fire use `sidestep()`, which holds the move for 20 ticks; before, `approach` stopped navigation the next tick so the step never happened.
- A soldier that loses sight of its target lowers its gun (`setAiming(false)`) unless it is suppressing.
- After a fight, ATTACK / FLANK units hold where they are instead of walking back to their spawn anchor.

### Unit presets
- `entity/PresetStore`: presets are NBT files in `config/frontline/presets` (server side for commands, client side for the GUI; both use the same folder in single player).
- `client/gui/PresetScreen`: list of built-in and saved presets with a gear preview; Use, Save current unit (name box, second click to overwrite), Delete.
- Commander Troops tab: "Unit: X ▼" opens the preset list. Vehicle tab: "Crew: X ▼". Orders tab: "Save unit as preset..." reads the selected soldier's loadout from the server (`get_loadout` action → `Net.LoadoutData` packet → `CommanderScreen.onLoadoutData`). `LoadoutScreen` has "Presets...".
- Commands: `/frontline preset list | spawn <name> [count] [pos] | save <name> <soldier> | delete <name>`.

### Testing
- `$env:FL_FIGHT='true'; .\gradlew.bat runClientTest` runs the scripted fight (now also the death-gear and preset checks, ending at t=1380). The dev run uses `run\mods` for the optional mods (TaCZ 1.2.0, Superb Warfare, Fracture Point patched, Curios, GeckoLib, Ragdollified, player-animation-lib, Kotlin for Forge).
- Last run: every soldier fired 170-190 shots, 0 drops on death, preset saved and 2 soldiers spawned from it, no errors in the log.

## Build notes
- Gradle needs a JDK 21: `$env:JAVA_HOME = "$HOME\.gradle\jdks\jdk-21.0.13+9"` before `.\gradlew.bat build`.
- `libs\` can be filled by copying the same jars from the instance's `mods` folder instead of running `fetch-libs.ps1`.
- The project is inside OneDrive. OneDrive turns fresh `build\classes` files into cloud placeholders, and Gradle then fails with "not a regular file" / "Unable to delete". Build to a folder outside OneDrive with an init script containing `gradle.beforeProject { p -> p.layout.buildDirectory.set(new File("C:/some/local/folder/flbuild")) }` and run `.\gradlew.bat -I <that script> build`.

## How the user wants to work
Run things on their PC. They click **Play** in SK Launcher; you build, copy the jar, read `latest.log`, and take screenshots (e.g. PowerShell + `System.Drawing` screen capture) to check visuals. Don't commit or push anything unless asked.
