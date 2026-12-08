package com.shutterbug.gallery;

import java.util.ArrayList;
import java.util.List;

/** A folder in the screenshot tree. The root node has the empty path. */
public final class FolderNode {
    public final String path;
    public final String name;
    public final int depth;
    public final List<FolderNode> children = new ArrayList<>();
    /** Screenshots directly inside this folder. */
    public int direct;
    /** Screenshots inside this folder and every folder below it. */
    public int total;
    public boolean expanded;

    public FolderNode(String path, String name, int depth) {
        this.path = path;
        this.name = name;
        this.depth = depth;
    }
}
