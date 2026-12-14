
package com.kenyarailways.driverassistant.domain;

import android.location.Location;

import java.util.List;

public class StationDetector {

    public enum Event {
        NONE,
        ORIGIN_DETECTED,
        STOP_CONFIRMED,
        PASSAGE,
        DEPARTURE_CONFIRMED
    }

    public static class Result {
        public Event event = Event.NONE;
        public Station station;
        public int stationIndex = -1;
        public double distanceToEntranceM = -1;
        public long arrivalTime = 0;
        public String status = "Waiting for GPS";
    }

    private static final double STATION_RADIUS_M = 50.0;

    private static final double ORIGIN_RADIUS_M = 500.0;

    private static final float STOP_SPEED_KMH = 2.5f;

    private static final long STOP_CONFIRM_MS = 30000L;

    private static final long DEPARTURE_CONFIRM_MS = 10000L;

    private final List<Station> stations;

    private int originIndex = -1;
    private int destinationIndex = -1;
    private int nextStationIndex = -1;

    private boolean originDetected = false;
    private boolean insideStation = false;
    private boolean stopped = false;

    private int candidateIndex = -1;

    private long lowSpeedStart = 0;
    private long arrivalTime = 0;
    private long departureStart = 0;

    private double previousLat = Double.NaN;
    private double previousLon = Double.NaN;

    private long previousTime = 0;

    private int originCandidate = -1;
    private int originCount = 0;

    public StationDetector(List<Station> stations) {
        if (stations == null || stations.isEmpty()) {
            throw new IllegalArgumentException(
                    "Station list cannot be empty"
            );
        }

        this.stations = stations;
    }

    // ---------------- ROUTE SETUP ----------------

    public void setOrigin(int index) {
        if (!validIndex(index)) return;

        originIndex = index;
        originDetected = true;

        resetProgress();
        calculateNextStation();
    }

    public void setDestination(int index) {
        if (!validIndex(index)) return;

        destinationIndex = index;

        if (originDetected) {
            calculateNextStation();
        }
    }

    public int getOriginIndex() {
        return originIndex;
    }

    public int getDestinationIndex() {
        return destinationIndex;
    }

    public int getNextStationIndex() {
        return nextStationIndex;
    }

    public boolean isStopped() {
        return stopped;
    }

    public long getArrivalTime() {
        return arrivalTime;
    }

    private boolean validIndex(int index) {
        return index >= 0 && index < stations.size();
    }

    private int direction() {
        return destinationIndex < originIndex ? -1 : 1;
    }

    private void calculateNextStation() {
        nextStationIndex = originIndex + direction();
        resetStationState();
    }

    public void resetToStart() {
        if (!originDetected || !validIndex(originIndex)) return;

        calculateNextStation();
        resetGpsHistory();
        resetOriginCandidate();
    }

    // ---------------- RESTORE AFTER APP RESTART ----------------

    public void restorePendingStop(
            int stationIndex,
            long savedArrivalTime
    ) {
        if (!validIndex(stationIndex) || savedArrivalTime <= 0) {
            return;
        }

        candidateIndex = stationIndex;
        nextStationIndex = stationIndex;

        insideStation = true;
        stopped = true;

        arrivalTime = savedArrivalTime;

        lowSpeedStart = 0;
        departureStart = 0;
    }

    // ---------------- MAIN GPS PROCESSING ----------------

