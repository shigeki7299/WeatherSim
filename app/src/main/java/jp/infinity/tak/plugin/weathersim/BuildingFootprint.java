package jp.infinity.tak.plugin.weathersim;

/** Building outline in geographic coordinates, with height above ground. */
public final class BuildingFootprint {
    public final double[] lat;
    public final double[] lon;
    public final double heightM;
    public final double south;
    public final double north;
    public final double west;
    public final double east;

    public BuildingFootprint(double[] lat, double[] lon, double heightM) {
        this.lat = lat;
        this.lon = lon;
        this.heightM = heightM;
        double s = 90.0;
        double n = -90.0;
        double w = 180.0;
        double e = -180.0;
        for (int i = 0; i < lat.length; i++) {
            s = Math.min(s, lat[i]);
            n = Math.max(n, lat[i]);
            w = Math.min(w, lon[i]);
            e = Math.max(e, lon[i]);
        }
        this.south = s;
        this.north = n;
        this.west = w;
        this.east = e;
    }

    public boolean contains(double latitude, double longitude) {
        if (latitude < south || latitude > north || longitude < west || longitude > east) {
            return false;
        }
        boolean inside = false;
        for (int i = 0, j = lat.length - 1; i < lat.length; j = i++) {
            boolean intersect = ((lon[i] > longitude) != (lon[j] > longitude))
                    && (latitude < (lat[j] - lat[i]) * (longitude - lon[i])
                    / ((lon[j] - lon[i]) + 1e-15) + lat[i]);
            if (intersect) {
                inside = !inside;
            }
        }
        return inside;
    }
}
