package com.wubage.tvplayer.ui;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.TextView;


import com.wubage.tvplayer.App;
import com.wubage.tvplayer.R;
import com.wubage.tvplayer.media.MediaInfoLoader;
import com.wubage.tvplayer.media.Scanner;
import com.wubage.tvplayer.media.VideoItem;
import com.wubage.tvplayer.net.Smb;
import com.wubage.tvplayer.net.SmbShare;
import com.wubage.tvplayer.sub.SubSearcher;
import com.wubage.tvplayer.util.Ui;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 首页：存储设备 / 网络共享 → 文件夹 → 视频网格，右侧信息面板。 */
public class MainActivity extends Activity {
    private static final int REQ_PERM = 1;
    private static final int REQ_TREE = 2;
    private static final String ALL_NAME = "全部影片";
    private static final long EXIT_WINDOW_MS = 4000;

    private GridView grid;
    private CardAdapter adapter;
    private TextView path, emptyHint, infoTitle, infoMeta, infoSeries, infoPath, infoBadge, btnPlay, btnSubSearch, btnView;
    private ImageView infoThumb, infoFolderIcon;
    private VideoItem current;
    private VideoItem focused;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private CancellationSignal scanCancel;
    private int navSeq;
    private int viewMode = CardAdapter.MODE_BIG;
    private long lastBackMs;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        grid = findViewById(R.id.grid);
        path = findViewById(R.id.path);
        emptyHint = findViewById(R.id.emptyHint);
        infoTitle = findViewById(R.id.infoTitle);
        infoMeta = findViewById(R.id.infoMeta);
        infoSeries = findViewById(R.id.infoSeries);
        infoPath = findViewById(R.id.infoPath);
        infoBadge = findViewById(R.id.infoBadge);
        infoThumb = findViewById(R.id.infoThumb);
        infoFolderIcon = findViewById(R.id.infoFolderIcon);
        btnPlay = findViewById(R.id.btnPlay);
        btnSubSearch = findViewById(R.id.btnSubSearch);
        btnView = findViewById(R.id.btnView);

