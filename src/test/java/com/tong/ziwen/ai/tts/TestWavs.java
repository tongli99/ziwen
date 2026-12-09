package com.tong.ziwen.ai.tts;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * 测试用 wav 工厂：手拼 RIFF 头加一段采样数据，与 WavAssembler 的解析互为镜像——
 * 拼装时给的参数（采样率、时长）在断言里原样对回来。采样值填 1 不填 0：
 * 词的采样和拼接进去的静音（零）才区分得开。
 */
public final class TestWavs {

    /** 测试统一用 8kHz 单声道 16bit：秒数换算成字节数最简单。 */
    public static final int SAMPLE_RATE = 8000;

    private TestWavs() {
    }

    /** 一段指定秒数的标准 wav（44 字节头 + 采样数据）。 */
    public static byte[] ofSeconds(double seconds) {
        byte[] data = samples(seconds);
        ByteBuffer wav = ByteBuffer.allocate(44 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        putHeader(wav, data);
        wav.put(data);
        return wav.array();
    }

    /**
     * fmt 与 data 之间夹一块 LIST 的 wav：提供方返回的文件常带附加块，
     * 考解析按块走、不假设固定 44 字节头；LIST 长度取奇数，顺手考偶数补位。
     */
    public static byte[] withListChunk(double seconds) {
        byte[] data = samples(seconds);
        int listSize = 5;
        int total = 12 + 24 + 8 + listSize + 1 + 8 + data.length;
        ByteBuffer wav = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(total - 8);
        wav.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        wav.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16);
        wav.putShort((short) 1).putShort((short) 1).putInt(SAMPLE_RATE)
                .putInt(SAMPLE_RATE * 2).putShort((short) 2).putShort((short) 16);
        wav.put("LIST".getBytes(StandardCharsets.US_ASCII)).putInt(listSize);
        wav.put("hello".getBytes(StandardCharsets.US_ASCII)).put((byte) 0);
        wav.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(data.length);
        wav.put(data);
        return wav.array();
    }

    /**
     * data 块声明长度占位成 -1 的 wav：流式生成的文件常这么干（0xFFFFFFFF），
     * 实际数据以文件尾为准。标准头拼好后改写 data 的长度字段（偏移 40）。
     */
    public static byte[] withOversizedDataDeclaration(double seconds) {
        byte[] data = samples(seconds);
        ByteBuffer wav = ByteBuffer.allocate(44 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        putHeader(wav, data);
        wav.put(data);
        wav.putInt(40, -1);
        return wav.array();
    }

    private static void putHeader(ByteBuffer wav, byte[] data) {
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + data.length);
        wav.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        wav.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16);
        wav.putShort((short) 1).putShort((short) 1).putInt(SAMPLE_RATE)
                .putInt(SAMPLE_RATE * 2).putShort((short) 2).putShort((short) 16);
        wav.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(data.length);
    }

    private static byte[] samples(double seconds) {
        int sampleCount = (int) Math.round(seconds * SAMPLE_RATE);
        byte[] data = new byte[sampleCount * 2];
        java.util.Arrays.fill(data, (byte) 1);
        return data;
    }
}
