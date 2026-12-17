package com.crux.launcher;

import android.app.Activity;
import android.os.Bundle;

/** Dummy invisible activity used as a task ID bracket for {@link MapWin#mark}. */
public class MapMark extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        finish();
    }
}
