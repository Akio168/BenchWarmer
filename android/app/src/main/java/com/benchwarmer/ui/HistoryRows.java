package com.benchwarmer.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.benchwarmer.R;
import com.benchwarmer.data.HistoryStore;
import com.benchwarmer.data.SessionRecord;
import com.benchwarmer.shots.CameraPosition;
import com.benchwarmer.shots.CourtModel;
import com.benchwarmer.shots.SessionSummary;
import com.benchwarmer.shots.ShotMapStats;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** The parts of the history screens that need Android: where the files are, and one list row per session. */
public final class HistoryRows {

    private HistoryRows() {
    }

    /** The history lives in the app's private folder: no permission needed, removed with the app. */
    public static HistoryStore store(Context context) {
        return new HistoryStore(new File(context.getApplicationContext().getFilesDir(), "history"));
    }

    public static String date(SessionRecord r) {
        return new SimpleDateFormat("EEE d MMM, HH:mm", Locale.US).format(new Date(r.startedAtMillis));
    }

    public static List<ShotMapStats.Spot> spots(SessionRecord r) {
        List<ShotMapStats.Spot> out = new ArrayList<>();
        for (SessionRecord.Spot s : r.spots) out.add(new ShotMapStats.Spot(s.x, s.y, s.made));
        return out;
    }

    /** "14 min", or seconds for a very short session (not "14:00", which reads as a time of day). */
    public static String length(SessionRecord r) {
        return r.durationSec < 60 ? Math.round(r.durationSec) + " s" : Math.round(r.durationSec / 60) + " min";
    }

    /** A row for {@code r}; the caller adds it to {@code parent} and sets the click listeners. */
    public static View row(LayoutInflater inflater, ViewGroup parent, SessionRecord r) {
        View row = inflater.inflate(R.layout.row_session, parent, false);
        ((ShotMapView) row.findViewById(R.id.rowMap)).setData(new CourtModel(CourtModel.Type.fromName(r.court)), spots(r));
        ((TextView) row.findViewById(R.id.rowDate)).setText(date(r));
        ((TextView) row.findViewById(R.id.rowScore)).setText(SessionSummary.headline(r.makes, r.attempts));
        String detail = CameraPosition.fromTag(r.camera).label() + " · " + length(r);
        if (r.spots.isEmpty()) detail += " · no positions";
        ((TextView) row.findViewById(R.id.rowDetail)).setText(detail);
        return row;
    }
}