        adapter = new CardAdapter(this);
        viewMode = App.settings().viewMode();
        adapter.setMode(viewMode);
        applyGrid(viewMode);
        updateViewLabel();
        grid.setAdapter(adapter);
        grid.setChoiceMode(GridView.CHOICE_MODE_NONE);
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) { open(adapter.getItem(pos)); }
        });
        grid.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { showInfo(adapter.getItem(pos)); }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        // 长按 OK：删除网络共享
        grid.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) {
                VideoItem it = adapter.getItem(pos);
                if (it != null && it.isSmb() && it.isRoot) { confirmDeleteShare(it); return true; }
                return false;
            }
        });
        findViewById(R.id.btnSettings).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(MainActivity.this, SettingsActivity.class)); }
        });
        findViewById(R.id.btnRoots).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { navigate(null); }
        });
        btnView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setViewMode((viewMode + 1) % 3); }
        });
        btnPlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (focused != null && !focused.isDir) open(focused); }
        });
        btnSubSearch.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (focused != null && !focused.isDir) searchSubtitlesFor(focused); }
        });

        if (!hasPermission()) requestPermissions(perms(), REQ_PERM);
        else navigate(null);
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    /** 支持从文件管理器 "打开方式" 进入。 */
    private void handleIntent(Intent intent) {
        if (intent == null) return;
        Uri u = intent.getData();
        if (u != null && Intent.ACTION_VIEW.equals(intent.getAction())) {
            intent.setData(null);
            openVideo(new VideoItem(u, u.getLastPathSegment() == null ? "视频" : Uri.decode(u.getLastPathSegment()), 0, 0, false, null, null, null, false), 0);
        }
    }

    private String[] perms() {
        return Build.VERSION.SDK_INT >= 33
                ? new String[] { Manifest.permission.READ_MEDIA_VIDEO }
                : new String[] { Manifest.permission.READ_EXTERNAL_STORAGE };
    }

    private boolean hasPermission() {
        if (Build.VERSION.SDK_INT < 23) return true;
        for (String p : perms()) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        navigate(null);
    }

    // ---------------------------------------------------------------- 浏览

    /** 根目录列表（同步，均为本地信息）。 */
    private List<VideoItem> rootItems() {
        List<VideoItem> list = new ArrayList<>();
        // “全部影片”虚拟项：聚合扫描所有存储
        list.add(new VideoItem(new java.io.File("/__all__"), ALL_NAME, 0, 0, true, null, null, null, false) {
            @Override public String toString() { return name; }
        });
        List<VideoItem> roots = Scanner.roots(this);
        list.addAll(roots);
        list.add(VideoItem.addShareCard());
        return list;
    }

    private void navigate(VideoItem dir) {
        android.util.Log.d("Nav", "navigate -> " + (dir == null ? "home" : dir.name + " [" + dir.smbPath + "] root=" + dir.isRoot + " share=" + dir.shareId));
        if (scanCancel != null) scanCancel.cancel();
        final int seq = ++navSeq;
        current = dir;
        focused = null;
        // 加载期间放一个占位卡片：空网格不可获焦，焦点会跳到顶部按钮
        adapter.setItems(placeholderItems(getString(R.string.loading_dir)));
        focusGrid();
        infoThumb.setImageBitmap(null);
        infoBadge.setText("");
        infoSeries.setText("");
        btnPlay.setVisibility(View.GONE);
        btnSubSearch.setVisibility(View.GONE);
        if (dir == null) {
            path.setText("首页");
            List<VideoItem> list = rootItems();
            adapter.setItems(list);
            emptyHint.setVisibility(View.GONE);
            grid.setSelection(0);
            focusGrid();
            showInfo(list.get(0));
            return;
        }
        emptyHint.setVisibility(View.GONE);
        final String title = dir.isSmb() && dir.isRoot ? dir.name : dir.name;
        if (ALL_NAME.equals(dir.name)) {
            path.setText(ALL_NAME + " · 正在扫描…");
            final CancellationSignal cs = new CancellationSignal();
            scanCancel = cs;
            io.execute(new Runnable() {
                @Override public void run() {
                    final List<VideoItem> all = new ArrayList<>();
                    for (VideoItem r : Scanner.roots(MainActivity.this)) {
                        if (cs.isCanceled()) return;
                        if (r.isSmb()) {
                            try { all.addAll(Scanner.scanDeep(MainActivity.this, r, 3, 1500, cs)); }
                            catch (RuntimeException e) { android.util.Log.w("Main", "scan smb " + r.name, e); }
                        } else all.addAll(Scanner.scanDeep(MainActivity.this, r, 6, 3000, cs));
                    }
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (cs.isCanceled() || seq != navSeq) return;
                            adapter.setItems(all);
                            path.setText(ALL_NAME + " · 共 " + all.size() + " 部");
                            if (all.isEmpty()) { adapter.setItems(placeholderItems("没有找到视频文件")); focusGrid(); }
                            else { grid.setSelection(0); showInfo(all.get(0)); focusGrid(); }
                        }
                    });
                }
            });
            return;
        }
        path.setText(title + " · " + getString(R.string.loading_dir));
        io.execute(new Runnable() {
            @Override public void run() {
                List<VideoItem> list = new ArrayList<>();
                String error = null;
                try { list = Scanner.list(MainActivity.this, dir); }
                catch (RuntimeException e) { error = e.getMessage() == null ? "读取目录失败" : e.getMessage(); }
                final List<VideoItem> flist = list;
                final String ferr = error;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (seq != navSeq) return;
                        if (ferr != null && dir.isSmb()) {
                            adapter.setItems(placeholderItems(getString(R.string.smb_read_fail_short)));
                            path.setText(title);
                            focusGrid();
                            showSmbError(dir, ferr);
                            return;
                        }
                        adapter.setItems(flist);
                        path.setText(title + (flist.isEmpty() ? "" : "  ·  " + flist.size() + "  项") + prefixHint());
                        if (flist.isEmpty()) { adapter.setItems(placeholderItems("此文件夹中没有视频")); focusGrid(); }
                        else { grid.setSelection(0); showInfo(flist.get(0)); focusGrid(); }
                    }
                });
            }
        });
    }

    private static List<VideoItem> placeholderItems(String text) {
        List<VideoItem> l = new ArrayList<VideoItem>();
        l.add(VideoItem.placeholder(text));
        return l;
    }

    /** 卡片名称去掉了公共前缀时，在路径栏把前缀显示出来（完整名称仍可在右侧信息面板看到）。 */
    private String prefixHint() {
        String p = adapter.getPrefix();
        return p == null ? "" : "  ·  名称前缀：" + p;
    }

    /** 网格内容变化后要等布局完成才能获焦，否则焦点会落到顶部按钮。 */
    private void focusGrid() {
        grid.post(new Runnable() { @Override public void run() { grid.requestFocus(); } });
    }

    private void open(VideoItem it) {
        if (it == null || it.kind == VideoItem.KIND_PLACEHOLDER) return;
        if (it.kind == VideoItem.KIND_ADD_SHARE) { showAddShare(null); return; }
        if (it.isDir) navigate(it);
        else openVideo(it, 0);
    }

    private void openVideo(VideoItem it, long extra) {
        Intent i = new Intent(this, PlayerActivity.class);
        i.putExtra(PlayerActivity.EXTRA_ITEM, it);
        startActivity(i);
    }

    // ---------------------------------------------------------------- 网络共享管理

    private void showAddShare(SmbShare edit) {
        SmbEditDialog dlg = new SmbEditDialog(this, edit, new SmbEditDialog.Listener() {
            @Override public void onSaved(SmbShare share) {
                // 关闭对话框后回到首页，重新列出共享
                navigate(null);
            }
        });
        dlg.show();
    }

    private void confirmDeleteShare(final VideoItem it) {
        new AlertDialog.Builder(this, R.style.DarkDialog)
                .setMessage(getString(R.string.smb_delete_confirm, it.name))
                .setPositiveButton(R.string.btn_delete, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        App.settings().removeSmbShare(it.shareId);
                        if (current != null && current.isSmb() && current.shareId == it.shareId) navigate(null);
                        else navigate(null);
                        Ui.toast(MainActivity.this, "已删除网络共享");
                    }
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void showSmbError(final VideoItem dir, String error) {
        final SmbShare sh = App.settings().smbShare(dir.shareId);
        String msg = error;
        if (sh == null) msg = "共享配置已不存在";
        AlertDialog d = new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle(R.string.smb_connect_fail)
                .setMessage(dir.name + "\n\n" + msg)
                .setPositiveButton(R.string.smb_reconfigure, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        SmbShare s = App.settings().smbShare(dir.shareId);
                        if (s != null) showAddShare(s); else navigate(null);
                    }
                })
                .setNegativeButton(R.string.btn_cancel, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) { navigate(null); }
                })
                .show();
        d.getButton(DialogInterface.BUTTON_POSITIVE).setTextColor(0xFFFF6900);
        d.getButton(DialogInterface.BUTTON_NEGATIVE).setTextColor(0xFFB8B8B8);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_TREE && res == Activity.RESULT_OK && data != null && data.getData() != null) {
            Uri tree = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                App.settings().addSafDir(tree.toString());
            } catch (Exception e) { Ui.toast(this, "授权失败：" + e.getMessage()); }
            navigate(null);
        }
    }

    // ---------------------------------------------------------------- 右侧信息面板

    private String locationOf(VideoItem it) {
        if (it.isSmb()) return "//" + it.uri.getHost() + "/" + (it.smbPath == null || it.smbPath.isEmpty() ? "" : it.smbPath);
        return it.file != null ? it.file.getAbsolutePath() : it.uri.toString();
    }

    private void showInfo(final VideoItem it) {
        focused = it;
        if (it.kind == VideoItem.KIND_PLACEHOLDER) {
            infoTitle.setText(it.name);
            infoPath.setText("");
            infoMeta.setText(it.hint);
            infoFolderIcon.setVisibility(View.VISIBLE);
            infoThumb.setVisibility(View.INVISIBLE);
            infoThumb.setImageBitmap(null);
            return;
        }
        boolean addCard = it.kind == VideoItem.KIND_ADD_SHARE;
        infoTitle.setText(it.isDir ? it.name : CardAdapter.cardTitle(it));
        infoPath.setText(addCard || ALL_NAME.equals(it.name) ? "" : locationOf(it));
        infoFolderIcon.setVisibility(it.isDir ? View.VISIBLE : View.GONE);
        infoThumb.setVisibility(it.isDir ? View.INVISIBLE : View.VISIBLE);
        infoBadge.setText("");
        infoSeries.setText("");
        if (it.isDir) {
            infoThumb.setImageBitmap(null);
            if (addCard) infoMeta.setText(getString(R.string.smb_card_add_sub));
            else if (it.isSmb() && it.isRoot) infoMeta.setText(getString(R.string.smb_root_sub) + (it.isRoot ? "  ·  按 OK 打开，长按 OK 可删除" : ""));
            else infoMeta.setText(it.isRoot ? "存储设备" : (ALL_NAME.equals(it.name) ? "扫描所有存储与网络共享中的视频" : "文件夹"));
            return;
        }
        btnPlay.setVisibility(View.VISIBLE);
        btnSubSearch.setVisibility(View.VISIBLE);
        String key = it.key();
        String[] meta = MediaInfoLoader.cachedMeta(key);
        Bitmap bmp = MediaInfoLoader.cachedThumb(key);
        infoThumb.setImageBitmap(bmp);
        infoMeta.setText((it.parsed != null && it.parsed.summary().length() > 0 ? it.parsed.summary() + "  ·  " : "") + Ui.size(it.size));
        if (meta != null) applyMeta(it, meta);
        else MediaInfoLoader.load(this, it, new MediaInfoLoader.Callback() {
            @Override public void onLoaded(String k, Bitmap thumb, String dur, String res, String mime) {
                if (focused != it || !k.equals(it.key())) return;
                if (thumb != null) infoThumb.setImageBitmap(thumb);
                applyMeta(it, new String[] { dur, res, mime });
            }
        });
        if (it.parsed != null && it.parsed.isEpisode()) {
            io.execute(new Runnable() {
                @Override public void run() {
                    final int n = Scanner.episodesOf(MainActivity.this, it).size();
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (focused == it) infoSeries.setText(it.parsed.episodeLabel() + "  ·  本剧共 " + n + " 集");
                        }
                    });
                }
            });
        }
    }

    private void applyMeta(VideoItem it, String[] meta) {
        if (focused != it) return;
        StringBuilder sb = new StringBuilder();
        if (it.parsed != null && it.parsed.summary().length() > 0) sb.append(it.parsed.summary()).append("  ·  ");
        if (meta[1] != null) sb.append(meta[1]).append("  ·  ");
        sb.append(Ui.size(it.size));
        infoMeta.setText(sb.toString());
        infoBadge.setText(meta[0] == null ? "" : meta[0]);
    }

    /** 不进入播放，直接为某个视频搜索并保存字幕。 */
    public void searchSubtitlesFor(VideoItem it) {
        SubSearchDialog dlg = new SubSearchDialog(this, it, new SubSearchDialog.OnPicked() {
            @Override public void onPicked(List<Uri> files) {
                Ui.toast(MainActivity.this, files.isEmpty() ? "未保存字幕" : "字幕已保存到视频所在目录");
            }
        });
        dlg.show();
    }

    // ---------------------------------------------------------------- 按键

    /** 网格最左/最右一列再按左右键时，不让焦点跳出网格（GridView 本身不处理这种越界）。 */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN && grid.hasFocus() && adapter.getCount() > 0) {
            int pos = grid.getSelectedItemPosition();
            int cols = gridColumnCount();
            if (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT && (pos % cols == cols - 1 || pos == adapter.getCount() - 1)) return true;
            if (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT && (pos % cols == 0 || pos <= 0)) return true;
            // 最后一行再按"下"：系统找不到下方目标会绕到顶栏按钮，这里拦掉（顶栏仍可从第一行按"上"到达）
            if (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN && pos >= 0 && pos + cols >= adapter.getCount()) return true;
        }
        return super.dispatchKeyEvent(e);
    }

    /** auto_fit 网格的实际列数（getNumColumns() 在 auto_fit 下返回 -1）。 */
    private int gridColumnCount() {
        if (viewMode == CardAdapter.MODE_LIST) return 1;
        int w = grid.getWidth() - grid.getPaddingLeft() - grid.getPaddingRight();
        int cw = grid.getRequestedColumnWidth(), sp = grid.getRequestedHorizontalSpacing();
        if (cw <= 0) return 1;
        return Math.max(1, (w + sp) / (cw + sp));
    }

    // ---------------------------------------------------------------- 视图（大图标 / 小图标 / 列表）

    /** 按视图调整 GridView 的列参数；大图标与布局文件中的默认值一致。 */
    private void applyGrid(int m) {
        if (m == CardAdapter.MODE_LIST) {
            grid.setNumColumns(1);
            grid.setVerticalSpacing(Ui.dp(this, 4));
        } else {
            boolean big = m == CardAdapter.MODE_BIG;
            grid.setNumColumns(GridView.AUTO_FIT);
            grid.setColumnWidth(Ui.dp(this, big ? 150 : 236));
            grid.setHorizontalSpacing(Ui.dp(this, big ? 12 : 8));
            grid.setVerticalSpacing(Ui.dp(this, big ? 10 : 4));
            grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        }
    }

    private void updateViewLabel() {
        int name = viewMode == CardAdapter.MODE_BIG ? R.string.view_big : viewMode == CardAdapter.MODE_SMALL ? R.string.view_small : R.string.view_list;
        btnView.setText(getString(R.string.view_mode, getString(name)));
    }

    /** 切换视图并记住；焦点回到网格原来所在的位置。 */
    private void setViewMode(int m) {
        int pos = grid.getSelectedItemPosition();
        viewMode = m;
        App.settings().setViewMode(m);
        adapter.setMode(m);
        applyGrid(m);
        updateViewLabel();
        if (pos >= 0 && pos < adapter.getCount()) grid.setSelection(pos);
        focusGrid();
    }

    private void cycleViewMode() { setViewMode((viewMode + 1) % 3); }

    /** 返回上一级；已在首页则返回 false。 */
    private boolean goBack() {
        if (current == null) return false;
        navigate(ALL_NAME.equals(current.name) ? null : Scanner.parentOf(current));
        return true;
    }

    /**
     * 返回键：非首页回上一级；首页 4 秒内连按两次退出应用，第一次只提示（与播放页一致，防误触）。
     * 返回 true 表示已处理。
     */
    private boolean handleBack() {
        if (goBack()) return true;
        long now = SystemClock.uptimeMillis();
        if (lastBackMs > 0 && now - lastBackMs < EXIT_WINDOW_MS) {
            lastBackMs = 0;
            finish();
            return true;
        }
        lastBackMs = now;
        Ui.toast(this, getString(R.string.back_again_to_exit_app));
        return true;
    }

    /** 系统返回路径（Android 13+ 的返回手势/按键分发、以及部分电视系统的注入按键）会直接走这里。 */
    @Override
    public void onBackPressed() {
        handleBack();
    }

    /** 返回键已在 onKeyDown 处理；不吞掉 UP 事件会再触发一次系统默认的 onBackPressed。 */
    @Override
    public boolean onKeyUp(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_BACK) return true;
        return super.onKeyUp(code, e);
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_BACK && e.getRepeatCount() == 0 && handleBack()) return true;
        if (code == KeyEvent.KEYCODE_MENU) {
            // 网络共享卡片上保留"删除共享"；其它位置切换视图
            if (focused != null && focused.isSmb() && focused.isRoot) confirmDeleteShare(focused);
            else cycleViewMode();
            return true;
        }
        return super.onKeyDown(code, e);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (hasPermission() && adapter.getCount() == 0 && current == null) navigate(null);
    }

    @Override
    protected void onDestroy() {
        if (scanCancel != null) scanCancel.cancel();
        io.shutdownNow();
        super.onDestroy();
    }
}
