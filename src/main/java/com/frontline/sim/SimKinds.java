package com.frontline.sim;

/** Unit classes of the mass battle simulation; shared by server and client (also the shapes far units are drawn with). */
public final class SimKinds {
    public static final byte INFANTRY = 0;
    public static final byte CAR = 1;        // wheeled vehicle, light armour
    public static final byte TANK = 2;       // tracked, heavy armour
    public static final byte HELICOPTER = 3; // drawn only (aircraft stay full entities)
    public static final byte JET = 4;        // drawn only

    /** Shot kinds sent to clients for tracers. */
    public static final byte SHOT_BULLET = 0;
    public static final byte SHOT_SHELL = 1;

    private SimKinds() {}
}
