package net.dungeonrealms.map;

/** Stores the atlas camera, including cursor-anchored zoom and drag-to-pan. */
final class AtlasViewport {
    static final double ZOOM_STEP = 1.28;
    private static final double MAX_ZOOM = 8.0;
    private static final double DRAG_THRESHOLD_SQUARED = 9.0;

    private int left;
    private int top;
    private int right;
    private int bottom;
    private MapPack.Bounds worldBounds;
    private double centerX;
    private double centerZ;
    private double zoom = 1.0;
    private double targetX;
    private double targetZ;
    private double targetZoom = 1.0;
    private long lastFrame;
    private boolean dragging;
    private boolean moved;
    private double dragOriginX;
    private double dragOriginY;
    private double dragStartX;
    private double dragStartZ;
    private MapView view;

    void setViewport(int left, int top, int right, int bottom) {
        if (this.left == left && this.top == top && this.right == right && this.bottom == bottom) {
            return;
        }
        double oldFit = worldBounds == null ? 0 : fitZoom();
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
        if (oldFit > 0) {
            double ratio = fitZoom() / oldFit;
            zoom = clampZoom(zoom * ratio);
            targetZoom = clampZoom(targetZoom * ratio);
            cancelDrag();
        }
    }

    void reset(MapPack.Bounds bounds) {
        worldBounds = bounds;
        cancelDrag();
        fit(false);
    }

    MapView view() {
        if (view == null || view.left() != left || view.top() != top || view.right() != right
                || view.bottom() != bottom || view.centerX() != centerX || view.centerZ() != centerZ
                || view.zoom() != zoom) {
            view = new MapView(left, top, right, bottom, centerX, centerZ, zoom, 0);
        }
        return view;
    }

    Camera snapshot() {
        return new Camera(centerX, centerZ, worldBounds == null ? 1.0 : zoom / fitZoom());
    }

    void restore(Camera camera) {
        if (camera != null && worldBounds != null) {
            focus(camera.centerX(), camera.centerZ(), camera.relativeZoom() * fitZoom(), false);
        }
    }

    void fit(boolean animate) {
        fit(worldBounds, animate);
    }

    void fit(MapPack.Bounds bounds, boolean animate) {
        if (bounds != null) {
            focus(bounds.centerX(), bounds.centerZ(), fitZoom(bounds), animate);
        }
    }

    double markerZoom() {
        return Math.max(zoom, Math.max(0.22, fitZoom() * 3.0));
    }

    private double fitZoom() {
        return fitZoom(worldBounds);
    }

    private double fitZoom(MapPack.Bounds bounds) {
        return Math.min(Math.max(1.0, right - left - 18.0) / bounds.width(),
                Math.max(1.0, bottom - top - 18.0) / bounds.height());
    }

    void focus(double x, double z, double scale, boolean animate) {
        targetX = x;
        targetZ = z;
        targetZoom = clampZoom(scale);
        if (!animate) {
            centerX = targetX;
            centerZ = targetZ;
            zoom = targetZoom;
        }
    }

    void focusAt(double x, double z, double scale, double screenX, double screenY) {
        double nextZoom = clampZoom(scale);
        double offsetX = (left + (right - left) / 2.0 - screenX) / nextZoom;
        double offsetZ = (top + (bottom - top) / 2.0 - screenY) / nextZoom;
        focus(x + offsetX, z + offsetZ, nextZoom, true);
    }

    /** Keeps the camera on the rendered player position without changing its zoom. */
    void follow(double x, double z) {
        if (worldBounds != null && !dragging) {
            centerX = targetX = x;
            centerZ = targetZ = z;
        }
    }

    void advance() {
        long now = System.nanoTime();
        if (lastFrame > 0L && !dragging && worldBounds != null
                && (centerX != targetX || centerZ != targetZ || zoom != targetZoom)) {
            double seconds = Math.min(0.12, (now - lastFrame) / 1.0e9);
            double factor = 1.0 - Math.exp(-19.0 * seconds);
            centerX = approach(centerX, targetX, factor, 0.08);
            centerZ = approach(centerZ, targetZ, factor, 0.08);
            zoom = approach(zoom, targetZoom, factor, 0.00002);
        }
        lastFrame = now;
    }

    private static double approach(double current, double target, double factor, double threshold) {
        return Math.abs(current - target) <= threshold ? target : current + (target - current) * factor;
    }

    void zoomAt(double x, double y, double factor) {
        if (worldBounds == null) {
            return;
        }
        MapView previous = view();
        double worldX = previous.worldX(x, y);
        double worldZ = previous.worldZ(x, y);
        zoom = targetZoom = clampZoom(zoom * factor);
        centerX = targetX = worldX - (x - previous.centerScreenX()) / zoom;
        centerZ = targetZ = worldZ - (y - previous.centerScreenY()) / zoom;
    }

    private double clampZoom(double scale) {
        double minimum = Math.clamp(fitZoom() * 0.4, 1.0e-6, MAX_ZOOM);
        return Math.clamp(scale, minimum, MAX_ZOOM);
    }

    void pan(double x, double z) {
        focus(targetX + x / zoom, targetZ + z / zoom, targetZoom, true);
    }

    boolean dragging() {
        return dragging;
    }

    void beginDrag(double x, double y) {
        dragging = true;
        moved = false;
        dragOriginX = x;
        dragOriginY = y;
        dragStartX = centerX;
        dragStartZ = centerZ;
        targetX = centerX;
        targetZ = centerZ;
        targetZoom = zoom;
    }

    boolean drag(double x, double y) {
        double dx = x - dragOriginX;
        double dy = y - dragOriginY;
        if (moved || dx * dx + dy * dy >= DRAG_THRESHOLD_SQUARED) {
            moved = true;
            centerX = targetX = dragStartX - dx / zoom;
            centerZ = targetZ = dragStartZ - dy / zoom;
        }
        return moved;
    }

    boolean finishDrag(double x, double y) {
        drag(x, y);
        dragging = false;
        return !moved;
    }

    void cancelDrag() {
        dragging = false;
    }

    record Camera(double centerX, double centerZ, double relativeZoom) {}
}
