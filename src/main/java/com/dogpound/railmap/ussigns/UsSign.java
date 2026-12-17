package com.dogpound.railmap.ussigns;

import java.util.ArrayList;
import java.util.List;

/**
 * The US railroad sign catalogue (requested feature). Grade-crossing signs
 * follow the MUTCD (R15 / W10 / R8 / I-13 series), operating signs follow GCOR / NORAC practice. Every face is data:
 * a category (which of the five sign-post blocks offers it), a shape the renderer draws, colours, the legend lines and
 * the editable fields ({A} {B} {C} in a line are replaced by what the player typed) - our own drawings, no textures.
 * <p>
 * Faces are saved by NAME, so new ones can go anywhere in the list without moving existing signs.
 */
public enum UsSign implements UsSignColours {
    // ================= grade crossing (MUTCD) =================
    CROSSBUCK(Cat.CROSSING, "Crossbuck (R15-1)", Shape.CROSSBUCK, W, K, K, Role.NONE, null, "RAILROAD", "CROSSING"),
    CROSSBUCK_YIELD(Cat.CROSSING, "Crossbuck + Yield (R15-1 / R1-2)", Shape.CROSSBUCK_YIELD, W, K, K, Role.NONE, null, "RAILROAD", "CROSSING"),
    CROSSBUCK_STOP(Cat.CROSSING, "Crossbuck + Stop (R15-1 / R1-1)", Shape.CROSSBUCK_STOP, W, K, K, Role.NONE, null, "RAILROAD", "CROSSING"),
    ADVANCE_WARNING(Cat.CROSSING, "Advance Warning RXR (W10-1)", Shape.ROUND_RXR, Y, K, K, Role.NONE, null, "R", "R"),
    ADVANCE_NO_HORN(Cat.CROSSING, "Advance Warning + No Train Horn (W10-1 / W10-9P)", Shape.ROUND_RXR_PLATE, Y, K, K, Role.NONE, null, "NO TRAIN", "HORN"),
    ADVANCE_EXEMPT(Cat.CROSSING, "Advance Warning + Exempt (W10-1 / W10-1aP)", Shape.ROUND_RXR_PLATE, Y, K, K, Role.NONE, null, "EXEMPT"),
    SIDE_ROAD(Cat.CROSSING, "Side Road Crossing (W10-2)", Shape.DIAMOND_SIDEROAD, Y, K, K, Role.NONE, null),
    LOW_GROUND(Cat.CROSSING, "Low Ground Clearance (W10-5)", Shape.DIAMOND, Y, K, K, Role.NONE, null, "LOW", "GROUND", "CLEARANCE"),
    SKEWED(Cat.CROSSING, "Skewed Crossing (W10-12)", Shape.DIAMOND_SKEW, Y, K, K, Role.NONE, null),
    STOP(Cat.CROSSING, "Stop (R1-1)", Shape.OCTAGON, R, W, W, Role.NONE, null, "STOP"),
    YIELD(Cat.CROSSING, "Yield (R1-2)", Shape.TRIANGLE_DOWN, W, R, R, Role.NONE, null, "YIELD"),
    LOOK(Cat.CROSSING, "LOOK (R15-8)", Shape.LOOK, W, K, K, Role.NONE, null, "LOOK"),
    DO_NOT_STOP(Cat.CROSSING, "Do Not Stop on Tracks (R8-8)", Shape.RECT, W, K, K, Role.NONE, null, "DO NOT", "STOP", "ON", "TRACKS"),
    OUT_OF_SERVICE(Cat.CROSSING, "Tracks Out of Service (R8-9)", Shape.RECT, W, K, K, Role.NONE, null, "TRACKS", "OUT OF", "SERVICE"),
    STOP_HERE_FLASHING(Cat.CROSSING, "Stop Here When Flashing (R8-10)", Shape.RECT, W, K, K, Role.NONE, null, "STOP HERE", "WHEN", "FLASHING", "<-"),
    TRACKS_PLATE(Cat.CROSSING, "Number of Tracks plate (R15-2P)", Shape.RECT, W, K, K, Role.NONE, "Tracks=2", "{A} TRACKS"),
    EXEMPT_PLATE(Cat.CROSSING, "Exempt plate (R15-3P)", Shape.RECT, W, K, K, Role.NONE, null, "EXEMPT"),
    NO_TRAIN_HORN(Cat.CROSSING, "No Train Horn plate (W10-9P)", Shape.RECT, Y, K, K, Role.NONE, null, "NO TRAIN", "HORN"),
    QUIET_ZONE(Cat.CROSSING, "Quiet Zone crew board", Shape.RECT, W, K, K, Role.NONE, "Begin / End=BEGIN", "{A}", "QUIET", "ZONE"),
    ENS(Cat.CROSSING, "Emergency Notification Sign (I-13)", Shape.ENS, B, W, W, Role.NONE,
            "Phone=1-800-555-0123;Crossing ID=123456A;Railroad=PRIDE RAILWAY",
            "REPORT EMERGENCY", "OR PROBLEM TO", "{A}", "CROSSING {B}", "{C}"),
    WATCH_FOR_TRAINS(Cat.CROSSING, "Watch for Trains (pedestrian)", Shape.RECT, W, R, R, Role.NONE, null, "WATCH", "FOR", "TRAINS"),
    PED_STOP(Cat.CROSSING, "Pedestrian: Stop Here, Look Both Ways", Shape.RECT, W, K, K, Role.NONE, null, "PEDESTRIANS", "STOP HERE", "LOOK BOTH", "WAYS"),
    NO_TRESPASSING(Cat.CROSSING, "No Trespassing", Shape.RECT, W, R, K, Role.NONE, "Railroad=PRIDE RAILWAY", "NO", "TRESPASSING", "PRIVATE PROPERTY", "{A}"),
    PRIVATE_CROSSING(Cat.CROSSING, "Private Crossing", Shape.RECT, W, K, K, Role.NONE, null, "PRIVATE", "CROSSING", "NO PUBLIC", "ACCESS"),

