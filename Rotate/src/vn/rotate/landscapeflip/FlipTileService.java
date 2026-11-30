package vn.rotate.landscapeflip;

import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

public final class FlipTileService extends TileService {
    @Override public void onStartListening() {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setState(Settings.canDrawOverlays(this) ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel("Đảo chiều ngang");
        tile.updateTile();
    }

    @Override public void onClick() {
        if (isLocked()) unlockAndRun(this::flip);
        else flip();
    }

    private void flip() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Mở ứng dụng và cấp quyền hiển thị trên ứng dụng khác", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Intent collapse = new Intent(this, CollapseActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(android.app.PendingIntent.getActivity(this, 0, collapse,
                        android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT));
            } else startActivityAndCollapse(collapse);
        } catch (RuntimeException error) {
            Toast.makeText(this, "Không chạy được dịch vụ ép xoay: " + error.getClass().getSimpleName(), Toast.LENGTH_LONG).show();
        }
    }
}
