package com.frontline.client.gui;

import com.frontline.client.CommanderClient;
import com.frontline.compat.Mods;
import com.frontline.compat.SuperbCompat;
import com.frontline.entity.SoldierEntity;
import com.frontline.entity.UnitEnums;
import com.frontline.entity.UnitLoadout;
import com.frontline.net.Net;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The RTS commander. The camera is the (spectator) player: WASD / Space / Shift fly, right-drag looks around,
 * mouse wheel zooms. The world stays live behind a transparent screen with unit markers drawn on top.
 */
public class CommanderScreen extends Screen {
    enum Tab { INFANTRY, VEHICLES, AIR, ORDERS }

    static final int TOP = 22, SIDE = 178;
    static final String[] FORMATIONS = {"line", "wedge", "column", "spread", "circle"};

    // persistent between openings
    static Tab tab = Tab.INFANTRY;
    static List<UnitLoadout> presets;
    static int presetIndex;
    static UnitLoadout infantry;
    static int count = 4;
    /** Mass battle army sizes (0 = off: a normal squad / one vehicle). */
    static final int[] ARMY_SIZES = {0, 50, 100, 250, 500, 1000, 2500, 5000, 10000, 25000};
    static int army = 0;
    static int formation;
    static boolean spawnTool = true;
    static VehicleCatalog.Entry vehicle;
    /** Vehicle list filters: name/id search and source mod (namespace; empty = all mods). */
    static String vehicleSearch = "", vehicleMod = "";
    /** Height of the search box + mod filter rows above the vehicle list. */
    static final int LIST_FILTERS = 40;
    static boolean crew = true, fullCrew;
    static int vehicleMode = UnitEnums.Mode.ATTACK.ordinal();
    static int vehicleSmart = 60;
    static int vehicleTeam;
    static UnitLoadout crewLoadout;
    static boolean airborne;
    static int cruise = 30;
    static BlockPos runwayStart, runwayEnd;
    static float speed = 1f;
    static final Map<Integer, Set<Integer>> GROUPS = new HashMap<>();

    private int listScroll;
    static int sideScroll;
    private int sideMax;
    private double pressX, pressY;
    private int pressButton = -1;
    private boolean boxing, rotating;
    private double lastDragX, lastDragY;
    private final List<double[]> pings = new ArrayList<>(); // x,y,z,time,color

    public CommanderScreen() {
        super(Component.translatable("frontline.commander"));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // transparent: the battlefield is the background
    }

    // ================================================================== layout

    @Override
    protected void init() {
        if (presets == null) presets = Presets.all();
        if (infantry == null) infantry = presets.get(0).copy(registry());
        if (crewLoadout == null) crewLoadout = presets.get(0).copy(registry());
        if (CommanderClient.hasSelection() && tab != Tab.ORDERS && !spawnTool) tab = Tab.ORDERS;
        // ---- top bar
        int x = 4;
        addRenderableWidget(Widgets.dynamic(x, 2, 54, 18, () -> CommanderClient.paused ? "▶ Play" : "⏸ Pause", () ->
                CommanderClient.send(new Net.Battle(CommanderClient.paused ? "play" : "pause", 0))));
        x += 56;
        for (float s : new float[]{0.5f, 1f, 2f, 4f}) {
            addRenderableWidget(Widgets.button(x, 2, 28, 18, (s == 0.5f ? "½" : String.valueOf((int) s)) + "x", () -> {
                speed = s;
                CommanderClient.send(new Net.Battle("speed", s));
            }));
            x += 29;
        }
        addRenderableWidget(Widgets.dynamic(x + 2, 2, 72, 18, () -> "AI: " + (CommanderClient.aiPaused ? "frozen" : "live"), () ->
                CommanderClient.send(new Net.Battle("ai_pause", CommanderClient.aiPaused ? 0 : 1))));
        x += 76;
        addRenderableWidget(Widgets.dynamic(x, 2, 76, 18, () -> "Side: " + UnitEnums.Team.byId(CommanderClient.team).name(), () -> {
            int t = Math.floorMod(CommanderClient.team + (hasShiftDown() ? -1 : 1), UnitEnums.Team.values().length);
            CommanderClient.team = t;
            CommanderClient.send(new Net.Battle("team", t));
        }));
        addRenderableWidget(Widgets.button(width - 44, 2, 40, 18, "Exit", this::exit));

        // ---- sidebar tabs
        int sx = width - SIDE + 4, tw = (SIDE - 8) / 4;
        Tab[] tabs = Tab.values();
        String[] names = {"Troops", "Ground", "Air", "Orders"};
        for (int i = 0; i < tabs.length; i++) {
            Tab t = tabs[i];
            var b = Widgets.button(sx + i * tw, TOP + 2, tw - 1, 16, names[i], () -> {
                tab = t;
                sideScroll = 0;
                rebuildWidgets();
            });
            b.active = tab != t && (t == Tab.INFANTRY || t == Tab.ORDERS || Mods.SUPERB_WARFARE);
            addRenderableWidget(b);
        }
        int y = TOP + 22, w = SIDE - 8;
        int before = renderables.size();
        switch (tab) {
            case INFANTRY -> infantryTab(sx, y, w);
            case VEHICLES -> vehicleTab(sx, y, w, false);
            case AIR -> vehicleTab(sx, y, w, true);
            case ORDERS -> ordersTab(sx, y, w);
        }
        // the sidebar scrolls (mouse wheel) when it doesn't fit the screen
        List<net.minecraft.client.gui.components.AbstractWidget> side = new ArrayList<>();
        for (int i = before; i < renderables.size(); i++)
            if (renderables.get(i) instanceof net.minecraft.client.gui.components.AbstractWidget aw) side.add(aw);
        int bottom = 0;
        for (var aw : side) bottom = Math.max(bottom, aw.getY() + aw.getHeight());
        sideMax = Math.max(0, bottom + 4 - height);
        sideScroll = Mth.clamp(sideScroll, 0, sideMax);
        for (var aw : side) {
            aw.setY(aw.getY() - sideScroll);
            aw.visible = aw.getY() >= TOP + 20 && aw.getY() + aw.getHeight() <= height;
        }
    }

    private static net.minecraft.core.HolderLookup.Provider registry() {
        return Minecraft.getInstance().level.registryAccess();
    }

