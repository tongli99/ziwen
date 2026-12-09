package com.tong.ziwen.ai.tts;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Optional;
import java.util.OptionalDouble;

import lombok.extern.slf4j.Slf4j;

/**
 * 报词单流的拼接器：把一段词的 wav 与静音拼成"报、停、报、停"的完整节奏。
 *
 * <p>选 wav 不选 mp3，是因为拼接要在采样数据上做：wav 的结构是"头 + 采样数组"，
 * 静音就是一段零，拼接就是字节拷贝，几十行纯 Java、零新依赖；mp3 是逐帧压缩的，
 * Java 又没有内置解码，要拼就得拖进 ffmpeg 那类重依赖。节奏进数据，
 * 前端不再有秒级定时器编排，总时长可以拿单测断言。</p>
 */
@Slf4j
public final class WavAssembler {

    /** 停顿保底（秒）：间隔被两遍读音占满时，两遍之间也至少留这一点，防背靠背粘连。 */
    static final double MIN_PAUSE_SECONDS = 0.3;

    /** 拒收日志里 dump 的头部长度：盖住 RIFF 头 + fmt 块 + data 块的块头，够诊断一切头部怪相。 */
    private static final int HEAD_DUMP_BYTES = 64;

    private WavAssembler() {
    }

    /**
     * 拼出当前词的完整单流：词、停顿、词、停顿。
     *
     * <p>"每词间隔"指本词开报到下一词开报的总时长：先减去两遍读音、再对半
     * 分给两处停顿。词太长占满间隔时停顿触底，总时长略超间隔。宁超勿挤，
     * 两遍背靠背粘连娃听不出分界，比慢半秒严重。解析不了的 wav 返回 empty，
     * 由调用方降级；拒收的原因连同头部十六进制落进 warn 日志</p>
     */
    public static Optional<byte[]> assemble(byte[] wordWav, int intervalMillis) {
        Pcm pcm = parse(wordWav);
        if (pcm == null) {
            // 头 64 字节的十六进制足以看出 magic、块布局、声明长度的任何问题
            log.warn("这段 wav 拼不成单流：{}", headDump(wordWav));
            return Optional.empty();
        }
        double wordSeconds = pcm.secondsOf(pcm.data());
        int pauseBytes = pauseBytes(wordSeconds, intervalMillis, pcm.sampleRate(), pcm.blockAlign());

        byte[] data = new byte[pcm.data().length * 2 + pauseBytes * 2];
        System.arraycopy(pcm.data(), 0, data, 0, pcm.data().length);
        System.arraycopy(pcm.data(), 0, data, pcm.data().length + pauseBytes, pcm.data().length);
        double totalSeconds = pcm.secondsOf(data);
        log.debug("报词单流拼好：词{}s，间隔{}ms，总时长{}s", wordSeconds, intervalMillis, totalSeconds);
        return Optional.of(buildWav(pcm, data));
    }

    /**
     * 一段 wav 的时长（秒）：从 RIFF 头精确算出，留给单测断言用。
     */
    public static OptionalDouble durationSeconds(byte[] wav) {
        Pcm pcm = parse(wav);
        return pcm == null
                ? OptionalDouble.empty()
                : OptionalDouble.of(pcm.secondsOf(pcm.data()));
    }

    /** 停顿时长（秒）：间隔减两遍读音、对半分，触底取保底值。 */
    static double pauseSeconds(double wordSeconds, int intervalMillis) {
        double remaining = intervalMillis / 1000.0 - 2 * wordSeconds;
        return Math.max(MIN_PAUSE_SECONDS, remaining / 2);
    }

    private static int pauseBytes(double wordSeconds, int intervalMillis,
                                  int sampleRate, int blockAlign) {
        double pauseSeconds = pauseSeconds(wordSeconds, intervalMillis);
        return (int) Math.round(pauseSeconds * sampleRate) * blockAlign;
    }

