package com.wubage.tvplayer.sub;

/** 一个已解码/转码为 UTF-8 的字幕文件。 */
public class SubFile {
    public String name;      // 原始文件名
    public String ext;       // srt / ass / ssa / vtt
    public byte[] data;      // UTF-8 字节

    public SubFile(String name, String ext, byte[] data) {
        this.name = name;
        this.ext = ext;
        this.data = data;
    }

    public String text() { return new String(data, java.nio.charset.StandardCharsets.UTF_8); }
}
