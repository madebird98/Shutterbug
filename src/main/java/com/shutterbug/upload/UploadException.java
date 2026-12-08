package com.shutterbug.upload;

import java.io.IOException;

/** A failed upload request, with a message that can be shown to the player as is. */
public class UploadException extends IOException {
    /** The HTTP status, or 0 when the request never got an answer. */
    public final int status;

    public UploadException(int status, String message) {
        super(message);
        this.status = status;
    }
}
