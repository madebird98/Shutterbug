package com.shutterbug.capture;

/**
 * Reads the game's picture partway through drawing the GUI, so chat and tooltip screenshots can compare the
 * finished frame with the same frame just before the chat or tooltip was drawn. Both come from one frame, so
 * nothing moves in between (the world, particles, animated textures) and nothing disappears from the screen.
 *
 * The GUI is collected into strata (layers drawn one after another; every tooltip gets its own last one) and then
 * drawn as one list of draws. A shot marks the stratum it wants to split before (mark()); while the draws are built
 * (GuiRendererCaptureMixin, GuiRenderStateCaptureMixin) a new draw is started where that stratum begins, and when
 * they are drawn the picture is read at that point (atSplit), then the rest is drawn and, at the end of the frame,
 * the screenshot is taken (atEnd). atSplit can also draw the rest on a canvas of its own (Layer), which is how a
 * tooltip is drawn alone, on nothing, without anything changing on screen.
 */
public final class FrameSplit {
    /** Implemented by GuiRenderer (GuiRendererCaptureMixin): start a new draw here and remember where. */
    public interface Renderer {
        /** How many draws there are so far; what is added next starts a draw of its own. */
        int shutterbug$breakDraws();
    }

    /** The draws from the split on, which can be drawn again onto another canvas (they are drawn on screen anyway). */
    public interface Layer {
        void drawInto(com.mojang.blaze3d.pipeline.RenderTarget target);
    }

    /** Implemented by GuiRenderState (GuiRenderStateCaptureMixin): the stratum being collected now. */
    public interface Strata {
        Object shutterbug$currentStratum();
    }

    private static Object marked;      // the stratum to split before, or null
    private static java.util.function.Consumer<Layer> atSplit;
    private static Runnable atEnd;
    private static Renderer building;  // the GuiRenderer building its draws right now
    private static int splitDraw = -1; // the first draw of the marked stratum
    private static Object endMarked;   // the stratum after the layer (what is drawn from there on is not in it)
    private static int endDraw = -1;   // its first draw
    private static boolean splitDone;

    private FrameSplit() {}

    /**
     * This frame is split before the stratum being collected now (from GuiRenderState, as the GUI is extracted):
     * atSplit runs with the picture as it is just before it, atEnd once the frame is finished.
     */
    public static void mark(Object guiRenderState, java.util.function.Consumer<Layer> atSplit, Runnable atEnd) {
        if (!(guiRenderState instanceof Strata strata)) return;
        marked = strata.shutterbug$currentStratum();
        FrameSplit.atSplit = atSplit;
        FrameSplit.atEnd = atEnd;
        splitDraw = -1;
        endMarked = null;
        endDraw = -1;
        splitDone = false;
    }

    /**
     * The layer ends before the stratum being collected now: what is drawn from here on is drawn on screen but not
     * on the canvas (the chat, without what comes after it).
     */
    public static void markEnd(Object guiRenderState) {
        if (marked == null || !(guiRenderState instanceof Strata strata)) return;
        endMarked = strata.shutterbug$currentStratum();
    }

    // ------------------------------------------------------------------ called from the mixins

    public static void buildingDraws(Renderer renderer) {
        building = renderer;
    }

    /** A stratum's elements are about to be added to the draws. */
    public static void stratumReached(Object stratum) {
        if (building == null || marked == null) return;
        if (stratum == marked && splitDraw < 0) splitDraw = building.shutterbug$breakDraws();
        if (stratum == endMarked && endDraw < 0) endDraw = building.shutterbug$breakDraws();
    }

    /** Where the layer that starts at the split ends, within a range of draws ending at end. */
    public static int layerEnd(int split, int end) {
        return endDraw > split && endDraw < end ? endDraw : end;
    }

    /** The draw index to read the picture before, or -1. */
    public static int splitDraw() {
        return marked != null && !splitDone ? splitDraw : -1;
    }

    /** The draws before the split are done: read the picture now. rest draws what follows (null: not available). */
    public static void split(Layer rest) {
        if (marked == null || splitDone) return;
        splitDone = true;
        java.util.function.Consumer<Layer> s = atSplit;
        if (s != null) run(() -> s.accept(rest));
    }

    /** The GUI is drawn: the frame is finished. */
    public static void frameEnd() {
        building = null;
        if (marked == null) return;
        if (!splitDone) split(null); // the marked stratum drew nothing: the picture is read as it is
        Runnable end = atEnd;
        marked = null;
        endMarked = null;
        endDraw = -1;
        atSplit = null;
        atEnd = null;
        splitDraw = -1;
        run(end);
    }

    private static void run(Runnable r) {
        if (r == null) return;
        try {
            r.run();
        } catch (Throwable t) {
            org.slf4j.LoggerFactory.getLogger("shutterbug").error("Chat or tooltip screenshot failed", t);
        }
    }
}
