package com.tomato.live.common;

/** Pure distance and ETA maths. */
public final class Geo {
    private Geo() {
    }

    public record Point(double lat, double lng) {
    }

    public static double haversineKm(Point a, Point b) {
        double dLat = Math.toRadians(b.lat() - a.lat());
        double dLng = Math.toRadians(b.lng() - a.lng());
        double h = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(a.lat())) * Math.cos(Math.toRadians(b.lat()))
                * Math.pow(Math.sin(dLng / 2), 2);
        return 2 * 6371.0088 * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    /** Minutes to travel the legs in order; straight-line distance is scaled by routeFactor. */
    public static int etaMinutes(double speedKmh, double routeFactor, Point... legs) {
        double km = 0;
        for (int i = 1; i < legs.length; i++) {
            km += haversineKm(legs[i - 1], legs[i]);
        }
        return (int) Math.ceil(km * routeFactor / speedKmh * 60);
    }
}