    private void infantryTab(int x, int y, int w) {
        // saved units: pick one to spawn (a copy, so editing never changes the saved preset), or save this one
        addRenderableWidget(Widgets.button(x, y, w, 18, "Unit: " + infantry.name + "  ▼", () ->
                minecraft.setScreen(new PresetScreen(this, "Saved units", () -> infantry, l -> infantry = l))));
        y += 20;
        addRenderableWidget(Widgets.button(x, y, w, 18, "Edit loadout / AI...", () ->
                minecraft.setScreen(new LoadoutScreen(this, "Unit loadout", infantry, l -> infantry = l))));
        y += 20;
        addRenderableWidget(Widgets.dynamic(x, y, w / 2 - 1, 18, () -> "Team: " + UnitEnums.Team.byId(infantry.team).name(),
                () -> infantry.team = Widgets.cycle(UnitEnums.Team.values(), UnitEnums.Team.byId(infantry.team), hasShiftDown()).ordinal()));
        addRenderableWidget(Widgets.dynamic(x + w / 2 + 1, y, w / 2 - 1, 18, () -> UnitEnums.Mode.byId(infantry.mode).label,
                () -> infantry.mode = Widgets.cycle(UnitEnums.Mode.values(), UnitEnums.Mode.byId(infantry.mode), hasShiftDown()).ordinal()));
        y += 20;
        addRenderableWidget(new Widgets.Slider(x, y, w, 16, "Smartness", 0, 100, 1, infantry.smartness, Widgets::pct, false, v -> infantry.smartness = (int) v));
        y += 18;
        addRenderableWidget(new Widgets.Slider(x, y, w, 16, "Squad size", 1, 16, 1, count, Widgets::i, false, v -> count = (int) v));
        y += 18;
        addRenderableWidget(Widgets.dynamic(x, y, w, 18, () -> "Formation: " + FORMATIONS[formation], () -> formation = (formation + 1) % FORMATIONS.length));
        y += 20;
        armyButton(x, y, w);
        y += 20;
        spawnToolButton(x, y, w);
    }