    public Result process(
            double latitude,
            double longitude,
            float speedKmh,
            long time
    ) {

        Result result = new Result();

        if (!validCoordinate(latitude, longitude)
                || speedKmh < 0
                || time <= 0) {

            result.status = "Invalid GPS reading";
            return result;
        }

        if (previousTime > 0 && time <= previousTime) {
            result.status = "Ignoring old GPS reading";
            return result;
        }

        // Automatically identify the starting station.
        if (!originDetected) {

            detectOrigin(latitude, longitude, speedKmh, result);

            saveGpsHistory(latitude, longitude, time);

            return result;
        }

        if (!validIndex(nextStationIndex)) {
            result.status = "Route completed";
            return result;
        }

        Station target = stations.get(nextStationIndex);

        result.station = target;
        result.stationIndex = nextStationIndex;

        double distance = distanceBetween(
                latitude,
                longitude,
                target.getLatitude(),
                target.getLongitude()
        );

        result.distanceToEntranceM =
                Math.max(0, distance - STATION_RADIUS_M);

        if (nextStationIndex == destinationIndex) {
            result.status = "Final destination approaching";
            saveGpsHistory(latitude, longitude, time);
            return result;
        }

        double segmentDistance = Double.MAX_VALUE;

        if (!Double.isNaN(previousLat)) {
            segmentDistance = distanceToSegment(
                    target.getLatitude(),
                    target.getLongitude(),
                    previousLat,
                    previousLon,
                    latitude,
                    longitude
            );
        }

        boolean insideNow = distance <= STATION_RADIUS_M;

        boolean crossedZone =
                segmentDistance <= STATION_RADIUS_M;

        // ---------------- STATION ENTRY ----------------

        if (!insideStation) {

            if (insideNow) {

                enterStation(target, time);

                result.status = "Inside station zone";

                if (speedKmh <= STOP_SPEED_KMH) {
                    lowSpeedStart = time;
                }

                saveGpsHistory(latitude, longitude, time);
                return result;
            }

            // The train may have passed through the whole zone
            // between two GPS readings.
            if (crossedZone) {

                result.event = Event.PASSAGE;
                result.status = "Passing " + target.getName();

                advanceStation();

                saveGpsHistory(latitude, longitude, time);
                return result;
            }

            result.status = "Approaching " + target.getName();

            saveGpsHistory(latitude, longitude, time);
            return result;
        }

        // ---------------- TRAIN STOPPED ----------------

        if (!stopped) {

            if (insideNow && speedKmh <= STOP_SPEED_KMH) {

                if (lowSpeedStart == 0) {
                    lowSpeedStart = time;
                }

                if (time - lowSpeedStart >= STOP_CONFIRM_MS) {

                    stopped = true;
                    arrivalTime = lowSpeedStart + STOP_CONFIRM_MS;

                    result.event = Event.STOP_CONFIRMED;
                    result.arrivalTime = arrivalTime;
                    result.status =
                            "Stop confirmed at " + target.getName();

                    saveGpsHistory(latitude, longitude, time);
                    return result;
                }

                result.status = "Confirming stop at "
                        + target.getName();

            } else {

                lowSpeedStart = 0;

                if (!insideNow) {

                    result.event = Event.PASSAGE;
                    result.status = "Passing " + target.getName();

                    advanceStation();
                } else {
                    result.status = "Passing through "
                            + target.getName();
                }
            }

        } else {

            // ---------------- DEPARTURE ----------------

            if (!insideNow && speedKmh > STOP_SPEED_KMH) {

                if (departureStart == 0) {
                    departureStart = time;
                }

                if (time - departureStart >= DEPARTURE_CONFIRM_MS) {

                    result.event = Event.DEPARTURE_CONFIRMED;
                    result.arrivalTime = arrivalTime;
                    result.status = "Departure confirmed from "
                            + target.getName();

                    advanceStation();

                } else {
                    result.status = "Confirming departure";
                }

            } else {

                departureStart = 0;

                result.status = "Stopped at " + target.getName();
            }
        }

        saveGpsHistory(latitude, longitude, time);

        return result;
    }

    // ---------------- ORIGIN DETECTION ----------------

    private void detectOrigin(
            double latitude,
            double longitude,
            float speedKmh,
            Result result
    ) {

        if (!validIndex(destinationIndex)) {
            result.status = "Select destination first";
            return;
        }

        int nearest = -1;
        double nearestDistance = Double.MAX_VALUE;

        for (int i = 0; i < stations.size(); i++) {

            double distance = distanceBetween(
                    latitude,
                    longitude,
                    stations.get(i).getLatitude(),
                    stations.get(i).getLongitude()
            );

            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearest = i;
            }
        }

