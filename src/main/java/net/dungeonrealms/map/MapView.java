package net.dungeonrealms.map;

import java.util.Objects;

/** Converts world X/Z coordinates into a clipped, optionally rotated GUI viewport. */
final class MapView {
    private final int left;
    private final int top;
    private final int right;
    private final int bottom;
    private final double centerX;
    private final double centerZ;
    private final double zoom;
    private final double rotationRadians;
    private final double centerScreenX;
    private final double centerScreenY;
    private final double cosine;
    private final double sine;

    MapView(int left, int top, int right, int bottom, double centerX, double centerZ, double zoom,
            double rotationRadians) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
        this.centerX = centerX;
        this.centerZ = centerZ;
        this.zoom = zoom;
        this.rotationRadians = rotationRadians;
        centerScreenX = left + (right - left) / 2.0;
        centerScreenY = top + (bottom - top) / 2.0;
        cosine = Math.cos(rotationRadians);
        sine = Math.sin(rotationRadians);
    }

    int left() {
        return left;
    }

    int top() {
        return top;
    }

    int right() {
        return right;
    }

    int bottom() {
        return bottom;
    }

    double centerX() {
        return centerX;
    }

    double centerZ() {
        return centerZ;
    }

    double zoom() {
        return zoom;
    }

    double rotationRadians() {
        return rotationRadians;
    }

    double screenX(double worldX, double worldZ) {
        return centerScreenX + ((worldX - centerX) * cosine - (worldZ - centerZ) * sine) * zoom;
    }

    double screenY(double worldX, double worldZ) {
        return centerScreenY + ((worldX - centerX) * sine + (worldZ - centerZ) * cosine) * zoom;
    }

    double worldX(double screenX, double screenY) {
        double x = (screenX - centerScreenX) / zoom;
        double y = (screenY - centerScreenY) / zoom;
        return centerX + x * cosine + y * sine;
    }

    double worldZ(double screenX, double screenY) {
        double x = (screenX - centerScreenX) / zoom;
        double y = (screenY - centerScreenY) / zoom;
        return centerZ - x * sine + y * cosine;
    }

    double centerScreenX() {
        return centerScreenX;
    }

    double centerScreenY() {
        return centerScreenY;
    }

    int width() {
        return right - left;
    }

    int height() {
        return bottom - top;
    }

    boolean contains(double x, double y) {
        return x >= left && x < right && y >= top && y < bottom;
    }

    MapPack.Bounds worldBounds() {
        return worldBounds(0);
    }

    MapPack.Bounds worldBounds(double screenPadding) {
        double halfWidth = width() / 2.0 + screenPadding;
        double halfHeight = height() / 2.0 + screenPadding;
        double spreadX = (halfWidth * Math.abs(cosine) + halfHeight * Math.abs(sine)) / zoom;
        double spreadZ = (halfWidth * Math.abs(sine) + halfHeight * Math.abs(cosine)) / zoom;
        return new MapPack.Bounds((int) Math.floor(centerX - spreadX), (int) Math.floor(centerZ - spreadZ),
                (int) Math.ceil(centerX + spreadX), (int) Math.ceil(centerZ + spreadZ));
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof MapView view
                && left == view.left && top == view.top && right == view.right && bottom == view.bottom
                && Double.compare(centerX, view.centerX) == 0 && Double.compare(centerZ, view.centerZ) == 0
                && Double.compare(zoom, view.zoom) == 0 && Double.compare(rotationRadians, view.rotationRadians) == 0;
    }

    @Override
    public int hashCode() {
        return Objects.hash(left, top, right, bottom, centerX, centerZ, zoom, rotationRadians);
    }
}