    // ================= operating authority (GCOR / NORAC) =================
    YARD_LIMIT(Cat.AUTHORITY, "Yard Limit", Shape.RECT, Y, K, K, Role.NONE, null, "YARD", "LIMIT"),
    END_YARD_LIMIT(Cat.AUTHORITY, "End Yard Limit", Shape.RECT, Y, K, K, Role.NONE, null, "END", "YARD", "LIMIT"),
    BEGIN_CTC(Cat.AUTHORITY, "Begin CTC", Shape.RECT, W, K, K, Role.NONE, null, "BEGIN", "CTC"),
    END_CTC(Cat.AUTHORITY, "End CTC", Shape.RECT, W, K, K, Role.NONE, null, "END", "CTC"),
    BEGIN_ABS(Cat.AUTHORITY, "Begin ABS", Shape.RECT, W, K, K, Role.NONE, null, "BEGIN", "ABS"),
    END_ABS(Cat.AUTHORITY, "End ABS", Shape.RECT, W, K, K, Role.NONE, null, "END", "ABS"),
    BEGIN_PTC(Cat.AUTHORITY, "Begin PTC", Shape.RECT, W, K, K, Role.NONE, null, "BEGIN", "PTC"),
    END_PTC(Cat.AUTHORITY, "End PTC", Shape.RECT, W, K, K, Role.NONE, null, "END", "PTC"),
    BEGIN_RESTRICTED(Cat.AUTHORITY, "Begin Restricted Limits", Shape.RECT, W, K, K, Role.NONE, null, "BEGIN", "RESTRICTED", "LIMITS"),
    END_RESTRICTED(Cat.AUTHORITY, "End Restricted Limits", Shape.RECT, W, K, K, Role.NONE, null, "END", "RESTRICTED", "LIMITS"),
    DTC_BLOCK(Cat.AUTHORITY, "DTC Block", Shape.RECT, W, K, K, Role.NONE, "Block=ALPHA", "DTC BLOCK", "{A}"),
    TWC_LIMIT(Cat.AUTHORITY, "TWC Limit / Station", Shape.RECT, W, K, K, Role.NONE, "Name=EASTON", "TWC", "{A}"),
    CONTROL_POINT(Cat.AUTHORITY, "Control Point (CP) name", Shape.RECT, K, W, W, Role.NONE, "Name=CP 52", "{A}"),
    INTERLOCKING(Cat.AUTHORITY, "Interlocking Limits", Shape.RECT, W, K, K, Role.NONE, "Name=JUNCTION", "{A}", "INTERLOCKING"),
    MAIN_TRACK(Cat.AUTHORITY, "Main Track Number", Shape.SQUARE, W, K, K, Role.NONE, "Track=1", "MT", "{A}"),
    SIDING(Cat.AUTHORITY, "Siding Name + Length", Shape.RECT, W, K, K, Role.NONE, "Siding=NORTH;Length=8200 FT", "{A} SIDING", "{B}"),
    PERMISSION_TO_ENTER(Cat.AUTHORITY, "Call Dispatcher Before Entering", Shape.RECT, Y, K, K, Role.NONE, "Channel=CH 52", "CALL", "DISPATCHER", "{A}"),

