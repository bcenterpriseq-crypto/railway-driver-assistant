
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

        public double distanceToEntranceM = -1;

        public String status = "Waiting for GPS";

        public long arrivalTime;
    }

    private static final double STATION_HALF_LENGTH_M = 50.0;

    private static final float STOP_SPEED_KMH = 2.5f;

    private static final long STOP_CONFIRM_MILLIS = 30000L;

    private static final long DEPARTURE_CONFIRM_MILLIS = 10000L;

    private static final double MAX_STATION_DISTANCE_M = 50.0;

    private final List<Station> stations;

    private int originIndex = -1;

    private int destinationIndex = -1;

    private int nextStationIndex = -1;

    private int candidateIndex = -1;

    private boolean insideStation = false;

    private boolean stopped = false;

    private boolean originDetected = false;

    private long candidateStartTime = 0;

    private long arrivalTime = 0;

    private long departureStartTime = 0;

    private Station currentStation;

    public StationDetector(List<Station> stations) {
        this.stations = stations;
    }

    public void setOrigin(int index) {
        if (index < 0 || index >= stations.size()) return;

        originIndex = index;
        nextStationIndex = index;
        originDetected = false;
        resetStationState();
    }

    public void setDestination(int index) {
        if (index < 0 || index >= stations.size()) return;

        destinationIndex = index;

        if (originIndex >= 0 && destinationIndex <= originIndex) {
            nextStationIndex = originIndex - 1;
        } else if (originIndex >= 0) {
            nextStationIndex = originIndex + 1;
        }
    }

    public void resetToStart() {
        candidateIndex = -1;
        insideStation = false;
        stopped = false;
        candidateStartTime = 0;
        arrivalTime = 0;
        departureStartTime = 0;
        currentStation = null;

        if (originIndex >= 0) {
            nextStationIndex = originIndex;
            originDetected = false;
        }
    }

    public void restorePendingStop(int stationIndex, long savedArrivalTime) {
        if (stationIndex < 0 || stationIndex >= stations.size()) return;

        candidateIndex = stationIndex;
        nextStationIndex = stationIndex;
        currentStation = stations.get(stationIndex);

        arrivalTime = savedArrivalTime;
        candidateStartTime = savedArrivalTime;

        insideStation = true;
        stopped = true;
    }

    public int getNextStationIndex() {
        return nextStationIndex;
    }

    public int getOriginIndex() {
        return originIndex;
    }

    public int getDestinationIndex() {
        return destinationIndex;
    }

    public boolean isStopped() {
        return stopped;
    }

    public long getArrivalTime() {
        return arrivalTime;
    }

    public Result process(
            double latitude,
            double longitude,
            float speedKmh,
            long time
    ) {

        Result result = new Result();

        if (stations == null || stations.isEmpty()) {
            result.status = "No route stations";
            return result;
        }

        if (time <= 0 || latitude < -90 || latitude > 90
                || longitude < -180 || longitude > 180) {
            result.status = "Invalid GPS location";
            return result;
        }

        if (originIndex < 0) {
            int nearest = findNearestStation(latitude, longitude);

            if (nearest >= 0) {
                originIndex = nearest;
                nextStationIndex = nearest;
                originDetected = true;

                result.station = stations.get(nearest);
                result.event = Event.ORIGIN_DETECTED;
                result.status = "Starting station detected";
                return result;
            }

            result.status = "Finding starting station";
            return result;
        }

        if (!originDetected) {
            originDetected = true;
        }

        if (nextStationIndex < 0
                || nextStationIndex >= stations.size()) {
            result.status = "Route completed";
            return result;
        }

        if (destinationIndex >= 0
                && isBeyondDestination(nextStationIndex)) {
            result.status = "Destination reached";
            return result;
        }

        Station target = stations.get(nextStationIndex);

        double distance = distanceBetween(
                latitude,
                longitude,
                target.getLatitude(),
                target.getLongitude()
        );

        result.station = target;

        result.distanceToEntranceM =
                Math.max(0, distance - STATION_HALF_LENGTH_M);

        if (!insideStation) {

            if (distance <= MAX_STATION_DISTANCE_M) {

                insideStation = true;
                candidateIndex = nextStationIndex;
                candidateStartTime = time;

                currentStation = target;

                if (speedKmh <= STOP_SPEED_KMH) {
                    stopped = true;
                    departureStartTime = 0;
                }

                result.status = "Inside station zone";
                return result;
            }

            result.status = "Approaching " + target.getName();
            return result;
        }

        if (candidateIndex < 0) {
            candidateIndex = nextStationIndex;
        }

        currentStation = stations.get(candidateIndex);

        result.station = currentStation;
        result.distanceToEntranceM = 0;

        if (!stopped) {

            if (speedKmh <= STOP_SPEED_KMH) {

                if (candidateStartTime == 0) {
                    candidateStartTime = time;
                }

                if (time - candidateStartTime >= STOP_CONFIRM_MILLIS) {

                    stopped = true;
                    arrivalTime = time;
                    departureStartTime = 0;

                    result.event = Event.STOP_CONFIRMED;
                    result.arrivalTime = arrivalTime;
                    result.status = "Train stopped at "
                            + currentStation.getName();

                    return result;
                }

                result.status = "Confirming stop";

            } else {

                candidateStartTime = 0;

                if (distance > MAX_STATION_DISTANCE_M) {

                    result.event = Event.PASSAGE;
                    result.status = "Passing "
                            + currentStation.getName();

                    advanceToNextStation();
                    return result;
                }

                result.status = "Passing through station";
            }

        } else {

            if (speedKmh > STOP_SPEED_KMH) {

                if (departureStartTime == 0) {
                    departureStartTime = time;
                }

                if (time - departureStartTime
                        >= DEPARTURE_CONFIRM_MILLIS) {

                    result.event = Event.DEPARTURE_CONFIRMED;
                    result.arrivalTime = arrivalTime;
                    result.status = "Departed "
                            + currentStation.getName();

                    advanceToNextStation();
                    return result;
                }

                result.status = "Confirming departure";

            } else {

                departureStartTime = 0;
                result.status = "Stopped at "
                        + currentStation.getName();
            }
        }

        if (distance > MAX_STATION_DISTANCE_M
                && !stopped) {

            result.event = Event.PASSAGE;
            result.status = "Passing "
                    + currentStation.getName();

            advanceToNextStation();
        }

        return result;
    }

    private int findNearestStation(
            double latitude,
            double longitude
    ) {

        int nearestIndex = -1;
        double nearestDistance = Double.MAX_VALUE;

        for (int i = 0; i < stations.size(); i++) {

            Station station = stations.get(i);

            double distance = distanceBetween(
                    latitude,
                    longitude,
                    station.getLatitude(),
                    station.getLongitude()
            );

            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearestIndex = i;
            }
        }

        if (nearestDistance <= MAX_STATION_DISTANCE_M) {
            return nearestIndex;
        }

        return -1;
    }

    private boolean isBeyondDestination(int index) {

        if (destinationIndex < 0) return false;

        if (originIndex <= destinationIndex) {
            return index > destinationIndex;
        }

        return index < destinationIndex;
    }

    private void advanceToNextStation() {

        int direction = destinationIndex >= 0
                && destinationIndex < originIndex ? -1 : 1;

        nextStationIndex += direction;

        resetStationState();
    }

    private void resetStationState() {

        candidateIndex = -1;
        insideStation = false;
        stopped = false;
        candidateStartTime = 0;
        arrivalTime = 0;
        departureStartTime = 0;
        currentStation = null;
    }

    private double distanceBetween(
            double lat1,
            double lon1,
            double lat2,
            double lon2
    ) {

        float[] result = new float[1];

        Location.distanceBetween(
                lat1, lon1,
                lat2, lon2,
                result
        );

        return result[0];
    }
}
