package com.shutterbug.gallery;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Talks to the operating system with plain processes, so none of this depends on Minecraft APIs.
 * Everything here blocks, so call it from a background thread (see {@link #async}).
 */
public final class SystemActions {
    private enum Os { WINDOWS, MAC, LINUX }

    private static final Os OS = detectOs();

    private SystemActions() {}

    private static Os detectOs() {
        String name = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (name.contains("win")) return Os.WINDOWS;
        if (name.contains("mac") || name.contains("darwin")) return Os.MAC;
        return Os.LINUX;
    }

    /** Runs a task off the main thread. */
    public static void async(Runnable task) {
        Thread t = new Thread(task, "Shutterbug-System");
        t.setDaemon(true);
        t.start();
    }

    /** Open a file or folder with the default application. */
    public static boolean open(Path path) {
        String p = path.toAbsolutePath().toString();
        try {
            switch (OS) {
                case WINDOWS:
                    new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", p).start();
                    break;
                case MAC:
                    new ProcessBuilder("open", p).start();
                    break;
                default:
                    new ProcessBuilder("xdg-open", p).start();
                    break;
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Open a web page in the default browser. Only http(s) links are opened. */
    public static boolean openUrl(String url) {
        if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) return false;
        try {
            switch (OS) {
                case WINDOWS:
                    new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
                    break;
                case MAC:
                    new ProcessBuilder("open", url).start();
                    break;
                default:
                    new ProcessBuilder("xdg-open", url).start();
                    break;
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Open the containing folder and select the file where the OS supports it. */
    public static boolean reveal(Path file) {
        String p = file.toAbsolutePath().toString();
        try {
            switch (OS) {
                case WINDOWS:
                    // "/select," and the path must be separate arguments. As one argument, Java quotes the
                    // whole thing whenever the path has a space ("New World"), Explorer no longer sees the
                    // /select switch and just opens Documents. The path is always quoted so commas in folder
                    // names (allowed in world/server names) are not read as extra Explorer switches.
                    new ProcessBuilder("explorer.exe", "/select,", "\"" + p + "\"").start();
                    return true;
                case MAC:
                    new ProcessBuilder("open", "-R", p).start();
                    return true;
                default:
                    Path parent = file.toAbsolutePath().getParent();
                    return parent != null && open(parent);
            }
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Copies the image itself (not the path) to the system clipboard.
     * Returns null on success or a short error message.
     */
    public static String copyImage(Path file) {
        if (!Files.isRegularFile(file)) {
            return "File no longer exists";
        }
        String p = file.toAbsolutePath().toString();
        try {
            ProcessBuilder pb;
            switch (OS) {
                case WINDOWS: {
                    // the picture goes on as a bitmap (for every program) and as the PNG file itself: a bitmap has no
                    // see-through parts, so programs that read PNG (Discord, browsers, image editors) get the
                    // transparent corners of tooltip screenshots from the PNG
                    String escaped = p.replace("'", "''");
                    String script = "Add-Type -AssemblyName System.Windows.Forms; Add-Type -AssemblyName System.Drawing; "
                            + "$img = [System.Drawing.Image]::FromFile('" + escaped + "'); "
                            + "$data = New-Object System.Windows.Forms.DataObject; $data.SetImage($img); "
                            + "$png = New-Object System.IO.MemoryStream(,[System.IO.File]::ReadAllBytes('" + escaped + "')); "
                            + "$data.SetData('PNG', $false, $png); "
                            + "[System.Windows.Forms.Clipboard]::SetDataObject($data, $true); $img.Dispose()";
                    pb = new ProcessBuilder("powershell", "-NoProfile", "-STA", "-Command", script);
                    break;
                }
                case MAC: {
                    String escaped = p.replace("\\", "\\\\").replace("\"", "\\\"");
                    String script = "set the clipboard to (read (POSIX file \"" + escaped + "\") as \u00abclass PNGf\u00bb)";
                    pb = new ProcessBuilder("osascript", "-e", script);
                    break;
                }
                default: {
                    if (System.getenv("WAYLAND_DISPLAY") != null) {
                        pb = new ProcessBuilder("wl-copy", "--type", "image/png");
                        pb.redirectInput(file.toFile());
                    } else {
                        pb = new ProcessBuilder("xclip", "-selection", "clipboard", "-t", "image/png", "-i", p);
                    }
                    break;
                }
            }
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            Process proc = pb.start();
            if (!proc.waitFor(10, TimeUnit.SECONDS)) {
                // clipboard helpers on Linux keep running to serve the data - that is fine
                return null;
            }
            return proc.exitValue() == 0 ? null : "Clipboard command failed";
        } catch (IOException e) {
            return OS == Os.LINUX ? "Install wl-copy or xclip to copy images" : "Could not run clipboard command";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Interrupted";
        }
    }

    /** What the system calls its trash: "Recycle Bin" on Windows, "Trash" elsewhere. */
    public static String trashName() {
        return OS == Os.WINDOWS ? "Recycle Bin" : "Trash";
    }

    /**
     * Moves files to the system's trash (Recycle Bin on Windows), where they can be restored. Minecraft runs Java
     * without a desktop (headless), so Java's own trash support is not there; like copying images, this asks the
     * system: PowerShell on Windows, the Finder on macOS, gio on Linux. A file that could not be moved is left
     * where it is, never deleted for good instead. Returns the files that are still there. Blocks.
     */
    public static java.util.List<Path> moveToTrash(java.util.List<Path> files) {
        java.util.List<Path> existing = new java.util.ArrayList<>();
        for (Path f : files) if (Files.exists(f)) existing.add(f.toAbsolutePath());
        if (existing.isEmpty()) return existing;
        Path list = null;
        try {
            ProcessBuilder pb;
            switch (OS) {
                case WINDOWS: {
                    // the paths go through a UTF-8 file, so names with any letters (and quotes) arrive intact
                    list = Files.createTempFile("shutterbug-trash", ".txt");
                    java.util.List<String> lines = new java.util.ArrayList<>();
                    for (Path f : existing) lines.add(f.toString());
                    Files.write(list, lines, java.nio.charset.StandardCharsets.UTF_8);
                    String script = "Add-Type -AssemblyName Microsoft.VisualBasic; "
                            + "foreach ($p in [System.IO.File]::ReadAllLines('" + list.toString().replace("'", "''")
                            + "', [System.Text.Encoding]::UTF8)) { if ($p) { try { "
                            + "[Microsoft.VisualBasic.FileIO.FileSystem]::DeleteFile($p, "
                            + "[Microsoft.VisualBasic.FileIO.UIOption]::OnlyErrorDialogs, "
                            + "[Microsoft.VisualBasic.FileIO.RecycleOption]::SendToRecycleBin) } catch { } } }";
                    pb = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command", script);
                    break;
                }
                case MAC: {
                    java.util.List<String> cmd = new java.util.ArrayList<>(java.util.List.of("osascript",
                            "-e", "on run argv",
                            "-e", "repeat with p in argv",
                            "-e", "tell application \"Finder\" to delete ((POSIX file (p as text)) as alias)",
                            "-e", "end repeat",
                            "-e", "end run"));
                    for (Path f : existing) cmd.add(f.toString());
                    pb = new ProcessBuilder(cmd);
                    break;
                }
                default: {
                    java.util.List<String> cmd = new java.util.ArrayList<>(java.util.List.of("gio", "trash"));
                    for (Path f : existing) cmd.add(f.toString());
                    pb = new ProcessBuilder(cmd);
                    break;
                }
            }
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            Process proc = pb.start();
            // a helper that hangs (a dialog nobody sees) is ended, so it does not linger after the game moves on
            if (!proc.waitFor(60, TimeUnit.SECONDS)) proc.destroyForcibly();
        } catch (IOException e) {
            // no helper to ask (gio missing on Linux): everything stays
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (list != null) {
                try {
                    Files.deleteIfExists(list);
                } catch (IOException ignored) {
                    // a few bytes in the temp folder
                }
            }
        }
        java.util.List<Path> left = new java.util.ArrayList<>();
        for (Path f : existing) if (Files.exists(f)) left.add(f);
        return left;
    }

    public static boolean isPng(Path file) {
        return file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".png");
    }

    /** Characters Windows (and therefore most tools) do not allow in file names. */
    public static String sanitizeFileName(String name) {
        String cleaned = name.replaceAll("[\\\\/:*?\"<>|]", "_").strip();
        while (cleaned.endsWith(".")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1).strip();
        }
        return cleaned;
    }
}
