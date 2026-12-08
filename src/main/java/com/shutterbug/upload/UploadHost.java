package com.shutterbug.upload;

import java.util.Locale;

/**
 * The image sites screenshots can be uploaded to. There is never a built-in key: Catbox and Litterbox need none
 * (a Catbox account's user hash is optional), ImgBB and Imgur need the player's own.
 */
public enum UploadHost {
    CATBOX("catbox", "Catbox", "user hash", false),
    LITTERBOX("litterbox", "Litterbox", null, false),
    IMGBB("imgbb", "ImgBB", "API key", true),
    IMGUR("imgur", "Imgur", "Client ID", true);

    /** Stored in the config and the upload history. */
    public final String id;
    public final String label;
    /** What the site calls the player's key, or null when it has none. */
    public final String keyName;
    private final boolean keyRequired;

    UploadHost(String id, String label, String keyName, boolean keyRequired) {
        this.id = id;
        this.label = label;
        this.keyName = keyName;
        this.keyRequired = keyRequired;
    }

    /** The host with this id, or null. */
    public static UploadHost byId(String id) {
        if (id == null) return null;
        String lower = id.trim().toLowerCase(Locale.ROOT);
        for (UploadHost h : values()) {
            if (h.id.equals(lower)) return h;
        }
        return null;
    }

    public UploadHost next() {
        return values()[(ordinal() + 1) % values().length];
    }

    /** True if uploading is impossible without the player's key. */
    public boolean keyRequired() {
        return keyRequired;
    }

    public boolean hasKey() {
        return keyName != null;
    }

    /** True if the text could be a key for this site (letters and digits only). */
    public boolean looksLikeKey(String key) {
        return switch (this) {
            case IMGUR -> ImgurClient.looksLikeClientId(key);
            case IMGBB -> ImgbbClient.looksLikeKey(key);
            case CATBOX -> CatboxClient.looksLikeUserHash(key);
            case LITTERBOX -> false;
        };
    }
}
