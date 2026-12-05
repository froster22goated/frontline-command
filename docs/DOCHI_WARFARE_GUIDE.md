# Dochi's Warfare 0.2.9: how it works and what every setting does

This guide was put together from the mod's own jar (code, `neoforge.mods.toml`, and the English language file with every label and tooltip). It covers Dochi's Warfare (`dochi_warfare`) 0.2.9 for NeoForge 1.21.1.

## 1. What the mod actually is

Dochi's Warfare (DW) does **not** add its own soldier entity. It is a **bridge** that takes over existing entities:

| It controls | How |
|---|---|
| **CustomNPCs NPCs** | DW switches on *"TACZ Fire NPC Mode"* on a CustomNPCs NPC. From then on DW runs that NPC's targeting, movement, firing, reloading and cover; most of CustomNPCs' own combat AI stops running. |
| **Superb Warfare vehicles** | DW attaches a "Vehicle AI" to an SW vehicle. The AI drives it, aims and fires its native weapons, and can seat CustomNPCs NPCs as crew. |
| **TACZ / Point Blank guns** | The NPC holds a real gun item. DW fires it through the gun mod (real bullets, real TACZ animations and timing). |

Dependencies, from the mod's own metadata:
- **Required:** TACZ **1.1.8 up to (not including) 1.2**.
- **Optional:** Superb Warfare 0.8.9.1–0.8.9.x, CustomNPCs, Point Blank, Player Animator.

> **Important:** in practice CustomNPCs is needed for the NPC side, because DW has no NPC of its own. If you run TACZ 1.2.x, it is outside DW's supported range, and that alone can cause odd behaviour.

## 2. The items (all used in Creative mode)

| Item | Use |
|---|---|
| **DW Npc Core** (configurator wand) | Right-click a CustomNPCs NPC to open the **NPC editor**. Right-click a Superb Warfare vehicle to open the **Vehicle AI editor**. Right-click the air to open the **clone library** (save an NPC or vehicle with all its DW settings as JSON and summon copies). |
| **DW Mercenary Core** | Right-click a TACZ Fire NPC to set **mercenary contract** terms (hire cost, duration, betrayal rules). |
| **DW Pose Core** | Right-click a CustomNPCs NPC (Steve/Alex model only) to edit non-combat **poses** and gun render offsets. These are saved as pose JSON. |
| **DW Booby Trap Core** | Right-click a block to make it a trap: a password door, a password container, an instant or delayed explosion, or an LRT grenade launch. Right-click the air to list your traps. Put the core away before testing a trap. |
| **Soul stone** (vehicle) | Capture an *empty* vehicle into a soul stone and release it elsewhere. An NPC-filled soul stone can also be used to board crew. |

## 3. The NPC editor (Npc Core on a CustomNPCs NPC)

At the top: **Save** / **Cancel**, a **hover-tooltip toggle**, **Editor help** (a guided tour), **Quick view** (jumps to a section), **Presets** and the **Easy Builder**.

### Presets (one click; keeps your gear, targets, look and contract)
- **Guard Rifleman:** holds its post at 12 blocks, 3-round bursts, 75 % accuracy, and takes cover when hit or reloading.
- **Patroller:** patrols 16 blocks and checks out sounds. Advances to 14 blocks while firing on the move, then returns to patrol.
- **Assault:** pushes to 7 blocks with full-auto fire on the move at 58 % accuracy. Uses cover only briefly.
- **Support Gunner:** 7-block spacing, 18-block stand-off, 5-round bursts, suppression out to 60 blocks, up to 3 peeks from cover.
- **Sniper:** stationary, spots up to 80 blocks, keeps 28 blocks away, 92 % accuracy, relocates to cover within 20 blocks.

**Easy Builder** asks you questions about role, idle behaviour, movement, range, temperament, fire and survival, and builds the settings for you. It has 3 depths: Beginner (7 questions), Intermediate (15–16) and Expert (30+).

### Overview tab
A read-only summary of everything that is actually active:
- policy and stance
- detection distance, angle and delay
- sound ranges
- RPM
- weapons, armor sets and skin pool
- ammo stock and regeneration
- ammo fallback
- targets and tags
- FX

**Check this first when an NPC "does nothing".** It shows the effective values after the server policy has been applied.