        if (nearest < 0
                || nearestDistance > ORIGIN_RADIUS_M
                || speedKmh > 8.0f
                || nearest == destinationIndex) {

            resetOriginCandidate();
            result.status = "Detecting starting station";
            return;
        }

        if (nearest == originCandidate) {
            originCount++;
        } else {
            originCandidate = nearest;
            originCount = 1;
        }

        result.station = stations.get(nearest);
        result.stationIndex = nearest;

        result.status = "Checking starting station "
                + stations.get(nearest).getName();

        if (originCount >= 3) {

            originIndex = nearest;
            originDetected = true;

            calculateNextStation();

            result.event = Event.ORIGIN_DETECTED;
            result.status = "Starting station detected: "
                    + stations.get(nearest).getName();
        }
    }

    private void resetOriginCandidate() {
        originCandidate = -1;
        originCount = 0;
    }

    // ---------------- STATION STATE ----------------

    private void enterStation(Station station, long time) {

        insideStation = true;
        stopped = false;

        candidateIndex = nextStationIndex;

        lowSpeedStart = 0;
        arrivalTime = 0;
        departureStart = 0;
    }

    private void advanceStation() {

        nextStationIndex += direction();

        resetStationState();
    }

    private void resetStationState() {

        insideStation = false;
        stopped = false;

        candidateIndex = -1;

        lowSpeedStart = 0;
        arrivalTime = 0;
        departureStart = 0;
    }

    private void resetProgress() {
        resetStationState();
        resetGpsHistory();
    }

    private void resetGpsHistory() {
        previousLat = Double.NaN;
        previousLon = Double.NaN;
        previousTime = 0;
    }

    // ---------------- GPS DISTANCE CALCULATIONS ----------------

    private boolean validCoordinate(double lat, double lon) {
        return Double.isFinite(lat)
                && Double.isFinite(lon)
                && lat >= -90 && lat <= 90
                && lon >= -180 && lon <= 180;
    }

    private double distanceBetween(
            double lat1,
            double lon1,
            double lat2,
            double lon2
    ) {

        float[] distance = new float[1];

        Location.distanceBetween(
                lat1, lon1,
                lat2, lon2,
                distance
        );

        return distance[0];
    }

    /*
     * Calculates the shortest distance from the station centre
     * to the previous-to-current GPS segment.
     *
     * This helps detect a station even when GPS samples skip
     * over the station zone.
     */
    private double distanceToSegment(
            double centerLat,
            double centerLon,
            double lat1,
            double lon1,
            double lat2,
            double lon2
    ) {

        double metresPerDegreeLat = 111320.0;

        double metresPerDegreeLon =
                111320.0 * Math.cos(Math.toRadians(centerLat));

        double x1 = (lon1 - centerLon) * metresPerDegreeLon;
        double y1 = (lat1 - centerLat) * metresPerDegreeLat;

        double x2 = (lon2 - centerLon) * metresPerDegreeLon;
        double y2 = (lat2 - centerLat) * metresPerDegreeLat;

        double dx = x2 - x1;
        double dy = y2 - y1;

        double lengthSquared = dx * dx + dy * dy;

        if (lengthSquared == 0) {
            return Math.sqrt(x1 * x1 + y1 * y1);
        }

        double t = -(x1 * dx + y1 * dy) / lengthSquared;

        t = Math.max(0, Math.min(1, t));

        double closestX = x1 + t * dx;
        double closestY = y1 + t * dy;

        return Math.sqrt(
                closestX * closestX + closestY * closestY
        );
    }

    private void saveGpsHistory(
            double latitude,
            double longitude,
            long time
    ) {
        previousLat = latitude;
        previousLon = longitude;
        previousTime = time;
    }
}
