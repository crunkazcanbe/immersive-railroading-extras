package com.dogpound.railmap.signal;

/**
 * American signal aspects, in the order a train meets them approaching an occupied block.
 * <p>
 * Each aspect says what the lamps do; how that is shown depends on the {@link SignalStyle}
 * (a colour-light paints three lamps, a position light paints rows of amber, a semaphore
 * swings a blade). {@link #lamps} is the canonical colour-light rendering, head by head:
 * index 0 = top head, 1 = middle, 2 = bottom.
 */
public enum Aspect {
    // Order = how restrictive (later = more). `code` is what saves store (old saves used the ordinal 0-9; codes 0-9 keep
    // those meanings, the 12-10 US additions are 10+). Speeds km/h: limited ~72 (45 mph), medium 45, slow 25.
    /** Green. Track is clear for at least three blocks. */
    CLEAR("Clear", new Lamp[]{ Lamp.GREEN, Lamp.RED, Lamp.RED }, 999, 0),
    /** NORAC 280a: flashing green. Proceed at the speed the cab signal shows. */
    CAB_SPEED("Cab Speed", new Lamp[]{ Lamp.GREEN_FLASH, Lamp.RED, Lamp.RED }, 999, 10),
    /** NORAC 281b: red over flashing green. Limited speed through the turnout / interlocking. */
    LIMITED_CLEAR("Limited Clear", new Lamp[]{ Lamp.RED, Lamp.GREEN_FLASH, Lamp.RED }, 72, 11),
    /** Flashing yellow. Two blocks clear — start thinking about slowing. */
    ADVANCE_APPROACH("Advance Approach", new Lamp[]{ Lamp.YELLOW_FLASH, Lamp.RED, Lamp.RED }, 999, 1),
    /** NORAC 281a: yellow over flashing green. Approach the next signal at limited speed. */
    APPROACH_LIMITED("Approach Limited", new Lamp[]{ Lamp.YELLOW, Lamp.GREEN_FLASH, Lamp.RED }, 999, 12),
    /** Red over green. Diverging route ahead, take it at medium speed (GCOR: Diverging Clear). */
    MEDIUM_CLEAR("Medium Clear", new Lamp[]{ Lamp.RED, Lamp.GREEN, Lamp.RED }, 45, 2),
    /** Red over flashing yellow. Limited speed through the turnout, next signal restrictive. */
    LIMITED_APPROACH("Limited Approach", new Lamp[]{ Lamp.RED, Lamp.YELLOW_FLASH, Lamp.RED }, 72, 13),
    /** Yellow over green. Approach the next signal at medium speed. */
    APPROACH_MEDIUM("Approach Medium", new Lamp[]{ Lamp.YELLOW, Lamp.GREEN, Lamp.RED }, 60, 3),
    /** Red over yellow over green. Medium speed through, then approach the next signal at medium speed. */
    MEDIUM_APPROACH_MEDIUM("Medium Approach Medium", new Lamp[]{ Lamp.RED, Lamp.YELLOW, Lamp.GREEN }, 45, 14),
    /** Red over yellow. Diverging, next signal is restrictive (GCOR: Diverging Approach). */
    MEDIUM_APPROACH("Medium Approach", new Lamp[]{ Lamp.RED, Lamp.YELLOW, Lamp.RED }, 45, 4),
    /** NORAC 287: red over red over green. Slow speed through the turnout / interlocking. */
    SLOW_CLEAR("Slow Clear", new Lamp[]{ Lamp.RED, Lamp.RED, Lamp.GREEN }, 25, 15),
    /** NORAC 284: yellow over red over green. Approach the next signal at slow speed. */
    APPROACH_SLOW("Approach Slow", new Lamp[]{ Lamp.YELLOW, Lamp.RED, Lamp.GREEN }, 60, 16),
    /** Red over yellow over yellow. Medium speed through, approach the next signal at slow speed. */
    MEDIUM_APPROACH_SLOW("Medium Approach Slow", new Lamp[]{ Lamp.RED, Lamp.YELLOW, Lamp.YELLOW }, 45, 17),
    /** Yellow. Next block is occupied — be ready to stop at the next signal. */
    APPROACH("Approach", new Lamp[]{ Lamp.YELLOW, Lamp.RED, Lamp.RED }, 60, 5),
    /** NORAC 288: red over red over yellow. Slow speed through, prepared to stop at the next signal. */
    SLOW_APPROACH("Slow Approach", new Lamp[]{ Lamp.RED, Lamp.RED, Lamp.YELLOW }, 25, 18),
    /** Yellow over lunar. Approach the next signal prepared for a Restricting aspect. */
    APPROACH_RESTRICTING("Approach Restricting", new Lamp[]{ Lamp.YELLOW, Lamp.LUNAR, Lamp.RED }, 45, 19),
    /** Red over lunar. Proceed at restricted speed, prepared to stop short of anything (CROR: Restricted Proceed). */
    RESTRICTING("Restricting", new Lamp[]{ Lamp.RED, Lamp.RED, Lamp.LUNAR }, 24, 6),
    /** Red, permissive (number plate). Stop, then proceed at restricted speed. */
    STOP_AND_PROCEED("Stop and Proceed", new Lamp[]{ Lamp.RED, Lamp.RED, Lamp.RED }, 24, 7),
    /** Red, absolute. Stop. Do not pass. */
    STOP("Stop", new Lamp[]{ Lamp.RED, Lamp.RED, Lamp.RED }, 0, 8),
    /** No power / not yet computed. Every lamp dark. */
    DARK("Dark", new Lamp[]{ Lamp.OFF, Lamp.OFF, Lamp.OFF }, 0, 9);