### Basic tab
- **TACZ Fire NPC Mode:** DW takes over this NPC's combat.
- **Enabled:** master switch for DW firing on this NPC.
- **Reload:** whether it reloads when the gun is empty.
- **Supply ammo:** refills from DW's *virtual* ammo stock. No magazine items are used.
- **Move while firing:** OFF means it stops to shoot.
- **Tactical Move** (CustomNPCs ranged movement policy):
  - Hold: stay put.
  - Spread: spread out from allies.
  - Compact: regroup.
  - Advance: press forward.
  - Retreat: open distance.
- **Engagement:**
  - Hold: no repositioning.
  - Advance: close in to *Approach Distance*.
  - Retreat: back off to *Retreat Distance*.
- **Movement speeds:** default speed, move-fire speed, retreat-fire speed, and the speed multiplier while reloading.
- **Idle Movement** (no target):
  - Stationary.
  - Area Patrol: around home, within *Idle Home Radius*.
  - Return Only: walk home, then hold.
  - Route Patrol: follows your route points. With no points it builds an automatic 4-point square.
- **Sound Investigation:** Off, Look Only, or Move To Source.
- **Non-Combat Weapon Pose:** Low Ready, Aim Ready, High Ready, TACZ Default (custom pose off) or Custom Pose.
- **Idle facing:** a fixed yaw it returns to (0 = south, -90 = east, 90 = west, 180 = north).
- **Patrol wait:** seconds to wait at each patrol point.
- **Route points:** the X/Y/Z list of patrol points.

### Combat tab (Fire and Range)
- **Stance:**
  - Idle.
  - Ranged.
  - Melee.
  - Auto: switches to melee inside *Melee Switch Range*.
  - Auto Hidden: auto, and hides the weapon while idle.
- **Mode: General / Advanced.** Advanced applies **one** condition rule and uses its own stance while the rule matches:
  - The rule can be: Always, Health Below X, Target Entity, Target Faction or Target Tag.
  - The stance can also be a CustomNPCs stance: Retaliate, Panic, Retreat or No Response.
  - If *Default = General* is ON, the normal settings apply when the rule does not match; otherwise the NPC goes idle.
- **Max distance:** the furthest target it will fire at.
- **Approach / Retreat distance:** see Engagement above.
- **Ally spacing:** blocks it keeps from other DW NPCs.
- **Tactical step distance and step speed; reposition min/max ms:** how far and how often it side-steps (strafes).
- **Burst fire:** shots per burst (a fixed count or a random min–max) and the pause between bursts.
- **Suppression fire:** when it loses sight of you, it keeps shooting at the **last seen position** for *X* ms. Then it watches that spot for *Y* ms without shooting.
- **Retreat fire:** shoots while backing off.
- **Keep distance fire:** holds a preferred distance (ranged only).
- **RPM mode:** TACZ native, a fixed RPM, or a random range.
- **Accuracy %:** 100 adds no extra spread; lower values add random spread.
- **Accuracy ramp:** accuracy rises the longer it tracks a *moving* player in range, up to a maximum. It resets when the target changes.
- **Damage policies:** ranged and melee damage, knockback and attack speed can each come from the weapon's own stats or a custom value.

### Senses tab (Tactical AI)
- **Detect distance** (max 256): how far it notices targets and fires. This is independent of the CustomNPCs aggro range.
- **Detect angle / FOV:** e.g. 120 means 60° to each side; 360 means all around.
- **Detect-to-combat delay (ms):** how long it stares at you before it may shoot.
- **Instant combat angle:** a narrow front cone that skips that delay.
- **Close detection + distance:** notices anything that close regardless of angle. Turn it off for "sneak up behind" gameplay.
- **Idle visual scan:** may look for targets while idle. OFF means it only reacts to sounds and damage.
- **Idle damage alert:** being shot makes it investigate.
- **Last-seen memory:** remembers where it last saw you.
- **Faction defense + radius:** when hit, it tells same-faction allies in range who attacked. They come to help but still need line of sight to fire.
- **Hearing** (event-based, *not* every sound): ranges for player gunshots, reloads, block breaking and block placing. All are capped to the detect distance.

### Cover (per NPC)
Cover only runs **in combat**, and **only if the server's Cover AI switch is ON**.
- **Triggers:**
  - on reload (if enough reload time remains)
  - a single big hit (damage ratio)
  - low health (once)
  - repeated hits (N hits inside a time window)
  - a landed LR Tactical frag grenade nearby
