package com.kenyarailways.driverassistant.domain;

public class Station {

    private final String name;
    private final String code;
    private final double latitude;
    private final double longitude;

    public Station(
            String name,
            String code,
            double latitude,
            double longitude
    ) {
        this.name = name;
        this.code = code;
        this.latitude = latitude;
        this.longitude = longitude;
    }

    public String getName() {
        return name;
    }

    public String getCode() {
        return code;
    }

    public double getLatitude() {
        return latitude;
    }

    public double getLongitude() {
        return longitude;
    }
}
