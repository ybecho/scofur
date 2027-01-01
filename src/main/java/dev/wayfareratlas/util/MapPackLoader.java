package dev.wayfareratlas.util;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Unified map-pack asset loader supporting both standalone {@code .zip} map packs AND loose folders,
 * cleanly separated from the mod's own standalone JSON configs ({@code client.json}, {@code server.json},
 * {@code layers.json}).
 *
 * <p>Discovery order (lowest to highest priority; later entries override earlier ones):
 * <ol>
 *   <li>{@code config/wayfarer_atlas/packs/*.zip} and {@code config/wayfarer_atlas/*.zip}</li>
 *   <li>{@code config/wayfarer_atlas/<subDir>/...} (loose files, backwards-compatible)</li>
 *   <li>{@code <world>/wayfarer_atlas/packs/*.zip} and {@code <world>/wayfarer_atlas/*.zip}</li>
 *   <li>{@code <world>/wayfarer_atlas/<subDir>/...} (world-save loose overrides)</li>
 * </ol>
 *
 * <p>Inside a {@code .zip} map pack, entries may sit either directly at root ({@code regions/overworld.json})
 * or under a leading {@code wayfarer_atlas/} folder ({@code wayfarer_atlas/regions/overworld.json}).
 */
public final class MapPackLoader {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");

    public record PackEntry(String sourceLabel, String fileName, byte[] bytes) {
        public String utf8() {
            return new String(this.bytes, StandardCharsets.UTF_8);
        }
    }

    private MapPackLoader() {}

    public static Path globalRoot() {
        return FabricLoader.getInstance().getConfigDir().resolve("wayfarer_atlas");
    }

    public static Path globalPacksDir() {
        return globalRoot().resolve("packs");
    }

    /** Ensures {@code config/wayfarer_atlas/packs/} exists so users immediately see where to drop map pack zips. */
    public static void ensurePacksDirectory() {
        try {
            Files.createDirectories(globalPacksDir());
        } catch (IOException ignored) {
        }
    }

    /**
     * Lists all matching files under {@code subDir} (e.g. {@code "regions"}, {@code "pins"},
     * {@code "interceptors"}, {@code "icons"}) with suffix {@code ext} (e.g. {@code ".json"}, {@code ".png"})
     * across all discovered zip map packs and loose directories, in ascending priority order.
     */
    public static List<PackEntry> listFiles(Path worldSaveDir, String subDir, String ext) {
        ensurePacksDirectory();
        String normSub = normalizeSubDir(subDir);
        String normExt = ext == null ? "" : ext.toLowerCase(Locale.ROOT);
        List<PackEntry> out = new ArrayList<>();

        // 1. Global zip packs & extracted pack subfolders under packs/
        for (Path zip : findZipsInRoot(globalRoot())) {
            collectFromZip(zip, normSub, normExt, out);
        }
        for (Path packDir : findPackSubdirsInRoot(globalRoot())) {
            collectFromLooseDir(resolvePackSubdir(packDir, normSub), normExt, out);
        }
        // 2. Global loose folder (config/wayfarer_atlas/<subDir>)
        collectFromLooseDir(globalRoot().resolve(normSub), normExt, out);

        if (worldSaveDir != null) {
            Path worldRoot = worldSaveDir.resolve("wayfarer_atlas");
            // 3. World-save zip packs & extracted pack subfolders
            for (Path zip : findZipsInRoot(worldRoot)) {
                collectFromZip(zip, normSub, normExt, out);
            }
            for (Path packDir : findPackSubdirsInRoot(worldRoot)) {
                collectFromLooseDir(resolvePackSubdir(packDir, normSub), normExt, out);
            }
            // 4. World-save loose folder
            collectFromLooseDir(worldRoot.resolve(normSub), normExt, out);
        }
        return out;
    }

    /**
     * Fast metadata-only listing of matching filenames under {@code subDir} with suffix {@code ext}.
     * NEVER decompresses zip entries or reads file contents (< 1 ms even on huge prebaked packs).
     */
    public static List<String> listFileNames(Path worldSaveDir, String subDir, String ext) {
        ensurePacksDirectory();
        String normSub = normalizeSubDir(subDir);
        String normExt = ext == null ? "" : ext.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        collectNamesRoot(globalRoot(), normSub, normExt, out);
        if (worldSaveDir != null) {
            collectNamesRoot(worldSaveDir.resolve("wayfarer_atlas"), normSub, normExt, out);
        }
        return out;
    }

    private static void collectNamesRoot(Path root, String normSub, String normExt, List<String> out) {
        String p1 = normSub + "/";
        String p2 = "wayfarer_atlas/" + normSub + "/";
        for (Path zip : findZipsInRoot(root)) {
            try (ZipFile zf = new ZipFile(zip.toFile())) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry ze = en.nextElement();
                    if (ze.isDirectory()) continue;
                    String n = ze.getName().replace('\\', '/');
                    String rel = n.startsWith(p1) ? n.substring(p1.length())
                        : (n.startsWith(p2) ? n.substring(p2.length()) : null);
                    if (rel == null || rel.indexOf('/') >= 0) continue;
                    if (normExt.isEmpty() || rel.toLowerCase(Locale.ROOT).endsWith(normExt)) {
                        out.add(rel);
                    }
                }
            } catch (IOException ignored) {
            }
        }
        for (Path packDir : findPackSubdirsInRoot(root)) {
            collectNamesLooseDir(resolvePackSubdir(packDir, normSub), normExt, out);
        }
        collectNamesLooseDir(root.resolve(normSub), normExt, out);
    }

    private static void collectNamesLooseDir(Path dir, String normExt, List<String> out) {
        if (dir == null || !Files.isDirectory(dir)) return;
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(Files::isRegularFile).forEach(p -> {
                String fn = p.getFileName().toString();
                if (normExt.isEmpty() || fn.toLowerCase(Locale.ROOT).endsWith(normExt)) {
                    out.add(fn);
                }
            });
        } catch (IOException ignored) {
        }
    }

    /**
     * Finds the highest-priority single file matching {@code relativePath} (e.g. {@code "cinematic.json"}
     * or {@code "codex/lore_index.json"}) across all zip packs and loose folders, or {@code null} if absent.
     */
    public static PackEntry findFile(Path worldSaveDir, String relativePath) {
        ensurePacksDirectory();
        String target = normalizeRelativePath(relativePath);
        PackEntry best = null;

        // 1. Global zip packs & extracted pack subfolders
        for (Path zip : findZipsInRoot(globalRoot())) {
            PackEntry hit = findInZip(zip, target);
            if (hit != null) best = hit;
        }
        for (Path packDir : findPackSubdirsInRoot(globalRoot())) {
            PackEntry hit = readLooseFile(resolvePackFile(packDir, target));
            if (hit != null) best = hit;
        }
        // 2. Global loose file
        PackEntry looseGlobal = readLooseFile(globalRoot().resolve(target));
        if (looseGlobal != null) best = looseGlobal;

        if (worldSaveDir != null) {
            Path worldRoot = worldSaveDir.resolve("wayfarer_atlas");
            // 3. World-save zip packs & extracted pack subfolders
            for (Path zip : findZipsInRoot(worldRoot)) {
                PackEntry hit = findInZip(zip, target);
                if (hit != null) best = hit;
            }
            for (Path packDir : findPackSubdirsInRoot(worldRoot)) {
                PackEntry hit = readLooseFile(resolvePackFile(packDir, target));
                if (hit != null) best = hit;
            }
            // 4. World-save loose file
            PackEntry looseWorld = readLooseFile(worldRoot.resolve(target));
            if (looseWorld != null) best = looseWorld;
        }
        return best;
    }

    /** Returns the filenames of all discovered map packs (.zip or extracted folders in packs/). */
    public static List<String> discoverZipPackNames(Path worldSaveDir) {
        List<String> names = new ArrayList<>();
        for (Path p : findZipsInRoot(globalRoot())) {
            names.add(p.getFileName().toString());
        }
        for (Path d : findPackSubdirsInRoot(globalRoot())) {
            names.add(d.getFileName().toString() + "/");
        }
        if (worldSaveDir != null) {
            Path wr = worldSaveDir.resolve("wayfarer_atlas");
            for (Path p : findZipsInRoot(wr)) {
                names.add("world:" + p.getFileName().toString());
            }
            for (Path d : findPackSubdirsInRoot(wr)) {
                names.add("world:" + d.getFileName().toString() + "/");
            }
        }
        return names;
    }

    private static List<Path> findPackSubdirsInRoot(Path root) {
        List<Path> dirs = new ArrayList<>();
        if (root == null) return dirs;
        Path packsDir = root.resolve("packs");
        if (!Files.isDirectory(packsDir)) return dirs;
        try (Stream<Path> s = Files.list(packsDir)) {
            s.filter(Files::isDirectory)
                .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                .forEach(dirs::add);
        } catch (IOException e) {
            LOGGER.warn("[Wayfarer Atlas] Failed to scan pack subdirectories in {}", packsDir, e);
        }
        return dirs;
    }

    private static Path resolvePackSubdir(Path packDir, String normSub) {
        Path direct = packDir.resolve(normSub);
        if (Files.isDirectory(direct)) return direct;
        Path nested = packDir.resolve("wayfarer_atlas").resolve(normSub);
        return Files.isDirectory(nested) ? nested : direct;
    }

    private static Path resolvePackFile(Path packDir, String targetRel) {
        Path direct = packDir.resolve(targetRel);
        if (Files.isRegularFile(direct)) return direct;
        Path nested = packDir.resolve("wayfarer_atlas").resolve(targetRel);
        return Files.isRegularFile(nested) ? nested : direct;
    }

    private static List<Path> findZipsInRoot(Path root) {
        List<Path> zips = new ArrayList<>();
        if (root == null || !Files.isDirectory(root)) {
            return zips;
        }
        collectZipsFromDir(root.resolve("packs"), zips);
        collectZipsFromDir(root, zips);
        zips.sort(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)));
        return zips;
    }

    private static void collectZipsFromDir(Path dir, List<Path> out) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip"))
                .forEach(out::add);
        } catch (IOException e) {
            LOGGER.warn("[Wayfarer Atlas] Failed to scan zip directory {}", dir, e);
        }
    }

    private static void collectFromLooseDir(Path dir, String normExt, List<PackEntry> out) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        List<Path> files = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(normExt))
                .sorted()
                .forEach(files::add);
        } catch (IOException e) {
            LOGGER.warn("[Wayfarer Atlas] Failed to scan loose directory {}", dir, e);
            return;
        }
        for (Path p : files) {
            try {
                out.add(new PackEntry(p.toString(), p.getFileName().toString(), Files.readAllBytes(p)));
            } catch (IOException e) {
                LOGGER.warn("[Wayfarer Atlas] Failed to read {}", p, e);
            }
        }
    }

    private static PackEntry readLooseFile(Path file) {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            return new PackEntry(file.toString(), file.getFileName().toString(), Files.readAllBytes(file));
        } catch (IOException e) {
            LOGGER.warn("[Wayfarer Atlas] Failed to read {}", file, e);
            return null;
        }
    }

    private static void collectFromZip(Path zipPath, String normSub, String normExt, List<PackEntry> out) {
        String prefix = normSub + "/";
        try (ZipFile zf = new ZipFile(zipPath.toFile(), StandardCharsets.UTF_8)) {
            List<ZipEntry> matched = new ArrayList<>();
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                String rel = stripOptionalRootPrefix(e.getName());
                if (rel.startsWith(prefix)) {
                    String remainder = rel.substring(prefix.length());
                    if (!remainder.contains("/") && remainder.toLowerCase(Locale.ROOT).endsWith(normExt)) {
                        matched.add(e);
                    }
                }
            }
            matched.sort(Comparator.comparing(ZipEntry::getName));
            for (ZipEntry e : matched) {
                String rel = stripOptionalRootPrefix(e.getName());
                String fname = rel.substring(prefix.length());
                try (InputStream in = zf.getInputStream(e)) {
                    out.add(new PackEntry(zipPath.getFileName() + "!/" + rel, fname, in.readAllBytes()));
                }
            }
        } catch (IOException e) {
            LOGGER.warn("[Wayfarer Atlas] Failed to read map pack zip {}", zipPath, e);
        }
    }

    private static PackEntry findInZip(Path zipPath, String targetRel) {
        try (ZipFile zf = new ZipFile(zipPath.toFile(), StandardCharsets.UTF_8)) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                String rel = stripOptionalRootPrefix(e.getName());
                if (rel.equalsIgnoreCase(targetRel)) {
                    int slash = rel.lastIndexOf('/');
                    String fname = slash >= 0 ? rel.substring(slash + 1) : rel;
                    try (InputStream in = zf.getInputStream(e)) {
                        return new PackEntry(zipPath.getFileName() + "!/" + rel, fname, in.readAllBytes());
                    }
                }
            }
        } catch (IOException e) {
            LOGGER.warn("[Wayfarer Atlas] Failed to read map pack zip {}", zipPath, e);
        }
        return null;
    }

    private static String normalizeSubDir(String sub) {
        String s = sub == null ? "" : sub.replace('\\', '/').trim();
        while (s.startsWith("/")) s = s.substring(1);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static String normalizeRelativePath(String rel) {
        String s = rel == null ? "" : rel.replace('\\', '/').trim();
        while (s.startsWith("/")) s = s.substring(1);
        return s;
    }

    private static String stripOptionalRootPrefix(String entryName) {
        String s = entryName.replace('\\', '/');
        while (s.startsWith("/")) s = s.substring(1);
        if (isKnownPackRootPath(s)) {
            return s;
        }
        // Strip any single top-level wrapper folder (e.g. "wayfarer_atlas/" or "my-map-pack/")
        int slash = s.indexOf('/');
        if (slash > 0) {
            String stripped = s.substring(slash + 1);
            if (isKnownPackRootPath(stripped)) {
                return stripped;
            }
            if (stripped.startsWith("wayfarer_atlas/")) {
                return stripped.substring("wayfarer_atlas/".length());
            }
        }
        return s;
    }

    private static boolean isKnownPackRootPath(String s) {
        return s.startsWith("regions/")
            || s.startsWith("codex/")
            || s.startsWith("interceptors/")
            || s.startsWith("pins/")
            || s.startsWith("icons/")
            || s.equalsIgnoreCase("cinematic.json")
            || s.equalsIgnoreCase("pack.json");
    }
}