- **Search radius:** 3–12 blocks.
- **Timing:** hold time, low-health hold, cooldown between cover actions, and a hard maximum duration.
- **Peek:** moves to a checked firing side after holding, up to 0–4 peeks.
- **Cover move speed.**

### Ammo tab
- **Ammo stock** (-1 = unlimited) and **max stock**.
- **Regeneration:** +N rounds every X ms.
- **Reload duration:** 0 uses the gun's own reload time.
- **Reload policy:**
  - Normal: reloads when empty.
  - Force Fixed: reloads after N shots.
  - Force Range: reloads after a random N within a range.
- **Ammo-aware switching:** when the magazine and stock are both empty, it switches to melee, or fights unarmed if it has no melee weapon.
- **Ammo exhaustion recovery:** after losing the target for X seconds, it gets one free magazine.

### Grenade tab
Needs **LR Tactical**.
- **Grenade type:** M67, RGN, flash or smoke.
- **Allowed target distance:** min and max.
- **Cluster search radius:** throws when enemies are grouped together.
- **Defensive health threshold.**
- **Cooldown:** in ticks.
- **Fuse:** in ticks.
- **Damage.**
- **Throw power and arc angle.**

### Targets tab
- A checklist of every living entity ID. You can filter by type, mod, or checked/unchecked, and use *All* / *None*. An **empty list keeps the normal CustomNPCs faction targeting.**
- **Tag rules:** *Require* tags (the target must have one of them) and *Reject* tags (never attack). There is also an option to attack same-faction NPCs when a required tag matches.
- **Import / Export:** saves target lists to `config/dochi_warfare/target_entities/`.

### Gun / Melee / Armor tabs
These only show items **from your own inventory**. You pick a TACZ gun, a melee weapon and full armor sets.

Selecting several builds a **random pool** with percentages that must add up to 100 %. The pool is rolled on the NPC's init event, i.e. on respawn, chunk load or clone.

### Visual & FX tab
- **Skin pool:** texture paths or URLs, each mapped to the Steve or Alex model, with chances.
- **Alert icons above the head:**
  - `?` suspicious
  - dim `?` last seen
  - `!` alerted
  - `!!` engaged
- **Detected / shoot sounds and "say" text:** sent only to the targeted player.
- **Pose tab:** maps built-in or custom pose JSON to each action.

## 4. Server AI policy ("DW Server AI", operators only)

**These switches override every NPC's own settings.** A disabled feature stays locked; the NPC keeps its saved value but ignores it.

There are 2 presets:
- **Basic combat:** turns all extended AI off.
- **Allow all features.**

The switches:
- DW idle / patrol: OFF uses CustomNPCs' own idle behaviour.
- Extra target scanning.
- Advanced conditions.
- Hearing / investigation.
- Awareness / detection delay: OFF removes FOV and the reaction delay.
- **Combat target memory:** OFF also *locks suppression fire*.
- Tactical movement.
- **Cover AI:** must be ON or no NPC ever takes cover.
- Suppression fire.
- NPC grenades.
- Faction defense assist.
- Booby traps.
- **Vehicle AI:** OFF means no vehicle moves or shoots on its own.
- Mercenary AI.

