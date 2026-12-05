package com.frontline.entity;

import net.minecraft.ChatFormatting;

/** Small shared enums for unit configuration. Kept in one file so client and server agree on ordinals. */
public final class UnitEnums {
    private UnitEnums() {}

    public enum Team {
        BLUE(0x3B82F6, ChatFormatting.BLUE),
        RED(0xEF4444, ChatFormatting.RED),
        GREEN(0x22C55E, ChatFormatting.GREEN),
        YELLOW(0xEAB308, ChatFormatting.YELLOW);

        public final int color;
        public final ChatFormatting chat;

        Team(int color, ChatFormatting chat) {
            this.color = color;
            this.chat = chat;
        }

        public static Team byId(int id) {
            Team[] v = values();
            return v[Math.floorMod(id, v.length)];
        }
    }

    /** High level behaviour the commander assigns. */
    public enum Mode {
        ATTACK("Attack", "Advances on enemies and pushes to effective range."),
        DEFEND("Defend", "Holds an area around its anchor and fights from cover."),
        FLANK("Flank", "Moves around the side of the enemy before engaging."),
        HOLD("Hold", "Never moves unless ordered; fires from where it stands."),
        PATROL("Patrol", "Walks between points around its anchor, investigates noises."),
        SUPPRESS("Suppress", "Keeps fire on the enemy's last known position to pin them."),
        AMBUSH("Ambush", "Stays hidden and holds fire until enemies come close."),
        RETREAT("Retreat", "Falls back to its anchor while returning fire."),
        FOLLOW("Follow", "Follows the commander or squad leader.");

        public final String label;
        public final String help;

        Mode(String label, String help) {
            this.label = label;
            this.help = help;
        }

        public static Mode byId(int id) {
            Mode[] v = values();
            return v[Math.floorMod(id, v.length)];
        }
    }

    public enum FireDiscipline {
        FIRE_AT_WILL("Fire at will"),
        RETURN_FIRE("Return fire"),
        HOLD_FIRE("Hold fire");

        public final String label;

        FireDiscipline(String label) {
            this.label = label;
        }

        public static FireDiscipline byId(int id) {
            FireDiscipline[] v = values();
            return v[Math.floorMod(id, v.length)];
        }
    }

    /** What the brain is doing right now; synced to clients for the RTS overlay. */
    public enum State {
        IDLE("Idle"), PATROL("Patrolling"), INVESTIGATE("Investigating"), ALERT("Alert"),
        ENGAGE("Engaging"), COVER("In cover"), RELOAD("Reloading"), FLANK("Flanking"),
        SUPPRESS("Suppressing"), RETREAT("Retreating"), MOVING("Moving"), BOARDING("Boarding"),
        CREW("Crew"), KNOCKED_DOWN("Knocked down"), HEALING("Bandaging"), CONTROLLED("Player controlled");

        public final String label;

        State(String label) {
            this.label = label;
        }

        public static State byId(int id) {
            State[] v = values();
            return v[Math.floorMod(id, v.length)];
        }
    }
}
