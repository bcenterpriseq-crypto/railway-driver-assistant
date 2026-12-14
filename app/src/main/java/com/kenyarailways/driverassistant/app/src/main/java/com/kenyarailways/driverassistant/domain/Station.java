
package com.kenyarailways.driverassistant.domain;

public class Station {

    public final String name;
    public final String code;
    public final double lat;
    public final double lon;

    public Station(
            String name,
            String code,
            double latitude,
            double longitude
    ) {
        this.name = name;
        this.code = code;
        this.lat = latitude;
        this.lon = longitude;
    }

    public String getName() {
        return name;
    }

    public String getCode() {
        return code;
    }

    public double getLatitude() {
        return lat;
    }

    public double getLongitude() {
        return lon;
    }
}
