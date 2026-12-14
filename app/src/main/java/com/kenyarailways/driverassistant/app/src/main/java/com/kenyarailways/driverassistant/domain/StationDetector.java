
package com.kenyarailways.driverassistant.domain;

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
        public final Event event;
        public final int stationIndex;
        public final Station station;
        public final double distanceToEntranceM;
        public final long arrivalTime;
        public final String status;

        public Result(
                Event event,
                int stationIndex,
                Station station,
                double distanceToEntranceM,
                long arrivalTime,
                String status
        ) {
            this.event = event;
            this.stationIndex = stationIndex;
            this.station = station;
            this.distanceToEntranceM = distanceToEntranceM;
            this.arrivalTime = arrivalTime;
            this.status = status;
        }
    }

    private static final double ORIGIN_RADIUS_M = 500.0;
    private static final double STATION_RADIUS_M = 100.0;
    private static final double DEPARTURE_DISTANCE_M = 150.0;

    private static final float ARRIVAL_SPEED_KMH = 3.0f;
    private static final float MOVING_SPEED_KMH = 3.0f;
    private static final float ORIGIN_SPEED_KMH = 8.0f;

    private static final long ARRIVAL_CONFIRM_MS = 30_000L;
    private static final long DEPARTURE_CONFIRM_MS = 10_000L;
    private static final long MAX_SAMPLE_GAP_MS = 10_000L;

    private final List<Station> stations;

    private int destinationIndex = -1;
    private int originIndex = -1;
    private int nextStationIndex = -1;
    private int direction = 0;

    private boolean originDetected = false;
    private boolean originDepartureConfirmed = false;
    private boolean routeCompleted = false;

    private int originReadings = 0;
    private long originFirstTime = 0;

    private boolean insideStationZone = false;
    private boolean arrivalConfirmed = false;
    private boolean passagePending = false;

    private long lowSpeedStartTime = 0;
    private long arrivalTime = 0;
    private long movingStartTime = 0;

    private long lastSampleTime = 0;

    private Station currentStation;

    public StationDetector(List<Station> stations) {
        this.stations = stations;
    }

    public void setDestination(int index) {

        if (index < 0 || index >= stations.size()) {
            destinationIndex = -1;
            return;
        }

        destinationIndex = index;

        resetDetection();
    }

    public int getNextStationIndex() {
        return nextStationIndex;
    }

    public boolean isRouteCompleted() {
        return routeCompleted;
    }

    public int getOriginIndex() {
        return originIndex;
    }

    public void resetDetection() {

        originIndex = -1;
        nextStationIndex = -1;
        direction = 0;

        originDetected = false;
        originDepartureConfirmed = false;
        routeCompleted = false;

        originReadings = 0;
        originFirstTime = 0;

        resetStationState();

        lastSampleTime = 0;
    }

    private void resetStationState() {

        insideStationZone = false;
        arrivalConfirmed = false;
        passagePending = false;

        lowSpeedStartTime = 0;
        arrivalTime = 0;
        movingStartTime = 0;

        currentStation = null;
    }

    public Result process(
            double latitude,
            double longitude,
            float speedKmh,
            long time
    ) {

        if (destinationIndex < 0) {
            return result(Event.NONE, null, -1, 0,
                    "Select destination first");
        }

        if (speedKmh < 0 || speedKmh > 180) {
            return result(Event.NONE, null, -1, 0,
                    "Invalid GPS speed");
        }

        if (lastSampleTime > 0 &&
                time - lastSampleTime > MAX_SAMPLE_GAP_MS) {

            lowSpeedStartTime = 0;
            movingStartTime = 0;
            originReadings = 0;

            if (!arrivalConfirmed) {
                passagePending = false;
            }
        }

        lastSampleTime = time;

        if (routeCompleted) {
            return result(Event.NONE, null, -1, 0,
                    "Route completed");
        }

        if (!originDetected) {
            return detectOrigin(latitude, longitude,
                    speedKmh, time);
        }

        if (!originDepartureConfirmed) {
            return detectOriginDeparture(
                    latitude, longitude, speedKmh, time
            );
        }

        if (nextStationIndex < 0 ||
                nextStationIndex >= stations.size()) {

            return result(Event.NONE, null, -1, 0,
                    "Route completed");
        }

        return detectNextStation(
                latitude, longitude, speedKmh, time
        );
    }

    private Result detectOrigin(
            double latitude,
            double longitude,
            float speed,
            long time
    ) {

        int nearestIndex = -1;
        double nearestDistance = Double.MAX_VALUE;

        for (int i = 0; i < stations.size(); i++) {

            if (i == destinationIndex) {
                continue;
            }

            double distance = distanceMeters(
                    latitude,
                    longitude,
                    stations.get(i).lat,
                    stations.get(i).lon
            );

            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearestIndex = i;
            }
        }

        if (nearestIndex < 0 ||
                nearestDistance > ORIGIN_RADIUS_M ||
                speed > ORIGIN_SPEED_KMH) {

            originReadings = 0;
            originFirstTime = 0;

            return result(Event.NONE, null, -1, 0,
                    "Waiting to detect starting station");
        }

        if (originReadings == 0) {
            originFirstTime = time;
        }

        originReadings++;

        if (originReadings < 3) {
            return result(Event.NONE,
                    stations.get(nearestIndex),
                    nearestIndex,
                    nearestDistance,
                    "Confirming starting station");
        }

        originIndex = nearestIndex;

        if (destinationIndex > originIndex) {
            direction = 1;
        } else {
            direction = -1;
        }

        originDetected = true;

        nextStationIndex = originIndex;

        return result(
                Event.ORIGIN_DETECTED,
                stations.get(originIndex),
                originIndex,
                nearestDistance,
                "Starting station detected"
        );
    }

    private Result detectOriginDeparture(
            double latitude,
            double longitude,
            float speed,
            long time
    ) {

        Station origin = stations.get(originIndex);

        double distance = distanceMeters(
                latitude,
                longitude,
                origin.lat,
                origin.lon
        );

        if (distance >= DEPARTURE_DISTANCE_M &&
                speed > MOVING_SPEED_KMH) {

            if (movingStartTime == 0) {
                movingStartTime = time;
            }

            if (time - movingStartTime >= DEPARTURE_CONFIRM_MS) {

                originDepartureConfirmed = true;

                nextStationIndex =
                        originIndex + direction;

                if (nextStationIndex == destinationIndex) {
                    // The destination is still monitored normally.
                }

                resetStationState();

                return result(
                        Event.DEPARTURE_CONFIRMED,
                        origin,
                        originIndex,
                        distance,
                        originFirstTime,
                        "Departure confirmed from starting station"
                );
            }

            return result(
                    Event.NONE,
                    origin,
                    originIndex,
                    distance,
                    originFirstTime,
                    "Confirming departure from starting station"
            );
        }

        movingStartTime = 0;

        return result(
                Event.NONE,
                origin,
                originIndex,
                distance,
                originFirstTime,
                "Waiting for train to move 150 metres from origin"
        );
    }

    private Result detectNextStation(
            double latitude,
            double longitude,
            float speed,
            long time
    ) {

        Station station = stations.get(nextStationIndex);

        double distance = distanceMeters(
                latitude,
                longitude,
                station.lat,
                station.lon
        );

        if (distance <= STATION_RADIUS_M) {

            insideStationZone = true;
            currentStation = station;

            if (speed <= ARRIVAL_SPEED_KMH) {

                if (lowSpeedStartTime == 0) {
                    lowSpeedStartTime = time;
                    arrivalTime = time;
                }

                movingStartTime = 0;

                if (!arrivalConfirmed &&
                        time - lowSpeedStartTime >=
                                ARRIVAL_CONFIRM_MS) {

                    arrivalConfirmed = true;

                    if (nextStationIndex == destinationIndex) {
                        routeCompleted = true;
                        nextStationIndex = -1;

                        return result(
                                Event.STOP_CONFIRMED,
                                station,
                                destinationIndex,
                                distance,
                                arrivalTime,
                                "Final destination arrival confirmed"
                        );
                    }

                    return result(
                            Event.STOP_CONFIRMED,
                            station,
                            nextStationIndex,
                            distance,
                            arrivalTime,
                            "Station arrival confirmed"
                    );
                }

                return result(
                        Event.NONE,
                        station,
                        nextStationIndex,
                        distance,
                        arrivalTime,
                        arrivalConfirmed
                                ? "Stopped at station"
                                : "Confirming station stop"
                );

            } else {

                lowSpeedStartTime = 0;
                arrivalTime = 0;

                if (!arrivalConfirmed) {
                    passagePending = true;
                }
            }
        }

        if (insideStationZone &&
                distance > DEPARTURE_DISTANCE_M &&
                speed > MOVING_SPEED_KMH) {

            if (movingStartTime == 0) {
                movingStartTime = time;
            }

            if (time - movingStartTime >=
                    DEPARTURE_CONFIRM_MS) {

                if (arrivalConfirmed) {

                    int departedIndex = nextStationIndex;

                    nextStationIndex += direction;

                    resetStationState();

                    if (nextStationIndex < 0 ||
                            nextStationIndex >= stations.size()) {

                        routeCompleted = true;
                        nextStationIndex = -1;
                    }

                    return result(
                            Event.DEPARTURE_CONFIRMED,
                            station,
                            departedIndex,
                            distance,
                            arrivalTime,
                            "Departure confirmed"
                    );

                } else {

                    int passedIndex = nextStationIndex;

                    nextStationIndex += direction;

                    resetStationState();

                    if (nextStationIndex < 0 ||
                            nextStationIndex >= stations.size()) {

                        routeCompleted = true;
                        nextStationIndex = -1;
                    }

                    return result(
                            Event.PASSAGE,
                            station,
                            passedIndex,
                            distance,
                            0,
                            "Station passed without stopping"
                    );
                }
            }

            return result(
                    Event.NONE,
                    station,
                    nextStationIndex,
                    distance,
                    arrivalTime,
                    "Confirming movement away from station"
            );
        }

        if (distance > DEPARTURE_DISTANCE_M &&
                !insideStationZone) {

            movingStartTime = 0;
        }

        return result(
                Event.NONE,
                station,
                nextStationIndex,
                distance,
                arrivalTime,
                "Monitoring next station"
        );
    }

    private Result result(
            Event event,
            Station station,
            int index,
            double distance,
            String status
    ) {
        return result(event, station, index, distance, 0, status);
    }

    private Result result(
            Event event,
            Station station,
            int index,
            double distance,
            long eventTime,
            String status
    ) {
        return new Result(
                event,
                index,
                station,
                distance,
                eventTime,
                status
        );
    }

    private double distanceMeters(
            double lat1,
            double lon1,
            double lat2,
            double lon2
    ) {

        final double earthRadius = 6371000.0;

        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);

        double a =
                Math.sin(dLat / 2) * Math.sin(dLat / 2) +
                Math.cos(Math.toRadians(lat1)) *
                Math.cos(Math.toRadians(lat2)) *
                Math.sin(dLon / 2) * Math.sin(dLon / 2);

        double c = 2 * Math.atan2(
                Math.sqrt(a),
                Math.sqrt(1 - a)
        );

        return earthRadius * c;
    }
}
