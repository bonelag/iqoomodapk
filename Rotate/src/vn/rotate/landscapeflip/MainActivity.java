package vn.rotate.landscapeflip;

import android.app.Activity;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public final class MainActivity extends Activity {
    private TextView status;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        int padding = (int) (24 * getResources().getDisplayMetrics().density);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.rgb(242, 246, 252));
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(padding, padding * 3, padding, padding * 2);
        scroll.addView(layout);
        setContentView(scroll);
        text(layout, "Đảo chiều ngang", 30);
        text(layout, "Một chạm đổi ngang trái ↔ ngang phải", 18);
        status = text(layout, "", 16);
        button(layout, "1. Cấp quyền hiển thị trên ứng dụng khác", view -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (RuntimeException error) {
                Toast.makeText(this, "Mở Cài đặt > Ứng dụng > Quyền truy cập đặc biệt > Hiển thị trên ứng dụng khác", Toast.LENGTH_LONG).show();
            }
        });
        button(layout, "2. Thêm nút vào Control Center", view -> addTile());
        text(layout, "Cách dùng\nMở ứng dụng hoặc video ở chế độ ngang, kéo Control Center xuống rồi bấm Đảo chiều ngang. Màn hình dọc sẽ không bị đổi hướng.", 17);
        text(layout, "Ép hướng bằng cửa sổ điều khiển, không thay đổi nút khóa xoay hay tự động xoay của hệ thống. Bấm lại để đảo ngược. Rời ứng dụng hiện tại hoặc tắt màn hình sẽ bỏ ép xoay khi đã cấp quyền truy cập sử dụng.", 16);
        button(layout, "Cấp quyền truy cập sử dụng", view -> {
            try { startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); }
            catch (RuntimeException error) { Toast.makeText(this, "Mở quyền Truy cập sử dụng trong Cài đặt", Toast.LENGTH_LONG).show(); }
        });
        button(layout, "Dừng ép xoay", view -> stopService(new Intent(this, ForceRotationService.class)));
        text(layout, "Android 8 trở lên. Quyền hiển thị trên ứng dụng khác dùng cho cửa sổ 1 pixel không chặn thao tác. Quyền truy cập sử dụng chỉ dùng phát hiện lúc chuyển ứng dụng. Không thu thập hoặc gửi dữ liệu mạng.", 15);
    }

    @Override public void onResume() {
        super.onResume();
        status.setText(Settings.canDrawOverlays(this) ? "Quyền hiển thị: Đã cấp" : "Quyền hiển thị: Chưa cấp");
    }

    private void addTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                getSystemService(StatusBarManager.class).requestAddTileService(
                        new ComponentName(this, FlipTileService.class), "Đảo chiều ngang",
                        Icon.createWithResource(this, getResources().getIdentifier("ic_rotate", "drawable", getPackageName())),
                        getMainExecutor(), result -> Toast.makeText(this,
                                "Nếu chưa thấy nút, mở Chỉnh sửa nút trong Control Center để thêm.", Toast.LENGTH_LONG).show());
                return;
            } catch (RuntimeException ignored) {
                // Some OEM control centers do not implement the standard tile request.
            }
        }
        Toast.makeText(this, "Mở Control Center > Chỉnh sửa nút > kéo Đảo chiều ngang vào", Toast.LENGTH_LONG).show();
    }

    private TextView text(LinearLayout parent, String value, int size) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(Color.rgb(27, 43, 66));
        text.setPadding(0, 16, 0, 20);
        parent.addView(text);
        return text;
    }

    private void button(LinearLayout parent, String title, View.OnClickListener action) {
        Button button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setOnClickListener(action);
        parent.addView(button, new LinearLayout.LayoutParams(-1, -2));
    }
}
