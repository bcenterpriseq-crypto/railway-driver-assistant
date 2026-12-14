
package com.kenyarailways.driverassistant;

import android.app.Activity;
import android.app.AlertDialog;
import android.database.Cursor;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class JourneyHistoryActivity extends Activity {

    private JourneyDatabaseHelper database;
    private LinearLayout journeyList;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        database = new JourneyDatabaseHelper(this);

        buildScreen();
        loadJourneys();
    }

    private void buildScreen() {

        ScrollView scroll = new ScrollView(this);

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setPadding(20, 20, 20, 20);
        main.setBackgroundColor(Color.rgb(245, 247, 250));

        TextView title = new TextView(this);
        title.setText("JOURNEY HISTORY");
        title.setTextSize(24);
        title.setTextColor(Color.BLACK);
        title.setGravity(Gravity.CENTER);
        title.setPadding(10, 20, 10, 25);
        title.setTypeface(null, 1);

        main.addView(title);

        TextView description = new TextView(this);
        description.setText("Journeys recorded on this phone");
        description.setTextSize(15);
        description.setTextColor(Color.DKGRAY);

        main.addView(description);

        journeyList = new LinearLayout(this);
        journeyList.setOrientation(LinearLayout.VERTICAL);
        journeyList.setPadding(0, 15, 0, 15);

        main.addView(journeyList);

        scroll.addView(main);
        setContentView(scroll);
    }

    private void loadJourneys() {

        journeyList.removeAllViews();

        Cursor cursor = database.getJourneyHistory();

        int count = 0;

        try {

            while (cursor.moveToNext()) {

                count++;

                long id = cursor.getLong(0);

                String train = cursor.getString(1);
                String so = cursor.getString(2);
                String locomotive = cursor.getString(3);
                String origin = cursor.getString(4);
                String destination = cursor.getString(5);

                long startTime = cursor.getLong(6);
                long endTime = cursor.getLong(7);

                String status = cursor.getString(8);

                addJourneyCard(
                        id,
                        train,
                        so,
                        locomotive,
                        origin,
                        destination,
                        startTime,
                        endTime,
                        status
                );
            }

        } finally {
            cursor.close();
        }

        if (count == 0) {

            TextView empty = new TextView(this);

            empty.setText(
                    "No journeys recorded yet.\n\n" +
                    "Start GPS tracking and allow the app " +
                    "to detect your starting station."
            );

            empty.setTextSize(17);
            empty.setTextColor(Color.DKGRAY);
            empty.setPadding(15, 30, 15, 30);

            journeyList.addView(empty);
        }
    }

    private void addJourneyCard(
            long id,
            String train,
            String so,
            String locomotive,
            String origin,
            String destination,
            long startTime,
            long endTime,
            String status) {

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(18, 18, 18, 18);
        card.setBackgroundColor(Color.WHITE);

        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                );

        params.setMargins(0, 10, 0, 10);
        card.setLayoutParams(params);

        TextView route = makeText(
                origin + " → " + destination,
                20
        );
        route.setTypeface(null, 1);

        TextView details = makeText(
                "Train: " + safe(train) +
                "\nSO: " + safe(so) +
                "\nLocomotive: " + safe(locomotive),
                15
        );

        TextView dates = makeText(
                "Started: " + formatTime(startTime) +
                "\nEnded: " +
                (endTime > 0
                        ? formatTime(endTime)
                        : "Not completed"),
                14
        );

        TextView statusText = makeText(
                "Status: " + safe(status),
                15
        );

        card.addView(route);
        card.addView(details);
        card.addView(dates);
        card.addView(statusText);

        card.setOnClickListener(v ->
                showJourneyDetails(id, origin, destination)
        );

        journeyList.addView(card);
    }

    private void showJourneyDetails(
            long journeyId,
            String origin,
            String destination) {

        StringBuilder details = new StringBuilder();

        details.append("Route: ")
                .append(origin)
                .append(" → ")
                .append(destination)
                .append("\n\n");

        Cursor cursor =
                database.getStationEvents(journeyId);

        int count = 0;

        try {

            while (cursor.moveToNext()) {

                count++;

                String eventType = cursor.getString(1);
                String station = cursor.getString(2);
                String code = cursor.getString(3);

                long eventTime = cursor.getLong(4);
                long departureTime = cursor.getLong(5);
                long waitingMillis = cursor.getLong(6);

                String reason = cursor.getString(7);

                details.append(eventType)
                        .append("\n")
                        .append(station)
                        .append(" (")
                        .append(code)
                        .append(")")
                        .append("\n")
                        .append("Time: ")
                        .append(formatTime(eventTime))
                        .append("\n");

                if (departureTime > 0) {

                    details.append("Departure: ")
                            .append(formatTime(departureTime))
                            .append("\n");

                    details.append("Waiting: ")
                            .append(formatDuration(waitingMillis))
                            .append("\n");
                }

                if (reason != null && !reason.isEmpty()) {

                    details.append("Stop reason: ")
                            .append(reason)
                            .append("\n");
                }

                details.append("\n");
            }

        } finally {
            cursor.close();
        }

        if (count == 0) {
            details.append("No station events recorded.");
        }

        ScrollView scroll = new ScrollView(this);

        TextView content = new TextView(this);
        content.setText(details.toString());
        content.setTextSize(15);
        content.setTextColor(Color.BLACK);
        content.setPadding(15, 15, 15, 15);

        scroll.addView(content);

        new AlertDialog.Builder(this)
                .setTitle("Journey details")
                .setView(scroll)
                .setPositiveButton("Close", null)
                .show();
    }

    private TextView makeText(String value, int size) {

        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(Color.BLACK);
        text.setPadding(5, 8, 5, 8);

        return text;
    }

    private String safe(String value) {
        return value == null || value.trim().isEmpty()
                ? "Not entered"
                : value;
    }

    private String formatTime(long time) {

        if (time <= 0) return "--";

        return new SimpleDateFormat(
                "dd/MM/yyyy HH:mm:ss",
                Locale.getDefault()
        ).format(new Date(time));
    }

    private String formatDuration(long millis) {

        long seconds = millis / 1000;

        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;

        return hours + " hours " + minutes + " minutes";
    }
}