    // ================= speed + slow orders =================
    SPEED_LIMIT(Cat.SPEED, "Speed Limit board (pass / freight)", Shape.SPEED_BOARD, W, K, K, Role.LIMIT, "Passenger mph=60;Freight mph=50", "{A}", "{B}"),
    SPEED_SINGLE(Cat.SPEED, "Speed Limit board (one speed)", Shape.SPEED_BOARD, W, K, K, Role.LIMIT, "mph=40", "{A}"),
    ADVANCE_SPEED(Cat.SPEED, "Advance Speed board (approach to reduction)", Shape.SPEED_BOARD, Y, K, K, Role.ADVANCE, "mph=30", "{A}"),
    CURVE_PLATE(Cat.SPEED, "Curve Speed plate", Shape.RECT, W, K, K, Role.LIMIT, "mph=35", "CURVE", "{A}"),
    QUALIFIER_PLATE(Cat.SPEED, "Qualifier plate (PASS / FRT / IM)", Shape.RECT, W, K, K, Role.NONE, "Text=FRT", "{A}"),
    RESUME_R(Cat.SPEED, "Resume Speed \"R\" board", Shape.SQUARE, G, W, W, Role.RESUME, null, "R"),
    DIVERGING_D(Cat.SPEED, "Diverging Speed \"D\" board", Shape.SQUARE, W, K, K, Role.NONE, "mph=25", "D", "{A}"),
    TSR_BOARD(Cat.SPEED, "Temporary Speed Restriction board", Shape.SPEED_BOARD, Y, K, K, Role.LIMIT, "mph=10", "{A}"),
    SLOW_ORDER_BOARD(Cat.SPEED, "Slow Order board (mph)", Shape.RECT, Y, K, K, Role.LIMIT, "mph=25", "SLOW", "{A} MPH"),
    FLAG_YELLOW(Cat.SPEED, "Yellow flag (advance slow order)", Shape.FLAG, Y, K, K, Role.ADVANCE, "mph=10", "{A}"),
    FLAG_YELLOW_RED(Cat.SPEED, "Yellow-Red flag (stop ahead)", Shape.FLAG_SPLIT, Y, K, K, Role.ADVANCE, null),
    FLAG_RED(Cat.SPEED, "Red flag (STOP)", Shape.FLAG, R, W, W, Role.STOP, null),
    FLAG_GREEN(Cat.SPEED, "Green flag (resume speed)", Shape.FLAG, G, W, W, Role.RESUME, null),
    FLAG_BLUE(Cat.SPEED, "Blue flag (men at work, do not move)", Shape.FLAG, B, W, W, Role.STOP, null),