    /**
     * 解析 wav：RIFF 是"块"的串（fmt 块给采样率与声道，data 块给采样数据），
     * 按块走而不是假设固定 44 字节头，因为提供方返回的文件里常夹着 LIST 这类
     * 附加块。块的声明长度越过文件尾时按剩余字节夹紧而不是拒收：流式生成的
     * 文件常把 data 块长度占位成 -1（0xFFFFFFFF），实际数据以文件尾为准。
     * 声明夹紧后仍不完整的文件（缺 fmt、没数据），整个文件当作不可用。
     */
    private static Pcm parse(byte[] wav) {
        if (wav == null || wav.length < 12
                || !reads(wav, 0, 4).equals("RIFF") || !reads(wav, 8, 4).equals("WAVE")) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);

        int channels = 0;
        int sampleRate = 0;
        int blockAlign = 0;
        int bitsPerSample = 0;
        int dataOffset = -1;
        int dataLength = 0;

        int position = 12;
        while (position + 8 <= wav.length) {
            String chunkId = reads(wav, position, 4);
            int chunkSize = buffer.getInt(position + 4);
            int remaining = wav.length - position - 8;
            int realSize = chunkSize < 0 || chunkSize > remaining ? remaining : chunkSize;
            if (chunkId.equals("fmt ") && realSize >= 16) {
                channels = buffer.getShort(position + 10);
                sampleRate = buffer.getInt(position + 12);
                blockAlign = buffer.getShort(position + 20);
                bitsPerSample = buffer.getShort(position + 22);
            } else if (chunkId.equals("data")) {
                dataOffset = position + 8;
                dataLength = realSize;
            }
            // 块按偶数字节对齐，奇数长度补一个空字节再走下一块
            position += 8 + realSize + (realSize & 1);
        }

        if (dataOffset < 0 || dataLength <= 0
                || channels <= 0 || sampleRate <= 0
                || blockAlign <= 0 || bitsPerSample % 8 != 0) {
            return null;
        }
        return new Pcm(sampleRate, channels, bitsPerSample, blockAlign,
                Arrays.copyOfRange(wav, dataOffset, dataOffset + dataLength));
    }

    /** 重写一份干净的头：输入里的附加块丢弃，只保留 fmt 参数与拼好的采样数据。 */
    private static byte[] buildWav(Pcm pcm, byte[] data) {
        ByteBuffer wav = ByteBuffer.allocate(44 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(data.length + 36);
        wav.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        wav.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16);
        wav.putShort((short) 1);                                   // PCM
        wav.putShort((short) pcm.channels());
        wav.putInt(pcm.sampleRate());
        wav.putInt(pcm.sampleRate() * pcm.blockAlign());           // 字节率
        wav.putShort((short) pcm.blockAlign());
        wav.putShort((short) pcm.bitsPerSample());
        wav.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(data.length);
        wav.put(data);
        return wav.array();
    }

    /** 拒收日志用的头部十六进制：null 连字节都没有，单独留一句话线索。 */
    private static String headDump(byte[] wav) {
        if (wav == null) {
            return "提供方返回 null，一个字节都没有";
        }
        return "共" + wav.length + "字节，头" + HEAD_DUMP_BYTES + "字节="
                + HexFormat.of().formatHex(
                        Arrays.copyOfRange(wav, 0, Math.min(HEAD_DUMP_BYTES, wav.length)));
    }

    private static String reads(byte[] bytes, int offset, int length) {
        return new String(bytes, offset, length, StandardCharsets.US_ASCII);
    }

    /** 解析出的采样参数：data 是纯采样数据切片。 */
    private record Pcm(int sampleRate, int channels, int bitsPerSample,
                       int blockAlign, byte[] data) {

        /** 按本套采样参数把采样字节数换算成秒。 */
        double secondsOf(byte[] samples) {
            return samples.length / (double) (sampleRate * blockAlign);
        }
    }
}
