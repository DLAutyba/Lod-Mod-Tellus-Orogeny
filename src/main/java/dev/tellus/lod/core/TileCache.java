package dev.tellus.lod.core;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * Prepared squares of one world on disk, one small file each, in a folder named after everything that decides the
 * terrain. Anything wrong with a file only means that the square is worked out again. Safe for several threads.
 */
public final class TileCache {
    private static final int MAGIC = 0x544C4F47; // "TLOG"

    private final Path dir;

    private TileCache(Path dir) {
        this.dir = dir;
    }

    /**
     * Opens the cache under {@code root} for the terrain that {@code fingerprint} describes (seed, settings, versions).
     * What was kept for another terrain is deleted: it can never be read again.
     */
    public static TileCache open(Path root, String fingerprint) throws IOException {
        String name;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(fingerprint.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            name = HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        Path dir = root.resolve(name);
        Files.createDirectories(dir);
        // (A game killed while writing leaves its half a file behind.)
        try (DirectoryStream<Path> half = Files.newDirectoryStream(dir, "*.tmp")) {
            for (Path file : half) Files.deleteIfExists(file);
        }
        try (DirectoryStream<Path> old = Files.newDirectoryStream(root)) {
            // Only folders that look like ours, and only our files in them.
            for (Path other : old) {
                if (!Files.isDirectory(other) || other.equals(dir) || !other.getFileName().toString().matches("[0-9a-f]{16}")) continue;
                try (DirectoryStream<Path> files = Files.newDirectoryStream(other, "*.{tile,tmp}")) {
                    for (Path file : files) Files.deleteIfExists(file);
                }
                try (DirectoryStream<Path> left = Files.newDirectoryStream(other)) {
                    if (!left.iterator().hasNext()) Files.delete(other);
                }
            }
        }
        return new TileCache(dir);
    }

    Path file(TileKey key) {
        return dir.resolve(key.level() + "_" + key.x() + "_" + key.z() + ".tile");
    }

    /** The square as kept, or null when it is not there or cannot be read. */
    public TileGrid load(TileKey key) {
        Path file = file(key);
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new InflaterInputStream(Files.newInputStream(file)), 1 << 15))) {
            int n = TileGrid.WIDTH * TileGrid.WIDTH;
            if (in.readInt() != MAGIC) throw new IOException("not a tile");
            float[] y = new float[n];
            int[] rgb = new int[n];
            for (int i = 0; i < n; i++) y[i] = in.readFloat();
            for (int i = 0; i < n; i++) rgb[i] = in.readInt();
            int[] mat = new int[n];
            for (int i = 0; i < n; i++) mat[i] = in.readInt();
            TileGrid.Trees trees = new TileGrid.Trees();
            int count = in.readInt();
            if (count < 0 || count > TileGrid.Trees.MOST) throw new IOException("trees");
            for (int i = 0; i < count; i++) trees.add(in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readInt());
            if (in.read() != -1) throw new IOException("too long");
            return new TileGrid(y, rgb, mat, trees);
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException e) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException ignored) {
                // It will be written over.
            }
            return null;
        }
    }

    public void save(TileKey key, TileGrid grid) throws IOException {
        // Written aside and moved into place, so that a game killed half way leaves no half a square.
        Path temp = Files.createTempFile(dir, "new", ".tmp");
        try {
            // (Packed the quick way: a little larger on disk, several times less work.)
            Deflater quick = new Deflater(Deflater.BEST_SPEED);
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                    new DeflaterOutputStream(Files.newOutputStream(temp), quick), 1 << 15))) {
                out.writeInt(MAGIC);
                for (float v : grid.y()) out.writeFloat(v);
                for (int v : grid.rgb()) out.writeInt(v);
                for (int v : grid.mat()) out.writeInt(v);
                out.writeInt(grid.trees().count);
                for (int i = 0; i < grid.trees().count * TileGrid.Trees.EACH; i++) out.writeInt(grid.trees().at[i]);
            } finally {
                quick.end();
            }
            Files.move(temp, file(key), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
