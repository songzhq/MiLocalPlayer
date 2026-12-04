package com.wubage.tvplayer.ui;

import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import com.hierynomus.mssmb2.SMBApiException;
import com.wubage.tvplayer.App;
import com.wubage.tvplayer.R;
import com.wubage.tvplayer.Settings;
import com.wubage.tvplayer.net.Smb;
import com.wubage.tvplayer.net.SmbShare;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 添加 / 修改 SMB 共享：遥控器可操作的表单，保存前先测试连接。 */
public class SmbEditDialog extends Dialog {
    public interface Listener {
        void onSaved(SmbShare share);
    }

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final SmbShare existing;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private EditText addr, shareName, sub, user, pass, name;
    private TextView status;
    private View btnSave;
    private boolean busy;
    private boolean saved;

    /** existing 为 null 表示新增。 */
    public SmbEditDialog(Context ctx, SmbShare existing, Listener l) {
        super(ctx, R.style.FullDialog);
        this.existing = existing;
        this.listener = l;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.dialog_smb_edit);
        getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        ((TextView) findViewById(R.id.title)).setText(existing == null ? R.string.smb_add_title : R.string.smb_edit_title);
        addr = findViewById(R.id.addr);
        shareName = findViewById(R.id.shareName);
        sub = findViewById(R.id.sub);
        user = findViewById(R.id.user);
        pass = findViewById(R.id.pass);
        name = findViewById(R.id.name);
        status = findViewById(R.id.status);
        btnSave = findViewById(R.id.btnSave);
        if (existing != null) {
            addr.setText(existing.host + (existing.port == 445 ? "" : ":" + existing.port));
            shareName.setText(existing.share);
            sub.setText(existing.subPath == null ? "" : existing.subPath);
            user.setText(existing.user == null ? "" : existing.user);
            pass.setText(existing.pass == null ? "" : existing.pass);
            name.setText(existing.name == null ? "" : existing.name);
        }
        // 地址里若包含共享/目录，自动拆分填入下面的字段
        addr.setOnFocusChangeListener((v, has) -> { if (!has) autofill(); });
        btnSave.setOnClickListener(v -> save());
        findViewById(R.id.btnCancel).setOnClickListener(v -> dismiss());
        setOnDismissListener(d -> { if (!saved && listener != null) listener.onSaved(null); });
        addr.requestFocus();
    }

    @Override public void onBackPressed() { if (!busy) super.onBackPressed(); }

    private void autofill() {
        String[] p = SmbShare.parse(addr.getText().toString());
        if (!p[2].isEmpty() && shareName.getText().toString().trim().isEmpty()) shareName.setText(p[2]);
        if (!p[3].isEmpty() && sub.getText().toString().trim().isEmpty()) sub.setText(p[3]);
    }

    private SmbShare collect() {
        String[] p = SmbShare.parse(addr.getText().toString());
        SmbShare s = new SmbShare();
        s.host = p[0];
        s.port = p[1].isEmpty() ? 445 : parseInt(p[1]);
        String sn = shareName.getText().toString().trim();
        s.share = sn.isEmpty() ? p[2] : sn;
        String sb = sub.getText().toString().trim();
        s.subPath = sb.isEmpty() ? p[3] : sb;
        s.user = user.getText().toString().trim();
        s.pass = pass.getText().toString();
        s.name = name.getText().toString().trim();
        if (existing != null) s.id = existing.id;
        return s;
    }

    private static int parseInt(String v) { try { return Integer.parseInt(v); } catch (Exception e) { return 445; } }

    private void save() {
        if (busy) return;
        final SmbShare s = collect();
        if (s.host.isEmpty() || s.share.isEmpty()) { status.setText(R.string.smb_need_addr); return; }
        if (existing == null) {
            for (SmbShare x : App.settings().smbShares())
                if (x.host.equalsIgnoreCase(s.host) && x.port == s.port && x.share.equals(s.share)) { status.setText(R.string.smb_exists); return; }
        }
        busy = true;
        status.setText(R.string.smb_testing);
        btnSave.setEnabled(false);
        Smb.evict(s.id);
        IO.execute(new Runnable() {
            @Override public void run() {
                String err = null;
                try { Smb.test(s); }
                catch (IOException e) { err = e.getMessage(); }
                catch (SMBApiException e) { err = "服务器返回错误 0x" + Long.toHexString(e.getStatusCode()).toUpperCase(); }
                catch (Exception e) { err = e.getClass().getSimpleName() + ": " + e.getMessage(); }
                final String ferr = err;
                main.post(new Runnable() {
                    @Override public void run() {
                        busy = false;
                        btnSave.setEnabled(true);
                        if (!isShowing()) return;
                        if (ferr != null) {
                            Smb.evict(s.id);
                            status.setText("连接失败：" + ferr);
                            // 出错时回到顶部并聚焦“服务器地址”，避免用户看不到出错的字段
                            ScrollView sc = findViewById(R.id.scroll);
                            if (sc != null) sc.scrollTo(0, 0);
                            addr.requestFocus();
                            return;
                        }
                        if (existing == null) {
                            try { App.settings().addSmbShare(s); }
                            catch (Settings.ShareAlreadyExists e) { status.setText(R.string.smb_exists); return; }
                        } else App.settings().updateSmbShare(s);
                        Smb.evict(s.id);
                        status.setText(R.string.smb_test_ok);
                        saved = true;
                        dismiss();
                        if (listener != null) listener.onSaved(s);
                    }
                });
            }
        });
    }
}