    // ================= lineside markers =================
    WHISTLE_W(Cat.LINESIDE, "Whistle Post \"W\"", Shape.SQUARE, W, K, K, Role.NONE, null, "W"),
    WHISTLE_X(Cat.LINESIDE, "Whistle Post \"X\" (Canada / some US)", Shape.SQUARE, W, K, K, Role.NONE, null, "X"),
    MILEPOST(Cat.LINESIDE, "Milepost", Shape.TALL, W, K, K, Role.NONE, "Mile=52", "{A}"),
    KILOMETRE(Cat.LINESIDE, "Kilometre board", Shape.TALL, W, K, K, Role.NONE, "km=84", "KM", "{A}"),
    DETECTOR_MP(Cat.LINESIDE, "Defect Detector board", Shape.RECT, Y, K, K, Role.NONE, "Milepost=52.3", "DETECTOR", "MP {A}"),
    APPROACH_SIGNAL(Cat.LINESIDE, "Approach Signal marker (distant)", Shape.DIAMOND, Y, K, K, Role.NONE, null, "APPROACH", "SIGNAL"),
    CLEARANCE_POINT(Cat.LINESIDE, "Clearance Point marker", Shape.LOWPOST, W, K, K, Role.NONE, null, "CLEARANCE", "POINT"),
    FOULING(Cat.LINESIDE, "Fouling marker", Shape.STRIPES, Y, K, K, Role.NONE, null),
    DERAIL_SIGN(Cat.LINESIDE, "Derail sign", Shape.RECT, Y, K, K, Role.NONE, null, "DERAIL"),
    FLANGER_UP(Cat.LINESIDE, "Flanger board: raise (snowplow)", Shape.FLANGER, Y, K, K, Role.NONE, null, "F", "^"),
    FLANGER_DOWN(Cat.LINESIDE, "Flanger board: lower (snowplow)", Shape.FLANGER, Y, K, K, Role.NONE, null, "F", "v"),
    CLOSE_CLEARANCE(Cat.LINESIDE, "Close Clearance", Shape.RECT, Y, K, K, Role.NONE, null, "CLOSE", "CLEARANCE"),
    BRIDGE_CLEARANCE(Cat.LINESIDE, "Bridge Clearance", Shape.RECT, Y, K, K, Role.NONE, "Height=21 FT 6 IN", "CLEARANCE", "{A}"),
    TUNNEL_CLEARANCE(Cat.LINESIDE, "Tunnel Clearance", Shape.RECT, Y, K, K, Role.NONE, "Height=19 FT 2 IN", "TUNNEL", "{A}"),
    WEIGHT_LIMIT(Cat.LINESIDE, "Bridge Weight Limit", Shape.RECT, W, K, K, Role.NONE, "Limit=286K LBS", "WEIGHT", "LIMIT", "{A}"),
    HIGH_VOLTAGE(Cat.LINESIDE, "High Voltage catenary warning", Shape.ANSI_DANGER, W, K, K, Role.NONE, "Voltage=12,500 VOLTS", "HIGH", "VOLTAGE", "{A}"),
    THIRD_RAIL(Cat.LINESIDE, "Third Rail warning", Shape.ANSI_DANGER, W, K, K, Role.NONE, null, "THIRD RAIL", "ALWAYS", "ENERGIZED"),
    END_OF_TRACK(Cat.LINESIDE, "End of Track", Shape.RECT, R, W, W, Role.STOP, null, "END", "OF", "TRACK"),

    // ================= stations (railroad styles) =================
    STATION_DEPOT(Cat.STATION, "Station board: classic depot", Shape.RECT, W, K, K, Role.NONE, "Name=MILLBROOK;Mile=MP 52.4", "{A}", "{B}"),
    STATION_ENAMEL(Cat.STATION, "Station board: black enamel", Shape.RECT, K, W, W, Role.NONE, "Name=MILLBROOK", "{A}"),
    STATION_KEYSTONE(Cat.STATION, "Station board: keystone", Shape.KEYSTONE, Ke, Go, Go, Role.NONE, "Name=MILLBROOK", "{A}"),
    STATION_WESTERN(Cat.STATION, "Station board: western (yellow + black)", Shape.RECT, Y, K, K, Role.NONE, "Name=MILLBROOK", "{A}"),
    STATION_MODERN(Cat.STATION, "Station board: modern passenger (blue)", Shape.RECT, B, W, W, Role.NONE, "Name=MILLBROOK", "{A}", "STATION"),
    STATION_COMMUTER(Cat.STATION, "Station board: commuter (green)", Shape.RECT, G, W, W, Role.NONE, "Name=MILLBROOK;Line=NORTH LINE", "{A}", "{B}"),
    STATION_ARROW(Cat.STATION, "Station direction arrow", Shape.RECT, B, W, W, Role.NONE, "Text=TRAINS ->", "{A}");


