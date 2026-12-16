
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

    public static class State {

        public int destinationIndex = -1;
        public int originIndex = -1;
        public int nextStationIndex = -1;
        public int direction = 0;

        public boolean originDetected;
        public boolean originDepartureConfirmed;
        public boolean routeCompleted;

        public int originReadings;
        public long originFirstTime;

        public boolean insideStationZone;
        public boolean arrivalConfirmed;
        public boolean passagePending;

        public long lowSpeedStartTime;
        public long arrivalTime;
        public long movingStartTime;
        public long lastSampleTime;

        public int currentStationIndex = -1;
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
        if (stations == null || stations.isEmpty()) {
            throw new IllegalArgumentException(
                    "Station list cannot be empty"
            );
        }

        this.stations = stations;
    }

    public void setDestination(int index) {

        if (index < 0 || index >= stations.size()) {
            destinationIndex = -1;
            resetDetection();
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

    public int getDestinationIndex() {
        return destinationIndex;
    }

    public int getDirection() {
        return direction;
    }

    public State saveState() {

        State state = new State();

        state.destinationIndex = destinationIndex;
        state.originIndex = originIndex;
        state.nextStationIndex = nextStationIndex;
        state.direction = direction;

        state.originDetected = originDetected;
        state.originDepartureConfirmed =
                originDepartureConfirmed;
        state.routeCompleted = routeCompleted;

        state.originReadings = originReadings;
        state.originFirstTime = originFirstTime;

        state.insideStationZone = insideStationZone;
        state.arrivalConfirmed = arrivalConfirmed;
        state.passagePending = passagePending;

        state.lowSpeedStartTime = lowSpeedStartTime;
        state.arrivalTime = arrivalTime;
        state.movingStartTime = movingStartTime;
        state.lastSampleTime = lastSampleTime;

        if (currentStation != null) {
            state.currentStationIndex =
                    stations.indexOf(currentStation);
        }

        return state;
    }

    public boolean restoreState(State state) {

        if (state == null) {
            return false;
        }

        if (state.destinationIndex < 0 ||
                state.destinationIndex >= stations.size()) {
            return false;
        }

        if (state.originIndex < -1 ||
                state.originIndex >= stations.size()) {
            return false;
        }

        if (state.nextStationIndex < -1 ||
                state.nextStationIndex >= stations.size()) {
            return false;
        }

        if (state.currentStationIndex < -1 ||
                state.currentStationIndex >= stations.size()) {
            return false;
        }

        if (state.originDetected && state.originIndex < 0) {
            return false;
        }

        if (state.originDetected &&
                state.direction != 1 &&
                state.direction != -1) {
            return false;
        }

        if (state.originDetected) {

            if (state.destinationIndex == state.originIndex) {
                return false;
            }

            int expectedDirection =
                    state.destinationIndex > state.originIndex
                            ? 1 : -1;

            if (state.direction != expectedDirection) {
                return false;
            }
        }

        if (state.routeCompleted &&
                state.nextStationIndex != -1) {
            return false;
        }

        if (!state.routeCompleted &&
                state.originDepartureConfirmed &&
                state.nextStationIndex < 0) {
            return false;
        }

        if (state.arrivalConfirmed && state.arrivalTime <= 0) {
            return false;
        }

        destinationIndex = state.destinationIndex;
        originIndex = state.originIndex;
        nextStationIndex = state.nextStationIndex;
        direction = state.direction;

        originDetected = state.originDetected;
        originDepartureConfirmed =
                state.originDepartureConfirmed;
        routeCompleted = state.routeCompleted;

        originReadings = Math.max(0, state.originReadings);
        originFirstTime = state.originFirstTime;

        insideStationZone = state.insideStationZone;
        arrivalConfirmed = state.arrivalConfirmed;
        passagePending = state.passagePending;

        lowSpeedStartTime = state.lowSpeedStartTime;
        arrivalTime = state.arrivalTime;
        movingStartTime = state.movingStartTime;
        lastSampleTime = state.lastSampleTime;

        currentStation =
                state.currentStationIndex >= 0
                        ? stations.get(state.currentStationIndex)
                        : null;

        return true;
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
            return result(
                    Event.NONE, null, -1, 0,
                    "Select destination first"
            );
        }

        if (!Double.isFinite(latitude) ||
                !Double.isFinite(longitude) ||
                latitude < -90 || latitude > 90 ||
                longitude < -180 || longitude > 180 ||
                !Float.isFinite(speedKmh) ||
                speedKmh < 0 || speedKmh > 180 ||
                time <= 0) {

            return result(
                    Event.NONE, null, -1, 0,
                    "Invalid GPS reading"
            );
        }

        if (lastSampleTime > 0 &&
                (time <= lastSampleTime ||
                        time - lastSampleTime >
                                MAX_SAMPLE_GAP_MS)) {

            lowSpeedStartTime = 0;
            movingStartTime = 0;
            originReadings = 0;

            if (!arrivalConfirmed) {
                passagePending = false;
                arrivalTime = 0;
            }
        }

        lastSampleTime = time;

        if (routeCompleted) {
            return result(
                    Event.NONE, null, -1, 0,
                    "Route completed"
            );
        }

        if (!originDetected) {
            return detectOrigin(
                    latitude, longitude, speedKmh, time
            );
        }

        if (!originDepartureConfirmed) {
            return detectOriginDeparture(
                    latitude, longitude, speedKmh, time
            );
        }

        if (nextStationIndex < 0 ||
                nextStationIndex >= stations.size()) {

            return result(
                    Event.NONE, null, -1, 0,
                    "Route completed"
            );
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

            return result(
                    Event.NONE, null, -1, 0,
                    "Waiting to detect starting station"
            );
        }

        if (originReadings == 0) {
            originFirstTime = time;
        }

        originReadings++;

        if (originReadings < 3) {
            return result(
                    Event.NONE,
                    stations.get(nearestIndex),
                    nearestIndex,
                    nearestDistance,
                    "Confirming starting station"
            );
        }

        originIndex = nearestIndex;

        direction = destinationIndex > originIndex ? 1 : -1;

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

            if (time - movingStartTime >=
                    DEPARTURE_CONFIRM_MS) {

                originDepartureConfirmed = true;
                nextStationIndex = originIndex + direction;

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

                /*
                 * IMPORTANT:
                 * Do not erase a confirmed arrival time.
                 * It is needed later to calculate waiting time
                 * when departure is confirmed.
                 */
                if (!arrivalConfirmed) {
                    lowSpeedStartTime = 0;
                    arrivalTime = 0;
                    passagePending = true;
                }

                movingStartTime = 0;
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
                    long savedArrivalTime = arrivalTime;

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
                            savedArrivalTime,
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
        return result(
                event, station, index, distance, 0, status
        );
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

        // Protect against floating-point rounding errors.
        a = Math.max(0.0, Math.min(1.0, a));

        double c = 2 * Math.atan2(
                Math.sqrt(a),
                Math.sqrt(1.0 - a)
        );

        return earthRadius * c;
    }
}
