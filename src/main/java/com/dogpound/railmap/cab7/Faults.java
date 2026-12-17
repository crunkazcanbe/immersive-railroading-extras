package com.dogpound.railmap.cab7;

/**
 * The faults the Cab Fault-Injection Switchboard can put into a locomotive (batch 7 A #10). Each one really changes
 * what the cab gear and the locomotive do (Cab7Sim), shows symptoms on the displays, and has the real clearing
 * procedure. "Latching" faults leave their effect standing after the instructor switches them back to NORMAL until the
 * driver works the procedure (RESET at the HV cabinet, a new fuse).
 */
public final class Faults {
    private Faults() {}

    public enum F {
        SPEED("F1", "SPEED SENSOR", "S110", false,
                "Speed reads --- on the displays; wheel-slide protection inoperative; traction limited to 40 % (degraded mode)",
                "Select LOW ADHESION mode, drive at reduced power, report the axle-1 speed probe at the next depot"),
        TMTEMP("F2", "TM TEMP SENSOR", "T120", false,
                "TM1 temperature reads 255 C (implausible); protection derates traction to 50 %",
                "Check the other motors read normal (sensor, not a hot motor), then isolate TM1 at the HV cabinet (MCB F5 OFF): 75 % power, no derate"),
        BLOWER("F3", "TM BLOWER", "T130", false,
                "Traction motor blower stopped: the modules heat up at high power and trip on overtemperature",
                "Keep power under 30 % (notch 2) or select ECONOMY; after an overtemperature trip let it cool, then RESET at the HV cabinet"),
        INVERTER("F4", "TM2 INVERTER", "T240", true,
                "TM2 inverter IGBT short: module 2 trips and its HV fuse blows - 75 % power, TM2 OK lamp out",
                "MAIN ISOLATOR OPEN, EARTH switch to EARTH, open the HV cabinet, pull fuse FU6 (TM2), fit a new Cartridge Fuse, close up, isolator CLOSED, RESET"),
        LINECONT("F5", "LINE CONTACTOR", "C310", false,
                "Line contactor will not close: no traction at any notch, LC lamp stays dark",
                "Controller to OFF, cycle the MAIN ISOLATOR OPEN / CLOSED; if it still won't close, request assistance (no traction)"),
        EARTH("F6", "EARTH FAULT", "E400", true,
                "Earth fault on the traction circuit: the line contactor trips and locks out; EARTH FAULT lamp lit",
                "Controller OFF, isolate each traction module in turn at the HV cabinet and RESET to find it; once the fault is gone RESET clears the lock-out"),
        BPLEAK("F7", "BRAKE PIPE LEAK", "B510", false,
                "Brake pipe leaking: in LAP the brakes creep on by themselves; in RUNNING the flow indicator stays lit",
                "Stop the train, keep the handle in RUNNING (feed valve makes up the leak), check the hoses and angle cocks; get the train examined"),
        COMPRESSOR("F8", "COMPRESSOR", "A520", false,
                "Main compressor will not run: main reservoir pressure falls with every application; LOW AIR at 6 bar",
                "Use the brakes sparingly, keep the train brake in RUNNING, request assistance before the main reservoir falls below 6 bar");

        public final String sw, name, code, symptom, procedure;
        public final boolean latching;

        F(String sw, String name, String code, boolean latching, String symptom, String procedure) {
            this.sw = sw; this.name = name; this.code = code; this.latching = latching; this.symptom = symptom; this.procedure = procedure;
        }

        public int bit() { return 1 << ordinal(); }
    }

    public static F of(int i) { return i >= 0 && i < F.values().length ? F.values()[i] : null; }
}
