package vn.rotate.landscapeflip;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

public final class CollapseActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            startForegroundService(new Intent(this, ForceRotationService.class).setAction("flip"));
        } catch (RuntimeException error) {
            Toast.makeText(this, "Không chạy được dịch vụ ép xoay: " + error.getClass().getSimpleName(), Toast.LENGTH_LONG).show();
        }
        finish();
    }
}
