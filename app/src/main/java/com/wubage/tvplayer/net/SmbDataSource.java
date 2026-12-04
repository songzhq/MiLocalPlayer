package com.wubage.tvplayer.net;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;

import java.io.IOException;

/** 让 ExoPlayer 直接从 SMB 读取（smb://host:port/share/path），带预读缓冲与随机寻址。 */
@UnstableApi
public final class SmbDataSource extends BaseDataSource {
    private Smb.Reader reader;
    private Uri uri;
    private boolean opened;
    private long position;

    public SmbDataSource() { super(/* isNetwork = */ true); }

    public static final class Factory implements DataSource.Factory {
        @Override public SmbDataSource createDataSource() { return new SmbDataSource(); }
    }

    @Override public long open(DataSpec spec) throws IOException {
        uri = spec.uri;
        SmbShare s = Smb.match(uri);
        if (s == null) throw new IOException("未找到对应的网络共享配置：" + uri);
        if (reader != null) reader.close();
        reader = Smb.open(s, Smb.pathOf(uri));
        transferInitializing(spec);
        position = spec.position;
        long remaining = reader.size() - position;
        if (remaining <= 0) throw new IOException("文件为空或已到末尾");
        opened = true;
        transferStarted(spec);
        return spec.length == C.LENGTH_UNSET ? remaining : Math.min(spec.length, remaining);
    }

    @Override public int read(byte[] buffer, int offset, int length) throws IOException {
        if (reader == null) throw new IOException("未打开");
        if (length == 0) return 0;
        int n = reader.readAt(position, buffer, offset, length);
        if (n <= 0) return C.RESULT_END_OF_INPUT;
        position += n;
        bytesTransferred(n);
        return n;
    }

    @Override public Uri getUri() { return uri; }

    @Override public void close() {
        if (reader != null) { reader.close(); reader = null; }
        if (opened) { opened = false; transferEnded(); }
    }

    /** 供 MediaMetadataRetriever 使用：按 MediaDataSource 协议暴露 SMB 文件。 */
    public static final class MediaSource extends android.media.MediaDataSource {
        private Smb.Reader reader;
        private final SmbShare share;
        private final String path;

        public MediaSource(SmbShare share, String path) { this.share = share; this.path = path; }

        private Smb.Reader r() throws IOException {
            if (reader == null) reader = Smb.open(share, path);
            return reader;
        }

        @Override public int readAt(long position, byte[] buffer, int offset, int size) throws IOException {
            if (size == 0) return 0;
            try { return r().readAt(position, buffer, offset, size); }
            catch (IOException e) { android.util.Log.w("Smb", "readAt " + position + " failed", e); return -1; }
        }

        @Override public long getSize() throws IOException { return r().size(); }

        @Override public void close() {
            if (reader != null) { reader.close(); reader = null; }
        }
    }
}