    /** Army size: places that many copies as a mass battle army (lightweight far away, real up close). Shift = back. */
    private void armyButton(int x, int y, int w) {
        net.minecraft.client.gui.components.Button b = Widgets.dynamic(x, y, w, 18, () -> army == 0 ? "Army: OFF" : "§6Army: " + ARMY_SIZES[army] + " units",
                () -> army = Math.floorMod(army + (hasShiftDown() ? -1 : 1), ARMY_SIZES.length));
        b.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                "Mass battle: place this many copies in a block formation. Units far from you are simulated as lightweight "
                        + "records and drawn as shapes; they turn into real units as you get close. Shift-click to go back.")));
        addRenderableWidget(b);
    }

    private void spawnToolButton(int x, int y, int w) {
        addRenderableWidget(Widgets.dynamic(x, y, w, 18, () -> spawnTool ? "§aPlace: click the map" : "Place tool: OFF", () -> spawnTool = !spawnTool));
    }

    private static List<VehicleCatalog.Entry> allVehicles(boolean air) {
        return air ? VehicleCatalog.air() : VehicleCatalog.ground();
    }

    /** The vehicle list as shown: filtered by the search box and the mod button. */
    private List<VehicleCatalog.Entry> vehicles(boolean air) {
        return VehicleCatalog.filter(allVehicles(air), vehicleMod, vehicleSearch);
    }

    /** Top of the 8-row vehicle list (below the search and mod filter rows). */
    private int listTop() {
        return TOP + 22 + LIST_FILTERS - sideScroll;
    }

    private void vehicleTab(int x, int y, int w, boolean air) {
        List<VehicleCatalog.Entry> all = allVehicles(air);
        if (vehicle == null || !all.contains(vehicle)) vehicle = all.isEmpty() ? null : all.get(0);
        // search box + source mod filter (addons add hundreds of vehicles)
        EditBox search = new EditBox(font, x, y + 1, w, 16, Component.literal("Search vehicles"));
        search.setHint(Component.literal("Search vehicles...").withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
        search.setMaxLength(48);
        search.setValue(vehicleSearch);
        search.setResponder(s -> {
            vehicleSearch = s;
            listScroll = 0;
        });
        addRenderableWidget(search);
        y += 20;
        addRenderableWidget(Widgets.dynamic(x, y, w, 18,
                () -> "Mod: " + (vehicleMod.isEmpty() ? "All (" + allVehicles(air).size() + ")" : VehicleCatalog.modName(vehicleMod)),
                () -> {
                    List<String> mods = new ArrayList<>();
                    mods.add("");
                    mods.addAll(VehicleCatalog.mods().keySet());
                    int i = Math.max(0, mods.indexOf(vehicleMod));
                    vehicleMod = mods.get(Math.floorMod(i + (hasShiftDown() ? -1 : 1), mods.size()));
                    listScroll = 0;
                }));
        y += 20;
        // list area is drawn in render(); reserve 8 rows (+ a hint line on the Air tab)
        y += 8 * 11 + (air ? 16 : 6);
        addRenderableWidget(Widgets.dynamic(x, y, w / 2 - 1, 18, () -> "Crew: " + (crew ? "ON" : "OFF"), () -> crew = !crew));
        addRenderableWidget(Widgets.dynamic(x + w / 2 + 1, y, w / 2 - 1, 18, () -> fullCrew ? "All seats" : "Gun seats", () -> fullCrew = !fullCrew));
        y += 20;
        addRenderableWidget(Widgets.button(x, y, w, 18, "Crew: " + crewLoadout.name + "  ▼", () ->
                minecraft.setScreen(new PresetScreen(this, "Crew: saved units", () -> crewLoadout, l -> crewLoadout = l))));
        y += 20;
        addRenderableWidget(Widgets.button(x, y, w, 18, "Edit crew loadout...", () ->
                minecraft.setScreen(new LoadoutScreen(this, "Crew loadout", crewLoadout, l -> crewLoadout = l))));
        y += 20;
        addRenderableWidget(Widgets.dynamic(x, y, w / 2 - 1, 18, () -> "Team: " + UnitEnums.Team.byId(vehicleTeam).name(),
                () -> vehicleTeam = Widgets.cycle(UnitEnums.Team.values(), UnitEnums.Team.byId(vehicleTeam), hasShiftDown()).ordinal()));
        addRenderableWidget(Widgets.dynamic(x + w / 2 + 1, y, w / 2 - 1, 18, () -> UnitEnums.Mode.byId(vehicleMode).label,
                () -> vehicleMode = Widgets.cycle(UnitEnums.Mode.values(), UnitEnums.Mode.byId(vehicleMode), hasShiftDown()).ordinal()));
        y += 20;
        addRenderableWidget(new Widgets.Slider(x, y, w, 16, "Crew smartness", 0, 100, 1, vehicleSmart, Widgets::pct, false, v -> vehicleSmart = (int) v));
        y += 18;
        if (!air) {
            armyButton(x, y, w);
            y += 20;
        }
        if (air) {
            addRenderableWidget(new Widgets.Slider(x, y, w, 16, "Cruise alt.", 10, 100, 1, cruise, Widgets::i, false, v -> cruise = (int) v));
            y += 18;
            addRenderableWidget(Widgets.dynamic(x, y, w / 2 - 1, 18, () -> airborne ? "Start: airborne" : "Start: ground", () -> airborne = !airborne));
            addRenderableWidget(Widgets.button(x + w / 2 + 1, y, w / 2 - 1, 18, "Reset runway", () -> {
                runwayStart = null;
                runwayEnd = null;
            }));
            y += 20;
        }
        spawnToolButton(x, y, w);
    }

    private void ordersTab(int x, int y, int w) {
        int bw = w / 2 - 1;
        UnitEnums.Mode[] modes = UnitEnums.Mode.values();
        for (int i = 0; i < modes.length; i++) {
            UnitEnums.Mode m = modes[i];
            var b = Widgets.button(x + (i % 2) * (bw + 2), y + (i / 2) * 18, bw, 16, m.label, () -> mode(m));
            b.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(m.help)));
            addRenderableWidget(b);
        }
        y += ((modes.length + 1) / 2) * 18 + 2;
        addRenderableWidget(Widgets.button(x, y, bw, 16, "Fire at will", () -> fire(UnitEnums.FireDiscipline.FIRE_AT_WILL)));
        addRenderableWidget(Widgets.button(x + bw + 2, y, bw, 16, "Return fire", () -> fire(UnitEnums.FireDiscipline.RETURN_FIRE)));
        y += 18;
        addRenderableWidget(Widgets.button(x, y, bw, 16, "Hold fire", () -> fire(UnitEnums.FireDiscipline.HOLD_FIRE)));
        addRenderableWidget(Widgets.dynamic(x + bw + 2, y, bw, 16, () -> "Form: " + FORMATIONS[formation], () -> formation = (formation + 1) % FORMATIONS.length));
        y += 20;
        addRenderableWidget(Widgets.button(x, y, bw, 16, "Stop / hold (H)", () -> CommanderClient.command("stop", null)));
        addRenderableWidget(Widgets.button(x + bw + 2, y, bw, 16, "Dismount (G)", () -> CommanderClient.command("dismount", null)));
        y += 18;
        addRenderableWidget(Widgets.button(x, y, bw, 16, "Resupply", () -> CommanderClient.command("resupply", null)));
        addRenderableWidget(Widgets.button(x + bw + 2, y, bw, 16, "Heal", () -> CommanderClient.command("heal", null)));
        y += 18;
        addRenderableWidget(Widgets.button(x, y, bw, 16, "Possess (X)", this::possess));
        addRenderableWidget(Widgets.button(x + bw + 2, y, bw, 16, "Edit units...", this::editSelected));
        y += 18;
        var savePreset = Widgets.button(x, y, w, 16, "Save unit as preset...", () -> requestLoadout("preset"));
        savePreset.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                "Saves the selected soldier's gear, curios and AI settings. Spawn it again any time from Troops > Unit, "
                        + "or with /frontline preset spawn <name>.")));
        addRenderableWidget(savePreset);
        y += 18;
        addRenderableWidget(Widgets.dynamic(x, y, bw, 16, () -> "Set team", () -> {
            CompoundTag t = new CompoundTag();
            t.putInt("value", CommanderClient.team);
            CommanderClient.command("team", t);
        }));
        addRenderableWidget(Widgets.button(x + bw + 2, y, bw, 16, "§cDelete (Del)", () -> {
            CompoundTag t = new CompoundTag();
            t.putBoolean("withCrew", true);
            CommanderClient.command("delete", t);
            CommanderClient.clearSelection();
        }));
        y += 18;
        addRenderableWidget(new Widgets.Slider(x, y, w, 16, "Smartness", 0, 100, 5, 60, Widgets::pct, true, v -> {
            CompoundTag t = new CompoundTag();
            t.putInt("value", (int) v);
            CommanderClient.command("smartness", t);
        }));
        y += 18;
        addRenderableWidget(new Widgets.Slider(x, y, w, 16, "Aircraft alt.", 10, 100, 5, 30, Widgets::i, true, v -> {
            CompoundTag t = new CompoundTag();
            t.putBoolean("enabled", true);
            t.putDouble("cruise", v);
            CommanderClient.command("vehicle_ai", t);
        }));
    }

    private void mode(UnitEnums.Mode m) {
        CompoundTag t = new CompoundTag();
        t.putInt("value", m.ordinal());
        CommanderClient.command("mode", t);
    }

    private void fire(UnitEnums.FireDiscipline f) {
        CompoundTag t = new CompoundTag();
        t.putInt("value", f.ordinal());
        CommanderClient.command("fire", t);
    }

    private void possess() {
        if (CommanderClient.selected.isEmpty()) return;
        int id = CommanderClient.selected.iterator().next();
        CommanderClient.send(new Net.Command(new int[]{id}, tag("action", "possess")));
    }

    /**
     * Asks the server for the first selected soldier's full configuration (the client doesn't know its accuracy,
     * courage, ranges, ammo settings...). The answer arrives in {@link #onLoadoutData}.
     */
    private void requestLoadout(String purpose) {
        if (CommanderClient.selected.isEmpty()) {
            CommanderClient.flash("Select a soldier first");
            return;
        }
        CompoundTag t = new CompoundTag();
        t.putString("purpose", purpose);
        CommanderClient.command("get_loadout", t);
    }

    private void editSelected() {
        requestLoadout("edit");
    }

    /** Server answer to "get_loadout": open the editor, or the preset screen to save that soldier's configuration. */
    public static void onLoadoutData(com.frontline.net.Net.LoadoutData d) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.screen instanceof CommanderScreen screen)) return;
        UnitLoadout l = UnitLoadout.fromTag(d.loadout(), mc.level.registryAccess());
        if (d.purpose().equals("preset")) {
            mc.setScreen(new PresetScreen(screen, "Save '" + l.name + "' as a preset", () -> l, picked -> infantry = picked));
        } else {
            mc.setScreen(new LoadoutScreen(screen, "Edit " + CommanderClient.selected.size() + " unit(s)", l, edited -> {
                CompoundTag t = new CompoundTag();
                t.put("loadout", edited.toTag(registry()));
                CommanderClient.command("edit", t);
            }));
        }
    }

    private static CompoundTag tag(String k, String v) {
        CompoundTag t = new CompoundTag();
        t.putString(k, v);
        return t;
    }

    private void exit() {
        CommanderClient.send(new Net.CommanderMode(false, 0, 0, 0));
        minecraft.setScreen(null);
    }

    // ================================================================== camera movement

    private static KeyMapping[] moveKeys() {
        var o = Minecraft.getInstance().options;
        return new KeyMapping[]{o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump, o.keyShift, o.keySprint};
    }

    /**
     * Fly the spectator camera while this screen is open. Called from NeoForge's MovementInputUpdateEvent.
     *
     * <p>{@code KeyMapping.setDown} alone does not work here: NeoForge's {@code KeyMapping.isDown()} also requires the
     * key's conflict context to be active, and the vanilla movement keys use {@code IN_GAME}, which is inactive while
     * any screen is open. So the movement input is written directly, from the raw key state.
     */
    public static void applyCameraInput(net.minecraft.client.player.Input in) {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof CommanderScreen screen) || screen.getFocused() instanceof EditBox) return;
        var o = mc.options;
        long win = mc.getWindow().getWindow();
        in.up = held(win, o.keyUp);
        in.down = held(win, o.keyDown);
        in.left = held(win, o.keyLeft);
        in.right = held(win, o.keyRight);
        in.jumping = held(win, o.keyJump);
        in.shiftKeyDown = held(win, o.keyShift);
        in.forwardImpulse = in.up == in.down ? 0f : in.up ? 1f : -1f;
        in.leftImpulse = in.left == in.right ? 0f : in.left ? 1f : -1f;
        if (mc.player != null && held(win, o.keySprint) && in.forwardImpulse > 0) mc.player.setSprinting(true);
    }

    private static boolean held(long win, KeyMapping k) {
        InputConstants.Key key = k.getKey();
        if (key.getValue() == -1) return false;
        return switch (key.getType()) {
            case KEYSYM -> InputConstants.isKeyDown(win, key.getValue());
            case MOUSE -> GLFW.glfwGetMouseButton(win, key.getValue()) == GLFW.GLFW_PRESS;
            default -> false;
        };
    }

    @Override
    public void tick() {
        super.tick();
        if (!CommanderClient.active) minecraft.setScreen(null);
        // drop selected units that died / unloaded
        CommanderClient.selected.removeIf(id -> {
            Entity e = minecraft.level.getEntity(id);
            return e == null || !e.isAlive();
        });
    }

    @Override
    public void removed() {
        for (KeyMapping k : moveKeys()) k.setDown(false);
        super.removed();
    }

    // ================================================================== input

    private boolean inWorld(double mx, double my) {
        return my > TOP && mx < width - SIDE;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button)) return true;
        // clicking anywhere else leaves the vehicle search box, so WASD moves the camera again
        if (getFocused() instanceof EditBox) setFocused(null);
        if (tab == Tab.VEHICLES || tab == Tab.AIR) {
            if (clickVehicleList(mx, my)) return true;
        }
        if (!inWorld(mx, my)) return true;
        pressX = lastDragX = mx;
        pressY = lastDragY = my;
        pressButton = button;
        boxing = false;
        rotating = false;
        return true;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (pressButton < 0) return super.mouseDragged(mx, my, button, dx, dy);
        double moved = Math.hypot(mx - pressX, my - pressY);
        if (button == 0 && moved > 4) boxing = true;
        if ((button == 1 || button == 2) && moved > 3) {
            rotating = true;
            double scale = minecraft.getWindow().getGuiScale();
            minecraft.player.turn((mx - lastDragX) * scale * 1.2, (my - lastDragY) * scale * 1.2);
        }
        lastDragX = mx;
        lastDragY = my;
        return true;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (pressButton != button) return super.mouseReleased(mx, my, button);
        pressButton = -1;
        if (button == 0) {
            if (boxing) boxSelect(pressX, pressY, mx, my);
            else leftClick(mx, my);
        } else if (button == 1 && !rotating) {
            rightClick(mx, my);
        }
        boxing = false;
        rotating = false;
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (!inWorld(mx, my)) {
            int ly = listTop();
            boolean overList = (tab == Tab.VEHICLES || tab == Tab.AIR) && my >= ly && my <= ly + 8 * 11;
            if (overList) listScroll = Math.max(0, listScroll - (int) Math.signum(sy) * (hasShiftDown() ? 8 : 3));
            else if (sideMax > 0) {
                sideScroll = Mth.clamp(sideScroll - (int) Math.signum(sy) * 20, 0, sideMax);
                rebuildWidgets();
            }
            return true;
        }
        var p = minecraft.player;
        Vec3 dir = CommanderClient.rayDir(mx, my);
        if (dir == null) dir = p.getLookAngle();
        double step = (hasControlDown() ? 12 : 4) * Math.signum(sy);
        p.setPos(p.position().add(dir.scale(step)));
        return true;
    }

    private void leftClick(double mx, double my) {
        CommanderClient.Pick pick = CommanderClient.pick(mx, my);
        if (spawnTool && tab != Tab.ORDERS && pick.block() != null && !(pick.entity() != null && !hasAltDown())) {
            spawnAt(pick);
            return;
        }
        if (pick.entity() != null) {
            int id = pick.entity().getId();
            if (hasShiftDown()) {
                if (!CommanderClient.selected.remove(id)) CommanderClient.selected.add(id);
            } else if (hasControlDown()) {
                // all visible units of the same type and team
                for (Entity e : CommanderClient.units()) {
                    if (e.getType() == pick.entity().getType() && CommanderClient.clientTeam(e) == CommanderClient.clientTeam(pick.entity())
                            && CommanderClient.project(e.position()) != null) CommanderClient.selected.add(e.getId());
                }
            } else {
                CommanderClient.clearSelection();
                CommanderClient.selected.add(id);
            }
            if (tab != Tab.ORDERS) {
                tab = Tab.ORDERS;
                spawnTool = false;
                rebuildWidgets();
            }
        } else if (!hasShiftDown()) {
            CommanderClient.clearSelection();
        }
    }

    private void boxSelect(double x1, double y1, double x2, double y2) {
        double lx = Math.min(x1, x2), hx = Math.max(x1, x2), ly = Math.min(y1, y2), hy = Math.max(y1, y2);
        Set<Integer> inBox = new LinkedHashSet<>(), mine = new LinkedHashSet<>();
        for (Entity e : CommanderClient.units()) {
            double[] s = CommanderClient.project(e.position().add(0, e.getBbHeight() * 0.5, 0));
            if (s == null || s[0] < lx || s[0] > hx || s[1] < ly || s[1] > hy) continue;
            inBox.add(e.getId());
            if (CommanderClient.clientTeam(e) == CommanderClient.team) mine.add(e.getId());
        }
        // mass battle records drawn as shapes
        it.unimi.dsi.fastutil.ints.IntArrayList farIn = new it.unimi.dsi.fastutil.ints.IntArrayList(), farMine = new it.unimi.dsi.fastutil.ints.IntArrayList();
        for (com.frontline.client.SimClient.Proxy p : com.frontline.client.SimClient.proxies()) {
            double[] w = com.frontline.client.SimClient.position(p);
            double[] s = CommanderClient.project(new Vec3(w[0], w[1] + 1, w[2]));
            if (s == null || s[0] < lx || s[0] > hx || s[1] < ly || s[1] > hy) continue;
            farIn.add(p.id);
            if (p.team == CommanderClient.team) farMine.add(p.id);
        }
        boolean anyMine = !mine.isEmpty() || !farMine.isEmpty();
        if (!hasShiftDown()) CommanderClient.clearSelection();
        CommanderClient.selected.addAll(anyMine ? mine : inBox);
        com.frontline.client.SimClient.SELECTED.addAll(anyMine ? farMine : farIn);
        if (CommanderClient.hasSelection() && tab != Tab.ORDERS) {
            tab = Tab.ORDERS;
            spawnTool = false;
            rebuildWidgets();
        }
    }

    private void rightClick(double mx, double my) {
        if (!CommanderClient.hasSelection()) return;
        CommanderClient.Pick pick = CommanderClient.pick(mx, my);
        int myTeam = selectionTeam();
        Entity t = pick.entity();
        if (t != null && !CommanderClient.selected.contains(t.getId())) {
            int tt = CommanderClient.clientTeam(t);
            boolean isVehicle = Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(t);
            if (isVehicle && (tt < 0 || tt == myTeam) && !hasControlDown()) {
                CompoundTag c = new CompoundTag();
                c.putInt("vehicle", t.getId());
                CommanderClient.command("board", c);
                ping(t.position(), 0xFF40C0FF);
                return;
            }
            if (tt != myTeam || hasControlDown()) {
                CompoundTag c = new CompoundTag();
                c.putUUID("target", t.getUUID());
                CommanderClient.command("attack", c);
                ping(t.position(), 0xFFFF4040);
                return;
            }
        }
        if (pick.block() == null) return;
        Vec3 dest = pick.block();
        CompoundTag c = new CompoundTag();
        c.putDouble("x", dest.x);
        c.putDouble("y", dest.y);
        c.putDouble("z", dest.z);
        c.putString("formation", FORMATIONS[formation]);
        c.putBoolean("sprint", hasShiftDown());
        String action = hasAltDown() ? "land" : hasControlDown() ? "attack_move" : "move";
        CommanderClient.command(action, c);
        ping(dest, action.equals("move") ? 0xFF60FF60 : action.equals("land") ? 0xFF40C0FF : 0xFFFFA030);
    }

    private int selectionTeam() {
        for (int id : CommanderClient.selected) {
            Entity e = minecraft.level.getEntity(id);
            if (e != null) {
                int t = CommanderClient.clientTeam(e);
                if (t >= 0) return t;
            }
        }
        for (com.frontline.client.SimClient.Proxy p : com.frontline.client.SimClient.proxies())
            if (com.frontline.client.SimClient.SELECTED.contains(p.id)) return p.team;
        return CommanderClient.team;
    }

    private void ping(Vec3 p, int color) {
        pings.add(new double[]{p.x, p.y, p.z, System.currentTimeMillis(), color});
    }

    private float facingYaw() {
        return minecraft.player.getYRot();
    }

    private void spawnAt(CommanderClient.Pick pick) {
        Vec3 at = pick.block();
        CompoundTag d = new CompoundTag();
        ListTag pts = new ListTag();
        CompoundTag pt = new CompoundTag();
        pt.putDouble("x", at.x);
        pt.putDouble("y", at.y);
        pt.putDouble("z", at.z);
        pts.add(pt);
        d.put("points", pts);
        d.putFloat("yaw", facingYaw());
        if (tab == Tab.INFANTRY) {
            d.putString("kind", "soldier");
            d.put("loadout", infantry.toTag(registry()));
            d.putInt("count", count);
            d.putString("formation", FORMATIONS[formation]);
            d.putInt("army", ARMY_SIZES[army]);
            CommanderClient.send(new Net.Spawn(d));
            ping(at, UnitEnums.Team.byId(infantry.team).color | 0xFF000000);
            return;
        }
        if (vehicle == null) {
            CommanderClient.flash("Pick a vehicle in the list first");
            return;
        }
        boolean jet = vehicle.kind() == SuperbCompat.Kind.JET;
        if (jet && !airborne) {
            BlockPos bp = pick.blockPos();
            if (runwayStart == null || runwayEnd != null) {
                runwayStart = bp;
                runwayEnd = null;
                CommanderClient.flash("Runway start set: now click the far end of the strip (40+ blocks)");
                return;
            }
            runwayEnd = bp;
            String problem = checkRunway(runwayStart, runwayEnd);
            if (problem != null) {
                CommanderClient.flash(problem);
                runwayEnd = null;
                return;
            }
            d.putIntArray("runway", new int[]{runwayStart.getX(), runwayStart.getY(), runwayStart.getZ(), runwayEnd.getX(), runwayEnd.getY(), runwayEnd.getZ()});
        }
        d.putString("kind", "vehicle");
        d.putString("vehicle", vehicle.id().toString());
        d.putBoolean("crew", crew);
        d.putBoolean("fullCrew", fullCrew);
        crewLoadout.team = vehicleTeam;
        d.put("loadout", crewLoadout.toTag(registry()));
        d.putInt("team", vehicleTeam);
        d.putInt("mode", vehicleMode);
        d.putInt("smartness", vehicleSmart);
        d.putDouble("cruise", cruise);
        d.putBoolean("airborne", airborne);
        if (!jet && vehicle.kind() != SuperbCompat.Kind.HELICOPTER) d.putInt("army", ARMY_SIZES[army]);
        CommanderClient.send(new Net.Spawn(d));
        ping(at, UnitEnums.Team.byId(vehicleTeam).color | 0xFF000000);
        if (jet) {
            runwayStart = null;
            runwayEnd = null;
        }
    }

    /** A runway must be long, fairly straight-level and clear above. Returns a message when it is not. */
    private String checkRunway(BlockPos a, BlockPos b) {
        double len = Math.sqrt(a.distSqr(b));
        if (len < 40) return "Runway too short (" + (int) len + " blocks, need 40+). Click the end again.";
        if (Math.abs(a.getY() - b.getY()) > 3) return "Runway must be level (height differs by " + Math.abs(a.getY() - b.getY()) + ").";
        int blocked = 0, steps = (int) len;
        for (int i = 0; i <= steps; i += 2) {
            double t = i / len;
            BlockPos p = BlockPos.containing(a.getX() + (b.getX() - a.getX()) * t, a.getY() + 1, a.getZ() + (b.getZ() - a.getZ()) * t);
            if (!minecraft.level.getBlockState(p).getCollisionShape(minecraft.level, p).isEmpty()
                    || !minecraft.level.getBlockState(p.above()).getCollisionShape(minecraft.level, p.above()).isEmpty()) blocked++;
        }
        if (blocked > 1) return "Runway is obstructed in " + blocked + " places.";
        return null;
    }

    private boolean clickVehicleList(double mx, double my) {
        int x = width - SIDE + 4, y = listTop(), w = SIDE - 8;
        if (my < TOP + 20 || mx < x || mx > x + w || my < y || my > y + 8 * 11) return false;
        List<VehicleCatalog.Entry> list = vehicles(tab == Tab.AIR);
        int idx = listScroll + (int) ((my - y) / 11);
        if (idx >= 0 && idx < list.size()) {
            vehicle = list.get(idx);
            spawnTool = true;
        }
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (getFocused() instanceof EditBox && key != GLFW.GLFW_KEY_ESCAPE) return super.keyPressed(key, scan, mods);
        if (CommanderClient.KEY_COMMANDER.matches(key, scan)) {
            exit();
            return true;
        }
        switch (key) {
            case GLFW.GLFW_KEY_ESCAPE -> {
                if (pressButton >= 0 || runwayStart != null) {
                    runwayStart = null;
                    runwayEnd = null;
                    pressButton = -1;
                } else if (spawnTool && tab != Tab.ORDERS) {
                    spawnTool = false;
                    rebuildWidgets();
                } else if (CommanderClient.hasSelection()) {
                    CommanderClient.clearSelection();
                } else {
                    exit();
                }
                return true;
            }
            case GLFW.GLFW_KEY_DELETE, GLFW.GLFW_KEY_BACKSPACE -> {
                CompoundTag t = new CompoundTag();
                t.putBoolean("withCrew", true);
                CommanderClient.command("delete", t);
                CommanderClient.clearSelection();
                return true;
            }
            case GLFW.GLFW_KEY_H -> {
                CommanderClient.command("stop", null);
                return true;
            }
            case GLFW.GLFW_KEY_G -> {
                CommanderClient.command("dismount", null);
                return true;
            }
            case GLFW.GLFW_KEY_X -> {
                possess();
                return true;
            }
            case GLFW.GLFW_KEY_P -> {
                CommanderClient.send(new Net.Battle(CommanderClient.paused ? "play" : "pause", 0));
                return true;
            }
            default -> {
            }
        }
        if (key >= GLFW.GLFW_KEY_1 && key <= GLFW.GLFW_KEY_9) {
            int g = key - GLFW.GLFW_KEY_0;
            if (hasControlDown()) {
                GROUPS.put(g, new LinkedHashSet<>(CommanderClient.selected));
                CommanderClient.flash("Group " + g + " set (" + CommanderClient.selected.size() + ")");
            } else if (GROUPS.containsKey(g)) {
                CommanderClient.selected.clear();
                CommanderClient.selected.addAll(GROUPS.get(g));
                tab = Tab.ORDERS;
                spawnTool = false;
                rebuildWidgets();
            }
            return true;
        }
        // movement keys are polled in applyCameraInput(); swallow them here so they don't reach widgets
        for (KeyMapping k : moveKeys()) if (k.matches(key, scan)) return true;
        return super.keyPressed(key, scan, mods);
    }

    // ================================================================== rendering

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        drawMarkers(g, mx, my);
        drawPings(g);
        drawRunway(g);
        if (boxing) {
            int x1 = (int) Math.min(pressX, mx), x2 = (int) Math.max(pressX, mx), y1 = (int) Math.min(pressY, my), y2 = (int) Math.max(pressY, my);
            g.fill(x1, y1, x2, y2, 0x2040FF40);
            g.renderOutline(x1, y1, x2 - x1, y2 - y1, 0xFF60FF60);
        }
        // chrome
        g.fill(0, 0, width, TOP, 0xC0101418);
        g.fill(width - SIDE, TOP, width, height, 0xC0101418);
        super.render(g, mx, my, pt);
        drawTopInfo(g);
        drawSidebarInfo(g, mx, my);
        drawSelectionPanel(g);
        drawHelp(g);
        if (inWorld(mx, my) && spawnTool && tab != Tab.ORDERS) {
            g.renderOutline(mx - 4, my - 4, 9, 9, 0xFFFFFFFF);
        }
    }

    private void drawMarkers(GuiGraphics g, int mx, int my) {
        Vec3 cam = CommanderClient.cameraPos();
        for (Entity e : CommanderClient.units()) {
            if (e.position().distanceTo(cam) > 320) continue;
            double[] s = CommanderClient.project(e.position().add(0, e.getBbHeight() + 0.5, 0));
            if (s == null || s[0] < 0 || s[0] > width - SIDE || s[1] < TOP || s[1] > height) continue;
            int x = (int) s[0], y = (int) s[1];
            int team = CommanderClient.clientTeam(e);
            int color = team < 0 ? 0xFFAAAAAA : (UnitEnums.Team.byId(team).color | 0xFF000000);
            boolean sel = CommanderClient.selected.contains(e.getId());
            boolean veh = !(e instanceof SoldierEntity);
            int r = veh ? 5 : 3;
            if (sel) g.fill(x - r - 1, y - r - 1, x + r + 2, y + r + 2, 0xFFFFFFFF);
            g.fill(x - r, y - r, x + r + 1, y + r + 1, color);
            String tag = null;
            float hp = 1f;
            if (e instanceof SoldierEntity sol) {
                hp = sol.getHealth() / sol.getMaxHealth();
                tag = stateTag(sol.getState());
            } else if (veh) {
                hp = SuperbCompat.health(e);
                tag = switch (SuperbCompat.kind(e)) {
                    case HELICOPTER -> "H";
                    case JET -> "J";
                    case TRACKED -> "T";
                    case BOAT -> "B";
                    default -> "V";
                };
                int crewN = 0;
                for (Entity p : e.getPassengers()) if (p instanceof SoldierEntity) crewN++;
                if (crewN == 0) tag += "∅";
            }
            if (tag != null) g.drawString(font, tag, x + r + 2, y - 4, 0xFFFFFFFF, true);
            if (sel || hp < 0.999f) {
                int bw = veh ? 18 : 12;
                g.fill(x - bw / 2, y + r + 2, x + bw / 2, y + r + 4, 0xFF300000);
                g.fill(x - bw / 2, y + r + 2, x - bw / 2 + (int) (bw * Mth.clamp(hp, 0, 1)), y + r + 4, hp > 0.5f ? 0xFF40E040 : hp > 0.25f ? 0xFFE0C040 : 0xFFE04040);
            }
            if (Math.abs(mx - x) < 6 && Math.abs(my - y) < 6) {
                String name = e.getName().getString();
                if (e instanceof SoldierEntity sol) name += " | " + sol.getState().name().toLowerCase() + " | " + sol.getMode().label + " | smart " + sol.getSmartness();
                g.drawString(font, name, x + 8, y + 6, 0xFFFFFFFF, true);
            }
        }
    }

    private static String stateTag(UnitEnums.State s) {
        return switch (s) {
            case ENGAGE, SUPPRESS -> "!";
            case ALERT, INVESTIGATE -> "?";
            case COVER -> "C";
            case RELOAD -> "R";
            case FLANK -> "F";
            case RETREAT -> "«";
            case MOVING, BOARDING -> "»";
            case HEALING -> "+";
            case KNOCKED_DOWN -> "×";
            default -> null;
        };
    }

    private void drawPings(GuiGraphics g) {
        long now = System.currentTimeMillis();
        pings.removeIf(p -> now - (long) p[3] > 1200);
        for (double[] p : pings) {
            double[] s = CommanderClient.project(new Vec3(p[0], p[1], p[2]));
            if (s == null) continue;
            float age = (now - (long) p[3]) / 1200f;
            int r = 3 + (int) (age * 10);
            int alpha = (int) ((1 - age) * 255) << 24;
            g.renderOutline((int) s[0] - r, (int) s[1] - r, r * 2, r * 2, ((int) p[4] & 0xFFFFFF) | alpha);
        }
    }

    private void drawRunway(GuiGraphics g) {
        if (tab != Tab.AIR || runwayStart == null) return;
        Vec3 a = Vec3.atBottomCenterOf(runwayStart).add(0, 1, 0);
        Vec3 b;
        if (runwayEnd != null) b = Vec3.atBottomCenterOf(runwayEnd).add(0, 1, 0);
        else {
            double mx = minecraft.mouseHandler.xpos() * width / minecraft.getWindow().getScreenWidth();
            double my = minecraft.mouseHandler.ypos() * height / minecraft.getWindow().getScreenHeight();
            CommanderClient.Pick p = CommanderClient.pick(mx, my);
            b = p.block() == null ? a : p.block();
        }
        double len = a.distanceTo(b);
        int color = len >= 40 ? 0xFF40FF40 : 0xFFFF6040;
        for (int i = 0; i <= 40; i++) {
            double[] s = CommanderClient.project(a.lerp(b, i / 40.0));
            if (s != null) g.fill((int) s[0] - 1, (int) s[1] - 1, (int) s[0] + 2, (int) s[1] + 2, color);
        }
        double[] s = CommanderClient.project(b);
        if (s != null) g.drawString(font, (int) len + " blocks", (int) s[0] + 6, (int) s[1] - 4, color, true);
    }

    private void drawTopInfo(GuiGraphics g) {
        int[] counts = new int[UnitEnums.Team.values().length];
        for (Entity e : CommanderClient.units()) {
            int t = CommanderClient.clientTeam(e);
            if (t >= 0 && t < counts.length) counts[t]++;
        }
        int x = 4 + 56 + 29 * 4 + 2 + 76 + 80;
        for (UnitEnums.Team t : UnitEnums.Team.values()) {
            if (counts[t.ordinal()] == 0) continue;
            String s = t.name().charAt(0) + ":" + counts[t.ordinal()];
            g.drawString(font, s, x, 7, t.color | 0xFF000000, true);
            x += font.width(s) + 8;
        }
        String status = (CommanderClient.paused ? "§ePAUSED" : "§aLIVE") + "§7 " + String.format("%.1f", CommanderClient.tickRate / 20f) + "x";
        g.drawString(font, status, width - 44 - font.width(status) - 8, 7, 0xFFFFFFFF, true);
        if (!CommanderClient.message.isEmpty() && System.currentTimeMillis() - CommanderClient.messageTime < 4000) {
            g.drawCenteredString(font, CommanderClient.message, (width - SIDE) / 2, TOP + 6, 0xFFFFE080);
        }
    }

    private void drawSidebarInfo(GuiGraphics g, int mx, int my) {
        g.enableScissor(width - SIDE, TOP + 20, width, height);
        try {
            drawSidebarInfoInner(g, mx, my);
        } finally {
            g.disableScissor();
        }
        if (sideMax > 0) {
            // scroll bar
            int trackH = height - TOP - 22, barH = Math.max(12, trackH * trackH / (trackH + sideMax));
            int by = TOP + 22 + (trackH - barH) * sideScroll / sideMax;
            g.fill(width - 3, by, width - 1, by + barH, 0x90FFFFFF);
        }
    }

    private void drawSidebarInfoInner(GuiGraphics g, int mx, int my) {
        int x = width - SIDE + 4, w = SIDE - 8;
        if (tab == Tab.INFANTRY) {
            int y = TOP + 22 + 20 * 5 + 18 * 2 + 4 - sideScroll;
            g.drawString(font, "Loadout", x, y, 0xFF9AA4AE);
            y += 10;
            int ix = x;
            for (var st : new net.minecraft.world.item.ItemStack[]{infantry.mainHand, infantry.head, infantry.chest, infantry.legs, infantry.feet}) {
                g.fill(ix, y, ix + 18, y + 18, 0xFF232A31);
                if (!st.isEmpty()) g.renderItem(st, ix + 1, y + 1);
                ix += 19;
            }
            y += 20;
            for (var st : infantry.curios.values()) {
                if (ix > x + w - 18) break;
            }
            ix = x;
            for (var st : infantry.curios.values()) {
                if (ix > x + w - 18) break;
                g.fill(ix, y, ix + 18, y + 18, 0xFF232A31);
                g.renderItem(st, ix + 1, y + 1);
                ix += 19;
            }
            y += 22;
            g.drawString(font, font.plainSubstrByWidth(infantry.mainHand.isEmpty() ? "No weapon" : infantry.mainHand.getHoverName().getString(), w), x, y, 0xFFE6E6E6);
            g.drawString(font, "HP " + (int) infantry.maxHealth + "  Acc " + infantry.accuracy + "%  Nades " + infantry.grenades, x, y + 10, 0xFF9AA4AE);
        } else if (tab == Tab.VEHICLES || tab == Tab.AIR) {
            int y = listTop();
            List<VehicleCatalog.Entry> list = vehicles(tab == Tab.AIR);
            g.fill(x, y, x + w, y + 8 * 11, 0xFF1A1F24);
            if (list.isEmpty()) g.drawString(font, allVehicles(tab == Tab.AIR).isEmpty() ? "No Superb Warfare vehicles" : "No matching vehicles", x + 2, y + 2, 0xFFE07070);
            listScroll = Math.min(listScroll, Math.max(0, list.size() - 8));
            for (int i = 0; i < 8 && listScroll + i < list.size(); i++) {
                VehicleCatalog.Entry e = list.get(listScroll + i);
                int ry = y + i * 11;
                boolean sel = e.equals(vehicle);
                if (sel) g.fill(x, ry, x + w, ry + 11, 0xFF2F5A86);
                else if (mx >= x && mx < x + w && my >= ry && my < ry + 11) g.fill(x, ry, x + w, ry + 11, 0xFF2A323A);
                String k = switch (e.kind()) {
                    case HELICOPTER -> "[H]";
                    case JET -> "[J]";
                    case TRACKED -> "[T]";
                    case BOAT -> "[B]";
                    default -> "[W]";
                };
                // source mod tag on the right when the list mixes mods
                String tag = vehicleMod.isEmpty() ? VehicleCatalog.modTag(e.mod()) : "";
                int tagW = tag.isEmpty() ? 0 : font.width(tag) + 4;
                g.drawString(font, font.plainSubstrByWidth(k + " " + e.name(), w - 4 - tagW), x + 2, ry + 2, 0xFFE6E6E6, false);
                if (!tag.isEmpty()) g.drawString(font, tag, x + w - 2 - font.width(tag), ry + 2, 0xFF7F8C99, false);
            }
            // hint line under the list (space reserved in vehicleTab)
            int hy = y + 8 * 11 + 3;
            if (tab == Tab.AIR && vehicle != null && vehicle.kind() == SuperbCompat.Kind.JET && !airborne) {
                String msg = runwayStart == null ? "Jet: click runway START" : "Jet: click runway END";
                g.drawString(font, msg, x, hy, 0xFFFFE080);
            } else if (tab == Tab.AIR && vehicle != null && vehicle.kind() == SuperbCompat.Kind.HELICOPTER) {
                g.drawString(font, "Helicopter: click anywhere", x, hy, 0xFF9AA4AE);
            }
        } else if (tab == Tab.ORDERS && !CommanderClient.hasSelection()) {
            g.drawString(font, "Select units first", x, height - 34, 0xFFE07070);
        }
    }

    private void drawSelectionPanel(GuiGraphics g) {
        if (!CommanderClient.hasSelection()) return;
        int n = CommanderClient.selectionCount();
        int x = 4, y = height - 58, w = Math.min(260, width - SIDE - 8);
        g.fill(x, y, x + w, height - 16, 0xB0101418);
        int far = com.frontline.client.SimClient.SELECTED.size();
        g.drawString(font, n + " selected" + (far > 0 ? " (" + far + " far away, simulated)" : ""), x + 4, y + 4, 0xFFFFFFFF);
        int ix = x + 4, iy = y + 16;
        for (int id : CommanderClient.selected) {
            Entity e = minecraft.level.getEntity(id);
            if (e == null) continue;
            if (ix > x + w - 20) break;
            var st = e instanceof LivingEntity le ? le.getMainHandItem() : net.minecraft.world.item.ItemStack.EMPTY;
            int team = CommanderClient.clientTeam(e);
            g.fill(ix, iy, ix + 18, iy + 22, team < 0 ? 0xFF555555 : UnitEnums.Team.byId(team).color | 0xFF000000);
            g.fill(ix + 1, iy + 1, ix + 17, iy + 17, 0xFF1A1F24);
            if (!st.isEmpty()) g.renderItem(st, ix + 1, iy + 1);
            else g.drawString(font, e instanceof SoldierEntity ? "S" : "V", ix + 6, iy + 5, 0xFFFFFFFF);
            float hp = e instanceof LivingEntity le ? le.getHealth() / le.getMaxHealth() : SuperbCompat.health(e);
            g.fill(ix + 1, iy + 18, ix + 1 + (int) (16 * Mth.clamp(hp, 0, 1)), iy + 21, 0xFF40E040);
            ix += 20;
        }
    }

    private void drawHelp(GuiGraphics g) {
        String help = "LMB select/place · drag box · RMB move · Ctrl+RMB attack-move · RMB enemy: attack · RMB vehicle: board · Alt+RMB land · "
                + "WASD/Space/Shift fly · right-drag look · wheel zoom · H stop · X possess · P pause · Ctrl+1-9 groups · Esc exit";
        g.drawString(font, font.plainSubstrByWidth(help, width - SIDE - 8), 4, height - 11, 0xFFB0B8C0, true);
    }
}
