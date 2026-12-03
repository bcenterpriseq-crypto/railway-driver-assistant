package com.kenyarailways.driverassistant;

import android.content.SharedPreferences;
import java.text.SimpleDateFormat;
import java.util.*;

public class RationTracker {
    private final SharedPreferences p;
    private static final String OPEN = "absence_open";
    RationTracker(SharedPreferences prefs) { p = prefs; }

    public boolean isAway() { return p.getBoolean(OPEN, false); }
    public void depart(String label, long when) {
        if (isAway()) return;
        p.edit().putBoolean(OPEN, true).putLong("absence_start", when)
          .putString("absence_from", label).apply();
    }
    public void returnToEld(long when) {
        if (!isAway()) return;
        long start = p.getLong("absence_start", when);
        String from = p.getString("absence_from", "Unknown");
        String record = from + " → ELD | " + fmt(start) + " to " + fmt(when)
                + " | " + Math.max(0, (when-start)/3600000.0) + " hours";
        String old = p.getString("absence_history", "");
        p.edit().putString("absence_history", record + "\n" + old)
          .putBoolean(OPEN, false).remove("absence_start").remove("absence_from").apply();
    }
    public String report(String month) {
        StringBuilder out = new StringBuilder("RATION / AWAY-FROM-ELD RECORD\nMonth: ")
                .append(month).append("\n");
        String history = p.getString("absence_history", "");
        for (String line : history.split("\\n")) if (line.contains(month)) out.append(line).append('\n');
        if (isAway()) out.append("OPEN ABSENCE: ").append(p.getString("absence_from",""))
                .append(" since ").append(fmt(p.getLong("absence_start",0))).append('\n');
        out.append("\nMeal windows used for reference only:\nBreakfast 06:00–08:00\nLunch 12:00–14:00\nSupper 18:00–20:00\n")
           .append("This is a personal record, not an official entitlement calculation. Verify Memo No.224 and approved rates.");
        return out.toString();
    }
    private String fmt(long t) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date(t));
    }
}