The client config (*Dochi's Warfare Config*) only changes the **marker look**: which `? ! !!` states show, their text, colours, size, height, distance and hold time.

It also sets Point Blank feedback intervals: the camera-shake and knockback cooldowns, from 0–50 ticks.

## 5. Vehicle AI (Npc Core on a Superb Warfare vehicle)

Tabs: **Overview · AI/Movement · Targets · Weapons · Crew · Orders**, plus save/load as a JSON profile.

### AI / Movement
- **Without a target:** Off, Stationary, Area Patrol (inside the home radius), Return Only, or Route Patrol (ordered points, or an automatic square).
- **With a target:**
  - Hold: chassis stays still, guns engage.
  - Advance: closes to the combat distance.
  - Retreat: backs off when the target is too close.
- **Home position:** use the current position, or set one.
- **Vehicle angle:** the body yaw on save.
- **Faction:** a CustomNPCs faction, used for friend or foe.

### Perception
- **New-target detection radius:** acquisition range.
- **Engagement range.**
- **Horizontal FOV:** measured from the vehicle's front.
- **Close detection:** distance at which anything is noticed regardless of angle.
- **Defend faction allies:** with a radius.
- **Sound detection:** separate ranges for gunshots, reloads, block break and block place.

### Targets
- The same entity ID / tag lists as for NPCs.
- **Priority:** NEAREST, or CUSTOM with 0–100 scores for **Infantry / Vehicle / Air**.

### Weapons (one row per native SW weapon)
- **Use:** ON or OFF. OFF excludes the weapon completely.
- **Weapon use mode:** one weapon per attack, a set number, or all eligible weapons.
- **Preference weight:** 1–100. Used in Single or Count mode.
- **Accuracy:** 100 % is native spread; lower adds up to 12° of extra spread.
- **Ranges:**
  - Effective and preferred min/max.
  - The range source is native data, a DW ballistic default, or manual.
  - **Minimum-range repositioning:** if all enabled weapons are too close, the vehicle backs away. This happens even in Hold.
- **Targets:** which target classes the weapon may hit: living, surface vehicles, air.
- **Conditions:** health below X, entity IDs, faction IDs or tags.
- **Crew activation:**
  - *Always active*: the AI fires the weapon itself.
  - *Require NPC in seat N*: the weapon only works while a CustomNPC sits in its control seat.
- **Pause movement before fire:** not for fixed-wing aircraft.
- **Fire wait (ticks):** minimum time before each shot.
- **Ammo** (no items needed):
  - Scope: Global or Per weapon.
  - Supply: Infinite or Limited.
  - Magazine size: 0 = native.
  - Reserve rounds.
  - Reload seconds.

### Crew
- Shows a top and side **seat map**: driver, turret controller, weapon station, passenger.
- **Board NPC** puts a CustomNPCs clone (JSON) or an NPC soul stone into an empty seat.
- **Dismount NPC** removes it.
- Only CustomNPC occupants can be managed here.

### Orders
One-shot orders, queued separately from the saved policy:
- MOVE TO
- PATROL
- RETURN HOME
- ENGAGE
- GUARD
- AUTONOMOUS ROAM

**Note:** you can't get into a vehicle while its AI is on ("Disable vehicle AI before boarding").

## 6. Mercenaries

- **Mercenary Core settings:**
  - Hire available.
  - Cost item and count.
  - Duration.
  - Recall and summon wind-up.
  - Betrayal: after N hits from the owner, same-faction NPCs turn hostile; after M hits, the contract breaks. There is a hit-reset window.
- **Hiring:** right-click the NPC, review the terms, confirm. You pay up front and get no refund on release.
- **Mercenary HUD:**
  - Follow, Formation (rear or front) or Hold.
  - Regroup.
  - Hold Fire or Fire at Will.
  - Defensive or Aggressive posture.
  - Release.

## 7. Why it feels "a little bugged": the usual causes

1. **The server policy silently overrides NPC settings.**
   - Cover does nothing unless **Server AI → Cover AI** is ON.
   - Suppression does nothing if **Combat target memory** is OFF.
   - Always check the Overview tab and the server policy screen first.
2. **Version ranges.**
   - DW requires **TACZ 1.1.8–1.1.x** (not 1.2) and Superb Warfare **0.8.9.x**.
   - Newer versions of either load but can break the bridge in strange ways.
3. **It sits on top of CustomNPCs.**
   - DW has to fight CustomNPCs' own AI through mixins.
   - CustomNPCs' faction, aggro range and stance settings still matter in places.
   - Path-finding is CustomNPCs', so NPCs get stuck where CustomNPCs NPCs get stuck.
4. **Detection delay + FOV.**
   - With a long *detect-to-combat* delay and a narrow FOV, NPCs seem blind or slow.
   - Raise the *instant combat angle* or lower the delay.
5. **Pools roll only on the init event.**
   - Changing the gun, skin or armor pool doesn't affect an NPC that's already loaded until it re-initialises (respawn, chunk reload or clone).
6. **Hearing only reacts to player actions** (shots, reloads, block break and place), not to other NPCs' gunfire.
7. **Big detect distances (up to 256) cost server performance** with many NPCs.
8. **Vehicles:**
   - With Crew activation set to *Require NPC*, a weapon with an empty seat never fires.
   - With *Limited* ammo, the vehicle eventually goes quiet.
   - Fixed-wing aircraft ignore *Pause movement before fire*.
