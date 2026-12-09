package net.dungeonrealms.map;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Decodes pack PNGs off-thread and owns their client texture lifetime. */
final class MapTextures implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(MapTextures.class);
    private static final long PIXEL_BUDGET = 20L * 1024 * 1024;
    private static final long TERRAIN_VIEW_BUDGET = 14L * 1024 * 1024;
    private static final int MAX_TEXTURES = 17_000;
    private static final int MAX_PENDING = 12;
    private static final int UPLOADS_PER_TICK = 4;
    private static final int MAX_ICON_DIMENSION = 512;
    private static final int MAX_ICON_SAMPLE = 256;
    private static final int MAX_TILE_DIMENSION = 2048;
    private static final long PNG_SIGNATURE = 0x89504e470d0a1a0aL;
    private static final int PNG_HEADER = 0x49484452;

    private record Source(MapPack pack, String path, int width, int height) {
        boolean icon() {
            return width == 0;
        }
    }

    // Tile levels carry a power-of-two divisor. Icon levels carry a maximum decoded side in pixels.
    private record Asset(Source source, int level) {}
    private record Loaded(Identifier id, long pixels) {}
    private record Decoded(Asset asset, NativeImage image, Exception failure) {}

    private final Map<Asset, Loaded> textures = new LinkedHashMap<>(64, 0.75f, true);
    private final Set<Asset> pending = new HashSet<>();
    private final Set<Source> failed = new HashSet<>();
    private final ArrayDeque<Decoded> completions = new ArrayDeque<>(MAX_PENDING);
    private final ThreadPoolExecutor decoder = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(MAX_PENDING),
            Thread.ofPlatform().daemon().name("DungeonRealms map texture ", 1).factory());
    private volatile int generation;
    private volatile boolean closed;
    private long serial;
    private long pixels;

    Identifier getTile(MapPack pack, MapPack.Tile tile, double deviceScale, int mipBias) {
        Source source = new Source(pack.assetOwner(), tile.path(), tile.width(), tile.height());
        int divisor = tileDivisor(tile, deviceScale, mipBias);
        Loaded exact = request(new Asset(source, divisor));
        if (exact != null) {
            return exact.id();
        }

        int side = Math.max(tile.width(), tile.height());
        for (int fallback = divisor * 2; fallback <= side; fallback *= 2) {
            Loaded image = textures.get(new Asset(source, fallback));
            if (image != null) {
                return image.id();
            }
        }
        for (int fallback = divisor / 2; fallback > 0; fallback /= 2) {
            Loaded image = textures.get(new Asset(source, fallback));
            if (image != null) {
                return image.id();
            }
        }
        return null;
    }

    Identifier getIcon(MapPack pack, String path, int displayPixels) {
        Source source = new Source(pack.assetOwner(), path, 0, 0);
        int side = Math.min(MAX_ICON_SAMPLE, Integer.highestOneBit(Math.max(15, displayPixels - 1)) << 1);
        Loaded exact = request(new Asset(source, side));
        if (exact != null) {
            return exact.id();
        }
        for (int fallback = side / 2; fallback >= 16; fallback /= 2) {
            Loaded image = textures.get(new Asset(source, fallback));
            if (image != null) {
                return image.id();
            }
        }
        for (int fallback = side * 2; fallback <= MAX_ICON_SAMPLE; fallback *= 2) {
            Loaded image = textures.get(new Asset(source, fallback));
            if (image != null) {
                return image.id();
            }
        }
        return null;
    }

    private Loaded request(Asset asset) {
        Loaded existing = textures.get(asset);
        if (existing == null && !closed && !failed.contains(asset.source)
                && pending.size() < MAX_PENDING && pending.add(asset)) {
            int revision = generation;
            try {
                decoder.execute(() -> decode(asset, revision));
            } catch (RejectedExecutionException ignored) {
                pending.remove(asset);
            }
        }
        return existing;
    }

    /** Choose a shared bias so dense custom views can keep all their visible tiles resident. */
    static int terrainMipBias(List<MapPack.Tile> tiles, double deviceScale) {
        int bias = 1;
        while (true) {
            long pixels = 0;
            for (MapPack.Tile tile : tiles) {
                int divisor = tileDivisor(tile, deviceScale, bias);
                pixels += (long) Math.max(1, tile.width() / divisor) * Math.max(1, tile.height() / divisor);
                if (pixels > TERRAIN_VIEW_BUDGET) {
                    break;
                }
            }
            if (pixels <= TERRAIN_VIEW_BUDGET || bias == MAX_TILE_DIMENSION) {
                return bias;
            }
            bias *= 2;
        }
    }

    static int tileDivisor(MapPack.Tile tile, double deviceScale, int bias) {
        int side = Math.max(tile.width(), tile.height());
        double displayPixels = Math.max(tile.bounds().width(), tile.bounds().height()) * deviceScale;
        double target = Math.max(32.0, displayPixels);
        int divisor = 1;
        while (side / (divisor * 2) >= target) {
            divisor *= 2;
        }
        return Math.min(Integer.highestOneBit(side), divisor * bias);
    }

    private void decode(Asset asset, int revision) {
        if (closed || revision != generation) {
            return;
        }

        Source source = asset.source;
        NativeImage image = null;
        Exception failure = null;
        try (BufferedInputStream input = new BufferedInputStream(source.pack.open(source.path))) {
            input.mark(24);
            validateHeader(new DataInputStream(input), source);
            input.reset();
            image = decodeMip(input, asset);
        } catch (IOException | RuntimeException ex) {
            if (image != null) {
                image.close();
                image = null;
            }
            failure = ex;
        }

        synchronized (completions) {
            if (!closed && revision == generation) {
                completions.addLast(new Decoded(asset, image, failure));
            } else if (image != null) {
                image.close();
            }
        }
    }

    private static NativeImage decodeMip(BufferedInputStream input, Asset asset) throws IOException {
        NativeImage original = NativeImage.read(input);
        int width = original.getWidth();
        int height = original.getHeight();
        int side = Math.max(width, height);
        if (asset.source.icon() ? side <= asset.level : asset.level == 1) {
            return original;
        }

        try (original) {
            int resizedWidth = asset.source.icon() ? width * asset.level / side : width / asset.level;
            int resizedHeight = asset.source.icon() ? height * asset.level / side : height / asset.level;
            NativeImage reduced = new NativeImage(Math.max(1, resizedWidth), Math.max(1, resizedHeight), false);
            try {
                original.resizeSubRectTo(0, 0, width, height, reduced);
                return reduced;
            } catch (RuntimeException ex) {
                reduced.close();
                throw ex;
            }
        }
    }

    private static void validateHeader(DataInputStream header, Source source) throws IOException {
        if (header.readLong() != PNG_SIGNATURE || header.readInt() != 13 || header.readInt() != PNG_HEADER) {
            throw new IOException("Expected a PNG image with a valid header");
        }
        int width = header.readInt();
        int height = header.readInt();
        if (width <= 0 || height <= 0
                || (source.icon() && (width > MAX_ICON_DIMENSION || height > MAX_ICON_DIMENSION))
                || (!source.icon() && (width != source.width || height != source.height))) {
            throw new IOException("Map image dimensions are outside the declared bounds");
        }
    }

    void uploadReady() {
        for (int i = 0; i < UPLOADS_PER_TICK; i++) {
            Decoded decoded;
            synchronized (completions) {
                decoded = completions.pollFirst();
            }
            if (decoded == null) {
                return;
            }
            pending.remove(decoded.asset);
            if (decoded.failure != null) {
                reportFailure(decoded.asset.source, decoded.failure);
            } else {
                upload(decoded.asset, decoded.image);
            }
        }
    }

    private void upload(Asset asset, NativeImage image) {
        if (failed.contains(asset.source)) {
            image.close();
            return;
        }

        TextureManager manager = Minecraft.getInstance().getTextureManager();
        Identifier id = Identifier.fromNamespaceAndPath(DungeonRealmsMapClient.ID, "runtime/" + serial++);
        long surface = (long) image.getWidth() * image.getHeight();
        DynamicTexture texture = null;
        try {
            makeRoom(manager, surface);
            texture = new DynamicTexture(id::toString, image);
            manager.register(id, texture);
            textures.put(asset, new Loaded(id, surface));
            pixels += surface;
        } catch (RuntimeException ex) {
            if (texture != null) {
                texture.close();
            } else {
                image.close();
            }
            reportFailure(asset.source, ex);
        }
    }

    private void makeRoom(TextureManager manager, long wantedPixels) {
        var iterator = textures.values().iterator();
        while ((pixels + wantedPixels > PIXEL_BUDGET || textures.size() >= MAX_TEXTURES) && iterator.hasNext()) {
            Loaded oldest = iterator.next();
            manager.release(oldest.id());
            pixels -= oldest.pixels();
            iterator.remove();
        }
    }

    private void reportFailure(Source source, Exception failure) {
        if (failed.add(source)) {
            LOGGER.warn("Could not load image {} from map pack {}", source.path, source.pack.id(), failure);
        }
    }

    void reset() {
        synchronized (completions) {
            generation++;
            for (Decoded decoded : completions) {
                if (decoded.image != null) {
                    decoded.image.close();
                }
            }
            completions.clear();
        }
        decoder.getQueue().clear();
        for (Loaded texture : textures.values()) {
            Minecraft.getInstance().getTextureManager().release(texture.id());
        }
        textures.clear();
        pending.clear();
        failed.clear();
        pixels = 0;
    }

    @Override
    public void close() {
        closed = true;
        decoder.shutdownNow();
        reset();
    }
}