    public static final int Y_COLOUR = 0xFFC20E, R_COLOUR = 0xC1272D;

    public enum Cat {
        CROSSING("us_sign_crossing", "Grade Crossing Signs"),
        AUTHORITY("us_sign_authority", "Operating Limit Signs"),
        SPEED("us_sign_speed", "Speed + Slow Order Signs"),
        LINESIDE("us_sign_lineside", "Lineside Markers"),
        STATION("us_sign_station", "Station Boards");
        public final String id, label;
        Cat(String id, String label) { this.id = id; this.label = label; }
        public List<UsSign> faces() { List<UsSign> l = new ArrayList<>(); for (UsSign s : UsSign.values()) if (s.cat == this) l.add(s); return l; }
    }

    public enum Shape { RECT, SQUARE, TALL, SPEED_BOARD, CROSSBUCK, CROSSBUCK_YIELD, CROSSBUCK_STOP, ROUND_RXR, ROUND_RXR_PLATE, DIAMOND,
        DIAMOND_SIDEROAD, DIAMOND_SKEW, OCTAGON, TRIANGLE_DOWN, LOOK, ENS, FLAG, FLAG_SPLIT, LOWPOST, STRIPES, FLANGER, ANSI_DANGER, KEYSTONE }

    /** what train protection (PTC) does with the sign: LIMIT = hold trains to the mph in field A (the lower of A / B),
     *  STOP = stand short of it, RESUME = lift the last limit, ADVANCE / NONE = information only */
    public enum Role { NONE, LIMIT, STOP, RESUME, ADVANCE }

    public final Cat cat;
    public final String label;
    public final Shape shape;
    public final int bg, fg, border;
    public final Role role;
    public final String[] fieldNames, fieldDefaults;
    public final String[] lines;

    UsSign(Cat cat, String label, Shape shape, int bg, int fg, int border, Role role, String fields, String... lines) {
        this.cat = cat;
        this.label = label;
        this.shape = shape;
        this.bg = bg;
        this.fg = fg;
        this.border = border;
        this.role = role;
        this.lines = lines;
        String[] f = fields == null ? new String[0] : fields.split(";");
        fieldNames = new String[f.length];
        fieldDefaults = new String[f.length];
        for (int i = 0; i < f.length; i++) { String[] kv = f[i].split("=", 2); fieldNames[i] = kv[0]; fieldDefaults[i] = kv.length > 1 ? kv[1] : ""; }
    }

    public static UsSign byName(String n, Cat cat) {
        for (UsSign s : values()) if (s.name().equals(n) || s.label.equals(n)) return s;
        return cat.faces().get(0);
    }

    /** legend lines with {A} {B} {C} filled from the sign's fields */
    public String[] render(String[] vals) {
        String[] out = new String[lines.length];
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i];
            for (int k = 0; k < 3; k++) l = l.replace("{" + (char) ('A' + k) + "}", k < vals.length && vals[k] != null ? vals[k] : "");
            out[i] = l;
        }
        return out;
    }
}

/** sign colours, in an interface so the face table can name them before the enum's own statics exist */
interface UsSignColours { int W = 0xF4F4F0, K = 0x111111, Y = 0xFFC20E, R = 0xC1272D, G = 0x1F7A4A, B = 0x1F4E9E, Ke = 0x2B3A2E, Go = 0xE9C46A; }
