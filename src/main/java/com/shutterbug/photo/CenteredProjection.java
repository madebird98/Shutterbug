package com.shutterbug.photo;

/**
 * Added to the game's Projection (see ProjectionMixin). Vanilla's orthographic projection is for the GUI: it has
 * its origin in a corner. Photo mode's orthographic view needs the camera in the middle of the picture.
 */
public interface CenteredProjection {
    void shutterbug$setCentered(boolean centered);
}
