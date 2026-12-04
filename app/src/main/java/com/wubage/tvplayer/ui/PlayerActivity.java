package com.wubage.tvplayer.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.extractor.text.Subtitle;
import androidx.media3.extractor.text.SubtitleParser;
import androidx.media3.ui.SubtitleView;
import android.util.Log;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.source.SingleSampleMediaSource;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.PlayerView;

import com.wubage.tvplayer.App;
import com.wubage.tvplayer.R;
import com.wubage.tvplayer.Settings;
import com.wubage.tvplayer.media.Scanner;
import com.wubage.tvplayer.media.VideoItem;
import com.wubage.tvplayer.sub.SubCandidate;
import com.wubage.tvplayer.sub.SubProvider;
import com.wubage.tvplayer.sub.SubFile;
import com.wubage.tvplayer.sub.SubSearcher;
import com.wubage.tvplayer.sub.SubtitleFiles;
import com.wubage.tvplayer.util.TextKit;
import com.wubage.tvplayer.util.Ui;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 全屏播放页：ExoPlayer + 小米风格悬浮控制条 + 右侧抽屉（菜单/字幕/音轨/剧集/信息）。 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class PlayerActivity extends Activity implements Player.Listener {
    public static final String EXTRA_ITEM = "item";

    private static final float[] SPEEDS = { 1.0f, 1.25f, 1.5f, 2.0f, 0.75f, 0.5f };
    private static final int[] ASPECTS = { AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
            AspectRatioFrameLayout.RESIZE_MODE_FILL };
    private static final String[] ASPECT_NAMES = { "适应", "裁剪", "拉伸" };
    private static final int HIDE_DELAY = 4000;

    private static final int DRAWER_NONE = 0, DRAWER_MENU = 1, DRAWER_SPEED = 2, DRAWER_ASPECT = 3, DRAWER_SUB = 4,
            DRAWER_AUDIO = 5, DRAWER_EP = 6, DRAWER_INFO = 7;

    private PlayerView playerView;
    private ExoPlayer player;
    private DefaultDataSource.Factory dataSourceFactory;
    private VideoItem item;
    private List<VideoItem> episodes = new ArrayList<>();

    private View root, topBar, bottomBar, topGrad, bottomGrad, drawer;
    private TextView title, subLabel, timeCur, timeTotal, centerText, drawerTitle, drawerHint;
    private ImageView centerIcon;
    private SeekBar seek;
    private LinearLayout btnRow;
    private ListView drawerList;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean overlayVisible = false;
    private int btnIndex = 1;
    private final List<LinearLayout> btns = new ArrayList<>();
    private final List<Integer> btnIcons = new ArrayList<>();
    private final List<String> btnLabels = new ArrayList<>();

    private final List<SubCandidate> online = new ArrayList<>();
    /** 视频同目录下的字幕文件（原始 URI 与原始文件名）。 */
    private static final class LocalSub {
        final Uri uri; final String name;
        LocalSub(Uri uri, String name) { this.uri = uri; this.name = name; }
    }
    private List<LocalSub> localCache;
    private boolean onlineSearched = false;
    private boolean autoApplied = false;
    private int searchSeq = 0;
    private String currentSubLabel = "";
    /** 当前已应用的在线字幕候选（用于抽屉里打勾）。 */
    private SubCandidate appliedOnline;
    // ---- 外挂字幕（应用自己解析并绘制）----
    private SubtitleView extSubView;
    /** 当前已解析的外挂字幕；null 表示未使用外挂字幕。 */
    private Subtitle extSub;
    /** 当前外挂字幕来源（URI 字符串），用于抽屉打勾。 */
    private String extSubKey = "";
    /** 外挂字幕加载序号：切换视频或再次选择后，丢弃过期的后台解析结果。 */
    private int extLoadSeq = 0;
    /** 上一次绘制所处的事件区间，避免每帧重绘。 */
    private int extLastIdx = Integer.MIN_VALUE;
    private int aspectIndex = 0;
    private int drawerMode = DRAWER_NONE;
    /** 焦点是否在底部按钮行（左右键在按钮间移动，OK 执行）。 */
    private boolean barFocus = false;
    /** 上一次按返回键的时间：3 秒内连按两次才退出播放。 */
    private long backArmedAt = 0;
    private static final long BACK_WINDOW_MS = 4000;
    private final Runnable backReset = new Runnable() {
        @Override public void run() { backArmedAt = 0; scheduleHide(); }
    };

    private final List<Row> drawerRows = new ArrayList<>();
    private final List<Runnable> drawerActions = new ArrayList<>();

    private final Runnable hideRunnable = new Runnable() {
        @Override public void run() { if (drawerMode == DRAWER_NONE && player != null && player.isPlaying()) setOverlay(false); }
    };
    private final Runnable centerHide = new Runnable() {
        @Override public void run() { centerIcon.setVisibility(View.GONE); centerText.setVisibility(View.GONE); }
    };
    private final Runnable tickRunnable = new Runnable() {
        @Override public void run() {
            if (isFinishing()) return;
            updateProgress();
            renderExtSub();
            handler.postDelayed(this, 200);
        }
    };
    private final Runnable saveRunnable = new Runnable() {
        @Override public void run() {
            if (isFinishing()) return;
            savePosition();
            handler.postDelayed(this, 5000);
        }
    };

    private static final class Row {
        int icon; String title, sub, value; boolean checked;
    }

    // ---------------------------------------------------------------- 生命周期

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_player);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = findViewById(R.id.root);
        root.requestFocus();
        hideSystemBars();

        item = (VideoItem) getIntent().getSerializableExtra(EXTRA_ITEM);
        if (item == null) { finish(); return; }

        playerView = findViewById(R.id.playerView);
        topBar = findViewById(R.id.topBar);
        bottomBar = findViewById(R.id.bottomBar);
        topGrad = findViewById(R.id.topGrad);
        bottomGrad = findViewById(R.id.bottomGrad);
        extSubView = findViewById(R.id.extSubView);
        drawer = findViewById(R.id.drawer);
        title = findViewById(R.id.title);
        subLabel = findViewById(R.id.subLabel);
        timeCur = findViewById(R.id.timeCur);
        timeTotal = findViewById(R.id.timeTotal);
        centerText = findViewById(R.id.centerText);
        centerIcon = findViewById(R.id.centerIcon);
        drawerTitle = findViewById(R.id.drawerTitle);
        drawerHint = findViewById(R.id.drawerHint);
        seek = findViewById(R.id.seek);
        btnRow = findViewById(R.id.btnRow);
        drawerList = findViewById(R.id.drawerList);
        drawerList.setAdapter(drawerAdapter);
        drawerList.setOnItemClickListener((p, v, pos, id) -> onDrawerItem(pos));
        drawerList.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { setDrawerSel(pos); }
            @Override public void onNothingSelected(AdapterView<?> p) { setDrawerSel(-1); }
        });

        Settings s = App.settings();
        DefaultTrackSelector selector = new DefaultTrackSelector(this);
        selector.setParameters(selector.buildUponParameters().setPreferredTextLanguage("zh"));
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                .setEnableDecoderFallback(true);
        player = new ExoPlayer.Builder(this, renderers).setTrackSelector(selector)
                .setLoadControl(new androidx.media3.exoplayer.DefaultLoadControl.Builder()
                        .setBufferDurationsMs(15000, 50000, 1500, 3000).build())
                .build();
        player.addListener(this);
        // smb:// 交给 SmbDataSource，其余（file/content/http）由 DefaultDataSource 处理
        dataSourceFactory = new DefaultDataSource.Factory(this, new com.wubage.tvplayer.net.SmbDataSource.Factory());
        playerView.setPlayer(player);
        // CaptionStyleCompat.DEFAULT 的文字背景是纯黑色，会在视频上压出一块黑方块；
        // 改为白字 + 透明背景 + 黑色描边，既不遮挡画面又能保证亮场景下可读
        CaptionStyleCompat subStyle = new CaptionStyleCompat(android.graphics.Color.WHITE, android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE, android.graphics.Color.BLACK, null);
        playerView.getSubtitleView().setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, s.subtitleSizeSp());
        playerView.getSubtitleView().setStyle(subStyle);
        playerView.getSubtitleView().setBottomPaddingFraction(0.08f);
        // 外挂字幕层：与内嵌字幕同样的字号与样式；不套用 ASS 自带字号，保证用户设置的字号生效
        extSubView.setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, s.subtitleSizeSp());
        extSubView.setStyle(subStyle);
        extSubView.setApplyEmbeddedStyles(false);
        extSubView.setBottomPaddingFraction(0.08f);
        playerView.setKeepScreenOn(true);

        buildButtons();
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) { if (fromUser) timeCur.setText(Ui.time(p)); }
            @Override public void onStartTrackingTouch(SeekBar sb) { handler.removeCallbacks(hideRunnable); }
            @Override public void onStopTrackingTouch(SeekBar sb) { player.seekTo(sb.getProgress()); scheduleHide(); }
        });
        seek.setMax(1000);

        play(item, true);
        handler.postDelayed(tickRunnable, 500);
        handler.postDelayed(saveRunnable, 5000);
    }

    private void hideSystemBars() {
        root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override
    protected void onPause() {
        super.onPause();
        savePosition();
    }

    @Override
    protected void onDestroy() {
        savePosition();
        handler.removeCallbacksAndMessages(null);
        if (player != null) { playerView.setPlayer(null); player.release(); player = null; }
        super.onDestroy();
    }

    // ---------------------------------------------------------------- 播放控制

    private void play(VideoItem it, boolean checkResume) {
        if (item != null && player != null && player.getDuration() > 0) savePosition();
        item = it;
        title.setText(it.displayTitle());
        currentSubLabel = "";
        appliedOnline = null;
        clearExtSub();
        extLoadSeq++;
        subLabel.setVisibility(View.GONE);
        online.clear();
        localCache = null;
        localLoaded = false;
        localLoading = false;
        onLocalLoaded = null;
        onlineSearched = false;
        autoApplied = false;
        searchSeq++;
        episodes.clear();
        if (it.isSmb()) {
            // 网络目录列举较慢，放到后台，完成后再更新剧集列表
            final String k = it.key();
            new Thread(new Runnable() {
                @Override public void run() {
                    final List<VideoItem> eps = Scanner.episodesOf(PlayerActivity.this, it);
                    handler.post(new Runnable() {
                        @Override public void run() { if (item != null && item.key().equals(k) && !isFinishing()) episodes.addAll(eps); }
                    });
                }
            }, "smb-episodes").start();
        } else episodes.addAll(Scanner.episodesOf(this, it));
        // 清掉上一个视频附加的字幕源
        while (player.getMediaItemCount() > 0) player.removeMediaItem(0);

        long start = 0;
        if (checkResume && App.settings().resumeEnabled()) {
            final long saved = App.settings().getPosition(it.key());
            if (saved > 10_000) {
                AlertDialog d = new AlertDialog.Builder(this, R.style.DarkDialog)
                        .setTitle(R.string.resume_title)
                        .setMessage(getString(R.string.resume_msg, Ui.time(saved)))
                        .setPositiveButton(R.string.resume_continue, (dialog, which) -> startPlayback(it, saved))
                        .setNegativeButton(R.string.resume_restart, (dialog, which) -> startPlayback(it, 0))
                        .setOnCancelListener(dialog -> startPlayback(it, 0))
                        .show();
                d.getButton(DialogInterface.BUTTON_POSITIVE).setTextColor(0xFFFF6900);
                d.getButton(DialogInterface.BUTTON_NEGATIVE).setTextColor(0xFFB8B8B8);
                return;
            }
        }
        startPlayback(it, start);
    }

    private void startPlayback(VideoItem it, long startMs) {
        // 必须走带 SmbDataSource 的 MediaSource，否则 smb:// 会落到 DefaultHttpDataSource（unknown protocol: smb）
        player.setMediaSource(
                new ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(MediaItem.fromUri(it.uri)),
                startMs);
        player.prepare();
        player.setPlaybackSpeed(App.settings().defaultSpeed());
        player.play();
        setOverlay(true);
    }

    private void savePosition() {
        if (player == null || item == null) return;
        long dur = player.getDuration();
        long pos = player.getCurrentPosition();
        if (dur <= 0 || player.getPlaybackState() == Player.STATE_IDLE) return;
        if (player.getPlaybackState() == Player.STATE_ENDED || pos >= dur - 5000) App.settings().setPosition(item.key(), 0, 0);
        else App.settings().setPosition(item.key(), pos, dur);
    }

    private void jumpEpisode(int dir) {
        if (!episodes.isEmpty()) {
            for (int i = 0; i < episodes.size(); i++) {
                if (episodes.get(i).key().equals(item.key())) {
                    int j = i + dir;
                    if (j >= 0 && j < episodes.size()) { play(episodes.get(j), true); return; }
                    toast(dir > 0 ? "已是最后一集" : "已是第一集");
                    return;
                }
            }
        }
        if (item.isSmb()) {
            final int d = dir;
            final VideoItem cur = item;
            toast(d > 0 ? "正在查找下一个视频…" : "正在查找上一个视频…");
            new Thread(new Runnable() {
                @Override public void run() {
                    final VideoItem n = Scanner.neighbor(PlayerActivity.this, cur, d);
                    handler.post(new Runnable() {
                        @Override public void run() {
                            if (isFinishing() || item != cur) return;
                            if (n != null) play(n, true);
                            else toast(d > 0 ? "没有下一个视频" : "没有上一个视频");
                        }
                    });
                }
            }, "smb-neighbor").start();
            return;
        }
        VideoItem n = Scanner.neighbor(this, item, dir);
        if (n != null) play(n, true);
        else toast(dir > 0 ? "没有下一个视频" : "没有上一个视频");
    }

    private void togglePlay() {
        if (player.getPlaybackState() == Player.STATE_ENDED) { player.seekTo(0); player.play(); return; }
        if (player.isPlaying()) { player.pause(); showCenter(R.drawable.ic_pause, null); }
        else { player.play(); showCenter(R.drawable.ic_play, null); }
        setOverlay(true);
    }

    private void seekBy(long ms) {
        if (player.getDuration() == C.TIME_UNSET) return;
        long target = Math.max(0, Math.min(player.getDuration(), player.getCurrentPosition() + ms));
        player.seekTo(target);
        showCenter(null, (ms > 0 ? "+" : "-") + Ui.time(Math.abs(ms)));
        setOverlay(true);
    }

    // ---------------------------------------------------------------- Player 回调

    @Override
    public void onPlaybackStateChanged(int state) {
        if (state == Player.STATE_READY) {
            maybeAutoSearch();
            if (drawerMode == DRAWER_INFO) openDrawer(DRAWER_INFO);
        } else if (state == Player.STATE_ENDED) {
            if (App.settings().autoNext()) {
                boolean next = false;
                for (int i = 0; i < episodes.size(); i++) {
                    if (episodes.get(i).key().equals(item.key()) && i + 1 < episodes.size()) { play(episodes.get(i + 1), false); next = true; break; }
                }
                if (!next) {
                    final VideoItem cur = item;
                    if (cur.isSmb()) {
                        new Thread(new Runnable() {
                            @Override public void run() {
                                final VideoItem n = Scanner.neighbor(PlayerActivity.this, cur, 1);
                                handler.post(new Runnable() {
                                    @Override public void run() {
                                        if (isFinishing() || item != cur || player.getPlaybackState() != Player.STATE_ENDED) return;
                                        if (n != null && cur.parsed != null && n.parsed != null && n.parsed.isEpisode() && cur.parsed.isEpisode()
                                                && n.parsed.title.equalsIgnoreCase(cur.parsed.title)) { toast("自动播放下一集"); play(n, false); }
                                        else { showCenter(null, getString(R.string.play_ended)); setOverlay(true); }
                                    }
                                });
                            }
                        }, "smb-neighbor").start();
                        return;
                    }
                    VideoItem n = Scanner.neighbor(this, item, 1);
                    if (n != null && item.parsed != null && n.parsed != null && n.parsed.isEpisode() && item.parsed.isEpisode()
                            && n.parsed.title.equalsIgnoreCase(item.parsed.title)) { play(n, false); next = true; }
                }
                if (next) { toast("自动播放下一集"); return; }
            }
            showCenter(null, getString(R.string.play_ended));
            setOverlay(true);
            handler.removeCallbacks(hideRunnable);
        }
    }

    @Override
    public void onIsPlayingChanged(boolean isPlaying) {
        refreshButton(1);
        if (isPlaying) scheduleHide();
        else { handler.removeCallbacks(hideRunnable); setOverlay(true); }
    }

    @Override
    public void onTracksChanged(Tracks tracks) {
        if (drawerMode == DRAWER_SUB || drawerMode == DRAWER_AUDIO) openDrawer(drawerMode);
    }

    @Override
    public void onPlayerError(PlaybackException e) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        if (e.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED || e.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED)
            msg = "视频/音频编码不受设备支持（" + msg + "）";
        AlertDialog d = new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle(getString(R.string.play_error, ""))
                .setMessage(msg)
                .setPositiveButton("返回", (dialog, which) -> finish())
                .show();
        d.getButton(DialogInterface.BUTTON_POSITIVE).setTextColor(0xFFFF6900);
    }

    // ---------------------------------------------------------------- 控制条

    private void buildButtons() {
        btnRow.removeAllViews();
        btns.clear();
        btnIcons.clear();
        btnLabels.clear();
        addButton(R.drawable.ic_prev, "上一集", () -> jumpEpisode(-1));
        addButton(R.drawable.ic_play, "播放", () -> togglePlay());
        addButton(R.drawable.ic_next, "下一集", () -> jumpEpisode(1));
        addButton(R.drawable.ic_speed, "倍速", () -> openDrawer(DRAWER_SPEED));
        addButton(R.drawable.ic_aspect, "画面", () -> openDrawer(DRAWER_ASPECT));
        addButton(R.drawable.ic_sub, "字幕", () -> openDrawer(DRAWER_SUB));
        addButton(R.drawable.ic_audio, "音轨", () -> openDrawer(DRAWER_AUDIO));
        addButton(R.drawable.ic_list, "菜单", () -> openDrawer(DRAWER_MENU));
        refreshButton(-1);
    }

    private void addButton(int icon, String label, Runnable r) {
        LinearLayout b = (LinearLayout) LayoutInflater.from(this).inflate(R.layout.item_ctl_button, btnRow, false);
        ((ImageView) b.findViewById(R.id.icon)).setImageResource(icon);
        ((TextView) b.findViewById(R.id.label)).setText(label);
        b.setFocusable(false);
        b.setOnClickListener(v -> { r.run(); });
        btnRow.addView(b);
        btns.add(b);
        btnIcons.add(icon);
        btnLabels.add(label);
    }

    private void refreshButton(int only) {
        for (int i = 0; i < btns.size(); i++) {
            if (only >= 0 && i != only) continue;
            LinearLayout b = btns.get(i);
            boolean sel = i == btnIndex && overlayVisible && barFocus;
            b.setBackground(getResources().getDrawable(sel ? R.drawable.bg_btn_plain : R.drawable.bg_btn));
            int icon = btnIcons.get(i);
            boolean playing = player != null && player.isPlaying();
            if (i == 1) icon = playing ? R.drawable.ic_pause : R.drawable.ic_play;
            ((ImageView) b.findViewById(R.id.icon)).setImageResource(icon);
            String label = btnLabels.get(i);
            if (i == 1) label = playing ? "暂停" : "播放";
            else if (i == 3) label = "倍速 " + speedLabel();
            else if (i == 4) label = ASPECT_NAMES[aspectIndex];
            ((TextView) b.findViewById(R.id.label)).setText(label);
        }
    }

    private String speedLabel() {
        float sp = player == null ? 1f : player.getPlaybackParameters().speed;
        return (sp == Math.floor(sp) ? String.valueOf((int) sp) : String.valueOf(sp)) + "x";
    }

    private void setOverlay(boolean show) {
        overlayVisible = show;
        if (!show) barFocus = false;
        int vis = show ? View.VISIBLE : View.GONE;
        topBar.setVisibility(vis);
        bottomBar.setVisibility(vis);
        topGrad.setVisibility(vis);
        bottomGrad.setVisibility(vis);
        if (!show) closeDrawer();
        refreshButton(-1);
        // 控制条显示时把外挂字幕抬高到控制条上方，避免被按钮行遮住（布局完成后需再算一次）
        applySubLift();
        root.post(subLift);
        if (show) scheduleHide();
    }

    private final Runnable subLift = () -> applySubLift();

    private void applySubLift() {
        if (extSubView == null) return;
        int h = extSubView.getHeight(), bh = bottomBar.getHeight();
        float f = (overlayVisible && h > 0 && bh > 0) ? Math.min((bh + Ui.dp(this, 10)) / (float) h, 0.5f) : 0.08f;
        extSubView.setBottomPaddingFraction(f);
    }

    /** 进入按钮行焦点（默认停在“倍速”上）。 */
    private void enterBar() {
        setOverlay(true);
        if (!barFocus) { btnIndex = 3; barFocus = true; }
        handler.removeCallbacks(hideRunnable);
        refreshButton(-1);
    }

    private void moveBar(int delta) {
        int n = btnIndex + delta;
        if (n < 0 || n >= btns.size()) return;
        btnIndex = n;
        refreshButton(-1);
    }

    private void scheduleHide() {
        handler.removeCallbacks(hideRunnable);
        if (barFocus || drawerMode != DRAWER_NONE) return;
        if (player != null && player.isPlaying()) handler.postDelayed(hideRunnable, HIDE_DELAY);
    }

    /** 返回键：第一次只提示，3 秒内连按两次才退出。 */
    private boolean handleBack() {
        long now = android.os.SystemClock.uptimeMillis();
        if (backArmedAt != 0 && now - backArmedAt < BACK_WINDOW_MS) {
            savePosition();
            finish();
            return true;
        }
        backArmedAt = now;
        handler.removeCallbacks(backReset);
        handler.postDelayed(backReset, BACK_WINDOW_MS);
        if (!overlayVisible) setOverlay(true);
        showCenter(null, getString(R.string.back_again_to_exit));
        handler.removeCallbacks(hideRunnable);
        handler.postDelayed(hideRunnable, HIDE_DELAY + 1500);
        return true;
    }

    /** 系统返回路径（部分电视系统不经过按键分发直接回调这里）。 */
    @Override
    public void onBackPressed() {
        if (drawerMode != DRAWER_NONE) { closeDrawer(); setOverlay(true); return; }
        if (barFocus) { setOverlay(false); return; }
        handleBack();
    }

    private void showCenter(Integer icon, String text) {
        handler.removeCallbacks(centerHide);
        if (icon != null) { centerIcon.setImageResource(icon); centerIcon.setVisibility(View.VISIBLE); centerText.setVisibility(View.GONE); }
        else { centerText.setText(text); centerText.setVisibility(View.VISIBLE); centerIcon.setVisibility(View.GONE); }
        handler.postDelayed(centerHide, 1000);
    }

    private void updateProgress() {
        if (player == null) return;
        long dur = player.getDuration();
        long pos = player.getCurrentPosition();
        if (dur == C.TIME_UNSET) { timeTotal.setText("--:--"); return; }
        timeTotal.setText(Ui.time(dur));
        timeCur.setText(Ui.time(pos));
        if (!seek.isPressed()) seek.setProgress((int) (pos * 1000 / Math.max(1, dur)));
    }

    // ---------------------------------------------------------------- 按键

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (player == null) return super.onKeyDown(code, e);
        // 右侧抽屉打开：列表自己处理上下键；返回/菜单 关闭抽屉回到播放
        if (drawerMode != DRAWER_NONE) {
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU || (code == KeyEvent.KEYCODE_DPAD_DOWN && drawerMode == DRAWER_MENU)
                    || (code == KeyEvent.KEYCODE_DPAD_UP && drawerMode == DRAWER_EP)) { if (e.getRepeatCount() == 0) { closeDrawer(); setOverlay(true); } return true; }
            return super.onKeyDown(code, e);
        }
        // 焦点在底部按钮行：左右选按钮，OK 执行，返回/下 回到播放
        if (barFocus) {
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_LEFT: if (e.getRepeatCount() == 0) moveBar(-1); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT: if (e.getRepeatCount() == 0) moveBar(1); return true;
                case KeyEvent.KEYCODE_DPAD_UP:
                    if (e.getRepeatCount() == 0 && episodes.size() > 1) openDrawer(DRAWER_EP);
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN: if (e.getRepeatCount() == 0) setOverlay(false); return true;
                case KeyEvent.KEYCODE_BACK: if (e.getRepeatCount() == 0) setOverlay(false); return true;
                case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER:
                    if (e.getRepeatCount() == 0) btns.get(btnIndex).performClick();
                    return true;
                default: return super.onKeyDown(code, e);
            }
        }
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_MEDIA_PLAY: case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (e.getRepeatCount() == 0) togglePlay(); return true;
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_MEDIA_REWIND:
                if (e.getRepeatCount() == 0 || e.getRepeatCount() % 2 == 0) seekBy(-10_000L * (1 + e.getRepeatCount() / 4)); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                if (e.getRepeatCount() == 0 || e.getRepeatCount() % 2 == 0) seekBy(10_000L * (1 + e.getRepeatCount() / 4)); return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                // 上：有剧集先选集；否则呼出按钮行
                if (e.getRepeatCount() == 0) { if (episodes.size() > 1) openDrawer(DRAWER_EP); else enterBar(); } return true;
            case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_MENU:
                if (e.getRepeatCount() == 0) enterBar(); return true;
            case KeyEvent.KEYCODE_CAPTIONS:
                if (e.getRepeatCount() == 0) openDrawer(DRAWER_SUB); return true;
            case KeyEvent.KEYCODE_BACK:
                if (e.getRepeatCount() == 0) handleBack(); return true;
            default:
                return super.onKeyDown(code, e);
        }
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent e) {
        if (player != null && drawerMode == DRAWER_NONE && (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
                || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_MEDIA_PLAY || code == KeyEvent.KEYCODE_MEDIA_PAUSE)) return true;
        // 返回键已在 onKeyDown 处理；不吞掉 UP 事件会触发系统默认的 finish()
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU) return true;
        return super.onKeyUp(code, e);
    }

    // ---------------------------------------------------------------- 抽屉

    private void addRow(int icon, String t, String sub, String value, boolean checked, Runnable r) {
        Row row = new Row();
        row.icon = icon; row.title = t; row.sub = sub; row.value = value; row.checked = checked;
        drawerRows.add(row);
        drawerActions.add(r);
    }

    private void openDrawer(int mode) {
        if (mode == DRAWER_EP && episodes.size() <= 1) mode = DRAWER_MENU;
        barFocus = false;
        setOverlay(true);
        drawerMode = mode;
        applyDrawerWidth(mode);
        drawerRows.clear();
        drawerActions.clear();
        drawerHint.setVisibility(View.GONE);
        switch (mode) {
            case DRAWER_MENU: {
                drawerTitle.setText("播放菜单");
                addRow(R.drawable.ic_speed, "倍速", null, speedLabel(), false, () -> openDrawer(DRAWER_SPEED));
                addRow(R.drawable.ic_aspect, "画面比例", null, ASPECT_NAMES[aspectIndex], false, () -> openDrawer(DRAWER_ASPECT));
                addRow(R.drawable.ic_sub, "字幕", currentSubLabel.isEmpty() ? "未选择字幕" : currentSubLabel, null, false, () -> openDrawer(DRAWER_SUB));
                addRow(R.drawable.ic_audio, "音轨", null, null, false, () -> openDrawer(DRAWER_AUDIO));
                if (episodes.size() > 1) addRow(R.drawable.ic_list, "剧集", episodes.size() + " 集", null, false, () -> openDrawer(DRAWER_EP));
                addRow(R.drawable.ic_search, "在线搜索字幕", null, null, false, () -> { closeDrawer(); openOnlineSearch(); });
                addRow(R.drawable.ic_info, "播放信息", null, null, false, () -> openDrawer(DRAWER_INFO));
                break;
            }
            case DRAWER_SPEED: {
                drawerTitle.setText("倍速");
                float cur = player.getPlaybackParameters().speed;
                for (final float sp : SPEEDS) addRow(0, sp + "x", null, null, Math.abs(sp - cur) < 0.01f, () -> {
                    player.setPlaybackSpeed(sp); showCenter(null, sp + "x"); closeDrawer(); setOverlay(true);
                });
                break;
            }
            case DRAWER_ASPECT: {
                drawerTitle.setText("画面比例");
                for (int i = 0; i < ASPECTS.length; i++) {
                    final int fi = i;
                    addRow(0, ASPECT_NAMES[i], null, null, i == aspectIndex, () -> {
                        aspectIndex = fi; playerView.setResizeMode(ASPECTS[fi]); showCenter(null, ASPECT_NAMES[fi]); closeDrawer(); setOverlay(true);
                    });
                }
                break;
            }
            case DRAWER_SUB: {
                drawerTitle.setText("字幕");
                addRow(R.drawable.ic_sub, "关闭字幕", null, null, currentSubLabel.isEmpty(), () -> { disableSubs(); closeDrawer(); setOverlay(true); });
                addRow(R.drawable.ic_search, "在线搜索字幕…", "手动输入关键词", null, false, () -> { closeDrawer(); openOnlineSearch(); });
                List<LocalSub> locals = localSubs();
                if (!locals.isEmpty()) for (final LocalSub ls : locals) {
                    String nm = shortSubName(ls.name);
                    addRow(R.drawable.ic_sub, nm, "本地字幕", null, extSubKey.equals(ls.uri.toString()), () -> { loadExternal(ls.uri, ls.uri.toString(), nm); closeDrawer(); setOverlay(true); });
                }
                for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
                    if (g.getType() != C.TRACK_TYPE_TEXT) continue;
                    for (int i = 0; i < g.length; i++) {
                        final Tracks.Group fg = g; final int fi = i;
                        addRow(R.drawable.ic_sub, textLabel(g.getTrackFormat(i)), "内嵌字幕", null, g.isTrackSelected(i), () -> { selectTextTrack(fg, fi); closeDrawer(); setOverlay(true); });
                    }
                }
                if (!onlineSearched || searching) addRow(R.drawable.ic_refresh, "正在搜索在线字幕…", null, null, false, null);
                else if (online.isEmpty()) addRow(R.drawable.ic_info, "在线字幕：无结果", "可在设置中配置 assrt / OpenSubtitles 密钥后重试", null, false, null);
                else {
                    // 候选标题前面大段相同（片名 + 季集）时抽出公共前缀放到分区行，各行只显示不同的部分；
                    // 多条标题完全相同（射手网常把标题默认成视频文件名）时改用 语言·格式 做标题
                    List<String> ts = new ArrayList<>();
                    for (SubCandidate c : online) ts.add(c.title);
                    final TextKit.PrefixGroup g = TextKit.prefixGroup(ts);
                    addRow(R.drawable.ic_list, "在线字幕（" + online.size() + "）",
                            g == null ? "共 " + online.size() + " 条，按 OK 下载并使用"
                                      : "按 OK 下载并使用；其中 " + g.size() + " 条的共同前缀：" + g.prefix, null, false, null);
                    for (int k = 0; k < online.size(); k++) {
                        final SubCandidate c = online.get(k);
                        String t, sub;
                        String dup = SubSearchDialog.dupTitle(online, k);
                        if (dup != null) {
                            t = dup;
                            sub = TextKit.join(c.source, c.author, c.rating);
                        } else {
                            t = g == null ? c.title : g.rest(k, c.title);
                            sub = onlineLabel(c);
                        }
                        addRow(R.drawable.ic_sub, t, sub, null, c == appliedOnline, () -> { closeDrawer(); downloadAndApply(c); });
                    }
                }
                break;
            }
            case DRAWER_AUDIO: {
                drawerTitle.setText("音轨");
                boolean any = false, autoChecked = true;
                for (Tracks.Group g : player.getCurrentTracks().getGroups()) if (g.getType() == C.TRACK_TYPE_AUDIO) any = true;
                for (TrackSelectionOverride o : player.getTrackSelectionParameters().overrides.values()) if (o.getType() == C.TRACK_TYPE_AUDIO) autoChecked = false;
                addRow(R.drawable.ic_audio, "自动", null, null, autoChecked, () -> { clearOverride(C.TRACK_TYPE_AUDIO); closeDrawer(); setOverlay(true); });
                if (!any) addRow(R.drawable.ic_info, "未发现音轨", null, null, false, null);
                else for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
                    if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
                    for (int i = 0; i < g.length; i++) {
                        final Tracks.Group fg = g; final int fi = i;
                        addRow(R.drawable.ic_audio, textLabel(g.getTrackFormat(i)), null, null, g.isTrackSelected(i), () -> { selectAudioTrack(fg, fi); closeDrawer(); setOverlay(true); });
                    }
                }
                break;
            }
            case DRAWER_EP: {
                drawerTitle.setText("剧集" + (item.parsed != null ? "  ·  " + item.parsed.title : ""));
                for (final VideoItem ep : episodes) {
                    boolean cur = ep.key().equals(item.key());
                    addRow(R.drawable.ic_video, ep.name, Ui.size(ep.size), null, cur, () -> { closeDrawer(); play(ep, true); });
                }
                break;
            }
            case DRAWER_INFO: {
                drawerTitle.setText("播放信息");
                addRow(R.drawable.ic_video, "文件名", item.name, null, false, null);
                addRow(R.drawable.ic_video, "位置", item.file != null ? item.file.getAbsolutePath() : item.isSmb() ? "//" + item.uri.getHost() + "/" + item.smbPath : item.uri.toString(), null, false, null);
                addRow(R.drawable.ic_video, "文件大小", Ui.size(item.size), null, false, null);
                if (item.parsed != null) addRow(R.drawable.ic_info, "识别结果", (item.parsed.isEpisode() ? item.parsed.episodeLabel() + "  ·  " : "") + item.parsed.title, item.parsed.summary(), false, null);
                Format vf = player.getVideoFormat(), af = player.getAudioFormat();
                addRow(R.drawable.ic_aspect, "视频", vf == null ? "加载中…" : vf.width + "×" + vf.height + (vf.frameRate > 0 ? "  " + String.format(Locale.US, "%.2f fps", vf.frameRate) : ""), vf == null ? null : mimeName(vf.sampleMimeType, vf.codecs), false, null);
                addRow(R.drawable.ic_audio, "音频", af == null ? "加载中… / 无" : (af.channelCount > 0 ? af.channelCount + " 声道  " : "") + (af.sampleRate > 0 ? String.format(Locale.US, "%.1f kHz", af.sampleRate / 1000.0) : ""), af == null ? null : mimeName(af.sampleMimeType, af.codecs), false, null);
                break;
            }
        }
        drawerAdapter.notifyDataSetChanged();
        drawer.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideRunnable);
        drawerList.setSelection(0);
        drawerList.requestFocus();
    }

    /** 长文本抽屉（字幕 / 剧集 / 播放信息）加宽，让长标题尽量一行放完；其余抽屉保持原宽。 */
    private void applyDrawerWidth(int mode) {
        ViewGroup.LayoutParams lp = drawer.getLayoutParams();
        int want = Ui.dp(this, mode == DRAWER_SUB || mode == DRAWER_EP || mode == DRAWER_INFO ? 640 : 420);
        if (lp != null && lp.width != want) { lp.width = want; drawer.setLayoutParams(lp); }
    }

    private void onDrawerItem(int pos) {
        if (pos < 0 || pos >= drawerActions.size()) return;
        Runnable r = drawerActions.get(pos);
        if (r != null) r.run();
    }

    /** 抽屉里当前选中（展开）的行；行视图 GrowRow 自身也会响应选中，这里双保险。仅在变化时通知。 */
    private int drawerSel = -1;
    private void setDrawerSel(int pos) {
        if (pos == drawerSel) return;
        drawerSel = pos;
        drawerAdapter.notifyDataSetChanged();
    }

    private void closeDrawer() {
        if (drawerMode == DRAWER_NONE) return;
        drawerMode = DRAWER_NONE;
        drawer.setVisibility(View.GONE);
        root.requestFocus();
        // 抽屉关闭后回到按钮行，继续左右选择
        barFocus = true;
        refreshButton(-1);
        scheduleHide();
    }

    private final BaseAdapter drawerAdapter = new BaseAdapter() {
        @Override public int getCount() { return drawerRows.size(); }
        @Override public Object getItem(int i) { return drawerRows.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View cv, ViewGroup parent) {
            if (cv == null) cv = LayoutInflater.from(PlayerActivity.this).inflate(R.layout.item_row, parent, false);
            Row r = drawerRows.get(i);
            boolean open = i == drawerSel;
            ImageView icon = cv.findViewById(R.id.icon);
            if (r.icon == 0) { icon.setVisibility(View.INVISIBLE); }
            else { icon.setVisibility(View.VISIBLE); icon.setImageResource(r.icon); }
            TextView title = cv.findViewById(R.id.title);
            // 选中行最多 6 行完整显示，其余行单行省略
            title.setMaxLines(open ? 6 : 1);
            title.setText(r.title);
            TextView sub = cv.findViewById(R.id.sub);
            if (r.sub == null || r.sub.isEmpty()) sub.setVisibility(View.GONE);
            else { sub.setVisibility(View.VISIBLE); sub.setMaxLines(open ? 2 : 1); sub.setText(r.sub); }
            TextView value = cv.findViewById(R.id.value);
            if (r.value == null || r.value.isEmpty()) value.setVisibility(View.GONE);
            else { value.setVisibility(View.VISIBLE); value.setText(r.value); }
            cv.findViewById(R.id.check).setVisibility(r.checked ? View.VISIBLE : View.GONE);
            return cv;
        }
    };

    private String mimeName(String mime, String codecs) {
        String m = (mime == null ? "" : mime).toLowerCase(Locale.US);
        String c = (codecs == null ? "" : codecs).toLowerCase(Locale.US);
        if (m.contains("hevc") || c.contains("hev1") || c.contains("hvc1")) return "HEVC / H.265";
        if (m.contains("avc") || c.contains("avc1")) return "H.264 / AVC";
        if (m.contains("mpeg2")) return "MPEG-2";
        if (m.contains("vp9")) return "VP9";
        if (m.contains("av01")) return "AV1";
        if (m.contains("dts")) return "DTS";
        if (m.contains("eac3")) return "Dolby Digital Plus";
        if (m.contains("ac3")) return "Dolby Digital (AC3)";
        if (m.contains("aac")) return "AAC";
        if (m.contains("truehd")) return "Dolby TrueHD";
        if (m.contains("flac")) return "FLAC";
        if (m.contains("opus")) return "Opus";
        if (m.contains("mp3")) return "MP3";
        if (m.contains("lpcm") || m.contains("pcm")) return "PCM";
        return mime == null ? null : mime;
    }

    private String textLabel(Format f) {
        if (f.label != null && !f.label.isEmpty()) return f.label;
        String l = f.language;
        String name = l == null ? "" : ("zh".equals(l) || "zho".equals(l) || "chi".equals(l) || "zh-CN".equals(l)) ? "中文" : ("en".equals(l) || "eng".equals(l)) ? "英文" : l;
        String m = f.sampleMimeType == null ? "" : f.sampleMimeType.toLowerCase(Locale.US);
        String fmt = m.contains("ac3") ? "AC3" : m.contains("eac3") ? "E-AC3" : m.contains("dts") ? "DTS" : m.contains("aac") ? "AAC"
                : m.contains("truehd") ? "TrueHD" : m.contains("flac") ? "FLAC" : m.contains("opus") ? "Opus" : m.contains("pgs") ? "PGS"
                : m.contains("subrip") ? "SRT" : (m.contains("ass") || m.contains("ssa")) ? "ASS" : m.contains("vtt") ? "VTT" : "";
        String ch = f.channelCount > 0 ? (f.channelCount == 1 ? "单声道" : f.channelCount == 2 ? "立体声" : f.channelCount + " 声道") : "";
        StringBuilder sb = new StringBuilder();
        if (!name.isEmpty()) sb.append(name);
        if (!fmt.isEmpty()) { if (sb.length() > 0) sb.append(" · "); sb.append(fmt); }
        if (!ch.isEmpty()) { if (sb.length() > 0) sb.append(" · "); sb.append(ch); }
        return sb.length() > 0 ? sb.toString() : "轨道";
    }

    private void clearOverride(int type) {
        TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon();
        b.clearOverridesOfType(type);
        b.setTrackTypeDisabled(type, false);
        player.setTrackSelectionParameters(b.build());
    }

    private void disableSubs() {
        currentSubLabel = "";
        subLabel.setVisibility(View.GONE);
        clearExtSub();
        clearOverride(C.TRACK_TYPE_TEXT);
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
    }

    private void selectTextTrack(Tracks.Group g, int i) {
        // 改用内嵌字幕：清掉外挂字幕，避免两层叠加
        clearExtSub();
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(new TrackSelectionOverride(g.getMediaTrackGroup(), i)).build());
        currentSubLabel = textLabel(g.getTrackFormat(i));
        showSubLabel();
    }

    private void selectAudioTrack(Tracks.Group g, int i) {
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setOverrideForType(new TrackSelectionOverride(g.getMediaTrackGroup(), i)).build());
    }

    private void showSubLabel() {
        subLabel.setVisibility(View.VISIBLE);
        subLabel.setText("字幕  " + currentSubLabel);
    }

    // ---------------------------------------------------------------- 字幕

    private boolean searching = false;

    private String onlineLabel(SubCandidate c) {
        // 不再重复标题本身（标题已在上一行，且可能很长），改为 来源 · 语言 · 格式 · 发布者
        return c.source + " · " + nz(c.lang) + (c.format != null && !c.format.isEmpty() ? " · " + c.format : "")
                + (c.author != null && !c.author.isEmpty() ? " · " + c.author : "");
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private byte[] readUri(Uri u) throws Exception {
        if ("smb".equals(u.getScheme())) {
            com.wubage.tvplayer.net.SmbShare sh = com.wubage.tvplayer.net.Smb.match(u);
            if (sh == null) throw new Exception("未找到共享配置 " + u);
            return com.wubage.tvplayer.net.Smb.readAll(sh, com.wubage.tvplayer.net.Smb.pathOf(u), 32 * 1024 * 1024);
        }
        InputStream in = getContentResolver().openInputStream(u);
        if (in == null) throw new Exception("无法读取 " + u);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } finally { in.close(); }
    }

    private String fileNameOf(Uri u) {
        String p = u.getLastPathSegment();
        return p == null ? "字幕" : Uri.decode(p);
    }

    private boolean localLoaded = false, localLoading = false;
    private Runnable onLocalLoaded;

    /** 视频同目录下的字幕文件。枚举涉及 SMB 网络 I/O，必须在后台线程做（主线程会被系统拦截而返回空）。 */
    private List<LocalSub> localSubs() {
        loadLocalSubs(null);
        return localCache == null ? java.util.Collections.<LocalSub>emptyList() : localCache;
    }

    private void loadLocalSubs(final Runnable onDone) {
        if (localLoaded) { if (onDone != null) onDone.run(); return; }
        if (onDone != null) onLocalLoaded = onDone;
        if (localLoading) return;
        localLoading = true;
        final String key = item.key();
        final int seq = searchSeq;
        new Thread(new Runnable() { @Override public void run() {
            final List<LocalSub> l = new ArrayList<>();
            try { for (Uri u : Scanner.localSubtitles(PlayerActivity.this, item)) l.add(new LocalSub(u, fileNameOf(u))); }
            catch (Exception e) { Log.w("Sub", "list local subtitles failed", e); }
            handler.post(new Runnable() { @Override public void run() {
                if (isFinishing() || !key.equals(item.key()) || seq != searchSeq) return;
                localLoaded = true;
                localLoading = false;
                localCache = l;
                Log.d("Sub", "local subtitles: " + l.size());
                Runnable r = onLocalLoaded;
                onLocalLoaded = null;
                if (r != null) r.run();
                if (drawerMode == DRAWER_SUB) openDrawer(DRAWER_SUB);
            }});
        }}, "sub-local").start();
    }

    private static LocalSub pickLocal(List<LocalSub> l) {
        LocalSub best = l.get(0);
        int br = Integer.MAX_VALUE;
        for (LocalSub ls : l) { int r = langRank(ls.name); if (r < br) { br = r; best = ls; } }
        return best;
    }

    private static SubCandidate pickOnline(List<SubCandidate> l) {
        SubCandidate best = l.get(0);
        int br = Integer.MAX_VALUE;
        for (SubCandidate c : l) { int r = langRank(nz(c.lang) + " " + nz(c.title)); if (r < br) { br = r; best = c; } }
        return best;
    }

    /** 本地字幕显示名：去掉与视频同名的前缀，只留语言/来源和扩展名（如“英文.2.ass”）。 */
    private String shortSubName(String name) {
        String base = Scanner.nameWithoutExt(item.name);
        String n = (name.startsWith(base) && name.length() > base.length()) ? name.substring(base.length()) : name;
        while (n.startsWith(".")) n = n.substring(1);
        return n.isEmpty() ? name : n;
    }

    /** 本地字幕优先级：双语 > 简体 > 中文 > 繁体 > 其它（数字越小越优先）。 */
    private static int langRank(String name) {
        String s = name.toLowerCase(Locale.US);
        if (s.contains("双语") || s.contains("中英") || s.contains("简英") || s.contains("bilingual")) return 0;
        if (s.contains("简体") || s.contains("简中") || s.contains("chs")) return 1;
        if (s.contains("中文") || s.contains("zh") || s.contains("chi")) return 2;
        if (s.contains("繁体") || s.contains("繁中") || s.contains("cht") || s.contains("big5")) return 3;
        return 4;
    }

    /** 按内容识别格式（扩展名不可靠）：SSA/ASS、WebVTT，其余按 SubRip 解析。 */
    private static Subtitle parseSubtitle(String ext, byte[] data) {
        String head = new String(data, 0, Math.min(data.length, 64 * 1024), java.nio.charset.StandardCharsets.UTF_8).toLowerCase(Locale.US);
        SubtitleParser p;
        if (head.contains("[script info]") || head.contains("dialogue:")) return com.wubage.tvplayer.sub.AssSubtitle.parse(data);
        else if (head.contains("webvtt")) p = new androidx.media3.extractor.text.webvtt.WebvttParser();
        else p = new androidx.media3.extractor.text.subrip.SubripParser();
        try { return p.parseToLegacySubtitle(data, 0, data.length); }
        catch (Exception e) { Log.w("Sub", "parse failed ext=" + ext, e); return null; }
    }

    /** 加载并启用一个外挂字幕文件（后台读取与解析；SMB 读取必须在后台线程）。 */
    private void loadExternal(final Uri u, final String key, final String label) {
        final int seq = ++extLoadSeq;
        final String itemKey = item.key();
        setOverlay(true);
        new Thread(new Runnable() { @Override public void run() {
            Subtitle sub = null;
            String err = null;
            try {
                List<SubFile> fs = SubtitleFiles.extract(fileNameOf(u), readUri(u));
                if (fs.isEmpty()) throw new Exception("不是可识别的字幕文件");
                sub = parseSubtitle(fs.get(0).ext, fs.get(0).data);
                if (sub == null || sub.getEventTimeCount() == 0) throw new Exception("字幕内容为空或格式无法识别");
            } catch (Exception e) {
                err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            final Subtitle fsub = sub;
            final String ferr = err;
            handler.post(new Runnable() { @Override public void run() {
                if (isFinishing() || seq != extLoadSeq || !itemKey.equals(item.key())) return;
                if (fsub == null) { toast("字幕加载失败：" + ferr); return; }
                extSub = fsub;
                extSubKey = key;
                extLastIdx = Integer.MIN_VALUE;
                currentSubLabel = label;
                showSubLabel();
                // 使用外挂字幕期间关闭内嵌文本轨道，避免两层字幕叠加
                player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
                renderExtSub();
                Log.d("Sub", "ext subtitle loaded: " + label + " events=" + fsub.getEventTimeCount());
            }});
        }}, "sub-load").start();
    }

    /** 按当前播放位置刷新外挂字幕（只在跨过字幕事件时重绘）。 */
    private void renderExtSub() {
        if (extSub == null || player == null) return;
        long us = player.getCurrentPosition() * 1000L;
        int idx = extSub.getNextEventTimeIndex(us);
        if (idx == extLastIdx) return;
        extLastIdx = idx;
        extSubView.setCues(extSub.getCues(us));
    }

    private void clearExtSub() {
        extSub = null;
        extSubKey = "";
        extLastIdx = Integer.MIN_VALUE;
        if (extSubView != null) extSubView.setCues(java.util.Collections.<Cue>emptyList());
    }

    private void downloadAndApply(final SubCandidate c) {
        appliedOnline = c;
        setOverlay(true);
        showCenter(null, "正在下载字幕…");
        SubSearcher.download(c, App.settings(), new SubSearcher.DownloadListener() {
            @Override public void onResult(final List<SubFile> files, final String error) {
                if (isFinishing()) return;
                if (error != null || files == null) { showCenter(null, null); toast("字幕下载失败：" + error); return; }
                // 写回 SMB 是网络 I/O，不能在主线程做（小米电视会抛 NetworkOnMainThreadException）
                new Thread(new Runnable() { @Override public void run() {
                    final List<Uri> saved = SubtitleFiles.save(PlayerActivity.this, item, SubSearchDialog.tagOf(c), files);
                    handler.post(new Runnable() { @Override public void run() {
                        if (isFinishing()) return;
                        showCenter(null, null);
                        if (saved.isEmpty()) { toast("字幕保存失败"); return; }
                        loadExternal(saved.get(0), saved.get(0).toString(), onlineLabel(c));
                    }});
                }}, "sub-save").start();
            }
        });
    }

    private void openOnlineSearch() {
        SubSearchDialog dlg = new SubSearchDialog(this, item, saved -> { if (!saved.isEmpty()) loadExternal(saved.get(0), saved.get(0).toString(), shortSubName(fileNameOf(saved.get(0)))); });
        dlg.setOnDismissListener(d -> { root.requestFocus(); setOverlay(true); });
        dlg.show();
    }

    /** 播放就绪后：有本地同名字幕则按语言优先级自动加载；没有则在线搜索，按设置自动应用最合适的一条。 */
    private void maybeAutoSearch() {
        if (onlineSearched) return;
        onlineSearched = true;
        searching = true;
        loadLocalSubs(() -> {
            if (isFinishing()) return;
            if (localCache != null && !localCache.isEmpty()) {
                autoApplied = true;   // 已有本地字幕，在线结果只列出、不自动下载
                LocalSub best = pickLocal(localCache);
                loadExternal(best.uri, best.uri.toString(), shortSubName(best.name));
            }
            startOnlineSearch();
        });
    }

    private void startOnlineSearch() {
        if (!App.settings().enableAssrt() && !App.settings().enableOpenSubtitles() && !App.settings().enableShooter()) { searching = false; return; }
        final int seq = ++searchSeq;
        final String key = item.key();
        SubProvider.Query q = SubSearcher.build(item.uri, item.size, item.name, item.parsed, null);
        SubSearcher.search(this, q, App.settings(), new SubSearcher.Listener() {
            @Override public void onStatus(String msg) {
                if (seq != searchSeq || !key.equals(item.key())) return;
                if (drawerMode == DRAWER_SUB) { drawerHint.setText(msg); drawerHint.setVisibility(View.VISIBLE); }
            }

            @Override public void onResults(List<SubCandidate> res, Map<String, String> st) {
                if (seq != searchSeq || isFinishing() || !key.equals(item.key())) return;
                searching = false;
                online.clear();
                online.addAll(res);
                if (drawerMode == DRAWER_SUB) openDrawer(DRAWER_SUB);
                if (res.isEmpty()) {
                    if (st.containsValue("失败：未配置 assrt.net Token（设置 → assrt.net Token）") || st.isEmpty()) return;
                    for (String v : st.values()) if (v != null && v.startsWith("失败") && !v.contains("未配置")) { toast("在线字幕搜索失败，详见字幕面板"); break; }
                    return;
                }
                // 每批结果到达都可能回调；同一视频只自动下载一次
                if (App.settings().autoDownload() && !autoApplied) {
                    autoApplied = true;
                    downloadAndApply(pickOnline(res));
                } else toast("找到 " + res.size() + " 个在线字幕，按「字幕」键选择");
            }
        });
    }

    private void toast(String m) {
        Toast t = Toast.makeText(this, m, Toast.LENGTH_SHORT);
        t.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, Ui.dp(this, 72));
        t.show();
    }
}
