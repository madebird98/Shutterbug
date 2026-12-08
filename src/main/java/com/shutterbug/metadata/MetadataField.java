package com.shutterbug.metadata;

/**
 * The pieces of metadata a player can switch on and off, globally and per world/server.
 * The enum name is what is stored in the config file, so do not rename constants.
 */
public enum MetadataField {
    CREATION_TIME("Date & time", "When the screenshot was taken (your computer's clock)"),
    TIMEZONE("Timezone", "Your timezone, e.g. Europe/Berlin (UTC+01:00). Off: the date and time are written without it"),
    VERSION("Game version", "Minecraft and mod version"),
    PLAYER("Player name", "Your username"),
    WORLD("World / server name", "Name of the singleplayer world, or of the server in your server list"),
    SERVER_ADDRESS("Server address", "The address you joined (multiplayer only)"),
    SEED("Seed", "World seed (singleplayer only, servers do not send it)"),
    DIMENSION("Dimension", "Overworld, Nether, End, ..."),
    COORDINATES("Coordinates", "Your exact position"),
    FACING("Facing", "Compass direction, yaw and pitch"),
    BIOME("Biome", "The biome you are standing in"),
    DAY("In-game day", "How many in-game days have passed"),
    TIME_OF_DAY("Time of day", "In-game clock time and ticks"),
    WEATHER("Weather", "Clear, rain or thunderstorm"),
    GAME_MODE("Game mode", "Survival, Creative, ..."),
    DIFFICULTY("Difficulty", "Difficulty, and whether the world is hardcore"),
    LOOKING_AT("Block looked at", "The block under your crosshair and its position"),
    SCREENSHOT_TYPE("Screenshot type", "Manual, or the advancement that triggered it");

    public final String label;
    public final String description;

    MetadataField(String label, String description) {
        this.label = label;
        this.description = description;
    }
}