    /** the save code (stable across versions) */
    public final int code;

    /** a saved aspect: by code (old saves stored the ordinal of the first ten, which are codes 0-9) */
    public static Aspect byCode(int c) {
        for (Aspect a : values()) if (a.code == c) return a;
        return DARK;
    }

    /** the nearest of the first ten (codes 0-9) - for 4-bit logs */
    public int legacyCode() {
        if (code < 10) return code;
        switch (this) {
            case CAB_SPEED: return CLEAR.code;
            case LIMITED_CLEAR: case SLOW_CLEAR: return MEDIUM_CLEAR.code;
            case APPROACH_LIMITED: case APPROACH_SLOW: return APPROACH_MEDIUM.code;
            case APPROACH_RESTRICTING: return APPROACH.code;
            default: return MEDIUM_APPROACH.code;
        }
    }

    /** for heads that only tilt (position light, semaphore): 2 = a "clear" kind, 1 = an approach kind, 0 = restrictive */
    public int band() {
        if (isStop() || this == DARK || this == RESTRICTING) return 0;
        return name().contains("APPROACH") ? 1 : 2;
    }

    /** A single lamp state. */
    public enum Lamp {
        OFF(0x14161A, false),
        RED(0xFF2E2E, false),
        YELLOW(0xFFC63B, false),
        YELLOW_FLASH(0xFFC63B, true),
        GREEN(0x3BFF6E, false),
        GREEN_FLASH(0x3BFF6E, true),
        LUNAR(0xE8F0FF, false);

        public final int rgb;
        public final boolean flashing;

        Lamp(int rgb, boolean flashing) {
            this.rgb = rgb;
            this.flashing = flashing;
        }

        /** Lamp colour right now; a flashing lamp is dark for part of each second. */
        public int rgbAt(long ticks) {
            return flashing && (ticks % 20) < 8 ? OFF.rgb : rgb;
        }

        public boolean litAt(long ticks) {
            return this != OFF && !(flashing && (ticks % 20) < 8);
        }
    }

    public final String label;
    private final Lamp[] lamps;
    /** Speed this aspect authorises, km/h. 0 = stop, 999 = maximum authorised. */
    public final int speedKmh;

    Aspect(String label, Lamp[] lamps, int speedKmh, int code) {
        this.code = code;
        this.label = label;
        this.lamps = lamps;
        this.speedKmh = speedKmh;
    }

    /** Lamp on {@code head} (0 = top). Heads a signal doesn't physically have are ignored. */
    public Lamp lamp(int head) {
        return head >= 0 && head < lamps.length ? lamps[head] : Lamp.OFF;
    }

    public boolean isStop() {
        return this == STOP || this == STOP_AND_PROCEED;
    }

    /** More restrictive of two aspects (later in the enum = more restrictive). */
    public Aspect worst(Aspect other) {
        if (other == null || other == DARK) return this;
        return ordinal() >= other.ordinal() ? this : other;
    }

    /** The aspect a signal shows when the block beyond it is clear for {@code n} blocks. */
    public static Aspect forClearBlocks(int n, boolean threeBlock) {
        if (n <= 0) return STOP;
        if (n == 1) return APPROACH;
        if (n == 2 && threeBlock) return ADVANCE_APPROACH;
        return CLEAR;
    }
}
