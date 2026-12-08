package com.shutterbug;

/** The moments that can take an automatic "event" screenshot (see EventShots). */
public enum EventType {
    NEW_DIMENSION("New dimension", "The first time you go into a dimension in this world (the Nether, the End, ...)"),
    NEW_BIOME("New biome", "The first time you step into a biome in this world"),
    BOSS("Boss defeated", "The Ender Dragon, the Wither, an Elder Guardian or the Warden dies near you"),
    RAID("Raid won", "A raid you are in ends in victory");

    public final String label;
    public final String description;

    EventType(String label, String description) {
        this.label = label;
        this.description = description;
    }
}
