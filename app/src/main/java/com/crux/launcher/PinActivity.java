package com.crux.launcher;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;

/**
 * 2.56 (#155), Android 8+: recibe «Agregar a la pantalla de inicio» de otras apps cuando StradaOS es la pantalla de inicio y
 * se lo pasa a {@link Main}, que pregunta antes de agregarlo. No se ve nunca. Va aparte (y en su propia tarea) porque
 * Android abre esta pantalla borrando la tarea donde esté: si fuera Main, el inicio se volvería a crear desde cero.
 */
public class PinActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 26) {
            Main.pinAsk = getIntent();
            startActivity(new Intent(this, Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
        finish();
    }
}
