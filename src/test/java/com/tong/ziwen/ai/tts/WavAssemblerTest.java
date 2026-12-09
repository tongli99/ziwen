package com.tong.ziwen.ai.tts;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * 单流拼接器的测试：停顿公式、总时长的算术、按块遍历、坏数据防御。
 * 全是纯函数，不碰网络——报词节奏对不对，在这里用字节断言，不用耳朵。
 */
class WavAssemblerTest {

    @Test
    void assembleBakesWordTwiceWithEvenPauses() {
        // 词 1 秒、间隔 6 秒：停顿 (6-2)/2=2 秒，总长正好 6 秒，
        // "每词间隔 = 每词总时长"的算术成立
        byte[] stream = WavAssembler.assemble(TestWavs.ofSeconds(1), 6000).orElseThrow();

        assertThat(WavAssembler.durationSeconds(stream)).isPresent();
        assertThat(WavAssembler.durationSeconds(stream).orElseThrow()).isEqualTo(6.0);
        // 输出的头是重写的标准 44 字节，采样数据从 44 起：
        // 词(1s 的 1) + 停顿(2s 的 0) + 词(1s 的 1) + 尾停顿(2s 的 0)
        assertThat(stream).hasSize(44 + 96000);
        assertThat(stream[44]).isEqualTo((byte) 1);
        assertThat(stream[44 + 16000 - 1]).isEqualTo((byte) 1);
        assertThat(stream[44 + 16000]).isZero();
        assertThat(stream[44 + 48000 - 1]).isZero();
        assertThat(stream[44 + 48000]).isEqualTo((byte) 1);
        assertThat(stream[44 + 64000 - 1]).isEqualTo((byte) 1);
        assertThat(stream[44 + 64000]).isZero();
        assertThat(stream[stream.length - 1]).isZero();
    }

    @Test
    void longWordExceedsIntervalRatherThanSqueezingPauses() {
        // 词 2.5 秒、间隔 3 秒：两遍读音把间隔占满，停顿触到 0.3 秒保底，
        // 总长 5+0.6=5.6 秒——宁超勿挤，两遍背靠背粘连比慢半拍严重
        byte[] stream = WavAssembler.assemble(TestWavs.ofSeconds(2.5), 3000).orElseThrow();

        assertThat(WavAssembler.durationSeconds(stream).orElseThrow()).isEqualTo(5.6);
    }

    @Test
    void pauseFormulaHalvesRemainderAfterTwoReadings() {
        // 间隔 4 秒、词 1 秒：减掉两遍读音剩 2 秒，对半各停 1 秒
        assertThat(WavAssembler.pauseSeconds(1, 4000)).isEqualTo(1.0);
        // 剩余为负时触底
        assertThat(WavAssembler.pauseSeconds(2.5, 3000)).isEqualTo(0.3);
    }

    @Test
    void parseWalksChunksInsteadOfAssumingCanonicalHeader() {
        // LIST 附加块夹在 fmt 与 data 之间（奇数长度，考偶数补位），
        // 拼接照常成立：词 1 秒、间隔 4 秒 → 停顿 1 秒、总长 4 秒
        byte[] stream = WavAssembler.assemble(TestWavs.withListChunk(1), 4000).orElseThrow();

        assertThat(WavAssembler.durationSeconds(stream).orElseThrow()).isEqualTo(4.0);
    }

    @Test
    void nonWavBytesAreRejectedNotThrown() {
        // 提供方返回怪东西（不是 RIFF、缺块）：返回 empty 让上层降级，不抛异常炸听写
        assertThat(WavAssembler.assemble(new byte[] {1, 2, 3}, 4000)).isEmpty();
        assertThat(WavAssembler.assemble(null, 4000)).isEmpty();
        assertThat(WavAssembler.assemble("RIFF....WAVEjunk".getBytes(), 4000)).isEmpty();
        assertThat(WavAssembler.durationSeconds(new byte[] {1})).isEmpty();
    }

    @Test
    void oversizedDataDeclarationIsClampedToFileEnd() {
        // data 块声明长度占位成 -1（流式生成的文件常见）：声明越过文件尾，
        // 按剩余字节夹紧救回来——真数据躺在文件里，按声明错杀好文件比宽容亏
        byte[] stream = WavAssembler.assemble(
                TestWavs.withOversizedDataDeclaration(1), 6000).orElseThrow();

        assertThat(WavAssembler.durationSeconds(stream).orElseThrow()).isEqualTo(6.0);
    }
}
