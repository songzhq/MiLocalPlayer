package com.wubage.tvplayer.media;

import android.net.Uri;

import java.io.File;
import java.io.IOException;
import java.io.ObjectInputStream;

/** 浏览器中的一个条目：目录或视频文件。既支持 File 路径，也支持 SAF（content://）目录。 */
import java.io.Serializable;

public class VideoItem implements Serializable {
    /** Uri 不可序列化；Intent 传参时以字符串保存，反序列化后重建。 */
    public transient Uri uri;
    public final String name;
    public final long size;
    public final long modified;
    public final boolean isDir;
    public final File file;          // File 模式下非空
    public transient Uri treeUri;    // SAF 模式下非空（根授权树）
    private String uriStr;
    private String treeUriStr;
    public final String docId;       // SAF 模式下的文档 id
    public final String parentId;    // SAF 模式下父目录 docId
    public boolean isRoot;          // 是否为根（存储设备）

    /** 条目类型：普通条目 / “添加网络共享”操作卡片 / 网络共享根目录。 */
    public static final int KIND_NORMAL = 0, KIND_ADD_SHARE = 1, KIND_PLACEHOLDER = 2;
    public int kind = KIND_NORMAL;
    public String hint = "";         // KIND_PLACEHOLDER 的说明文字

    // SMB 模式：shareId 对应 Settings 中保存的共享，smbPath 为共享内路径（uri 同时为 smb:// 形式）
    public int shareId = -1;
    public String smbPath;

    public FileNameParser.ParsedName parsed;
    public boolean scanned;          // 缩略图/元信息已加载

    public VideoItem(File f) {
        this(f, f.getName(), f.length(), f.lastModified(), f.isDirectory(), null, null, null, false);
    }

    public VideoItem(Uri uri, String name, long size, long modified, boolean isDir,
                     Uri treeUri, String docId, String parentId, boolean isRoot) {
        this.uri = uri;
        this.uriStr = uri == null ? null : uri.toString();
        this.name = name;
        this.size = size;
        this.modified = modified;
        this.isDir = isDir;
        this.file = null;
        this.treeUri = treeUri;
        this.treeUriStr = treeUri == null ? null : treeUri.toString();
        this.docId = docId;
        this.parentId = parentId;
        this.isRoot = isRoot;
        parsed = isDir ? null : FileNameParser.parse(name);
    }

    public VideoItem(File f, String name, long size, long modified, boolean isDir, Uri t, String d, String p, boolean r) {
        this.uri = Uri.fromFile(f);
        this.uriStr = this.uri.toString();
        this.name = name;
        this.size = size;
        this.modified = modified;
        this.isDir = isDir;
        this.file = f;
        this.treeUri = null;
        this.treeUriStr = null;
        this.docId = null;
        this.parentId = null;
        this.isRoot = r;   // 根列表里的存储设备（首页卡片显示硬盘图标 + "存储设备"）
        parsed = isDir ? null : FileNameParser.parse(name);
    }

    public static VideoItem smb(com.wubage.tvplayer.net.SmbShare sh, String path, String name, long size, long modified, boolean isDir) {
        VideoItem v = new VideoItem(com.wubage.tvplayer.net.Smb.uri(sh, path), name, size, modified, isDir, null, null, null, false);
        v.shareId = sh.id;
        v.smbPath = path == null ? "" : path;
        return v;
    }

    /** 共享根目录卡片。 */
    public static VideoItem smbRoot(com.wubage.tvplayer.net.SmbShare sh) {
        VideoItem v = smb(sh, sh.rootPath(), sh.displayName(), 0, 0, true);
        v.isRoot = true;
        return v;
    }

    /** “添加网络共享”操作卡片。 */
    public static VideoItem addShareCard() {
        VideoItem v = new VideoItem(Uri.parse("action:add-share"), "添加网络共享", 0, 0, true, null, null, null, true);
        v.kind = KIND_ADD_SHARE;
        return v;
    }

    /** 占位卡片（“正在读取…” / “没有视频” 等）：让网格在加载中保持焦点，避免焦点跳到顶部按钮。 */
    public static VideoItem placeholder(String text) {
        VideoItem v = new VideoItem(Uri.parse("placeholder:" + text), text, 0, 0, true, null, null, null, false);
        v.kind = KIND_PLACEHOLDER;
        return v;
    }

    /** Intent 以 Serializable 传递本对象时，Uri 字段不随流写入，这里按字符串还原。 */
    private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
        in.defaultReadObject();
        uri = uriStr == null ? null : Uri.parse(uriStr);
        treeUri = treeUriStr == null ? null : Uri.parse(treeUriStr);
    }

    public boolean isSmb() { return shareId >= 0; }

    /** 进度记忆 / 缓存使用的稳定键。 */
    public String key() { return uri.toString(); }

    public String displayTitle() {
        return parsed != null ? parsed.title : name;
    }

    public boolean isVideo() { return !isDir; }

    @Override
    public String toString() { return name; }
}
